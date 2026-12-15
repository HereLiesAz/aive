package com.hereliesaz.geministrator.memory

/**
 * The plan for what the memory drain does next (docs/architecture/SCHEDULING.md). Pure: it is given what is waiting and the time and says what
 * goes next, so the order can be read and tested in one place.
 *
 * Rules, in order:
 * 1. The keeper's own banked memories (a `Next` packet) go first, always.
 * 2. Upkeep that has waited longer than [maxDeferralMillis] takes one step ahead of the ordinary backlog, so a steady stream of packets cannot
 *    keep it waiting for ever. (A pass stops between its chunks if a `Next` packet arrives, so this never holds up rule 1 for long.)
 * 3. Otherwise any waiting packet goes before any upkeep: small work first, the oldest across banks.
 * 4. Otherwise upkeep, the one that has waited longest. Requests for the same bank are one request: the earliest time stands.
 */
internal object MemoryWorkPlanner {
    const val DEFAULT_MAX_DEFERRAL_MILLIS: Long = 5L * 60 * 1000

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
    ): Choice {
        val due = merge(upkeep)
        val oldest = due.firstOrNull()
        if (packet != null && packet.second.priority == MemoryQueuePriority.Next) return Choice.Packet(packet.first)
        if (oldest != null && now - oldest.since >= maxDeferralMillis) return Choice.Upkeep(oldest.bank)
        if (packet != null) return Choice.Packet(packet.first)
        if (oldest != null) return Choice.Upkeep(oldest.bank)
        return Choice.Nothing
    }
}
