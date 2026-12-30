package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

@Serializable
private data class RevisionAdvisoryAsk(val runId: String, val findings: List<String>)

/**
 * One note per thing the revision gate flagged for the keeper in amendments to a run (see ApplicationRuntime.amendRun).
 * Advisory: it asks nothing and blocks nothing. Stable ids (the same finding gives the same note); the finding text is a
 * bounded, control-stripped slot and never part of the queen's own sentence.
 */
internal fun revisionAdvisoryNotes(runId: String, findings: List<String>): List<QueenNote> {
    if (findings.isEmpty()) return emptyList()
    return askQueenRules<RevisionAdvisoryAsk, List<LifecycleNote>>("lifecycle.revisionNotes", RevisionAdvisoryAsk(runId, findings))
        .map { it.note() }
}
