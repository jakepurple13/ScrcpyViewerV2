// SPIKE: remote ADB over a relay. Not shipped. See spike-remote-adb/README.md.
plugins {
    alias(libs.plugins.androidApplication)
}

android {
    namespace = "com.programmersbox.scrcpyviewer.remotespike"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig {
        applicationId = "com.programmersbox.scrcpyviewer.remotespike"
        minSdk = 29
        targetSdk = 33
        versionCode = 1
        versionName = "0.1-spike"
    }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
