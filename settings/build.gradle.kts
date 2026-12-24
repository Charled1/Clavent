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
    namespace = "dev.clavent.settings"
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
    // WorkMode lives in :policy; the proactive defaults/counters AppSettings persists live in :proactive;
    // DecisionConfig in :decision; DshRoute/SessionRouteCodec in :engine.
    implementation(project(":policy"))
    implementation(project(":proactive"))
    implementation(project(":decision"))
    implementation(project(":engine"))
    // ReadVoice (the persisted reply voice) lives in :voice.
    implementation(project(":voice"))
    // ProviderSecrets/ProviderCatalog/ProviderSpec live in :mcp.
    implementation(project(":mcp"))
    // ShizukuState (SetupSteps' wizard state) lives in :shizuku.
    implementation(project(":shizuku"))
    // PrivilegedBackendChoice (the picked privileged shell AppSettings persists) lives in :selfadb.
    implementation(project(":selfadb"))
    // AgentTask.inQuietHours (QuietHours) lives in :automation.
    implementation(project(":automation"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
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
