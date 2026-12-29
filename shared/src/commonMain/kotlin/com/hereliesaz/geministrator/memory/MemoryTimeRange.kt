package com.hereliesaz.geministrator.memory

/** Metadata of a memory consolidation made: earliest time (epoch millis) over every contributing source. */
const val MEMORY_TIME_FROM: String = "timeFrom"

/** Metadata of a memory consolidation made: latest time (epoch millis) over every contributing source. */
const val MEMORY_TIME_TO: String = "timeTo"

/** Metadata of a memory consolidation made: how many times it happened in its range — the distinct source episodes it was made from. */
const val MEMORY_OCCURRENCES: String = "occurrences"

/**
 * Time on a memory: its earliest source episode's time, else its record time. A memory consolidation made carries a time range instead,
 * `[earliest, latest]` over every memory it was made from. A date a text mentions is not when it was said, so it is not read.
 */
internal object MemoryTimeRange {
    fun of(snapshot: MemorySnapshot, node: MemoryNode): LongRange {
        val from = node.metadata[MEMORY_TIME_FROM]?.toLongOrNull()
        val to = node.metadata[MEMORY_TIME_TO]?.toLongOrNull()
        if (from != null && to != null) return from..to
        val exact = exactTime(snapshot, node)
        return exact..exact
    }

    fun exactTime(snapshot: MemorySnapshot, node: MemoryNode): Long {
        val episodes = snapshot.episodes.associateBy { it.id }
        return node.sourceEpisodeIds.mapNotNull { episodes[it]?.createdAtEpochMillis }.minOrNull() ?: node.createdAtEpochMillis
    }

    /** `~N times, yyyy-mm-dd – yyyy-mm-dd` (or one date) for a memory consolidation made; null for any other. */
    fun label(node: MemoryNode): String? {
        val from = node.metadata[MEMORY_TIME_FROM]?.toLongOrNull() ?: return null
        val to = node.metadata[MEMORY_TIME_TO]?.toLongOrNull() ?: return null
        val a = isoDate(from)
        val b = isoDate(to)
        val range = if (a == b) a else "$a – $b"
        val times = node.metadata[MEMORY_OCCURRENCES]?.toIntOrNull()
        return if (times != null) "~$times ${if (times == 1) "time" else "times"}, $range" else range
    }

    fun isoDate(epochMillis: Long): String {
        val (y, m, d) = civilFromDays(epochMillis.floorDiv(DAY_MILLIS))
        return "${y.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
    }

    // Howard Hinnant's civil_from_days (proleptic Gregorian).
    private fun civilFromDays(days: Long): Triple<Int, Int, Int> {
        val z = days + 719468
        val era = z.floorDiv(146097L)
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
        val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
        val y = (yoe + era * 400 + if (m <= 2) 1 else 0).toInt()
        return Triple(y, m, d)
    }

    private const val DAY_MILLIS = 86_400_000L
}
