package com.hereliesaz.geministrator.share

/**
 * Removes credential-shaped text, URL credentials and query strings, e-mail addresses, user directory names and long id-like runs from
 * text that is about to leave the device. Used by the Android crash report and by the shared report ([MaintainerShare]).
 * It cannot recognise a person's or a repository's name, so what is sent is always shown first.
 */
object PersonalTextRedaction {
    private const val REDACTED = "[redacted]"

    private val rules: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]{8,}""") to "$1 $REDACTED",
        Regex("""(?i)(?<![A-Za-z0-9_-])("?(?:x-)?(?:api[_-]?key|access[_-]?token|refresh[_-]?token|token|password|passwd|secret|client[_-]?secret)"?\s*[:=]\s*"?)[^"\s,&}]{4,}""") to "$1$REDACTED",
        Regex("""\b(?:sk-[A-Za-z0-9_-]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|glpat-[A-Za-z0-9_-]{16,}|AIza[A-Za-z0-9_-]{30,}|xai-[A-Za-z0-9]{20,}|hf_[A-Za-z0-9]{20,})""") to REDACTED,
        // user:password@host in a URL
        Regex("""(?i)(https?://)[^/\s:@]+:[^/\s@]+@""") to "$1$REDACTED@",
        // query strings can carry tokens or pairing material
        Regex("""(?i)(https?://[^\s?#"']+)\?[^\s"']+""") to "$1?$REDACTED",
        Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""") to REDACTED,
        // Home and user directories name the person; only the part below them is kept.
        Regex("""(?i)(?:/home|/Users)/[^/\s:"']+""") to "~",
        Regex("""(?i)[A-Z]:\\Users\\[^\\\s:"']+""") to "~",
        // Long digit and hex runs (ids, numbers, hashes) can identify a person or a record.
        Regex("""\b[0-9]{9,}\b""") to REDACTED,
        Regex("""\b[0-9a-fA-F]{16,}\b""") to REDACTED,
        // The Aive pairing code and relay tokens (aive1:<base64url>)
        Regex("""aive1:[A-Za-z0-9_-]{16,}""") to REDACTED,
    )

    fun redact(text: String): String = rules.fold(text) { out, (pattern, replacement) -> pattern.replace(out, replacement) }
}
