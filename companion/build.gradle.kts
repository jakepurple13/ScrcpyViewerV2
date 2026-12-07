import java.util.Base64

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

// Same appVersion as composeApp (gradle.properties, -PappVersion= overrides). Keep the formula in step with
// companionVersionCode() in :capture-protocol; Gradle scripts cannot call it.
val appVersion = (findProperty("appVersion") as String?) ?: error("appVersion missing from gradle.properties")
val appVersionCode = appVersion.split('.').map { it.toInt() }.let { (major, minor, patch) ->
    major * 1_000_000 + minor * 1_000 + patch
}

val decodedKeystore = layout.buildDirectory.file("companion-release.jks")
val keystoreBase64 = providers.environmentVariable("COMPANION_KEYSTORE")

val decodeCompanionKeystore = tasks.register("decodeCompanionKeystore") {
    description = "Writes the release keystore from COMPANION_KEYSTORE (base64) when it is set."
    val out = decodedKeystore
    val encoded = keystoreBase64
    onlyIf { !encoded.orNull.isNullOrBlank() }
    outputs.file(out)
    // The secret is not an input, so Gradle cannot tell a changed secret from an unchanged one: always run.
    outputs.upToDateWhen { false }
    doLast {
        val file = out.get().asFile
        file.parentFile.mkdirs()
        file.writeBytes(Base64.getMimeDecoder().decode(encoded.get()))
    }
}

val checkCompanionSigning = tasks.register("checkCompanionSigning") {
    description = "Fails a release-signed build (COMPANION_SIGNING_REQUIRED=true) that has no signing secrets."
    val required = providers.environmentVariable("COMPANION_SIGNING_REQUIRED")
    val keystore = keystoreBase64
    doFirst {
        if (required.orNull == "true" && keystore.orNull.isNullOrBlank()) {
            throw GradleException("Companion signing secrets missing for a release build")
        }
    }
}

// AGP checks the keystore exists in validateSigningRelease, before it signs.
tasks.configureEach {
    if (name.startsWith("validateSigning")) dependsOn(decodeCompanionKeystore, checkCompanionSigning)
}

android {
    namespace = "com.programmersbox.scrcpyviewer.capture"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "com.programmersbox.scrcpyviewer.capture"
        minSdk = 29
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersion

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

    // Release signing comes from CI secrets: COMPANION_KEYSTORE (base64 of the .jks), COMPANION_KEYSTORE_PASSWORD,
    // COMPANION_KEY_ALIAS and, when the key has its own password, COMPANION_KEY_PASSWORD (default: the keystore
    // password). Without them a build uses the debug key (PR and test builds always do). Only the tagged package job
    // sets COMPANION_SIGNING_REQUIRED=true, and checkCompanionSigning then fails the build when the secrets are
    // missing; that check runs at execution time, so Gradle configuration never fails. The keystore file is decoded
    // by decodeCompanionKeystore when the build runs, never while Gradle configures.
    val releaseSigning = if (!System.getenv("COMPANION_KEYSTORE").isNullOrBlank()) {
        signingConfigs.create("release") {
            storeFile = decodedKeystore.get().asFile
            storePassword = System.getenv("COMPANION_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("COMPANION_KEY_ALIAS")
            keyPassword = System.getenv("COMPANION_KEY_PASSWORD")?.takeIf { it.isNotEmpty() }
                ?: System.getenv("COMPANION_KEYSTORE_PASSWORD")
        }
    } else {
        null
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = releaseSigning ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation("androidx.compose.material3:material3")
    implementation(libs.androidx.activity.compose)
    // The starting window: animated icon on Android 12+, a still icon on the right background on 10 and 11.
    implementation(libs.androidx.core.splashscreen)
    implementation(project(":capture-protocol"))
    implementation(libs.kotlinx.coroutines.core)
    // For SerializationException from readControl on a malformed line.
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
}
