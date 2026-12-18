package com.atlas.sovereign.runtime

import com.atlas.sovereign.core.ModelHeader
import com.atlas.sovereign.core.RuntimeReport

object NativeBridge {
    private val loadResult = runCatching { System.loadLibrary("atlas_native") }
    private external fun inspectHeader(bytes: ByteArray): LongArray
    private external fun hardwareThreads(): Int
    private external fun architecture(): String

    fun inspect(bytes: ByteArray): ModelHeader {
        loadResult.getOrElse { throw IllegalStateException("Native runtime unavailable", it) }
        val result = inspectHeader(bytes)
        require(result.size == 4) { "Unexpected native response" }
        if(result[0] != 0L) throw IllegalArgumentException(when(result[0]) {
            1L -> "GGUF header is incomplete"
            2L -> "Not a GGUF model"
            3L -> "Only little-endian GGUF versions 2 and 3 are accepted"
            else -> "Model header counts are outside preflight limits"
        })
        return ModelHeader(result[1], result[2], result[3])
    }

    fun report(): RuntimeReport = try {
        loadResult.getOrThrow()
        val valid = byteArrayOf(71,71,85,70,3,0,0,0,1,0,0,0,0,0,0,0,2,0,0,0,0,0,0,0)
        check(inspect(valid) == ModelHeader(3,1,2))
        check(runCatching { inspect(valid.copyOf(7)) }.isFailure)
        RuntimeReport(true, architecture(), hardwareThreads(), "Native C++ header self-test passed")
    } catch(e: Throwable) {
        RuntimeReport(false, "unknown", 1, "Native runtime unavailable; ${e.javaClass.simpleName}")
    }
}
