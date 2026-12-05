// The Devices and Presets screens: the device list, Wi-Fi pairing, emulators, device info and mirror presets.
plugins {
    id("scrcpy.jvm")
    id("scrcpy.compose")
    id("scrcpy.koin")
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            implementation(project(":core:common"))
            implementation(project(":core:device"))
            implementation(project(":core:ui"))
            implementation(project(":core:mirror-api"))
            implementation(project(":feature:traces"))
            implementation(project(":feature:bugreport"))
            implementation(project(":feature:remote"))
            implementation(libs.lifecycle.viewmodel)
            implementation(libs.lifecycle.runtime.compose)
            // The Wi-Fi pairing QR code.
            implementation(libs.qrose)
        }
        jvmTest.dependencies {
            // remoteInfo(): a linked device's RemoteInfo.
            implementation(project(":core:device", "testOutput"))
            // FakeShell and FakeAdb for the companion installer.
            implementation(project(":feature:network", "testOutput"))
        }
    }
}
