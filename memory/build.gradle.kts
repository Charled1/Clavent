plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
    // Room (MemoryDatabase): schemas exported to memory/schemas and committed (G2/A1).
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
    // Core Gradle plugin: `jacocoTestReport` over this module's unit tests.
    jacoco
}

android {
    namespace = "dev.clavent.memory"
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
    // NotificationEntry/ProviderSecrets/untrusted in :mcp; DiagLog/Hardline in :policy.
    implementation(project(":mcp"))
    implementation(project(":policy"))
    // SuggestionRules (bill detection) lives in :budget.
    implementation(project(":budget"))
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}

room {
    schemaDirectory("$projectDir/schemas")
}

ktlint {
    // Same adoption shape as :app (G2/A2): existing findings frozen in the baseline.
    baseline.set(file("config/ktlint/baseline.xml"))
}

detekt {
    // ADR-0058 applies here too: baseline freezes existing findings, new ones fail.
    baseline = file("config/detekt/baseline.xml")
}
