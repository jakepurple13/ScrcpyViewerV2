plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.kotlinSerialization)
}

// Capture and remote-access code shared by the companion apps (phone & tablet `:companion`, Wear later). The apps
// hold only their UI; services, the native tunnel and the stores live here, in their original packages, because the
// desktop starts `.CaptureVpnService` by class name and tunnel_jni.c binds JNI by class name.
android {
    namespace = "com.programmersbox.scrcpyviewer.capture.core"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        minSdk = 29
        consumerProguardFiles("proguard-rules.pro")

        // libhevtunnel.so (src/main/cpp/README.md) is built for arm64 phones and x86_64 emulators only (arm64
        // emulator images run the arm64 build). This filters the native build, not the APK: 32-bit devices still
        // install the companion and keep the per-app capture, and HevTunnel.available is false there.
        externalNativeBuild {
            ndkBuild { abiFilters("arm64-v8a", "x86_64") }
        }
    }

    // The NDK hev-socks5-tunnel builds with (CI needs it installed: sdkmanager "ndk;<this version>").
    ndkVersion = "29.0.13113456"
    externalNativeBuild {
        ndkBuild { path = file("src/main/cpp/Android.mk") }
    }

    // Java 21: :remote-protocol is 21 bytecode with inline functions (iroh's jar needs 21); D8 accepts it.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    api(project(":capture-protocol"))
    // The desktop iroh jar (JNA + desktop natives) is swapped for iroh-android (the same computer.iroh classes, with
    // the JNA AAR and every Android ABI); remote-protocol's code runs unchanged on top.
    api(project(":remote-protocol")) {
        exclude(group = "computer.iroh", module = "iroh")
        exclude(group = "net.java.dev.jna")
    }
    implementation(libs.iroh.android)
    // An adb client for this device's own adbd (turning on network adb without a cable).
    implementation(libs.kadb.android)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    // For SerializationException from readControl on a malformed line.
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(testFixtures(project(":remote-protocol")))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
}
