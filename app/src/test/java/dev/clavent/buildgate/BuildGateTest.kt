package dev.clavent.buildgate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * G2/A2 foundation: the ktlint gate in CI was red on thousands of pre-existing violations, so it
 * caught nothing. The existing violations are frozen in a baseline (new ones still fail), and
 * this test keeps the gate wired: baseline configured, baseline file present, CI runs ktlintCheck.
 */
class BuildGateTest {
    @Test fun `the ktlint baseline is configured, present and exercised by CI`() {
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle, gradle.contains("baseline.set(file(\"config/ktlint/baseline.xml\"))"))
        val baseline = File("config/ktlint/baseline.xml")
        assertTrue("baseline missing: ${baseline.path}", baseline.isFile && baseline.length() > 0)
        assertTrue(baseline.readText(), baseline.readText().contains("<baseline"))
        assertTrue(ciText(), ciText().contains("ktlintCheck"))
    }

    @Test fun `detekt is wired with a baseline, an ADR and a CI step`() {
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle, gradle.contains("libs.plugins.detekt"))
        assertTrue(gradle, gradle.contains("config/detekt/baseline.xml"))
        val baseline = File("config/detekt/baseline.xml")
        assertTrue("detekt baseline missing: ${baseline.path}", baseline.isFile && baseline.length() > 0)
        assertTrue(baseline.readText(), baseline.readText().contains("<SmellBaseline"))
        val adr = File("../docs/adr/0058-detekt.md")
        assertTrue("ADR-0058 missing: ${adr.path}", adr.isFile)
        assertTrue(ciText(), ciText().contains("detekt"))
    }

    @Test fun `the weekly golden-task smoke workflow runs the structural set and uploads coverage`() {
        val smoke = File("../.github/workflows/eval-smoke.yml")
        assertTrue("eval-smoke workflow missing: ${smoke.path}", smoke.isFile)
        val text = smoke.readText()
        assertTrue(text, text.contains("schedule:"))
        assertTrue(text, text.contains("cron:"))
        assertTrue(text, text.contains("EvalTaskSetTest"))
        assertTrue(text, text.contains("jacocoDebugUnitTestReport"))
        assertTrue(text, text.contains("upload-artifact"))
    }

    @Test fun `the policy module is included and the pure policy core lives there`() {
        assertTrue(rootText("settings.gradle.kts"), rootText("settings.gradle.kts").contains("\":policy\""))
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle, gradle.contains("project(\":policy\")"))
        val moved = rootFile("policy/build.gradle.kts")
        assertTrue("policy module build missing: ${moved.path}", moved.isFile)
        val hardlineHere = rootFile("policy/src/main/java/dev/clavent/policy/Hardline.kt")
        val hardlineThere = File("src/main/java/dev/clavent/policy/Hardline.kt")
        assertTrue("Hardline.kt should live in :policy", hardlineHere.isFile && !hardlineThere.isFile)
    }

    @Test fun `the mcp core types live in the mcp module and PolicyEngine moved to policy`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":mcp\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":mcp\")"))
        val policyGradle = rootText("policy/build.gradle.kts")
        assertTrue(policyGradle, policyGradle.contains("project(\":mcp\")"))
        val phoneTool = rootFile("mcp/src/main/java/dev/clavent/mcp/PhoneTool.kt")
        assertTrue("PhoneTool.kt should live in :mcp", phoneTool.isFile)
        assertFalse(File("src/main/java/dev/clavent/mcp/PhoneTool.kt").isFile)
        val engine = rootFile("policy/src/main/java/dev/clavent/policy/PolicyEngine.kt")
        assertTrue("PolicyEngine.kt should live in :policy", engine.isFile)
        assertFalse(File("src/main/java/dev/clavent/policy/PolicyEngine.kt").isFile)
        val store = rootFile("policy/src/main/java/dev/clavent/policy/AppAccessStore.kt")
        assertTrue("AppAccessStore.kt should live in :policy", store.isFile)
        assertFalse(File("src/main/java/dev/clavent/policy/AppAccessStore.kt").isFile)
    }

    @Test fun `approval leaves live in their modules not in app`() {
        // G2/A1 decoupling step: ApprovalCenter's leaf upward deps move first.
        val lookHere = rootFile("policy/src/main/java/dev/clavent/ui/ApprovalLook.kt")
        assertTrue("ApprovalLook.kt should live in :policy", lookHere.isFile)
        assertFalse(File("src/main/java/dev/clavent/ui/ApprovalLook.kt").isFile)
        val turns = rootFile("mcp/src/main/java/dev/clavent/mcp/ChatTurns.kt")
        assertTrue("ChatTurns.kt should live in :mcp", turns.isFile)
        assertFalse(File("src/main/java/dev/clavent/mcp/ChatTurns.kt").isFile)
        val pause = rootFile("mcp/src/main/java/dev/clavent/mcp/PauseGate.kt")
        assertTrue("PauseGate.kt should live in :mcp", pause.isFile)
        assertFalse(File("src/main/java/dev/clavent/mcp/PauseGate.kt").isFile)
        val change = rootFile("policy/src/main/java/dev/clavent/tools/screen/ScreenChange.kt")
        assertTrue("ScreenChange.kt should live in :policy", change.isFile)
        assertFalse(File("src/main/java/dev/clavent/tools/screen/ScreenChange.kt").isFile)
    }

    @Test fun `ApprovalCenter lives in the policy android library behind the host interface`() {
        val policyGradle = rootText("policy/build.gradle.kts")
        assertTrue(policyGradle, policyGradle.contains("libs.plugins.android.library"))
        val center = rootFile("policy/src/main/java/dev/clavent/policy/ApprovalCenter.kt")
        assertTrue("ApprovalCenter.kt should live in :policy", center.isFile)
        assertFalse(File("src/main/java/dev/clavent/policy/ApprovalCenter.kt").isFile)
        val host = rootFile("policy/src/main/java/dev/clavent/policy/ApprovalHost.kt")
        assertTrue("ApprovalHost.kt should live in :policy", host.isFile)
        val manifest = rootText("policy/src/main/AndroidManifest.xml")
        assertTrue(manifest, manifest.contains("ApprovalReceiver"))
        val app = File("src/main/java/dev/clavent/ClaventApp.kt").readText()
        assertTrue(app, app.contains("ApprovalHosts.current"))
    }

    @Test fun `DshApprovals lives in policy and its leaf deps in mcp`() {
        val moved = rootFile("policy/src/main/java/dev/clavent/policy/DshApprovals.kt")
        assertTrue("DshApprovals.kt should live in :policy", moved.isFile)
        assertFalse(File("src/main/java/dev/clavent/policy/DshApprovals.kt").isFile)
        val redact = rootFile("mcp/src/main/java/dev/clavent/diag/ContentRedaction.kt")
        assertTrue("ContentRedaction.kt should live in :mcp", redact.isFile)
        assertFalse(File("src/main/java/dev/clavent/diag/ContentRedaction.kt").isFile)
        val memory = rootFile("mcp/src/main/java/dev/clavent/memory/MemoryContentPolicy.kt")
        assertTrue("MemoryContentPolicy.kt should live in :mcp", memory.isFile)
        assertFalse(File("src/main/java/dev/clavent/memory/MemoryContentPolicy.kt").isFile)
        val request = rootFile("mcp/src/main/java/dev/clavent/engine/ApprovalRequest.kt")
        assertTrue("ApprovalRequest.kt should live in :mcp", request.isFile)
        val dshClient = rootFile("engine/src/main/java/dev/clavent/engine/DshClient.kt").readText()
        assertFalse(dshClient, dshClient.contains("data class ApprovalRequest"))
    }

    @Test fun `diag leaves live in their modules not in app`() {
        val log = rootFile("policy/src/main/java/dev/clavent/diag/DiagLog.kt")
        assertTrue("DiagLog.kt should live in :policy", log.isFile)
        assertFalse(File("src/main/java/dev/clavent/diag/DiagLog.kt").isFile)
        val runtime = rootFile("mcp/src/main/java/dev/clavent/diag/DiagRuntime.kt")
        assertTrue("DiagRuntime.kt should live in :mcp", runtime.isFile)
        assertFalse(File("src/main/java/dev/clavent/diag/DiagRuntime.kt").isFile)
    }

    @Test fun `ChatModel lives in the chat module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":chat\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":chat\")"))
        val model = rootFile("chat/src/main/java/dev/clavent/chat/ChatModel.kt")
        assertTrue("ChatModel.kt should live in :chat", model.isFile)
        assertFalse(File("src/main/java/dev/clavent/chat/ChatModel.kt").isFile)
    }

    @Test fun `the budget core lives in the budget module and NotificationEntry in mcp`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":budget\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":budget\")"))
        val money = rootFile("budget/src/main/java/dev/clavent/budget/Money.kt")
        assertTrue("Money.kt should live in :budget", money.isFile)
        assertFalse(File("src/main/java/dev/clavent/budget/Money.kt").isFile)
        val entities = rootFile("budget/src/main/java/dev/clavent/budget/db/Entities.kt")
        assertTrue("Entities.kt should live in :budget", entities.isFile)
        assertFalse(File("src/main/java/dev/clavent/budget/db/Entities.kt").isFile)
        val entry = rootFile("mcp/src/main/java/dev/clavent/tools/notify/NotificationEntry.kt")
        assertTrue("NotificationEntry.kt should live in :mcp", entry.isFile)
        val store = rootFile("tools/src/main/java/dev/clavent/tools/notify/NotificationStore.kt").readText()
        assertFalse(store, store.contains("data class NotificationEntry"))
    }

    @Test fun `the decision core lives in the decision module and provider types in mcp`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":decision\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":decision\")"))
        val decider = rootFile("decision/src/main/java/dev/clavent/decision/Decider.kt")
        assertTrue("Decider.kt should live in :decision", decider.isFile)
        assertFalse(File("src/main/java/dev/clavent/decision/Decider.kt").isFile)
        val providers = rootFile("mcp/src/main/java/dev/clavent/engine/Providers.kt")
        assertTrue("Providers.kt should live in :mcp", providers.isFile)
        assertFalse(File("src/main/java/dev/clavent/engine/Providers.kt").isFile)
        val secrets = rootFile("mcp/src/main/java/dev/clavent/settings/ProviderSecrets.kt")
        assertTrue("ProviderSecrets.kt should live in :mcp", secrets.isFile)
        val store = rootFile("settings/src/main/java/dev/clavent/settings/SecretStore.kt").readText()
        assertFalse(store, store.contains("interface ProviderSecrets"))
    }

    @Test fun `the memory core lives in the memory module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":memory\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":memory\")"))
        val vault = rootFile("memory/src/main/java/dev/clavent/memory/VaultStore.kt")
        assertTrue("VaultStore.kt should live in :memory", vault.isFile)
        assertFalse(File("src/main/java/dev/clavent/memory/VaultStore.kt").isFile)
        val user = rootFile("memory/src/main/java/dev/clavent/memory/UserMemoryStore.kt")
        assertTrue("UserMemoryStore.kt should live in :memory", user.isFile)
        assertFalse(File("src/main/java/dev/clavent/memory/UserMemoryStore.kt").isFile)
    }

    @Test fun `the invest core lives in the invest module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":invest\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":invest\")"))
        val math = rootFile("invest/src/main/java/dev/clavent/invest/InvestMath.kt")
        assertTrue("InvestMath.kt should live in :invest", math.isFile)
        assertFalse(File("src/main/java/dev/clavent/invest/InvestMath.kt").isFile)
        val entities = rootFile("invest/src/main/java/dev/clavent/invest/db/InvestEntities.kt")
        assertTrue("InvestEntities.kt should live in :invest", entities.isFile)
        assertFalse(File("src/main/java/dev/clavent/invest/db/InvestEntities.kt").isFile)
    }

    @Test fun `the futures core lives in the futures module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":futures\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":futures\")"))
        val store = rootFile("futures/src/main/java/dev/clavent/futures/FuturesStore.kt")
        assertTrue("FuturesStore.kt should live in :futures", store.isFile)
        assertFalse(File("src/main/java/dev/clavent/futures/FuturesStore.kt").isFile)
        val runResult = rootFile("mcp/src/main/java/dev/clavent/automation/RunResult.kt")
        assertTrue("RunResult.kt should live in :mcp", runResult.isFile)
        assertFalse(File("src/main/java/dev/clavent/automation/RunResult.kt").isFile)
        assertTrue(rootFile("automation/src/main/java/dev/clavent/automation/RunResult.kt").isFile)
        val kv = rootFile("mcp/src/main/java/dev/clavent/sports/Kv.kt")
        assertTrue("Kv.kt should live in :mcp", kv.isFile)
    }

    @Test fun `the browser store lives in the browser module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":browser\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":browser\")"))
        val store = rootFile("browser/src/main/java/dev/clavent/browser/BrowserStore.kt")
        assertTrue("BrowserStore.kt should live in :browser", store.isFile)
        assertFalse(File("src/main/java/dev/clavent/browser/BrowserStore.kt").isFile)
        val policy = rootFile("browser/src/main/java/dev/clavent/browser/BrowserNavigationPolicy.kt")
        assertTrue("BrowserNavigationPolicy.kt should live in :browser", policy.isFile)
        assertFalse(File("src/main/java/dev/clavent/browser/BrowserNavigationPolicy.kt").isFile)
    }

    @Test fun `the automation task model lives in the automation module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":automation\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":automation\")"))
        val tasks = rootFile("automation/src/main/java/dev/clavent/automation/Tasks.kt")
        assertTrue("Tasks.kt should live in :automation", tasks.isFile)
        assertFalse(File("src/main/java/dev/clavent/automation/Tasks.kt").isFile)
        val strings = rootText("automation/src/main/res/values/strings_auto.xml")
        assertTrue(strings, strings.contains("trigger_daily"))
    }

    @Test fun `the proactive core lives in the proactive module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":proactive\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":proactive\")"))
        val detectors = rootFile("proactive/src/main/java/dev/clavent/proactive/Detectors.kt")
        assertTrue("Detectors.kt should live in :proactive", detectors.isFile)
        assertFalse(File("src/main/java/dev/clavent/proactive/Detectors.kt").isFile)
        val strings = rootText("proactive/src/main/res/values/strings_proactive.xml")
        assertTrue(strings, strings.contains("proactive_title_unread"))
        assertFalse(File("src/main/res/values/strings_proactive.xml").isFile)
    }

    @Test fun `the engine peer and attachment type live in their modules`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":engine\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":engine\")"))
        val peer = rootFile("engine/src/main/java/dev/clavent/engine/JsonRpcPeer.kt")
        assertTrue("JsonRpcPeer.kt should live in :engine", peer.isFile)
        assertFalse(File("src/main/java/dev/clavent/engine/JsonRpcPeer.kt").isFile)
        val attachment = rootFile("chat/src/main/java/dev/clavent/chat/Attachment.kt")
        assertTrue("Attachment.kt should live in :chat", attachment.isFile)
        val attachments = File("src/main/java/dev/clavent/chat/Attachments.kt").readText()
        assertFalse(attachments, attachments.contains("data class Attachment"))
    }

    @Test fun `ADR-0059 records the targetSdk and release-signing decisions`() {
        val adr = File("../docs/adr/0059-targetsdk-and-release-signing.md")
        assertTrue("ADR-0059 missing: ${adr.path}", adr.isFile)
        val text = adr.readText()
        assertTrue(text, text.contains("targetSdk 28"))
        assertTrue(text, text.contains("keystore.properties"))
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle, gradle.contains("personalRelease"))
    }

    @Test fun `the voice core lives in the voice module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":voice\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":voice\")"))
        val controller = rootFile("voice/src/main/java/dev/clavent/voice/VoiceController.kt")
        assertTrue("VoiceController.kt should live in :voice", controller.isFile)
        assertFalse(File("src/main/java/dev/clavent/voice/VoiceController.kt").isFile)
        val service = rootFile("voice/src/main/java/dev/clavent/assistant/ClaventRecognitionService.kt")
        assertTrue("ClaventRecognitionService.kt should live in :voice", service.isFile)
        assertFalse(File("src/main/java/dev/clavent/assistant/ClaventRecognitionService.kt").isFile)
    }

    @Test fun `app settings live in the settings module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":settings\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":settings\")"))
        val appSettings = rootFile("settings/src/main/java/dev/clavent/settings/AppSettings.kt")
        assertTrue("AppSettings.kt should live in :settings", appSettings.isFile)
        assertFalse(File("src/main/java/dev/clavent/settings/AppSettings.kt").isFile)
    }

    @Test fun `the legacy runtime module is gone`() {
        // ADR-0066: the proot/Claude/OpenCode compatibility module was removed; dsh is the only engine.
        val settings = rootText("settings.gradle.kts")
        assertFalse(settings, settings.contains("\":runtime\""))
        val appGradle = File("build.gradle.kts").readText()
        assertFalse(appGradle, appGradle.contains("project(\":runtime\")"))
        assertFalse("runtime module directory should not exist", rootFile("runtime/build.gradle.kts").isFile)
    }

    @Test fun `the keepalive token store lives in the keepalive module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":keepalive\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":keepalive\")"))
        val token = rootFile("keepalive/src/main/java/dev/clavent/keepalive/TokenStore.kt")
        assertTrue("TokenStore.kt should live in :keepalive", token.isFile)
        assertFalse(File("src/main/java/dev/clavent/keepalive/TokenStore.kt").isFile)
    }

    @Test fun `the sports core lives in the sports module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":sports\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":sports\")"))
        val model = rootFile("sports/src/main/java/dev/clavent/sports/SportsModel.kt")
        assertTrue("SportsModel.kt should live in :sports", model.isFile)
        assertFalse(File("src/main/java/dev/clavent/sports/SportsModel.kt").isFile)
    }

    @Test fun `the screen model lives in mcp`() {
        val model = rootFile("mcp/src/main/java/dev/clavent/tools/screen/ScreenModel.kt")
        assertTrue("ScreenModel.kt should live in :mcp", model.isFile)
        assertFalse(File("src/main/java/dev/clavent/tools/screen/ScreenModel.kt").isFile)
    }

    @Test fun `DecisionRules lives in the decision module`() {
        val rules = rootFile("decision/src/main/java/dev/clavent/decision/DecisionRules.kt")
        assertTrue("DecisionRules.kt should live in :decision", rules.isFile)
        assertFalse(File("src/main/java/dev/clavent/decision/DecisionRules.kt").isFile)
    }

    @Test fun `the unlock plan lives in the unlock module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":unlock\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":unlock\")"))
        val plan = rootFile("unlock/src/main/java/dev/clavent/unlock/PinPadPlan.kt")
        assertTrue("PinPadPlan.kt should live in :unlock", plan.isFile)
        assertFalse(File("src/main/java/dev/clavent/unlock/PinPadPlan.kt").isFile)
    }

    @Test fun `the shizuku shell lives in the shizuku module without app BuildConfig`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":shizuku\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":shizuku\")"))
        val shell = rootFile("shizuku/src/main/java/dev/clavent/shizuku/ShizukuShell.kt")
        assertTrue("ShizukuShell.kt should live in :shizuku", shell.isFile)
        assertFalse(File("src/main/java/dev/clavent/shizuku/ShizukuShell.kt").isFile)
        assertFalse(shell.readText(), shell.readText().contains("dev.clavent.BuildConfig"))
    }

    @Test fun `the health core lives in the health module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":health\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":health\")"))
        val core = rootFile("health/src/main/java/dev/clavent/health/HealthCore.kt")
        assertTrue("HealthCore.kt should live in :health", core.isFile)
        assertFalse(File("src/main/java/dev/clavent/health/HealthCore.kt").isFile)
    }

    @Test fun `the mcp transport and task calls live in mcp`() {
        val server = rootFile("mcp/src/main/java/dev/clavent/mcp/McpHttpServer.kt")
        assertTrue("McpHttpServer.kt should live in :mcp", server.isFile)
        assertFalse(File("src/main/java/dev/clavent/mcp/McpHttpServer.kt").isFile)
        assertFalse(server.readText(), server.readText().contains("dev.clavent.diag.DiagLog"))
        val calls = rootFile("mcp/src/main/java/dev/clavent/policy/TaskCalls.kt")
        assertTrue("TaskCalls.kt should live in :mcp", calls.isFile)
        assertFalse(File("../policy/src/main/java/dev/clavent/policy/TaskCalls.kt").isFile)
        val urls = rootFile("mcp/src/main/java/dev/clavent/runtime/McpUrls.kt")
        assertTrue("McpUrls.kt should live in :mcp", urls.isFile)
        assertFalse(File("../runtime/src/main/java/dev/clavent/runtime/McpUrls.kt").isFile)
    }

    @Test fun `the notification store lives in the tools module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":tools\""))
        val appGradle = File("build.gradle.kts").readText()
        assertTrue(appGradle, appGradle.contains("project(\":tools\")"))
        val store = rootFile("tools/src/main/java/dev/clavent/tools/notify/NotificationStore.kt")
        assertTrue("NotificationStore.kt should live in :tools", store.isFile)
        assertFalse(File("src/main/java/dev/clavent/tools/notify/NotificationStore.kt").isFile)
    }

    @Test fun `calendar and contacts tools live in the tools module`() {
        val cal = rootFile("tools/src/main/java/dev/clavent/tools/calendar/CalendarTool.kt")
        assertTrue("CalendarTool.kt should live in :tools", cal.isFile)
        assertFalse(File("src/main/java/dev/clavent/tools/calendar/CalendarTool.kt").isFile)
        val contract = rootFile("mcp/src/main/java/dev/clavent/mcp/ToolContract.kt")
        assertTrue("ToolContract.kt should live in :mcp", contract.isFile)
        assertFalse(File("src/main/java/dev/clavent/mcp/ToolContract.kt").isFile)
    }

    @Test fun `InstalledApps lives in the tools module`() {
        val installed = rootFile("tools/src/main/java/dev/clavent/tools/apps/InstalledApps.kt")
        assertTrue("InstalledApps.kt should live in :tools", installed.isFile)
        val appTools = rootFile("tools/src/main/java/dev/clavent/tools/apps/AppTools.kt").readText()
        assertFalse(appTools, appTools.contains("class InstalledApps"))
    }

    @Test fun `SkillDrafts lives in the chat module`() {
        val drafts = rootFile("chat/src/main/java/dev/clavent/chat/SkillDrafts.kt")
        assertTrue("SkillDrafts.kt should live in :chat", drafts.isFile)
        assertFalse(File("src/main/java/dev/clavent/chat/SkillDrafts.kt").isFile)
    }

    @Test fun `Otp lives in the tools module`() {
        val otp = rootFile("tools/src/main/java/dev/clavent/tools/otp/Otp.kt")
        assertTrue("Otp.kt should live in :tools", otp.isFile)
        assertFalse(File("src/main/java/dev/clavent/tools/otp/Otp.kt").isFile)
    }

    @Test fun `screen helpers live in the tools module`() {
        val diff = rootFile("tools/src/main/java/dev/clavent/tools/screen/ScreenDiff.kt")
        assertTrue("ScreenDiff.kt should live in :tools", diff.isFile)
        assertFalse(File("src/main/java/dev/clavent/tools/screen/ScreenDiff.kt").isFile)
    }

    @Test fun `media generation tools live in the tools module`() {
        val gen = rootFile("tools/src/main/java/dev/clavent/tools/media/MediaGenerateTool.kt")
        assertTrue("MediaGenerateTool.kt should live in :tools", gen.isFile)
        assertFalse(File("src/main/java/dev/clavent/tools/media/MediaGenerateTool.kt").isFile)
    }

    @Test fun `the screen session lives in the tools module`() {
        val session = rootFile("tools/src/main/java/dev/clavent/tools/screen/ScreenSession.kt")
        assertTrue("ScreenSession.kt should live in :tools", session.isFile)
        assertFalse(File("src/main/java/dev/clavent/tools/screen/ScreenSession.kt").isFile)
    }

    @Test fun `the unlock device lives in the unlock module`() {
        val device = rootFile("unlock/src/main/java/dev/clavent/unlock/AndroidUnlockDevice.kt")
        assertTrue("AndroidUnlockDevice.kt should live in :unlock", device.isFile)
        assertFalse(File("src/main/java/dev/clavent/unlock/AndroidUnlockDevice.kt").isFile)
        assertFalse(
            device.readText(),
            device.readText().contains("dev.clavent.tools.screen.PhoneAccessibilityService"),
        )
    }

    @Test fun `remaining tools live in the tools module`() {
        val files =
            listOf(
                "system/DeviceTools.kt",
                "system/UsageStatsTool.kt",
                "apps/AppTools.kt",
                "approve/ApproveTool.kt",
                "notify/NotifyTools.kt",
                "otp/OtpTools.kt",
                "otp/OtpFill.kt",
                "media/MediaTools.kt",
            )
        for (f in files) {
            val moved = rootFile("tools/src/main/java/dev/clavent/tools/$f")
            assertTrue("$f should live in :tools", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/tools/$f").isFile)
        }
        val appTools = rootFile("tools/src/main/java/dev/clavent/tools/apps/AppTools.kt").readText()
        assertFalse(appTools, appTools.contains("dev.clavent.browser.BrowserActivity"))
        val media = rootFile("tools/src/main/java/dev/clavent/tools/media/MediaTools.kt").readText()
        assertFalse(media, media.contains("dev.clavent.media.ForgeBridge"))
    }

    @Test fun `memory tools live in the tools module`() {
        val files =
            listOf(
                "memory/ExplicitMemoryTools.kt",
                "memory/MemoryTools.kt",
                "memory/SavedSearchTool.kt",
            )
        for (f in files) {
            val moved = rootFile("tools/src/main/java/dev/clavent/tools/$f")
            assertTrue("$f should live in :tools", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/tools/$f").isFile)
        }
    }

    @Test fun `settings leftovers and the setup package live in the settings module`() {
        val files =
            listOf(
                "settings/src/main/java/dev/clavent/settings/Health.kt",
                "settings/src/main/java/dev/clavent/settings/SecretStore.kt",
                "settings/src/main/java/dev/clavent/settings/DshProviders.kt",
                "settings/src/main/java/dev/clavent/setup/SetupSteps.kt",
                "settings/src/main/java/dev/clavent/setup/SetupLinks.kt",
            )
        for (f in files) {
            assertTrue("$f should live in :settings", rootFile(f).isFile)
        }
        assertFalse(
            File("src/main/java/dev/clavent/settings/SecretStore.kt").isFile,
        )
        assertFalse(
            File("src/main/java/dev/clavent/setup/SetupSteps.kt").isFile,
        )
    }

    @Test fun `trace, night shift and usage stores live in their modules`() {
        val trace = rootFile("engine/src/main/java/dev/clavent/trace/TraceStore.kt")
        assertTrue("TraceStore.kt should live in :engine", trace.isFile)
        assertFalse(File("src/main/java/dev/clavent/trace/TraceStore.kt").isFile)
        val night = rootFile("proactive/src/main/java/dev/clavent/night/NightShift.kt")
        assertTrue("NightShift.kt should live in :proactive", night.isFile)
        assertFalse(File("src/main/java/dev/clavent/night/NightShift.kt").isFile)
        val usage = rootFile("settings/src/main/java/dev/clavent/usage/UsageStore.kt")
        assertTrue("UsageStore.kt should live in :settings", usage.isFile)
        assertFalse(File("src/main/java/dev/clavent/usage/UsageStore.kt").isFile)
    }

    @Test fun `agent status, capture and quiet hours live in their modules`() {
        val status = rootFile("tools/src/main/java/dev/clavent/mcp/AgentStatus.kt")
        assertTrue("AgentStatus.kt should live in :tools", status.isFile)
        assertFalse(File("src/main/java/dev/clavent/mcp/AgentStatus.kt").isFile)
        val capture = rootFile("memory/src/main/java/dev/clavent/capture/Capture.kt")
        assertTrue("Capture.kt should live in :memory", capture.isFile)
        assertFalse(File("src/main/java/dev/clavent/capture/Capture.kt").isFile)
        val shot = rootFile("memory/src/main/java/dev/clavent/capture/CameraShot.kt")
        assertTrue("CameraShot.kt should live in :memory", shot.isFile)
        val quiet = rootFile("settings/src/main/java/dev/clavent/notify/QuietHours.kt")
        assertTrue("QuietHours.kt should live in :settings", quiet.isFile)
        assertFalse(File("src/main/java/dev/clavent/notify/QuietHours.kt").isFile)
    }

    @Test fun `mcp skills lives in chat and eval lives in its own module`() {
        val skills = rootFile("chat/src/main/java/dev/clavent/mcp/McpSkills.kt")
        assertTrue("McpSkills.kt should live in :chat", skills.isFile)
        assertFalse(File("src/main/java/dev/clavent/mcp/McpSkills.kt").isFile)
        val shelf = rootFile("chat/src/main/java/dev/clavent/chat/SkillShelf.kt")
        assertTrue("SkillShelf.kt should live in :chat", shelf.isFile)
        assertFalse(File("src/main/java/dev/clavent/chat/SkillShelf.kt").isFile)
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":eval\""))
        val tasks = rootFile("eval/src/main/java/dev/clavent/eval/EvalTasks.kt")
        assertTrue("EvalTasks.kt should live in :eval", tasks.isFile)
        assertFalse(File("src/main/java/dev/clavent/eval/EvalTasks.kt").isFile)
    }

    @Test fun `pure chat files live in the chat module`() {
        val files =
            listOf(
                "Branching.kt",
                "ChatDraft.kt",
                "ChatHistory.kt",
                "ContextLines.kt",
                "DshEventMapper.kt",
                "EditMarks.kt",
                "OpenCodeStreamParser.kt",
                "ProjectStore.kt",
                "TurnGate.kt",
                "StepLogic.kt",
                "DshHistory.kt",
            )
        for (f in files) {
            val moved = rootFile("chat/src/main/java/dev/clavent/chat/$f")
            assertTrue("$f should live in :chat", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/chat/$f").isFile)
        }
    }

    @Test fun `drawer, questions, routes and skill catalog live in their modules`() {
        val drawer = rootFile("chat/src/main/java/dev/clavent/chat/DrawerFilter.kt")
        assertTrue("DrawerFilter.kt should live in :chat", drawer.isFile)
        assertFalse(File("src/main/java/dev/clavent/chat/DrawerFilter.kt").isFile)
        val chips = rootFile("chat/src/main/java/dev/clavent/chat/SourceChips.kt")
        assertTrue("SourceChips.kt should live in :chat", chips.isFile)
        val questions = rootFile("engine/src/main/java/dev/clavent/chat/QuestionCenter.kt")
        assertTrue("QuestionCenter.kt should live in :engine", questions.isFile)
        assertFalse(File("src/main/java/dev/clavent/chat/QuestionCenter.kt").isFile)
        val plan = rootFile("engine/src/main/java/dev/clavent/chat/PlanPrompt.kt")
        assertTrue("PlanPrompt.kt should live in :engine", plan.isFile)
        val route = rootFile("engine/src/main/java/dev/clavent/chat/PendingRoute.kt")
        assertTrue("PendingRoute.kt should live in :engine", route.isFile)
        val catalog = rootFile("chat/src/main/java/dev/clavent/chat/SkillCatalog.kt")
        assertTrue("SkillCatalog.kt should live in :chat", catalog.isFile)
        assertFalse(File("../settings/src/main/java/dev/clavent/chat/SkillCatalog.kt").isFile)
    }

    @Test fun `the engine cluster lives in the engine module`() {
        val files =
            listOf(
                "DshEngine.kt",
                "EngineEnv.kt",
                "EngineHome.kt",
                "EngineInstaller.kt",
                "EngineKnowledge.kt",
                "IdleTimer.kt",
                "ModelDiscovery.kt",
                "ProviderDraft.kt",
                "AppLayerPatch.kt",
                "ModelReadiness.kt",
                "EngineLaunch.kt",
            )
        for (f in files) {
            val moved = rootFile("engine/src/main/java/dev/clavent/engine/$f")
            assertTrue("$f should live in :engine", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/engine/$f").isFile)
        }
    }

    @Test fun `the memory database lives in the memory module`() {
        val db = rootFile("memory/src/main/java/dev/clavent/memory/db/MemoryDatabase.kt")
        assertTrue("MemoryDatabase.kt should live in :memory", db.isFile)
        assertFalse(File("src/main/java/dev/clavent/memory/db/MemoryDatabase.kt").isFile)
        val schema = rootFile("memory/schemas/dev.clavent.memory.db.MemoryDatabase/3.json")
        assertTrue("MemoryDatabase schema v3 should live in :memory", schema.isFile)
        assertFalse(File("schemas/dev.clavent.memory.db.MemoryDatabase/3.json").isFile)
    }

    @Test fun `screen memory and nav paths live in the tools module`() {
        val screen = rootFile("tools/src/main/java/dev/clavent/memory/ScreenMemory.kt")
        assertTrue("ScreenMemory.kt should live in :tools", screen.isFile)
        assertFalse(File("src/main/java/dev/clavent/memory/ScreenMemory.kt").isFile)
        val navFiles =
            listOf("NavPath.kt", "NavPaths.kt", "NavPathStore.kt", "NavRecorder.kt", "NavReplayer.kt")
        for (f in navFiles) {
            val moved = rootFile("tools/src/main/java/dev/clavent/navpaths/$f")
            assertTrue("$f should live in :tools", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/navpaths/$f").isFile)
        }
    }

    @Test fun `the health database lives in the health module`() {
        val db = rootFile("health/src/main/java/dev/clavent/health/db/HealthDatabase.kt")
        assertTrue("HealthDatabase.kt should live in :health", db.isFile)
        assertFalse(File("src/main/java/dev/clavent/health/db/HealthDatabase.kt").isFile)
        val schema = rootFile("health/schemas/dev.clavent.health.db.HealthDatabase/2.json")
        assertTrue("HealthDatabase schema v2 should live in :health", schema.isFile)
        assertFalse(File("schemas/dev.clavent.health.db.HealthDatabase/2.json").isFile)
    }

    @Test fun `the budget database lives in the data module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":data\""))
        val db = rootFile("data/src/main/java/dev/clavent/budget/db/BudgetDatabase.kt")
        assertTrue("BudgetDatabase.kt should live in :data", db.isFile)
        assertFalse(File("src/main/java/dev/clavent/budget/db/BudgetDatabase.kt").isFile)
        val schema = rootFile("data/schemas/dev.clavent.budget.db.BudgetDatabase/5.json")
        assertTrue("BudgetDatabase schema v5 should live in :data", schema.isFile)
        assertFalse(File("schemas/dev.clavent.budget.db.BudgetDatabase/5.json").isFile)
    }

    @Test fun `the automation core lives in the automation module`() {
        val runner = rootFile("automation/src/main/java/dev/clavent/automation/TaskRunner.kt")
        assertTrue("TaskRunner.kt should live in :automation", runner.isFile)
        assertFalse(File("src/main/java/dev/clavent/automation/TaskRunner.kt").isFile)
        val queue = rootFile("automation/src/main/java/dev/clavent/automation/TaskQueue.kt")
        assertTrue("TaskQueue.kt should live in :automation", queue.isFile)
        assertFalse(File("src/main/java/dev/clavent/automation/TaskQueue.kt").isFile)
        // AlarmReceiver stays in :app: it casts the Application to ClaventApp.
        assertTrue(File("src/main/java/dev/clavent/automation/AlarmReceiver.kt").isFile)
    }

    @Test fun `automation tools live in the tools module`() {
        val files = listOf("automation/AutomationTools.kt", "automation/TaskEditTools.kt")
        for (f in files) {
            val moved = rootFile("tools/src/main/java/dev/clavent/tools/$f")
            assertTrue("$f should live in :tools", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/tools/$f").isFile)
        }
    }

    @Test fun `budget tools live in the tools module`() {
        val files =
            listOf(
                "budget/BudgetTools.kt",
                "budget/BudgetRuleTools.kt",
                "budget/MainMoneyTools.kt",
                "budget/SavingTools.kt",
                "budget/BudgetRecurringTool.kt",
            )
        for (f in files) {
            val moved = rootFile("tools/src/main/java/dev/clavent/tools/$f")
            assertTrue("$f should live in :tools", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/tools/$f").isFile)
        }
    }

    @Test fun `budget reports live in the budget module`() {
        val files =
            listOf(
                "ActualLeftovers.kt",
                "BudgetReport.kt",
                "NotesMigrationStore.kt",
            )
        for (f in files) {
            val moved = rootFile("budget/src/main/java/dev/clavent/budget/$f")
            assertTrue("$f should live in :budget", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/budget/$f").isFile)
        }
    }

    @Test fun `budget export and pdf live in the budget module`() {
        val export = rootFile("budget/src/main/java/dev/clavent/budget/BudgetExport.kt")
        assertTrue("BudgetExport.kt should live in :budget", export.isFile)
        assertFalse(File("src/main/java/dev/clavent/budget/BudgetExport.kt").isFile)
        val pdf = rootFile("budget/src/main/java/dev/clavent/budget/BudgetPdf.kt")
        assertTrue("BudgetPdf.kt should live in :budget", pdf.isFile)
        assertFalse(File("src/main/java/dev/clavent/budget/BudgetPdf.kt").isFile)
    }

    @Test fun `lab reader, health today and med reminders live in the health module`() {
        val files = listOf("LabReader.kt", "HealthToday.kt", "MedReminders.kt")
        for (f in files) {
            val moved = rootFile("health/src/main/java/dev/clavent/health/$f")
            assertTrue("$f should live in :health", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/health/$f").isFile)
        }
    }

    @Test fun `task engine lives in engine with its seams in mcp and decision`() {
        val engine = rootFile("engine/src/main/java/dev/clavent/engine/TaskEngine.kt")
        assertTrue("TaskEngine.kt should live in :engine", engine.isFile)
        assertFalse(File("src/main/java/dev/clavent/engine/TaskEngine.kt").isFile)
        assertFalse(engine.readText(), engine.readText().contains("decisions: dev.clavent.decision.DecisionHub"))
        val kill = rootFile("mcp/src/main/java/dev/clavent/automation/LegacyKill.kt")
        assertTrue("LegacyKill.kt should live in :mcp", kill.isFile)
        assertFalse(File("src/main/java/dev/clavent/automation/LegacyKill.kt").isFile)
        val tracker = rootFile("mcp/src/main/java/dev/clavent/automation/SameUidTracker.kt")
        assertTrue("SameUidTracker.kt should live in :mcp", tracker.isFile)
        val decider = rootFile("decision/src/main/java/dev/clavent/tools/screen/ScreenDecider.kt")
        assertTrue("ScreenDecider.kt should live in :decision", decider.isFile)
        assertFalse(File("../tools/src/main/java/dev/clavent/tools/screen/ScreenDecider.kt").isFile)
    }

    @Test fun `the task engine launcher lives in the engine module`() {
        val launcher = rootFile("engine/src/main/java/dev/clavent/engine/TaskEngineLauncher.kt")
        assertTrue("TaskEngineLauncher.kt should live in :engine", launcher.isFile)
        assertFalse(File("src/main/java/dev/clavent/engine/TaskEngineLauncher.kt").isFile)
    }

    @Test fun `the pure assistant files live in the assistant module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":assistant\""))
        val files =
            listOf(
                "AssistContext.kt",
                "AssistRole.kt",
                "BankBills.kt",
                "CachedValue.kt",
                "DayPart.kt",
                "OwnerGate.kt",
                "SuggestionLearning.kt",
            )
        for (f in files) {
            val moved = rootFile("assistant/src/main/java/dev/clavent/assistant/$f")
            assertTrue("$f should live in :assistant", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/assistant/$f").isFile)
        }
    }

    @Test fun `suggestion logic lives in the assistant module`() {
        val files =
            listOf(
                "ClaventSuggestions.kt",
                "SuggestionEngine.kt",
                "VoiceNarration.kt",
                "WidgetLine.kt",
                "NotifyPolicy.kt",
                "SuggestionStrings.kt",
            )
        for (f in files) {
            val moved = rootFile("assistant/src/main/java/dev/clavent/assistant/$f")
            assertTrue("$f should live in :assistant", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/assistant/$f").isFile)
        }
    }

    @Test fun `quick entry logic lives in the overlay module`() {
        val settings = rootText("settings.gradle.kts")
        assertTrue(settings, settings.contains("\":overlay\""))
        val files = listOf("EntryIntents.kt", "MascotPose.kt", "QuickEntry.kt")
        for (f in files) {
            val moved = rootFile("overlay/src/main/java/dev/clavent/quick/$f")
            assertTrue("$f should live in :overlay", moved.isFile)
            assertFalse("$f should not stay in :app", File("src/main/java/dev/clavent/quick/$f").isFile)
        }
    }

    @Test fun `the working line lives in the overlay module`() {
        val line = rootFile("overlay/src/main/java/dev/clavent/quick/WorkingLine.kt")
        assertTrue("WorkingLine.kt should live in :overlay", line.isFile)
        assertFalse(File("src/main/java/dev/clavent/quick/WorkingLine.kt").isFile)
    }

    @Test fun `the proactive notifier lives in the proactive module`() {
        val notifier = rootFile("proactive/src/main/java/dev/clavent/proactive/ProactiveNotifier.kt")
        assertTrue("ProactiveNotifier.kt should live in :proactive", notifier.isFile)
        assertFalse(File("src/main/java/dev/clavent/proactive/ProactiveNotifier.kt").isFile)
        assertFalse(notifier.readText(), notifier.readText().contains("dev.clavent.MainActivity"))
    }

    @Test fun `unit test coverage reporting is wired into the build and CI`() {
        val gradle = File("build.gradle.kts").readText()
        assertTrue(gradle, gradle.contains("jacocoDebugUnitTestReport"))
        assertTrue(gradle, gradle.contains("testDebugUnitTest"))
        assertTrue(ciText(), ciText().contains("jacocoDebugUnitTestReport"))
    }

    /** CI workflow text, whether the test runs from the app dir or the repo root. */
    private fun ciText(): String = rootText(".github/workflows/ci.yml")

    private fun rootText(path: String): String = rootFile(path).readText()

    private fun rootFile(path: String): File = File("../$path").let { if (it.isFile) it else File(path) }
}
