package com.atlas.sovereign

import android.content.Context
import android.media.*
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.*
import java.util.Locale
import java.util.concurrent.Executors

/** Voice selection is explicit. Only installed offline system voices are used.
 * A fixed set of synthesized clips covers common phrases without a system voice. */
internal object Speak {
    private data class Line(val id:String,val en:String,val ur:String)
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private var engine:TextToSpeech?=null
    private var installed=emptySet<android.speech.tts.Voice>()
    private var dictionary=emptyMap<String,Line>()
    private var byId=emptyMap<String,Line>()
    private lateinit var app:Context
    var auto by mutableStateOf(true)
        private set
    var audible by mutableStateOf(false)
        private set
    var urdu by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
    @Volatile private var serial=0L
    @Volatile private var until=0L
    val speaking get()=SystemClock.elapsedRealtime()<until
    private val clock=Regex("""^(\d{1,2}):(\d\d)$""")
    private val battery=Regex("""Battery is at (\d{1,3}) percent\.""")
    private val containsUr=Regex("""[\u0600-\u06FF]""")
    private fun end(ticket:Long) {
        if(serial==ticket) {until=SystemClock.elapsedRealtime()+400L;audible=false}
    }
    fun init(c:Context) {
        if(::app.isInitialized) return
        app=c.applicationContext
        auto=app.getSharedPreferences("voice",0).getBoolean("auto",true)
        urdu=app.getSharedPreferences("voice",0).getBoolean("urdu",false)
        val entries=app.assets.open("responses.tsv").bufferedReader().useLines { rows ->
            rows.filter{it.isNotBlank()}.map { line -> line.split('\t').let { Line(it[0],it[1],it[2]) } }.toList()
        }
        dictionary=entries.associateBy { it.en }
        byId=entries.associateBy { it.id }
        engine=TextToSpeech(app) { state ->
            main.post {
                val t=engine ?: return@post
                if(state==TextToSpeech.SUCCESS) {
                    t.setOnUtteranceProgressListener(object:UtteranceProgressListener(){
                        override fun onStart(id:String?) {}
                        override fun onDone(id:String?) { main.post { end(id?.toLongOrNull()?:-1L) } }
                        override fun onError(id:String?) { main.post {
                            if(serial.toString()==id) {
                                end(serial)
                                problem="Speech failed. Check your offline Android voice settings."
                            }
                        } }
                    })
                    refreshVoices()
                }
            }
        }
    }
    fun refreshVoices() {
        installed=runCatching {engine?.voices.orEmpty().filter{!it.isNetworkConnectionRequired && "notInstalled" !in it.features.orEmpty()}.toSet()}.getOrDefault(emptySet())
    }
    fun language(c:Context,value:Boolean) {
        init(c)
        stop()
        auto=false
        urdu=value
        app.getSharedPreferences("voice",0).edit().putBoolean("auto",false).putBoolean("urdu",value).apply()
        problem=null
        refreshVoices()
    }
    fun automatic(c:Context) {
        language(c,false)
        auto=true
        app.getSharedPreferences("voice",0).edit().putBoolean("auto",true).apply()
    }
    private fun tune(player:TextToSpeech){
        val p=Personal(app).p
        player.setSpeechRate(p.getFloat("rate",1f))
        player.setPitch(p.getFloat("pitch",1f))
    }
    // A speech ticket is invalidated by mute, a new turn, or the lock screen.
    class Stream(private val c:Context) {
        private var ticket=serial
        private var spoken=0
        fun feed(text:String,final:Boolean):Boolean {
            if(ticket!=serial || !c.unlocked()) return true
            val player=engine?:return false
            val full=text.trim().take(1450)
            val end=if(final) full.length else full.lastIndexOfAny(charArrayOf('.','?','!','۔','؟','\n'))+1
            if(end<=spoken || !final && end-spoken<20) return spoken>0
            val next=full.substring(spoken,end).trim()
            if(next.isBlank()) return spoken>0
            val lang=if(containsUr.containsMatchIn(next)) "ur" else "en"
            val v=installed.filter{it.locale.language==lang}.maxByOrNull{it.quality}?:return spoken>0
            if(spoken==0) stop()
            ticket=++serial
            tune(player)
            if(player.setVoice(v)!=TextToSpeech.SUCCESS ||
                player.speak(next,TextToSpeech.QUEUE_ADD,null,ticket.toString())!=TextToSpeech.SUCCESS) return spoken>0
            until=SystemClock.elapsedRealtime()+90000
            audible=true
            spoken=end
            return true
        }
    }
    fun stop() {
        audible=false
        serial++
        until=0L
        engine?.stop()
    }
    fun local(text:String,replyUr:Boolean=urdu):String {
        if(!replyUr) return text
        if (text.contains("  ") && clock.matches(text.substringBefore("  "))) {
            return local(text.substringBefore("  "),true)+" "+local(text.substringAfter("  "),true)
        }
        dictionary[text]?.let{return it.ur}
        battery.matchEntire(text)?.let{return "بیٹری "+it.groupValues[1]+" فیصد ہے۔"}
        if(clock.matches(text)) return "اس وقت "+text+" بجے ہیں۔"
        if(text.startsWith("New message in ")) return text.removePrefix("New message in ").trimEnd('.')+" میں نیا پیغام آیا ہے۔"
        if(text.startsWith("Reply handed to ")) return "جواب ایپ کو دے دیا گیا۔"
        if(text=="Dismissal requested.") return "اطلاع ہٹانے کی درخواست کر دی۔"
        return text
    }
    fun clips(text:String):List<String> {
        if (text.contains("  ") && clock.matches(text.substringBefore("  "))) {
            return clips(text.substringBefore("  "))+clips(text.substringAfter("  "))
        }
        dictionary[text]?.let{return listOf(it.id)}
        battery.matchEntire(text)?.let { return listOf("battery","n"+it.groupValues[1],"percent") }
        clock.matchEntire(text)?.let { return listOf("time","n"+it.groupValues[1].toInt(),"hours","n"+it.groupValues[2].toInt(),"minutes") }
        if(text.startsWith("New message in ")) return listOf("message")
        return emptyList()
    }
    fun play(c:Context,text:String,preferUr:Boolean=urdu) {
        init(c)
        if(!c.unlocked()) return
        stop()
        audible=true
        val ticket=serial
        var phrase=local(text,preferUr)
        val inUr=containsUr.containsMatchIn(phrase)
        val lang=if(inUr) "ur" else "en"
        val preferred=if(inUr) "PK" else "US"
        val voice=installed.filter{it.locale.language==lang}.maxByOrNull{it.quality+(if(it.locale.country==preferred) 500 else 0)}
        until=SystemClock.elapsedRealtime()+90000
        problem=null
        val player=engine
        if(voice!=null && player!=null) {
            if(!inUr && clock.matches(phrase)) phrase="It's "+phrase+"."
            val ok=runCatching {
                tune(player)
                player.setVoice(voice)==TextToSpeech.SUCCESS &&
                    player.speak(phrase.take(1450),TextToSpeech.QUEUE_FLUSH,null,ticket.toString())==TextToSpeech.SUCCESS
            }.getOrDefault(false)
            if(ok) return
        }
        val ids=clips(text)
        if(ids.isEmpty()) {
            problem=if(inUr) "Install an offline Urdu text-to-speech voice for custom text. عام جوابات دستیاب ہیں۔"
                else "Install an offline English voice in Android to hear custom text."
        }
        worker.execute {
            if(ticket!=serial) return@execute
            val okay=runCatching { render(if(ids.isEmpty()) listOf("review") else ids,lang,ticket) }.isSuccess
            main.post {
                if(serial==ticket && !okay) problem="Audio playback failed. Check media volume."
                end(ticket)
            }
        }
    }
    private fun render(ids:List<String>,lang:String,ticket:Long) {
        val fmt=AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(16000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        val buffer=AudioTrack.getMinBufferSize(16000,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT)
        val audio=AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(fmt).setBufferSizeInBytes(maxOf(8000,buffer)).setTransferMode(AudioTrack.MODE_STREAM).build()
        try {
            val p=Personal(app).p
            runCatching{audio.playbackParams=PlaybackParams().setSpeed(p.getFloat("rate",1f)).setPitch(p.getFloat("pitch",1f))}
            audio.play()
            var bytes=0
            val block=ByteArray(3200)
            for(id in ids) app.assets.open("spoken/"+lang+"/"+id+".pcm").use { input ->
                while(ticket==serial && app.unlocked()) {
                    val n=input.read(block)
                    if(n<=0) break
                    var i=0
                    while(i<n && ticket==serial) {
                        val written=audio.write(block,i,n-i)
                        check(written>0)
                        i+=written;bytes+=written
                    }
                }
            }
            val end=SystemClock.elapsedRealtime()+1600L
            while(ticket==serial && audio.playbackHeadPosition<bytes/2 && SystemClock.elapsedRealtime()<end) Thread.sleep(25)
        } finally {
            runCatching { audio.pause();audio.flush() }
            audio.release()
        }
    }
}
