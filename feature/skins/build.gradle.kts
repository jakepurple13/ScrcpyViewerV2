// The skin editor window: edit a custom skin's JSON with a live preview.
plugins {
    id("scrcpy.jvm")
    id("scrcpy.compose")
    id("scrcpy.koin")
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            implementation(project(":core:common"))
            implementation(project(":core:ui"))
            implementation(libs.nucleus.application)
            implementation(libs.jna)
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.compose)
            implementation(libs.lifecycle.viewmodel)
        }
    }
}
