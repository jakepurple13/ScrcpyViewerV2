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

// AGP checks the keystore exists in validateSigningRelease, before it signs.
tasks.configureEach {
    if (name.startsWith("validateSigning")) dependsOn(decodeCompanionKeystore)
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
    }

    // Release signing comes from CI secrets: COMPANION_KEYSTORE (base64 of the .jks), COMPANION_KEYSTORE_PASSWORD,
    // COMPANION_KEY_ALIAS and, when the key has its own password, COMPANION_KEY_PASSWORD (default: the keystore
    // password). Without them a local build uses the debug key; a tagged release fails. The keystore file is decoded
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
        if (System.getenv("GITHUB_REF").orEmpty().startsWith("refs/tags/v")) {
            throw GradleException("Companion signing secrets missing for a release build")
        }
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
    implementation(project(":capture-protocol"))
    implementation(libs.kotlinx.coroutines.core)
    // For SerializationException from readControl on a malformed line.
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.test.junit)
}
