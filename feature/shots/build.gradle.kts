// The Shots tab: screenshots and screen recordings taken from a mirror, kept and shared.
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
            implementation(project(":core:mirror-api"))
            implementation(project(":feature:files"))
            implementation(libs.nucleus.application)
            implementation(libs.nucleus.share)
            implementation(libs.jna)
        }
    }
}
