import dev.nucleusframework.desktop.application.dsl.ReleaseChannel
import dev.nucleusframework.desktop.application.dsl.ReleaseType
import dev.nucleusframework.desktop.application.dsl.TargetFormat
import java.net.URI
import java.net.URLClassLoader
import java.util.concurrent.ConcurrentHashMap
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.koinCompiler)
    alias(libs.plugins.nucleus)
    alias(libs.plugins.aboutLibraries)
    alias(libs.plugins.wire)
    alias(libs.plugins.testRetry)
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
    jvmToolchain(21)
    jvm()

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
            implementation(compose.desktop.currentOs)
            implementation(libs.compose.material3)
            implementation(compose.materialIconsExtended)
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
            implementation(project(":remote-protocol"))
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.core)
            implementation(libs.koin.annotations)
            implementation(libs.koin.compose)
            implementation(libs.koin.compose.viewmodel)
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
            implementation(libs.kotlin.test)
            implementation(project.dependencies.testFixtures(project(":remote-protocol")))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.mcp.kotlin.sdk.client)
            // Tests run scenes on the Swing thread; see TestMainDispatcherFactory. The app itself has no Swing.
            implementation(libs.kotlinx.coroutines.swing)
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

// The :companion-wear release APK, the Wear OS edition (BundledTools.companionWearApk).
val copyCompanionWearApk = tasks.register<Copy>("copyCompanionWearApk") {
    description = "Builds the Wear OS companion and copies its APK into composeApp/bundled/common."
    dependsOn(":companion-wear:assembleRelease")
    from(rootProject.layout.projectDirectory.file("companion-wear/build/outputs/apk/release/companion-wear-release.apk"))
    into(bundledDir.dir("common"))
    rename { "scrcpy-vwr-companion-wear.apk" }
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(downloadBundledTools, copyCompanionApk, copyCompanionWearApk) }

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
    dependsOn(downloadBundledTools, copyCompanionApk, copyCompanionWearApk)
    systemProperty("scrcpyviewer.bundledDir", bundledDir.asFile.absolutePath)
    jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dscrcpyviewer.devLabel=${devLabel.get()}") }
}

/** The most retries a @Flaky test may ask for (the test-retry plugin's cap for every test). */
val FLAKY_MAX_RETRIES = 3
val FLAKY_ANNOTATION = "com.programmersbox.scrcpyviewer.Flaky"

/**
 * The compiled test classes that use @Flaky on the class or any method: their class files name its descriptor. The
 * test-retry plugin's own annotation filter reads class annotations only, so the retry filter takes these class names.
 */
fun flakyClasses(task: Test): List<String> {
    val descriptor = "L${FLAKY_ANNOTATION.replace('.', '/')};".toByteArray()
    fun ByteArray.contains(part: ByteArray): Boolean =
        (0..size - part.size).any { i -> part.indices.all { this[i + it] == part[it] } }
    return task.testClassesDirs.files.filter { it.isDirectory }.flatMap { dir ->
        dir.walkTopDown()
            .filter { it.isFile && it.extension == "class" && it.readBytes().contains(descriptor) }
            .map { it.relativeTo(dir).path.removeSuffix(".class").replace(File.separatorChar, '.') }
            .filter { it != FLAKY_ANNOTATION }
            .toList()
    }
}

/**
 * After a passing run: logs each test that failed and then passed on a retry, with its @Flaky reason (and a GitHub
 * Actions warning on CI), and fails the build when a test failed more times than its @Flaky(retries) allows. Retries
 * run per class, so an unmarked test in a class with a @Flaky test may be retried too: its budget is 0, and a pass on
 * retry still fails the build.
 */
fun checkFlakyRetries(task: Test, failures: Map<Pair<String, String>, Int>) {
    if (failures.isEmpty()) return
    val urls = (task.testClassesDirs.files + task.classpath.files).map { it.toURI().toURL() }.toTypedArray()
    URLClassLoader(urls, ClassLoader.getPlatformClassLoader()).use { loader ->
        @Suppress("UNCHECKED_CAST")
        val flaky = loader.loadClass(FLAKY_ANNOTATION) as Class<out Annotation>
        val overBudget = mutableListOf<String>()
        for ((key, failed) in failures.toSortedMap(compareBy({ it.first }, { it.second }))) {
            val (className, testName) = key
            // Kotlin Multiplatform names a test "name[jvm]"; the JVM method keeps the backticked name with its spaces.
            val method = testName.removeSuffix("[jvm]")
            val type = runCatching { Class.forName(className, false, loader) }.getOrNull()
            val mark = type?.let { t ->
                t.methods.firstOrNull { it.name == method }?.getAnnotation(flaky) ?: t.getAnnotation(flaky)
            }
            val reason = mark?.let { it.javaClass.getMethod("reason").invoke(it) as String } ?: "(no @Flaky found)"
            val retries = mark?.let { it.javaClass.getMethod("retries").invoke(it) as Int } ?: 0
            val line = "Flaky test passed on retry: $className > $testName failed $failed time(s), " +
                "@Flaky allows $retries. Reason: $reason"
            task.logger.lifecycle(line)
            if (System.getenv("GITHUB_ACTIONS") == "true") println("::warning title=Flaky test::$line")
            if (failed > retries.coerceAtMost(FLAKY_MAX_RETRIES) || reason.isBlank()) overBudget += "$className > $testName"
        }
        if (overBudget.isNotEmpty()) {
            throw GradleException(
                "These tests passed only on a retry they are not allowed: more failures than @Flaky(retries), no " +
                    "@Flaky on the test, or a blank reason: " +
                    overBudget.joinToString("; "),
            )
        }
    }
}

// Offscreen screenshot tests are slow; run them only with -Pscreenshots.
// Real-device tests (*DeviceTest, *EndToEndTest) need attached devices; run them only with -PdeviceTests.
// The macOS cursor smoke (*MacSmokeTest) moves the real pointer; run it only with -PmacCursorSmoke.
// Frame-time benchmarks (*PerfTest) take minutes; run them only with -PperfTests.
tasks.matching { it.name == "jvmTest" }.configureEach {
    dependsOn(copyCompanionApk, copyCompanionWearApk)
    val screenshots = project.hasProperty("screenshots")
    val deviceTests = project.hasProperty("deviceTests")
    val macCursorSmoke = project.hasProperty("macCursorSmoke")
    val perfTests = project.hasProperty("perfTests")
    (this as Test).filter {
        if (screenshots) includeTestsMatching("*ScreenshotTest")
        if (deviceTests) {
            includeTestsMatching("*DeviceTest")
            includeTestsMatching("*EndToEndTest")
        }
        if (macCursorSmoke) includeTestsMatching("*MacSmokeTest")
        if (perfTests) includeTestsMatching("*PerfTest")
        if (!screenshots) excludeTestsMatching("*ScreenshotTest")
        if (!deviceTests) {
            excludeTestsMatching("*DeviceTest")
            excludeTestsMatching("*EndToEndTest")
        }
        if (!macCursorSmoke) excludeTestsMatching("*MacSmokeTest")
        if (!perfTests) excludeTestsMatching("*PerfTest")
    }
    // LeakedCoroutineReporter (jvmTest) writes each coroutine exception that escaped its test to stderr, tagged.
    // Print those in the build log with the test that was running: runTest later fails some other test with
    // UncaughtExceptionsBeforeTest, and without this line nothing names the test that leaked.
    (this as Test).addTestOutputListener(object : TestOutputListener {
        override fun onOutput(test: TestDescriptor, event: TestOutputEvent) {
            // One event per line; the reporter tags each line of the trace.
            if ("[leaked-coroutine-exception]" in event.message) {
                logger.lifecycle("Leaked coroutine exception while running ${test.className ?: "-"} > ${test.name}: ${event.message.trimEnd()}")
            }
        }
    })
    // @Flaky tests (jvmTest's Flaky.kt) that fail run again (the test-retry plugin, limited in doFirst to the classes
    // that use the mark). The plugin's retry count is one cap for all, so the listener below holds each test to its own
    // @Flaky(retries), and checkFlakyRetries logs every test that needed one.
    val retry = (this as Test).extensions.getByType<org.gradle.testretry.TestRetryTaskExtension>()
    // Many failures at once is a broken build, not flakes: don't spend time retrying it.
    retry.maxFailures.set(10)
    val flakyFailures = ConcurrentHashMap<Pair<String, String>, Int>()
    (this as Test).addTestListener(object : TestListener {
        override fun beforeSuite(suite: TestDescriptor) {}
        override fun afterSuite(suite: TestDescriptor, result: TestResult) {}
        override fun beforeTest(testDescriptor: TestDescriptor) {}
        override fun afterTest(test: TestDescriptor, result: TestResult) {
            val className = test.className ?: return
            if (result.resultType == TestResult.ResultType.FAILURE) flakyFailures.merge(className to test.name, 1) { a, b -> a + b }
        }
    })
    doFirst {
        flakyFailures.clear()
        // Read once the test classes are compiled. With no @Flaky test, nothing is retried (an empty filter would
        // let the plugin retry every class).
        val marked = flakyClasses(this as Test)
        retry.maxRetries.set(if (marked.isEmpty()) 0 else FLAKY_MAX_RETRIES)
        retry.filter.includeClasses.set(marked)
    }
    // Runs only when every test passed in the end, so each test counted here failed and then passed on a retry.
    doLast { checkFlakyRetries(this as Test, flakyFailures) }
    // On CI, log each test as it starts: when a job hangs and times out, the last STARTED line names the test.
    if (System.getenv("CI") == "true") {
        testLogging { events("started", "failed", "skipped") }
        // A fixed heap instead of a quarter of the runner's memory: with Gradle, xvfb, native Skia surfaces and
        // FFmpeg processes alongside, an uncapped test JVM ran the Linux runner out of memory.
        (this as Test).maxHeapSize = "2g"
        // The heap cap doesn't bound native memory (Skia surfaces, FFmpeg): one test JVM grew to 13 GB resident on
        // the 16 GB Linux runner and the runner died mid-step. A fresh JVM every 25 test classes (of about 220)
        // releases it. Most of that was tests not closing the images ImageComposeScene.render() returns (fixed in
        // SceneDriver); a fork of 25 classes now peaks near 1.4 GB, so this is a safety margin.
        forkEvery = 25
    }
    // RealReportProbeTest runs every bug report reader over a real report zip; local only, never on CI.
    project.findProperty("realReport")?.let {
        systemProperty("scrcpyviewer.realReport", it.toString())
        // The probe deletes the extracted (personal) text after the run unless -PrealReportKeep is set.
        if (project.hasProperty("realReportKeep")) systemProperty("scrcpyviewer.realReportKeep", "true")
        testLogging { showStandardStreams = true }
        outputs.upToDateWhen { false }
    }
    // TraceProcessorSessionIntegrationTest runs a downloaded trace_processor_shell; local only, never on CI.
    // -PtraceProcessorTrace optionally names a real .pftrace for it to load as well.
    project.findProperty("traceProcessor")?.let {
        systemProperty("scrcpyviewer.traceProcessor", it.toString())
        project.findProperty("traceProcessorTrace")?.let { trace ->
            systemProperty("scrcpyviewer.traceProcessorTrace", trace.toString())
        }
        // MemoryRealTest reads a Memory-preset trace (process stats and meminfo) when given.
        project.findProperty("traceProcessorMemoryTrace")?.let {
            systemProperty("scrcpyviewer.traceProcessorMemoryTrace", it.toString())
        }
        // PowerRealTest reads a Battery-preset trace (battery counters, power rails when the phone has them) when given.
        project.findProperty("traceProcessorPowerTrace")?.let {
            systemProperty("scrcpyviewer.traceProcessorPowerTrace", it.toString())
        }
        // TraceFactsRealTest also checks a sched + freq only trace (a bug report's) when given.
        project.findProperty("traceProcessorSchedTrace")?.let { systemProperty("scrcpyviewer.traceProcessorSchedTrace", it.toString()) }
        // TraceTimelineRealTest saves its rendering here (else to the temp folder).
        project.findProperty("timelinePng")?.let { systemProperty("scrcpyviewer.timelinePng", it.toString()) }
        testLogging { showStandardStreams = true }
        outputs.upToDateWhen { false }
    }
    if (deviceTests) {
        systemProperty("scrcpyviewer.deviceTests", "true")
        systemProperty("scrcpyviewer.bundledDir", layout.projectDirectory.dir("bundled").asFile.absolutePath)
        project.findProperty("deviceSerials")?.let { systemProperty("scrcpyviewer.deviceSerials", it.toString()) }
        project.findProperty("audioSeconds")?.let { systemProperty("scrcpyviewer.audioSeconds", it.toString()) }
        project.findProperty("debugPackage")?.let { systemProperty("scrcpyviewer.debugPackage", it.toString()) }
        project.findProperty("probeDir")?.let { systemProperty("scrcpyviewer.probeDir", it.toString()) }
        testLogging { showStandardStreams = true }
        outputs.upToDateWhen { false }
    }
}
