// What features know of the mirror windows without depending on :feature:mirror: mirror requests, the open mirrors,
// the sheet's focus and recording messages.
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
