package com.atlas.sovereign.core

data class RuntimeConfig(val threads: Int, val contextTokens: Int, val outputTokens: Int = 128) {
    fun normalized(maxThreads: Int): RuntimeConfig {
        val safeMax = maxThreads.coerceIn(1, 8)
        return RuntimeConfig(threads.coerceIn(1, safeMax), if (contextTokens in listOf(512, 1024, 2048, 4096)) contextTokens else 1024, if (outputTokens in listOf(64, 128, 256)) outputTokens else 128)
    }
}
data class ModelHeader(val version: Long, val tensors: Long, val metadata: Long)
data class RuntimeReport(val ready: Boolean, val architecture: String, val threads: Int, val message: String)
data class ModelRecord(val name: String, val digest: String, val bytes: Long, val header: ModelHeader)
enum class Integrity { NOT_IMPORTED, HEADER_CHECKED, VERIFIED, FAILED }
object ModelPolicy {
    const val MAX_BYTES = 8L * 1024 * 1024 * 1024
    const val MIN_BYTES = 25L
    const val RESERVE_BYTES = 256L * 1024 * 1024
    private val hashPattern = Regex("^[0-9a-f]{64}$")
    fun filename(sha256: String): String {
        require(hashPattern.matches(sha256)) { "Invalid model digest" }
        return "model-$sha256.gguf"
    }
    fun validateSize(bytes: Long): Boolean = bytes in MIN_BYTES..MAX_BYTES
    fun fits(bytes: Long, free: Long): Boolean = validateSize(bytes) && free >= RESERVE_BYTES && bytes <= free - RESERVE_BYTES
}
