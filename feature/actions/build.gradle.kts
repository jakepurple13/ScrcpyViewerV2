// Custom quick actions: the store, templates and import, the Actions screen, and the AI skill the app installs.
plugins {
    id("scrcpy.jvm")
    id("scrcpy.compose")
    id("scrcpy.koin")
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            implementation(project(":core:common"))
            implementation(project(":core:device"))
            implementation(project(":core:ui"))
            implementation(project(":core:mirror-api"))
            implementation(project(":core:agent-api"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.lifecycle.viewmodel)
            implementation(libs.lifecycle.runtime.compose)
        }
    }
}
