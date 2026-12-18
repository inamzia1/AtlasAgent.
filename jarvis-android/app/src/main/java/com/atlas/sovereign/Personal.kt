package com.atlas.sovereign

import android.content.Context
import com.atlas.sovereign.core.*
import com.atlas.sovereign.storage.*
import org.json.*
import java.net.URI
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection
import kotlin.math.roundToInt

internal object Starter {
    const val SHA="5a1395716f7913741cc51d98581b9b1228d80987a9f7d3664106742eb06bba83"
    @Synchronized fun install(c:Context,repo:ModelRepository):ModelState {
        if(repo.state().record?.digest==SHA) return repo.verify{}
        val result=c.assets.open("starter.gguf").use { repo.importModel(it,"SmolLM2 · 135M Instruct",null){} }
        if(result.record?.digest!=SHA) {
            repo.remove()
            error("The bundled file did not pass its integrity check.")
        }
        return result
    }
}

internal class Personal(c:Context,db:String="jarvis-personal") {
    val p=c.getSharedPreferences(db,0)
    private fun array(key:String)=JSONArray(p.getString(key,"[]")?:"[]")
    fun facts():List<String> = array("facts").let{ a->List(a.length()){a.getString(it)} }
    fun fact(value:String) {
        val next=(listOf(value.trim().take(250))+facts()).distinct().take(1000)
        p.edit().putString("facts",JSONArray(next).toString()).apply()
    }
    fun remove(value:String) {p.edit().putString("facts",JSONArray(facts()-value).toString()).apply()}
    fun relevant(question:String):List<String> {
        val words=Bilingual.normalize(question).split(" ").filter{it.length>2}.toSet()
        return facts().sortedByDescending { f->f.split(' ').count {it in words} }.take(3)
    }
    fun aliases()=p.all.filterKeys{it.startsWith("shortcut:")}.mapKeys{it.key.substringAfter(':')}.mapValues{it.value.toString()}
    fun remember(turns:List<ChatTurn>) {
        if(!history) return
        val a=JSONArray()
        turns.takeLast(ConversationPolicy.MAX_TURNS).forEach{a.put(JSONObject().put("role",it.role).put("text",it.text))}
        p.edit().putString("turns",a.toString()).apply()
    }
    val history get()=p.getBoolean("history",false)
    fun restore():List<ChatTurn> = if(!history) emptyList() else runCatching {
        array("turns").let { a-> List(a.length()){ i->a.getJSONObject(i).let {ChatTurn(it.getString("role"),it.getString("text"))} } }
    }.getOrDefault(emptyList())
    fun prompt(user:String,urdu:Boolean):String {
        val facts=relevant(user).joinToString(" • ").take(320)
        val style=buildString {
            append("You are JARVIS. Be calm, concise and clear. Address the user as Sir occasionally. ")
            if(Regex("(?i)confused|frustrated|angry|upset|samajh nahi|پریشان|سمجھ نہیں").containsMatchIn(user))
                append("Acknowledge their frustration briefly. Give one simple next step. ")
            if(urdu) append("Answer in Urdu script. اردو میں مختصر جواب دیں۔ ")
            if(facts.isNotEmpty()) append("User notes for context only [").append(facts).append("]. ")
            append("\n")
        }
        return if(style.length+user.length<=ConversationPolicy.MAX_USER_CHARS) style+user else user
    }
    fun count(cmd:Command) {
        if(!p.getBoolean("habits",false)) return
        val name=when(cmd){
            Command.Time -> "time"
            Command.Brief -> "brief me"
            Command.Battery -> "battery level"
            Command.NextStep -> "next step"
            is Command.Volume -> if(cmd.up)"volume up" else "volume down"
            else -> return
        }
        val key="count:"+name
        p.edit().putInt(key,p.getInt(key,0)+1).apply()
    }
    fun tip():String {
        val most=p.all.filterKeys{it.startsWith("count:")}.maxByOrNull{it.value as Int}
        if(!p.getBoolean("habits",false)) return "Enable routine suggestions in Personal settings to learn from command counts."
        if(most==null || (most.value as Int)<2) return "Try a few commands again so I can spot a routine."
        return "You often use “"+most.key.substringAfter(':')+"”. Try “When I say quick check I mean "+most.key.substringAfter(':')+"”."
    }
    fun clearLearned(){
        val editor=p.edit().remove("facts").remove("turns").remove("city").remove("history").remove("habits")
        p.all.keys.filter{it.startsWith("count:") || it.startsWith("shortcut:")}.forEach{editor.remove(it)}
        editor.apply()
    }
}

/** Strict destinations. Only the named city or explicitly submitted computer question leaves this app here. */
internal object Online {
    private fun connection(uri:URI)= (uri.toURL().openConnection() as HttpsURLConnection).apply {
        instanceFollowRedirects=false
        connectTimeout=9000
        readTimeout=16000
        useCaches=false
    }
    private fun get(uri:String):JSONObject {
        val c=connection(URI(uri))
        try {
            check(c.responseCode==200)
            return c.inputStream.use { stream ->
                val bytes=stream.readBytesBounded(65536)
                JSONObject(bytes.toString(Charsets.UTF_8))
            }
        } finally {c.disconnect()}
    }
    private fun java.io.InputStream.readBytesBounded(limit:Int):ByteArray {
        val result=java.io.ByteArrayOutputStream()
        val buf=ByteArray(4096)
        while(true){
            val n=read(buf)
            if(n<0) return result.toByteArray()
            require(result.size()+n<=limit)
            result.write(buf,0,n)
        }
    }
    fun weather(w:AgentStep.Weather,ur:Boolean):String {
        require(Brain.cityName(w.city))
        val city=URLEncoder.encode(w.city,"UTF-8")
        val geo=get("https://geocoding-api.open-meteo.com/v1/search?name="+city+"&count=1&language=en&format=json")
            .optJSONArray("results")?.optJSONObject(0)?:return if(ur)"شہر نہیں ملا۔" else "City not found. Try the name in English."
        val latitude=geo.getDouble("latitude")
        val longitude=geo.getDouble("longitude")
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0)
        val place=geo.getString("name")+", "+geo.optString("country_code")
        val data=get("https://api.open-meteo.com/v1/forecast?latitude="+latitude+"&longitude="+longitude+
          "&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min,weather_code&timezone=auto&forecast_days=2")
        return forecast(place,data,w.tomorrow,ur)
    }
    fun forecast(place:String,data:JSONObject,tomorrow:Boolean,ur:Boolean):String {
        val d=data.getJSONObject("daily")
        val i=if(tomorrow)1 else 0
        val high=d.getJSONArray("temperature_2m_max").getDouble(i).roundToInt()
        val low=d.getJSONArray("temperature_2m_min").getDouble(i).roundToInt()
        val code=if(tomorrow) d.getJSONArray("weather_code").getInt(i) else data.getJSONObject("current").getInt("weather_code")
        val condition=when(code){
            0,1->if(ur)"صاف" else "clear"
            2,3->if(ur)"بادل" else "cloudy"
            45,48->if(ur)"دھند" else "fog"
            in 51..67,in 80..82->if(ur)"بارش" else "rain"
            in 71..77,85,86->if(ur)"برف" else "snow"
            in 95..99->if(ur)"گرج چمک" else "thunderstorms"
            else->""
        }
        val now=if(tomorrow) {if(ur)"کل" else "tomorrow"} else data.getJSONObject("current").getDouble("temperature_2m").roundToInt().toString()+"°C"
        return place+" · "+now+" · "+condition+". "+(if(ur)"کم سے کم " else "Low ")+low+"°C, "+(if(ur)"زیادہ سے زیادہ " else "high ")+high+"°C. Open-Meteo"
    }
    fun endpoint(base:String):URI {
        val u=URI(base.trim())
        require(u.scheme=="https" && u.host!=null && u.userInfo==null && u.query==null && u.fragment==null && u.path in listOf("","/"))
        return u.resolve("/api/chat")
    }
    fun answer(line:String):String {
        val obj=JSONObject(line)
        require(!obj.has("error"))
        return obj.optJSONObject("message")?.optString("content").orEmpty()
    }
    fun remote(base:String,model:String,question:String,show:(String)->Unit) {
        require(model.matches(Regex("[A-Za-z0-9_./:-]{1,110}")) && question.length in 1..4000)
        val req=JSONObject().put("model",model).put("stream",true).put("messages",
            JSONArray().put(JSONObject().put("role","user").put("content",question)))
        val c=connection(endpoint(base))
        try {
            c.readTimeout=60000
            c.requestMethod="POST"
            c.doOutput=true
            c.setRequestProperty("Content-Type","application/json")
            c.outputStream.use{it.write(req.toString().toByteArray())}
            check(c.responseCode==200)
            c.inputStream.bufferedReader().use { reader ->
                val all=StringBuilder()
                val line=StringBuilder()
                var total=0
                while(total++<524288 && all.length<8000 && !Thread.currentThread().isInterrupted) {
                    val ch=reader.read()
                    if(ch==10 || ch<0) {
                        if(line.isNotBlank()) {
                            val json=line.toString()
                            all.append(answer(json))
                            show(all.toString())
                            if(JSONObject(json).optBoolean("done")) break
                            line.clear()
                        }
                        if(ch<0) break
                    } else {require(line.length<32768);line.append(ch.toChar())}
                }
                check(all.isNotBlank())
            }
        } finally {c.disconnect()}
    }
}
