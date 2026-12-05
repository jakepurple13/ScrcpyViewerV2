// The convention plugins every module of the app applies (scrcpy.jvm, scrcpy.compose, scrcpy.koin). Included from the
// root settings' pluginManagement; reads the root version catalog.
dependencyResolutionManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"
