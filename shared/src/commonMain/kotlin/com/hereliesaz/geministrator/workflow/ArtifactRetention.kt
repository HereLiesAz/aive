package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactRef

/** Artifact metadata key marking an output a later attempt produced that did not pass; it sits beside the output that did. */
const val ARTIFACT_NOT_PASSED_METADATA: String = "notPassed"

/**
 * Merges what a task has with what it just produced. An incoming artifact replaces one with the same id, except when the attempt that
 * produced it did not pass ([attemptPassed] false) and the task had passed before ([hadPassed]): then the output that passed is
 * kept as it was, and the new one is stored beside it under `<id>#not-passed`, marked [ARTIFACT_NOT_PASSED_METADATA]. A later round
 * that fails must not overwrite the last output that passed its checks (a correct program was once rewritten by a manager's
 * invented objection); the failure stays visible.
 */
internal fun mergeArtifactsKeepingPassed(
    existing: List<ArtifactRef>, incoming: List<ArtifactRef>, hadPassed: Boolean, attemptPassed: Boolean,
): List<ArtifactRef> {
    if (incoming.isEmpty()) return existing
    val merged = LinkedHashMap<ArtifactId, ArtifactRef>(existing.size + incoming.size)
    existing.forEach { merged[it.id] = it }
    for (artifact in incoming) {
        val held = merged[artifact.id]
        val replacesPassed = hadPassed && !attemptPassed && held != null && held.metadata[ARTIFACT_NOT_PASSED_METADATA] == null &&
            (held.textContent != artifact.textContent || held.uri != artifact.uri)
        if (replacesPassed) {
            val beside = ArtifactId(artifact.id.value + "#not-passed")
            merged[beside] = artifact.copy(id = beside, metadata = artifact.metadata + (ARTIFACT_NOT_PASSED_METADATA to "true"))
        } else {
            merged[artifact.id] = artifact
        }
    }
    return merged.values.toList()
}
