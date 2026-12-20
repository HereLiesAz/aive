package com.hereliesaz.geministrator.memory.procedural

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
    fun rollbackRestoresAnOldTemplateAsANewVersionNeedingFreshApproval() {
        val l = learned()
        val v1 = habit(l).template
        regenerate(l)
        l.approve(habit(l).id)
        val versionBefore = habit(l).version
        assertTrue(l.rollback(habit(l).id, 1, 99))
        val h = habit(l)
        assertEquals(v1, h.template)
        assertEquals(versionBefore + 1, h.version)
        assertFalse(h.approved)
        assertTrue(h.history.any { it.cause == ReplayVersionCause.RolledBack })
        assertFalse(l.rollback(h.id, 1000, 100))
    }

    @Test
    fun promotionNeedsKeeperApprovalAndWalksOneRungAtATime() {
        val l = learned()
        val id = habit(l).id
        assertEquals(PromotionRung.Procedure, habit(l).rung)
        assertNotNull(l.promote(id, 1))
        l.approve(id)
        assertEquals(PromotionRung.Habit, habit(l).rung)
        assertNotNull(l.promote(id, 3))
        assertTrue(l.bound(id, ReplayPermissions(maxSideEffect = ProcedureSideEffect.ReadOnly)))
        assertNull(l.promote(id, 4))
        assertEquals(PromotionRung.Reflex, habit(l).rung)
        assertNotNull(l.promote(id, 5))
        assertEquals(1, habit(l).ladderLog.size)
    }

    @Test
    fun aDemotedHabitIsQuarantinedAndAReapprovalReinstatesItWhileTheLadderStaysWhereItWas() {
        val l = learned()
        val id = habit(l).id
        l.approve(id)
        l.demote(id, "failed", 1)
        l.approve(id)
        assertEquals(PromotionRung.Deliberation, habit(l).rung)
        val planner = HabitReplayPlanner(l)
        val q = ReplayQuery("writer", ReplayInputs("Write the status update for Heron2 v3.0.0", criteria), emptySet(), false)
        // The rung no longer gates a read-only text replay; reapproval reinstated it.
        assertTrue(planner.decide(q) is ReplayDecision.Replay)
        l.demote(id, "failed again", 5)
        val d = planner.decide(q)
        assertTrue(d is ReplayDecision.NotApplicable && "quarantined" in d.reason)
        l.approve(id)
        assertNull(l.promote(id, 2))
        assertNull(l.promote(id, 3))
        assertNull(l.promote(id, 4))
        assertEquals(PromotionRung.Habit, habit(l).rung)
        assertTrue(planner.decide(q) is ReplayDecision.Replay)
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
    fun demotionReturnsAFailingHabitToDeliberationAndStopsItReplaying() {
        val l = learned()
        val id = habit(l).id
        l.approve(id)
        l.promote(id, 1)
        l.demote(id, "verification failed", 2)
        val h = habit(l)
        assertEquals(PromotionRung.Deliberation, h.rung)
        assertEquals(ReplayStatus.Quarantined, h.status)
        assertFalse(h.approved)
        assertNotNull(l.promote(id, 3))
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
