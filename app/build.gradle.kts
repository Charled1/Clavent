import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.gradle.testing.jacoco.tasks.JacocoReport
import java.io.ByteArrayInputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile

val gitShortHash: String =
    providers.exec {
        commandLine("git", "rev-parse", "--short", "HEAD")
    }.standardOutput.asText.get().trim()

// ADR-0077: versionCode is the git commit count, so every commit (and therefore every release) increases it;
// the old constant 8 meant two different builds could claim the same code and no update check could tell them apart.
val gitCommitCount: Int =
    providers.exec {
        commandLine("git", "rev-list", "--count", "HEAD")
    }.standardOutput.asText.get().trim().toInt()

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    // Budget store (ADR-0034): Room with KSP; schemas exported to app/schemas and committed.
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
    // Style gate promised in ADR-0020; runs in CI (see .github/workflows/ci.yml "Lint").
    alias(libs.plugins.ktlint)
    // G2/A3: unit-test coverage (core Gradle plugin, no new dependency).
    jacoco
    // G2/A2 (ADR-0058): static analysis beyond formatting; CI runs detekt with a baseline.
    alias(libs.plugins.detekt)
}

// version.properties holds the version's name; the public copy has no history, so there it also carries the commit count.
val versionFile =
    Properties().apply { load(providers.fileContents(rootProject.layout.projectDirectory.file("version.properties")).asText.get().reader()) }
val appVersionCode: Int = maxOf(gitCommitCount, versionFile.getProperty("code")?.trim()?.toInt() ?: 0)

android {
    namespace = "dev.clavent"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.clavent"
        // ADR-0104: only explicitly requested personal APKs include the keyless sports route.
        val personalSports = providers.gradleProperty("personalSports").orNull == "true"
        buildConfigField("boolean", "PERSONAL_SPORTS", personalSports.toString())
        minSdk = 29
        // 28 on purpose: targetSdk >= 29 forbids executing binaries from app storage, which proot needs (ADR-0008).
        targetSdk = 28
        // ADR-0077: grows with every commit; a shallow checkout would shrink it, so release builds need full history.
        versionCode = appVersionCode
        versionName = "${versionFile.getProperty("name").trim()}-$gitShortHash"
        ndk { abiFilters += "arm64-v8a" }
        // The golden-task runner (ADR-0020) drives a real chat turn; invoked one task at a time via -e evalTask.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Spike (ADR-0056): device tests target forgeSpike so its APK
    // (dev.clavent.forge) installs beside the daily app, never over it.
    testBuildType = "forgeSpike"

    // Release keystore (S-6): gitignored keystore.properties at the repo root keeps the passwords out of the repo.
    // The personalRelease config is created only when that file exists so configuration still works on machines
    // without it; verifyReleaseSigning (below) fails the release build itself when it is missing, so a release
    // can never silently fall back to the debug key.
    val keystoreProps = rootProject.file("keystore.properties")
    signingConfigs {
        if (keystoreProps.exists()) {
            create("personalRelease") {
                val props = Properties().apply { keystoreProps.inputStream().use { load(it) } }
                storeFile = rootProject.file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // The build to install on the phone: not debuggable (Compose is far faster) and shrunk by R8. The debug-key
        // fallback keeps non-release configuration working only; verifyReleaseSigning aborts preReleaseBuild when
        // keystore.properties is missing, so this fallback never actually signs a release.
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (keystoreProps.exists()) signingConfigs.getByName("personalRelease") else signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // P0 spike (ADR-0056): same code as debug, different applicationId so the
        // spike installs side-by-side with the daily app on the phone and never
        // overwrites it. Exists only on the spike branch; never for release.
        create("forgeSpike") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".forge"
            matchingFallbacks += listOf("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        aidl = true
        buildConfig = true
    }

    // MemoryDatabase lives in :memory (G2/A1); MemoryMigrationTest loads its schemas from test assets.
    sourceSets["androidTest"].assets.srcDir("../memory/schemas")
    sourceSets["androidTest"].assets.srcDir("../health/schemas")
    sourceSets["androidTest"].assets.srcDir("../data/schemas")

    testOptions {
        // Robolectric screenshot tests (ADR-0060) need merged resources on the unit-test classpath.
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            // Whole-page screenshots do not fit in Gradle's 512 MB default. One worker took 340 s of a 10.5 min run.
            it.maxHeapSize = "1536m"
            it.maxParallelForks = 3
            // Lets HttpURLConnection send the Origin header in McpHttpServerTest.
            it.systemProperty("sun.net.http.allowRestrictedHeaders", "true")
            // Robolectric loads conscrypt natives by name; extractConscryptNatives (below) puts them here.
            val nativesDir = layout.buildDirectory.dir("roborazzi/conscrypt-natives").get().asFile
            it.systemProperty(
                "java.library.path",
                nativesDir.absolutePath + System.getProperty("path.separator") + (it.systemProperties["java.library.path"] ?: ""),
            )
            // Robolectric (ADR-0060) loads conscrypt natives by name; on Windows they must be
            // extracted from the uber jar onto java.library.path (see extractConscryptNatives below).
            // -Proborazzi.test.record=true re-records baseline screenshots instead of comparing.
            if (project.hasProperty("roborazzi.test.record")) {
                it.systemProperty("roborazzi.test.record", "true")
            }
        }
    }

    packaging {
        // DSH native libraries must be extracted on install; legacy proot binaries are no longer shipped.
        jniLibs {
            useLegacyPackaging = true
            excludes +=
                setOf(
                    "**/libproot.so",
                    "**/libproot-loader.so",
                    "**/libproot-loader32.so",
                    "**/libtalloc.so",
                    "**/libandroid-shmem.so",
                )
        }
        resources {
            excludes +=
                setOf(
                    "/META-INF/{AL2.0,LGPL2.1}",
                    "META-INF/INDEX.LIST",
                    "META-INF/io.netty.versions.properties",
                )
        }
    }

    lint {
        // ExpiredTargetSdkVersion is intentional, see targetSdk above.
        disable += "ExpiredTargetSdkVersion"
    }
}

// Extracts conscrypt natives for Robolectric test JVMs (Windows cannot load them from the uber jar).
val extractConscryptNatives by tasks.registering(Copy::class) {
    val uber = configurations.detachedConfiguration(dependencies.create(libs.conscrypt.openjdk.uber.get()))
    from(zipTree(uber.singleFile)) {
        include("META-INF/native/**")
        eachFile { path = name }
    }
    into(layout.buildDirectory.dir("roborazzi/conscrypt-natives"))
}
tasks.withType<Test>().configureEach {
    dependsOn(extractConscryptNatives)
}

room {
    schemaDirectory("$projectDir/schemas")
}

ktlint {
    // G2/A2 (2026-12-10): this gate was red on thousands of pre-existing violations, so it caught
    // nothing. The baseline freezes them; any new violation still fails CI. Shrink the baseline by
    // formatting files as they are touched (ktlintFormat on those files, then regenerate).
    baseline.set(file("config/ktlint/baseline.xml"))
}

detekt {
    // G2/A2 (ADR-0058): same adoption shape as ktlint — the baseline freezes existing findings,
    // new ones fail CI. Default rules plus config/detekt/detekt.yml (Composable naming only).
    buildUponDefaultConfig = true
    config.setFrom(file("config/detekt/detekt.yml"))
    baseline = file("config/detekt/baseline.xml")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// G2/A3 coverage: line coverage of the debug unit tests as XML + HTML under
// build/reports/jacocoDebugUnitTestReport (CI runs this task and uploads the XML).
tasks.register<JacocoReport>("jacocoDebugUnitTestReport") {
    dependsOn("testDebugUnitTest")
    executionData.setFrom(
        fileTree(layout.buildDirectory.dir("jacoco")) {
            include("testDebugUnitTest.exec")
        },
    )
    classDirectories.setFrom(
        // Kotlin classes land here, not in intermediates/javac (empty for this project).
        fileTree(layout.buildDirectory.dir("tmp/kotlin-classes/debug")) {
            exclude(
                "**/R.class",
                "**/R\$*.class",
                "**/BuildConfig.*",
                "**/Manifest*.*",
                "**/*Test*.*",
                "android/**",
            )
        },
    )
    sourceDirectories.setFrom(files("src/main/java"))
    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(false)
    }
}

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    // G2/A1: the pure policy core lives in :policy (same package); the Android/UI-coupled
    // remainder (ApprovalCenter, DshApprovals, PolicyEngine…) stays here for now.
    implementation(project(":policy"))
    implementation(project(":mcp"))
    implementation(project(":chat"))
    implementation(project(":budget"))
    implementation(project(":decision"))
    implementation(project(":memory"))
    implementation(project(":invest"))
    implementation(project(":futures"))
    implementation(project(":browser"))
    implementation(project(":automation"))
    implementation(project(":proactive"))
    implementation(project(":engine"))
    implementation(project(":voice"))
    implementation(project(":settings"))
    implementation(project(":keepalive"))
    implementation(project(":sports"))
    implementation(project(":unlock"))
    implementation(project(":shizuku"))
    implementation(project(":selfadb"))
    implementation(project(":health"))
    implementation(project(":tools"))
    implementation(project(":eval"))
    implementation(project(":data"))
    implementation(project(":assistant"))
    implementation(project(":overlay"))
    // BYOK API vault (ADR-0067): definitions/counters in prefs, keys in SecretStore.
    implementation(project(":apivault"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.ktor.server.core)
    implementation(libs.ktor.server.cio)
    implementation(libs.kotlinx.serialization.json)
    // On-device Gemini Nano through AICore (diagnostics probe + ADR-0071 offline chat fallback)
    implementation("com.google.mlkit:genai-prompt:1.0.0-beta4")
    implementation(libs.shizuku.api)
    // ADR-0052: Piper reading voice through sherpa-onnx (vendored AAR, SHA-256 pinned in app/libs/README.md).
    implementation(files("libs/sherpa-onnx-1.13.8-static.aar"))
    implementation(libs.shizuku.provider)

    // On-device OCR for custom-drawn screens (ADR-0021): bundled ML Kit, no Play Services needed.
    implementation(libs.mlkit.text.recognition)

    // UniFFI runtime for libclavent_forge (ADR-0056): JNA Android AAR handles the
    // Rust/Kotlin boundary; the forge .so itself is built by native/forge.
    implementation("net.java.dev.jna:jna:5.14.0@aar")

    // Budget store (ADR-0034).
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)
    // Screenshot tests (ADR-0060): Roborazzi on Robolectric, test-scope only.
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.robolectric)
    // Robolectric on Windows needs the conscrypt natives (Roborazzi screenshot runs).
    testImplementation(libs.conscrypt.openjdk.uber)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    // The golden-task runner (ADR-0020): drives a real chat turn on the device, one task at a time.
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.room.testing)
}

fun download(url: String): ByteArray = URI(url).toURL().openStream().use { it.readBytes() }

fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

val jniDir = layout.projectDirectory.dir("src/main/jniLibs/arm64-v8a")
// ---- Embedded dsh engine: DSH-Android prebuilt Node runtime (Apache-2.0, see NOTICE) ----
// Pinned to DSH_REF 283a6eafeba171f744951c0d4f3182e47f8f197f; the tag is `native/prebuilt.sh key` for that commit.

val dshNativeTag = "native-node24.22.1-c5b68634a6"
val dshNativeSha256 = "0296ea617f56333bde16bf152806ac624605dd18142fb92b94f7f196723cde76"
val dshNativeUrl = "https://github.com/jackwener/DSH-Android/releases/download/$dshNativeTag/$dshNativeTag.tar.gz"

val fetchDshNative by tasks.registering {
    description = "Downloads DSH-Android's prebuilt libnode/libdshengine/libdshnode/rg into jniLibs."
    outputs.dir(jniDir)
    onlyIf { !jniDir.file("libnode.so").asFile.exists() || !jniDir.file("libdshengine.so").asFile.exists() }
    doLast {
        val dir = jniDir.asFile.apply { mkdirs() }
        val tarball = download(dshNativeUrl)
        check(sha256(tarball) == dshNativeSha256) { "DSH native tarball SHA256 mismatch" }
        TarArchiveInputStream(GzipCompressorInputStream(ByteArrayInputStream(tarball))).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                if (entry.isFile && entry.name.startsWith("arm64-v8a/") && entry.name.endsWith(".so")) {
                    dir.resolve(entry.name.substringAfterLast('/')).writeBytes(tar.readBytes())
                }
            }
        }
        listOf("libnode.so", "libdshengine.so", "libdshnode.so", "libc++_shared.so", "librg.so", "libdsh_flock.so").forEach {
            check(dir.resolve(it).exists()) { "$it missing from DSH native tarball" }
        }
    }
}

tasks.named("preBuild") { dependsOn(fetchDshNative) }

// ---- Rust media forge (ADR-0056): the .so is git-ignored and built by native/forge/build-android.ps1 ----
// A release without it installs fine but every forge tool (doc_create, image_chart, archive_create, …)
// fails at runtime with a native-library error; 2026-12-13 releases from a fresh checkout shipped that way.
val verifyForgeNative by tasks.registering {
    description = "Fails a release build when libclavent_forge.so is missing or names the builder's home folder."
    val forgeSo = jniDir.file("libclavent_forge.so").asFile
    doLast {
        check(forgeSo.isFile && forgeSo.length() > 0) {
            "libclavent_forge.so missing from ${forgeSo.parent}: run " +
                "powershell -ExecutionPolicy Bypass -File native/forge/build-android.ps1 -Abi arm64-v8a"
        }
        // Rust keeps source paths in panic messages; an unmapped build would publish the user name.
        val home = System.getProperty("user.home")
        val text = forgeSo.readText(Charsets.ISO_8859_1)
        check(listOf(home, home.replace('\\', '/')).none { text.contains(it, ignoreCase = true) }) {
            "libclavent_forge.so carries the home folder of this computer: rebuild it with " +
                "native/forge/build-android.ps1, which maps the paths away."
        }
    }
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(verifyForgeNative) }

// ---- Release signing (S-6): no keystore.properties, no release ----
// The signingConfig fallback above only keeps configuration working for debug/test tasks on machines without
// the file. A release build must never silently sign with the debug key, so fail preReleaseBuild up front.
// (The check only tests existence; key material and passwords are never read or printed here.)
val keystorePropsFile = rootProject.file("keystore.properties")

val verifyReleaseSigning by tasks.registering {
    description = "Fails a release build when keystore.properties is missing (no silent debug-key signing)."
    doLast {
        check(keystorePropsFile.isFile) {
            "keystore.properties is missing at ${keystorePropsFile.path}: a release build needs the " +
                "personalRelease signing config. Create keystore.properties at the repo root with storeFile, " +
                "storePassword, keyAlias and keyPassword (see the signingConfigs block in app/build.gradle.kts)."
        }
    }
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(verifyReleaseSigning) }

// ---- Version code (ADR-0077): the git commit count must keep beating the retired constant ----
// Installs built with the old constant 8 can only update to a strictly higher versionCode; a shallow checkout
// (or a reverted build script) would silently shrink gitCommitCount back under it.
val verifyVersionCode by tasks.registering {
    description = "Fails when versionCode (git commit count) does not beat the retired constant 8 (ADR-0077)."
    doLast {
        check(appVersionCode > 8) {
            "versionCode would be $appVersionCode, which does not beat the retired constant 8: " +
                "a full-history checkout is required (git fetch --unshallow) so every release increases it."
        }
    }
}

tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(verifyVersionCode) }
tasks.matching { it.name == "assembleRelease" }.configureEach { dependsOn(verifyVersionCode) }

// ---- Release APK native libraries: the packaged APK is the contract ----
// verifyForgeNative checks jniLibs before packaging; this finalizer opens the packaged release APK and
// fails if any native library the app loads at runtime is missing inside it (2026-12-13: libclavent_forge.so
// shipped missing from release APKs and every forge tool failed on the phone). Keep in step with the lib
// check in scripts/user-test-build.ps1.
val verifyReleaseNativeLibs by tasks.registering {
    description = "Fails when the release APK is missing a required native library under lib/arm64-v8a/."
    val releaseApk = layout.buildDirectory.file("outputs/apk/release/app-release.apk").get().asFile
    doLast {
        check(releaseApk.isFile) {
            "Release APK not found at ${releaseApk.path}: run :app:assembleRelease first " +
                "(verifyReleaseNativeLibs runs as its finalizer)."
        }
        val requiredLibs =
            listOf("libclavent_forge.so", "libjnidispatch.so", "libnode.so", "libdshengine.so", "libdshnode.so")
        val entries = ZipFile(releaseApk).use { zip -> zip.entries().asSequence().map { it.name }.toSet() }
        val missing = requiredLibs.filter { "lib/arm64-v8a/$it" !in entries }
        check(missing.isEmpty()) {
            "Release APK ${releaseApk.name} is missing native libraries: ${missing.joinToString()}. " +
                "Every lib/arm64-v8a entry of ${requiredLibs.joinToString()} must be packaged; rebuild the " +
                "missing library into jniLibs (native/forge/build-android.ps1 for libclavent_forge.so, " +
                ":app:fetchDshNative for the DSH libraries)."
        }
        // The .so alone is not enough: JNA and the UniFFI bindings resolve classes by name at runtime, so R8
        // must keep them unrenamed (proguard-rules.pro). 2026-12-13: the libs were packaged but R8 renamed
        // JNA, and every forge tool failed in release only.
        val mapping = layout.buildDirectory.file("outputs/mapping/release/mapping.txt").get().asFile
        if (mapping.isFile) {
            val text = mapping.readText()
            val renamed =
                listOf("com.sun.jna.Native", "uniffi.clavent_forge.RustBufferByReference")
                    .filter { cls -> !text.contains("$cls -> $cls:") }
            check(renamed.isEmpty()) {
                "R8 renamed or removed ${renamed.joinToString()}: forge needs the JNA/UniFFI keep rules in " +
                    "app/proguard-rules.pro."
            }
        }
    }
}

tasks.matching { it.name == "assembleRelease" }.configureEach { finalizedBy(verifyReleaseNativeLibs) }

// ---- Embedded chart library (ADR-0025): pinned npm tarball, extracted into assets ----
val lightweightChartsUrl = "https://registry.npmjs.org/lightweight-charts/-/lightweight-charts-4.2.0.tgz"
val lightweightChartsSha256 = "f509b4d65c69ccd93981dc6e12ed9a871cb637e2ea9a1d7077e0f2940dde9b9f"
val lightweightChartsJsSha256 = "46fc69534ec098f095bbcd1d9a26d693d39a8b9eeff7343536765b3dd28c2bdf"
val chartDir = layout.projectDirectory.dir("src/main/assets/chart")
val lightweightChartsJs = chartDir.file("lightweight-charts.standalone.production.js")

val fetchLightweightCharts by tasks.registering {
    description = "Downloads the pinned Lightweight Charts standalone build into assets/chart."
    inputs.property("url", lightweightChartsUrl)
    inputs.property("sha256", lightweightChartsSha256)
    outputs.file(lightweightChartsJs)
    onlyIf { !lightweightChartsJs.asFile.exists() || sha256(lightweightChartsJs.asFile.readBytes()) != lightweightChartsJsSha256 }
    doLast {
        val tar = download(lightweightChartsUrl)
        check(sha256(tar) == lightweightChartsSha256) { "Lightweight Charts SHA256 mismatch" }
        val dir = lightweightChartsJs.asFile.apply { parentFile.mkdirs() }
        TarArchiveInputStream(GzipCompressorInputStream(ByteArrayInputStream(tar))).use { archive ->
            while (true) {
                val entry = archive.nextEntry ?: break
                if (entry.isFile && entry.name == "package/dist/lightweight-charts.standalone.production.js") {
                    dir.writeBytes(archive.readBytes())
                }
            }
        }
        check(lightweightChartsJs.asFile.isFile) { "Lightweight Charts standalone file missing from tarball" }
        check(
            sha256(lightweightChartsJs.asFile.readBytes()) == lightweightChartsJsSha256,
        ) { "Lightweight Charts standalone SHA256 mismatch" }
    }
}

tasks.named("preBuild") { dependsOn(fetchLightweightCharts) }

// ---- Embedded dsh engine: JS bundle (engine/, DSH-Android js/ subset @ DSH_REF + claude-phone patches) ----
// node engine/scripts/build-engine.mjs: npm ci from the committed lockfile, patches, prune, deterministic zip.
// Runs only when an input under engine/ changes (tests excluded); needs Node >= 22.19 and the npm registry.

val engineSrc = rootProject.layout.projectDirectory.dir("engine")
val engineAssets = layout.projectDirectory.dir("src/main/assets")

val buildDshEngine by tasks.registering(Exec::class) {
    description = "Builds the dsh engine bundle (engine.zip + engine.sha256) into assets."
    // The Gradle :engine module shares this directory (src/, build/, config/, build.gradle.kts are
    // Kotlin-module files, not JS bundle inputs — excluding them also avoids implicit-dependency
    // validation against the module's own ktlint/detekt/test outputs).
    inputs.files(
        fileTree(engineSrc) {
            exclude("test/**", "node_modules/**", "build/**", "src/**", "config/**", "build.gradle.kts")
        },
    ).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(engineAssets.file("engine.zip"))
    outputs.file(engineAssets.file("engine.sha256"))
    workingDir = rootProject.projectDir
    commandLine("node", "engine/scripts/build-engine.mjs", "--out", engineAssets.asFile.absolutePath)
}

tasks.named("preBuild") { dependsOn(buildDshEngine) }
