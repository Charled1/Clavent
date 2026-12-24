package dev.clavent.tools.screen

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult

/**
 * A10: the answer a FLAG_SECURE screenshot gets. Latches the package in the shared session first,
 * so every later read of that package (tree, OCR, JSON, post-action render) returns nothing —
 * the platform's block is never read around, on any capture path.
 */
fun protectedScreenResult(
    session: ScreenSession,
    packageName: String?,
): ToolResult {
    session.latchSecure(packageName)
    return ToolResult(PROTECTED_SCREEN_TEXT, Effect.NEEDS_USER)
}

/** Latches [this] session's package after a protected-window answer; blank names latch nothing. */
fun ScreenSession.latchSecure(packageName: String?) {
    if (!packageName.isNullOrBlank()) secureLatchedPackages.add(packageName)
}

/** True when [packageName] answered FLAG_SECURE earlier in this session. */
fun ScreenSession.isSecureLatched(packageName: String?): Boolean {
    return packageName != null && packageName in secureLatchedPackages
}

/** The nodes a read may show: none at all for a latched package, the read's nodes otherwise. */
fun ScreenSession.nodesForRead(
    packageName: String?,
    nodes: List<UiNode>,
): List<UiNode> = if (isSecureLatched(packageName)) emptyList() else nodes

/** Latches [packageName] when [shot] is the platform's protected-window error (code 6). */
fun ScreenSession.latchOnProtectedShot(
    packageName: String?,
    shot: PhoneAccessibilityService.Shot?,
) {
    if (shot is PhoneAccessibilityService.Shot.Error && shot.code == ScreenSession.FLAG_SECURE_CODE) {
        latchSecure(packageName)
    }
}

/** The OCR-unavailable note for a failed screenshot; error 6 also latches the package. */
fun ScreenSession.ocrFailureNote(
    packageName: String?,
    code: Int,
): String {
    if (code == ScreenSession.FLAG_SECURE_CODE) latchSecure(packageName)
    return "\n(OCR fallback unavailable: screenshot code $code)"
}
