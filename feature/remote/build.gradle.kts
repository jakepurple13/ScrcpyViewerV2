// Remote access on the desktop: linked devices reached through iroh (RemoteBridge), their store and directory, USB
// setup and code linking, and the relay check. The Devices screen shows them; the app's RemoteModule wires them.
plugins {
    id("scrcpy.jvm")
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    sourceSets {
        jvmMain.dependencies {
            implementation(project(":core:common"))
            implementation(project(":core:device"))
            implementation(libs.kotlinx.serialization.json)
        }
        jvmTest.dependencies {
            implementation(project.dependencies.testFixtures(project(":remote-protocol")))
        }
    }
}
