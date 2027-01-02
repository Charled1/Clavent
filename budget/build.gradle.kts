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
    namespace = "dev.clavent.budget"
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
    // SuggestionRules reads NotificationEntry from :mcp.
    implementation(project(":mcp"))
    // Room entities (budget/db) live here; the database itself lives in :data (G2/A1).
    implementation(libs.room.runtime)
    // FileProvider (BudgetPdf share intent).
    implementation(libs.androidx.core.ktx)
    // The country the agent set up is kept as a small file (country/).
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
