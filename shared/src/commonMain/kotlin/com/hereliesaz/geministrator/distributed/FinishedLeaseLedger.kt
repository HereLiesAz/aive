package com.hereliesaz.geministrator.distributed

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.russhwolf.settings.Settings
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * How long after its origin stamped it a lease offer is still taken: the relay drops an unfinished lease after 24 hours, plus an hour
 * of clock difference between devices. An older offer is a replay.
 */
internal const val MAX_LEASE_OFFER_AGE_MILLIS: Long = 25L * 60L * 60L * 1_000L

/**
 * The leases this device has run and reported. A relay can send a sealed lease again, signature and routing intact; this is what stops
 * the work (and its side effects) happening twice. A lease cut off before its result was sent is not recorded, so a requeue can run it.
 */
interface FinishedLeaseLedger {
    fun isFinished(leaseId: String): Boolean

    /** [submittedAtEpochMillis] is the sealed envelope's: once it is too old to be offered, the record is dropped. */
    fun recordFinished(leaseId: String, submittedAtEpochMillis: Long, nowEpochMillis: Long)
}

class InMemoryFinishedLeaseLedger : FinishedLeaseLedger {
    private var finished: Map<String, Long> = emptyMap()

    override fun isFinished(leaseId: String): Boolean = leaseId in finished

    override fun recordFinished(leaseId: String, submittedAtEpochMillis: Long, nowEpochMillis: Long) {
        finished = stillOfferable(finished, nowEpochMillis) + (leaseId to submittedAtEpochMillis)
    }
}

/** [InMemoryFinishedLeaseLedger] kept across restarts. */
class SettingsFinishedLeaseLedger(settings: Settings = Settings()) : FinishedLeaseLedger {
    // One value can outgrow what a desktop preference holds.
    private val settings: Settings = ChunkedStringSettings(settings, setOf(STORAGE_KEY))
    private val serializer = MapSerializer(String.serializer(), Long.serializer())

    private fun read(): Map<String, Long> =
        settings.getStringOrNull(STORAGE_KEY)?.let { runCatching { Json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    override fun isFinished(leaseId: String): Boolean = leaseId in read()

    override fun recordFinished(leaseId: String, submittedAtEpochMillis: Long, nowEpochMillis: Long) {
        val kept = stillOfferable(read(), nowEpochMillis) + (leaseId to submittedAtEpochMillis)
        settings.putString(STORAGE_KEY, Json.encodeToString(serializer, kept))
    }

    companion object {
        const val STORAGE_KEY: String = "aive.distributed-compute.finished-leases.v1"
    }
}

private fun stillOfferable(finished: Map<String, Long>, nowEpochMillis: Long): Map<String, Long> =
    finished.filterValues { nowEpochMillis - it <= MAX_LEASE_OFFER_AGE_MILLIS }
