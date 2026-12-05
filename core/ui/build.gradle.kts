// The app's shared UI: the theme and its styles, the adaptive building blocks (ui/common), window chrome and motion,
// navigation, onboarding and settings parts, and the pieces several screens share.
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
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.androidx.navigation3.ui)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.lifecycle.viewmodel)
            implementation(libs.nucleus.application)
            // Its ShareRequest / ShareAnchor are in this module's public API (Sharer).
            api(libs.nucleus.share)
            implementation(libs.nucleus.window.runtime)
            implementation(libs.nucleus.window.material3)
            implementation(libs.jna)
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.compose)
        }
    }
}
