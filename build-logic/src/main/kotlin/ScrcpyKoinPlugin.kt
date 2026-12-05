import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/** A module with Koin definitions: the Koin BOM and libraries, and the Koin compiler plugin. */
class ScrcpyKoinPlugin : Plugin<Project> {
    override fun apply(project: Project) = with(project) {
        pluginManager.apply("io.insert-koin.compiler.plugin")
        extensions.configure<KotlinMultiplatformExtension> {
            sourceSets.getByName("jvmMain").dependencies {
                implementation(project.dependencies.platform(libs.lib("koin-bom")))
                implementation(libs.lib("koin-core"))
                implementation(libs.lib("koin-annotations"))
                implementation(libs.lib("koin-compose"))
                implementation(libs.lib("koin-compose-viewmodel"))
            }
        }
    }
}
