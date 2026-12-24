package com.flowget.app.core.download

import java.io.File
import java.security.MessageDigest

/** 完整性校验：文件大小 + 流式 MD5/SHA-1/SHA-256。 */
object IntegrityChecker {
    suspend fun verify(file: File, expectedSize: Long, expectedHash: String?, algo: String?): Boolean {
        if (!file.exists()) return false
        if (expectedSize > 0 && file.length() != expectedSize) return false
        if (expectedHash.isNullOrBlank()) return true
        val actual = hashFile(file, algo ?: guessAlgo(expectedHash))
        return actual.equals(expectedHash.trim(), ignoreCase = true)
    }

    fun guessAlgo(hash: String): String = when (hash.trim().length) {
        32 -> "MD5"
        40 -> "SHA-1"
        64 -> "SHA-256"
        else -> "MD5"
    }

    suspend fun hashFile(file: File, algo: String): String {
        val md = MessageDigest.getInstance(normalizeAlgo(algo))
        file.inputStream().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun normalizeAlgo(algo: String): String = when (algo.uppercase().replace("_", "-")) {
        "MD5" -> "MD5"
        "SHA1", "SHA-1" -> "SHA-1"
        "SHA256", "SHA-256" -> "SHA-256"
        "SHA512", "SHA-512" -> "SHA-512"
        else -> "MD5"
    }
}
