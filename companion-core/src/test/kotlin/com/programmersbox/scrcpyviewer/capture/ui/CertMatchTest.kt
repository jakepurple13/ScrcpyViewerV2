package com.programmersbox.scrcpyviewer.capture.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class CertMatchTest {
    private val ours = byteArrayOf(1, 2, 3, 4)
    private val oldOurs = byteArrayOf(9, 9, 9)
    private val other = byteArrayOf(7, 7)

    private fun entry(alias: String, der: ByteArray, subject: String = CA_SUBJECT) = StoreCert(alias, subject, der)

    @Test fun noPushedCertificateIsMissing() {
        assertEquals(CertState.Missing, certStateFor(null, listOf(entry("user:abc.0", ours))))
    }

    @Test fun ourCertificateAsASystemCertificate() {
        val store = listOf(entry("system:aaa.0", other, "CN=Some Root"), entry("system:bbb.0", ours))
        assertEquals(CertState.System, certStateFor(ours, store))
    }

    @Test fun ourCertificateAsAUserCertificate() {
        assertEquals(CertState.User, certStateFor(ours, listOf(entry("user:bbb.0", ours))))
    }

    @Test fun systemWinsOverUser() {
        assertEquals(CertState.System, certStateFor(ours, listOf(entry("user:bbb.0", ours), entry("system:bbb.0", ours))))
    }

    @Test fun anotherComputersOrAnOldCaWithOurNameIsDifferent() {
        // Every install's CA has the same subject; only the fingerprint tells them apart.
        assertEquals(CertState.Different, certStateFor(ours, listOf(entry("user:bbb.0", oldOurs))))
        assertEquals(CertState.Different, certStateFor(ours, listOf(entry("system:bbb.0", oldOurs))))
    }

    @Test fun nothingWithOurNameIsMissing() {
        assertEquals(CertState.Missing, certStateFor(ours, listOf(entry("system:aaa.0", other, "CN=Some Root"))))
        assertEquals(CertState.Missing, certStateFor(ours, emptyList()))
    }

    @Test fun fingerprintIsSha256OfTheDer() {
        assertEquals(
            "9f64a747e1b97f131fabb6b447296c9b6f0201e79fb3c5356e6c77e89b6a806a",
            sha256Hex(ours),
        )
    }
}
