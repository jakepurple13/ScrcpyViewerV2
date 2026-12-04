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
        // Kadb's transitive dependencies are published only on JitPack. Limited to that one group so nothing else
        // can ever resolve from it.
        maven("https://jitpack.io") { content { includeGroup("com.github.Flyfish233") } }
    }
}

rootProject.name = "ScrcpyViewer"
include(":composeApp")
include(":companion", ":companion-wear", ":companion-core", ":capture-protocol", ":remote-protocol")
