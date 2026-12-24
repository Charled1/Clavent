# Run from any folder. No device, API keys, live orders or external model required.
[CmdletBinding()]
param([switch]$Release, [switch]$HarnessOnly)
$ErrorActionPreference = "Stop"
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    # Modules without Android have no testDebugUnitTest; their tests run as plain "test".
    $jvm = @("apivault", "browser", "mcp")
    $tasks = @("testDebugUnitTest") + ($jvm | ForEach-Object { ":${_}:test" }) + @("--continue", "--console=plain", "--max-workers=4", "--profile")
    $harness = @(
        "app/mcp.McpHandlerUnknownTest", "app/mcp.UnknownLedgerTest",
        "app/chat.ChatDshRunOfflineTest", "app/chat.TurnCheckpointTest",
        "app/settings.DshProvidersHasKeyTest", "engine/engine.ContextBudgetTest",
        "app/chat.DshHistoryTest", "app/automation.TaskRunnerRetryPlanTest", "automation/automation.TaskRunNotifyUserTest",
        "app/mcp.ClaimCountsTest", "app/chat.TaskCardTest", "app/engine.TaskEngineTest",
        "memory/memory.LessonStoreTest", "policy/policy.LessonPathGuardTest",
        "mcp/mcp.AgentPerformanceTest", "tools/tools.system.AgentWorkSummaryTest"
    )
    if ($HarnessOnly) {
        $tasks = @("--continue", "--console=plain", "--max-workers=4", "--profile")
        foreach ($group in ($harness | Group-Object { $_.Split("/")[0] })) {
            $tasks += (":" + $group.Name + $(if ($group.Name -in $jvm) { ":test" } else { ":testDebugUnitTest" }))
            foreach ($suite in $group.Group) {
                $tasks += @("--tests", ("dev.clavent." + $suite.Split("/")[1]))
            }
        }
    }
    if ($Release) { $tasks += ":app:assembleRelease" }
    # Windows PowerShell maps redirected native stderr (including normal engine build progress)
    # to errors. Let the Gradle exit code decide whether this command succeeded.
    try {
        $ErrorActionPreference = "Continue"
        & ./gradlew.bat @tasks
        if ($LASTEXITCODE -ne 0) { throw "Gradle failed ($LASTEXITCODE)" }
    } finally {
        $ErrorActionPreference = "Stop"
    }

    # The pressure test imports the SDK staged by the Android build above.
    # Every engine test, so a new file cannot be left out (2026-12-22: 115 of 354 were not run here).
    $testFiles = Get-ChildItem engine/test/*.test.mjs | ForEach-Object { $_.FullName }
    & node --test @testFiles
    if ($LASTEXITCODE -ne 0) { throw "Agent guard tests failed ($LASTEXITCODE)" }

    # A skipped or missing critical suite is not a green result, even when Gradle succeeded.
    $checks = [ordered]@{
        Harness = $harness
        Futures = @("futures/futures.RegimeReplayTest", "futures/futures.TradeReviewTest", "app/futures.LearningLoopTest", "app/futures.PaperEngineTest")
        Memory = @("memory/memory.EmbeddingRecallTest", "memory/memory.MemoryQualityTest")
        Recovery = @("app/chat.ChatDshRunOfflineTest", "app/chat.TurnCheckpointTest", "automation/automation.TaskRunNotifyUserTest")
        Companion = @("app/quick.MascotPoseTest", "app/quick.BubbleWordsTest")
        Notifications = @("proactive/proactive.ProactiveEngineTest")
        Voice = @("voice/voice.PiperWorkerTest", "app/voice.ReadVoiceTest")
    }
    foreach ($area in $checks.Keys) {
        if ($HarnessOnly -and $area -ne "Harness") { continue }
        $total = 0
        foreach ($suite in $checks[$area]) {
            $module, $name = $suite.Split("/")
            $task = if ($module -in $jvm) { "test" } else { "testDebugUnitTest" }
            $path = "$module/build/test-results/$task/TEST-dev.clavent.$name.xml"
            [xml]$report = Get-Content -LiteralPath $path -Raw -Encoding UTF8
            $row = $report.testsuite
            if ([int]$row.tests -lt 1 -or [int]$row.skipped -or [int]$row.errors -or [int]$row.failures) {
                throw "Incomplete or failing suite $suite"
            }
            $total += [int]$row.tests
        }
        Write-Output "$area passed $total tests"
    }
} finally {
    Pop-Location
}
