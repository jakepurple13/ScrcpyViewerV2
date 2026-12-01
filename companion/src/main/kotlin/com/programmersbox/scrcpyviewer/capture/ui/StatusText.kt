package com.programmersbox.scrcpyviewer.capture.ui

import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Subject of the certificate authority the desktop creates; see `CertAuthority`. */
const val CA_SUBJECT = "CN=Scrcpy Vwr Capture CA"

/**
 * Where this computer's CA is installed on this phone. [Different] is a CA with our name but another fingerprint:
 * another computer's, or this computer's from before its CA was made again.
 */
enum class CertState { System, User, Different, Missing }

data class StatusText(val title: String, val body: String)

/**
 * The headline and sentence for the status card. [certInstalled] is part of the contract for callers that want to
 * mention the certificate; the card shows it in its own row. [label] turns a package name into an app name.
 */
fun statusText(
    s: CaptureState,
    certInstalled: CertState,
    zone: ZoneId = ZoneId.systemDefault(),
    label: (String) -> String = { it },
): StatusText = when (s) {
    CaptureState.Idle -> StatusText("Not watching", "Start from the Network tab in Scrcpy Vwr on your computer.")
    is CaptureState.Watching -> if (s.packages.isEmpty()) {
        StatusText("Ready", "Pick an app to watch in Scrcpy Vwr on ${s.computer}.")
    } else {
        StatusText("Watching ${apps(s.packages.size)}", "Sending to Scrcpy Vwr on ${s.computer} over USB")
    }
    is CaptureState.Disconnected -> {
        val lost = "Lost Scrcpy Vwr at ${clock(s.at, zone)}."
        val body = when {
            s.mode == CaptureMode.All -> "$lost Watching stopped, so every app uses the network normally again."
            s.packages.isEmpty() -> "$lost No app was being watched."
            else -> {
                val verb = if (s.packages.size == 1) "uses" else "use"
                "$lost Watching stopped, so ${joinNames(s.packages.map(label))} $verb the network normally again."
            }
        }
        StatusText("Computer disconnected", body)
    }
}

/** The notification's title; its text is [text]'s body. */
fun notificationTitle(s: CaptureState, text: StatusText): String = when (s) {
    is CaptureState.Watching -> if (s.packages.isEmpty()) "Waiting for an app to watch" else "${text.title} for Scrcpy Vwr"
    CaptureState.Idle -> "Waiting for Scrcpy Vwr"
    is CaptureState.Disconnected -> text.title
}

/** "1 app", "2 apps". */
fun apps(n: Int): String = "$n app${if (n == 1) "" else "s"}"

private fun joinNames(names: List<String>): String = when (names.size) {
    1 -> names[0]
    else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
}

private fun clock(at: Long, zone: ZoneId): String =
    DateTimeFormatter.ofPattern("h:mm", Locale.US).format(Instant.ofEpochMilli(at).atZone(zone))

/** One certificate of Android's trust store: its alias (`system:` or `user:` first), subject and DER bytes. */
class StoreCert(val alias: String, val subject: String, val der: ByteArray)

/**
 * Where the CA in [pushedDer] (the one the desktop pushed, as DER) is in [store], matched by SHA-256 fingerprint:
 * every computer's CA has the same subject. Without a pushed CA there is nothing to match: [CertState.Missing].
 */
fun certStateFor(pushedDer: ByteArray?, store: List<StoreCert>): CertState {
    if (pushedDer == null) return CertState.Missing
    val want = sha256Hex(pushedDer)
    val ours = store.filter { sha256Hex(it.der) == want }
    return when {
        ours.any { it.alias.startsWith("system:") } -> CertState.System
        ours.isNotEmpty() -> CertState.User
        store.any { it.subject.equals(CA_SUBJECT, ignoreCase = true) } -> CertState.Different
        else -> CertState.Missing
    }
}

fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Looks for the CA the desktop pushed to [pushed] in Android's trust store ([certStateFor]). */
fun readCertState(pushed: File): CertState = try {
    val der = if (pushed.isFile) {
        pushed.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it).encoded }
    } else {
        null
    }
    val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
    val certs = store.aliases().toList().mapNotNull { alias ->
        val cert = store.getCertificate(alias) as? X509Certificate ?: return@mapNotNull null
        StoreCert(alias, cert.subjectX500Principal.name, cert.encoded)
    }
    certStateFor(der, certs)
} catch (_: Exception) {
    CertState.Missing
}
