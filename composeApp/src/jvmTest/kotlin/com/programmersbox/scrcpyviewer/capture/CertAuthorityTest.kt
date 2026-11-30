package com.programmersbox.scrcpyviewer.capture

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.net.ssl.X509KeyManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CertAuthorityTest {
    private fun tempDir(): Path = Files.createTempDirectory("ca-test")

    private fun leafChain(authority: CertAuthority, host: String): Array<X509Certificate> {
        val km = authority.leafFor(host) as X509KeyManager
        return assertNotNull(km.getCertificateChain("leaf"))
    }

    @Test
    fun caIsCreatedOnceAndReloadedIdentically() {
        val dir = tempDir()
        val first = CertAuthority(dir)
        val second = CertAuthority(dir)
        assertEquals(first.caCert.serialNumber, second.caCert.serialNumber)
        assertEquals(first.caPem(), second.caPem())
        assertEquals("CN=Scrcpy Vwr Capture CA", first.caCert.subjectX500Principal.name)
        assertTrue(Files.exists(dir.resolve("ca.p12")))
    }

    @Test
    fun concurrentConstructionYieldsOneCa() {
        val dir = tempDir()
        val pool = Executors.newFixedThreadPool(6)
        try {
            val serials = pool.invokeAll(List(6) { Callable { CertAuthority(dir).caCert.serialNumber } }).map { it.get() }
            assertEquals(1, serials.toSet().size)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun leafChainsToCaWithDnsSan() {
        val authority = CertAuthority(tempDir())
        val leaf = leafChain(authority, "api.example.com").first()
        leaf.verify(authority.caCert.publicKey)
        val sans = leaf.subjectAlternativeNames.map { it[0] as Int to it[1] as String }
        assertEquals(listOf(2 to "api.example.com"), sans)
    }

    @Test
    fun leafForIpHasIpSan() {
        val authority = CertAuthority(tempDir())
        val leaf = leafChain(authority, "10.0.2.2").first()
        leaf.verify(authority.caCert.publicKey)
        val sans = leaf.subjectAlternativeNames.map { it[0] as Int to it[1] as String }
        assertEquals(listOf(7 to "10.0.2.2"), sans)
    }

    @Test
    fun sameHostReturnsCachedLeaf() {
        val authority = CertAuthority(tempDir())
        assertSame(authority.leafFor("a.example.com"), authority.leafFor("a.example.com"))
    }

    @Test
    fun serverContextBuilds() {
        val authority = CertAuthority(tempDir())
        assertNotNull(authority.serverContext("api.example.com").serverSessionContext)
    }

    @Test
    fun hashNameMatchesOpenSslSubjectHashOld() {
        // `openssl x509 -subject_hash_old -noout -in hash-fixture.pem` printed 291df3b4.
        val pem = javaClass.getResourceAsStream("/capture/hash-fixture.pem")!!.readBytes()
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(pem)) as X509Certificate
        assertEquals("291df3b4.0", CertAuthority.hashName(cert))
    }
}
