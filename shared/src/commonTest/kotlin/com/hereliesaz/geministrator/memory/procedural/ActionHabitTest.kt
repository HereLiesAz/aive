package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The replayable body of an agent's own tool call, and the habit its uses add up to (docs/architecture/HABITS_AS_MEMORY.md, sections 2 and 6). */
class ActionHabitTest {
    private fun action(
        args: JsonObject = buildJsonObject { put("query", "flaky test"); put("limit", 5) },
        gate: ActionGate = ActionGate.None,
        effect: Boolean = false,
        error: Boolean = false,
    ) = ActionRecord(
        operation = "mcp:srv/search_issues", args = args, resultText = "found 2", isError = error,
        gate = gate, effectHint = effect, startedAt = 1L, finishedAt = 2L,
    )

    @Test
    fun theSameCallIsTheSameAddressWhateverTheOrderOfItsArguments() = runBlocking {
        val a = ActionBody.of(action(buildJsonObject { put("query", "x"); put("limit", 5) }))!!
        val b = ActionBody.of(action(buildJsonObject { put("limit", 5); put("query", "x") }))!!
        assertEquals(a.address(), b.address())
        assertNotEquals(a.address(), ActionBody.of(action(buildJsonObject { put("query", "y"); put("limit", 5) }))!!.address())
    }

    @Test
    fun theArtifactIsContentAddressedAndReadsBackExactly() = runBlocking {
        val body = ActionBody.of(action(gate = ActionGate.McpConsentRun))!!
        val artifact = body.artifact("run-1")!!
        artifact.verify()
        assertEquals(body.address(), artifact.digest)
        assertEquals(body.copy(args = body.args), ActionBody.parse(artifact.source))
        assertEquals(JsonPrimitive("flaky test"), ActionBody.parse(artifact.source)!!.args["query"])
    }

    @Test
    fun aCallWithASecretShapedArgumentMakesNoBody() {
        assertNull(ActionBody.of(action(buildJsonObject { put("api_key", "abc") })))
        assertNull(ActionBody.of(action(buildJsonObject { put("note", "use ghp_" + "a".repeat(30)) })))
        assertNull(ActionBody.of(action(buildJsonObject { put("nested", buildJsonObject { put("password", "x") }) })))
        assertNotNull(ActionBody.of(action(buildJsonObject { put("query", "flaky") })))
    }

    @Test
    fun aCallTooLargeForOneArtifactMakesNoBody() {
        val big = buildJsonObject { put("text", "x".repeat(ActionRecord.MAX_REPLAY_ARGS_CHARS + 1)) }
        assertNull(ActionBody.of(action(big)))
    }

    @Test
    fun aBodyNeedsApprovalWhenTheOriginalAskedForConsentOrDeclaredAnEffect() {
        assertFalse(ActionBody.of(action())!!.needsApproval)
        assertTrue(ActionBody.of(action(gate = ActionGate.McpConsentEach))!!.needsApproval)
        assertTrue(ActionBody.of(action(effect = true))!!.needsApproval)
    }

    @Test
    fun theHabitOperationNamesTheBodyAndRebuildsTheReplayStep() = runBlocking {
        val address = ActionBody.of(action())!!.address()
        val operation = ActionHabits.operationOf(address)
        assertTrue(operation.matches(ProcedureTrace.OPERATION))
        assertEquals(address, ActionHabits.addressOf(operation))
        assertNull(ActionHabits.addressOf("service:slack:post"))
        // The operation the executor's own receipt names is the same one, so replays and the agent's calls are one habit.
        assertEquals(operation, ProcedureTraceRedactor.operationOf(ActionHabits.executorOf(address)))
        val proposed = HabitInvocation.propose(habitOf(operation), TaskDefinitionId("t"))
        assertEquals(ActionHabits.executorOf(address), assertIs<HabitInvocation.Result.Proposed>(proposed).task.executor)
        assertIs<TaskExecutor.ExternalService>(ActionHabits.executorOf(address))
        Unit
    }

    private fun habitOf(operation: String) = FormedHabit(
        executorKind = "x", operation = operation, uses = 3, completedUses = 3, failedUses = 0, verifiedUses = 0,
        rejectedUses = 0, slots = emptyList(), firstUsedAtEpochMillis = 0L, lastUsedAtEpochMillis = 1L, strength = HabitStrength.Low,
    )

    private fun receipts(address: String, count: Int, from: Long = 10L, needsApproval: Boolean = false, failedAt: Int = -1) =
        (0 until count).map { i ->
            ActionHabits.receipt("run-1", "p", "call-${from + i}", address, failed = i == failedAt, atEpochMillis = from + i, needsApproval = needsApproval)
        }

    @Test
    fun threeOfTheAgentsOwnCallsFormAHabitThatIsEligibleWithoutAReviewer() = runBlocking {
        val address = ActionBody.of(action())!!.address()
        val state = ReplayLedgerState()
        val two = HabitFormation.form(receipts(address, 2)).single()
        assertFalse(HabitStepReplay.eligible(two, state))
        val three = HabitFormation.form(receipts(address, 3)).single()
        assertEquals(0, three.verifiedUses)
        assertEquals(3, three.usesSinceDecline)
        assertTrue(HabitStepReplay.eligible(three, state))
    }

    @Test
    fun aFailedCallBlocksTheHabitUntilItIsOutOfTheRecentUses() = runBlocking {
        val address = ActionBody.of(action())!!.address()
        val habit = HabitFormation.form(receipts(address, 4, failedAt = 3)).single()
        assertFalse(HabitStepReplay.eligible(habit, ReplayLedgerState()))
    }

    @Test
    fun aDeclineRestartsTheCountAndNothingIsDeleted() = runBlocking {
        val address = ActionBody.of(action())!!.address()
        val decline = ProcedureTrace(
            workflowId = "run-1", projectId = "p", taskRunId = "decline", taskDefinitionId = "habit-1-approval", attempt = 1,
            phase = ProcedureTracePhase.Verification, executorKind = HabitFormation.KEEPER_DECLINE_KIND,
            outcome = ProcedureTraceOutcome.Completed, recordedAtEpochMillis = 100L,
            operation = ActionHabits.operationOf(address), verification = ProcedureTraceVerification.Rejected,
        )
        val before = receipts(address, 3)
        val afterTwo = receipts(address, 2, from = 200L)
        val declined = HabitFormation.form(before + decline + afterTwo).single()
        assertEquals(2, declined.usesSinceDecline)
        assertFalse(HabitStepReplay.eligible(declined, ReplayLedgerState()))
        val restarted = HabitFormation.form(before + decline + receipts(address, 3, from = 200L)).single()
        assertEquals(3, restarted.usesSinceDecline)
        assertEquals(6, restarted.uses)
        assertTrue(HabitStepReplay.eligible(restarted, ReplayLedgerState()))
    }

    @Test
    fun aHabitAskedForApprovalBeforeKeepsAskingAndAnUngatedOneNeverDid() = runBlocking {
        val address = ActionBody.of(action())!!.address()
        val ungated = HabitFormation.form(receipts(address, 3)).single()
        assertFalse(ActionHabits.needsApproval(ungated))
        val gated = HabitFormation.form(receipts(address, 2) + receipts(address, 1, from = 50L, needsApproval = true)).single()
        assertTrue(ActionHabits.needsApproval(gated))
        assertTrue(ActionHabits.needsApproval(habitOf(ActionHabits.operationOf(address))))
    }

    @Test
    fun aCliAgentsOwnToolCallIsBankedAsAnActionButMakesNoBodyBecauseTheExecutorCanOnlyReplayAnMcpCall() {
        val cli = action().copy(operation = ActionRecord.cliOperationOf("claude-code", "Grep"))
        assertEquals("cli:claude-code/Grep", cli.operation)
        assertNull(ActionBody.of(cli))
        assertNotNull(ActionBody.of(action()))
    }
}
