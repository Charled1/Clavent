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
    namespace = "dev.clavent.assistant"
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
    // Suggestion/SuggestionKind (SuggestionLearning) live in :budget.
    implementation(project(":budget"))
    // VaultStore in :memory; NotificationStore in :tools; ChatItem in :chat; DiagLog in :policy; MCP types in :mcp.
    implementation(project(":memory"))
    implementation(project(":tools"))
    implementation(project(":chat"))
    implementation(project(":policy"))
    implementation(project(":mcp"))
    // Narration level in :settings; DismissStore in :proactive.
    implementation(project(":settings"))
    implementation(project(":proactive"))
    // ADR-0105: the live talk reuses the closing phrase of hands-free talk.
    implementation(project(":voice"))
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
