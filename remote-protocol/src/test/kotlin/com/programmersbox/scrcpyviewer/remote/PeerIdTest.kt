package com.programmersbox.scrcpyviewer.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class PeerIdTest {
    @Test fun parsesAndNormalizes() {
        val hex = "1EA541B5162E7D734D9F3E66C52BDC4346D9245AE0B76E1D5404B7A659F4A893"
        assertEquals(hex.lowercase(), PeerId.parse("  $hex ")!!.hex)
        assertNull(PeerId.parse("abc"))
        assertNull(PeerId.parse("z".repeat(64)))
        assertEquals("1ea541b5", PeerId.parse(hex)!!.short())
    }

    @Test fun secretNeverPrinted() {
        val s = SecretIdentity.generate()
        assertEquals(32, s.bytes.size)
        assertFalse(s.toString().contains(s.bytes.joinToString("") { "%02x".format(it) }))
        assertFailsWith<IllegalArgumentException> { SecretIdentity(ByteArray(31)) }
    }

    @Test fun secretBytesAreACopy() {
        val s = SecretIdentity.generate()
        val first = s.bytes
        first.fill(0)
        assertFalse(s.bytes.contentEquals(first))
    }
}
