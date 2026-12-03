package com.programmersbox.scrcpyviewer.remote

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PairingCodeTest {
    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    @Test fun parseNormalizesAndRejects() {
        assertEquals("123456", PairingCode.parse(" 123 456 ")!!.digits)
        assertEquals("012345", PairingCode.parse("012-345")!!.digits)
        listOf("12345", "1234567", "12345a", "", "１２３４５６").forEach { assertNull(PairingCode.parse(it), it) }
        assertEquals("012 345", PairingCode.parse("012345").toString())
    }

    @Test fun sameCodeSameKeysDifferentCodeDiffers() {
        val a = PairingCode.parse("482913")!!.deriveKeys()
        val b = PairingCode.parse("482913")!!.deriveKeys()
        val c = PairingCode.parse("482914")!!.deriveKeys()
        assertContentEquals(a.endpoint.bytes, b.endpoint.bytes)
        assertContentEquals(a.confirmKey, b.confirmKey)
        assertFalse(a.endpoint.bytes.contentEquals(c.endpoint.bytes))
        assertFalse(a.endpoint.bytes.contentEquals(a.confirmKey))
        assertEquals(32, a.confirmKey.size)
    }

    @Test fun knownAnswer() {
        // Argon2id(password "000000", salt "scrcpyvwr-pair-v1", t=3, m=65536 KiB, p=1, 64 bytes), checked against
        // argon2-cffi. Pins the KDF so the companion and the desktop can never drift apart.
        val keys = PairingCode.parse("000000")!!.deriveKeys()
        assertEquals(KNOWN_ENDPOINT_HEX, keys.endpoint.bytes.toHex())
        assertEquals(KNOWN_CONFIRM_HEX, keys.confirmKey.toHex())
    }

    @Test fun proofsDependOnRoleAndPeers() {
        val k = PairingCode.parse("482913")!!.deriveKeys().confirmKey
        val code = PeerId("a".repeat(64))
        val desk = PeerId("b".repeat(64))
        val other = PeerId("c".repeat(64))
        val base = proof(k, "desktop", code, desk)
        assertContentEquals(base, proof(k, "desktop", code, desk))
        assertFalse(base.contentEquals(proof(k, "device", code, desk)))
        assertFalse(base.contentEquals(proof(k, "desktop", other, desk)))
        assertFalse(base.contentEquals(proof(k, "desktop", code, other)))
    }

    @Test fun randomCodesAreSixDigits() {
        repeat(1000) { assertTrue(PairingCode.random().digits.matches(Regex("\\d{6}"))) }
    }

    private companion object {
        const val KNOWN_ENDPOINT_HEX = "7104d15f4f2797e56052e620592e71ed744d9efc140c5931a2b1ce9912c2e83d"
        const val KNOWN_CONFIRM_HEX = "99cdb0be6d5ebdbfbffe4cb25beb580b3447fa8d7081fba8e4a8f39f7ef47f2f"
    }

    @Test fun matchCodeIsFourDigitsAndBindsEverything() {
        val key = ByteArray(32) { 7 }
        val ep = PeerId("a".repeat(64))
        val desk = PeerId("b".repeat(64))
        val nonce = ByteArray(16) { 1 }
        val code = matchCode(key, ep, desk, nonce)
        assertTrue(code.matches(Regex("\\d{4}")), code)
        assertEquals(code, matchCode(key, ep, desk, nonce.copyOf()))
        // Any other desktop id or nonce gives another code (for these fixed inputs).
        assertNotEquals(code, matchCode(key, ep, PeerId("c".repeat(64)), nonce))
        assertNotEquals(code, matchCode(key, ep, desk, ByteArray(16) { 2 }))
    }
}
