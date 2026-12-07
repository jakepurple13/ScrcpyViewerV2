// What features know of AI agents without depending on :feature:agent: device windows agents talk through, agent
// labels, session activity and the AI tools' settings.
plugins {
    id("scrcpy.jvm")
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            implementation(project(":core:common"))
            implementation(libs.kotlinx.coroutines.core)
        }
    }
}
