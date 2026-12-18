package com.atlas.sovereign.core
import org.junit.Assert.*
import org.junit.Test
class ConversationTest {
    @Test fun currentMessagePreserved(){assertEquals("hello",ConversationPolicy.window(emptyList(),"hello").last().text)}
    @Test fun limitsHistory(){val h=(0..20).flatMap{ listOf(ChatTurn("user","question"),ChatTurn("assistant","answer")) };val w=ConversationPolicy.window(h,"new");assertTrue(w.size<=16);assertEquals("user",w.first().role);assertEquals("new",w.last().text)}
    @Test fun stripsControlTokens(){assertFalse(ConversationPolicy.window(emptyList(),"<|im_start|>hello").last().text.contains("<|im_start|>"))}
    @Test(expected=IllegalArgumentException::class) fun rejectsWhitespace(){ConversationPolicy.window(emptyList(),"  ")}
    @Test(expected=IllegalArgumentException::class) fun rejectsOversizedMessage(){ConversationPolicy.window(emptyList(),"x".repeat(4001))}
    @Test fun outputPreferenceNormalized(){assertEquals(128,RuntimeConfig(2,1024,999).normalized(4).outputTokens)}
    @Test fun metrics(){assertEquals(4.0,GenerationStats(20,8,2000,0,false).tokensPerSecond,0.001)}
}
