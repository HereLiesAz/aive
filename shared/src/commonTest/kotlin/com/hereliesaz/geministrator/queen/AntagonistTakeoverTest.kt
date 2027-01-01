package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.AntagonistSettingsStore
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.TakeoverApprover
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.effectiveTokenBudget
import com.russhwolf.settings.MapSettings
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One takeover for each Antagonist unless the user allows more, only of work not yet begun, never carried to another run. */
class AntagonistTakeoverTest {
    private val host = engineerRole
    private val antagonist = BuiltInRoles.Antagonist

    @AfterTest
    fun usualNumbers() {
        AntagonistChoicesInUse.current = AntagonistChoices()
    }

    @Test
    fun anAntagonistHoldsOneTakeoverOnlyAndItEndsWithTheRun() {
        val run = qRun(qTaskRun("a", TaskRunStatus.Blocked), qTaskRun("b", TaskRunStatus.Ready))
        assertNull(takeoverRefusal(run, host))
        val taken = assertNotNull(grantTakeover(run, host, TakeoverApprover.Queen, "plea", 5))
        assertEquals(host.id, taken.takeovers.single().hostRoleId)
        assertEquals(TakeoverApprover.Queen, taken.takeovers.single().approvedBy)
        // A second is refused, even for the same role, and a settled run takes none.
        assertEquals("You already have your one takeover.", takeoverRefusal(taken, host))
        assertNull(grantTakeover(taken, host, TakeoverApprover.Keeper, "again", 6))
        assertEquals("This run has ended.", takeoverRefusal(taken.copy(status = WorkflowRunStatus.Completed), host))
        // A rerun is a new run: copying nothing forward, it starts without one.
        assertEquals(emptyList(), qRun(qTaskRun("a", TaskRunStatus.Ready)).takeovers)
    }

    @Test
    fun onlyAnAgentRoleWithWorkNotYetBegunCanBeTaken() {
        val begun = qRun(qTaskRun("a", TaskRunStatus.Running), qTaskRun("b", TaskRunStatus.Completed))
        assertEquals("That role has no work left that has not started.", takeoverRefusal(begun, host))
        assertEquals("That role is not in this run.", takeoverRefusal(begun, null))
        assertEquals("The Antagonist cannot take over itself.", takeoverRefusal(qRun(qTaskRun("a", TaskRunStatus.Ready)), antagonist))
        assertEquals("That role is switched off.", takeoverRefusal(qRun(qTaskRun("a", TaskRunStatus.Ready)), host.copy(enabled = false)))
    }

    @Test
    fun theActorIsTheAntagonistWithOnlyTheHostsPowers() {
        val host = host.copy(authorities = setOf(com.hereliesaz.geministrator.domain.RoleAuthority.ReviewCode), toolCeiling = listOf("read"))
        val ready = qTaskRun("a", TaskRunStatus.Ready)
        val running = qTaskRun("b", TaskRunStatus.Running)
        val run = grantTakeover(qRun(ready, running), host, TakeoverApprover.Keeper, "p", 1)!!
        val acting = actingRole(run, ready, host, antagonist)
        // Still the Antagonist: what the task does, earns or breaks is its own, never the host's.
        assertEquals(antagonist.id, acting.id)
        assertEquals(antagonist.instructions, acting.instructions)
        // ... but with exactly the host's powers, so it can do nothing the host could not.
        assertEquals(host.authorities, acting.authorities)
        assertEquals(host.capabilitiesRequired, acting.capabilitiesRequired)
        assertEquals(host.toolCeiling, acting.toolCeiling)
        assertEquals(host.preferredProviderId, acting.preferredProviderId)
        assertEquals(host.tokenBudget, acting.tokenBudget)
        // Work that has begun under the host is never handed over, so nothing runs twice; nor is any other role.
        assertEquals(host, actingRole(run, running, host, antagonist))
        assertEquals(antagonist, actingRole(run, ready, antagonist, antagonist))
        assertEquals(host, actingRole(qRun(ready), ready, host, antagonist))
        // A retry of work the Antagonist began stays with it.
        val retried = qTaskRun("c", TaskRunStatus.Retrying, role = antagonist.id)
        assertEquals(antagonist.id, actingRole(run, retried, host, antagonist).id)
    }

    @Test
    fun theAntagonistKeepsItsOwnBudgetAndGainsWhatIsLeftOfTheRoles() {
        val own = antagonist.effectiveTokenBudget()!!
        val budgeted = host.copy(tokenBudget = 1_000)
        val run = qRun(qTaskRun("done", TaskRunStatus.Completed, tokens = 300), qTaskRun("next", TaskRunStatus.Ready))
        val taken = grantTakeover(run, budgeted, TakeoverApprover.Queen, "p", 1)!!
        // Its own allowance, plus the 700 the role has left: not a fresh 1000, and not only the remainder.
        assertEquals(own + 700L, taken.takeovers.single().antagonistTokenCeiling)
        assertEquals(300L, taken.takeovers.single().hostTokensSpentAtGrant) // what the role had spent when it was granted
        // What the Antagonist already spent stays counted against the same total; the ceiling does not move with it.
        val spentBefore = qRun(
            qTaskRun("done", TaskRunStatus.Completed, tokens = 300),
            qTaskRun("watch", TaskRunStatus.Completed, role = antagonist.id, tokens = 50),
            qTaskRun("next", TaskRunStatus.Ready),
        )
        assertEquals(own + 700L, grantTakeover(spentBefore, budgeted, TakeoverApprover.Queen, "p", 1)?.takeovers?.single()?.antagonistTokenCeiling)
        // A role that has spent everything adds nothing; the Antagonist keeps what it had.
        val spentAll = qRun(qTaskRun("done", TaskRunStatus.Completed, tokens = 1_200), qTaskRun("next", TaskRunStatus.Ready))
        assertEquals(own, grantTakeover(spentAll, budgeted, TakeoverApprover.Queen, "p", 1)?.takeovers?.single()?.antagonistTokenCeiling)
        // A role with no budget of any kind adds none, so the Antagonist spends under its own allowance alone.
        val unbudgeted = com.hereliesaz.geministrator.domain.RoleDefinition(
            com.hereliesaz.geministrator.domain.RoleDefinitionId("plain"), "Plain", "d", "i",
        )
        val plainRun = qRun(qTaskRun("a", TaskRunStatus.Ready, role = unbudgeted.id))
        assertNull(grantTakeover(plainRun, unbudgeted, TakeoverApprover.Queen, "p", 1)?.takeovers?.single()?.antagonistTokenCeiling)
        // A role on a class allowance leaves what remains of that.
        val classed = grantTakeover(run, host, TakeoverApprover.Queen, "p", 1)?.takeovers?.single()?.antagonistTokenCeiling
        assertEquals(own + host.effectiveTokenBudget()!! - 300L, classed)
    }

    @Test
    fun theAntagonistIsToldTheRules() {
        assertTrue("once" in ANTAGONIST_TAKEOVER_RULES && "twice" in ANTAGONIST_TAKEOVER_RULES &&
            "rerun" in ANTAGONIST_TAKEOVER_RULES && "persuaded" in ANTAGONIST_TAKEOVER_RULES)
    }

    @Test
    fun eachAntagonistPutsItsCaseTwiceAndTheSecondCanStillWin() {
        val run = qRun(qTaskRun("a", TaskRunStatus.Ready))
        assertNull(takeoverRefusal(run.copy(antagonistCases = listOf(0, 1)), host))
        val twice = run.copy(antagonistCases = listOf(0, 0))
        assertEquals("You have put your case twice.", takeoverRefusal(twice, host))
        assertNull(takeoverRefusal(twice, host, seat = 1))
        // It is the second case that was heard, so it can still be granted.
        assertNotNull(grantTakeover(twice, host, TakeoverApprover.Queen, "p", 1))
    }

    @Test
    fun aSwarmHasOneAntagonistForEveryFiveCreaturesAndNoTwoGoAfterOneRole() {
        val architect = BuiltInRoles.Architect
        assertEquals(1, antagonistCount(qRun(qTaskRun("a", TaskRunStatus.Ready))))
        val six = (1..6).map { qTaskRun("t$it", TaskRunStatus.Ready, role = com.hereliesaz.geministrator.domain.RoleDefinitionId("r$it")) }
        assertEquals(2, antagonistCount(qRun(*six.toTypedArray())))

        var run = qRun(qTaskRun("a", TaskRunStatus.Ready), qTaskRun("b", TaskRunStatus.Ready, role = architect.id))
        run = withAttack(run, host.id, com.hereliesaz.geministrator.domain.AntagonistStage.Auditing, 1)
        assertEquals("Another Antagonist has that role.", takeoverRefusal(run, host, seat = 1))
        run = grantTakeover(run, host, TakeoverApprover.Queen, "p", 2)!!
        assertEquals("Another Antagonist has that role.", takeoverRefusal(run, host, seat = 1))
        val both = assertNotNull(grantTakeover(run, architect, TakeoverApprover.Queen, "p", 3, seat = 1))
        assertEquals(listOf(0, 1), both.takeovers.map { it.seat })
    }

    @Test
    fun noSecondCaseWhileOneIsStillBeingDecided() {
        val run = withAttack(
            qRun(qTaskRun("a", TaskRunStatus.Ready)), host.id, com.hereliesaz.geministrator.domain.AntagonistStage.Assessing, 1,
        )
        assertEquals("Your case is still before the user.", takeoverRefusal(run, BuiltInRoles.Architect))
        assertEquals("Your case is still before the user.", takeoverSpent(run, 0))
    }

    @Test
    fun theNumbersTheUserSetAreTheOnesHeldTo() {
        val run = qRun(qTaskRun("a", TaskRunStatus.Ready))
        AntagonistChoicesInUse.current = AntagonistChoices(attempts = 3)
        assertNull(takeoverRefusal(run.copy(antagonistCases = listOf(0, 0)), host))
        assertEquals("You have put your case three times.", takeoverRefusal(run.copy(antagonistCases = listOf(0, 0, 0)), host))
        AntagonistChoicesInUse.current = AntagonistChoices(attempts = 1)
        assertEquals("You have put your case once.", takeoverRefusal(run.copy(antagonistCases = listOf(0)), host))

        val six = (1..6).map { qTaskRun("t$it", TaskRunStatus.Ready, role = com.hereliesaz.geministrator.domain.RoleDefinitionId("r$it")) }
        AntagonistChoicesInUse.current = AntagonistChoices(creaturesPer = 2)
        assertEquals(3, antagonistCount(qRun(*six.toTypedArray())))
        AntagonistChoicesInUse.current = AntagonistChoices(creaturesPer = 50)
        assertEquals(1, antagonistCount(qRun(*six.toTypedArray())))
    }

    @Test
    fun aFurtherTakeoverIsOfAnotherRoleAndBringsTheAntagonistsOwnBudgetOnce() {
        val architect = BuiltInRoles.Architect.copy(tokenBudget = 500)
        val budgeted = host.copy(tokenBudget = 1_000)
        val own = antagonist.effectiveTokenBudget()!!
        val run = qRun(qTaskRun("a", TaskRunStatus.Ready), qTaskRun("b", TaskRunStatus.Ready, role = architect.id))
        AntagonistChoicesInUse.current = AntagonistChoices(takeovers = 2)
        val first = assertNotNull(grantTakeover(run, budgeted, TakeoverApprover.Queen, "p", 1))
        assertEquals("You already have that role.", takeoverRefusal(first, budgeted))
        // What it holds is not another's: the prompt does not tell it so.
        assertEquals(emptySet(), rolesSpokenFor(first, 0).toSet())
        assertEquals(setOf(budgeted.id), rolesSpokenFor(first, 1).toSet())
        val second = assertNotNull(grantTakeover(first, architect, TakeoverApprover.Queen, "p", 2))
        assertEquals(listOf<Long?>(own + 1_000L, 500L), second.takeovers.map { it.antagonistTokenCeiling })
        assertEquals("You already have your two takeovers.", takeoverRefusal(second, budgeted))
        // Set fewer while the swarm is under way: what was taken stays, and no more is.
        AntagonistChoicesInUse.current = AntagonistChoices()
        assertEquals("You already have your one takeover.", takeoverRefusal(second, budgeted))
        assertEquals(2, second.takeovers.size)
    }

    @Test
    fun theNumbersAreKeptAndTheUsualOnesAreNotStored() {
        val usual = antagonistNumbersNatively(AntagonistChoices())
        assertEquals(listOf(5, 1, 2), listOf(usual.creaturesPer.value, usual.takeovers.value, usual.attempts.value))
        assertEquals(1 to 50, usual.creaturesPer.least to usual.creaturesPer.most)
        assertEquals(1 to 3, usual.takeovers.least to usual.takeovers.most)
        assertEquals(1 to 3, usual.attempts.least to usual.attempts.most)
        assertEquals(3, antagonistNumbersNatively(AntagonistChoices(takeovers = 99)).takeovers.value)

        val settings = MapSettings()
        AntagonistSettingsStore(settings).set(AntagonistChoices(creaturesPer = 3, attempts = 1))
        AntagonistChoicesInUse.current = AntagonistChoices()
        // Loading publishes what is kept.
        val again = AntagonistSettingsStore(settings)
        assertEquals(AntagonistChoices(creaturesPer = 3, attempts = 1), again.choices)
        assertEquals(again.choices, AntagonistChoicesInUse.current)
        again.set(AntagonistChoices())
        assertNull(settings.getIntOrNull(AntagonistSettingsStore.CREATURES_KEY))
        assertEquals(AntagonistChoices(), AntagonistSettingsStore(settings).choices)
    }
}
