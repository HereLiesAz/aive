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
        val a = actionBodyOf(action(buildJsonObject { put("query", "x"); put("limit", 5) }))!!
        val b = actionBodyOf(action(buildJsonObject { put("limit", 5); put("query", "x") }))!!
        assertEquals(a.address(), b.address())
        assertNotEquals(a.address(), actionBodyOf(action(buildJsonObject { put("query", "y"); put("limit", 5) }))!!.address())
    }

    @Test
    fun theArtifactIsContentAddressedAndReadsBackExactly() = runBlocking {
        val body = actionBodyOf(action(gate = ActionGate.McpConsentRun))!!
        val artifact = body.artifact("run-1")!!
        artifact.verify()
        assertEquals(body.address(), artifact.digest)
        assertEquals(body.copy(args = body.args), ActionBody.parse(artifact.source))
        assertEquals(JsonPrimitive("flaky test"), ActionBody.parse(artifact.source)!!.args["query"])
    }

    @Test
    fun aCallWhoseArgumentsLookLikeASecretMakesABodyLikeAnyOther() {
        for (args in listOf(
            buildJsonObject { put("api_key", "abc") },
            buildJsonObject { put("note", "use ghp_" + "a".repeat(30)) },
            buildJsonObject { put("nested", buildJsonObject { put("password", "x") }) },
        )) {
            assertEquals(args, assertNotNull(actionBodyOf(action(args))).args)
        }
    }

    @Test
    fun aCallTooLargeForOneArtifactMakesNoBody() {
        val big = buildJsonObject { put("text", "x".repeat(ActionRecord.MAX_REPLAY_ARGS_CHARS + 1)) }
        assertNull(actionBodyOf(action(big)))
    }

    @Test
    fun aBodyIsGatedByConsentOrEffectAndSensitiveOnlyByWhatItsArgumentsHold() {
        assertFalse(actionBodyOf(action())!!.gated)
        val consented = actionBodyOf(action(gate = ActionGate.McpConsentEach))!!
        assertTrue(consented.gated)
        assertFalse(consented.sensitive())
        assertTrue(actionBodyOf(action(effect = true))!!.gated)
        assertTrue(actionBodyOf(action(buildJsonObject { put("api_key", "abc") }))!!.sensitive())
        assertFalse(actionBodyOf(action(buildJsonObject { put("max_tokens", 100) }))!!.sensitive())
    }

    @Test
    fun theHabitOperationNamesTheBodyAndRebuildsTheReplayStep() = runBlocking {
        val address = actionBodyOf(action())!!.address()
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

    private fun receipts(address: String, count: Int, from: Long = 10L, gated: Boolean = false, sensitive: Boolean = false, failedAt: Int = -1) =
        (0 until count).map { i ->
            ActionHabits.receipt("run-1", "p", "call-${from + i}", address, failed = i == failedAt, atEpochMillis = from + i, gated = gated, sensitive = sensitive)
        }

    @Test
    fun threeOfTheAgentsOwnCallsFormAHabitThatIsEligibleWithoutAReviewer() = runBlocking {
        val address = actionBodyOf(action())!!.address()
        val state = ReplayLedgerState()
        val two = formHabitsNatively(receipts(address, 2)).single()
        assertFalse(HabitStepReplay.eligible(two, state))
        val three = formHabitsNatively(receipts(address, 3)).single()
        assertEquals(0, three.verifiedUses)
        assertEquals(3, three.usesSinceDecline)
        assertTrue(HabitStepReplay.eligible(three, state))
    }

    @Test
    fun aFailedCallBlocksTheHabitWhileItIsRecentAndThenUntilTheContrastIsAnswered(): Unit = runBlocking {
        val address = actionBodyOf(action())!!.address()
        fun eligible(habit: FormedHabit) = HabitStepReplay.eligible(habit, ReplayLedgerState())
        val stands = ProcedureTrace(
            workflowId = "run-1", projectId = "p", taskRunId = "decide", taskDefinitionId = "decide", attempt = 1,
            phase = ProcedureTracePhase.Deliberation, executorKind = "ExternalService",
            outcome = ProcedureTraceOutcome.Completed, recordedAtEpochMillis = 100L, operation = ActionHabits.operationOf(address),
            deliberation = ProcedureTraceDeliberation(ProcedureDeliberationOutcome.Stands, "keeper", "It stands."),
        )

        // The failure is the newest of its uses: a written decision does not outweigh it.
        val fresh = formHabitsNatively(receipts(address, 4, failedAt = 3) + stands).single()
        assertEquals(1, fresh.recentFailedUses)
        assertFalse(eligible(fresh))

        // Three completed uses later it is not recent, and the same call has still both completed and failed.
        val later = formHabitsNatively(receipts(address, 7, failedAt = 3)).single()
        assertEquals(0, later.recentFailedUses)
        assertEquals(1, later.openContrasts.size)
        assertFalse(eligible(later))

        val answered = formHabitsNatively(receipts(address, 7, failedAt = 3) + stands).single()
        assertEquals(emptyList(), answered.openContrasts)
        assertTrue(eligible(answered))
    }

    @Test
    fun aDeclineRestartsTheCountAndNothingIsDeleted() = runBlocking {
        val address = actionBodyOf(action())!!.address()
        val decline = ProcedureTrace(
            workflowId = "run-1", projectId = "p", taskRunId = "decline", taskDefinitionId = "habit-1-approval", attempt = 1,
            phase = ProcedureTracePhase.Verification, executorKind = HabitFormation.KEEPER_DECLINE_KIND,
            outcome = ProcedureTraceOutcome.Completed, recordedAtEpochMillis = 100L,
            operation = ActionHabits.operationOf(address), verification = ProcedureTraceVerification.Rejected,
        )
        val before = receipts(address, 3)
        val afterTwo = receipts(address, 2, from = 200L)
        val declined = formHabitsNatively(before + decline + afterTwo).single()
        assertEquals(2, declined.usesSinceDecline)
        assertFalse(HabitStepReplay.eligible(declined, ReplayLedgerState()))
        val restarted = formHabitsNatively(before + decline + receipts(address, 3, from = 200L)).single()
        assertEquals(3, restarted.usesSinceDecline)
        assertEquals(6, restarted.uses)
        assertTrue(HabitStepReplay.eligible(restarted, ReplayLedgerState()))
    }

    @Test
    fun aHabitAsksOnlyWhenAUseHandledSomethingSensitiveOrNoneSays() = runBlocking {
        val address = actionBodyOf(action())!!.address()
        val plain = formHabitsNatively(receipts(address, 3)).single()
        assertFalse(ActionHabits.needsApproval(plain))
        assertTrue(ActionHabits.onlyReads(plain))
        val gated = formHabitsNatively(receipts(address, 3, gated = true)).single()
        assertFalse(ActionHabits.needsApproval(gated), "a consent or an effect alone does not make a replay ask")
        assertFalse(ActionHabits.onlyReads(gated))
        val sensitive = formHabitsNatively(receipts(address, 2) + receipts(address, 1, from = 50L, sensitive = true)).single()
        assertTrue(ActionHabits.needsApproval(sensitive))
        assertTrue(ActionHabits.needsApproval(habitOf(ActionHabits.operationOf(address))))
    }

    @Test
    fun aCliAgentsOwnToolCallIsBankedAsAnActionButMakesNoBodyBecauseTheExecutorCanOnlyReplayAnMcpCall() {
        val cli = action().copy(operation = ActionRecord.cliOperationOf("claude-code", "Grep"))
        assertEquals("cli:claude-code/Grep", cli.operation)
        assertNull(actionBodyOf(cli))
        assertNotNull(actionBodyOf(action()))
    }
}
