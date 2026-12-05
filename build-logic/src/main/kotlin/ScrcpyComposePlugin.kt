import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.compose.ComposePlugin
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/** A module with Compose UI: the Compose compiler and Compose Multiplatform for desktop, Material 3 and its icons. */
class ScrcpyComposePlugin : Plugin<Project> {
    override fun apply(project: Project) = with(project) {
        pluginManager.apply("org.jetbrains.kotlin.plugin.compose")
        pluginManager.apply("org.jetbrains.compose")
        extensions.configure<KotlinMultiplatformExtension> {
            sourceSets.getByName("jvmMain").dependencies {
                implementation(ComposePlugin.DesktopDependencies.currentOs)
                implementation(libs.lib("compose-material3"))
                implementation(ComposePlugin.Dependencies(project).materialIconsExtended)
            }
        }
    }
}
