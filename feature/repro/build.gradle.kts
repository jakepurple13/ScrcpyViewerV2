// Repro bundles: what each mirror window keeps of its last minute, saving it, and the repro window.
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
            implementation(project(":feature:actions"))
            implementation(project(":feature:macros"))
            implementation(project(":feature:network"))
            implementation(project(":feature:bugreport"))
            implementation(project(":feature:traces"))
            implementation(project(":feature:logcat"))
            implementation(libs.nucleus.application)
            implementation(libs.kotlinx.serialization.json)
        }
        jvmTest.dependencies {
            implementation(project(":core:testing"))
            implementation(project(":feature:network", "testOutput"))
        }
    }
}
