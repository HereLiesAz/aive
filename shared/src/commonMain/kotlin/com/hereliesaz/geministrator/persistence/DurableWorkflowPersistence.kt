package com.hereliesaz.geministrator.persistence

import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * A [WorkflowPersistence] that keeps the user's workflow state on the device: whole-store export
 * and import, .ive project files, data deletion and corruption recovery. Implemented by the SQL
 * store (Android, desktop) and the Settings store (web).
 */
interface DurableWorkflowPersistence : WorkflowPersistence {
    /** The last unreadable-data failure, until [recoverFromCorruption] clears it. */
    val lastCorruptionError: Throwable?

    suspend fun exportJson(): String
    suspend fun importJson(encoded: String)
    suspend fun exportProjectFile(projectId: ProjectId, savedAtEpochMillis: Long): String

    /** Brings a `.ive` file in and returns its project: the whole file, or the parts in [choice] ([additionsBeside]). */
    suspend fun importProjectFile(encoded: String, choice: ProjectFileChoice? = null): Project
    suspend fun clearWorkflowData()

    /**
     * Every stored record as raw text, readable or not, in one JSON file ([damagedDataFile]), so the keeper can keep the data before
     * [recoverFromCorruption] clears it. Changes nothing. Null when nothing at all could be read.
     */
    suspend fun exportDamaged(): String?

    /** Discards unreadable workflow state. Returns whether there was any to discard. */
    suspend fun recoverFromCorruption(): Boolean

    /** What the last [recoverFromCorruption] kept aside before it cleared, and where; null when it kept nothing. */
    val lastRecoveryNote: String? get() = null
}

/** The file [DurableWorkflowPersistence.exportDamaged] makes: each record's kind and raw text, and the kinds that could not be read. */
internal fun damagedDataFile(records: List<Pair<String, String>>, unreadable: List<String>): String? {
    if (records.isEmpty()) return null
    return buildJsonObject {
        put("format", "aive-damaged-data")
        put("version", 1)
        putJsonArray("records") {
            records.forEach { (kind, text) -> addJsonObject { put("kind", kind); put("text", text) } }
        }
        putJsonArray("unreadable") { unreadable.forEach { add(it) } }
    }.toString()
}
