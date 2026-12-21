// Run on many: one shell command, adb command, install, push or quick action on several phones at once.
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
            implementation(project(":feature:actions"))
            implementation(project(":feature:files"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.lifecycle.viewmodel)
            implementation(libs.lifecycle.runtime.compose)
        }
        jvmTest.dependencies {
            // FakeStepInput, for macros played on many phones.
            implementation(project(":feature:actions", "testOutput"))
        }
    }
}
