package com.atlas.sovereign

import android.content.Context
import android.os.*
import androidx.compose.runtime.*
import com.atlas.sovereign.core.*
import java.time.ZonedDateTime
import java.util.concurrent.Executors

internal object Agent {
    private val main=Handler(Looper.getMainLooper())
    private val network=Executors.newSingleThreadExecutor()
    var log by mutableStateOf<List<String>>(emptyList())
        private set
    var waiting by mutableStateOf<AgentStep.Question?>(null)
        private set
    var resume by mutableStateOf("")
        private set
    var fetching by mutableStateOf(false)
        private set
    private var version=0
    private var expiry=0L
    private var lastUrdu=false
    private var greetings=0
    fun reset(){
        version++
        waiting=null
        resume=""
        log=emptyList()
        expiry=0L
        fetching=false
        Alarms.request=0
    }
    fun continueChat(c:Context){
        val question=resume
        resume=""
        if(c.unlocked() && question.isNotEmpty()) Assistant.host.get()?.askByVoice(question)
    }
    private fun expect(slot:AgentStep.Question) {
        waiting=slot
        expiry=SystemClock.elapsedRealtime()+90000
        val id=version
        main.postDelayed({if(id==version) waiting=null},90000)
    }
    private fun ask(c:Context,q:AgentStep.Question) {
        if(q.slot!=Slot.RETRY) expect(q)
        val line=when(q.slot){
            Slot.CITY->"Which city should I check?"
            Slot.CALL->"Who should I call?"
            Slot.CONTACT->"Whose WhatsApp chat should I open?"
            Slot.TIME->"What time should I wake you?"
            Slot.PERIOD->"Do you mean AM or PM?"
            Slot.ASSIGNMENT->"What is the assignment topic? Tell me the question and I’ll help you outline it."
            Slot.QUIZ->"What does print(2 + 3) display?"
            Slot.RETRY->"Please give me one clear request at a time. Nothing was changed."
        }
        Assistant.say(c,line)
    }
    fun accept(c:Context,input:String) {
        if(!c.unlocked()) return
        val app=c.applicationContext
        val data=Personal(app)
        val previous=waiting?.takeIf { SystemClock.elapsedRealtime()<expiry }
        val plans=Brain.plan(input,data.p.getString("city","").orEmpty(),data.aliases(),previous)
        if(plans.singleOrNull()==AgentStep.Progress) {
            Assistant.say(c,when {
                fetching -> "Checking the forecast."
                waiting!=null -> "Waiting for your answer."
                Alarms.request>0 -> "Waiting for alarm approval."
                Assistant.host.get()?.working()==true -> "Working on the current local request."
                else -> log.lastOrNull()?:"Ready, Sir."
            })
            return
        }
        reset()
        val token=version
        val ur=Assistant.replyUrdu || (previous!=null && lastUrdu)
        lastUrdu=ur
        Assistant.matchTurn(ur)
        if(plans.size>1) Assistant.startBatch()
        try {
            for((i,step) in plans.withIndex()) {
                if(!c.unlocked() || version!=token) break
                when(step){
                    is AgentStep.Tool -> {
                        data.count(step.command)
                        if(step.command==Command.Greeting && greetings++%2==1) Assistant.say(c,"At your service, Sir.")
                        else Assistant.run(c,step.command)
                    }
                    is AgentStep.Question -> ask(c,step)
                    is AgentStep.Explain -> Assistant.say(c,step.line)
                    AgentStep.Python -> {
                        expect(AgentStep.Question(Slot.QUIZ))
                        Assistant.say(c,"In Python, print shows a result. For example, print(2 + 2) shows 4. What will print(2 + 3) show?")
                    }
                    AgentStep.Habits -> Assistant.say(c,data.tip())
                    AgentStep.Progress -> Unit
                    is AgentStep.Learn -> {
                        data.p.edit().putString("shortcut:"+step.phrase,step.means).apply()
                        Assistant.say(c,"Shortcut saved. You can change it by teaching the same phrase again.")
                    }
                    is AgentStep.Remember -> {
                        data.fact(step.fact)
                        Assistant.say(c,"I’ll remember that on this phone.")
                    }
                    is AgentStep.Recall -> {
                        val results=if(step.query.isBlank()) data.facts().take(4) else data.relevant(step.query).filter{it.contains(step.query,true)}
                        Assistant.say(c,results.joinToString(". ").ifEmpty{"No matching notes yet."})
                    }
                    is AgentStep.Weather -> {
                        fetching=true
                        Assistant.show(if(ur)"موسم دیکھ رہا ہوں…" else "Checking the forecast…")
                        network.execute {
                            val answer=runCatching{Online.weather(step,ur)}.getOrElse {
                                if(ur)"موسم کی معلومات دستیاب نہیں۔ انٹرنیٹ اور شہر کا نام چیک کریں۔" else "Weather unavailable. Check the connection and city name."
                            }
                            main.post {
                                if(version==token) {
                                    fetching=false
                                    if(app.unlocked()) {
                                        log=listOf(answer)
                                        Assistant.say(app,answer)
                                    }
                                }
                            }
                        }
                    }
                    is AgentStep.Alarm -> {
                        val time=step.next(ZonedDateTime.now())
                        if(time==null) Assistant.say(c,"That time has passed or is unavailable. Try another time.")
                        else {
                            Alarms.request=time.toInstant().toEpochMilli()
                            if(Assistant.host.get()==null) VoiceStandby.prompt(c)
                            Assistant.say(c,"Review the date and time, then tap Set alarm.")
                        }
                    }
                    is AgentStep.Chat -> {
                        val custom=runCatching {Project(app).use{it.liveReply(input)}}.getOrNull()
                        val host=Assistant.host.get()
                        when{
                            custom!=null -> Assistant.say(c,custom)
                            host!=null -> host.askByVoice(step.input)
                            else -> {
                                resume=step.input
                                main.postDelayed({if(token==version) resume=""},90000)
                                VoiceStandby.prompt(c)
                                Assistant.say(c,"Tap the JARVIS notification to continue.")
                            }
                        }
                    }
                }
                if(version==token) log=log+((i+1).toString()+"  "+Assistant.status)
            }
        } finally {if(plans.size>1) Assistant.endBatch(c)}
    }
}
