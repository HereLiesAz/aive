package com.hereliesaz.geministrator.memory

/**
 * The plan for what the memory drain does next (docs/architecture/SCHEDULING.md). Pure: it is given what is waiting and the time and says what
 * goes next, so the order can be read and tested in one place.
 *
 * Rules, in order:
 * 1. The keeper's own banked memories (a `Next` packet) go first, always.
 * 2. Upkeep that has waited longer than [maxDeferralMillis] takes one step ahead of the ordinary backlog, so a steady stream of packets cannot
 *    keep it waiting for ever. (A pass stops between its chunks if a `Next` packet arrives, so this never holds up rule 1 for long.)
 * 3. Otherwise the weightier goes, the combined weight of all the waiting packets against the one upkeep: a packet starts at 1 (small work first) and upkeep at 0, and each gains 1 for every [AGE_STEP_MILLIS] it has
 * 3. Otherwise the weightier goes: a packet starts at 1 (small work first) and upkeep at 0, and each gains 1 for every [AGE_STEP_MILLIS] it has
 *    spent waiting, so a long-waiting upkeep outweighs a fresh packet; a tie goes to the packet.
 *    Work that is expected but not yet queued carries a negative weight (minus a point per [AGE_STEP_MILLIS] until it is ready) on the packets' side.
 * 4. Requests for the same bank are one request: the earliest time stands.
 */
internal object MemoryWorkPlanner {
    const val DEFAULT_MAX_DEFERRAL_MILLIS: Long = 5L * 60 * 1000
    const val AGE_STEP_MILLIS: Long = 60_000L

    sealed interface Choice {
        data class Packet(val bank: String) : Choice
        data class Upkeep(val bank: String) : Choice
        data object Nothing : Choice
    }

    /** One upkeep request: it is for [bank] and has been waiting since [since]. */
    data class UpkeepRequest(val bank: String, val since: Long)

    /** Several requests for one bank merged into one that has waited as long as the oldest. */
    fun merge(requests: List<UpkeepRequest>): List<UpkeepRequest> =
        requests.groupBy { it.bank }.map { (bank, same) -> UpkeepRequest(bank, same.minOf { it.since }) }.sortedBy { it.since }

    fun next(
        packet: Pair<String, MemoryQueueEntry>?,
        upkeep: List<UpkeepRequest>,
        now: Long,
        maxDeferralMillis: Long = DEFAULT_MAX_DEFERRAL_MILLIS,
        /** When every waiting packet was queued (the one in [packet] among them); empty means just [packet]. Their weights are added together. */
        packetsWaitingSince: List<Long> = emptyList(),
        /** Packets expected but not yet queued, each as the milliseconds until it is expected to be ready. Each carries a negative weight. */
        upcomingInMillis: List<Long> = emptyList(),
    ): Choice {
        val due = merge(upkeep)
        val oldest = due.firstOrNull()
        if (packet != null && packet.second.priority == MemoryQueuePriority.Next) return Choice.Packet(packet.first)
        if (oldest != null && now - oldest.since >= maxDeferralMillis) return Choice.Upkeep(oldest.bank)
        if (packet != null && oldest != null) {
            val all = packetsWaitingSince.ifEmpty { listOf(packet.second.createdAtEpochMillis) }
            // Expected-but-unqueued work weighs negative, more so the further off it is, and shrinks to nothing as it nears: it never pushes the
            // waiting work forward, and only a little pulls against it once it is close.
            val packetWeight = all.sumOf { 1.0 + (now - it).coerceAtLeast(0) / AGE_STEP_MILLIS.toDouble() } +
                upcomingInMillis.sumOf { -it.coerceAtLeast(0) / AGE_STEP_MILLIS.toDouble() }
            val packetWeight = 1.0 + (now - packet.second.createdAtEpochMillis).coerceAtLeast(0) / AGE_STEP_MILLIS.toDouble()
            val upkeepWeight = (now - oldest.since).coerceAtLeast(0) / AGE_STEP_MILLIS.toDouble()
            return if (upkeepWeight > packetWeight) Choice.Upkeep(oldest.bank) else Choice.Packet(packet.first)
        }
        if (packet != null) return Choice.Packet(packet.first)
        if (oldest != null) return Choice.Upkeep(oldest.bank)
        return Choice.Nothing
    }
}
