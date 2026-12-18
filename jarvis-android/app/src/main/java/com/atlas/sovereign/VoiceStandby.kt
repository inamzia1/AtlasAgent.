package com.atlas.sovereign

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.*
import android.media.audiofx.*
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.*
import com.atlas.sovereign.core.VoiceCommands
import com.atlas.sovereign.core.Utterance
import com.atlas.speech.UrduSpeech
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.zip.ZipInputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object SpeechFiles {
    @Synchronized fun install(c: Context): File {
        val dir = File(c.noBackupFilesDir, "vosk-en-us-015")
        if (File(dir, ".complete").isFile) return dir
        dir.mkdirs()
        val root = "vosk-model-small-en-us-0.15/"
        ZipInputStream(c.assets.open("atlas-voice.zip").buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                require(entry.name.startsWith(root))
                val target = File(dir, entry.name.removePrefix(root))
                require(target.canonicalPath.startsWith(dir.canonicalPath + File.separator))
                target.parentFile?.mkdirs()
                target.outputStream().buffered().use { zip.copyTo(it) }
            }
        }
        check(File(dir, "am/final.mdl").length() > 1000000)
        File(dir, ".complete").writeText("0.15")
        return dir
    }
}

enum class VoiceState { OFF, PREPARING, WAITING, COMMAND, DECODING }

class VoiceStandby : Service() {
    companion object {
        private const val CHANNEL = "voice-local"
        private const val ID = 24
        private const val STOP = "com.atlas.sovereign.STOP"
        private const val ONCE = "com.atlas.sovereign.ONCE"
        const val SHOW = "com.atlas.sovereign.SHOW"
        var partial by mutableStateOf("")
            private set
        var route by mutableStateOf("")
            private set
        var state by mutableStateOf(VoiceState.OFF)
            private set
        var standby by mutableStateOf(false)
            private set
        val running get() = state != VoiceState.OFF
        fun begin(c: Context, continuous: Boolean) {
            if (running) return
            state = VoiceState.PREPARING
            standby = continuous
            runCatching {
                c.startForegroundService(Intent(c, VoiceStandby::class.java).apply {
                    if (!continuous) action = ONCE
                })
            }.onFailure {
                state = VoiceState.OFF
                standby = false
                Assistant.show("Unable to start. Check microphone permission and reopen JARVIS.")
            }
        }
        fun stop(c: Context) {
            c.stopService(Intent(c, VoiceStandby::class.java))
            Assistant.stopSpeaking()
        }
        private fun home(c: Context) = PendingIntent.getActivity(c, 24,
            Intent(c,MainActivity::class.java).setAction(SHOW)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun prompt(c: Context) {
            val note = Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("JARVIS needs your confirmation").setContentText("Tap to review the action.")
                .setContentIntent(home(c)).setAutoCancel(true).setTimeoutAfter(90000)
                .setVisibility(Notification.VISIBILITY_PRIVATE).build()
            runCatching { c.getSystemService(NotificationManager::class.java)?.notify(25, note) }
        }
    }
    private val audioThread = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val active = AtomicBoolean(false)
    private var continuous = false
    private val lockVersion=java.util.concurrent.atomic.AtomicInteger(0)
    private val lockEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) { lockVersion.incrementAndGet();Assistant.clearPrivate() }
        }
    }
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL,"Voice controls",NotificationManager.IMPORTANCE_LOW))
        registerReceiver(lockEvents, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || intent == null) {
            Assistant.clearPrivate()
            LiveScreen.instance?.end()
            stopSelf()
            return START_NOT_STICKY
        }
        if (!active.compareAndSet(false,true)) return START_NOT_STICKY
        continuous = intent.action != ONCE
        val stop = PendingIntent.getService(this, ID,
            Intent(this, VoiceStandby::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, CHANNEL)
            .setContentTitle(if (continuous) "JARVIS · voice standby" else "JARVIS · listening once")
            .setContentText(if (continuous) "Say Hey Jarvis, pause, then speak." else "Listening for one command.")
            .setSmallIcon(R.drawable.ic_mic).setOngoing(true).setContentIntent(home(this))
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
        try {
            startForeground(ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } catch (_: Exception) {
            Assistant.show("Android stopped microphone access. Reopen JARVIS and check permissions.")
            stopSelf()
            return START_NOT_STICKY
        }
        Assistant.init(this)
        audioThread.execute {
            try {
                if (Speak.urdu) UrduSpeech.prepare(this)
                Model(SpeechFiles.install(this).absolutePath).use { model ->
                    Recognizer(model,16000f,VoiceCommands.WAKE_GRAMMAR).use { wake ->
                        Recognizer(model,16000f).use { command -> capture(wake,command) }
                    }
                }
            } catch (_: Throwable) {
                main.post { if (active.get()) Assistant.show("Voice couldn’t start. Check the microphone and free storage.") }
            } finally {
                main.post { if (active.get()) stopSelf() }
            }
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun capture(wake: Recognizer, command: Recognizer) {
        if (!active.get()) return
        val buffer = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(buffer > 0)
        val input = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,
            AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,maxOf(buffer * 2, 16000))
        val prefs=Personal(this).p
        val follow=prefs.getBoolean("follow",false)
        val manager=getSystemService(AudioManager::class.java)
        val effects=mutableListOf<AudioEffect>()
        var headset=false
        try {
            if(prefs.getBoolean("bt",false) && manager!=null) runCatching {
                val bt=listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET)
                val device=manager.availableCommunicationDevices.firstOrNull{it.type in bt}
                if(device!=null) {
                    headset=manager.setCommunicationDevice(device)
                    manager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull{it.type in bt}?.let{input.setPreferredDevice(it)}
                }
            }
            runCatching{ if(NoiseSuppressor.isAvailable()) NoiseSuppressor.create(input.audioSessionId)?.let{effects.add(it);it.enabled=true} }
            runCatching{ if(AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(input.audioSessionId)?.let{effects.add(it);it.enabled=true} }
            input.startRecording()
            val info=runCatching{ input.routedDevice?.productName?.toString() }.getOrNull().orEmpty()
            main.post{if(active.get()) route=info}
            check(input.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val chunk = ShortArray(1600)
            var awaiting = !continuous
            val utterance=Utterance()
            var useUrdu=Speak.urdu
            var auto=Speak.auto
            var extra=follow && continuous
            var nextTurn=false
            fun finishTurn(){
                nextTurn=extra
                extra=false
                awaiting=false
                command.reset()
                utterance.reset()
                main.post{partial=""}
            }
            var awakeAt=lockVersion.get()
            var deadline = SystemClock.elapsedRealtime() + 12000
            var muted = false
            var blockedUntil = 0L
            fun publish() {
                val target = if (awaiting) VoiceState.COMMAND else VoiceState.WAITING
                main.post { if (active.get()) {state = target;partial=""} }
            }
            publish()
            while (active.get()) {
                val count = input.read(chunk,0,chunk.size)
                if (!active.get()) break
                check(count > 0)
                val now = SystemClock.elapsedRealtime()
                if (now < blockedUntil || Assistant.speaking) {
                    if (!muted) { wake.reset(); command.reset(); utterance.reset(); muted = true }
                    if (awaiting) deadline = now + 12000
                    if(continuous && Assistant.speaking && now>=blockedUntil && unlocked() && wake.acceptWaveForm(chunk,count)) {
                        val phrase=JSONObject(wake.result).optString("text")
                        wake.reset()
                        if(VoiceCommands.isWake(phrase)) {
                            useUrdu=Speak.urdu
                            auto=Speak.auto
                            awakeAt=lockVersion.get()
                            extra=follow
                            nextTurn=false
                            awaiting=true
                            blockedUntil=now+400
                            deadline=now+12000
                            main.post{if(active.get()) {Assistant.stopSpeaking();Assistant.acknowledge(this)}}
                            publish()
                        }
                    }
                    continue
                }
                if(muted) wake.reset()
                muted = false
                if(nextTurn){
                    nextTurn=false
                    if(unlocked() && awakeAt==lockVersion.get()) {
                        awaiting=true;deadline=now+8500;useUrdu=Speak.urdu;auto=Speak.auto
                        publish()
                    }
                }
                if (awaiting && (!unlocked() || now >= deadline || awakeAt!=lockVersion.get())) {
                    utterance.reset()
                    command.reset()
                    if (!continuous) { main.post { if (active.get()) Assistant.show("No command heard. Try again.") }; break }
                    awaiting = false
                    publish()
                    continue
                }
                if (awaiting && (useUrdu || auto)) {
                    val samples=utterance.accept(chunk,count) ?: continue
                    main.post { if (active.get()) state=VoiceState.DECODING }
                    val request=awakeAt
                    input.stop()
                    val words=try { UrduSpeech.transcribe(this,samples,auto) } finally { samples.fill(0) }
                    if(!active.get()) break
                    main.post {
                        if (active.get() && request==lockVersion.get() && unlocked()) {
                            if (words.isBlank()) Assistant.say(this,"I missed that. Try again.")
                            else Assistant.microphone(this,words)
                        }
                    }
                    if (!continuous) break
                    finishTurn()
                    blockedUntil=SystemClock.elapsedRealtime()+800
                    wake.reset()
                    input.startRecording()
                    publish()
                    continue
                }
                val decoder = if (awaiting) command else wake
                if (!decoder.acceptWaveForm(chunk,count)) {
                    if(awaiting) {
                        val live=JSONObject(decoder.partialResult).optString("partial").take(120)
                        main.post{if(active.get() && unlocked()) partial=live}
                    }
                    continue
                }
                val words = JSONObject(decoder.result).optString("text").trim()
                decoder.reset()
                if (words.isBlank()) continue
                if (!awaiting) {
                    if (!VoiceCommands.isWake(words)) continue
                    if (!unlocked()) {
                        main.post { if (active.get()) Assistant.acknowledge(this) }
                        continue
                    }
                    awaiting = true
                    useUrdu=Speak.urdu
                    auto=Speak.auto
                    extra=follow
                    awakeAt=lockVersion.get()
                    utterance.reset()
                    deadline = now + 12000
                    blockedUntil = now + 500
                    publish()
                    main.post { if (active.get()) Assistant.acknowledge(this) }
                } else {
                    if (VoiceCommands.isWake(words)) {
                        blockedUntil = now + 500
                        main.post { if (active.get()) Assistant.acknowledge(this) }
                        continue
                    }
                    val request=awakeAt
                    main.post { if (active.get() && request==lockVersion.get() && unlocked()) Assistant.microphone(this,words) }
                    if (!continuous) break
                    finishTurn()
                    blockedUntil = now + 800
                    publish()
                }
            }
        } finally {
            runCatching { input.stop() }
            effects.forEach{runCatching{it.release()}}
            if(headset) runCatching{manager?.clearCommunicationDevice()}
            input.release()
        }
    }
    override fun onDestroy() {
        active.set(false)
        partial=""
        route=""
        state = VoiceState.OFF
        standby = false
        audioThread.shutdownNow()
        runCatching { unregisterReceiver(lockEvents) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
