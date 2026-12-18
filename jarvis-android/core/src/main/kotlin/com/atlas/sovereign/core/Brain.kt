package com.atlas.sovereign.core

import java.time.ZonedDateTime

/** No URLs, generated text, documents or notifications are accepted as tool programs. */
sealed interface AgentStep {
    data class Tool(val command:Command):AgentStep
    data class Chat(val input:String):AgentStep
    data class Question(val slot:Slot,val original:String=""):AgentStep
    data class Alarm(val hour:Int,val minute:Int,val tomorrow:Boolean,val today:Boolean=false):AgentStep {
        fun next(now:ZonedDateTime):ZonedDateTime? {
            val date=now.toLocalDate().plusDays(if(tomorrow) 1 else 0)
            var time=date.atTime(hour,minute).atZone(now.zone)
            if(!time.isAfter(now) && !tomorrow && !today) time=date.plusDays(1).atTime(hour,minute).atZone(now.zone)
            return time.takeIf{it.isAfter(now) && it.hour==hour && it.minute==minute}
        }
    }
    data class Weather(val city:String,val tomorrow:Boolean):AgentStep
    data class Remember(val fact:String):AgentStep
    data class Recall(val query:String):AgentStep
    data class Learn(val phrase:String,val means:String):AgentStep
    data class Explain(val line:String):AgentStep
    data object Python:AgentStep
    data object Habits:AgentStep
    data object Progress:AgentStep
}
enum class Slot { CITY, CALL, CONTACT, TIME, PERIOD, ASSIGNMENT, QUIZ, RETRY }

object Brain {
    private val intro=Regex("""^(?:(?:hey jarvis|jarvis|جاروس|جارویس|ہیے جاروس|please|kindly|can you|could you|would you|i need you to|i'd like you to|i want you to|do me a favor|زرا|ذرا|براہ کرم|zara|mujhe|مجھے) )+""")
    private val neg=Regex("""(?:^| )(?:don't|dont|do not|never|not|avoid|mat|nahi|nahin|نہیں|مت|نہ)(?: |$)""")
    private val sep=Regex(""" (?:and then|and|then|aur phir|aur|phir|اور پھر|اور|پھر) """)
    private val tomorrow=Regex("""(?<![\p{L}\p{N}])(tomorrow|kal|کل)(?![\p{L}\p{N}])""")
    private val today=Regex("""(?<![\p{L}\p{N}])(today|aaj|آج)(?![\p{L}\p{N}])""")
    private val morning=Regex("""(?<![\p{L}\p{N}])(a ?m|morning|subah|subha|صبح|سویرے)(?![\p{L}\p{N}])""")
    private val night=Regex("""(?<![\p{L}\p{N}])(p ?m|evening|night|afternoon|tonight|shaam|sham|raat|رات|شام|دوپہر)(?![\p{L}\p{N}])""")
    private val days=Regex("""(?<![\p{L}\p{N}])(monday|tuesday|wednesday|thursday|friday|saturday|sunday|daily|every|roz|روز|next week|weekend|پرسوں|parson)(?![\p{L}\p{N}])""")
    private val hours=listOf("one aik ek ایک","two do دو","three teen تین","four char چار","five paanch پانچ","six chay چھ","seven saat سات","eight aath آٹھ","nine nau نو","ten das دس","eleven gyarah گیارہ","twelve barah بارہ")
    private val weather=Regex("""(?<![\p{L}\p{N}])(weather|mausam|mosam|موسم|forecast|temperature|درجہ حرارت)(?![\p{L}\p{N}])""")
    private val validCity=Regex("""[\p{L}\p{M}][\p{L}\p{M} '\-]{1,54}""")
    private val rawData=Regex("""^(reply |jawab do |جواب |ask |explain |پوچھو |بتاؤ کہ |batao ke )| saying | کہ """)
    private val reserved=setOf("stop listening","cancel","never mind","stop standby","stop","cancel karo","سننا بند کرو","mic band karo")
    private val memory=Regex("""^(?:remember(?: that)?|yaad rakho(?: ke)?|یاد رکھو(?: کہ)?) (.+)$""")
    private val teach=Regex("""^(?:when i say|whenever i say|correct|jab main kahun|جب میں کہوں) (.{2,48}?) (?:do this |i mean |means |to |then |matlab |تو |=> )(.+)$""")
    private val alarmWords=Regex("""(?<![\p{L}\p{N}])(alarm|wake me|wake up|wake us|utha do|utha dena|uthana|jaga dena|jaga do|jagana|الارم|اٹھا دینا|اٹھاؤ|جگا دینا|جگانا|جگا دو)(?![\p{L}\p{N}])""")
    fun clean(text:String)=Bilingual.normalize(text).replaceFirst(intro,"").removeSuffix(" please").trim()
    fun cityName(text:String)=validCity.matches(text) && !sep.containsMatchIn(text) && text.split(" ").size<=5
    fun plan(input:String,city:String="",aliases:Map<String,String> = emptyMap(),pending:AgentStep.Question?=null):List<AgentStep> {
        val s=clean(input)
        if(s.isBlank() || input.length>500 || "[unk]" in s || input.any{it=='\n'||it=='\r'}) return listOf(AgentStep.Question(Slot.RETRY))
        if(s in reserved || Bilingual.command(s) in listOf(Command.Cancel,Command.Stop))
            return listOf(AgentStep.Tool(if(s=="stop") Command.Cancel else Bilingual.command(s)))
        if(rawData.containsMatchIn(s)) return listOf(single(s,input,city))
        memory.matchEntire(s)?.let {return listOf(AgentStep.Remember(it.groupValues[1].take(250)))}
        teach.matchEntire(s)?.let {
            val (key,value)=it.destructured
            val target=planLiteral(value,city)
            return if(key !in reserved && Bilingual.command(key)==Command.Unknown && key !in aliases.values &&
                target.all {step->step is AgentStep.Tool && quick(step.command)} && !neg.containsMatchIn(value))
                listOf(AgentStep.Learn(key,value)) else listOf(AgentStep.Explain("Choose a new phrase for a simple phone shortcut."))
        }
        if(neg.containsMatchIn(s)) return listOf(AgentStep.Chat(input))
        if(s in aliases) return planLiteral(aliases.getValue(s),city)
        if(pending!=null) {
            if(pending.slot==Slot.PERIOD && (morning.matches(s)||night.matches(s))) return listOf(alarm(pending.original+" "+s))
            if(pending.slot==Slot.TIME && Regex("""\d|one|two|three|four|five|six|seven|eight|nine|ten|گیارہ|سات""").containsMatchIn(s))
                return listOf(alarm(pending.original+" "+s))
            if(pending.slot==Slot.QUIZ && s in setOf("5","five","پانچ","paanch","4","6","23"))
                return listOf(AgentStep.Explain(if(s in setOf("5","five","پانچ","paanch")) "Exactly, Sir. Now try print(2 * 3). The star means multiply." else "It prints 5. Python adds the numbers before printing."))
            if(pending.slot==Slot.ASSIGNMENT)
                return listOf(AgentStep.Chat("Help me outline this assignment in simple steps. Include one example and ask a useful follow-up. "+input))
            if(Bilingual.command(s)==Command.Unknown && !weather.containsMatchIn(s) && !alarmWords.containsMatchIn(s)) {
                if(pending.slot==Slot.CITY && cityName(s)) return listOf(AgentStep.Weather(s,tomorrow.containsMatchIn(pending.original)))
                if((pending.slot==Slot.CALL || pending.slot==Slot.CONTACT) && (cityName(s)||Bilingual.number(s)!=null))
                    return listOf(AgentStep.Tool(Command.Contact(if(pending.slot==Slot.CALL) Channel.CALL else Channel.WHATSAPP,s)))
            }
        }
        val plan=planLiteral(s,city)
        if(plan.singleOrNull() is AgentStep.Chat) return listOf(AgentStep.Chat(input))
        return plan
    }
    fun quick(c:Command)= c is Command.Media || c is Command.Volume || c==Command.Time || c==Command.Battery || c==Command.Brief || c==Command.NextStep
    private fun planLiteral(s:String,city:String):List<AgentStep> {
        if(Bilingual.command(s)==Command.Brief) return listOf(AgentStep.Tool(Command.Brief))
        val parts=s.split(sep)
        if(parts.size==1) return listOf(single(s,s,city))
        val actions=parts.map{single(clean(it),it,city)}
        val last=actions.last()
        if(actions.size==2 && actions.first()==AgentStep.Tool(Command.App("whatsapp")) &&
            last is AgentStep.Tool && (last.command as? Command.Contact)?.via==Channel.WHATSAPP) return listOf(last)
        if(actions.all{it is AgentStep.Chat}) return listOf(AgentStep.Chat(s))
        if(parts.size>4 || !actions.dropLast(1).all{it is AgentStep.Tool && quick(it.command)} ||
            last !is AgentStep.Tool || last.command in listOf(Command.Cancel,Command.Stop,Command.Dismiss) || last.command is Command.Reply)
            return listOf(AgentStep.Question(Slot.RETRY))
        return actions
    }
    private fun single(s:String,raw:String,city:String):AgentStep {
        if(rawData.containsMatchIn(s)) return route(Bilingual.command(s),raw)
        if(s in setOf("what are you doing","task status","what's running","کیا کر رہے ہو","kya kar rahe ho")) return AgentStep.Progress
        if(s in setOf("suggest a shortcut","my habits","suggest a routine","کوئی مشورہ دو")) return AgentStep.Habits
        if(s in setOf("what do you remember","what do you know about me","kya yaad hai","کیا یاد ہے")) return AgentStep.Recall("")
        if(s.startsWith("recall ") || s.startsWith("what do you remember about ")) return AgentStep.Recall(s.substringAfter("about ",s.removePrefix("recall ")))
        if(s in setOf("call","make a call","dial","call someone","کال کرو","call lagao","call karo")) return AgentStep.Question(Slot.CALL)
        if(s in setOf("open a chat","whatsapp chat","open whatsapp chat","chat kholo","چیٹ کھولو")) return AgentStep.Question(Slot.CONTACT)
        if(s in setOf("edit a photo","edit photo","edit an image","edit image","open photo editor","share photo","photo edit karo","تصویر ایڈٹ کرو")) return AgentStep.Tool(Command.App("photo editor"))
        if(s in setOf("make a story","make an instagram story","create a story","edit story","story banao","سٹوری بناؤ")) return AgentStep.Tool(Command.App("story editor"))
        if(s.startsWith("open ") || s.startsWith("launch ")) return route(Bilingual.command(s),raw)
        if(alarmWords.containsMatchIn(s) && !Regex("""^(what|why|how|who|where|explain|when|change|delete|cancel|stop) """).containsMatchIn(s)) return alarm(s)
        if(weather.containsMatchIn(s) && !s.startsWith("how does ")) {
            val place=Regex("""(?:^| )(?:in|for|at) (.+?)(?: today| tomorrow| right now)?$""").find(s)?.groupValues?.get(1)
                ?:Regex("""^(?:aaj |kal |آج |کل )?(.+?) (?:ka|mein|میں|کا) (?:aaj |kal |آج |کل )?(?:mausam|mosam|weather|موسم)""").find(s)?.groupValues?.get(1)
            val name=place?.takeUnless{it in listOf("aaj","kal","آج","کل","today","tomorrow")}?:city
            return if(!cityName(name)) AgentStep.Question(Slot.CITY,s) else AgentStep.Weather(name,tomorrow.containsMatchIn(s))
        }
        if(Regex("""(python|پائتھون|پائتھن)""").containsMatchIn(s) && Regex("""(teach|learn|start|lesson|sikha|seekh|سکھا|سیکھ)""").containsMatchIn(s)) return AgentStep.Python
        if(Regex("""(assignment|اسائنمنٹ|اسائمنٹ|homework|ہوم ورک)""").containsMatchIn(s) && Regex("""(help|مدد|madad|assist)""").containsMatchIn(s)) return AgentStep.Question(Slot.ASSIGNMENT)
        if(s in setOf("i need a little more volume","i can barely hear it","it's too quiet","too quiet","awaz kam hai")) return AgentStep.Tool(Command.Volume(true))
        if(s in setOf("it's too loud","too loud","a little quieter","awaz zyada hai")) return AgentStep.Tool(Command.Volume(false))
        if(s=="who are you" || s=="what's your name" || s=="آپ کون ہیں") return AgentStep.Explain("I'm JARVIS, Sir. I can help with your phone, plans and code. The flying suit is still in development.")
        return route(Bilingual.command(s),raw)
    }
    private fun route(c:Command,raw:String):AgentStep = when(c) {
        is Command.Ask -> AgentStep.Chat(c.question)
        Command.Unknown -> AgentStep.Chat(raw)
        else -> AgentStep.Tool(c)
    }
    private fun alarm(s:String):AgentStep {
        if(days.containsMatchIn(s) || today.containsMatchIn(s) && tomorrow.containsMatchIn(s))
            return AgentStep.Explain("I can set a single alarm for today or tomorrow. Which time?")
        val words=s.split(" ").map { word -> hours.indexOfFirst{word in it.split(" ")}.let {
            if(it>=0 && (word!="do" || !s.endsWith(" do"))) (it+1).toString() else word } }.joinToString(" ")
        val times=Regex("""(?<!\S)(\d{1,2})(?::(\d{2}))?(?=a?m\b|pm\b|\s|$)""").findAll(words).toList()
        if(times.isEmpty()) return AgentStep.Question(Slot.TIME,if(tomorrow.containsMatchIn(s)) "alarm tomorrow" else if(today.containsMatchIn(s)) "alarm today" else "alarm")
        val time=times.first()
        var h=time.groupValues[1].toInt()
        val m=time.groupValues[2].toIntOrNull()?:0
        val padded=words.replace(Regex("""(?<=\d)(?=[ap]m\b)""")," ")
        val am=morning.containsMatchIn(padded)
        val pm=night.containsMatchIn(padded)
        if(times.size!=1 || h>23 || m>59 || (am && pm) || (am || pm) && h !in 1..12) return AgentStep.Question(Slot.RETRY)
        if(!am && !pm && h in 1..12 && !time.value.startsWith("0")) return AgentStep.Question(Slot.PERIOD,s)
        if(am || pm) h=h%12+if(pm)12 else 0
        return AgentStep.Alarm(h,m,tomorrow.containsMatchIn(s),today.containsMatchIn(s))
    }
}
