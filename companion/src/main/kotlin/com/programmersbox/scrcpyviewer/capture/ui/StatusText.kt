package com.programmersbox.scrcpyviewer.capture.ui

import com.programmersbox.scrcpyviewer.capture.CaptureState
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Subject of the certificate authority the desktop creates; see `CertAuthority`. */
const val CA_SUBJECT = "CN=Scrcpy Vwr Capture CA"

/** Where our CA is installed on this phone. */
enum class CertState { System, User, Missing }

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
        val names = joinNames(s.packages.map(label))
        val verb = if (s.packages.size == 1) "uses" else "use"
        StatusText(
            "Computer disconnected",
            "Lost Scrcpy Vwr at ${clock(s.at, zone)}. Watching stopped, so $names $verb the network normally again.",
        )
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
    0 -> "apps"
    1 -> names[0]
    else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
}

private fun clock(at: Long, zone: ZoneId): String =
    DateTimeFormatter.ofPattern("h:mm", Locale.US).format(Instant.ofEpochMilli(at).atZone(zone))

/** Looks for our CA in Android's trust store: aliases start with `system:` or `user:`. */
fun readCertState(): CertState = try {
    val store = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
    var found = CertState.Missing
    for (alias in store.aliases()) {
        val cert = store.getCertificate(alias) as? X509Certificate ?: continue
        if (!cert.subjectX500Principal.name.equals(CA_SUBJECT, ignoreCase = true)) continue
        if (alias.startsWith("system:")) return CertState.System
        found = CertState.User
    }
    found
} catch (_: Exception) {
    CertState.Missing
}
