// The Data tab and database viewer: app data through run-as or su, SQLite files opened on the computer.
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
            implementation(libs.nucleus.application)
            // The JDBC driver the viewer opens pulled databases with.
            implementation(libs.sqlite.jdbc)
        }
    }
}
