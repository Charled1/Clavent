package dev.clavent.eval

/** Fail-closed evaluation prerequisites. An unmet requirement is a failed run, never a skipped/pass result. */
object EvalRequirements {
    fun unmet(
        task: EvalTask,
        installed: Set<String>,
        signedIn: Set<String>,
        capabilities: Set<String>,
    ): List<String> =
        task.requires.mapNotNull { raw ->
            val requirement = raw.trim()
            val satisfied =
                when {
                    requirement.startsWith("installed:") -> requirement.removePrefix("installed:") in installed
                    requirement.startsWith("signedIn:") -> requirement.removePrefix("signedIn:") in signedIn
                    requirement.startsWith("app:") -> requirement.removePrefix("app:") in capabilities
                    else -> false
                }
            if (satisfied) null else requirement
        }
}
