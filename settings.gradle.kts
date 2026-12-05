pluginManagement {
    // Convention plugins (scrcpy.jvm, scrcpy.compose, scrcpy.koin).
    includeBuild("build-logic")
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        // Kadb's transitive dependencies are published only on JitPack. Limited to that one group so nothing else
        // can ever resolve from it.
        maven("https://jitpack.io") { content { includeGroup("com.github.Flyfish233") } }
    }
}

rootProject.name = "ScrcpyViewer"
include(":composeApp")
include(":core:testing")
include(":core:common")
include(":core:device")
include(":core:ui")
include(":core:mirror-api")
include(":core:agent-api")
include(":feature:logcat")
include(":feature:files")
include(":feature:database")
include(":feature:traces")
include(":feature:bugreport")
include(":feature:shots")
include(":feature:network")
include(":feature:actions")
include(":feature:devices")
include(":feature:mirror")
include(":feature:agent")
include(":feature:remote")
include(":companion", ":companion-wear", ":companion-core", ":capture-protocol", ":remote-protocol")
