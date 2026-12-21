package com.hereliesaz.geministrator.memory

/*
 * The rule-based lexicon's text helpers across the boundary (rust/crates/aive-ffi/src/lexical.rs; docs/RUST-MEMORY-SWITCHOVER.md). Each call is
 * pure. The Kotlin analyzer (`MemoryLexicon`, `RuleBasedMemoryLexicon`, `MemoryLexicalAnalyzer`) and the Kotlin tag helpers are removed; the Java
 * goldens `jvm_lexical_features_parity.rs` and the clerks' goldens keep them frozen. A library that is missing or from another API version throws
 * [com.hereliesaz.geministrator.NativeCoreUnavailable]: there is no fallback.
 */

/** `memoryLexicalTerms`: the lemmas, code entities and code actions of [text], each once, in feature order. */
internal expect fun lexicalTermsNatively(text: String): List<String>

/** The strongest decisive lexical feature [left] and [right] share, or null. */
internal expect fun lexicalPairEvidenceNatively(left: String, right: String): MemoryLexicalPairEvidence?

internal expect fun nounTagsNatively(text: String, maxKeyphrases: Int): List<String>

internal expect fun verbTagsNatively(text: String): List<String>

internal expect fun keyphrasesNatively(text: String, max: Int): List<String>

internal expect fun keyphraseImportanceNatively(text: String, sections: List<Int>, sectionCount: Int): Double
