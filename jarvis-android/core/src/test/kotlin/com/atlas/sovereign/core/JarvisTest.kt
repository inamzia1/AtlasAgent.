package com.atlas.sovereign.core

import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class JarvisTest {
    private fun one(s:String)=Brain.plan(s).single()
    @Test fun callExample() {
        assertEquals(AgentStep.Tool(Command.Contact(Channel.CALL,"ammi")),one("Jarvis, Ammi ko call lagao."))
        assertEquals(AgentStep.Tool(Command.Contact(Channel.CALL,"امی")),one("جاروس، امی کو کال لگاؤ"))
    }
    @Test fun chatExample() {
        assertEquals(AgentStep.Tool(Command.Contact(Channel.WHATSAPP,"hanan")),one("Jarvis, WhatsApp kholo aur Hanan ki chat kholo."))
        assertEquals(AgentStep.Tool(Command.Contact(Channel.WHATSAPP,"hanan")),one("Open WhatsApp and then open Hanan’s chat"))
        assertEquals(AgentStep.Tool(Command.Contact(Channel.WHATSAPP,"حنان")),one("واٹس ایپ کھولو اور حنان کی چیٹ کھولو"))
    }
    @Test fun alarmExample() {
        val expected=AgentStep.Alarm(7,0,true)
        assertEquals(expected,one("Kal subah 7 bajay mujhe utha dena."))
        assertEquals(expected,one("کل صبح سات بجے مجھے جگا دینا۔"))
        assertEquals(expected,one("Wake me at seven tomorrow morning"))
        assertEquals(expected,one("Please set an alarm tomorrow at 7am"))
        val now=ZonedDateTime.parse("2026-12-18T06:10:00+05:00[Asia/Karachi]")
        assertEquals(now.plusDays(1).withHour(7).withMinute(0),expected.next(now))
        assertNull(AgentStep.Alarm(5,0,false,true).next(now))
    }
    @Test fun timeQualification(){
        val q=one("Wake me up tomorrow at 7:05") as AgentStep.Question
        assertEquals(Slot.PERIOD,q.slot)
        assertEquals(listOf(AgentStep.Alarm(19,5,true)),Brain.plan("PM",pending=q))
        assertEquals(AgentStep.Alarm(0,0,false),one("Alarm at 12 am"))
        assertEquals(AgentStep.Alarm(12,0,false),one("Alarm at 12 pm"))
        assertTrue(one("Wake me at 25:87") is AgentStep.Question)
        assertTrue(one("Set an alarm every Monday at 7am") !is AgentStep.Alarm)
    }
    @Test fun weatherExample() {
        val q=one("Jarvis, aaj ka weather kaisa hai?") as AgentStep.Question
        assertEquals(Slot.CITY,q.slot)
        assertEquals(AgentStep.Weather("lahore",false),Brain.plan("Lahore",pending=q).single())
        assertEquals(AgentStep.Weather("karachi",true),one("What is the weather in Karachi tomorrow?"))
        assertEquals(AgentStep.Weather("لاہور",false),one("آج لاہور کا موسم کیسا ہے؟"))
        assertEquals(AgentStep.Weather("Multan",false),Brain.plan("آج موسم کیسا ہے؟","Multan").single())
    }
    @Test fun learningExample() {
        assertEquals(AgentStep.Python,one("Jarvis, mujhe Python programming sikhao."))
        assertEquals(AgentStep.Python,one("Teach me Python please."))
        assertTrue((Brain.plan("five",pending=AgentStep.Question(Slot.QUIZ)).single() as AgentStep.Explain).line.startsWith("Exactly"))
    }
    @Test fun assignmentExample(){
        val q=one("Jarvis, mera assignment complete karne mein help karo.") as AgentStep.Question
        assertEquals(Slot.ASSIGNMENT,q.slot)
        assertTrue((Brain.plan("Truth tables",pending=q).single() as AgentStep.Chat).input.contains("Truth tables"))
    }
    @Test fun orderAndBoundaries(){
        assertEquals(listOf(AgentStep.Tool(Command.Volume(false)),AgentStep.Tool(Command.Time),AgentStep.Tool(Command.Open(PhoneTool.CAMERA))),
            Brain.plan("Please turn the volume down then tell me the time and open camera"))
        assertTrue(one("open camera and call mum") is AgentStep.Question)
        assertTrue(one("do not call mum") is AgentStep.Chat)
        assertEquals(AgentStep.Tool(Command.Reply("hello and open camera")),one("Reply hello and open camera"))
        assertTrue(one("Remember that open camera and call mum") is AgentStep.Remember)
        assertTrue(one("tell me the time and do something unexpected") is AgentStep.Question)
    }
    @Test fun shortcutUpdates(){
        assertEquals(AgentStep.Learn("focus mode","pause music"),one("When I say focus mode I mean pause music"))
        assertEquals(AgentStep.Tool(Command.Battery),Brain.plan("Focus mode",aliases=mapOf("focus mode" to "battery")).single())
        assertTrue(one("When I say focus mode I mean call Ali") !is AgentStep.Learn)
        assertTrue(one("When I say cancel I mean volume up") !is AgentStep.Learn)
    }
    @Test fun askForPerson(){
        val q=one("Call") as AgentStep.Question
        assertEquals(Slot.CALL,q.slot)
        assertEquals(AgentStep.Tool(Command.Contact(Channel.CALL,"ammi")),Brain.plan("Ammi",pending=q).single())
        assertEquals(AgentStep.Tool(Command.Cancel),Brain.plan("cancel",pending=q).single())
    }
    @Test fun wakeBoundaries(){
        assertTrue(VoiceCommands.isWake("Hey Jarvis"))
        for (s in listOf("hey travis","hi travis","jarvis","hey james","[unk] hey jarvis")) assertFalse(VoiceCommands.isWake(s))
    }
    @Test fun indirectIntent(){
        assertEquals(AgentStep.Tool(Command.Volume(false)),one("It's too loud."))
        assertEquals(AgentStep.Tool(Command.Volume(true)),one("I can barely hear it"))
        assertTrue(one("Explain why the sky is blue") is AgentStep.Chat)
    }
}
