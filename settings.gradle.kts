pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "clavent"
include(":app", ":policy", ":mcp", ":chat", ":budget", ":decision", ":brain", ":memory", ":invest", ":futures", ":browser", ":automation", ":proactive", ":engine", ":voice", ":settings", ":keepalive", ":sports", ":unlock", ":shizuku", ":selfadb", ":health", ":tools", ":eval", ":data", ":assistant", ":overlay", ":apivault")
