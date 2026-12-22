// Agent access: the app's MCP server, its tools over every feature, permissions and control notices, and the Agents
// screen. The only module with the MCP SDK and the Ktor server.
plugins {
    id("scrcpy.jvm")
    id("scrcpy.compose")
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            implementation(project(":capture-protocol"))
            implementation(project(":core:common"))
            implementation(project(":core:device"))
            implementation(project(":core:ui"))
            implementation(project(":core:mirror-api"))
            implementation(project(":core:agent-api"))
            implementation(project(":feature:logcat"))
            implementation(project(":feature:files"))
            implementation(project(":feature:database"))
            implementation(project(":feature:traces"))
            implementation(project(":feature:bugreport"))
            implementation(project(":feature:shots"))
            implementation(project(":feature:network"))
            implementation(project(":feature:actions"))
            implementation(project(":feature:devices"))
            implementation(project(":feature:mirror"))
            implementation(project(":feature:send"))
            implementation(project(":feature:inspect"))
            implementation(project(":feature:repro"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.cio)
            implementation(libs.ktor.server.core)
            implementation(libs.ktor.server.cio)
            implementation(libs.ktor.server.sse)
            implementation(libs.mcp.kotlin.sdk.server)
            implementation(libs.nucleus.application)
            implementation(libs.nucleus.notification)
            implementation(libs.sqlite.jdbc)
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.compose)
        }
        jvmTest.dependencies {
            implementation(libs.mcp.kotlin.sdk.client)
            implementation(libs.ktor.client.mock)
            implementation(project(":feature:database", "testOutput"))
            implementation(project(":feature:traces", "testOutput"))
            // FakeStepInput, for play_macro.
            implementation(project(":feature:actions", "testOutput"))
            implementation(project(":feature:bugreport", "testOutput"))
            implementation(project(":feature:network", "testOutput"))
            implementation(project(":feature:devices", "testOutput"))
            implementation(project(":feature:mirror", "testOutput"))
        }
    }
}
