package com.hereliesaz.geministrator.memory.procedural

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProcedureLifecycleTest {
    private val criteria = listOf("Keep it under 40 words")
    private val tail = "- all checks passed and the team approved the rollout plan for this release."

    private fun run(i: Int, name: String, output: String = "Status update for $name $tail") = ReplaySourceRun(
        workflowRunId = "w$i", taskRunId = "t$i", attempt = 1, roleId = "writer",
        inputs = ReplayInputs("Write the status update for $name", criteria),
        artifactKind = "Research", output = output, promptTokens = 100, outputTokens = 40, atEpochMillis = i.toLong(),
    )

    private fun learned(): HabitReplayLedger {
        var stored: String? = null
        val l = HabitReplayLedger({ stored }, { stored = it })
        listOf("Falcon v1.4.2", "Osprey v2.0.1", "Heron v0.9.7").forEachIndexed { i, n -> l.recordSource(run(i, n)) }
        return l
    }

    private fun habit(l: HabitReplayLedger) = l.state.value.habits.single()

    /**
     * Feeds the ledger enough runs with a different constant text that the older ones fall out of the
     * class window (MAX_PER_CLASS) and the template regenerates to a new digest.
     */
    private fun regenerate(l: HabitReplayLedger) {
        val before = habit(l).template.digest
        val names = listOf("Kestrel v3.1.0", "Merlin v4.0.0", "Swift v5.0.0", "Hobby v6.0.0", "Kite v7.0.0", "Eagle v8.0.0", "Harrier v9.0.0", "Buzzard v1.1.0")
        names.forEachIndexed { i, n ->
            l.recordSource(run(10 + i, n, "Status update for $n - shipped, and the rollout is fully complete and verified by the whole team today."))
        }
        assertNotEquals(before, habit(l).template.digest)
    }

    private fun assertNotEquals(a: Any?, b: Any?) = assertTrue(a != b)

    @Test
    fun aRegeneratedTemplateKeepsTheOldVersionInsteadOfOverwritingIt() {
        val l = learned()
        val v1 = habit(l).template
        regenerate(l)
        val h = habit(l)
        assertTrue(h.version >= 2)
        assertEquals(v1, h.history.first { it.version == 1 }.template)
    }

    @Test
    fun rollbackRestoresAnOldTemplateAsANewVersion() {
        val l = learned()
        val v1 = habit(l).template
        regenerate(l)
        val versionBefore = habit(l).version
        assertTrue(l.rollback(habit(l).id, 1, 99))
        val h = habit(l)
        assertEquals(v1, h.template)
        assertEquals(versionBefore + 1, h.version)
        assertTrue(h.history.any { it.cause == ReplayVersionCause.RolledBack })
        assertFalse(l.rollback(h.id, 1000, 100))
    }

    @Test
    fun aDeclineRestartsTheCountAndNeverDisqualifiesForGood() {
        val l = learned()
        val id = habit(l).id
        val planner = HabitReplayPlanner(l)
        val q = ReplayQuery("writer", ReplayInputs("Write the status update for Heron2 v3.0.0", criteria), emptySet(), false)
        assertTrue(planner.decide(q) is ReplayDecision.Replay)
        l.decline(id, "turned back", 50)
        // Declined: the three accepted runs from before do not count any more.
        val d = planner.decide(q)
        assertTrue(d is ReplayDecision.NotApplicable && "0 of 3" in d.reason)
        assertEquals(ReplayStatus.Active, habit(l).status)
        assertEquals(1, habit(l).declines)
        // Two accepted runs after the decline are not enough; the third makes it replay again.
        l.recordSource(run(60, "Kestrel v3.0.0"))
        l.recordSource(run(61, "Merlin v3.0.1"))
        assertTrue(planner.decide(q) is ReplayDecision.NotApplicable)
        l.recordSource(run(62, "Swift v3.0.2"))
        assertTrue(planner.decide(q) is ReplayDecision.Replay)
        // Nothing was erased: every source and the decline itself are still there.
        assertEquals(6, l.state.value.sources.size)
        assertEquals(1, habit(l).declines)
    }

    @Test
    fun onlyTheKeeperSwitchesATextHabitOffAndOn() {
        val l = learned()
        val id = habit(l).id
        val planner = HabitReplayPlanner(l)
        val q = ReplayQuery("writer", ReplayInputs("Write the status update for Heron2 v3.0.0", criteria), emptySet(), false)
        l.revoke(id)
        assertTrue(planner.decide(q) is ReplayDecision.NotApplicable)
        l.recordSource(run(70, "Kestrel v3.0.0"))
        assertEquals(ReplayStatus.Revoked, habit(l).status)
        l.reinstate(id)
        assertTrue(planner.decide(q) is ReplayDecision.Replay)
    }

    @Test
    fun aLedgerWrittenWithRungsAndALadderLogStillLoads() {
        val l = learned()
        val withOldFields = Json.encodeToString(ReplayLedgerState.serializer(), l.state.value)
            .replace("\"template\":", "\"rung\":\"Habit\",\"approvedDigest\":\"x\",\"ladderLog\":[{\"atEpochMillis\":1,\"from\":\"Procedure\",\"to\":\"Habit\",\"reason\":\"keeper promotion\"}],\"template\":")
        val reloaded = HabitReplayLedger({ withOldFields }, {})
        assertEquals(1, reloaded.state.value.habits.size)
        assertEquals(3, reloaded.state.value.sources.size)
    }

    @Test
    fun aLegacyQuarantinedHabitLoadsAsADeclineAndNeedsNewRuns() {
        val l = learned()
        val legacy = Json { encodeDefaults = true }.encodeToString(ReplayLedgerState.serializer(), l.state.value).replace("\"status\":\"Active\"", "\"status\":\"Quarantined\"")
        val reloaded = HabitReplayLedger({ legacy }, {})
        assertEquals(ReplayStatus.Active, reloaded.state.value.habits.single().status)
        assertNotNull(reloaded.state.value.habits.single().lastDeclineAtEpochMillis)
        val q = ReplayQuery("writer", ReplayInputs("Write the status update for Heron2 v3.0.0", criteria), emptySet(), false)
        assertTrue(HabitReplayPlanner(reloaded).decide(q) is ReplayDecision.NotApplicable)
    }

    @Test
    fun noCapDropsASourceAClassAHistoryRecordOrASeenEntry() {
        val l = HabitReplayLedger({ null }, {})
        // Past the old limits: 200 sources, 8 per class, 2000 seen.
        for (c in 0 until 30) {
            for (i in 0 until 12) {
                l.recordSource(
                    ReplaySourceRun(
                        workflowRunId = "w$c-$i", taskRunId = "t$c-$i", attempt = 1, roleId = "role$c",
                        inputs = ReplayInputs("Write the status update for item$i", criteria),
                        artifactKind = "Research", output = "Status update for item$i $tail", promptTokens = 100, outputTokens = 40,
                        atEpochMillis = (c * 100 + i).toLong(),
                    ),
                )
            }
        }
        assertEquals(360, l.state.value.sources.size)
        repeat(2100) { l.markSeen("run$it:1") }
        assertEquals(2100, l.state.value.seen.size)
        assertEquals(30, l.state.value.habits.size)
    }

    @Test
    fun anUnreadableLedgerIsKeptAsideAndNotLostToTheNextWrite() {
        var kept: String? = null
        var stored: String? = "{ not a ledger"
        val l = HabitReplayLedger({ stored }, { stored = it }, keepUnreadable = { kept = it })
        assertEquals("{ not a ledger", kept)
        assertTrue(l.state.value.habits.isEmpty())
    }

    @Test
    fun theFormationSettingsAreHonoured() {
        var settings = HabitFormationSettings(minRuns = 4)
        val l = HabitReplayLedger({ null }, {}, formation = { settings })
        listOf("Falcon v1.4.2", "Osprey v2.0.1", "Heron v0.9.7").forEachIndexed { i, n -> l.recordSource(run(i, n)) }
        assertTrue(l.state.value.habits.isEmpty())
        settings = HabitFormationSettings(minRuns = 3)
        l.recordSource(run(3, "Kestrel v3.0.0"))
        assertEquals(1, l.state.value.habits.size)
        // A stricter skeleton share refuses a template the default accepts.
        val strict = HabitReplayLedger({ null }, {}, formation = { HabitFormationSettings(minSkeletonShare = 1.0) })
        listOf("Falcon v1.4.2", "Osprey v2.0.1", "Heron v0.9.7").forEachIndexed { i, n -> strict.recordSource(run(i, n)) }
        assertTrue(strict.state.value.habits.isEmpty())
        // The window only chooses the runs a template is built from; every run stays.
        val narrow = HabitReplayLedger({ null }, {}, formation = { HabitFormationSettings(runsPerClass = 3) })
        (0 until 5).forEach { narrow.recordSource(run(it, "Name$it v1.0.$it")) }
        assertEquals(5, narrow.state.value.sources.size)
    }

    @Test
    fun operationBoundsOnlyNarrowAndRefuseAnExceedingOperation() {
        val l = learned()
        assertTrue(l.boundOperation("github-action:ci.yml", ReplayPermissions(ProcedureSideEffect.Privileged, setOf("GitHubAction"))))
        assertFalse(l.boundOperation("github-action:ci.yml", ReplayPermissions(ProcedureSideEffect.Privileged, setOf("GitHubAction", "Deployment"))))
        val p = l.state.value.operationBounds.getValue("github-action:ci.yml")
        assertTrue(p.permits(ProcedureSideEffect.Mutating, "GitHubAction"))
        assertFalse(p.permits(ProcedureSideEffect.Mutating, "Deployment"))
        assertTrue(l.boundOperation("github-action:ci.yml", ReplayPermissions(ProcedureSideEffect.Reversible)).not())
    }

    @Test
    fun permissionBoundsOnlyNarrow() {
        val l = learned()
        val id = habit(l).id
        assertTrue(l.bound(id, ReplayPermissions(ProcedureSideEffect.Mutating, setOf("GitHubAction", "Deployment"))))
        assertTrue(l.bound(id, ReplayPermissions(ProcedureSideEffect.Reversible, setOf("GitHubAction"))))
        assertFalse(l.bound(id, ReplayPermissions(ProcedureSideEffect.Mutating, setOf("GitHubAction"))))
        assertFalse(l.bound(id, ReplayPermissions(ProcedureSideEffect.Reversible, emptySet())))
        val p = habit(l).permissions!!
        assertEquals(ProcedureSideEffect.Reversible, p.maxSideEffect)
        assertTrue(p.permits(ProcedureSideEffect.ReadOnly, "GitHubAction"))
        assertFalse(p.permits(ProcedureSideEffect.Mutating, "GitHubAction"))
        assertFalse(p.permits(ProcedureSideEffect.ReadOnly, "Deployment"))
    }
}
