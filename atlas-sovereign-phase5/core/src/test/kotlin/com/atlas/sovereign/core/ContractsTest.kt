package com.atlas.sovereign.core
import org.junit.Assert.*
import org.junit.Test
class ContractsTest {
    @Test fun clampsThreads() { assertEquals(4, RuntimeConfig(99,1024).normalized(4).threads) }
    @Test fun normalizesContext() { assertEquals(1024, RuntimeConfig(2,999).normalized(4).contextTokens) }
    @Test fun handlesZeroCores() { assertEquals(1, RuntimeConfig(0,512).normalized(0).threads) }
    @Test fun digestNamesSafe() { assertEquals("model-"+"a".repeat(64)+".gguf", ModelPolicy.filename("a".repeat(64))) }
    @Test(expected=IllegalArgumentException::class) fun rejectsTraversal() { ModelPolicy.filename("../bad") }
    @Test fun rejectsTinyFiles() { assertFalse(ModelPolicy.validateSize(24)) }
    @Test fun rejectsLargeFiles() { assertFalse(ModelPolicy.validateSize(ModelPolicy.MAX_BYTES+1)) }
    @Test fun preservesStorageReserve() { assertFalse(ModelPolicy.fits(512L,ModelPolicy.RESERVE_BYTES+511)); assertTrue(ModelPolicy.fits(512L,ModelPolicy.RESERVE_BYTES+512)) }
}
