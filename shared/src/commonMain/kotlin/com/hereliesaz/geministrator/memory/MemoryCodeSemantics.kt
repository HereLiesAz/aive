package com.hereliesaz.geministrator.memory

/**
 * Cheap deterministic candidates for the noun/verb micro-agents.
 *
 * These hints are not authoritative classifications. They reduce the amount of syntax discovery
 * a small on-device model has to do so it can spend its bounded context on semantic decisions.
 * The same source token may legitimately appear as both an entity and an action signal.
 */
data class MemoryCodeSemanticHints(
    val nounCandidates: List<String> = emptyList(),
    val verbCandidates: List<String> = emptyList(),
)

internal fun MemoryWorkPacket.withCodeSemanticHints(role: MemoryMicroAgentRole): MemoryWorkPacket {
    if (role != MemoryMicroAgentRole.NounTagger && role != MemoryMicroAgentRole.VerbTagger) return this
    return copy(
        items = items.map(MemoryWorkItem::withCodeSemanticHints),
        neighborhood = neighborhood.map(MemoryWorkItem::withCodeSemanticHints),
    )
}

private fun MemoryWorkItem.withCodeSemanticHints(): MemoryWorkItem {
    val hints = extractCodeSemanticHints(text)
    if (hints.nounCandidates.isEmpty() && hints.verbCandidates.isEmpty()) return this
    return copy(
        metadata = metadata + buildMap {
            if (hints.nounCandidates.isNotEmpty()) {
                put(CODE_NOUN_HINTS, hints.nounCandidates.joinToString(HINT_SEPARATOR))
            }
            if (hints.verbCandidates.isNotEmpty()) {
                put(CODE_VERB_HINTS, hints.verbCandidates.joinToString(HINT_SEPARATOR))
            }
        },
    )
}

/** The symbols, paths and links [text] names, and what its commands and calls do. */
internal fun extractCodeSemanticHints(text: String): MemoryCodeSemanticHints {
    if (text.isBlank()) return MemoryCodeSemanticHints()
    val names = textNamesNatively(text)
    return MemoryCodeSemanticHints(nounCandidates = names.codeSymbols, verbCandidates = names.codeActions)
}

internal const val CODE_NOUN_HINTS: String = "codeNounHints"
internal const val CODE_VERB_HINTS: String = "codeVerbHints"
internal const val HINT_SEPARATOR: String = "\u001f"
