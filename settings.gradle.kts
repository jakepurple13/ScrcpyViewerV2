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
include(":feature:inspect")
include(":feature:send")
include(":feature:macros")
include(":feature:repro")
include(":feature:actions")
include(":feature:devices")
include(":feature:mirror")
include(":feature:agent")
include(":feature:runmany")
include(":feature:skins")
include(":companion", ":capture-protocol")
