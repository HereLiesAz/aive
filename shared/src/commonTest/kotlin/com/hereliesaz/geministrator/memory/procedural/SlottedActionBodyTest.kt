package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.memory.EventCues
import com.hereliesaz.geministrator.providers.ActionGate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A slotted fold's body: constants and slots, filled from the event, never guessed (docs/architecture/HABITS_AS_MEMORY.md, section 10). */
class SlottedActionBodyTest {
    private fun body(args: JsonObject, gate: ActionGate = ActionGate.None, effect: Boolean = false) =
        ActionBody("mcp:srv/search_issues", args, gate, effect)

    private fun call(spec: String, limit: Int, gate: ActionGate = ActionGate.None, effect: Boolean = false) = body(
        buildJsonObject { put("query", "flaky test"); put("spec", spec); put("limit", limit) }, gate, effect,
    )

    private val calls = listOf(call("LoginSpec", 5), call("CartSpec", 10), call("PR-123", 5))

    @Test
    fun differingNumbersAndIdentifiersAreSlotsAndTheRestAreConstants() {
        val fold = assertNotNull(SlottedActionBody.derive(calls))
        assertEquals(
            listOf(
                SlottedActionBody.Slot("limit", SlottedActionBody.Kind.Number),
                SlottedActionBody.Slot("spec", SlottedActionBody.Kind.Identifier),
            ),
            fold.slots,
        )
    }

    @Test
    fun anEventThatSaysTheConstantsAndOneCandidateEachFillsTheCall() {
        val fold = SlottedActionBody.derive(calls)!!
        val filled = assertNotNull(fold.fill("CI report: flaky test in PaymentSpec, 25 failures"))
        assertEquals(JsonPrimitive("flaky test"), filled.args["query"])
        assertEquals(JsonPrimitive("PaymentSpec"), filled.args["spec"])
        assertEquals(JsonPrimitive(25L), filled.args["limit"])
        assertEquals("mcp:srv/search_issues", filled.operation)
    }

    @Test
    fun anEventThatDoesNotSayTheConstantsRecallsNothing() {
        val fold = SlottedActionBody.derive(calls)!!
        assertNull(fold.fill("deploy finished for PaymentSpec after 25 minutes"))
    }

    @Test
    fun twoCandidatesAreAmbiguousAndNoCandidateFillsNothing() {
        val fold = SlottedActionBody.derive(calls)!!
        assertNull(fold.fill("flaky test in PaymentSpec and OrderSpec, 25 failures"))
        assertNull(fold.fill("flaky test in PaymentSpec, 25 failures of 30"))
        assertNull(fold.fill("flaky test in PaymentSpec"))
        assertNull(fold.fill("flaky test, 25 failures"))
    }

    @Test
    fun aPlainWordOrAnAcronymIsNotAnIdentifier() {
        val fold = SlottedActionBody.derive(calls)!!
        // CI and the plain words are not candidates; only PaymentSpec is.
        assertNotNull(fold.fill("CI says flaky test in PaymentSpec again, 25 failures"))
        assertNull(fold.fill("CI says flaky test again, 25 failures"))
    }

    @Test
    fun aFoldWhoseDifferingArgumentIsFreeTextOrNotOneKindCannotBeFilledAndIsNotMade() {
        val text = listOf(
            body(buildJsonObject { put("query", "flaky test") }),
            body(buildJsonObject { put("query", "slow build") }),
        )
        assertNull(SlottedActionBody.derive(text))
        val flag = listOf(body(buildJsonObject { put("all", true) }), body(buildJsonObject { put("all", false) }))
        assertNull(SlottedActionBody.derive(flag))
        val two = listOf(
            body(buildJsonObject { put("a", 1); put("b", 2); put("query", "x y") }),
            body(buildJsonObject { put("a", 3); put("b", 4); put("query", "x y") }),
        )
        assertNull(SlottedActionBody.derive(two), "two slots of one kind compete for one token")
    }

    @Test
    fun callsOfOneFrameOnlyAndDifferentCallsOnly() {
        val other = ActionBody("mcp:srv/other_tool", calls.first().args, ActionGate.None, false)
        assertNull(SlottedActionBody.derive(calls + other))
        assertNull(SlottedActionBody.derive(listOf(calls.first(), calls.first())))
        assertNull(SlottedActionBody.derive(listOf(calls.first())))
        val renamed = body(buildJsonObject { put("q", "flaky test"); put("spec", "LoginSpec"); put("limit", 5) })
        assertNull(SlottedActionBody.derive(calls + renamed))
    }

    @Test
    fun aFoldNeverAsksForLessConsentThanAnyOfItsCalls() {
        val fold = SlottedActionBody.derive(listOf(call("LoginSpec", 5), call("CartSpec", 10, ActionGate.McpConsentEach, effect = true)))!!
        val filled = fold.fill("flaky test in PaymentSpec, 25 failures")!!
        assertEquals(ActionGate.McpConsentEach, filled.gate)
        assertTrue(filled.effectHint)
        assertTrue(filled.needsApproval)
    }

    @Test
    fun aFillThatLooksLikeASecretIsRefused() {
        val fold = SlottedActionBody.derive(calls)!!
        assertNull(fold.fill("flaky test in ghp_" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4o5P6q7R8" + ", 25 failures"))
    }

    @Test
    fun anEventsOwnIdsAreNotWhatItSays() {
        val event = TaskFailed(WorkflowRunId("run-1"), TaskDefinitionId("build-2"), "flaky test in PaymentSpec, 25 failures", 5L)
        val said = EventCues.fillTextOf(event)
        assertTrue("PaymentSpec" in said && "run-1" !in said && "build-2" !in said, said)
        assertNotNull(SlottedActionBody.derive(calls)!!.fill(said))
        assertTrue("build-2" in EventCues.cueTextOf(event))
    }

    @Test
    fun theFoldStandsAsOneHabitMadeOfItsCallsAndIsEligibleOnTheirSumOnly() {
        fun habit(uses: Int, failedRecently: Int = 0) = FormedHabit(
            executorKind = ActionHabits.EXECUTOR_KIND, operation = ActionHabits.operationOf("sha256:" + "a".repeat(64)),
            uses = uses, completedUses = uses, failedUses = 0, verifiedUses = 0, rejectedUses = 0, slots = emptyList(),
            firstUsedAtEpochMillis = 1L, lastUsedAtEpochMillis = 2L, strength = HabitStrength.Forming,
            recentUses = uses, recentFailedUses = failedRecently, usesSinceDecline = uses,
        )
        val state = ReplayLedgerState()
        val op = ActionHabits.operationOf("sha256:" + "b".repeat(64))
        val enough = ActionHabits.aggregate(listOf(habit(1), habit(2)), op)
        assertEquals(3, enough.uses)
        assertTrue(HabitStepReplay.eligible(enough, state))
        assertFalse(HabitStepReplay.eligible(ActionHabits.aggregate(listOf(habit(1), habit(1)), op), state))
        assertFalse(HabitStepReplay.eligible(ActionHabits.aggregate(listOf(habit(2), habit(2, failedRecently = 1)), op), state))
    }

    @Test
    fun anApprovalShowsTheCall() {
        val text = calls.first().describe()
        assertTrue("mcp:srv/search_issues" in text && "LoginSpec" in text, text)
    }
}
