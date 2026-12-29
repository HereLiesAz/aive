package com.hereliesaz.geministrator.memory

/*
 * How the native core reads a text (rust/crates/aive-ffi/src/lexical.rs). Each call is pure. A library that is missing or from another API
 * version throws [com.hereliesaz.geministrator.NativeCoreUnavailable]: there is no fallback.
 */

/** The lemmas, code entities and code actions of [text], each once, in feature order. */
internal expect fun lexicalTermsNatively(text: String): List<String>

/** The strongest decisive lexical feature [left] and [right] share, or null. */
internal expect fun lexicalPairEvidenceNatively(left: String, right: String): MemoryLexicalPairEvidence?

/** What a text names, in its own words. [entities] and [actions] are empty until [MemoryLanguage] is loaded. */
internal data class MemoryTextNames(
    val entities: List<String> = emptyList(),
    val actions: List<String> = emptyList(),
    /** Symbols, paths and links. */
    val codeSymbols: List<String> = emptyList(),
    /** What the text's commands and calls do, as plain verbs. */
    val codeActions: List<String> = emptyList(),
)

internal expect fun textNamesNatively(text: String): MemoryTextNames

/** The one-word synonyms of [verb]'s most frequent sense, for a query. Empty until [MemoryLanguage] is loaded. */
internal expect fun verbSynonymsNatively(verb: String): List<String>

/** Hands the native core the part-of-speech tagger's weights, after [loadNativeWordNet]. */
internal expect fun loadNativePosTagger(gz: ByteArray)

/** [texts] in the built-in embedder's space of [dimension]: with WordNet concepts (the WordNet is loaded), or without. */
internal expect fun embedBuiltInNatively(texts: List<String>, dimension: Int, wordNetConcepts: Boolean): List<FloatArray>
