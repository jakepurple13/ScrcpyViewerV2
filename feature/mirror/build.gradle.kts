// The mirror window: the video, its toolbar and side panel, and the tabs each feature module contributes.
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
            implementation(project(":core:agent-api"))
            implementation(project(":feature:logcat"))
            implementation(project(":feature:files"))
            implementation(project(":feature:database"))
            implementation(project(":feature:traces"))
            implementation(project(":feature:bugreport"))
            implementation(project(":feature:shots"))
            implementation(project(":feature:network"))
            implementation(project(":feature:inspect"))
            implementation(project(":feature:send"))
            implementation(project(":feature:macros"))
            implementation(project(":feature:repro"))
            implementation(project(":feature:actions"))
            implementation(project(":feature:devices"))
            implementation(libs.lifecycle.viewmodel)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.nucleus.application)
            implementation(libs.jna)
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.compose)
        }
        jvmTest.dependencies {
            implementation(project(":feature:database", "testOutput"))
            implementation(project(":feature:traces", "testOutput"))
            implementation(project(":feature:bugreport", "testOutput"))
            implementation(project(":feature:network", "testOutput"))
            implementation(project(":feature:devices", "testOutput"))
            implementation(project(":feature:actions", "testOutput"))
            // SheetTabSwitchPerfTest opens a SQLite database.
            implementation(libs.sqlite.jdbc)
        }
    }
}
