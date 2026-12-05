// The Network tab: the Scrcpy Vwr Capture companion's tunnel, its local CA, and the captured requests.
plugins {
    id("scrcpy.jvm")
    id("scrcpy.compose")
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            implementation(project(":capture-protocol"))
            implementation(project(":core:common"))
            implementation(project(":core:device"))
            implementation(project(":core:ui"))
            implementation(project(":core:agent-api"))
            implementation(project(":feature:files"))
            implementation(project(":feature:database"))
            implementation(libs.kotlinx.serialization.json)
            // The capture CA and the per-host certificates the tunnel presents.
            implementation(libs.bouncycastle.bcpkix)
            implementation(libs.nucleus.application)
            implementation(libs.nucleus.share)
        }
    }
}
