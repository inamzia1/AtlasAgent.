package com.atlas.sovereign.core

import org.junit.Assert.*
import org.junit.Test

class StudioTest {
    private val original=CodeTools.render(mapOf("voice test" to "Voice test."))
    private val fence="\u0060\u0060\u0060"
    @Test fun actualReplySourceRoundTrips() {
        assertEquals(CustomReplies.entries,CodeTools.readPairs(CodeTools.render(CustomReplies.entries)))
        val revised=CodeTools.addReply(original,"When I say Study Time, say Open your notes.")
        assertEquals("Open your notes.",CodeTools.reply(CodeTools.readPairs(revised),"Hey JARVIS   study time"))
        assertNull(CodeTools.reply(CodeTools.readPairs(original),"study time"))
        assertEquals("Open your notes.",CodeTools.readPairs(revised)["study time"])
        assertEquals("Revised",CodeTools.readPairs(CodeTools.addReply(revised,"When I ask study time reply Revised"))["study time"])
    }
    @Test fun onlyPlainRepliesMayGoLive() {
        listOf(original+"fun other() = 1",original.replace("mapOf","other"),original.repeat(2)).forEach {
            assertTrue(runCatching { CodeTools.readPairs(it) }.isFailure)
        }
        for (key in listOf("open camera","stop listening","read screen","ask something","$","one two three four five six seven eight nine"))
            assertTrue(runCatching {CodeTools.render(mapOf(key to "Hi"))}.isFailure)
        for (value in listOf("\$value","one\ntwo","\\","\"",""))
            assertTrue(runCatching {CodeTools.render(mapOf("testing" to value))}.isFailure)
    }
    @Test fun draftIsRestrictedToTheSelection() {
        val draft=CodeTools.extract("Here\n"+fence+"kotlin\nfun f() = 5\n"+fence+"\nend")
        assertEquals("fun f() = 5",draft)
        assertEquals("abc + xyz\n",CodeTools.edit("abc + def",6,9,"xyz"))
        assertEquals("header\n\nfun f() = 5\n",CodeTools.edit("header",1,1,draft))
        assertTrue(runCatching { CodeTools.extract(fence+"kotlin\nbad") }.isFailure)
        assertTrue(runCatching { CodeTools.edit("abc",0,4,"x") }.isFailure)
        assertTrue(runCatching { CodeTools.prompt("test.kt","change","a".repeat(1501),emptyList()) }.isFailure)
    }
    @Test fun previewsShowAdditionsAndRemovals() {
        assertEquals("From line 2\n- old\n+ new",CodeTools.changed("a\nold\nb","a\nnew\nb"))
        assertEquals("From line 2\n+ b",CodeTools.changed("a\n","a\nb\n"))
        assertEquals("No changes",CodeTools.changed(original,original))
    }
    @Test fun lessonsAreRecalledInContext() {
        val lesson=Lesson("Avoid · overflow","Use Long when converting minutes","mine")
        val memories=listOf(Lesson("Other","Working with sequences","mine"),lesson)
        val results=CodeTools.best("avoid overflow converting minutes",memories)
        assertEquals(listOf(lesson),results)
        assertTrue(CodeTools.best("class",memories).isEmpty())
        val prompt=CodeTools.prompt(CodeTools.FUNCTIONS,"fix overflow","n * 60",results)
        assertTrue(prompt.contains("Use Long") && prompt.contains("n * 60") && prompt.endsWith("fix overflow"))
        assertTrue(Thinking.instructions(Task.CODE).contains("Kotlin"))
    }
    @Test fun boundedKotlinReferenceReader() {
        val raw="# Functions\nUse \u0060fun\u0060 here.\n"+fence+"kotlin\nfun square(n: Int) = n * n\n"+fence+"\n## Other\nSee \u0060null\u0060."
        val entries=StudyTopics.entries("functions",raw)
        assertEquals(2,entries.size)
        assertTrue(entries.first().body.contains("fun square"))
        assertEquals("Other",entries.last().title)
        assertTrue(entries.all{it.origin==StudyTopics.url("functions")})
        assertTrue(runCatching{StudyTopics.url("../other")}.isFailure)
        assertTrue(StudyTopics.entries("functions",raw.repeat(90)).size<=28)
    }
}
