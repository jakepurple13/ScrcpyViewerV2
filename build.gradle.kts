plugins {
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinSerialization) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.koinCompiler) apply false
    alias(libs.plugins.nucleus) apply false
    alias(libs.plugins.aboutLibraries) apply false
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.wire) apply false
    alias(libs.plugins.testRetry) apply false
}

// CI runs the tests of each OS as two jobs (.github/workflows/build.yml), one task each. The upper modules, which need
// nearly every module compiled, share a half; every other module with a jvmTest is in the other half, so a new module
// is tested without being listed here. Keep the halves about equal: compare the "Test" step times of the two jobs.
val upperTestModules = listOf(":composeApp", ":feature:agent", ":feature:mirror", ":feature:devices", ":feature:runmany")

tasks.register("jvmTestUpper") {
    group = "verification"
    description = "Runs jvmTest in the app and the modules just below it. With jvmTestLower, every module's tests."
    dependsOn(upperTestModules.map { "$it:jvmTest" })
}

tasks.register("jvmTestLower") {
    group = "verification"
    description = "Runs jvmTest in every module that jvmTestUpper leaves out."
    // Read when the task graph is built: every module is configured by then and has its jvmTest.
    dependsOn(provider { subprojects.filter { it.path !in upperTestModules && "jvmTest" in it.tasks.names }.map { "${it.path}:jvmTest" } })
}
