pluginManagement {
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
include(":companion", ":companion-wear", ":companion-core", ":capture-protocol", ":remote-protocol")
