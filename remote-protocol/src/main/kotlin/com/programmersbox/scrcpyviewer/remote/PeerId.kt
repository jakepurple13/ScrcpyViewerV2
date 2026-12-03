package com.programmersbox.scrcpyviewer.remote

import kotlinx.serialization.Serializable
import java.security.SecureRandom

/** A peer's public identity: an iroh `NodeId` as 64 lowercase hex characters. */
@JvmInline
@Serializable
value class PeerId(val hex: String) {
    /** The first 8 characters, for logs and the UI. */
    fun short(): String = hex.take(8)

    override fun toString(): String = hex

    companion object {
        private val HEX64 = Regex("[0-9a-f]{64}")

        /** Trims and lowercases [s]; null unless it is 64 hex characters. */
        fun parse(s: String): PeerId? = s.trim().lowercase().takeIf { HEX64.matches(it) }?.let(::PeerId)
    }
}

/** This side's 32-byte secret key. Never printed; [bytes] returns a copy. */
class SecretIdentity(bytes: ByteArray) {
    private val secret: ByteArray = bytes.copyOf()

    init {
        require(bytes.size == 32) { "a secret identity is 32 bytes, got ${bytes.size}" }
    }

    val bytes: ByteArray get() = secret.copyOf()

    override fun toString(): String = "SecretIdentity(***)"

    companion object {
        fun generate(): SecretIdentity = SecretIdentity(ByteArray(32).also { SecureRandom().nextBytes(it) })
    }
}
