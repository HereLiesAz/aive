package com.hereliesaz.geministrator.providers.cli

/**
 * How a vendor CLI is signed in on a phone (docs/Local-CLI-Agents.md, "Signing in on a phone"). The runtime has no terminal and no
 * browser, so the CLI's own login flow cannot run there. The keeper pastes one secret instead, made elsewhere; the host keeps it
 * sealed and sets [variable] on that one CLI's process for the length of a run, never in an argument or on disk.
 */
data class CliSignIn(
    /** The variable the CLI reads the secret from. */
    val variable: String,
    /** What the field is called. */
    val label: String,
    /** Where the keeper gets the secret, in plain words. */
    val help: String,
    /** Added to the command line of a run that carries the secret. */
    val arguments: List<String> = emptyList(),
)

object CliPhoneSignIn {
    private val byCli: Map<String, CliSignIn> = mapOf(
        "cli-claude" to CliSignIn(
            "CLAUDE_CODE_OAUTH_TOKEN", "Sign-in token",
            "On a computer where Claude Code is signed in, run `claude setup-token` and paste what it prints. It uses your subscription.",
        ),
        "cli-codex" to CliSignIn("CODEX_API_KEY", "API key", "An OpenAI API key. It bills every call to that key."),
        "cli-gemini" to CliSignIn("GEMINI_API_KEY", "API key", "A Gemini API key from Google AI Studio (it has a free tier)."),
        "cli-qwen" to CliSignIn(
            "OPENAI_API_KEY", "API key", "An Alibaba Model Studio (DashScope) API key.",
            // Without this Qwen Code ignores the key and says no auth type is selected.
            arguments = listOf("--auth-type", "openai"),
        ),
        "cli-amp" to CliSignIn("AMP_API_KEY", "API key", "An Amp access token from your Amp account settings."),
    )

    /** The sign-in [spec] takes on a phone, or null when none is known (its own login cannot be done there). */
    fun of(spec: CliAgentSpec): CliSignIn? = if (spec.androidInstall != null) byCli[spec.id] else null

    /** A secret as pasted: trimmed, one line, no control characters, bounded; null when nothing usable is left. */
    fun clean(secret: String): String? {
        val value = secret.trim()
        return value.takeIf { it.isNotEmpty() && it.length <= MAX_SECRET_CHARS && it.none { c -> c.isISOControl() || c.isWhitespace() } }
    }

    const val MAX_SECRET_CHARS = 4_096
}
