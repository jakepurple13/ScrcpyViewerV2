// The Files tab: browsing a phone's files, transfers both ways, drag in and out, and drops on the mirror window.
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
            implementation(libs.nucleus.share)
            implementation(libs.jna)
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.compose)
        }
    }
}
