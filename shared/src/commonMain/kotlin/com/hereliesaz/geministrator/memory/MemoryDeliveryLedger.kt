package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.share.RecallCount
import com.russhwolf.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/*
 * What recall actually put in front of a model: one record per delivered memory. It is measurement only. Nothing reads it back into
 * recall: no memory is ranked, gated or hidden by it. No memory text is held, only ids and the words below.
 */

/** Where a delivered memory came from, seen from the run that received it. */
@Serializable
enum class MemoryOrigin {
    /** The run's own bank, an ancestor's, or that of a run that continues it. */
    Lineage,

    /** A bank of the run's project. */
    Project,

    /** A bank of another project of the run's repository. */
    Repository,

    /** Any other bank: outside heredity. */
    Outside,

    /** A conversation attached to no run, so there is no heredity to be inside or outside of. */
    Unscoped,
}

/** How much of a memory was delivered, smallest first. */
@Serializable
enum class MemoryDeliveryLevel { Tag, Phrase, Gist, Summary, Detail }

/**
 * What can be observed of the session taking a delivery up, weakest first. There is no "not used": nothing shows that.
 * [Confirmed]: the provider accepted the message or reported that it rendered the whole prompt. [Followed]: the agent's own
 * later words took up the delivered tag.
 */
@Serializable
enum class MemoryUptake { Unknown, Confirmed, Followed }

/** How the receiving session ended; [Unknown] while it runs and when it never said. */
@Serializable
enum class MemoryDeliveryOutcome { Unknown, Completed, Failed }

@Serializable
data class MemoryDelivery(
    val atEpochMillis: Long,
    /** The run the receiving session belongs to; null for a conversation attached to none. */
    val runId: String?,
    val taskRunId: String?,
    val nodeId: String,
    val origin: MemoryOrigin,
    val level: MemoryDeliveryLevel,
    val uptake: MemoryUptake = MemoryUptake.Unknown,
    val outcome: MemoryDeliveryOutcome = MemoryDeliveryOutcome.Unknown,
)

/**
 * One memory on its way to a model, before it is recorded. [bank] is the bank it was read from outside the reader's lineage (null:
 * the lineage's own); where that bank stands is worked out when it is recorded, once the run is registered. [tag] is set for a
 * tag, so that following it can be seen.
 */
internal data class SuppliedMemory(
    val nodeId: String,
    val bank: String?,
    val level: MemoryDeliveryLevel,
    val tag: String? = null,
)

/** The size of a memory delivered as one recall line: a tag, a key phrase, a summary, or the gist of anything else. */
internal fun deliveryLevelOfLine(kind: MemoryNodeKind): MemoryDeliveryLevel = when (kind) {
    MemoryNodeKind.NounTag, MemoryNodeKind.VerbTag, MemoryNodeKind.Category -> MemoryDeliveryLevel.Tag
    MemoryNodeKind.Phrase -> MemoryDeliveryLevel.Phrase
    MemoryNodeKind.Summary -> MemoryDeliveryLevel.Summary
    else -> MemoryDeliveryLevel.Gist
}

/** The size of what a followed topic brings back at [depth]. */
internal fun deliveryLevelOfDepth(depth: MemoryDepth): MemoryDeliveryLevel = when (depth) {
    MemoryDepth.Gist -> MemoryDeliveryLevel.Gist
    MemoryDepth.Phrases -> MemoryDeliveryLevel.Phrase
    MemoryDepth.Summaries -> MemoryDeliveryLevel.Summary
    MemoryDepth.Detail -> MemoryDeliveryLevel.Detail
}

/** The deliveries of one stretch of [FOLDED_STRETCH_MILLIS] that are alike in everything but the memory and the session, counted. */
@Serializable
private data class FoldedDeliveries(
    /** When the last of them was made. */
    val atEpochMillis: Long,
    val origin: MemoryOrigin,
    val level: MemoryDeliveryLevel,
    val uptake: MemoryUptake,
    val outcome: MemoryDeliveryOutcome,
    val count: Long,
)

/** The counted deliveries, and the first segment that is not counted here. */
@Serializable
private data class FoldedLedger(val nextSegment: Int = 0, val rows: List<FoldedDeliveries> = emptyList())

/** How long a delivery keeps a record of its own; every reader of a window asks for less. */
internal const val DELIVERY_RECORD_MILLIS: Long = 35L * 86_400_000L
private const val FOLDED_STRETCH_MILLIS: Long = 30L * 86_400_000L

/** How many deliveries there have been, by level and origin. */
data class MemoryDeliveryCounts(
    val byLevel: Map<MemoryDeliveryLevel, Map<MemoryOrigin, Long>> = emptyMap(),
    /** Stored segments that could not be read: when not zero, the counts are short. */
    val unreadableSegments: Int = 0,
) {
    val total: Long get() = byLevel.values.sumOf { it.values.sum() }

    fun at(level: MemoryDeliveryLevel, vararg origins: MemoryOrigin): Long = origins.sumOf { byLevel[level]?.get(it) ?: 0L }

    fun of(vararg origins: MemoryOrigin): Long = MemoryDeliveryLevel.entries.sumOf { at(it, *origins) }

    val insideHeredity: Long get() = of(MemoryOrigin.Lineage, MemoryOrigin.Project, MemoryOrigin.Repository)
    val outsideHeredity: Long get() = of(MemoryOrigin.Outside)

    internal fun plus(added: List<MemoryDelivery>): MemoryDeliveryCounts =
        added.fold(this) { counts, delivery -> counts.plus(delivery.level, delivery.origin, 1L) }

    internal fun plus(level: MemoryDeliveryLevel, origin: MemoryOrigin, count: Long): MemoryDeliveryCounts {
        val origins = byLevel[level].orEmpty()
        return copy(byLevel = byLevel + (level to (origins + (origin to (origins[origin] ?: 0L) + count))))
    }
}

/**
 * The delivery records, kept in [Settings] in segments of [segmentSize] so that an append rewrites only the newest one. No delivery stops
 * being counted: a segment whose newest record is older than [DELIVERY_RECORD_MILLIS] is added up into [FoldedLedger], which is what every
 * reader makes of it anyway, so the settings do not grow by a record for each memory ever delivered. A segment that cannot be read is left
 * as it is, counted as unreadable, and never written over.
 */
class MemoryDeliveryLedger(settings: Settings, private val segmentSize: Int = 200) {
    private val store = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()
    private val serializer = ListSerializer(MemoryDelivery.serializer())
    private var loaded = false
    private val mutableCounts = MutableStateFlow(MemoryDeliveryCounts())

    /** Empty until [load] or the first [append]. */
    val counts: StateFlow<MemoryDeliveryCounts> = mutableCounts.asStateFlow()

    /** Null when it is there and cannot be read: then nothing more is folded, so it is not written over. */
    private fun folded(): FoldedLedger? =
        runCatching { store.getStringOrNull(FOLDED)?.let { Json.decodeFromString(FoldedLedger.serializer(), it) } ?: FoldedLedger() }.getOrNull()

    /**
     * Adds up the segments before [end] whose newest record was made before [before]. The sum is written before a segment is let go of; one that
     * is still there when the sum already holds it (the app ended between the two) is not counted twice, see [segment].
     */
    private fun fold(end: Int, before: Long) {
        val start = folded() ?: return
        val rows = LinkedHashMap<FoldedDeliveries, FoldedDeliveries>()
        fun add(row: FoldedDeliveries) {
            val alike = row.copy(atEpochMillis = row.atEpochMillis / FOLDED_STRETCH_MILLIS, count = 0L)
            val held = rows[alike]
            rows[alike] = if (held == null) row else row.copy(atEpochMillis = maxOf(held.atEpochMillis, row.atEpochMillis), count = held.count + row.count)
        }
        start.rows.forEach(::add)
        val done = ArrayList<Int>()
        var next = start.nextSegment
        while (next < end) {
            val records = segment(next)
            if (records != null) {
                if (records.any { it.atEpochMillis >= before }) break
                records.forEach { add(FoldedDeliveries(it.atEpochMillis, it.origin, it.level, it.uptake, it.outcome, 1L)) }
                done += next
            }
            next++
        }
        if (done.isEmpty()) return
        store.putString(FOLDED, Json.encodeToString(FoldedLedger.serializer(), FoldedLedger(next, rows.values.toList())))
        done.forEach { store.remove("$KEY.$it") }
    }

    /** How many segments there are. A lost or unreadable count is found again from the segments themselves, or an append would start over on top of them. */
    private fun segments(): Int = runCatching { store.getStringOrNull("$KEY.segments")?.toIntOrNull() }.getOrNull()
        ?: generateSequence(folded()?.nextSegment ?: 0) { it + 1 }.first { !store.hasKey("$KEY.$it") }

    /** The segment's records, or null when its stored text cannot be read. */
    private fun segment(index: Int): List<MemoryDelivery>? =
        runCatching { store.getStringOrNull("$KEY.$index")?.let { Json.decodeFromString(serializer, it) } }.getOrNull()

    private fun write(index: Int, records: List<MemoryDelivery>) = store.putString("$KEY.$index", Json.encodeToString(serializer, records))

    private fun loadLocked() {
        if (loaded) return
        var total = MemoryDeliveryCounts()
        var unreadable = 0
        val old = folded()
        if (old == null) unreadable++ else old.rows.forEach { total = total.plus(it.level, it.origin, it.count) }
        val first = old?.nextSegment ?: 0
        repeat(segments()) { index ->
            // A segment that was added up is gone; one that could not be is still there.
            if (index < first && !store.hasKey("$KEY.$index")) return@repeat
            val records = segment(index)
            if (records == null) unreadable++ else if (index >= first) total = total.plus(records)
        }
        mutableCounts.value = total.copy(unreadableSegments = unreadable)
        loaded = true
    }

    suspend fun load() = mutex.withLock { loadLocked() }

    /** Records [deliveries] and answers each one's id, for [update]. */
    suspend fun append(deliveries: List<MemoryDelivery>): List<Long> = mutex.withLock {
        if (deliveries.isEmpty()) return@withLock emptyList()
        loadLocked()
        var count = segments()
        var index = count - 1
        var current = if (index >= 0) segment(index) else null
        val ids = ArrayList<Long>(deliveries.size)
        var next = 0
        val at = deliveries.maxOf { it.atEpochMillis }
        while (next < deliveries.size) {
            val open = current
            if (open == null || open.size >= segmentSize) {
                // Every segment there is has been closed.
                fold(end = count, before = at - DELIVERY_RECORD_MILLIS)
                index = count++
                current = emptyList()
                continue
            }
            val added = deliveries.subList(next, minOf(deliveries.size, next + segmentSize - open.size))
            added.indices.forEach { ids += index.toLong() * segmentSize + open.size + it }
            current = open + added
            write(index, open + added)
            next += added.size
        }
        store.putString("$KEY.segments", count.toString())
        mutableCounts.value = mutableCounts.value.plus(deliveries)
        ids
    }

    /** Raises what is known of the records [ids]: uptake only ever rises, and an unknown outcome never replaces a known one. */
    suspend fun update(ids: Collection<Long>, uptake: MemoryUptake = MemoryUptake.Unknown, outcome: MemoryDeliveryOutcome = MemoryDeliveryOutcome.Unknown) =
        mutex.withLock {
            val first = folded()?.nextSegment ?: 0
            ids.groupBy { (it / segmentSize).toInt() }.forEach { (index, inSegment) ->
                if (index < first) return@forEach
                val records = segment(index) ?: return@forEach
                val offsets = inSegment.mapTo(HashSet()) { (it % segmentSize).toInt() }
                val next = records.mapIndexed { offset, record ->
                    if (offset !in offsets) record else record.copy(
                        uptake = maxOf(record.uptake, uptake),
                        outcome = if (outcome == MemoryDeliveryOutcome.Unknown) record.outcome else outcome,
                    )
                }
                if (next != records) write(index, next)
            }
        }

    /** Every delivery that has a record of its own, oldest first. */
    suspend fun all(): List<MemoryDelivery> = mutex.withLock { ((folded()?.nextSegment ?: 0) until segments()).flatMap { segment(it).orEmpty() } }

    /**
     * Aggregate counts of the deliveries made after [sinceExclusive], up to [untilInclusive]; the rows a shared report carries. Those added up
     * together count at the time of the last of them.
     */
    suspend fun recallCounts(sinceExclusive: Long, untilInclusive: Long): List<RecallCount> = mutex.withLock {
        val counts = LinkedHashMap<RecallCount, Long>()
        fun add(row: FoldedDeliveries) {
            if (row.atEpochMillis <= sinceExclusive || row.atEpochMillis > untilInclusive) return
            val alike = RecallCount(row.origin.name.lowercase(), row.level.name.lowercase(), row.uptake.name.lowercase(), row.outcome.name.lowercase(), 0)
            counts[alike] = (counts[alike] ?: 0L) + row.count
        }
        val old = folded()
        old?.rows?.forEach(::add)
        // One segment at a time, so the records are never all in memory to be counted.
        for (index in (old?.nextSegment ?: 0) until segments()) {
            segment(index).orEmpty().forEach { add(FoldedDeliveries(it.atEpochMillis, it.origin, it.level, it.uptake, it.outcome, 1L)) }
        }
        counts.map { (row, n) -> row.copy(count = n) }
    }

    private companion object {
        const val KEY = "aive.memory.deliveries.v1"
        const val FOLDED = "$KEY.folded"
    }
}
