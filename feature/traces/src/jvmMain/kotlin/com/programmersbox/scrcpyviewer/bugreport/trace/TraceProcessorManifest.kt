package com.programmersbox.scrcpyviewer.bugreport.trace

/** The platforms Perfetto ships a prebuilt `trace_processor_shell` for; [arch] is its folder in the artifact bucket. */
enum class ToolPlatform(val arch: String, val fileName: String) {
    MacArm64("mac-arm64", "trace_processor_shell"),
    MacAmd64("mac-amd64", "trace_processor_shell"),
    WindowsAmd64("windows-amd64", "trace_processor_shell.exe"),
    LinuxAmd64("linux-amd64", "trace_processor_shell"),
    LinuxArm64("linux-arm64", "trace_processor_shell"),
}

/** One downloadable binary: never run unless the file on disk is exactly [bytes] long and hashes to [sha256]. */
data class ToolBuild(val version: String, val platform: ToolPlatform, val url: String, val bytes: Long, val sha256: String)

/**
 * The one pinned Perfetto release. Moving to a newer one is a code change (the user is asked before it downloads).
 * Sizes and hashes come from Perfetto's `python/perfetto/prebuilts/manifests/trace_processor_shell.py`, re-verified
 * by download.
 */
object TraceProcessorManifest {
    const val VERSION = "v59.1"
    private const val BASE = "https://commondatastorage.googleapis.com/perfetto-luci-artifacts"

    val builds: Map<ToolPlatform, ToolBuild> = listOf(
        build(ToolPlatform.MacArm64, 14_376_168, "8488edbefadfc4be152cda1d42d9bfcede8b47638295eb85eb3bad8cd148fdf4"),
        build(ToolPlatform.MacAmd64, 15_741_720, "df38039845244c353c399994748599345cf08f740491b5832e7feb9a4dbcc476"),
        build(ToolPlatform.WindowsAmd64, 15_872_000, "3acc5aca1c764541033a82ba3bb0a47524b5c3c0aa194eea8d9a7b0cdb346bdc"),
        build(ToolPlatform.LinuxAmd64, 15_885_448, "2434129a3af4dc9e2034a476f7b76447b490975213e301769310d3bd0d5d6458"),
        build(ToolPlatform.LinuxArm64, 14_859_080, "a08e4836171c87be3ba5834eef3489aa8803476d35f292ed7feaccae252747d0"),
    ).associateBy { it.platform }

    private fun build(platform: ToolPlatform, bytes: Long, sha256: String) = ToolBuild(
        version = VERSION,
        platform = platform,
        url = "$BASE/$VERSION/${platform.arch}/${platform.fileName}",
        bytes = bytes,
        sha256 = sha256,
    )
}

/** The pinned build for this computer, or null when Perfetto ships none for it (e.g. Windows on ARM). */
fun currentBuild(
    osName: String = System.getProperty("os.name"),
    osArch: String = System.getProperty("os.arch"),
): ToolBuild? {
    val os = osName.lowercase()
    val arm = when (osArch.lowercase()) {
        "aarch64", "arm64" -> true
        "x86_64", "amd64", "x64" -> false
        else -> return null
    }
    val platform = when {
        os.startsWith("mac") || os.startsWith("darwin") -> if (arm) ToolPlatform.MacArm64 else ToolPlatform.MacAmd64
        os.startsWith("windows") -> if (arm) null else ToolPlatform.WindowsAmd64
        os.startsWith("linux") -> if (arm) ToolPlatform.LinuxArm64 else ToolPlatform.LinuxAmd64
        else -> null
    } ?: return null
    return TraceProcessorManifest.builds.getValue(platform)
}
