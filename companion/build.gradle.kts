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

    // Release signing comes from CI secrets. Without them a local build uses the debug key; a tagged release fails.
    val keystoreBase64 = System.getenv("COMPANION_KEYSTORE")
    val releaseSigning = if (!keystoreBase64.isNullOrBlank()) {
        signingConfigs.create("release") {
            val keystore = layout.buildDirectory.file("companion-release.jks").get().asFile
            keystore.parentFile.mkdirs()
            keystore.writeBytes(Base64.getMimeDecoder().decode(keystoreBase64))
            storeFile = keystore
            storePassword = System.getenv("COMPANION_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("COMPANION_KEY_ALIAS")
            keyPassword = System.getenv("COMPANION_KEYSTORE_PASSWORD")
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
