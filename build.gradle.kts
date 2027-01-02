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

// A library belongs to the first class loader that loads it, and Robolectric runs several in one JVM: each gets its own copy.
val brainCopies = 12
val copyBrain by tasks.registering {
    val host = file("native/beyin/build/host")
    val bridges = fileTree(host) { include("*clavent_brain.*") }
    inputs.files(bridges)
    outputs.dir(host.resolve("copies"))
    doLast {
        bridges.forEach { from ->
            val to = host.resolve("copies").apply { mkdirs() }
            repeat(brainCopies) { from.copyTo(to.resolve(from.name.replace("clavent_brain", "clavent_brain_$it")), overwrite = true) }
        }
    }
}

// Run the real JNI suite when built locally. CI must never pass by skipping it.
subprojects {
    if (name == "brain" || name == "engine" || name == "futures" || name == "app") {
        val host = rootProject.file("native/beyin/build/host")
        val required = providers.gradleProperty("requireBrain").orNull == "true"
        tasks.withType<Test>().configureEach {
            inputs.files(fileTree(host) { include("*.so", "*.dll", "*.dylib") })
            dependsOn(copyBrain)
            systemProperty("java.library.path", host.absolutePath + File.pathSeparator + host.resolve("copies").absolutePath)
            systemProperty("clavent.brainCopies", brainCopies)
            systemProperty("clavent.requireBrain", required)
            if (System.getProperty("os.name").startsWith("Windows")) {
                environment("PATH", host.absolutePath + File.pathSeparator + System.getenv("PATH"))
            }
        }
    }
}
