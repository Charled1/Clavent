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
    namespace = "dev.clavent.proactive"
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
    // Decider/untrusted in :decision/:mcp; DiagLog in :policy; budget/futures/automation types in their modules.
    implementation(project(":mcp"))
    implementation(project(":policy"))
    implementation(project(":budget"))
    implementation(project(":decision"))
    implementation(project(":futures"))
    implementation(project(":automation"))
    implementation(project(":invest"))
    // NotificationCompat (ProactiveNotifier).
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
