// Talking to phones: adb, the scrcpy session and its video / audio decoding (FFmpeg through JavaCPP), media recording,
// installed apps, device files and links.
plugins {
    id("scrcpy.jvm")
    id("scrcpy.compose")
    alias(libs.plugins.kotlinSerialization)
}

// FFmpeg's and JavaCPP's native libraries for the machine that builds (and so packages) the app.
val hostClassifier: String = run {
    val os = System.getProperty("os.name").lowercase()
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
        jvmMain.dependencies {
            implementation(project(":core:common"))
            // The live layout channel to the companion.
            implementation(project(":capture-protocol"))
            implementation(libs.kotlinx.serialization.json)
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
            // The H.264 sample and its loader, shared with the repro tests.
            implementation(project(":core:testing"))
        }
    }
}

// WebMirrorBytesTest reads it: without this, a changed file would reuse the cached test result.
tasks.withType<Test>().configureEach {
    inputs.file(rootProject.file("site/try/test/control-bytes.json")).withPathSensitivity(PathSensitivity.RELATIVE)
}
