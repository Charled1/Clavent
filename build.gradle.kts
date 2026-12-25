buildscript {
    repositories { mavenCentral() }
    dependencies {
        // Build-time only: unpacking Termux .deb packages in app's fetchRuntime task (ADR-0008).
        classpath(libs.commons.compress)
        classpath(libs.xz)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.detekt) apply false
}

// One set of style rules for every module (ADR-0058): formatting has no exceptions, what detekt still finds is in each
// module's baseline and may only shrink.
subprojects {
    plugins.withId("io.gitlab.arturbosch.detekt") {
        extensions.configure<io.gitlab.arturbosch.detekt.extensions.DetektExtension> {
            buildUponDefaultConfig = true
            config.setFrom(rootProject.file("config/detekt.yml"))
            baseline = file("config/detekt/baseline.xml")
        }
        // Written by uniffi, not by hand.
        tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach { exclude("**/uniffi/**") }
        tasks.withType<io.gitlab.arturbosch.detekt.DetektCreateBaselineTask>().configureEach { exclude("**/uniffi/**") }
    }
}
