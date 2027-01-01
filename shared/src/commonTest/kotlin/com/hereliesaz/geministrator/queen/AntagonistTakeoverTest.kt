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

/** One takeover for each Antagonist, only of work not yet begun, never carried to another run. */
class AntagonistTakeoverTest {
    private val host = engineerRole
    private val antagonist = BuiltInRoles.Antagonist

    @AfterTest
    fun usualChoices() {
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
    fun theAntagonistIsToldTheRulesWithTheNumberOfPleasTheUserChose() {
        val standard = ANTAGONIST_TAKEOVER_RULES
        assertTrue("once" in standard && "for it twice." in standard && "rerun" in standard && "persuaded" in standard)
        AntagonistChoicesInUse.current = AntagonistChoices(attempts = AntagonistAttempts.Aggressive)
        // Only the number word changes.
        assertEquals(standard.replace("twice", "thrice"), ANTAGONIST_TAKEOVER_RULES)
        val reply = AntagonistReply("f", "implementation-engineer", "c")
        assertTrue(ANTAGONIST_TAKEOVER_RULES in takeoverPleaQuestion("Engineer", reply))
        assertTrue(ANTAGONIST_TAKEOVER_RULES in queenEscalationPrompt("Engineer", "c"))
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
    fun theUsersChoicesAreTheOnesHeldTo() {
        val run = qRun(qTaskRun("a", TaskRunStatus.Ready))
        AntagonistChoicesInUse.current = AntagonistChoices(attempts = AntagonistAttempts.Aggressive)
        assertNull(takeoverRefusal(run.copy(antagonistCases = listOf(0, 0)), host))
        assertEquals("You have put your case three times.", takeoverRefusal(run.copy(antagonistCases = listOf(0, 0, 0)), host))

        val seven = (1..7).map { qTaskRun("t$it", TaskRunStatus.Ready, role = com.hereliesaz.geministrator.domain.RoleDefinitionId("r$it")) }
        fun counted(count: Int, frequency: AntagonistFrequency): Int {
            AntagonistChoicesInUse.current = AntagonistChoices(frequency = frequency)
            return antagonistCount(qRun(*seven.take(count).toTypedArray()))
        }
        assertEquals(2, counted(6, AntagonistFrequency.High))
        assertEquals(1, counted(6, AntagonistFrequency.Medium))
        assertEquals(2, counted(7, AntagonistFrequency.Medium))
        assertEquals(1, counted(7, AntagonistFrequency.Low))
    }

    @Test
    fun noChoiceGivesASecondTakeover() {
        val architect = BuiltInRoles.Architect
        val run = qRun(qTaskRun("a", TaskRunStatus.Ready), qTaskRun("b", TaskRunStatus.Ready, role = architect.id))
        AntagonistChoicesInUse.current = AntagonistChoices(AntagonistFrequency.Low, AntagonistAttempts.Aggressive)
        val first = assertNotNull(grantTakeover(run, host, TakeoverApprover.Queen, "p", 1))
        assertEquals("You already have your one takeover.", takeoverRefusal(first, architect))
        assertNull(grantTakeover(first, architect, TakeoverApprover.Keeper, "p", 2))
    }

    @Test
    fun theChoicesAreTwoAndThreeAttemptsAndOneToEveryFiveSixOrSeven() {
        assertEquals(listOf(5, 6, 7), AntagonistFrequency.entries.map(::antagonistCreaturesPerNatively))
        assertEquals(listOf(2, 3), AntagonistAttempts.entries.map(::antagonistCasesNatively))
        assertEquals(AntagonistChoices(AntagonistFrequency.High, AntagonistAttempts.Standard), AntagonistChoices())
    }

    @Test
    fun theChoicesAreKeptAndAnythingElseStoredIsTheDefault() {
        val settings = MapSettings()
        val chosen = AntagonistChoices(AntagonistFrequency.Low, AntagonistAttempts.Aggressive)
        AntagonistSettingsStore(settings).set(chosen)
        AntagonistChoicesInUse.current = AntagonistChoices()
        // Loading publishes what is kept.
        val again = AntagonistSettingsStore(settings)
        assertEquals(chosen, again.choices)
        assertEquals(chosen, AntagonistChoicesInUse.current)
        again.set(AntagonistChoices())
        assertNull(settings.getStringOrNull(AntagonistSettingsStore.FREQUENCY_KEY))
        assertNull(settings.getStringOrNull(AntagonistSettingsStore.ATTEMPTS_KEY))

        settings.putString(AntagonistSettingsStore.FREQUENCY_KEY, "Constant")
        settings.putString(AntagonistSettingsStore.ATTEMPTS_KEY, "1")
        assertEquals(AntagonistChoices(), AntagonistSettingsStore(settings).choices)
    }
}
