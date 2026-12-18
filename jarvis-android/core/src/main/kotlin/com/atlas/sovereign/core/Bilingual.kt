package com.atlas.sovereign.core

import java.text.Normalizer
import java.util.Locale

enum class Channel { CALL, SMS, WHATSAPP }

/** Speech, typed commands and chosen aliases use the same normalization. No approximate recipient matches. */
object Bilingual {
    private val marks = Regex("""[\u064B-\u065F\u0670\u0640\u200B-\u200F\u202A-\u202E\u2066-\u2069]""")
    private val spaces = Regex("""\s+""")
    private val urdu = Regex("""[\u0600-\u06FF]""")
    private val roman = Regex("""\b(lagao|bajay|bajey|mausam|sikhao|ammi|utha|subah|yaad|kitni|kitna|kya|kitne|meri|mera|mujhe|kholo|khol|krdo|karo|kro|chalao|parho|sunao|batao|btao|waqt|salam|kaise|kayse|aap|bhejo|bajay|baje|band karo|zara)\b""")
    fun usesUrdu(s:String) = urdu.containsMatchIn(s) || roman.containsMatchIn(s.lowercase(Locale.ROOT))
    fun normalize(input:String): String {
        val raw=Normalizer.normalize(input,Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .replace('ك','ک').replace('ي','ی').replace('ى','ی').replace('ه','ہ').replace('’','\'')
        return raw.replace(marks,"").map { ch ->
            when {
                ch.isDigit() -> ch.digitToInt().digitToChar()
                ch in "۔،؟!,?؛." -> ' '
                else -> ch
            }
        }.joinToString("").replace(spaces," ").trim()
    }
    private val digits=mapOf("zero" to "0","oh" to "0","صفر" to "0","زیرو" to "0",
        "one" to "1","ایک" to "1","aik" to "1","ek" to "1","two" to "2","دو" to "2","do" to "2",
        "three" to "3","تین" to "3","teen" to "3","four" to "4","چار" to "4","char" to "4",
        "five" to "5","پانچ" to "5","paanch" to "5","six" to "6","چھ" to "6","چھے" to "6",
        "seven" to "7","سات" to "7","saat" to "7","eight" to "8","آٹھ" to "8","aath" to "8",
        "nine" to "9","نو" to "9","nau" to "9","plus" to "+","پلس" to "+")
    fun number(input:String):String? {
        if(input.length !in 3..150 || input.any {it in ",;#*:/\n،؛"}) return null
        val tokens=normalize(input).replace(Regex("""[-()]""")," ").split(spaces)
        val value=buildString {
            for(t in tokens) {
                if(t.all{it in '0'..'9'||it=='+'}) append(t)
                else append(digits[t]?:return null)
            }
        }.replaceFirst(Regex("^00"),"+")
        return value.takeIf { Regex("""(?:[0-9]{3,15}|\+[1-9][0-9]{6,14})""").matches(it) }
    }
    fun international(input:String):String? {
        val n=number(input)?:return null
        return when {
            n.startsWith("+") -> n.drop(1)
            n.matches(Regex("03[0-9]{9}")) -> "92"+n.drop(1)
            n.matches(Regex("923[0-9]{9}")) -> n
            else -> null
        }
    }
    private val known = mapOf(
        PhoneTool.CAMERA to "camera|camera app|کامرا|کیمرہ|کیمرے|کیمرا|کیمارہ|کیمر|kamera",
        PhoneTool.CALCULATOR to "calculator|کیلکولیٹر|کیلکولیٹر ایپ|کیلکلیٹر|کلکولیٹر|کیلکولٹر",
        PhoneTool.CLOCK to "clock|alarms|alarm|گھڑی|الارم|ghari",
        PhoneTool.CALENDAR to "calendar|کیلنڈر|کیلنڈر ایپ|کلینڈر",
        PhoneTool.SETTINGS to "settings|setting|phone settings|سیٹنگ|سیٹنگز|سیٹنگس|ترتیبات|فون کی سیٹنگز",
        PhoneTool.WIFI to "wi fi|wifi|wi-fi|wi-fi settings|wifi settings|وائی فائی|وائی فائی سیٹنگز|وای فای",
        PhoneTool.MESSAGES to "messages|sms|messaging|میسجز|پیغامات|ایس ایم ایس"
    ).flatMap { (tool,values) -> values.split('|').map { it to tool } }.toMap()
    private val openings=Regex("""^(?:open|launch|start|show me|go to|bring up|turn on|اوپن کرو|کھولو) (?:the |my )?(.+)$""")
    private val endings=Regex("""^(.+?) (?:کو |ko )?(?:کھولو|کھول دو|کھولیں|کھول دینا|کھول دے|کھول دیجئے|کھول دیجیے|چلاؤ|چلا دو|اوپن کرو|اوپن کر دو|اوپن کریں|kholo|khol do|khol dena|khol dein|khol do na|open karo|open kro|open kar do|chalao|chala do)$""")
    fun launch(name:String):Command {
        val clean=name.removeSuffix(" app").removeSuffix(" ایپلیکیشن").trim()
        if(clean in setOf("code studio","studio","کوڈ سٹوڈیو","کوڈ اسٹوڈیو","سٹوڈیو")) return Command.Studio(0)
        return known[clean]?.let{Command.Open(it)} ?: if (clean.length in 1..55) Command.App(clean) else Command.Unknown
    }
    private val prefixes=Regex("""^(?:hey jarvis |jarvis |جاروس |جارویس |ہیلو جاروس |hi jarvis |please |kindly |could you |would you |will you |can you |i want you to |i'd like to |for me |ذرا |زرا |براہ کرم |پلیز |میرے لیے |میرے لئے |مجھے |zara |please mujhe |mere liye |mujhe )""")
    private val suffixes=Regex(""" (?:please|for me|right now|thanks|ابھی|پلیز|ذرا|میرے لیے)$""")
    private val forbidden=Regex("""(?:^| )(?:don't|dont|do not|never|not|except|cancel the|مت|نہیں|نہ|نہ کرو|mat|nahi|nahin)(?: |$)""")
    private val callFront=Regex("""^(?:call|dial|phone|ring|make a call to|place a call to|give a call to|فون کرو|کال کرو) (.+)$""")
    private val callBack=Regex("""^(.+?) (?:کو |پر |سے |ko |par |pe )?(?:کال|فون|ڈائل|phone|call|dial) (?:کرو|کر دو|کرنا|کر دیں|کر دیجئے|کر دیجیے|کریں|لگاؤ|لگا دو|ملاؤ|karo|kro|krdo|kar do|laga do|lagao|mila do|karna)$""")
    private val whatsapp="(?:whats ?app|wa|واٹس آپ|واٹس اپ|واٹز ایپ|واتس ایپ|واٹساپ|واٹس ایپ|واٹس اپ|واٹسایپ|واٹساپ|واٹسپ|واٹسیپ|واٹ سپ|واٹس اپپ)"
    private val chatFront=Regex("""^(?:open |show |start |go to )?(?:a |the |my )?($whatsapp|sms|text|messages?) (?:chat |conversation )?(?:with |for |to )?(.+)$""")
    private val chatEnd=Regex("""^(?:open |show |start |go to )?(.+?)(?:'s| کی| کیلیے| کا| ko| ki| ka)? ($whatsapp|sms|میسج|پیغام|چیٹ|chat)(?: (?:chat|چیٹ|conversation|میسج|پر چیٹ))?$""")
    private val chatWith=Regex("""^(?:open |show |start )?(?:a |my )?(?:chat|conversation) with (.+?)(?: on ($whatsapp|sms))?$""")
    private val chatUrdu=Regex("""^($whatsapp|ایس ایم ایس|sms) (?:پر|پہ|میں|par|pe|mein) (.+?) (?:کی |کا |ki |ka )?(?:چیٹ|chat|میسج)$""")
    private val whats=Regex("^$whatsapp$")
    private fun contact(s:String):Command.Contact? {
        fun person(via: Channel,name:String,body:String=""):Command.Contact? {
            val label=name.removeSuffix(" on the phone").trim()
            if(label.length !in 1..150 || label in setOf("chat","a chat","چیٹ","with","a message","to","message","me","it") ||
                label.any {it in "*#;:/"} || body.length>450) return null
            return Command.Contact(via,label,body)
        }
        for(r in listOf(callFront,callBack)) r.matchEntire(s)?.let {return person(Channel.CALL,it.groupValues[1])}
        Regex("""^give (.+?) a call$""").matchEntire(s)?.let {return person(Channel.CALL,it.groupValues[1])}
        val t=(endings.matchEntire(s)?.groupValues?.get(1)?:s)
            .removePrefix("send a ").removePrefix("send ").removePrefix("the ")
        if (whats.matches(t) || t in setOf("whats app","sms","text","messages","message","پیغام")) return null
        val target=t.substringBefore(" saying ").substringBefore(" کہ ")
        val body=if(target==t) "" else t.removePrefix(target).removePrefix(" saying ").removePrefix(" کہ ").trim()
        fun route(marker:String)=if(whats.matches(marker)|| marker in setOf("chat","چیٹ","")) Channel.WHATSAPP else Channel.SMS
        chatUrdu.matchEntire(target)?.let {return person(route(it.groupValues[1]),it.groupValues[2],body)}
        chatWith.matchEntire(target)?.let {return person(route(it.groupValues[2]),it.groupValues[1],body)}
        chatFront.matchEntire(target)?.let {
            if (it.groupValues[2] in setOf("app","settings","open","کھولو","چیٹ","chat")) return null
            return person(route(it.groupValues[1]),it.groupValues[2],body)
        }
        if (t!=s || s.startsWith("open ") || s.startsWith("show ") || s.startsWith("start "))
            chatEnd.matchEntire(target)?.let {return person(route(it.groupValues[2]),it.groupValues[1],body)}
        return null
    }
    private val timeUnits=Regex("""^(?:set (?:a |an )?(?:timer for )?|start (?:a )?(?:timer for )?)?(\d{1,3}|[a-z]+|[\u0600-\u06ff]+) (minutes?|seconds?|منٹ|سیکنڈ|minut|minute)(?: (?:کا |ka )?(?:timer|ٹائمر))?(?: (?:لگاؤ|لگا دو|چلاؤ|lagao|laga do|start karo))?$""")
    // Tolerate a single transcription error in an information word only. This matcher
    // never picks a contact, opens an app, or changes device state.
    private fun near(a:String,b:String):Boolean {
        if(a==b) return true
        if(minOf(a.length,b.length)<4 || kotlin.math.abs(a.length-b.length)>1) return false
        var i=0;var j=0;var edits=0
        while(i<a.length && j<b.length) {
            if(a[i]==b[j]) {i++;j++;continue}
            if(++edits>1) return false
            if(a.length>=b.length) i++
            if(b.length>=a.length) j++
        }
        return edits+(a.length-i)+(b.length-j)<=1
    }
    private val actionWords=setOf("open","launch","call","text","phone","message","reply","send","set","timer","alarm",
        "کھول","کھولو","بند","چلاؤ","واٹس","کال","فون","بھیجو","میسج","پیغام","جواب","الارم","ٹائمر","لگاؤ","کرو","کہو",
        "کھولیں","پڑھو","kholo","karo","lagao","bhejo","chalao","after","then","and","اور","پھر")
    private fun information(s:String):Command? {
        val words=s.split(' ')
        if (words.size !in 2..9 || words.any{it in actionWords && it!="فون"}) return null
        val set=words.toSet()
        fun has(vararg terms:String)=terms.any{it in set}
        fun keyword(vararg terms:String)=terms.any{b -> words.any{a -> near(a,b)}}
        val time=has("وقت","ٹائم","وقتہ","time","waqt","بجے","baje","بج","بجےہیں","bajay") || s.contains("کیاوقت")
        val power=keyword("بیٹری","بیٹریاں","battery","battary","بیٹریکی","چارج") || s.contains("بیٹری")
        if(time && power) return null
        val asking=has("کتنا","کتنی","کتنے","کیا","بتاؤ","بتائیں","بتاو","بتا","بتاوں","بتائے","باقی","کتنیہے","how","what","what's","tell","check","remaining","left","kitni","kitna","kitne","batao","btao","kya","percentage","level","ابھی") ||
            s.contains("کتنی") || s.contains("کتنے") || s.contains("کیاوقت")
        if(asking && power) return Command.Battery
        if(asking && time) return Command.Time
        if(words.size<=5 && (has("کیسے","کیسی","kaise","kaisay") && has("آپ","اپ","تم","aap","tum") ||
            has("السلام","اسلام","سلام") && has("علیکم","علیقم","علیکمُ") ||
            has("آپ","اپ","تم") && has("حال","خیریت"))) return Command.Greeting
        return null
    }
    fun command(raw:String):Command {
        if(raw.length !in 1..500 || raw.contains("[unk]",true) || raw.any{it=='\n'||it=='\r'}) return Command.Unknown
        var s=normalize(raw)
        if(s.isEmpty()) return Command.Unknown
        if(s=="jarvis" || VoiceCommands.isWake(s) || s=="جاروس" || s=="جارویس") return Command.Wake
        repeat(5){s=s.replaceFirst(prefixes,"").replace(suffixes,"")}
        if(s.startsWith("reply ")||s.startsWith("ask ")) return VoiceCommands.parse(s)
        for (prefix in listOf("جواب دو کہ ","جواب دو ","جواب میں لکھو ","جواب بھیجو ","jawab do ","reply karo ")) {
            if(s.startsWith(prefix)) return Command.Reply(s.removePrefix(prefix).take(450))
        }
        for (prefix in listOf("پوچھو ","بتاؤ کہ ","batao ke ","explain ")) {
            if(s.startsWith(prefix)) return Command.Ask(s.removePrefix(prefix))
        }
        if(forbidden.containsMatchIn(s)) return Command.Unknown
        val plain=VoiceCommands.parse(s)
        if(plain!=Command.Unknown) return plain
        when(s) {
            "hello","hi","hey","good morning","good evening","how are you","how are you doing","salam","assalamualaikum","assalam o alaikum","aap kaise hain","kaise ho","السلام علیکم","سلام","ہیلو","اسلام علیکم","کیسے ہو","آپ کیسے ہیں","آپ کیسے ہے","آپ کا کیا حال ہے" -> return Command.Greeting
            "urdu","speak urdu","speak in urdu","switch to urdu","اردو میں بولو","اردو میں بات کرو","اردو","urdu mein bolo","urdu main bolo" -> return Command.Language(true)
            "english","speak english","speak in english","switch to english","انگلش میں بولو","انگریزی میں بات کرو","انگریزی","انگلش","english mein bolo" -> return Command.Language(false)
            "brief me","daily briefing","time and battery","میرا حال بتاؤ","وقت اور بیٹری بتاؤ","waqt aur battery batao" -> return Command.Brief
            "help me","what can i say","مدد","کیا کر سکتے ہو","تم کیا کر سکتے ہو","madad" -> return Command.Help
            "how much battery do i have","check my battery","how much charge is left","battery percentage","how much battery is remaining","battery kitni hai","battery batao","میری بیٹری کتنی ہے","بیٹری کتنی ہے","بیٹری بتاؤ","بیٹری کتنی باقی ہے","بیٹری","بیٹری لیول","میری بیٹری کتنی باقی ہے" -> return Command.Battery
            "what's the time now","what is the current time","tell me what time it is","tell me the current time","give me the time","waqt batao","waqt btao","time batao","time kya hai","kitne baje hain","kitne bajay hain","کیا وقت ہے","ابھی کیا وقت ہے","ابی کیا وقت ہے","کتنے بجے ہیں","ابھی کتنے بجے ہیں","وقت کیا ہے","ٹائم کیا ہے","وقت بتاؤ","وقت بتاو","ٹائم بتاؤ","ٹائم بتاو","وقت بتائیں","ٹائم بتائیں","وقت","ٹائم" -> return Command.Time
            "read out my messages","read my texts","read new messages","کیا کوئی میسج آیا ہے","میرے پیغامات پڑھو","پیغامات پڑھو","میرے میسج پڑھو","میسج پڑھو","میسجز پڑھو","میرے میسجز سناؤ","میرے میسجز پڑھو","messages parho","mere messages parho","mere messages sunao","messages sunao" -> return Command.Read(true)
            "read the most recent message","آخری پیغام پڑھو","آخری میسج پڑھو","تازہ ترین پیغام پڑھو","latest message parho" -> return Command.Read(true,1)
            "نوٹیفیکیشن پڑھو","نوٹیفکیشن پڑھو","نوٹیفیکیشنز پڑھو","notifications parho","notifications sunao" -> return Command.Read(false)
            "اگلا قدم","اگلا کام","اگلا قدم کیا ہے","agla kaam","what's next on my list" -> return Command.NextStep
            "turn the volume up","increase volume","increase the volume","turn up the volume","volume up","آواز بڑھاؤ","آواز تیز کرو","awaz barhao","volume barhao" -> return Command.Volume(true)
            "turn the volume down","decrease volume","lower the volume","turn down the volume","volume down","آواز کم کرو","awaz kam karo","volume kam karo" -> return Command.Volume(false)
            "pause the music","stop the music","stop music","گانا روکو","موسیقی روکو","میوزک بند کرو","گانا بند کرو","gana roko","music band karo" -> return Command.Media(Playback.PAUSE)
            "play the music","resume the music","گانا چلاؤ","میوزک چلاؤ","موسیقی چلاؤ","gana chalao","music chalao" -> return Command.Media(Playback.RESUME)
            "play the next song","اگلا گانا","اگلا گانا چلاؤ","agla gana" -> return Command.Media(Playback.NEXT)
            "last song","play the previous song","پچھلا گانا","pichla gana" -> return Command.Media(Playback.PREVIOUS)
            "stop voice standby","stop listening to me","سننا بند کرو","سننا بند کر دو","مائیک بند کرو","مائیک بند کر دو","sunna band karo","mic band karo" -> return Command.Stop
            "cancel that","stop that","رہنے دو","منسوخ کرو","کینسل","cancel karo","rehne do" -> return Command.Cancel
            "read my screen","read screen","show screen","سکرین پڑھو","سکرین پڑھ دو","اسکرین پڑھو","میری سکرین پڑھو","screen parho" -> return Command.Studio(2)
            "code studio","open code studio","کوڈ سٹوڈیو" -> return Command.Studio(0)
        }
        information(s)?.let { return it }
        if(s.contains("timer") || s.contains("ٹائمر")) timeUnits.matchEntire(s)?.let {
            val n=it.groupValues[1]
            val count=n.toIntOrNull() ?: digits[n]?.toIntOrNull() ?: mapOf("ten" to 10,"دس" to 10,"das" to 10,"fifteen" to 15,"پندرہ" to 15,"thirty" to 30,"تیس" to 30)[n]
            if(count!=null) {
                val sec=count*(if(it.groupValues[2] in setOf("second","seconds","سیکنڈ")) 1 else 60)
                if(sec in 1..86400) return Command.Timer(sec)
            }
        }
        if(s.contains(" and ") || s.contains(" اور ") || s.contains(" پھر ") || s.contains(" then ")) return Command.Unknown
        if (Regex("^"+whatsapp+" (?:کھول|کھولو|کھولیں|چلاؤ|کھول دو|اوپن کرو)$").matches(s)) return Command.App("whatsapp")
        if(s in setOf("open whatsapp","open whats app","واٹس ایپ کھولو","واٹس اپ کھولو","واٹس ایپ کھول دو","واٹس اپ کھول دو")) return Command.App("whatsapp")
        contact(s)?.let{return it}
        (openings.matchEntire(s) ?: endings.matchEntire(s))?.let {return launch(it.groupValues[1])}
        if(s.startsWith("what ") || s.startsWith("how ") || s.startsWith("why ") || s.startsWith("who ") ||
            s.startsWith("where ") || s.startsWith("when ") || s.startsWith("کیا ") || s.startsWith("کیسے ") ||
            s.endsWith(" کیا ہے") || s.endsWith(" کیوں ہے") || s.endsWith(" kya hai")) return Command.Ask(s)
        return Command.Unknown
    }
}
