package dev.clavent.browser

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserScriptsTest {
    @Test fun clickScriptOnlyCountsVisibleElements() {
        val script = BrowserScripts.clickScript("Sign in")
        assertTrue(script, script.contains("getClientRects().length"))
        assertTrue(script, script.contains("visibility"))
        assertTrue(script, script.contains("'hidden'"))
        assertTrue(script, script.contains("display"))
        assertTrue(script, script.contains("'none'"))
        assertTrue(script, script.contains("opacity"))
        assertTrue(script, script.contains("aria-hidden"))
        assertTrue(script, script.contains("'true'"))
    }

    @Test fun fillScriptOnlyUsesVisibleNonSecretFields() {
        val script = BrowserScripts.fillScript("Email", "a@b.c")
        // Visibility filter is shared with the click template.
        assertTrue(script, script.contains("getClientRects().length"))
        assertTrue(script, script.contains("aria-hidden"))
        // Secret-field filters: masked text-security and credential-shaped fields.
        assertTrue(script, script.contains("-webkit-text-security"))
        assertTrue(script, script.contains("'none'"))
        assertTrue(script, script.contains("one-time-code"))
        assertTrue(script, script.contains("password"))
        assertTrue(script, script.contains("pass|pwd|otp|pin|cvv|cvc"))
    }

    @Test fun fillScriptMatchesVisibleLabels() {
        val script = BrowserScripts.fillScript("Customer name", "Ayşe")
        // Visible <label for="id"> text (httpbin.org/forms/post: label "Customer name", name "custname").
        assertTrue(script, script.contains("label[for="))
        assertTrue(script, script.contains("CSS.escape"))
        // A <label> wrapping the field.
        assertTrue(script, script.contains("closest('label')"))
        // Elements referenced by aria-labelledby.
        assertTrue(script, script.contains("aria-labelledby"))
        assertTrue(script, script.contains("getElementById"))
        // The pre-existing sources stay.
        assertTrue(script, script.contains("aria-label"))
        assertTrue(script, script.contains("placeholder"))
    }

    @Test fun fillScriptPrefersExactLabelMatch() {
        val script = BrowserScripts.fillScript("Name", "x")
        // When several fields match as substrings, a single exact (trimmed, lowercased) label wins.
        assertTrue(script, script.contains("exact.length===1"))
        assertTrue(script, script.contains("===L"))
        assertTrue(script, script.contains("trim()"))
        // Otherwise the exactly-one-match rule still applies.
        assertTrue(script, script.contains("if(m.length!==1)return 'fill:'+m.length;"))
    }

    @Test fun isSecretFieldFlagsPasswordTypesAndAttributes() {
        assertTrue(BrowserScripts.isSecretField(type = "password"))
        assertTrue(BrowserScripts.isSecretField(type = "file"))
        assertTrue(BrowserScripts.isSecretField(type = "hidden"))
        assertTrue(BrowserScripts.isSecretField(type = "text", autocomplete = "current-password"))
        assertTrue(BrowserScripts.isSecretField(type = "text", autocomplete = "one-time-code"))
        assertTrue(BrowserScripts.isSecretField(type = "text", name = "userPassword"))
        assertTrue(BrowserScripts.isSecretField(type = "text", id = "otp-code"))
        assertTrue(BrowserScripts.isSecretField(type = "text", name = "card_cvv"))
        assertTrue(BrowserScripts.isSecretField(type = "text", textSecurity = "disc"))
    }

    @Test fun domScriptReadsVisibleEnabledFormFieldsWithTheSecretFilterAndCaps() {
        val script = BrowserScripts.domScript()
        // Visible, enabled input/textarea/select fields only (button-like and checkable inputs excluded).
        assertTrue(script, script.contains("input,textarea,select"))
        assertTrue(script, script.contains("vis(f)"))
        assertTrue(script, script.contains("!f.disabled"))
        assertTrue(script, script.contains("f.type!=='checkbox'") || script.contains("'checkbox'"))
        assertTrue(script, script.contains("'submit'"))
        // The shared secret filter hides credential values instead of returning them.
        assertTrue(script, script.contains("secret(f)"))
        assertTrue(script, script.contains("-webkit-text-security"))
        assertTrue(script, script.contains("pass|pwd|otp|pin|cvv|cvc"))
        assertTrue(script, script.contains("[hidden]"))
        // Caps: at most 30 fields, each value truncated to 120 chars.
        assertTrue(script, script.contains("slice(0,30)"))
        assertTrue(script, script.contains("slice(0,120)"))
        // Labels come from the same sources browser_fill matches on.
        assertTrue(script, script.contains("aria-label"))
        assertTrue(script, script.contains("placeholder"))
        assertTrue(script, script.contains("label[for="))
        assertTrue(script, script.contains("closest('label')"))
        assertTrue(script, script.contains("aria-labelledby"))
        assertTrue(script, script.contains("selectedOptions") || script.contains("f.options"))
        // The page read itself is unchanged apart from the extra fields key.
        assertTrue(script, script.contains("document.title"))
        assertTrue(script, script.contains("fields"))
    }

    @Test fun formFieldsSectionShowsCurrentValuesAndHidesSecrets() {
        val section =
            BrowserScripts.formFieldsSection(
                listOf(
                    BrowserFormField("Email", "a@b.c"),
                    BrowserFormField("Password", "hunter2", secret = true),
                    BrowserFormField("PIN code", "1234", secret = true),
                    BrowserFormField("Notes", "line one\nline   two"),
                ),
            )
        assertEquals(
            "Form fields:\nEmail: a@b.c\nPassword: [hidden]\nPIN code: [hidden]\nNotes: line one line two",
            section,
        )
        assertFalse(section, section.contains("hunter2"))
        assertFalse(section, section.contains("1234"))
    }

    @Test fun formFieldsSectionCapsTheFieldCountAndValueLength() {
        val fields = (0 until 35).map { BrowserFormField("Field$it", "x".repeat(200)) }
        val lines = BrowserScripts.formFieldsSection(fields).lines()
        assertEquals("Form fields:", lines.first())
        assertEquals(30, lines.size - 1)
        assertTrue(lines[1], lines.drop(1).all { it.substringAfter(": ").length == 120 })
        assertFalse(lines.joinToString("\n"), lines.any { it.startsWith("Field30:") })
    }

    @Test fun withFormFieldsAppendsTheSectionOnlyWhenThereAreFields() {
        val fields = listOf(BrowserFormField("Email", "a@b.c"))
        assertEquals("hello\n\nForm fields:\nEmail: a@b.c", BrowserScripts.withFormFields("hello", fields))
        assertEquals("Form fields:\nEmail: a@b.c", BrowserScripts.withFormFields("", fields))
        assertEquals("hello", BrowserScripts.withFormFields("hello", emptyList()))
    }

    @Test fun parseFormFieldsReadsLabelsValuesAndSecretFlags() {
        val element =
            Json.parseToJsonElement(
                """[{"label":"Email","value":"a@b.c","secret":false},""" +
                    """{"label":"Password","value":"[hidden]","secret":true},42]""",
            )
        assertEquals(
            listOf(
                BrowserFormField("Email", "a@b.c"),
                BrowserFormField("Password", "[hidden]", secret = true),
            ),
            BrowserScripts.parseFormFields(element),
        )
        assertEquals(emptyList<BrowserFormField>(), BrowserScripts.parseFormFields(null))
    }

    @Test fun isSecretFieldAllowsOrdinaryFields() {
        assertFalse(BrowserScripts.isSecretField(type = "text", autocomplete = "email", name = "email", id = "email"))
        assertFalse(
            BrowserScripts.isSecretField(
                type = "text",
                autocomplete = "off",
                name = "search",
                id = "q",
                textSecurity = "none",
            ),
        )
        assertFalse(BrowserScripts.isSecretField(type = "email", name = "contact"))
        assertFalse(BrowserScripts.isSecretField())
    }
}
