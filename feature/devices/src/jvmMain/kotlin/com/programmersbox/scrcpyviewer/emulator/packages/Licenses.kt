package com.programmersbox.scrcpyviewer.emulator.packages

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** As `sdkmanager` computes it, so what one tool accepts the other does too: line wrapping and indents don't count. */
internal fun licenseHash(text: String): String {
    val plain = text
        .replace(Regex("""(?<=\s)[ \t]*"""), "")
        .replace(Regex("""(?<!\n)\n(?!\n)"""), " ")
        .replace(Regex(" +"), " ")
        .trim()
    return MessageDigest.getInstance("SHA-1").digest(plain.encodeToByteArray()).toHexString()
}

internal fun licensesFolder(sdkRoot: Path): Path = sdkRoot.resolve("licenses")

/** `<sdk>/licenses/<id>`, one accepted hash a line. Android Studio reads and writes the same file. */
private fun licenseFile(license: License, sdkRoot: Path): Path = licensesFolder(sdkRoot).resolve(license.id)

/** Whether this text was accepted: after Google changes it, the older hash is not enough. */
internal fun isAccepted(license: License, sdkRoot: Path): Boolean {
    val hash = licenseHash(license.text)
    return runCatching { Files.readAllLines(licenseFile(license, sdkRoot)).any { it.trim() == hash } }
        .getOrDefault(false)
}

/** Throws when it can't be written, so that nothing is downloaded without it. */
internal fun accept(license: License, sdkRoot: Path) {
    if (isAccepted(license, sdkRoot)) return
    val file = licenseFile(license, sdkRoot)
    Files.createDirectories(file.parent)
    val before = if (Files.exists(file)) Files.readString(file) else ""
    val separator = if (before.isEmpty() || before.endsWith("\n")) "" else "\n"
    // Written beside it and moved over, so the other tools' hashes are never lost halfway.
    val next = file.resolveSibling(".${license.id}-${UUID.randomUUID()}.tmp")
    try {
        Files.writeString(next, before + separator + licenseHash(license.text) + "\n")
        Files.move(next, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(next)
    }
}

internal val License.title: String
    get() = when (id) {
        "android-sdk-license" -> "Android SDK License"
        "android-sdk-arm-dbt-license" -> "Android SDK Arm DBT License"
        "android-sdk-preview-license" -> "Android SDK Preview License"
        else -> "Android license"
    }
