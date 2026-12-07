plugins {
    `kotlin-dsl`
}

/** A Gradle plugin from the catalog as a dependency: its marker artifact, which brings the plugin's jar. */
fun Provider<PluginDependency>.marker(): Provider<String> =
    map { "${it.pluginId}:${it.pluginId}.gradle.plugin:${it.version}" }

dependencies {
    // compileOnly: the root build puts these plugins on the classpath (`apply false` in build.gradle.kts), so the
    // convention plugins use the same classes the modules get.
    compileOnly(libs.plugins.kotlinMultiplatform.marker())
    compileOnly(libs.plugins.composeMultiplatform.marker())
    compileOnly(libs.plugins.testRetry.marker())
    testImplementation(kotlin("test-junit"))
}

gradlePlugin {
    plugins {
        register("scrcpyJvm") {
            id = "scrcpy.jvm"
            implementationClass = "ScrcpyJvmPlugin"
        }
        register("scrcpyCompose") {
            id = "scrcpy.compose"
            implementationClass = "ScrcpyComposePlugin"
        }
        register("scrcpyKoin") {
            id = "scrcpy.koin"
            implementationClass = "ScrcpyKoinPlugin"
        }
    }
}
