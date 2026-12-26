package dev.clavent.browser

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** One visible form field from a browser DOM read: display [label], current [value], [secret] if credential-bearing. */
data class BrowserFormField(
    val label: String,
    val value: String,
    val secret: Boolean = false,
)

/**
 * Fixed JavaScript templates for the controlled browser commands (U1b) plus the pure Kotlin
 * mirror of their field-eligibility rules, so both are unit-testable without a WebView.
 * Arguments are JSON-quoted here; agent-supplied code is never evaluated.
 */
object BrowserScripts {
    /** Name/id fragments that mark a field as credential-bearing (task spec: /pass|pwd|otp|pin|cvv|cvc/i). */
    const val SECRET_NAME_PATTERN = "pass|pwd|otp|pin|cvv|cvc"

    private val secretNameRegex = Regex(SECRET_NAME_PATTERN, RegexOption.IGNORE_CASE)
    private val secretTypes = setOf("password", "file", "hidden")

    /**
     * Pure Kotlin mirror of the JS `secret(f)` filter in [fillScript]: a field is secret when its
     * type is password/file/hidden, its autocomplete names a password or one-time code, its
     * name/id looks credential-bearing, or its computed `-webkit-text-security` masks the text.
     */
    fun isSecretField(
        type: String? = null,
        autocomplete: String? = null,
        name: String? = null,
        id: String? = null,
        textSecurity: String? = null,
    ): Boolean =
        when {
            type?.trim()?.lowercase() in secretTypes -> true
            autocomplete?.lowercase().orEmpty().let {
                it.contains("password") || it.contains("one-time-code")
            } -> true
            secretNameRegex.containsMatchIn(name.orEmpty()) ||
                secretNameRegex.containsMatchIn(id.orEmpty()) -> true
            else -> {
                val ts = textSecurity?.trim()?.lowercase()
                !ts.isNullOrEmpty() && ts != "none"
            }
        }

    /** JS visibility test shared by both templates: laid out, shown, opaque, and not under aria-hidden. */
    const val VISIBILITY_JS =
        "function vis(e){if(!e||!e.getClientRects||e.getClientRects().length===0)return false;" +
            "var s=getComputedStyle(e);if(s.visibility==='hidden'||s.display==='none')return false;" +
            "if(!(parseFloat(s.opacity)>0))return false;" +
            "var a=e;while(a){if(a.getAttribute&&a.getAttribute('aria-hidden')==='true')return false;" +
            "a=a.parentElement;}" +
            "return true;}"

    /** JS secret-field test; mirrors [isSecretField] (single source: [SECRET_NAME_PATTERN]). */
    val SECRET_JS =
        "function secret(f){var t=((f.type||'')+'').toLowerCase();" +
            "if(t==='password'||t==='file'||t==='hidden')return true;" +
            "var ac=((f.getAttribute('autocomplete')||'')+'').toLowerCase();" +
            "if(ac.indexOf('password')>=0||ac.indexOf('one-time-code')>=0)return true;" +
            "var n=((f.name||'')+' '+(f.id||'')).toLowerCase();" +
            "if(/$SECRET_NAME_PATTERN/.test(n))return true;" +
            "var ts=getComputedStyle(f).getPropertyValue('-webkit-text-security');" +
            "if(ts&&ts.trim()!=='none')return true;return false;}"

    /** Caps for the form-field section of a DOM read: fields listed, and chars kept of each label and value. */
    const val MAX_FORM_FIELDS = 30
    const val MAX_FORM_VALUE_CHARS = 120
    const val MAX_FORM_LABEL_CHARS = 80

    /** Shown instead of a secret field's value everywhere a form field is reported. */
    const val HIDDEN_FORM_VALUE = "[hidden]"

    private val whitespaceRuns = Regex("\\s+")

    /**
     * The bounded "Form fields" section appended to a page read, so the values a user (or a
     * browser_fill) typed can be verified: one `label: value` line per field, at most
     * [MAX_FORM_FIELDS] fields with each value truncated to [MAX_FORM_VALUE_CHARS] chars.
     * A secret field's value is never shown, whatever the caller put in it.
     */
    fun formFieldsSection(fields: List<BrowserFormField>): String {
        if (fields.isEmpty()) return ""
        return fields.take(MAX_FORM_FIELDS).joinToString(separator = "\n", prefix = "Form fields:\n") { field ->
            val label =
                field.label.replace(whitespaceRuns, " ").trim().take(MAX_FORM_LABEL_CHARS).ifEmpty { "(field)" }
            val value =
                if (field.secret) {
                    HIDDEN_FORM_VALUE
                } else {
                    field.value.replace(whitespaceRuns, " ").trim().take(MAX_FORM_VALUE_CHARS)
                }
            "$label: $value"
        }
    }

    /** [text] followed by its [formFieldsSection], or just [text] when the page has no fields to report. */
    fun withFormFields(
        text: String,
        fields: List<BrowserFormField>,
    ): String {
        val section = formFieldsSection(fields)
        if (section.isEmpty()) return text
        val base = text.trimEnd()
        return if (base.isEmpty()) section else "$base\n\n$section"
    }

    /**
     * JS form-field extraction for [domScript]: visible, enabled input/textarea/select fields
     * (button-like and checkable inputs excluded), labelled like browser_fill matches fields
     * (aria-label, <label for>, wrapping <label>, aria-labelledby, placeholder, name, id).
     * Secret fields report [HIDDEN_FORM_VALUE] instead of their value.
     */
    val FORM_FIELDS_JS =
        "function flabel(f){function txt(x){return ((x||'')+'').replace(/\\s+/g,' ').trim();}" +
            "var a=txt(f.getAttribute('aria-label'));if(a)return a;" +
            "if(f.id){var esc=(window.CSS&&CSS.escape)?CSS.escape(f.id):f.id;" +
            "var el=document.querySelector('label[for=\"'+esc+'\"]');" +
            "if(el){var t=txt(el.innerText||el.textContent);if(t)return t;}}" +
            "var w=f.closest?f.closest('label'):null;" +
            "if(w){var wt=txt(w.innerText||w.textContent);if(wt)return wt;}" +
            "var lb=f.getAttribute('aria-labelledby');" +
            "if(lb){var parts=[];lb.split(/\\s+/).forEach(function(id){var r=document.getElementById(id);" +
            "if(r)parts.push(txt(r.innerText||r.textContent));});var j=txt(parts.join(' '));if(j)return j;}" +
            "var p=txt(f.placeholder);if(p)return p;" +
            "if(f.name)return txt(f.name);" +
            "if(f.id)return txt(f.id);" +
            "return (f.tagName||'field').toLowerCase();}" +
            "function fval(f){if(f.tagName&&f.tagName.toLowerCase()==='select'&&f.multiple){" +
            "var o=[];for(var i=0;i<f.options.length;i++){" +
            "if(f.options[i].selected)o.push(f.options[i].value||f.options[i].text||'');}return o.join(', ');}" +
            "return f.value||'';}" +
            "function formFields(){try{" +
            "return Array.prototype.slice.call(document.querySelectorAll('input,textarea,select'))" +
            ".filter(function(f){var t=((f.type||'')+'').toLowerCase();" +
            "return vis(f)&&!f.disabled&&t!=='checkbox'&&t!=='radio'&&t!=='submit'&&" +
            "t!=='button'&&t!=='reset'&&t!=='image';})" +
            ".map(function(f){var s=secret(f);var v=s?'$HIDDEN_FORM_VALUE':fval(f);" +
            "return {label:flabel(f),value:(''+v).slice(0,$MAX_FORM_VALUE_CHARS),secret:s};})" +
            ".slice(0,$MAX_FORM_FIELDS);}catch(y){return [];}}"

    /**
     * The DOM read the browser activity evaluates: title, URL, bounded innerText and the visible
     * form fields (see [FORM_FIELDS_JS]), as one JSON string. A field-extraction failure yields
     * no fields instead of losing the whole read.
     */
    fun domScript(): String =
        "(function(){try{var e=document.body;$VISIBILITY_JS$SECRET_JS$FORM_FIELDS_JS" +
            "return JSON.stringify({title:document.title||'',url:location.href," +
            "text:(e?e.innerText:'').slice(0,50000),fields:formFields()});" +
            "}catch(x){return null;}})()"

    /** Parses the `fields` array of [domScript]'s JSON into at most [MAX_FORM_FIELDS] fields. */
    fun parseFormFields(element: JsonElement?): List<BrowserFormField> =
        (element as? JsonArray)
            ?.mapNotNull { item ->
                val obj = item as? JsonObject ?: return@mapNotNull null
                BrowserFormField(
                    label = (obj["label"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    value = (obj["value"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    secret = (obj["secret"] as? JsonPrimitive)?.booleanOrNull == true,
                )
            }?.take(MAX_FORM_FIELDS)
            .orEmpty()

    fun clickScript(text: String): String {
        val target = quoteJson(text.trim().lowercase())
        return "(function(){var t=$target;$VISIBILITY_JS" +
            "var els=Array.prototype.slice.call(document.querySelectorAll('a,button," +
            "[role=\"button\"],input[type=\"submit\"],input[type=\"button\"]'));" +
            "var m=els.filter(function(e){return vis(e)&&((e.innerText||e.value||'')+'').trim().toLowerCase()===t;});" +
            "if(m.length!==1)return 'click:'+m.length;" +
            "var e=m[0];if(e.disabled||e.getAttribute('aria-disabled')==='true')return 'click:disabled';" +
            "e.click();return 'click:ok';})()"
    }

    fun fillScript(
        label: String,
        value: String,
    ): String {
        val wanted = quoteJson(label.trim().lowercase())
        val replacement = quoteJson(value)
        return "(function(){var L=$wanted,V=$replacement;$VISIBILITY_JS$SECRET_JS" +
            "var fields=Array.prototype.slice.call(document.querySelectorAll('input,textarea'))" +
            ".filter(function(f){return vis(f)&&!secret(f)&&f.type!=='checkbox'&&" +
            "f.type!=='radio'&&!f.disabled&&!f.readOnly;});" +
            "function labels(f){var out=[f.getAttribute('aria-label')||'',f.placeholder||''," +
            "f.name||'',f.id||''];" +
            "if(f.id){var esc=(window.CSS&&CSS.escape)?CSS.escape(f.id):f.id;" +
            "var el=document.querySelector('label[for=\"'+esc+'\"]');" +
            "if(el)out.push(el.innerText||el.textContent||'');}" +
            "var wrap=f.closest?f.closest('label'):null;" +
            "if(wrap)out.push(wrap.innerText||wrap.textContent||'');" +
            "var lb=f.getAttribute('aria-labelledby');" +
            "if(lb){lb.split(/\\s+/).forEach(function(id){var r=document.getElementById(id);" +
            "if(r)out.push(r.innerText||r.textContent||'');});}" +
            "return out;}" +
            "function lab(f){return labels(f).join(' ').toLowerCase();}" +
            "var m=fields.filter(function(f){return lab(f).indexOf(L)>=0;});" +
            "var exact=fields.filter(function(f){return labels(f).some(function(s)" +
            "{return ((s||'').trim().toLowerCase())===L;});});" +
            "if(m.length>1&&exact.length===1)m=exact;" +
            "if(m.length!==1)return 'fill:'+m.length;" +
            "var f=m[0];f.focus();" +
            // Set through the browser's own setter: pages built with React ignore a plain assignment.
            "var P=f.tagName==='TEXTAREA'?HTMLTextAreaElement.prototype:HTMLInputElement.prototype;" +
            "Object.getOwnPropertyDescriptor(P,'value').set.call(f,V);" +
            "f.dispatchEvent(new Event('input',{bubbles:true}));f.dispatchEvent(new Event('change',{bubbles:true}));" +
            "return 'fill:ok';})()"
    }

    private const val FIRST_PRINTABLE_CHAR_CODE = 0x20

    /** JSON string quoting (same contract as the org.json quoting this replaces; pure Kotlin). */
    fun quoteJson(value: String): String =
        buildString(value.length + 2) {
            append('"')
            for (ch in value) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    '\u2028', '\u2029' -> append("\\u%04x".format(ch.code))
                    else -> if (ch.code < FIRST_PRINTABLE_CHAR_CODE) append("\\u%04x".format(ch.code)) else append(ch)
                }
            }
            append('"')
        }
}
