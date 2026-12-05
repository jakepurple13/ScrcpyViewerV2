import java.util.Properties

// What every module shares: settings and their store, theme values, OS and data dir helpers, telemetry, the HTTP
// client, Koin qualifiers, and the generated APP_VERSION and BuildInfo.
plugins {
    id("scrcpy.jvm")
    id("scrcpy.compose")
    id("scrcpy.koin")
    alias(libs.plugins.kotlinSerialization)
}

// Single source of truth: feeds packageVersion (:composeApp) and the generated APP_VERSION constant shown in the
// window title. Lives in the root gradle.properties, shared with :companion. Local update tests only:
// -PappVersion=1.6.1 builds a "newer" package.
val appVersion = findProperty("appVersion") as String? ?: error("appVersion missing from gradle.properties")

// The capture companion's identity. The versionCode formula repeats companionVersionCode() in :capture-protocol
// (and companion/build.gradle.kts); CompanionInstallerTest asserts they agree.
val companionPackage = "com.programmersbox.scrcpyviewer.capture"
val companionVersionCode = appVersion.split('.').map { it.toInt() }.let { (major, minor, patch) ->
    major * 1_000_000 + minor * 1_000 + patch
}

// The scrcpy-server release the app bundles (:composeApp's downloadBundledTools); Settings › Help › About shows it.
val scrcpyServerVersion = findProperty("scrcpyServerVersion") as String? ?: error("scrcpyServerVersion missing from gradle.properties")

// The versions Settings › Help › About shows, from this build. org.bytedeco:ffmpeg is "<FFmpeg>-<JavaCPP>".
val buildInfo = mapOf(
    "SCRCPY_SERVER_VERSION" to scrcpyServerVersion,
    "FFMPEG_VERSION" to libs.versions.ffmpeg.get().substringBefore('-'),
    "JAVACPP_VERSION" to libs.versions.javacpp.get(),
    "COMPOSE_VERSION" to libs.versions.compose.multiplatform.get(),
    "COMPANION_VERSION_CODE" to companionVersionCode.toString(),
    "COMPANION_PACKAGE" to companionPackage,
)

// PostHog telemetry config: Gradle properties first (CI passes -Pposthog.*), then the VCS-ignored local.properties.
// A build without a key has telemetry off. The key is a write-only project key, still never logged.
val localProps = Properties().apply {
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) }
}
fun telemetryProp(name: String): String =
    (providers.gradleProperty(name).orNull ?: localProps.getProperty(name))?.trim().orEmpty()
val posthogKey = telemetryProp("posthog.key")
val posthogHost = telemetryProp("posthog.host").ifEmpty { if (posthogKey.isNotEmpty()) "https://us.i.posthog.com" else "" }
val telemetryChannel = if (telemetryProp("posthog.channel") == "release") "release" else "dev"

val generateAppVersion = tasks.register("generateAppVersion") {
    val version = appVersion
    val info = buildInfo + mapOf(
        "POSTHOG_KEY" to posthogKey,
        "POSTHOG_HOST" to posthogHost,
        "TELEMETRY_CHANNEL" to telemetryChannel,
        // Debug builds always use the public relay (RelayConfig.effective); a string, read with toBoolean().
        "DEBUG_BUILD" to (telemetryChannel != "release").toString(),
    )
    val outDir = layout.buildDirectory.dir("generated/appVersion/kotlin")
    inputs.property("version", version)
    inputs.property("buildInfo", info)
    outputs.dir(outDir)
    doLast {
        val dir = outDir.get().dir("com/programmersbox/scrcpyviewer").asFile
        dir.mkdirs()
        dir.resolve("AppVersion.kt").writeText(
            """
            package com.programmersbox.scrcpyviewer

            const val APP_VERSION = "$version"

            """.trimIndent()
        )
        val constants = info.entries.joinToString("\n") { (name, value) -> "    const val $name = \"$value\"" }
        dir.resolve("BuildInfo.kt").writeText(
            "package com.programmersbox.scrcpyviewer\n\n" +
                "/** Versions of what this build bundles, from core/common/build.gradle.kts and libs.versions.toml. */\n" +
                "object BuildInfo {\n$constants\n}\n"
        )
    }
}

kotlin {
    sourceSets {
        jvmMain {
            kotlin.srcDir(generateAppVersion)
        }
        jvmMain.dependencies {
            // Remote access types (RelayConfig in AppSettings; PeerId and LinkPath on Device.remote): every module sees them.
            api(project(":remote-protocol"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.cio)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(libs.nucleus.window.runtime)
        }
        jvmTest.dependencies {
            implementation(libs.ktor.client.mock)
        }
    }
}
