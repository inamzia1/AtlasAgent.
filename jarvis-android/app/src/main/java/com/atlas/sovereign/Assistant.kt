package com.atlas.sovereign

import android.media.AudioManager
import android.view.KeyEvent
import android.content.Context
import android.content.Intent
import android.os.*
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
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
    private var heardId=0
    var heard by mutableStateOf("")
        private set
    private var commandUrdu=false
    val replyUrdu get()=commandUrdu || Speak.urdu
    val speaking get()=Speak.speaking
    val voiceProblem get()=Speak.problem
    fun init(c:Context) { Speak.init(c) }
    fun acknowledge(c:Context) {
        commandUrdu=Speak.urdu
        val open=c.unlocked()
        status=Speak.local(if(open)"Listening for a command" else "Unlock your phone to give a command.")
        if(open) Speak.play(c,"Yes, Sir?")
    }
    fun stopSpeaking() { Speak.stop() }
    fun matchTurn(ur:Boolean){commandUrdu=ur}
    private var batch:MutableList<String>?=null
    fun startBatch(){batch=mutableListOf()}
    fun endBatch(c:Context){
        val lines=batch.orEmpty().joinToString(". ")
        batch=null
        if(lines.isNotEmpty() && c.unlocked()) Speak.play(c,lines,replyUrdu)
    }
    fun say(c:Context,text:String,label:String=text) {
        status=Speak.local(label,replyUrdu)
        if(batch!=null) batch?.add(Speak.local(text,replyUrdu)) else if(c.unlocked()) Speak.play(c,text,replyUrdu)
    }
    fun show(label:String) { status=Speak.local(label,replyUrdu) }
    fun chooseLanguage(c:Context,urdu:Boolean) {
        Speak.language(c,urdu)
        commandUrdu=urdu
        say(c,if(urdu)"I'll speak Urdu." else "I'll speak English.")
    }
    fun rememberHeard(value:String) {
        val id=++heardId
        heard=value.take(500)
        main.postDelayed({if(id==heardId) heard=""},90000L)
    }
    fun clearPrivate() {
        Agent.reset()
        PhoneActions.clear()
        heard=""
        heardId++
        status="Ready when you are"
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
        PhoneActions.clear()
        val p = PendingNotice(item, body, SystemClock.elapsedRealtime() + 90000)
        pending = p
        main.postDelayed({ if (pending === p) { pending = null; status = "Draft expired." } }, 90000)
        if (host.get() == null) VoiceStandby.prompt(c)
        say(c, if (body == null) "Confirm dismissal in JARVIS." else "Review the recipient and reply in JARVIS.")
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
                if (result.isSuccess) say(c,"Media request sent.")
                else say(c, "Media controls are unavailable.")
            }
            Command.Wake -> say(c, "I'm listening.")
            Command.Help -> say(c, "Try read my messages, battery level, next step, or open calculator.")
            Command.Time -> say(c, java.text.SimpleDateFormat("HH:mm",Locale.ROOT).format(Date()))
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
            Command.Stop -> { VoiceStandby.stop(c); say(c,"Standby off.") }
            Command.Greeting -> say(c,"Good to hear from you, Sir. How can I help?")
            Command.Brief -> {
                val time=java.text.SimpleDateFormat("HH:mm",Locale.ROOT).format(Date())
                val value=c.getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                val level=if(value!=null && value in 0..100)"Battery is at "+value+" percent." else "Battery information unavailable."
                say(c,time+"  "+level)
            }
            is Command.Language -> chooseLanguage(c,command.urdu)
            is Command.Contact -> { pending=null; launch=null; PhoneActions.prepare(c,command) }
            is Command.App, is Command.Timer, is Command.Studio -> PhoneActions.launch(c,command)
            is Command.Volume -> {
                runCatching {
                    checkNotNull(c.getSystemService(AudioManager::class.java)).adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,if(command.up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,AudioManager.FLAG_SHOW_UI)
                }.onSuccess {say(c,if(command.up)"Volume up." else "Volume down.")}
                    .onFailure {say(c,"Media controls are unavailable.")}
            }
            is Command.Ask -> {
                val screen = host.get()
                if (screen != null) screen.askByVoice(command.question)
                else say(c, "Open JARVIS to ask the local language model.")
            }
            Command.Unknown -> say(c, "I missed that. Try read messages, open camera, or battery level.")
        }
    }
    fun microphone(c: Context, text: String) {
        if(!c.unlocked()) return
        commandUrdu=Bilingual.usesUrdu(text)
        if (LiveScreen.handle(c,text)) return
        rememberHeard(text)
        PhoneActions.clear()
        pending=null
        launch=null
        Agent.accept(c,text)
    }

    fun open(c: Context, tool: PhoneTool) {
        if (!c.unlocked()) return
        val activity = host.get()
        if (activity == null) {
            launch = tool
            main.postDelayed({ if (launch == tool) launch = null }, 90000)
            VoiceStandby.prompt(c)
            say(c,"Tap the JARVIS notification to continue.")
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
            .onSuccess { say(c,"Opening the app.") }
            .onFailure { say(c, "I couldn't open that app on this phone.") }
    }
}
