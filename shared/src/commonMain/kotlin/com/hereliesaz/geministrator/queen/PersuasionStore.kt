package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** One participant's own report that an argument changed its mind in a dispute. Never a judgement of the argument or of the participant. */
@Serializable
data class PersuasionReport(val caseKey: String, val partyId: String, val argument: String, val round: Int)

/**
 * What participants said persuaded them, after a revision they first objected to, kept bounded and redacted beside the dispute record.
 * Only the participant's own words count: nothing is inferred from a reply that changed from disagree to agree without a report, and
 * nothing here scores, ranks or qualifies an argument. Erased with the other collective records.
 */
internal class PersuasionStore(settings: Settings) {
    private val store = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()
    private val serializer = ListSerializer(PersuasionReport.serializer())

    private fun read(): List<PersuasionReport> =
        store.getStringOrNull(KEY)?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    suspend fun record(report: PersuasionReport) = mutex.withLock {
        val clean = report.copy(
            caseKey = report.caseKey.take(128), partyId = report.partyId.take(128),
            argument = ControlRedaction.scrub(report.argument).trim().take(TEXT),
        )
        if (clean.argument.isEmpty()) return@withLock
        store.putString(KEY, Json.encodeToString(serializer, (read() + clean).takeLast(MAX)))
    }

    /** Oldest first; [caseKey] narrows to one dispute. */
    suspend fun reports(caseKey: String? = null): List<PersuasionReport> = mutex.withLock {
        read().filter { caseKey == null || it.caseKey == caseKey }
    }

    suspend fun clear() = mutex.withLock { store.remove(KEY) }

    private companion object {
        const val KEY = "aive.collective.persuasion.v1"
        const val MAX = 128
        const val TEXT = 300
    }
}
