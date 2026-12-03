package com.programmersbox.scrcpyviewer.remote

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.macs.HMac
import org.bouncycastle.crypto.params.Argon2Parameters
import org.bouncycastle.crypto.params.KeyParameter
import java.security.SecureRandom

/** A 6-digit linking code, as a device shows it and a person types it. */
@JvmInline
value class PairingCode private constructor(val digits: String) {
    /** As shown on devices: "123 456". */
    override fun toString(): String = digits.substring(0, 3) + " " + digits.substring(3)

    companion object {
        private val SIX_DIGITS = Regex("[0-9]{6}")

        /** Removes spaces and dashes; null unless exactly 6 ASCII digits remain. */
        fun parse(input: String): PairingCode? =
            input.filterNot { it == ' ' || it == '-' }.takeIf { SIX_DIGITS.matches(it) }?.let(::PairingCode)

        fun random(): PairingCode = PairingCode("%06d".format(SecureRandom().nextInt(1_000_000)))
    }
}

/** What a code yields: the temporary endpoint's secret, and the key each side proves it knows the code with. */
class PairingKeys(val endpoint: SecretIdentity, val confirmKey: ByteArray)

private val PAIR_SALT = "scrcpyvwr-pair-v1".toByteArray()

/**
 * Argon2id (64 MiB, 3 passes, parallelism 1, salt "scrcpyvwr-pair-v1") over the digits, 64 bytes out: the first 32
 * are the code endpoint's secret key, the last 32 the HMAC key for [proof]. Slow on purpose (about 0.5 s on a
 * desktop, 3 s on a phone): never call it on the main thread.
 */
fun PairingCode.deriveKeys(): PairingKeys {
    val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
        .withVersion(Argon2Parameters.ARGON2_VERSION_13)
        .withSalt(PAIR_SALT)
        .withMemoryAsKB(64 * 1024)
        .withIterations(3)
        .withParallelism(1)
        .build()
    val out = ByteArray(64)
    Argon2BytesGenerator().apply { init(params) }.generateBytes(digits.toByteArray(Charsets.US_ASCII), out)
    return PairingKeys(SecretIdentity(out.copyOfRange(0, 32)), out.copyOfRange(32, 64))
}

/**
 * HMAC-SHA256 over "role|codeEndpoint|desktop", [role] being "desktop" or "device". Binding both ids means a proof
 * copied from one link is useless on another. Compare with [java.security.MessageDigest.isEqual].
 */
fun proof(confirmKey: ByteArray, role: String, codeEndpoint: PeerId, desktop: PeerId): ByteArray {
    val mac = HMac(SHA256Digest()).apply { init(KeyParameter(confirmKey)) }
    val msg = "$role|${codeEndpoint.hex}|${desktop.hex}".toByteArray(Charsets.UTF_8)
    mac.update(msg, 0, msg.size)
    return ByteArray(mac.macSize).also { mac.doFinal(it, 0) }
}

/**
 * The 4 digits both screens show before the owner taps Allow. The device picks [nonce] at random only after the
 * desktop's id is fixed by the link, so someone who precomputed the code's keys can't grind an id whose digits match
 * the real desktop's: if they reach the device first, the owner sees digits their computer isn't showing.
 */
fun matchCode(confirmKey: ByteArray, codeEndpoint: PeerId, desktop: PeerId, nonce: ByteArray): String {
    val mac = HMac(SHA256Digest()).apply { init(KeyParameter(confirmKey)) }
    val msg = "match|${codeEndpoint.hex}|${desktop.hex}|".toByteArray(Charsets.UTF_8) + nonce
    mac.update(msg, 0, msg.size)
    val out = ByteArray(mac.macSize).also { mac.doFinal(it, 0) }
    val n = ((out[0].toLong() and 0xff) shl 24) or ((out[1].toLong() and 0xff) shl 16) or
        ((out[2].toLong() and 0xff) shl 8) or (out[3].toLong() and 0xff)
    return "%04d".format(n % 10_000)
}
