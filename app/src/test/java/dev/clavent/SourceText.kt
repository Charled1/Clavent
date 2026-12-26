package dev.clavent

import java.io.File

/** Files that hold one area together: a check on the words of the area reads all of them. */
private val AREAS =
    mapOf(
        "ClaventApp.kt" to
            listOf(
                "engine/EngineWire.kt",
                "engine/ModelRoutes.kt",
                "futures/FuturesDesk.kt",
                "notify/NotificationIntake.kt",
                "unlock/UnlockWire.kt",
                "approval/ApprovalWire.kt",
                "quick/ReplyNotifier.kt",
                "proactive/ProactiveWire.kt",
            ),
        "ChatScreen.kt" to listOf("ChatBarActions.kt", "ChatMessage.kt", "ChatTray.kt", "ChatComposer.kt", "ComposerParts.kt", "ChatRow.kt", "ChatApprovals.kt"),
        "ChatSession.kt" to listOf("ChatRun.kt", "ChatRunEvents.kt"),
        "Bubble.kt" to listOf("BubbleScreenTurn.kt", "BubbleSide.kt"),
        "TaskRunner.kt" to listOf("TaskWakes.kt"),
        "HealthScreen.kt" to listOf("HealthTodayCards.kt", "HealthFlowTab.kt"),
        "FuturesSettingsSection.kt" to listOf("ActiveRules.kt"),
        "ScreenTools.kt" to listOf("ScreenTool.kt", "ScreenReading.kt"),
    )

/** The text of [path] (seen from the app module) with the files that belong to it. */
fun sourceText(path: String): String {
    val file = File(path)
    return (listOf(file) + AREAS[file.name].orEmpty().map { File(file.parentFile, it) }).joinToString("\n") { it.readText() }
}
