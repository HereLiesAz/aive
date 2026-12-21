package com.hereliesaz.geministrator.memory

/**
 * Strongest shared lexical/structural signal between two texts (Rust's `strongest_pair_evidence`, [lexicalPairEvidenceNatively]).
 *
 * This is used to keep Specialist 08 focused on semantic residue. A pair already explained by a
 * sufficiently strong *decisive* lexical feature does not need an embedding comparison merely to
 * rediscover the same relationship. Generic shared verbs/actions and short acronym-like code hints
 * remain useful association evidence, but deliberately do not suppress embeddings by themselves.
 */
data class MemoryLexicalPairEvidence(
    /** The feature kind's name (`CodeEntity`, `NounSense`, `SubjectVerbObject`, ...). */
    val kind: String,
    val value: String,
    val weight: Float,
)

internal const val PHRASE_SENTENCE = "sourceSentence"
internal const val TAG_LIST_SEPARATOR = " | "
