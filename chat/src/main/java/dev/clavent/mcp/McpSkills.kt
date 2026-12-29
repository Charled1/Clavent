package dev.clavent.mcp

import dev.clavent.chat.Skill
import dev.clavent.chat.SkillDrafts
import dev.clavent.chat.SkillImport
import dev.clavent.chat.SkillLibrary
import dev.clavent.chat.SkillLibraryItem
import dev.clavent.chat.SkillLibraryStore
import dev.clavent.chat.SkillShelf
import dev.clavent.chat.SkillSource
import dev.clavent.chat.SkillTools
import dev.clavent.policy.AutoPolicy
import dev.clavent.runtime.LocalMcpUrls
import kotlinx.coroutines.flow.StateFlow

/**
 * Everything the "MCP and skills" page changes (İş 5). While Clavent works every change is refused, so the engine
 * restart that follows a change never cuts a running turn; [restart] runs once after each change that went through.
 */
class McpSkills(
    private val store: RemoteMcpStore,
    private val tokens: RemoteMcpTokens,
    private val shelf: SkillShelf,
    private val busy: () -> Boolean,
    private val restart: () -> Unit,
    private val skillDrafts: SkillDrafts? = null,
) {
    val servers: StateFlow<List<RemoteMcpServer>> get() = store.servers

    /** Live registry risk by tool name, for grading skills; [ToolRisks] until the handler publishes. */
    var toolRisk: (String) -> Risk? = { ToolRisks.riskOf(it) }

    fun hasKey(id: String): Boolean = tokens.has(id)

    /** A blank [key] keeps the saved one. Null when Clavent is working or the address is not accepted. */
    fun saveServer(
        name: String,
        url: String,
        key: String?,
    ): RemoteMcpServer? {
        if (busy()) return null
        val id = name.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.lowercase().ifBlank { "server" }
        // An invalid saved entry is exposed disabled; fixing its URL in this dialog re-enables it
        // (upsert still rejects the URL if it stays invalid).
        val existing = store.all().firstOrNull { it.id == id }
        val enabled = if (existing?.invalidReason != null) true else existing?.enabled ?: true
        // A key typed here, or another address, ends the use of the GitHub sign-in.
        val auth = existing?.auth?.takeIf { key.isNullOrBlank() && VaultRef.fits(it, url) }
        val saved = store.upsert(RemoteMcpServer(id, name.trim(), url.trim(), enabled, auth = auth)) ?: return null
        if (!key.isNullOrBlank()) tokens.put(saved.id, key)
        restart()
        return saved
    }

    /**
     * Whether the agent reaches GitHub's own server with the user's sign-in (ADR-0129). The record carries only the
     * sign-in's name. Switched off, a server the user had added with a key goes back to that key, and one made here goes.
     */
    fun setGithub(on: Boolean): Boolean {
        if (busy()) return false
        if (on) {
            val own = store.all().firstOrNull { it.kind == RemoteMcpKind.REMOTE && VaultRef.isGithub(it.url) }
            val server = own?.copy(enabled = true, auth = VaultRef.GITHUB) ?: RemoteMcpServer(freeId("github"), "GitHub", VaultRef.GITHUB_MCP, auth = VaultRef.GITHUB)
            if (store.upsert(server) == null) return false
        } else {
            val linked = store.all().filter { it.auth == VaultRef.GITHUB }
            if (linked.isEmpty()) return true
            linked.forEach { if (tokens.has(it.id)) store.upsert(it.copy(auth = null)) else store.delete(it.id) }
        }
        restart()
        return true
    }

    private fun freeId(wanted: String): String {
        val taken = store.all().map { it.id }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) wanted else "$wanted-$it" }.first { it !in taken }
    }

    fun setServerEnabled(
        id: String,
        on: Boolean,
    ): Boolean {
        if (busy()) return false
        val s = store.all().firstOrNull { it.id == id } ?: return false
        if (on && s.invalidReason != null) return false
        if (s.enabled == on) return false
        store.setEnabled(id, on)
        restart()
        return true
    }

    fun deleteServer(id: String): Boolean {
        if (busy() || !store.delete(id)) return false
        tokens.put(id, null)
        restart()
        return true
    }

    fun skills(): List<Skill> = shelf.list()

    fun setSkillEnabled(
        name: String,
        on: Boolean,
    ): Boolean {
        val allowed = !busy() && (!on || canEnable(shelf.content(name).orEmpty()))
        val changed = allowed && shelf.setEnabled(name, on)
        if (changed) restart()
        return changed
    }

    /** Deleting a bundled skill only disables it: the shipped copy stays, parked like any disabled skill. */
    fun deleteSkill(name: String): Boolean {
        if (busy()) return false
        val changed =
            if (isBundled(name)) {
                shelf.list().firstOrNull { it.name == name }?.enabled == true && shelf.setEnabled(name, false)
            } else {
                shelf.delete(name)
            }
        if (changed) restart()
        return changed
    }

    private fun isBundled(name: String): Boolean {
        val dir = skillDrafts?.filesDir
        val managed = shelf.list().firstOrNull { it.name == name }?.managed == true
        return managed || (dir != null && SkillLibraryStore(dir).sourceOf(name) == SkillSource.BUNDLED)
    }

    /** A skill may be enabled only when every tool it names is registered; unknown names fail closed. */
    private fun canEnable(text: String): Boolean {
        val known: (String) -> Boolean = { it in AutoPolicy.AUTO_OK || it in AutoPolicy.CARD_REQUIRED }
        return SkillTools.assess(text, toolRisk, known).canEnable
    }

    /** Installed skills (on or off) and drafts awaiting review, with source, tools and highest risk. */
    fun library(): List<SkillLibraryItem> = SkillLibrary.items(skillDrafts?.filesDir ?: shelf.filesDir, toolRisk)

    /** E9: skills the model proposed, waiting for the user. */
    fun drafts(): List<SkillDrafts.Draft> = skillDrafts?.list().orEmpty()

    /** Null while Clavent works (nothing moves); DONE restarts the engine so the skill is picked up. */
    fun activateDraft(
        name: String,
        overwrite: Boolean,
        read: String,
    ): SkillDrafts.Activation? {
        if (busy()) return null
        val draft = skillDrafts?.list()?.firstOrNull { it.name == name }
        if (draft != null && !canEnable(draft.body)) return SkillDrafts.Activation.BLOCKED
        val r = skillDrafts?.activate(name, overwrite, read) ?: return SkillDrafts.Activation.MISSING
        if (r == SkillDrafts.Activation.DONE) restart()
        return r
    }

    fun deleteDraft(name: String): Boolean = skillDrafts?.delete(name) == true

    enum class ImportResult { SAVED, NEEDS_REPLACE, REFUSED }

    /**
     * Stitch 44: a picked skill lands as a draft only — never activated, never an engine restart. A
     * same-name draft is overwritten only when the caller already asked the user ([overwriteDraft]);
     * refused while Clavent works, like every other skill change.
     */
    fun importDraft(
        preview: SkillImport.Preview,
        overwriteDraft: Boolean,
    ): ImportResult {
        val drafts = skillDrafts
        return if (busy() || drafts == null) {
            ImportResult.REFUSED
        } else if (!overwriteDraft && drafts.list().any { it.name == preview.name }) {
            ImportResult.NEEDS_REPLACE
        } else if (
            drafts.save(preview.name, preview.description, preview.body, SkillSource.IMPORTED) == SkillDrafts.Saved
        ) {
            ImportResult.SAVED
        } else {
            ImportResult.REFUSED
        }
    }

    /** A skill's full text for its detail view. Reading is never refused, also while Clavent works. */
    fun skillContent(name: String): String? = shelf.content(name)

    /** A server's saved key (for the local status check's Bearer header); null when none is saved. */
    fun tokenFor(id: String): String? = tokens.get(id)

    /**
     * A local (Termux) server from the port and path the user typed: the URL is always canonical
     * loopback on 127.0.0.1, so plain http never leaves this phone. Null while Clavent works or the
     * port/path is unusable; a blank [key] keeps the saved one, like [saveServer].
     */
    fun saveLocalServer(
        name: String,
        port: Int,
        path: String,
        key: String?,
    ): RemoteMcpServer? {
        val url = LocalMcpUrls.localUrl(port, path)
        val id = name.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.lowercase().ifBlank { "server" }
        val existing = store.all().firstOrNull { it.id == id }
        val enabled = if (existing?.invalidReason != null) true else existing?.enabled ?: true
        val saved =
            if (busy() || url == null) {
                null
            } else {
                store.upsert(RemoteMcpServer(id, name.trim(), url, enabled, RemoteMcpKind.LOCAL))
            }
        saved?.let { server ->
            if (!key.isNullOrBlank()) tokens.put(server.id, key)
            restart()
        }
        return saved
    }
}
