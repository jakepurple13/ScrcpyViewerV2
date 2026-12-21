// The mirror window's Inspect tab: layout inspector, accessibility check and performance overlay.
plugins {
    id("scrcpy.jvm")
    id("scrcpy.compose")
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            implementation(project(":core:common"))
            implementation(project(":core:device"))
            implementation(project(":core:ui"))
        }
    }
}
