package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.AppDataDir
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.StringWriter
import java.math.BigInteger
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.X509ExtendedKeyManager

/**
 * The local certificate authority the capture proxy signs per-host certificates with.
 *
 * [dir] is the capture data directory (see [defaultDir]); the CA lives in `ca.p12` there and its private key is never
 * written anywhere else. Creation is serialized on a JVM-wide lock and the file lands through a temp file, so racing
 * instances end up with the same CA.
 */
class CertAuthority(dir: Path) {
    private val caKey: PrivateKey
    val caCert: X509Certificate

    private val leafKeys: KeyPair by lazy { newKeyPair() }
    private val leafCache = object : LinkedHashMap<String, KeyManager>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, KeyManager>) = size > LEAF_CACHE_SIZE
    }

    init {
        val (key, cert) = synchronized(createLock) { loadOrCreate(dir.resolve(FILE_NAME)) }
        caKey = key
        caCert = cert
    }

    /** The CA certificate as PEM. */
    fun caPem(): String = pem(caCert)

    /** File name for Android's `/system/etc/security/cacerts`: OpenSSL `subject_hash_old` plus `.0`. */
    fun caHashName(): String = hashName(caCert)

    /** A key manager presenting a certificate for [host] signed by this CA. Cached per host. */
    fun leafFor(host: String): KeyManager = synchronized(leafCache) {
        leafCache.getOrPut(host) { LeafKeyManager(leafKeys.private, arrayOf(issue(host), caCert)) }
    }

    fun serverContext(host: String): SSLContext =
        SSLContext.getInstance("TLS").apply { init(arrayOf(leafFor(host)), null, null) }

    private fun issue(host: String): X509Certificate {
        val now = System.currentTimeMillis()
        val name = if (isIp(host)) GeneralName(GeneralName.iPAddress, host) else GeneralName(GeneralName.dNSName, host)
        val utils = JcaX509ExtensionUtils()
        val builder = JcaX509v3CertificateBuilder(
            caCert, newSerial(), Date(now - DAY_MS), Date(now + LEAF_DAYS * DAY_MS),
            X500Name("CN=${rdnEscape(host)}"), leafKeys.public,
        )
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment))
        builder.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
        builder.addExtension(Extension.subjectAlternativeName, false, GeneralNames(name))
        builder.addExtension(Extension.authorityKeyIdentifier, false, utils.createAuthorityKeyIdentifier(caCert))
        builder.addExtension(Extension.subjectKeyIdentifier, false, utils.createSubjectKeyIdentifier(leafKeys.public))
        return convert(builder.build(signer(caKey)))
    }

    private class LeafKeyManager(
        private val key: PrivateKey,
        private val chain: Array<X509Certificate>,
    ) : X509ExtendedKeyManager() {
        private val aliases = arrayOf(ALIAS)
        override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String>? = null
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?): String? = null
        override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?): Array<String> = aliases
        override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: java.net.Socket?): String = ALIAS
        override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, engine: javax.net.ssl.SSLEngine?): String = ALIAS
        override fun getCertificateChain(alias: String?): Array<X509Certificate>? = if (alias == ALIAS) chain.copyOf() else null
        override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == ALIAS) key else null
    }

    companion object {
        private const val FILE_NAME = "ca.p12"
        private const val ALIAS = "leaf"
        private const val CA_ALIAS = "ca"
        private const val CA_SUBJECT = "CN=Scrcpy Vwr Capture CA"
        private const val LEAF_CACHE_SIZE = 256
        private const val DAY_MS = 24L * 60 * 60 * 1000
        private const val CA_DAYS = 3650L
        private const val LEAF_DAYS = 365L

        // The PKCS12 only needs a password to be well-formed; the file's permissions are the real protection.
        private val STORE_PASSWORD = "scrcpy-vwr-capture-ca".toCharArray()
        private val createLock = Any()
        private val random = SecureRandom()

        /** The capture data directory's name under the app data dir. */
        const val DIR_NAME = "capture"

        /** `AppDataDir.root()/capture`. */
        fun defaultDir(): Path = AppDataDir.root().resolve(DIR_NAME)

        /** OpenSSL `subject_hash_old` of [cert]: MD5 of the DER subject, first four bytes little-endian, plus `.0`. */
        fun hashName(cert: X509Certificate): String {
            val md5 = MessageDigest.getInstance("MD5").digest(cert.subjectX500Principal.encoded)
            val value = (md5[0].toInt() and 0xff) or ((md5[1].toInt() and 0xff) shl 8) or
                ((md5[2].toInt() and 0xff) shl 16) or ((md5[3].toInt() and 0xff) shl 24)
            return "%08x.0".format(value)
        }

        private fun newKeyPair(): KeyPair =
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048, random) }.generateKeyPair()

        private fun newSerial() = BigInteger(127, random).add(BigInteger.ONE)

        private fun signer(key: PrivateKey) = JcaContentSignerBuilder("SHA256withRSA").build(key)

        private fun convert(holder: org.bouncycastle.cert.X509CertificateHolder): X509Certificate =
            JcaX509CertificateConverter().getCertificate(holder)

        private fun isIp(host: String) = host.contains(':') || IPV4.matches(host)
        private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

        private fun rdnEscape(value: String) = value.replace(Regex("""([,+"\\<>;=#])"""), "\\\\$1")

        private fun pem(cert: X509Certificate): String = StringWriter().apply {
            write("-----BEGIN CERTIFICATE-----\n")
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(cert.encoded).let { write(it) }
            write("\n-----END CERTIFICATE-----\n")
        }.toString()

        private fun loadOrCreate(file: Path): Pair<PrivateKey, X509Certificate> {
            if (Files.exists(file)) return load(file)
            Files.createDirectories(file.parent)
            val (key, cert) = generate()
            val tmp = Files.createTempFile(file.parent, "ca", ".tmp")
            try {
                restrict(tmp)
                KeyStore.getInstance("PKCS12").apply {
                    load(null, null)
                    setKeyEntry(CA_ALIAS, key, STORE_PASSWORD, arrayOf(cert))
                    Files.newOutputStream(tmp).use { store(it, STORE_PASSWORD) }
                }
                try {
                    Files.move(tmp, file)
                } catch (_: FileAlreadyExistsException) {
                    // Another process won the race; use its CA.
                    return load(file)
                }
            } finally {
                Files.deleteIfExists(tmp)
            }
            return key to cert
        }

        private fun load(file: Path): Pair<PrivateKey, X509Certificate> {
            val store = KeyStore.getInstance("PKCS12")
            Files.newInputStream(file).use { store.load(it, STORE_PASSWORD) }
            return (store.getKey(CA_ALIAS, STORE_PASSWORD) as PrivateKey) to (store.getCertificate(CA_ALIAS) as X509Certificate)
        }

        private fun generate(): Pair<PrivateKey, X509Certificate> {
            val pair = newKeyPair()
            val now = System.currentTimeMillis()
            val name = X500Name(CA_SUBJECT)
            val builder = JcaX509v3CertificateBuilder(
                name, newSerial(), Date(now - DAY_MS), Date(now + CA_DAYS * DAY_MS), name, pair.public,
            )
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
            builder.addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign))
            builder.addExtension(Extension.subjectKeyIdentifier, false, JcaX509ExtensionUtils().createSubjectKeyIdentifier(pair.public))
            return pair.private to convert(builder.build(signer(pair.private)))
        }

        private fun restrict(file: Path) {
            try {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"))
            } catch (_: UnsupportedOperationException) {
                // Windows: the per-user data directory is already private.
            }
        }
    }
}
