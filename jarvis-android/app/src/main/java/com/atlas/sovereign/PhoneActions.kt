package com.atlas.sovereign

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import androidx.compose.runtime.*
import com.atlas.sovereign.core.*
import org.json.JSONArray
import org.json.JSONObject

internal data class Person(val name:String,val aliases:List<String>,val phone:String)
internal data class CallDraft(val person:Person,val via:Channel,val body:String,val expires:Long)
internal class People(c:Context,db:String="voice-people") {
    private val prefs=c.getSharedPreferences(db,Context.MODE_PRIVATE)
    fun list():List<Person> {
        val a=JSONArray(prefs.getString("people","[]") ?: "[]")
        return (0 until a.length()).map {
            val v=a.getJSONObject(it)
            Person(v.getString("name"),v.getString("aliases").split(","),v.getString("phone"))
        }
    }
    private fun write(items:List<Person>) {
        val a=JSONArray()
        for(p in items) a.put(JSONObject().put("name",p.name).put("aliases",p.aliases.joinToString(",")).put("phone",p.phone))
        prefs.edit().putString("people",a.toString()).apply()
    }
    fun add(name:String,nicknames:String,phone:String) {
        val label=name.trim()
        require(label.length in 1..55 && label.none{it.isISOControl() || it in ",،"}) { "Enter one name, up to 55 characters." }
        val number=Bilingual.number(phone)?:error("Enter a valid phone number. Include + and the country code for WhatsApp.")
        val names=(listOf(label)+nicknames.split(',', '،')).map{Bilingual.normalize(it)}.filter{it.isNotEmpty()}.distinct()
        require(names.isNotEmpty() && names.size<=7 && names.all { it.length<=55 && it.any(Char::isLetter) &&
            it.all { ch -> ch.isLetterOrDigit() || ch in " '-" } }) { "Use a name and up to six aliases, separated by commas." }
        val items=list()
        require(items.size<100) { "Remove a person first. The limit is 100." }
        require(items.none { p->p.aliases.any{it in names} }) { "Name already used. Choose a unique nickname." }
        write(items+Person(label,names,number))
    }
    fun remove(person:Person) {write(list()-person)}
    fun find(alias:String):Person? {
        val key=Bilingual.normalize(alias)
        list().singleOrNull{key in it.aliases}?.let{return it}
        return Bilingual.number(alias)?.let{Person(it,emptyList(),it)}
    }
}

internal object PhoneActions {
    private val handler=Handler(Looper.getMainLooper())
    var draft by mutableStateOf<CallDraft?>(null)
        private set
    var waiting by mutableStateOf<Command?>(null)
        private set
    fun clear() { draft=null;waiting=null }
    fun prepare(c:Context,request:Command.Contact) {
        if(!c.unlocked()) return
        clear()
        val person=People(c).find(request.name)
        if(person==null) { Assistant.say(c,"I couldn't match that name. Add the name and number in People.");return }
        if(request.via==Channel.WHATSAPP && Bilingual.international(person.phone)==null) {
            Assistant.say(c,"Use a number with its country code for WhatsApp.");return
        }
        val pending=CallDraft(person,request.via,request.body,SystemClock.elapsedRealtime()+90000)
        draft=pending
        handler.postDelayed({ if(draft===pending) draft=null },90000)
        if (Assistant.host.get()==null) VoiceStandby.prompt(c)
        Assistant.say(c,if (request.via==Channel.CALL) "Review the number, then tap Call in the dialer."
            else "Check the name and number before opening the chat.")
    }
    fun intent(d:CallDraft):Intent {
        val phone=checkNotNull(Bilingual.number(d.person.phone))
        return when(d.via) {
            Channel.CALL -> Intent(Intent.ACTION_DIAL,Uri.fromParts("tel",phone,null))
            Channel.SMS -> Intent(Intent.ACTION_SENDTO,Uri.fromParts("smsto",phone,null)).apply {
                if (d.body.isNotBlank()) putExtra("sms_body",d.body)
            }
            Channel.WHATSAPP -> {
                val international=checkNotNull(Bilingual.international(phone))
                val uri=Uri.Builder().scheme("https").authority("wa.me").appendPath(international)
                if(d.body.isNotBlank()) uri.appendQueryParameter("text",d.body)
                Intent(Intent.ACTION_VIEW,uri.build()).setPackage("com.whatsapp")
            }
        }
    }
    fun confirm(activity:Activity,expected:CallDraft,body:String) {
        if(draft!==expected || !activity.unlocked()) return
        clear()
        if(SystemClock.elapsedRealtime()>=expected.expires) {Assistant.say(activity,"That request expired. Please try again.");return}
        Assistant.stopSpeaking()
        val result=runCatching {
            val i=intent(expected.copy(body=body.trim().take(450)))
            try { activity.startActivity(i) }
            catch(e:ActivityNotFoundException) {
                if(expected.via!=Channel.WHATSAPP) throw e
                activity.startActivity(i.setPackage("com.whatsapp.w4b"))
            }
        }
        if(result.isFailure) Assistant.say(activity,"I couldn't open that app on this phone.")
        else Assistant.show("Ready when you are")
    }
    private val apps=mapOf(
        "whatsapp" to "com.whatsapp","whats app" to "com.whatsapp","واٹس ایپ" to "com.whatsapp","واٹس اپ" to "com.whatsapp",
        "youtube" to "com.google.android.youtube","you tube" to "com.google.android.youtube","یوٹیوب" to "com.google.android.youtube","یو ٹیوب" to "com.google.android.youtube",
        "gmail" to "com.google.android.gm","جی میل" to "com.google.android.gm","maps" to "com.google.android.apps.maps","نقشہ" to "com.google.android.apps.maps","گوگل میپس" to "com.google.android.apps.maps",
        "instagram" to "com.instagram.android","انسٹاگرام" to "com.instagram.android","انسٹا گرام" to "com.instagram.android",
        "telegram" to "org.telegram.messenger","ٹیلی گرام" to "org.telegram.messenger",
        "chrome" to "com.android.chrome","کروم" to "com.android.chrome"
    )
    @Suppress("DEPRECATION")
    private fun app(c:Context,name:String):Intent? {
        val pm=c.packageManager
        return when(name) {
            "photo editor","story editor" -> Intent(c,PhotoActivity::class.java).putExtra("story",name=="story editor")
            "phone","dialer","فون","ڈائلر" -> Intent(Intent.ACTION_DIAL)
            "contacts","رابطے","کانٹیکٹس" -> Intent(Intent.ACTION_VIEW,ContactsContract.Contacts.CONTENT_URI)
            "bluetooth","bluetooth settings","بلیو ٹوتھ","بلوٹوتھ" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "display","brightness","screen brightness","ڈسپلے","روشنی" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "sound","sound settings","volume","آواز" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            "battery settings","بیٹری سیٹنگز" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            "internet","internet settings","انٹرنیٹ" -> Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            "browser","براؤزر" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_BROWSER)
            "gallery","photos","گیلری","تصویریں","تصاویر" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN,Intent.CATEGORY_APP_GALLERY)
            "files","file manager","فائلز" -> Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)
            else -> {
                val known=apps[name]
                if (known!=null) return pm.getLaunchIntentForPackage(known) ?:
                    (if (known=="com.whatsapp") pm.getLaunchIntentForPackage("com.whatsapp.w4b") else null)
                val launcher=Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val found=pm.queryIntentActivities(launcher,0).filter {
                    it.activityInfo.exported && Bilingual.normalize(it.loadLabel(pm).toString())==name
                }.singleOrNull() ?:return null
                Intent.makeMainActivity(ComponentName(found.activityInfo.packageName,found.activityInfo.name))
            }
        }
    }
    fun launch(c:Context,request:Command) {
        if(!c.unlocked()) return
        val activity=Assistant.host.get()
        if(activity==null) {
            waiting=request
            handler.postDelayed({if(waiting===request) waiting=null},90000)
            VoiceStandby.prompt(c)
            Assistant.say(c,"Tap the JARVIS notification to continue.")
            return
        }
        waiting=null
        runCatching {
            when(request) {
                is Command.App -> activity.startActivity(checkNotNull(app(c,request.name)))
                is Command.Timer -> activity.startActivity(Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH,request.seconds).putExtra(AlarmClock.EXTRA_SKIP_UI,false))
                is Command.Studio -> activity.openStudio(request.page)
                else -> return
            }
        }.onSuccess {Assistant.say(c,if(request is Command.Timer)"Opening the timer." else "Opening the app.")}
            .onFailure { Assistant.say(c,"I couldn't open that app on this phone.") }
    }
}
