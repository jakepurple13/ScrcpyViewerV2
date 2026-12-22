// Macros: recording a mirror window's input as steps, and the Macros tab's state.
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
            implementation(project(":feature:actions"))
        }
        jvmTest.dependencies {
            implementation(project(":core:testing"))
            implementation(project(":feature:actions", "testOutput"))
        }
    }
}
