// Repro bundles: what each mirror window keeps of its last minute, saving it, and the repro window.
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
        }
        jvmTest.dependencies {
            implementation(project(":core:testing"))
        }
    }
}
