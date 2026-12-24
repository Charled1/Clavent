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
    namespace = "dev.clavent.tools"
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
    // PhoneTool types in :mcp; DiagLog/Hardline in :policy; ShizukuShell in :shizuku; PrivilegedShells in :selfadb.
    implementation(project(":mcp"))
    implementation(project(":policy"))
    implementation(project(":shizuku"))
    implementation(project(":selfadb"))
    // SkillDrafts lives in :chat.
    implementation(project(":chat"))
    // VoicePolicy narration levels live in :voice.
    implementation(project(":voice"))
    // ScreenVerdict for the ScreenDecider seam.
    implementation(project(":decision"))
    // PinPadPlan (keyguard-package check in the accessibility service).
    implementation(project(":unlock"))
    // BrowserStore/BrowserRead/BrowserNavigationPolicy (AppTools browser_read/browser_open) live in :browser.
    implementation(project(":browser"))
    // UserMemoryStore/ScreenNotes/DigestStore/VaultStore/SavedHit (memory tools) live in :memory.
    implementation(project(":memory"))
    // TaskRunner/AgentTask (automation tools) live in :automation.
    implementation(project(":automation"))
    // BudgetStore/BudgetRules/SuggestionRules (budget tools) live in :budget.
    implementation(project(":budget"))
    // OCR (ImageOcrTool / ScreenTools recognize).
    implementation(libs.mlkit.text.recognition)
    implementation(libs.androidx.core.ktx)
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
