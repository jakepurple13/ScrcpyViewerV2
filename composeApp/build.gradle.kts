import dev.nucleusframework.desktop.application.dsl.ReleaseChannel
import dev.nucleusframework.desktop.application.dsl.ReleaseType
import dev.nucleusframework.desktop.application.dsl.TargetFormat
import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    // Kotlin Multiplatform (jvm), the test setup and :core:testing; Compose; Koin (build-logic).
    id("scrcpy.jvm")
    id("scrcpy.compose")
    id("scrcpy.koin")
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.nucleus)
    alias(libs.plugins.aboutLibraries)
    alias(libs.plugins.wire)
}

// Single source of truth: feeds packageVersion and the generated APP_VERSION constant shown in the window title.
// Lives in the root gradle.properties, shared with :companion. Local update tests only: -PappVersion=1.6.1 builds a
// "newer" package.
val appVersion = findProperty("appVersion") as String? ?: error("appVersion missing from gradle.properties")

// The capture companion's identity. The versionCode formula repeats companionVersionCode() in :capture-protocol
// (and companion/build.gradle.kts); CompanionInstallerTest asserts they agree.
val companionPackage = "com.programmersbox.scrcpyviewer.capture"
val companionVersionCode = appVersion.split('.').map { it.toInt() }.let { (major, minor, patch) ->
    major * 1_000_000 + minor * 1_000 + patch
}

// The scrcpy-server release the app bundles (downloadBundledTools); Settings › Help › About shows it.
val scrcpyServerVersion = "5.0"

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

            internal const val APP_VERSION = "$version"

            """.trimIndent()
        )
        val constants = info.entries.joinToString("\n") { (name, value) -> "    const val $name = \"$value\"" }
        dir.resolve("BuildInfo.kt").writeText(
            "package com.programmersbox.scrcpyviewer\n\n" +
                "/** Versions of what this build bundles, from composeApp/build.gradle.kts and libs.versions.toml. */\n" +
                "internal object BuildInfo {\n$constants\n}\n"
        )
    }
}

// Settings › Help › Open-source licenses reads aboutlibraries.json from the classpath. It is generated on every build
// (never committed) from the jvm runtime dependencies plus composeApp/config/libraries (the bundled tools), into a
// build dir that is a jvmMain resource dir, so tests, runs and packages always get a fresh list.
val licensesResourceDir = layout.buildDirectory.dir("generated/aboutLibrariesResources")

aboutLibraries {
    collect {
        configPath = layout.projectDirectory.dir("config")
    }
    export {
        // Only what the licenses dialog shows: the JSON ships in the app and tests read it on a memory-tight runner.
        excludeFields.addAll(
            "funding", "targets", "metadata",
            "Developer.organisationUrl", "Organization.url", "Scm.connection", "Scm.developerConnection",
        )
        prettyPrint = false
    }
    exports {
        create("jvm") {
            outputFile = licensesResourceDir.map { it.file("aboutlibraries.json") }
        }
    }
    library {
        // One entry per library, not one per platform artifact (foo and foo-jvm / foo-desktop).
        mergePlatformArtifacts = true
        // FFmpeg is listed once, as a bundled tool with its LGPL v3+ licence (config/libraries/ffmpeg.json).
        exclusionPatterns.add(Regex("^org\\.bytedeco:ffmpeg$").toPattern())
    }
}

// The plugin registers it with the jvm target (kotlin { jvm() } below), so it is referenced by name.
val exportLicenses = "exportLibraryDefinitionsJvm"

val hostOs: String = System.getProperty("os.name").lowercase()

val hostClassifier: String = run {
    val os = hostOs
    val arch = System.getProperty("os.arch").lowercase()
    val isArm = arch == "aarch64" || arch == "arm64"
    when {
        os.contains("mac") -> if (isArm) "macosx-arm64" else "macosx-x86_64"
        os.contains("win") -> "windows-x86_64"
        else -> "linux-x86_64"
    }
}

kotlin {
    sourceSets {
        // The Wire plugin generates the protobuf classes into commonMain (the only target is jvm).
        commonMain.dependencies {
            implementation(libs.wire.runtime)
        }
        jvmMain {
            kotlin.srcDir(generateAppVersion)
            resources.srcDir(files(licensesResourceDir).builtBy(exportLicenses))
        }
        jvmMain.dependencies {
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.cio)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
            implementation(libs.androidx.navigation3.ui)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.qrose)
            implementation(libs.bouncycastle.bcpkix)
            implementation(project(":capture-protocol"))
            implementation(libs.nucleus.updater)
            implementation(libs.nucleus.application)
            implementation(libs.nucleus.share)
            implementation(libs.nucleus.window.runtime)
            implementation(libs.nucleus.window.material3)
            implementation(libs.nucleus.taskbar.progress.tao)
            implementation(libs.nucleus.tray)
            implementation(libs.nucleus.notification)
            implementation(libs.jna)
            implementation(libs.aboutlibraries.core)
            implementation(libs.aboutlibraries.compose.core)
            implementation(libs.sqlite.jdbc)
            implementation(libs.ktor.server.core)
            implementation(libs.ktor.server.cio)
            implementation(libs.ktor.server.sse)
            implementation(libs.mcp.kotlin.sdk.server)
            // Only icon and resource parsing is used: the signing parts (BouncyCastle) and annotations stay out.
            implementation("net.dongliu:apk-parser:${libs.versions.apk.parser.get()}") {
                exclude(group = "org.bouncycastle")
                exclude(group = "com.google.code.findbugs")
            }
            val ffmpeg = libs.versions.ffmpeg.get()
            val javacpp = libs.versions.javacpp.get()
            implementation("org.bytedeco:ffmpeg:$ffmpeg")
            implementation("org.bytedeco:ffmpeg:$ffmpeg:$hostClassifier")
            implementation("org.bytedeco:javacpp:$javacpp")
            implementation("org.bytedeco:javacpp:$javacpp:$hostClassifier")
        }
        jvmTest.dependencies {
            implementation(libs.ktor.client.mock)
            implementation(libs.mcp.kotlin.sdk.client)
        }
    }
}

// Protobuf schemas vendored from AOSP (src/jvmMain/proto), decoded by the bug report viewer. Only what the viewer reads
// is generated: the pruned fields are skipped as unknown fields when a message is decoded.
wire {
    sourcePath {
        srcDir("src/jvmMain/proto")
    }
    root("Tombstone")
    // trace_processor_shell's HTTP RPC (bugreport/trace/TraceProcessorSession.kt).
    root("perfetto.protos.QueryArgs", "perfetto.protos.QueryResult", "perfetto.protos.StatusResult")
    prune("Tombstone#guest_arch")
    prune("Tombstone#guest_threads")
    prune("Tombstone#crash_details")
    prune("Tombstone#causes")
    prune("Tombstone#memory_mappings")
    prune("Tombstone#log_buffers")
    prune("Tombstone#open_fds")
    prune("Tombstone#stack_history_buffer")
    prune("Thread#registers")
    prune("Thread#memory_dump")
    prune("Signal#fault_adjacent_metadata")
    kotlin {}
}

// Packaging is Nucleus' (a fork of Compose Desktop's that packages through electron-builder, so it needs Node.js).
// The Compose plugin stays applied for the compiler, dependencies and hot reload, but must not get an
// `application { }` block of its own.
nucleus.application {
    mainClass = "com.programmersbox.scrcpyviewer.MainKt"
    // The app runs on the JDK that runs Gradle (Java 25, see gradle/gradle-daemon-jvm.properties): the Tao backend
    // needs no JBR. Compilation stays on jvmToolchain(21). Nucleus 3 defaults to the toolchain JDK, so name Gradle's.
    javaHome = System.getProperty("java.home")
    // Nucleus' startup pack: a small starting heap capped at 25% of RAM, a GC while every window is idle or minimized,
    // and (Linux) two malloc arenas. Not the Serial collector: its full pauses would stutter the mirror's video and the
    // GIF export's frames, so G1 stays. Not singleJar: the flattened JAR keeps a signed dependency's (BouncyCastle's)
    // signature files, and the JVM refuses to start ("Invalid signature file digest for Manifest main attributes").
    // Not lastJdk: the app ships on JDK 25 (javaHome above turns it off anyway). Not partialRedraw yet: it is the
    // rendering pack, tried on its own.
    nucleusOptimization = true
    nucleusOptimization {
        serialGc = false
        singleJar = false
        lastJdk = false
        partialRedraw = false
    }
    // JDK 25 warns when JNI libraries (skiko, javacpp / ffmpeg) load without this.
    jvmArgs += "--enable-native-access=ALL-UNNAMED"
    // It also warns when javacpp's indexers call the terminally deprecated sun.misc.Unsafe memory methods.
    jvmArgs += "--sun-misc-unsafe-memory-access=allow"
    // Local update tests only: -PupdateFeed=http://127.0.0.1:<port> bakes a loopback update feed into the package
    // and -PdataDir an isolated data dir. See docs/nucleus-migration-report.md.
    (findProperty("updateFeed") as String?)?.let { jvmArgs += "-Dscrcpyviewer.updateFeed=$it" }
    (findProperty("dataDir") as String?)?.let { jvmArgs += "-Dscrcpyviewer.dataDir=$it" }
    nativeDistributions {
        // One updatable installer per OS. macOS also ships a ZIP: Nucleus' updater replaces the .app from it, and
        // the DMG is for first installs. Zip would build on every host, so the formats are picked per host.
        when {
            hostOs.contains("mac") -> targetFormats(TargetFormat.Dmg, TargetFormat.Zip)
            hostOs.contains("win") -> targetFormats(TargetFormat.Nsis)
            else -> targetFormats(TargetFormat.Deb)
        }
        // Never change packageName (or add windows/linux packageName overrides beyond the one below). It derives the
        // Windows electron-builder appId `com.app.ScrcpyViewer`, which NSIS uses to recognise an existing install, so a
        // change installs a second copy instead of upgrading. It is also Nucleus' app id on Windows (and Linux, via
        // linux.packageName), which names the folder of its update marker.
        packageName = "ScrcpyViewer"
        packageVersion = appVersion
        // For example ScrcpyViewer-1.6.0-mac-arm64.dmg; the plugin adds -nsis before .exe. Nucleus' updater picks
        // the file by extension (and that suffix) and by the arch in the name.
        artifactName = "ScrcpyViewer-\${version}-\${os}-\${arch}.\${ext}"
        modules("java.instrument", "java.management", "jdk.unsupported", "java.net.http", "java.sql")
        appResourcesRootDir.set(layout.projectDirectory.dir("bundled"))
        // Writes latest-mac.yml / latest.yml / latest-linux.yml next to the installers. Nothing is uploaded from
        // Gradle (publishMode stays Never); the release job in CI publishes them.
        publish {
            github {
                enabled = true
                owner = "jakepurple13"
                repo = "ScrcpyViewerV2"
                channel = ReleaseChannel.Latest
                releaseType = ReleaseType.Release
            }
        }
        macOS {
            // The id jpackage derived from the main class until 1.5.0. Keeping it keeps macOS privacy grants
            // (Local Network) across updates.
            bundleID = "com.programmersbox.scrcpyviewer"
            iconFile.set(project.file("icons/icon.icns"))
            // Without these, macOS Local Network privacy silently blocks the bundled adb server from reaching
            // phones over Wi-Fi ("No route to host") and from discovering them through mDNS.
            infoPlist {
                extraKeysRawXml = """
                    <key>NSLocalNetworkUsageDescription</key>
                    <string>Scrcpy Vwr connects to Android devices on your network for wireless debugging.</string>
                    <key>NSBonjourServices</key>
                    <array>
                        <string>_adb-tls-pairing._tcp</string>
                        <string>_adb-tls-connect._tcp</string>
                    </array>
                """.trimIndent()
            }
        }
        windows {
            iconFile.set(project.file("icons/icon.ico"))
            // Per-user one-click install under %LOCALAPPDATA%\Programs, so installing an update needs no UAC prompt.
            nsis {
                oneClick = true
                perMachine = false
            }
        }
        // Debian package names must be lowercase.
        linux {
            packageName = "scrcpyviewer"
            iconFile.set(project.file("icons/icon.png"))
            // electron-builder's deb target needs a maintainer; without one it requires an author email instead.
            debMaintainer = "jakepurple13 <jakepurple13@users.noreply.github.com>"
            // Setting this replaces electron-builder's default Depends, so those are listed first (as in the v1.22.0
            // .deb: GTK 3 for the window, xdg-utils, …). Then the system libraries the bundled FFmpeg's libavdevice
            // links (ALSA, PulseAudio, XCB, DRM) and udev. Ubuntu 24.04+ renamed ALSA's package to libasound2t64;
            // older releases and Debian have libasound2.
            debDepends = listOf(
                "libgtk-3-0", "libnotify4", "libnss3", "libxss1", "libxtst6", "xdg-utils", "libatspi2.0-0", "libuuid1",
                "libsecret-1-0",
                "libasound2t64 | libasound2", "libpulse0", "libxcb1", "libxcb-shm0", "libdrm2", "libudev1",
            )
        }
    }
}

val scrcpyServerUrl =
    "https://github.com/Genymobile/scrcpy/releases/download/v$scrcpyServerVersion/scrcpy-server-v$scrcpyServerVersion"
// SHA-256 of scrcpy-server v5.0 (matches the GitHub release asset digest).
val scrcpyServerSha256 = "26cbc9ad0aced6c2282455bef4fb43462605c1f8758c74b4ab1dbf818c229daa"

// platform-tools zip platform -> (bundled folder, files to keep from platform-tools/)
val platformToolsTargets = listOf(
    Triple("darwin", "macos-arm64", listOf("adb", "NOTICE.txt")),
    Triple("windows", "windows-x64", listOf("adb.exe", "AdbWinApi.dll", "AdbWinUsbApi.dll", "NOTICE.txt")),
    Triple("linux", "linux-x64", listOf("adb", "NOTICE.txt")),
)

val bundledDir = layout.projectDirectory.dir("bundled")
val downloadCacheDir = layout.buildDirectory.dir("bundled-downloads")

val downloadBundledTools = tasks.register("downloadBundledTools") {
    group = "build setup"
    description = "Downloads scrcpy-server 5.0 and Android platform-tools adb into composeApp/bundled."
    val serverOut = bundledDir.file("common/scrcpy-server")
    val adbOutputs = platformToolsTargets.flatMap { (_, folder, files) ->
        files.map { bundledDir.file("$folder/$it") }
    }
    outputs.files(serverOut, adbOutputs)
    // Up to date when every output file exists.
    outputs.upToDateWhen { (listOf(serverOut) + adbOutputs).all { it.asFile.isFile } }
    val cache = downloadCacheDir
    val serverUrl = scrcpyServerUrl
    val serverSha = scrcpyServerSha256
    val targets = platformToolsTargets
    val root = bundledDir
    val isWindowsHost = System.getProperty("os.name").lowercase().contains("win")
    doLast {
        fun download(url: String, dest: File) {
            dest.parentFile.mkdirs()
            URI(url).toURL().openStream().use { input ->
                dest.outputStream().use { input.copyTo(it) }
            }
        }

        val server = serverOut.asFile
        download(serverUrl, server)
        val actual = MessageDigest.getInstance("SHA-256").digest(server.readBytes())
            .joinToString("") { "%02x".format(it) }
        if (actual != serverSha) {
            server.delete()
            error("scrcpy-server SHA-256 mismatch: expected $serverSha but got $actual")
        }

        for ((os, folder, keep) in targets) {
            val zip = cache.get().asFile.resolve("platform-tools-latest-$os.zip")
            download("https://dl.google.com/android/repository/platform-tools-latest-$os.zip", zip)
            val outDir = root.asFile.resolve(folder).also { it.mkdirs() }
            ZipFile(zip).use { zf ->
                for (name in keep) {
                    val entry = zf.getEntry("platform-tools/$name") ?: error("$name missing from $zip")
                    val out = outDir.resolve(name)
                    zf.getInputStream(entry).use { ins -> out.outputStream().use { ins.copyTo(it) } }
                    // Executable bit is meaningless on Windows; skip it there.
                    if (!isWindowsHost && !name.contains('.')) out.setExecutable(true)
                }
            }
        }
    }
}

// The :companion release APK, bundled next to scrcpy-server (BundledTools.companionApk).
val copyCompanionApk = tasks.register<Copy>("copyCompanionApk") {
    description = "Builds the capture companion and copies its APK into composeApp/bundled/common."
    dependsOn(":companion:assembleRelease")
    from(rootProject.layout.projectDirectory.file("companion/build/outputs/apk/release/companion-release.apk"))
    into(bundledDir.dir("common"))
    rename { "scrcpy-vwr-capture.apk" }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(downloadBundledTools, copyCompanionApk) }

// Explicit as well as through the resource dir's builtBy: resources are processed after the licence export.
tasks.matching { it.name == "jvmProcessResources" }.configureEach { dependsOn(exportLicenses) }

// What a development run tests, shown in a "DEV" chip in every window's title bar (ui/window/DevLabel.kt):
// -PdevLabel="Logcat export: saved filter", else the current git branch. Packaged builds never get it.
val devLabel: Provider<String> = providers.gradleProperty("devLabel").orElse(
    providers.exec {
        commandLine("git", "rev-parse", "--abbrev-ref", "HEAD")
        workingDir = rootDir
        isIgnoreExitValue = true
    }.standardOutput.asText.map { it.trim() },
)

// Every JavaExec task (run, hot-reload, IDE-generated run tasks) gets the tools, the dev lookup dir and the dev label.
tasks.withType<JavaExec>().configureEach {
    dependsOn(downloadBundledTools, copyCompanionApk)
    systemProperty("scrcpyviewer.bundledDir", bundledDir.asFile.absolutePath)
    jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dscrcpyviewer.devLabel=${devLabel.get()}") }
}

// The test setup (filters, @Flaky retries, CI heap and forks, probe properties) is scrcpy.jvm's (build-logic). The
// app's tests also read the bundled companion APK.
tasks.matching { it.name == "jvmTest" }.configureEach { dependsOn(copyCompanionApk) }
