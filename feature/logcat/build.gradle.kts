// The logcat viewer: the mirror window's Logcat tab and its pop-out window, filters, export and the buffer agents read.
plugins {
    id("scrcpy.jvm")
    id("scrcpy.compose")
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            implementation(project(":core:common"))
            implementation(project(":core:device"))
            implementation(project(":core:ui"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.nucleus.application)
            implementation(libs.nucleus.share)
        }
    }
}
