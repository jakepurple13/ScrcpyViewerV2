import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.kotlinSerialization)
    `java-test-fixtures`
}

// Java 21: computer.iroh:iroh is built for 21. The desktop runs 21, and Android's D8 accepts 21 bytecode.
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_21) }
}

dependencies {
    // The JVM artifact carries desktop natives; Android consumers swap in computer.iroh:iroh-android.
    api(libs.iroh)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.bouncycastle.prov)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.coroutines.test)
    testFixturesApi(libs.kotlinx.coroutines.core)
}

tasks.test { useJUnitPlatform() }
