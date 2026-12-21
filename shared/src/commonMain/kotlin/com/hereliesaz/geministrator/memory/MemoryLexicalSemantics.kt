package com.hereliesaz.geministrator.memory

// The deterministic lexical analyzer (MemoryLexicon, RuleBasedMemoryLexicon, MemoryLexicalAnalyzer) is Rust's alone: its terms and pair
// evidence cross as [lexicalTermsNatively] and [lexicalPairEvidenceNatively]; the Java golden `jvm_lexical_features_parity.rs` keeps it frozen.

internal fun String.looksStronglyTechnical(): Boolean =
    '`' in this ||
        '(' in this ||
        '{' in this ||
        "::" in this ||
        "http://" in lowercase() ||
        "https://" in lowercase() ||
        TECHNICAL_PATH.containsMatchIn(this) ||
        TECHNICAL_IDENTIFIER.containsMatchIn(this) ||
        TECHNICAL_COMMAND.containsMatchIn(this)

internal fun String.memorySemanticKey(): String =
    trim().lowercase().replace(LEXICAL_WHITESPACE, " ")

private val TECHNICAL_PATH = Regex("(?:^|\\s)([A-Za-z0-9_.-]+/)+(?:[A-Za-z0-9_.-]+)")
private val TECHNICAL_IDENTIFIER = Regex("\\b(?:[a-z]+[A-Z][A-Za-z0-9]*|[A-Za-z][A-Za-z0-9]*_[A-Za-z0-9_]+)\\b")
private val TECHNICAL_COMMAND = Regex(
    "\\b(?:git|gradle|gradlew|mvn|npm|pnpm|yarn|cargo|pytest|GET|POST|PUT|PATCH|DELETE)\\b",
    RegexOption.IGNORE_CASE,
)

/** Compiled once: these are called for every memory and every word of a large bank, and a regex built per call was most of the time. */
private val LEXICAL_WHITESPACE = Regex("\\s+")
