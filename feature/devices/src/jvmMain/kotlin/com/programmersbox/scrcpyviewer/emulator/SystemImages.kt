package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.hasContent
import java.nio.file.Files
import java.nio.file.Path

/** An SDK platform version. [minor] and [extension] tell apart releases that share a [major] level. */
data class ApiLevel(val major: Int, val minor: Int = 0, val extension: Int? = null) : Comparable<ApiLevel> {
    private val number: String get() = if (minor == 0) "$major" else "$major.$minor"

    /** "36", "36.1" or "36 ext 19". */
    val label: String get() = number + extension?.let { " ext $it" }.orEmpty()

    /** "android-36", "android-36.1" or "android-36-ext19". The SDK may name it otherwise ("android-37.0"). */
    val folder: String get() = "android-$number" + extension?.let { "-ext$it" }.orEmpty()

    override fun compareTo(other: ApiLevel): Int =
        compareValuesBy(this, other, { it.major }, { it.minor }, { it.extension })
}

private val apiFolderRegex = Regex("""android-(\d+)(?:\.(\d+))?(?:-ext(\d+))?""")

/** Null for betas, canaries and code names, which are not offered. */
internal fun parseApiFolder(name: String): ApiLevel? {
    val (major, minor, extension) = apiFolderRegex.matchEntire(name)?.destructured ?: return null
    return ApiLevel(major.toIntOrNull() ?: return null, minor.toIntOrNull() ?: 0, extension.toIntOrNull())
}

/**
 * A system image at [dir] (`<sdk>/system-images/<api>/<tag>/<abi>`). It is installed in the SDK, unless [download] says
 * what to fetch, and then [dir] is where it will be installed.
 */
data class SystemImage(
    val api: ApiLevel,
    val tag: String,
    val tagDisplay: String,
    val abi: String,
    val dir: Path,
    val download: RemotePackage? = null,
) {
    /** `image.sysdir.1`: the real folder names under the SDK, with forward slashes on every OS. */
    val sysdir: String get() = dir.toList().takeLast(4).joinToString("/", postfix = "/")

    val title: String
        get() {
            if (tag.startsWith("android-wear")) return tagDisplay.takeIf { it.startsWith("Wear OS") } ?: "Wear OS"
            val version = androidVersion(api.major) ?: return "API ${api.label}"
            return if (tag == "android-tv") "Android TV $version" else "Android $version"
        }
}

/** Tags that share a version row in the New emulator dialog, the preferred one first. */
internal val playStoreTags = listOf("google_apis_playstore")
internal val phoneTags = listOf("google_apis", "default")
internal val watchTags = listOf("android-wear", "android-wear-signed")
internal val tvTags = listOf("android-tv")
internal val tagRows = listOf(playStoreTags, phoneTags, watchTags, tvTags)

/**
 * The ABIs that run with hardware acceleration on this computer, the preferred one first. Most Android TV and old Wear
 * images only come as x86, which an x86_64 computer runs too.
 */
internal fun hostAbis(arch: String = System.getProperty("os.arch")): List<String> =
    if (arch.lowercase() in setOf("aarch64", "arm64")) listOf("arm64-v8a") else listOf("x86_64", "x86")

internal fun folders(dir: Path): List<Path> =
    runCatching { Files.list(dir).use { s -> s.filter { Files.isDirectory(it) }.toList() } }.getOrDefault(emptyList())

/**
 * The images of [sdkRoot], newest first: for each version and tag, the first of [abis] it has. A half-downloaded folder
 * (a file missing, or an empty system.img) is skipped.
 */
internal fun installedImages(sdkRoot: Path, abis: List<String>): List<SystemImage> =
    folders(sdkRoot.resolve("system-images")).flatMap { apiDir ->
        val api = parseApiFolder(apiDir.fileName.toString()) ?: return@flatMap emptyList()
        folders(apiDir).mapNotNull { tagDir -> abis.firstNotNullOfOrNull { readImage(api, tagDir.resolve(it), it) } }
    }.sortedWith(compareByDescending<SystemImage> { it.api }.thenBy { it.sysdir })

/** [image] as its installed files describe it, or [image] itself when they can't be read. */
internal fun installedImage(image: SystemImage): SystemImage = readImage(image.api, image.dir, image.abi) ?: image

private fun readImage(api: ApiLevel, dir: Path, abi: String): SystemImage? {
    if (!hasContent(dir.resolve("system.img"))) return null
    val properties = runCatching { parseIni(Files.readString(dir.resolve("source.properties"))) }.getOrNull()
        ?: return null
    val folderTag = dir.parent.fileName.toString()
    val tag = properties["SystemImage.TagId"]?.takeIf { it.isNotBlank() } ?: folderTag
    val tagDisplay = properties["SystemImage.TagDisplay"]?.takeIf { it.isNotBlank() } ?: tag
    return SystemImage(api, tag, tagDisplay, abi, dir)
}
