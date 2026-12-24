package dev.clavent.decision

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The decision model's key has a clear Save button, confirms the save, can be removed, and the switch says on/off. */
class DecisionKeyFieldTest {
    private val src = File("src/main/java/dev/clavent/ui/settings/DecisionFields.kt").readText()
    private val keyField = src.substringAfter("internal fun KeyField(").substringBefore("@Composable")

    @Test fun saveIsAFilledButtonThatIsAlwaysThere() {
        assertTrue(keyField.contains("CpButton(stringResource(R.string.save), onClick = { save() }, enabled = key.isNotEmpty())"))
    }

    @Test fun theKeyboardDoneKeySavesToo() {
        assertTrue(keyField.contains("ImeAction.Done"))
        assertTrue(keyField.contains("onDone"))
    }

    @Test fun aSaveIsConfirmedAndAKeyCanBeRemoved() {
        assertTrue(keyField.contains("R.string.decision_key_saved_now"))
        val host = File("src/main/java/dev/clavent/ui/settings/DecisionSection.kt").readText()
        assertTrue(host.contains("app.secrets.put(keyName, null)"))
        assertTrue(keyField.contains("R.string.decision_key_remove"))
    }

    @Test fun thePageSaysWhetherItIsOnAndAnswering() {
        val page = File("src/main/java/dev/clavent/ui/settings/DecisionStitch.kt").readText()
        assertTrue(page.contains("R.string.decision_said_off"))
        assertTrue(page.contains("R.string.decision_said_on"))
        assertTrue(src.contains("R.string.decision_live_working"))
    }

    @Test fun newTextsExistInBothLanguages() {
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings_settings.xml").readText()
            listOf("decision_key_saved_now", "decision_key_remove", "decision_on", "decision_off").forEach {
                assertTrue("$dir/$it", xml.contains("name=\"$it\""))
            }
        }
    }
}
