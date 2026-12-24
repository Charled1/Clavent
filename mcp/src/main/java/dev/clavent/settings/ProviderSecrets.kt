package dev.clavent.settings

/** Read/write access to stored provider secrets (G2/A1: extracted from SecretStore so pure modules can type against it). */
interface ProviderSecrets {
    fun get(name: String): String?

    fun put(
        name: String,
        value: String?,
    )

    /** Like [put] but durable before returning: a process death must not lose a just-minted token. */
    fun putSync(
        name: String,
        value: String?,
    ) = put(name, value)

    fun has(name: String): Boolean

    /** Stored names starting with [prefix] (no value is decrypted). */
    fun names(prefix: String): List<String> = emptyList()

    companion object {
        // G2/A1: secret names moved here from SecretStore so pure modules can type against them.
        const val PHONE_MCP_TOKEN = "phone_mcp_token"
        const val PHONE_MCP_TASK_TOKEN = "phone_mcp_task_token"
        const val PHONE_MCP_TASK_TOKEN_EXPIRES_AT = "phone_mcp_task_token_expires_at"
        const val JEV_KEY = "typesafe_api_key"
        const val DECISION_OPENROUTER_KEY = "decision_openrouter_key"
        const val DECISION_CUSTOM_KEY = "decision_custom_key"

        // ADR-0067: BYOK API-vault keys live in SecretStore as api_key.<serviceId>.
        const val API_KEY_PREFIX = "api_key."
    }
}
