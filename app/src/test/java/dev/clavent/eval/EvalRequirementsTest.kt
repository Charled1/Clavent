package dev.clavent.eval

import org.junit.Assert.assertEquals
import org.junit.Test

class EvalRequirementsTest {
    @Test fun `installed requirements are checked against installed packages`() {
        val task = task("installed:com.example.notes")
        val availableElsewhere = setOf("com.example.notes")

        assertEquals(
            listOf("installed:com.example.notes"),
            EvalRequirements.unmet(
                task = task,
                installed = emptySet(),
                signedIn = availableElsewhere,
                capabilities = availableElsewhere,
            ),
        )
        assertEquals(
            emptyList<String>(),
            EvalRequirements.unmet(
                task = task,
                installed = availableElsewhere,
                signedIn = emptySet(),
                capabilities = emptySet(),
            ),
        )
    }

    @Test fun `signedIn requirements are checked against signed in apps`() {
        val task = task("signedIn:com.example.mail")
        val availableElsewhere = setOf("com.example.mail")

        assertEquals(
            listOf("signedIn:com.example.mail"),
            EvalRequirements.unmet(
                task = task,
                installed = availableElsewhere,
                signedIn = emptySet(),
                capabilities = availableElsewhere,
            ),
        )
        assertEquals(
            emptyList<String>(),
            EvalRequirements.unmet(
                task = task,
                installed = emptySet(),
                signedIn = availableElsewhere,
                capabilities = emptySet(),
            ),
        )
    }

    @Test fun `app requirements are checked against capabilities`() {
        val task = task("app:screen")
        val availableElsewhere = setOf("screen")

        assertEquals(
            listOf("app:screen"),
            EvalRequirements.unmet(
                task = task,
                installed = availableElsewhere,
                signedIn = availableElsewhere,
                capabilities = emptySet(),
            ),
        )
        assertEquals(
            emptyList<String>(),
            EvalRequirements.unmet(
                task = task,
                installed = emptySet(),
                signedIn = emptySet(),
                capabilities = availableElsewhere,
            ),
        )
    }

    @Test fun `multiple unmet requirements preserve declaration order`() {
        val task =
            task(
                "signedIn:com.example.mail",
                "installed:com.example.present",
                "app:screen",
                "installed:com.example.notes",
            )

        assertEquals(
            listOf("signedIn:com.example.mail", "installed:com.example.notes"),
            EvalRequirements.unmet(
                task = task,
                installed = setOf("com.example.present"),
                signedIn = emptySet(),
                capabilities = setOf("screen"),
            ),
        )
    }

    @Test fun `unknown prefixes fail closed`() {
        val requirements =
            listOf(
                "futurePrerequisite:enabled",
                "installed",
                "Installed:com.example.notes",
                "  unknown:permission  ",
            )
        val task = task(*requirements.toTypedArray())

        assertEquals(
            listOf(
                "futurePrerequisite:enabled",
                "installed",
                "Installed:com.example.notes",
                "unknown:permission",
            ),
            EvalRequirements.unmet(
                task = task,
                installed = setOf("com.example.notes", "futurePrerequisite:enabled", "installed"),
                signedIn = setOf("unknown:permission"),
                capabilities = setOf("futurePrerequisite:enabled", "unknown:permission"),
            ),
        )
    }

    @Test fun `all met requirements return an empty list`() {
        val task =
            task(
                "installed:com.example.notes",
                "signedIn:com.example.mail",
                "app:screen",
            )

        assertEquals(
            emptyList<String>(),
            EvalRequirements.unmet(
                task = task,
                installed = setOf("com.example.notes"),
                signedIn = setOf("com.example.mail"),
                capabilities = setOf("screen"),
            ),
        )
    }

    private fun task(vararg requires: String): EvalTask =
        EvalTask(
            id = "requirements-test",
            goal = "Test prerequisite evaluation.",
            category = "read/system",
            partition = "tune",
            expect = "succeeded",
            requires = requires.toList(),
        )
}
