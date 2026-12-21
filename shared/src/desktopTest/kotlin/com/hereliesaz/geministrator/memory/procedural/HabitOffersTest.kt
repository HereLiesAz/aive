package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.rustMemoryStore
import com.hereliesaz.geministrator.memory.rustMemoryBanks
import com.hereliesaz.geministrator.memory.MemoryBanks
import com.hereliesaz.geministrator.memory.MemoryEngineProvider
import com.hereliesaz.geministrator.memory.MemoryLayerController
import com.hereliesaz.geministrator.memory.MemoryLayerSettingsStore
import com.hereliesaz.geministrator.memory.MemoryLineage
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HabitOffersTest {
    private val day = 86_400_000L

    private fun habit(
        operation: String,
        uses: Int = 5,
        failed: Int = 1,
        verified: Int = 3,
        rejected: Int = 0,
        recentFailed: Int = 1,
        lastUsed: Long = 10 * day,
        slots: List<HabitSlot> = emptyList(),
    ) = FormedHabit(
        executorKind = "GitHubAction",
        operation = operation,
        uses = uses,
        completedUses = uses - failed,
        failedUses = failed,
        verifiedUses = verified,
        rejectedUses = rejected,
        slots = slots,
        firstUsedAtEpochMillis = 0L,
        lastUsedAtEpochMillis = lastUsed,
        strength = if (uses >= 3) HabitStrength.Low else HabitStrength.Forming,
        recentUses = minOf(uses, 3),
        recentFailedUses = recentFailed,
    )

    @Test
    fun aHabitIsOfferedOnlyWhenTheTaskNamesItsOperationAndItHasBeenUsedThreeTimes() {
        val ci = habit("github-action:ci.yml")
        val release = habit("github-action:release.yml")
        val forming = habit("deployment:staging", uses = 2)
        val offers = HabitOffers.select(listOf(ci, release, forming), "Run CI on the main branch and staging")
        assertEquals(listOf("github-action:ci.yml"), offers.map { it.habit.operation })
        assertEquals(listOf("ci"), offers.single().matchedCues)
        // Generic words and slot values never match on their own.
        assertTrue(HabitOffers.select(listOf(ci), "Use the github action workflow on main").isEmpty())
    }

    @Test
    fun theBestMatchesComeFirstAndOnlyAFewAreOffered() {
        val habits = listOf(
            habit("repository:merge", uses = 9),
            habit("repository:rebase", uses = 4),
            habit("repository:squash", uses = 6),
            habit("repository:merge-queue", uses = 3),
        )
        val offers = HabitOffers.select(habits, "merge the queue then rebase and squash")
        assertEquals(HabitOffers.MAX_OFFERS, offers.size)
        // merge-queue matches two words, so it leads; the rest follow by use.
        assertEquals("repository:merge-queue", offers.first().habit.operation)
        assertEquals(listOf("repository:merge-queue", "repository:merge", "repository:squash"), offers.map { it.habit.operation })
    }

    @Test
    fun theControllerOffersHabitsOnlyWhileCaptureIsOn() = runBlocking {
        val lineage = MemoryLineage()
        val procedures = ProcedureBankCatalog(lineage)
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(
                mapOf("w1" to rustMemoryStore(), "w2" to rustMemoryStore(), "w3" to rustMemoryStore()),
            ),
            procedureCatalog = procedures,
            lineage = lineage,
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 20 * day },
        )
        assertNull(controller.habitOfferText("w3", "run ci"))


        controller.drainHeld = true
        listOf("w1", "w2", "w3").forEachIndexed { index, run ->
            controller.procedureTraceSink.record(
                ProcedureTrace(
                    workflowId = run,
                    projectId = "project",
                    taskRunId = "tr-$run",
                    taskDefinitionId = "build",
                    attempt = 1,
                    phase = ProcedureTracePhase.Reconcile,
                    executorKind = "GitHubAction",
                    outcome = ProcedureTraceOutcome.Completed,
                    recordedAtEpochMillis = 10 * day + index,
                    operation = "github-action:ci.yml",
                ),
            )
        }
        val text = assertNotNull(controller.habitOfferText("w3", "please run CI again"))
        assertTrue("github-action:ci.yml: used 3 times" in text)
        assertNull(controller.habitOfferText("w3", "write the release notes"))
    }

    @Test
    fun theKeeperCanFlagAHabitAtAnyTimeAndItShowsAmongItsFlags() = runBlocking {
        val lineage = MemoryLineage()
        val controller = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("w1" to rustMemoryStore(), "w2" to rustMemoryStore(), "w3" to rustMemoryStore())),
            procedureCatalog = ProcedureBankCatalog(lineage),
            lineage = lineage,
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 20 * day },
        )
        val operation = "github-action:ci.yml"
        assertFalse(controller.flagHabit("w3", operation, "It needs a clean tree."))


        controller.drainHeld = true
        listOf("w1", "w2", "w3").forEachIndexed { index, run ->
            controller.procedureTraceSink.record(
                ProcedureTrace(
                    workflowId = run, projectId = "project", taskRunId = "tr-$run", taskDefinitionId = "build", attempt = 1,
                    phase = ProcedureTracePhase.Reconcile, executorKind = "GitHubAction",
                    outcome = ProcedureTraceOutcome.Completed, recordedAtEpochMillis = 10 * day + index, operation = operation,
                ),
            )
        }
        assertTrue(controller.flagHabit("w3", operation, "It needs a clean tree."))
        assertTrue(controller.flagHabit("w1", operation, "It also ignores the cache."))
        assertFalse(controller.flagHabit("w3", "not an operation", "x"))
        assertFalse(controller.flagHabit("w3", operation, "   "))

        val habit = controller.formedHabits("w3").single()
        assertEquals(3, habit.uses)
        assertEquals(2, habit.flags.keeper)
        val text = assertNotNull(controller.habitOfferText("w3", "please run CI again"))
        assertTrue("It needs a clean tree." in text)
        assertTrue("2 by the user" in text)
    }
}
