// What every module's tests share: the @Flaky mark, the Swing main dispatcher for scenes and the leaked-coroutine
// reporter (both registered through META-INF/services), and test constants. Every module's jvmTest depends on it
// (scrcpy.jvm).
plugins {
    id("scrcpy.jvm")
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.kotlin.test.junit)
            implementation(project(":core:common"))
            implementation(project(":core:device"))
        }
    }
}
