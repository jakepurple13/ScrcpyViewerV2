import java.util.Base64

// The Wear OS edition of the companion (spec 3, 5.10): companion-core's services behind round-screen Remote and
// Capture pages (Wear Compose Material 3). Same package, signing key and versionCode as :companion; its versionName ends
// in "-wear", which is how the desktop tells the editions apart. Keep the signing setup in step with
// companion/build.gradle.kts.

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
        minSdk = 30
        targetSdk = 36
        versionCode = appVersionCode
        versionName = "$appVersion-wear"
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

    // Robolectric Compose tests need the merged resources and manifest.
    testOptions { unitTests.isIncludeAndroidResources = true }

    // Java 21: :remote-protocol is 21 bytecode with inline functions (iroh's jar needs 21); D8 accepts it.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    // iroh-android and Bouncy Castle both ship these files.
    packaging {
        // iroh (remote access) ships for arm64-v8a and armeabi-v7a (many watches run a 32-bit userspace on a 64-bit
        // CPU) and x86_64 (emulators); about 9-14 MB each. 32-bit x86 is left out: only old emulator images use it,
        // and it would add about 14 MB. hev-socks5-tunnel stays 64-bit only (HevTunnel.available). Where iroh is
        // missing the APK leaves JNA out too, and remote access reports itself unavailable (AndroidIroh.available).
        jniLibs {
            for (abi in listOf("armeabi", "x86", "mips", "mips64")) {
                excludes += listOf("lib/$abi/libiroh_ffi.so", "lib/$abi/libjnidispatch.so")
            }
        }
        resources {
            excludes += listOf("META-INF/LICENSE.md", "META-INF/NOTICE.md", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
            // iroh-android depends on the desktop jar for its classes; drop that jar's desktop natives.
            excludes += listOf("darwin-*/**", "linux-*/**", "win32-*/**")
            // Bouncy Castle's post-quantum tables; only its Argon2 and HMAC are used.
            excludes += "org/bouncycastle/pqc/**"
        }
    }
}

dependencies {
    implementation(project(":companion-core"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.wear.compose.material3)
    implementation(libs.androidx.wear.compose.foundation)
    implementation(libs.androidx.activity.compose)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
