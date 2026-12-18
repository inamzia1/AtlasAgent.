package com.atlas.sovereign

import android.media.AudioManager
import android.view.KeyEvent
import android.content.Context
import android.content.Intent
import android.os.*
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.format.DateFormat
import androidx.compose.runtime.*
import com.atlas.sovereign.core.*
import com.atlas.sovereign.storage.PlanStore
import java.lang.ref.WeakReference
import java.util.*

internal data class PendingNotice(val item: Notice, val body: String?, val expires: Long)

/** All actions are local, explicit commands. No notification text or model output is dispatched. */
internal object Assistant {
    private val main = Handler(Looper.getMainLooper())
    var host = WeakReference<MainActivity>(null)
    var status by mutableStateOf("Ready when you are")
        private set
    var pending by mutableStateOf<PendingNotice?>(null)
        private set
    var launch by mutableStateOf<PhoneTool?>(null)
        private set
    var revision by mutableIntStateOf(0)
        private set
    private var selected: NoticeId? = null
    private var until = 0L
    private var tts: TextToSpeech? = null
    private var initializing = false
    private var ready = false
    private var queued: String? = null
    private var utterance = 0L
    @Volatile private var talkingUntil = 0L
    val speaking get() = SystemClock.elapsedRealtime() < talkingUntil
    var voiceProblem by mutableStateOf<String?>(null)
        private set
    fun init(context: Context) {
        if (initializing || ready) return
        initializing = true
        val app = context.applicationContext
        tts = TextToSpeech(app) { result ->
            main.post {
                initializing = false
                val engine = tts ?: return@post
                val local = if (result == TextToSpeech.SUCCESS) runCatching {
                    engine.voices.orEmpty().filter { !it.isNetworkConnectionRequired && it.locale.language == "en" &&
                        "notInstalled" !in it.features.orEmpty() }.maxByOrNull { it.quality }
                }.getOrNull() else null
                if (local == null || engine.setVoice(local) != TextToSpeech.SUCCESS) {
                    voiceProblem = "Install an offline English voice in Android’s text-to-speech settings for spoken replies."
                    talkingUntil = 0L
                    queued = null
                    engine.shutdown()
                    tts = null
                    return@post
                }
                ready = true
                voiceProblem = null
                engine.setOnUtteranceProgressListener(object: UtteranceProgressListener() {
                    override fun onStart(id: String?) = Unit
                    override fun onDone(id: String?) = finish(id)
                    override fun onError(id: String?) = finish(id)
                    private fun finish(id: String?) {
                        main.post { if (id == utterance.toString()) talkingUntil = SystemClock.elapsedRealtime() + 450 }
                    }
                })
                val message = queued
                queued = null
                if (message != null && app.unlocked()) speakNow(message)
            }
        }
    }
    private fun speakNow(text: String) {
        talkingUntil = SystemClock.elapsedRealtime() + 90000
        if (tts?.speak(text.take(1450), TextToSpeech.QUEUE_FLUSH, null, (++utterance).toString()) != TextToSpeech.SUCCESS) {
            talkingUntil = 0L
            voiceProblem = "Speech output failed. Check the offline voice in Android settings."
        }
    }
    fun acknowledge(c: Context) {
        val open = c.unlocked()
        status = if (open) "Listening for a command" else "Unlock your phone to give a command."
        if (ready) {
            speakNow(if (open) "Yes?" else "Unlock your phone first.")
        } else {
            init(c)
            runCatching {
                val tone = android.media.ToneGenerator(AudioManager.STREAM_MUSIC, 35)
                tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 120)
                main.postDelayed({ tone.release() }, 250)
            }
        }
    }
    fun stopSpeaking() {
        queued = null
        utterance++
        tts?.stop()
        talkingUntil = 0L
    }
    fun say(c: Context, text: String, label: String = text) {
        status = label
        if (!c.unlocked()) return
        if (ready) speakNow(text) else {
            queued = text
            talkingUntil = SystemClock.elapsedRealtime() + 4000
            init(c)
        }
    }
    fun show(label: String) { status = label }
    fun clearPrivate() {
        selected = null
        pending = null
        launch = null
        revision++
        stopSpeaking()
    }
    fun changed(key: String) {
        if (selected?.key == key) selected = null
        if (pending?.item?.id?.key == key) {
            pending = null
            status = "Notification changed. Read it again before acting."
        }
        revision++
    }
    fun dismissDraft() { pending = null }
    fun confirm(c: Context, original: PendingNotice, body: String?) {
        if (pending !== original) return
        pending = null
        selected = null
        status = runCatching {
            check(SystemClock.elapsedRealtime() < original.expires) { "The draft expired. Choose the message again." }
            check((original.body == null) == (body == null))
            val source = AssistantListener.connected ?: error("Reconnect notification access.")
            source.perform(original.item.id, body)
        }.getOrElse { if (it is IllegalStateException || it is IllegalArgumentException) it.message ?: "Action unavailable." else "Action unavailable. Open the original app." }
        revision++
        if (c.unlocked()) say(c, status)
    }
    fun prepare(c: Context, item: Notice, body: String?) {
        if (!c.unlocked()) return
        if (body != null && !item.reply) { say(c, "This app does not offer a direct reply here."); return }
        if (body == null && !item.dismiss) { say(c, "This alert can't be dismissed."); return }
        val p = PendingNotice(item, body, SystemClock.elapsedRealtime() + 90000)
        pending = p
        main.postDelayed({ if (pending === p) { pending = null; status = "Draft expired." } }, 90000)
        if (host.get() == null) VoiceStandby.prompt(c)
        say(c, if (body == null) "Confirm dismissal in Atlas." else "Review the recipient and reply in Atlas.")
    }
    fun read(c: Context, item: Notice) {
        if (!c.unlocked()) return
        selected = item.id
        until = SystemClock.elapsedRealtime() + 90000
        say(c, item.speech(), "Reading one notification")
    }
    private fun inbox(c: Context): List<Notice>? {
        val listener = AssistantListener.connected
        if (listener == null || !AssistantListener.permitted(c)) {
            say(c, "Enable notification access in the Inbox tab first.")
            return null
        }
        if (AssistantListener.selected(c).isEmpty()) {
            say(c, "Choose at least one app in the Inbox tab.")
            return null
        }
        return listener.current()
    }
    fun run(c: Context, command: Command) {
        if (!c.unlocked()) { clearPrivate(); status = "Unlock your phone to continue."; return }
        when (command) {
            is Command.Media -> {
                val code = when (command.control) {
                    Playback.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
                    Playback.RESUME -> KeyEvent.KEYCODE_MEDIA_PLAY
                    Playback.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                    Playback.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                }
                val result = runCatching {
                    val manager = checkNotNull(c.getSystemService(AudioManager::class.java))
                    manager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN,code))
                    manager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP,code))
                }
                if (result.isSuccess) status = "Request sent to Android’s media player."
                else say(c, "Media controls are unavailable.")
            }
            Command.Wake -> say(c, "I'm listening.")
            Command.Help -> say(c, "Try read my messages, battery level, next step, or open calculator.")
            Command.Time -> say(c, "It's " + DateFormat.getTimeFormat(c).format(Date()) + ".")
            Command.Battery -> {
                val value = c.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                say(c, if (value != null && value in 0..100) "Battery is at " + value + " percent." else "Battery information unavailable.")
            }
            Command.NextStep -> {
                val next = runCatching { PlanStore(c).read().firstOrNull { it.next != null } }.getOrNull()
                if (next == null) say(c,"No unfinished steps in your plans.")
                else say(c, next.title + ". Next, " + next.next!!.text,"Reading your next step")
            }
            is Command.Read -> {
                selected = null
                val list = (inbox(c) ?: return).filter { !command.messagesOnly || it.isMessage }.take(3)
                val position = command.position
                if (list.isEmpty()) say(c, "No readable notifications from your selected apps.")
                else if (position != null) {
                    val item = list.getOrNull(position - 1)
                    if (item != null) read(c, item) else say(c, "There isn't a notification at that number.")
                } else if (list.size == 1) read(c,list.first())
                else {
                    val speech = list.mapIndexed { i, item -> (i+1).toString() + ". " + item.speech() }.joinToString(". ")
                    val example = if (command.messagesOnly) "read message one" else "read notification one"
                    say(c, speech + ". To select one, say " + example + ".", "Reading " + list.size + " notifications")
                }
            }
            Command.Dismiss, is Command.Reply -> {
                val id = selected
                val item = (inbox(c) ?: return).firstOrNull { it.id == id }
                if (item == null || SystemClock.elapsedRealtime() > until)
                    say(c, "First select one message. Say read latest message.")
                else prepare(c,item,(command as? Command.Reply)?.body)
            }
            is Command.Open -> open(c, command.tool)
            Command.Cancel -> { clearPrivate(); say(c,"Cancelled.") }
            Command.Stop -> { VoiceStandby.stop(c); status = "Standby off." }
            is Command.Ask -> {
                val screen = host.get()
                if (screen != null) screen.askByVoice(command.question)
                else say(c, "Open Atlas to ask the local language model.")
            }
            Command.Unknown -> {
                if (host.get()?.canAskByVoice() == true && lastQuestion.substringBefore(" ") in setOf("what","why","when","how","explain","who","where","tell")) host.get()?.askByVoice(lastQuestion)
                else say(c, "I missed that. Try read messages, open camera, or battery level.")
            }
        }
    }
    private var lastQuestion = ""
    fun microphone(c: Context, text: String) {
        if(!c.unlocked()) return
        val phrase=text.trim().lowercase(Locale.ROOT).removePrefix("hey atlas ").removePrefix("atlas ")
        if (phrase in setOf("open code studio","code studio","read my screen","read screen","show screen")) {
            val activity = host.get()
            if (activity != null) activity.openStudio(if ("screen" in phrase) 2 else 0)
            else say(c,"Open Atlas first to use the studio.")
            return
        }
        if (VoiceCommands.parse(text) == Command.Unknown) {
            val response=runCatching { Project(c).use { it.liveReply(text) } }.getOrNull()
            if (response!=null) { say(c,response,"Custom reply");return }
        }
        lastQuestion = text
        try { run(c, VoiceCommands.parse(text)) } finally { lastQuestion = "" }
    }

    fun open(c: Context, tool: PhoneTool) {
        if (!c.unlocked()) return
        val activity = host.get()
        if (activity == null) {
            launch = tool
            main.postDelayed({ if (launch == tool) launch = null }, 90000)
            VoiceStandby.prompt(c)
            say(c, "Tap the Atlas notification to open " + tool.title + ".")
            return
        }
        launch = null
        val intent = when (tool) {
            PhoneTool.CAMERA -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            PhoneTool.CALCULATOR -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            PhoneTool.CALENDAR -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
            PhoneTool.MESSAGES -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
            PhoneTool.SETTINGS -> Intent(Settings.ACTION_SETTINGS)
            PhoneTool.WIFI -> Intent(Settings.ACTION_WIFI_SETTINGS)
            PhoneTool.CLOCK -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
        }
        runCatching { activity.startActivity(intent) }
            .onSuccess { status = "Opening " + tool.title }
            .onFailure { say(c, tool.title + " isn’t available on this device.") }
    }
}
