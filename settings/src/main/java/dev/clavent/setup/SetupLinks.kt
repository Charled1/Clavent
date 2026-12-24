package dev.clavent.setup

/** Where Shizuku comes from. Shizuku-Next ships under the official application id, so one package covers both. */
object SetupLinks {
    val SHIZUKU_PACKAGES: Set<String> = setOf("moe.shizuku.privileged.api")
    const val SHIZUKU_NEXT_RELEASES: String = "https://github.com/rushiranpise/Shizuku-Next/releases/latest"
    const val SHIZUKU_PLAY: String = "https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api"

    fun isShizukuInstalled(isInstalled: (String) -> Boolean): Boolean = SHIZUKU_PACKAGES.any(isInstalled)
}
