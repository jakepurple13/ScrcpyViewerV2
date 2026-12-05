// Bug reports: capture from a phone, read a report zip, and the report window with its sections.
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
            implementation(project(":feature:files"))
            implementation(project(":feature:traces"))
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.nucleus.application)
            implementation(libs.nucleus.share)
            implementation(project.dependencies.platform(libs.koin.bom))
            implementation(libs.koin.compose)
        }
        jvmTest.dependencies {
            implementation(project(":feature:traces", "testOutput"))
            implementation(libs.sqlite.jdbc)
        }
    }
}

// Protobuf schemas vendored from AOSP (src/jvmMain/proto), decoded by the bug report viewer. Only what the viewer reads
// is generated: the pruned fields are skipped as unknown fields when a message is decoded.
wire {
    sourcePath {
        srcDir("src/jvmMain/proto")
    }
    root("Tombstone")
    prune("Tombstone#guest_arch")
    prune("Tombstone#guest_threads")
    prune("Tombstone#crash_details")
    prune("Tombstone#causes")
    prune("Tombstone#memory_mappings")
    prune("Tombstone#log_buffers")
    prune("Tombstone#open_fds")
    prune("Tombstone#stack_history_buffer")
    prune("Thread#registers")
    prune("Thread#memory_dump")
    prune("Signal#fault_adjacent_metadata")
    kotlin {}
}
