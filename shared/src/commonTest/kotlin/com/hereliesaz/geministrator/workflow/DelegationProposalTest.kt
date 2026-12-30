package com.hereliesaz.geministrator.workflow

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DelegationProposalTest {
    private val good = "PROPOSE-STEP reviewer\nTITLE Check the migration\nRead the migration and list what could lose data."

    @Test
    fun onlyTheExactFormIsAProposalAndNothingElseBecomesOne() {
        val parsed = requireNotNull(ParsedDelegation.parse(good))
        assertEquals(ParsedDelegation("reviewer", "Check the migration", "Read the migration and list what could lose data."), parsed)
        assertNull(ParsedDelegation.parse("PROPOSE-STEP reviewer\nCheck the migration"), "no TITLE line")
        assertNull(ParsedDelegation.parse("PROPOSE-STEP reviewer\nTITLE \nBody"), "empty title")
        assertNull(ParsedDelegation.parse("PROPOSE-STEP reviewer\nTITLE T"), "no objective")
        assertNull(ParsedDelegation.parse("PROPOSE-STEP bad role\nTITLE T\nBody"))
        assertNull(ParsedDelegation.parse("PROPOSE-STEP reviewer\nTITLE ${"x".repeat(61)}\nBody"))
        assertNull(ParsedDelegation.parse("PROPOSE-STEP reviewer\nTITLE T\n${"y".repeat(601)}"))
        assertNull(ParsedDelegation.parse("PEER Proposal reviewer\nPlease do this work"), "a peer note is not a proposal")
        assertNull(ParsedDelegation.parse("CONSULT reviewer\nPlease do this work"))
    }

    @Test
    fun aProposalIsBoundedDeduplicatedRedactedAndNeverFromARoleToItself() {
        val box = DelegationProposalBox()
        val parsed = requireNotNull(ParsedDelegation.parse(good))
        assertFalse(box.submit("p", "r", "reviewer", parsed), "a role cannot propose work for itself")
        assertTrue(box.submit("p", "r", "architect", parsed))
        assertFalse(box.submit("p", "r", "architect", parsed), "the same proposal is not added twice")
        assertEquals(1, box.pending.value.size)
        val key = "sk-" + "a".repeat(40)
        assertTrue(box.submit("p", "r", "architect", ParsedDelegation("reviewer", "Use $key", "Body")))
        assertFalse(box.pending.value.any { it.title.contains(key) })
        repeat(20) { box.submit("p", "r", "architect", ParsedDelegation("reviewer", "T$it", "Body")) }
        assertEquals(DelegationProposalBox.MAX_PENDING, box.pending.value.size)
        val id = box.pending.value.first().id
        box.markProblem(id, "Nope")
        assertEquals("Nope", box.get(id)?.problem)
        box.remove(id)
        assertNull(box.get(id))
        box.clear()
        assertTrue(box.pending.value.isEmpty())
    }

    @Test
    fun aProposedStepWaitsForItsProposerOnlyWhenItUsesWhatTheProposerMade() {
        val ground = ProposalGround("draft-schema", "Draft the schema", listOf("Design the tables in db/schema.sql for 40 users.", "Use UserStore."))
        fun waits(objective: String) = ground.dependencyOf(ParsedDelegation("reviewer", "Check it", objective))
        // Only ordinary words, or things the proposer was itself told of: nothing of the proposer's own work is needed.
        assertNull(waits("Read the tables and list what could lose data."))
        assertNull(waits("Check that schema.sql holds 40 users, e.g. through UserStore."))
        // A name that was nowhere in what the proposer was given can only come from its own work.
        assertEquals("draft-schema", waits("Check the foreign keys of account_links."))
        assertEquals("draft-schema", waits("Check db/migrations/002_links.sql."))
        // Naming the step itself is asking for its work.
        assertEquals("draft-schema", waits("Compare the result of Draft the schema with the plan."))
        assertEquals("draft-schema", waits("Review draft-schema."))
    }
}
