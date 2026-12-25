plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
    // Core Gradle plugin: `jacocoTestReport` over this module's unit tests.
    jacoco
}

android {
    namespace = "dev.clavent.voice"
    compileSdk = 36

    defaultConfig {
        minSdk = 29
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("com.google.protobuf:protobuf-javalite:4.33.5")
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    // ADR-0052: sherpa-onnx VAD/wake-word/TTS (vendored AAR, SHA-256 pinned in app/libs/README.md).
    implementation(files("../app/libs/sherpa-onnx-1.13.8-static.aar"))
    testImplementation(libs.junit)
}
