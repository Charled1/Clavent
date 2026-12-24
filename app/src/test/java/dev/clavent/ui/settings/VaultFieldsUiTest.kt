package dev.clavent.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Remembered unmarked fields are listed under their app, removable, and go with the app's password. */
class VaultFieldsUiTest {
    private val src = File("src/main/java/dev/clavent/ui/settings/UnlockVaultSection.kt").readText()

    @Test fun rememberedFieldsAreListedAndRemovable() {
        assertTrue(src.contains("app.secrets.names(VAULT_FIELD_PREFIX)"))
        assertTrue(src.contains("R.string.vault_field_remove"))
    }

    @Test fun deletingAPasswordForgetsItsFields() {
        assertTrue(src.contains("forgetVaultFields(app.secrets, pkg)"))
    }

    @Test fun newTextsExistInBothLanguages() {
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings.xml").readText()
            listOf("vault_field_remove", "vault_field_row").forEach {
                assertTrue("$dir/$it", xml.contains("name=\"$it\""))
            }
            // The unmarked-field texts live in :tools since the extraction (G2/A1).
            val toolsXml = File("../tools/src/main/res/$dir/strings_tools.xml").readText()
            listOf("vault_unmarked_title", "vault_unmarked_detail").forEach {
                assertTrue("$dir/$it", toolsXml.contains("name=\"$it\""))
            }
        }
    }
}
