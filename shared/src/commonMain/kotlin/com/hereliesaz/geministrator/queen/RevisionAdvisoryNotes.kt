package com.hereliesaz.geministrator.queen

/**
 * One note per thing the revision gate flagged for the keeper in amendments to a run (see ApplicationRuntime.amendRun).
 * Advisory: it asks nothing and blocks nothing. Stable ids (the same finding gives the same note); the finding text is a
 * bounded, control-stripped slot and never part of the queen's own sentence.
 */
internal fun revisionAdvisoryNotes(runId: String, findings: List<String>): List<QueenNote> =
    findings.distinct().map { text ->
        QueenNote(
            id = queenNoteId(runId, "revision", text),
            voice = QueenVoice.RevisionNeedsKeeper,
            args = listOf(queenSlot(text, 160)),
        )
    }
