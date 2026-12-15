package com.hereliesaz.geministrator.workflow

/** One row of a note's thread, ready for a screen to draw: who, to whom, what kind of note, and how far it got. No wording is chosen here. */
internal data class CognitiveThreadRow(
    val noteId: String,
    val fromRole: String,
    val toRole: String,
    val intent: PeerIntent,
    val text: String,
    val sentAt: Long,
    /** The note this one answers; null for the first note of the thread. */
    val replyTo: String?,
    /** How many answers deep the note sits; the first note is 0. */
    val depth: Int,
    val outcome: CognitiveOutcome,
    val acknowledgedAt: Long?,
)

/** How far a note got, from observed events only: nothing is said about whether it was read well or agreed with. */
internal enum class CognitiveOutcome { Sent, Rejected, Uncertain }

/** Folds the events of one thread (see [CognitiveEventLedger.thread]) into rows, in the order the notes were first seen. */
internal fun cognitiveThreadRows(events: List<CognitiveEvent>): List<CognitiveThreadRow> {
    val byNote = LinkedHashMap<String, MutableList<CognitiveEvent>>()
    for (event in events) byNote.getOrPut(event.noteId) { mutableListOf() }.add(event)
    val parents = byNote.mapValues { (_, list) -> list.firstNotNullOfOrNull { it.replyTo } }
    fun depthOf(id: String): Int {
        var depth = 0
        var current = parents[id]
        val seen = mutableSetOf(id)
        while (current != null && current in byNote && seen.add(current)) { depth++; current = parents[current] }
        return depth
    }
    return byNote.map { (id, list) ->
        val delivery = list.firstOrNull { it.kind != CognitiveEventKind.NoteAcknowledged } ?: list.first()
        CognitiveThreadRow(
            noteId = id, fromRole = delivery.fromRole, toRole = delivery.toRole, intent = delivery.intent, text = delivery.text,
            sentAt = delivery.at, replyTo = parents[id], depth = depthOf(id),
            outcome = when (delivery.kind) {
                CognitiveEventKind.NoteRejected -> CognitiveOutcome.Rejected
                CognitiveEventKind.NoteUncertain -> CognitiveOutcome.Uncertain
                else -> CognitiveOutcome.Sent
            },
            acknowledgedAt = list.firstOrNull { it.kind == CognitiveEventKind.NoteAcknowledged }?.at,
        )
    }
}
