// Perfetto traces: recording, the traces library, trace_processor_shell and the trace window with its tabs.
plugins {
    id("scrcpy.jvm")
    id("scrcpy.compose")
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.wire)
}

kotlin {
    sourceSets {
        // The Wire plugin generates the protobuf classes into commonMain (the only target is jvm).
        commonMain.dependencies {
            implementation(libs.wire.runtime)
        }
        jvmMain.dependencies {
            implementation(project(":core:common"))
            implementation(project(":core:device"))
            implementation(project(":core:ui"))
            implementation(project(":feature:logcat"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.ktor.client.core)
            implementation(libs.nucleus.application)
            implementation(libs.jna)
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.compose)
        }
        jvmTest.dependencies {
            implementation(libs.ktor.client.mock)
            // The tabs' query tests stand in for trace_processor with an in-memory SQLite.
            implementation(libs.sqlite.jdbc)
        }
    }
}

// trace_processor_shell's HTTP RPC (traces/TraceProcessorSession.kt), from the protos vendored from Perfetto.
wire {
    sourcePath {
        srcDir("src/jvmMain/proto")
    }
    root("perfetto.protos.QueryArgs", "perfetto.protos.QueryResult", "perfetto.protos.StatusResult")
    kotlin {}
}
