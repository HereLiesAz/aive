package com.hereliesaz.geministrator.control

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The one redactor. Whatever a run produced (command output, a CLI's text, a patch, a provider's error body)
 * is scrubbed of the common shapes of keys before it travels further. The control API never reads a key store,
 * so a key can only appear here by being written into a run's own text; this keeps it from going on. It also
 * removes the API's own bearer token.
 */
object ControlRedaction {
    const val MASK = "[redacted]"

    // Provider and platform keys with a recognisable prefix.
    private val prefixed = listOf(
        Regex("""\b(?:sk|pk|rk)-[A-Za-z0-9_\-]{16,}"""),
        Regex("""\bgh[pousr]_[A-Za-z0-9]{20,}"""),
        Regex("""\bgithub_pat_[A-Za-z0-9_]{20,}"""),
        Regex("""\bglpat-[A-Za-z0-9_\-]{16,}"""),
        Regex("""\bxai-[A-Za-z0-9]{20,}"""),
        Regex("""\bhf_[A-Za-z0-9]{20,}"""),
        Regex("""\bxox[abprs]-[A-Za-z0-9\-]{10,}"""),
        Regex("""\bAIza[0-9A-Za-z_\-]{30,}"""),
        Regex("""\b(?:AKIA|ASIA)[0-9A-Z]{16}\b"""),
    )

    /** An Authorization header value (Bearer or Basic): the scheme word stays, the credential goes. */
    private val scheme = Regex("""(?i)\b((?:bearer|basic)\s+)([A-Za-z0-9._~+/=\-]{8,})""")

    /**
     * A key=value assignment that names what it holds; the name stays, the value goes. Group 2 is the space after `:` or `=`.
     * A reference to a kept secret (`{{secret:NAME}}`) holds only a name, so it is left alone.
     */
    private val assignment = Regex(
        """(?i)(?<![A-Za-z0-9_\-])(?!(?<=\{\{)secret:[A-Z][A-Z0-9_]*\}\})("?(?:x-)?(?:api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|secret|token|password|passwd|authorization)"?\s*[:=](\s*)"?)(?!(?:bearer|basic)\s)([^\s",}&]{4,})""",
    )

    // A Telegram bot token (digits, a colon, then the secret).
    // Not `\b` at the front: in an API address the bot id follows the letters "bot" directly (`/bot123:secret/`), as an HTTP error prints it.
    private val telegram = Regex("""(?<![0-9])[0-9]{6,12}:[A-Za-z0-9_\-]{30,}""")

    /** A user name and password written into an address (`scheme://user:password@host`). Placeholders such as `${USER}` are left alone. */
    private val addressLogin = Regex("""(?<=://)[^/\s:@"'?#<>{}$]*:[^/\s@"'?#<>{}$]+(?=@)""")

    // A Discord bot token (three dot-separated parts), and JSON Web Tokens.
    private val dotted = listOf(
        Regex("""\b[A-Za-z0-9_\-]{23,28}\.[A-Za-z0-9_\-]{6,7}\.[A-Za-z0-9_\-]{27,}"""),
        Regex("""\beyJ[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}"""),
    )

    // A PEM private key block. One with no END line ends at the next quote or bracket or the end of the text,
    // not at the end of the whole text: that blanked the rest of a JSON document after it.
    private val pem = Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----(?:[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----|[^"'<>\]}]*)""")

    /** A PEM header with key material after it (a header alone is how code names the format). */
    private val pemWithBody = Regex("""-----BEGIN [A-Z ]*PRIVATE KEY-----(?:\s|\\[rn])*[A-Za-z0-9+/=]{16,}""")

    private val codeCall = Regex("""^[A-Za-z_][A-Za-z0-9_]*(?:(?:\?\.|!!\.|\.|::|->)[A-Za-z_][A-Za-z0-9_]*)*[?!]{0,2}[(\[<]""")
    private val codeMember = Regex("""^[A-Za-z_][A-Za-z0-9_]*(?:(?:\?\.|!!\.|\.|::|->)[A-Za-z_][A-Za-z0-9_]*)+[?!;)\]]*$""")
    private val codeIdentifier = Regex("""^[A-Za-z_]+$""")
    private val codeWords = setOf("null", "none", "nil", "true", "false", "undefined", "str", "string", "int", "bool", "boolean", "bytes", "any")

    /** [text] with every known key shape replaced, and each of [alsoMask] (for example the control token) removed. */
    fun scrub(text: String, alsoMask: List<String> = emptyList()): String {
        var out = text
        for (value in alsoMask) if (value.length >= 8) out = out.replace(value, MASK)
        for (pattern in prefixed) out = pattern.replace(out, MASK)
        out = scheme.replace(out) { if (looksLikeCredential(it.groupValues[2])) it.groupValues[1] + MASK else it.value }
        out = assignment.replace(out) { if (holdsValue(it)) it.groupValues[1] + MASK else it.value }
        out = telegram.replace(out, MASK)
        out = addressLogin.replace(out, MASK)
        for (pattern in dotted) out = pattern.replace(out, MASK)
        return pem.replace(out, MASK)
    }

    /**
     * True when [text] carries something shaped like a real key. For code that must not be rewritten: it is refused instead, so this is
     * stricter about what counts than [scrub], and a variable name, a type or a short placeholder does not.
     */
    fun containsKey(text: String): Boolean =
        (prefixed + dotted + telegram + pemWithBody).any { it.containsMatchIn(text) } ||
            scheme.findAll(text).any { isStrong(it.groupValues[2]) } ||
            assignment.findAll(text).any { holdsValue(it) && isStrong(it.groupValues[3].trim('\'', '`', ';', ')')) } ||
            addressLogin.findAll(text).any { isStrong(it.value.substringAfter(':')) }

    /**
     * [element] with every string (and object key) scrubbed, so scrubbing can never break the document's syntax. A string under a key that
     * names a credential is replaced whole.
     */
    fun scrubJson(element: JsonElement, alsoMask: List<String> = emptyList()): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.entries.associate { (key, value) ->
                val secret = value is JsonPrimitive && value.isString && value.content.length >= 4 && secretName.matches(key)
                scrub(key, alsoMask) to if (secret) JsonPrimitive(MASK) else scrubJson(value, alsoMask)
            },
        )
        is JsonArray -> JsonArray(element.map { scrubJson(it, alsoMask) })
        is JsonPrimitive -> if (element.isString) JsonPrimitive(scrub(element.content, alsoMask)) else element
    }

    /** [text] scrubbed through [scrubJson] when it is a JSON object or array (or a server-sent `data:` line of one), else as plain text. */
    fun scrubDocument(text: String, alsoMask: List<String> = emptyList()): String {
        val prefix = if (text.startsWith("data: ")) "data: " else ""
        val body = text.removePrefix(prefix).trimEnd()
        val parsed = if (body.startsWith("{") || body.startsWith("[{")) runCatching { Json.parseToJsonElement(body) }.getOrNull() else null
        if (parsed == null) return scrub(text, alsoMask)
        val clean = scrubJson(parsed, alsoMask)
        return if (clean == parsed) text else prefix + clean.toString() + text.removePrefix(prefix).substring(body.length)
    }

    private val secretName = Regex("""(?i)(?:x-)?(?:api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|secret|token|password|passwd|authorization)""")

    /** Whether an [assignment] match assigns a value rather than code that reads one (a call, a variable, a type, a placeholder). */
    private fun holdsValue(match: MatchResult): Boolean {
        val (before, space, raw) = match.destructured
        val quoted = before.endsWith('"') || raw.startsWith('\'') || raw.startsWith('`')
        val value = raw.trimStart('\'', '`')
        if (value.startsWith('$') || value.startsWith('<') || value.startsWith('{') || value.startsWith(MASK)) return false
        if (quoted) return true
        if (codeCall.containsMatchIn(value)) return false
        val spaced = space.isNotEmpty()
        val core = value.trimEnd(';', ')', ']', '?', '!')
        if (codeMember.matches(value)) return !(spaced || core != value)
        if (!codeIdentifier.matches(core)) return true
        return !(spaced || core != value || core.lowercase() in codeWords)
    }

    /** Whether what follows `Bearer` or `Basic` reads as a credential and not as the next word of a sentence. */
    private fun looksLikeCredential(value: String): Boolean {
        val core = value.trimEnd('.', '-')
        return core.any { it.isDigit() || it in "+/=._~" } || core.drop(1).any { it.isUpperCase() }
    }

    private fun isStrong(value: String): Boolean = value.length >= 8 && value.any { it.isDigit() } && value.any { it.isLetter() }
}
