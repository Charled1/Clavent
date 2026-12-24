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
    namespace = "dev.clavent.policy"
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
    // G2/A1: policy core types (PhoneTool, Risk, ToolContext) live in :mcp.
    implementation(project(":mcp"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    // NotificationCompat for ApprovalCenter's heads-up cards.
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.junit)
}

ktlint {
    // Same adoption shape as :app (G2/A2): existing findings frozen in the baseline.
    baseline.set(file("config/ktlint/baseline.xml"))
}

detekt {
    // ADR-0058 applies here too: baseline freezes existing findings, new ones fail.
    baseline = file("config/detekt/baseline.xml")
}
