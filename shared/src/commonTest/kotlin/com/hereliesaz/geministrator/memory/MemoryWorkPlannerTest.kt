package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals

class MemoryWorkPlannerTest {
    private val minute = 60_000L

    private fun packet(bank: String, priority: MemoryQueuePriority = MemoryQueuePriority.Normal) = bank to MemoryQueueEntry(
        id = MemoryQueueId("q-$bank"), sequence = 1L, episodeId = MemoryEpisodeId("e-$bank"), priority = priority, createdAtEpochMillis = 1L,
    )

    private fun up(bank: String, since: Long) = MemoryWorkPlanner.UpkeepRequest(bank, since)

    @Test
    fun aWaitingPacketGoesBeforeUpkeep() {
        assertEquals(MemoryWorkPlanner.Choice.Packet("a"), MemoryWorkPlanner.next(packet("a"), listOf(up("b", 0L)), now = minute))
    }

    @Test
    fun withNoPacketUpkeepGoesTheOldestFirst() {
        assertEquals(MemoryWorkPlanner.Choice.Upkeep("b"), MemoryWorkPlanner.next(null, listOf(up("a", 5L), up("b", 2L)), now = 10L))
    }

    @Test
    fun theKeepersOwnPacketBeatsEvenUpkeepThatHasWaitedTooLong() {
        val choice = MemoryWorkPlanner.next(packet("a", MemoryQueuePriority.Next), listOf(up("b", 0L)), now = 99 * minute)
        assertEquals(MemoryWorkPlanner.Choice.Packet("a"), choice)
    }

    @Test
    fun upkeepThatHasWaitedTooLongGoesAheadOfAnOrdinaryBacklog() {
        val choice = MemoryWorkPlanner.next(packet("a"), listOf(up("b", 0L)), now = 6 * minute)
        assertEquals(MemoryWorkPlanner.Choice.Upkeep("b"), choice)
    }

    @Test
    fun severalRequestsForOneBankAreOneWithTheEarliestTime() {
        val merged = MemoryWorkPlanner.merge(listOf(up("a", 9L), up("b", 4L), up("a", 3L)))
        assertEquals(listOf(up("a", 3L), up("b", 4L)), merged)
    }

    @Test
    fun nothingWaitingIsNothing() {
        assertEquals(MemoryWorkPlanner.Choice.Nothing, MemoryWorkPlanner.next(null, emptyList(), now = 1L))
    }

    @Test
    fun upkeepThatHasWaitedFarLongerThanAPacketOutweighsIt() {
        val minute = 60_000L
        val fresh = "a" to packet("a").second.copy(createdAtEpochMillis = 4 * minute)
        val choice = MemoryWorkPlanner.next(fresh, listOf(up("b", 0L)), now = 4 * minute) // upkeep 4, packet 1; under the 5-minute cap
        assertEquals(MemoryWorkPlanner.Choice.Upkeep("b"), choice)
    }

    @Test
    fun theCombinedWeightOfManySmallPacketsIsComparedToTheOneLargeTask() {
        val minute = 60_000L
        val first = "a" to packet("a").second.copy(createdAtEpochMillis = 4 * minute)
        val many = List(5) { 4 * minute }
        // upkeep 4; one packet 1, five packets 5: the small tasks together are heavier and go first
        assertEquals(MemoryWorkPlanner.Choice.Packet("a"), MemoryWorkPlanner.next(first, listOf(up("b", 0L)), now = 4 * minute, packetsWaitingSince = many))
    }

    @Test
    fun expectedButUnqueuedWorkWeighsNegativeAndShrinksAsItNears() {
        val minute = 60_000L
        val first = "a" to packet("a").second.copy(createdAtEpochMillis = 4 * minute)
        val many = List(3) { 4 * minute } // packets 3 against upkeep 4 at now = 4 minutes: upkeep wins
        assertEquals(MemoryWorkPlanner.Choice.Upkeep("b"), MemoryWorkPlanner.next(first, listOf(up("b", 0L)), now = 4 * minute, packetsWaitingSince = many))
        // an upcoming packet far off only drags the packets' side down further
        assertEquals(
            MemoryWorkPlanner.Choice.Upkeep("b"),
            MemoryWorkPlanner.next(first, listOf(up("b", 0L)), now = 4 * minute, packetsWaitingSince = List(4) { 4 * minute }, upcomingInMillis = listOf(10 * minute)),
        )
        // the same packets without it tie the upkeep, and a tie goes to the packets
        assertEquals(
            MemoryWorkPlanner.Choice.Packet("a"),
            MemoryWorkPlanner.next(first, listOf(up("b", 0L)), now = 4 * minute, packetsWaitingSince = List(4) { 4 * minute }),
        )
    }
}
