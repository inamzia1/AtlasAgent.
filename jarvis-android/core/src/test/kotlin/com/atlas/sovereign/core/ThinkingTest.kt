package com.atlas.sovereign.core

import org.junit.Assert.*
import org.junit.Test

class ThinkingTest {
    @Test fun routesGoals() { assertEquals(Task.PLAN, Thinking.route("Make a plan for tomorrow",Mode.AUTO)) }
    @Test fun prioritizesComparison() { assertEquals(Task.COMPARE,Thinking.route("Which plan is better?",Mode.AUTO)) }
    @Test fun overrideAlwaysWins() {
        assertEquals(Task.CHAT, Thinking.route("What is a plan?",Mode.CHAT))
        assertEquals(Task.PLAN, Thinking.route("compare notebooks",Mode.PLAN))
    }
    @Test fun keepsOnlyReviewedExchange() {
        val h=listOf(ChatTurn("user","earlier"),ChatTurn("assistant","secret"),ChatTurn("user","new"),ChatTurn("assistant","answer"))
        val q=Thinking.request("Review the last answer",Mode.AUTO,h)
        assertEquals(Task.REVIEW,q.task)
        assertTrue(q.history.isEmpty())
        assertFalse(q.prompt.contains("secret"))
        assertTrue(q.prompt.contains("new") && q.prompt.contains("answer"))
    }
    @Test(expected=IllegalArgumentException::class) fun noReviewWithoutAnswer() { Thinking.request("Check your answer",Mode.AUTO,emptyList()) }
    @Test fun parsesStepsAndDeduplicates() {
        assertEquals(listOf("Pack bag","Study","Test"), Thinking.steps("Goal:\n1. Pack bag\n2) Study\n- [ ] Test\n• pack bag!"))
    }
    @Test fun detectsMissingComparison() {
        assertTrue(Thinking.assess(Task.COMPARE,"Choice: A",false).warning)
        assertFalse(Thinking.assess(Task.COMPARE,"Choice: A\nWhy: quiet\nTrade-off: slower",false).warning)
    }
    @Test fun suppressesConflictingChoicesEvenAtTokenLimit() {
        val raw = "Choice: Walk\nWhy: near\nTrade-off: time\n**Choice:** Cycle"
        val quality = Thinking.assess(Task.COMPARE,raw,true)
        assertTrue(quality.warning)
        assertFalse(quality.present(raw).contains("Walk"))
        assertTrue(quality.present(raw).contains("Score options"))
    }
    @Test fun doesNotReplaceASingleChoice() {
        val raw = "Choice: Bus\nWhy: quiet\nTrade-off: travel time"
        assertEquals(raw,Thinking.assess(Task.COMPARE,raw,false).present(raw))
    }
    @Test fun warnsOnTruncation() { assertTrue(Thinking.assess(Task.CHAT,"One",true).warning) }
    @Test fun warnsOnMissingSteps() { assertTrue(Thinking.assess(Task.PLAN,"Please specify a topic.",false).warning) }
    @Test fun assessmentSpotsRepeatedSteps() {
        val a=Thinking.assess(Task.PLAN,"1. Write down notes\n2. Test recall\n3. Test recall",false)
        assertTrue(a.warning);assertEquals(2,a.steps.size)
    }
    @Test fun editPreservesOnlyMatchingProgress() {
        val plan=Plan.edited("1","Prepare","Read\nReview").toggle(0)
        val edited=Plan.edited("1","Prepare","Write\nRead",plan)
        assertEquals("Write",edited.next?.text)
        assertEquals(1,edited.completed)
        assertNull(edited.toggle(0).next)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsDuplicateStep() { Plan.edited("1","Test","Test\nTest") }
    @Test(expected=IllegalArgumentException::class) fun boundsPlanSize() { Plan.edited("1","Test",(0..12).joinToString("\n") { "Step "+it }) }
    @Test fun transparentScores() {
        val d=Choices.score(listOf(Rating("Time",5,5,3),Rating("Travel",2,1,3)))
        assertEquals(27,d.a);assertEquals(21,d.b);assertEquals(35,d.possible)
        assertEquals("Time",d.impact);assertFalse(d.close)
    }
    @Test fun tieHasNoWinner() { val d=Choices.score(listOf(Rating("Size",3,2,2)));assertEquals(0,d.winner);assertNull(d.impact) }
    @Test fun onePointSensitivity() { assertTrue(Choices.score(listOf(Rating("Ease",2,2,3))).close) }
    @Test(expected=IllegalArgumentException::class) fun rejectDefaults() { Rating("Cost",3,0,3) }
    @Test(expected=IllegalArgumentException::class) fun rejectDuplicateCriteria() { Choices.score(listOf(Rating("Time",1,2,3),Rating("time",1,2,3))) }
    @Test fun operatorPrecedence() { assertEquals("14",Arithmetic.answer("2+3*4"));assertEquals("60",Arithmetic.answer("(12+3) × 4")) }
    @Test fun fractionEquality() { assertTrue(Arithmetic.answer("Check 1/3 + 2/3 = 1")!!.startsWith("Correct")) }
    @Test fun decimalMath() { assertEquals("0.3",Arithmetic.answer("0.1 + 0.2")) }
    @Test fun rejectsDivisionByZero() { assertTrue(Arithmetic.answer("4/0")!!.contains("undefined")) }
    @Test fun wrongEquation() { assertTrue(Arithmetic.answer("Is 4*6=23?")!!.startsWith("Incorrect")) }
    @Test fun noUnexpectedMath() { assertNull(Arithmetic.answer("2026-01-01"));assertNull(Arithmetic.answer("read 12+2")) }
    @Test fun groupedNegatives() { assertEquals("-6",Arithmetic.answer("2 * (1 - 4)")) }
    @Test fun noDynamicEvaluation() { assertNull(Arithmetic.answer("run(2+2)")) }
    @Test fun boundedParse() { assertTrue(Arithmetic.answer("(".repeat(25)+"2+2"+")".repeat(25))!!.startsWith("Check")) }
}

class VoiceCommandTest {
    @Test fun wakeMustBeWholePhrase() {
        assertTrue(VoiceCommands.isWake("HEY JARVIS"))
        assertFalse(VoiceCommands.isWake("a book about jarvis"))
        assertFalse(VoiceCommands.isWake("[unk] jarvis"))
    }
    @Test fun messageNoticesOnly() { assertEquals(Command.Read(true),VoiceCommands.parse("read my messages")) }
    @Test fun singleMessageIsExplicit() { assertEquals(Command.Read(true,2),VoiceCommands.parse("read message two")) }
    @Test fun supportedLaunch() { assertEquals(Command.Open(PhoneTool.CAMERA),VoiceCommands.parse("JARVIS open camera")) }
    @Test fun rejectArbitraryAction() {
        assertEquals(Command.Unknown,VoiceCommands.parse("open arbitrary package"))
        assertEquals(Command.Unknown,VoiceCommands.parse("send a message"))
        assertEquals(Command.Unknown,VoiceCommands.parse("send"))
    }
    @Test fun replyHasNoNestedExecution() { assertEquals(Command.Reply("open settings"),VoiceCommands.parse("Reply open settings")) }
    @Test fun noEmptyReply() { assertEquals(Command.Unknown,VoiceCommands.parse("reply ")) }
    @Test fun batteryAndTime() {
        assertEquals(Command.Time,VoiceCommands.parse("what time is it"))
        assertEquals(Command.Battery,VoiceCommands.parse("battery level"))
    }
    @Test fun explicitMediaEvents() {
        assertEquals(Command.Media(Playback.PAUSE),VoiceCommands.parse("pause music"))
        assertEquals(Command.Media(Playback.RESUME),VoiceCommands.parse("resume music"))
        assertEquals(Command.Media(Playback.NEXT),VoiceCommands.parse("next track"))
        assertEquals(Command.Media(Playback.PREVIOUS),VoiceCommands.parse("previous song"))
        assertEquals(Command.Unknown,VoiceCommands.parse("next"))
    }
    @Test fun canStop() { assertEquals(Command.Stop,VoiceCommands.parse("stop listening")) }
    @Test fun filtersProtectedNotices() {
        assertTrue(NoticePolicy.hidden("Your code is ١٢٣٤"))
        assertTrue(NoticePolicy.hidden("verification link"))
        assertTrue(NoticePolicy.hidden("one-time code"))
        assertFalse(NoticePolicy.hidden("See you after class"))
    }
    @Test fun removesControls() { assertEquals("New message",NoticePolicy.redactControls("New\u0000message")) }
}
