package com.programmersbox.scrcpyviewer.agent

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** The bearer key agents present. A secret: never log it. */
object AccessKey {
    fun generate(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return "sv_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** True when [header] is exactly (scheme case-sensitive, strict) `Bearer <expected>`; constant-time compare. */
    fun matches(expected: String, header: String?): Boolean {
        if (expected.isBlank() || header == null) return false
        val prefix = "Bearer "
        if (!header.startsWith(prefix)) return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            header.substring(prefix.length).toByteArray(Charsets.UTF_8),
        )
    }
}
