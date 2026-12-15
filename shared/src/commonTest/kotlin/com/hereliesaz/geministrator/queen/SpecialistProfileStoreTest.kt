package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SpecialistProfileStoreTest {
    @Test
    fun instanceIdentityDistinguishesRoleRevisionModelAndSource() {
        val role = BuiltInRoles.Architect
        val source = ModelUse("provider-a", "model-a", true)
        val first = specialistInstanceId(role, listOf(source))
        assertEquals(first, specialistInstanceId(role.copy(), listOf(source.copy())))
        assertNotEquals(first, specialistInstanceId(role.copy(instructions = "Different revision"), listOf(source)))
        assertNotEquals(first, specialistInstanceId(role, listOf(source.copy(modelId = "model-b"))))
        assertNotEquals(first, specialistInstanceId(role, listOf(source.copy(sourceId = "provider-b"))))
        assertNotEquals(first, specialistInstanceId(BuiltInRoles.Reviewer, listOf(source)))
        assertEquals(64, first.length)
    }

    @Test
    fun actualCallOutcomesSurviveRestartWithoutCountingDeniedCalls() = runTest {
        val settings = MapSettings()
        val first = SpecialistProfileStore(settings) { 100L }
        val specialist = "a".repeat(64)
        val second = "b".repeat(64)
        val facilitator = "c".repeat(64)
        val result = answerCollectively("Question", "", listOf(
            CollectiveVoice("architect", QueenModel { "Actual assessment" }, specialist),
            CollectiveVoice("reviewer", QueenModel { delay(61_000L); "Too late" }, second),
        ), CollectiveVoice("queen", QueenModel { error("Must not be called") }, facilitator),
            observeCall = { voice, outcome -> first.observe(requireNotNull(voice.specialistId), voice.role, outcome) },
        ) { _, calls -> calls < 2 }
        assertEquals(specialist, result.assessments.single().specialistId)
        assertEquals(listOf("reviewer", "queen"), result.unavailable)
        val restarted = SpecialistProfileStore(settings) { 200L }
        val profiles = restarted.profiles().associateBy { it.id }
        assertEquals(setOf(specialist, second), profiles.keys)
        assertEquals(1L, profiles.getValue(specialist).answered)
        assertEquals(1L, profiles.getValue(second).timedOut)
        assertEquals(0L, profiles.getValue(second).failed)
        restarted.observe(specialist, "architect", SpecialistCallOutcome.Empty)
        restarted.observe(specialist, "architect", SpecialistCallOutcome.Failed)
        val updated = restarted.profiles().single { it.id == specialist }
        assertEquals(1L, updated.answered)
        assertEquals(1L, updated.empty)
        assertEquals(1L, updated.failed)
        assertEquals(100L, updated.firstSeen)
        assertEquals(200L, updated.lastSeen)
        restarted.clear()
        assertTrue(first.profiles().isEmpty())
    }

    @Test
    fun managedBindingSurvivesRestartAndRoleRevisionWithoutDoubleCounting() = runTest {
        val settings = MapSettings()
        val role = BuiltInRoles.Architect
        val first = SpecialistProfileStore(settings) { 100L }
        val original = first.bindManaged("session-a", role, "provider-a")
        val restarted = SpecialistProfileStore(settings) { 200L }
        assertEquals(original, restarted.managedIdentity("session-a"))
        val changed = role.copy(instructions = "New revision")
        assertEquals(original, restarted.bindManaged("session-a", changed, "provider-a"))
        assertEquals(original, restarted.bindManaged("session-b", role, "provider-a"))
        assertNotEquals(original, restarted.bindManaged("session-c", changed, "provider-a"))
        assertNotEquals(original, restarted.bindManaged("session-d", role, "provider-b"))
        assertEquals(2L, restarted.profiles().single { it.id == original }.managedSessions)
        assertEquals(0L, restarted.profiles().single { it.id == original }.answered)
        restarted.clear()
        assertEquals(null, first.managedIdentity("session-a"))
    }

    @Test
    fun profilesRetainOnlyTheNewestBoundedInstances() = runTest {
        val store = SpecialistProfileStore(MapSettings()) { 100L }
        repeat(129) { i ->
            store.observe(i.toString(16).padStart(64, '0'), "architect", SpecialistCallOutcome.Answered)
        }
        assertEquals(128, store.profiles().size)
        assertTrue(store.profiles().none { it.id == "0".repeat(64) })
    }

    @Test
    fun relationshipsAreDirectionalDurableAndCountOnlyObservedEvents() = runTest {
        val store = SpecialistProfileStore(MapSettings()) { 7L }
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        store.observeRelationship(a, b, RelationshipEvent.Accepted)
        store.observeRelationship(a, b, RelationshipEvent.Accepted)
        store.observeRelationship(a, b, RelationshipEvent.Acknowledged)
        store.observeRelationship(b, a, RelationshipEvent.Rejected)
        val byPair = store.relationships().associateBy { it.from to it.to }
        assertEquals(listOf(2L, 0L, 0L, 1L), byPair.getValue(a to b).let { listOf(it.accepted, it.rejected, it.uncertain, it.acknowledged) })
        assertEquals(listOf(0L, 1L, 0L, 0L), byPair.getValue(b to a).let { listOf(it.accepted, it.rejected, it.uncertain, it.acknowledged) })
        assertFailsWith<IllegalArgumentException> { store.observeRelationship(a, a, RelationshipEvent.Accepted) }
        assertFailsWith<IllegalArgumentException> { store.observeRelationship("not-an-id", b, RelationshipEvent.Accepted) }
    }

    @Test
    fun skillsCountObservedCompletionsAndStayBounded() = runTest {
        val settings = MapSettings()
        val store = SpecialistProfileStore(settings) { 5L }
        val id = "a".repeat(64)
        store.observeSkill(id, "review")
        store.observeSkill(id, "review", verified = true)
        for (i in 0 until 40) store.observeSkill(id, "kind-$i")
        val skills = SpecialistProfileStore(settings) { 6L }.skills().filter { it.specialist == id }
        assertEquals(16, skills.size)
        assertTrue(skills.none { it.kind == "review" })
        store.observeSkill(id, "review", verified = true)
        val review = store.skills().single { it.kind == "review" }
        assertEquals(1L, review.completed)
        assertEquals(1L, review.verified)
        assertFailsWith<IllegalArgumentException> { store.observeSkill("short", "x") }
    }

    @Test
    fun provisionedIdentityKeepsIdAcrossRoleEdits() = runTest {
        val store = SpecialistProfileStore(MapSettings()) { 1L }
        val first = store.provision("Ada", BuiltInRoles.Architect)
        val second = store.provision(" ada ", BuiltInRoles.Reviewer)
        assertEquals(first.id, second.id)
        assertEquals(BuiltInRoles.Reviewer.id.value, second.roleId)
        assertEquals(1, store.provisioned().size)
        assertEquals(64, first.id.length)
        store.observeSkill(first.id, "review")
        assertEquals(1, store.skills().size)
        assertFailsWith<IllegalArgumentException> { store.provision("  ", BuiltInRoles.Architect) }
    }

    @Test
    fun verifiedSkillKindNamesRoleAndCheckAndIsBounded() = runTest {
        assertEquals("reviewer:json", verifiedSkillKind("reviewer", "json"))
        assertEquals("unassigned:json", verifiedSkillKind(null, "json"))
        assertEquals(64, verifiedSkillKind("r".repeat(100), "json").length)
        val store = SpecialistProfileStore(MapSettings()) { 1L }
        val id = "d".repeat(64)
        store.observeSkill(id, "managed-session")
        store.observeSkill(id, verifiedSkillKind("reviewer", "json"), verified = true)
        val byKind = store.skills().associateBy { it.kind }
        assertEquals(0L, byKind.getValue("managed-session").verified)
        assertEquals(1L, byKind.getValue("reviewer:json").verified)
    }

    @Test
    fun bindingAManagedSessionKeepsSkillsAndProvisionedIdentities() = runTest {
        val store = SpecialistProfileStore(MapSettings()) { 100L }
        val id = "a".repeat(64)
        store.observeSkill(id, "coder:tests", verified = true)
        store.provision("Ada", BuiltInRoles.Architect)
        store.bindManaged("session-1", BuiltInRoles.Architect, "provider-a")
        assertEquals(1, store.skills().size)
        assertEquals(1, store.provisioned().size)
    }

    @Test
    fun aKeeperLimitOnlyNarrowsAndAnUnsetIdentityIsUnchanged() = runTest {
        val id = "b".repeat(64)
        val roleAllows = listOf("read", "search")
        // Unset: exactly as before, including "the whole toolbox".
        assertEquals(roleAllows, narrowAllowedTools(roleAllows, null))
        assertEquals(null, narrowAllowedTools(null, null))
        assertEquals(roleAllows, narrowAllowedTools(roleAllows, IdentityRestriction(id)))
        // No tools: nothing, whatever the role allowed.
        assertEquals(emptyList(), narrowAllowedTools(roleAllows, IdentityRestriction(id, noTools = true)))
        assertEquals(emptyList(), narrowAllowedTools(null, IdentityRestriction(id, noTools = true)))
        // A tool list keeps only what the role also allows: it can never add one.
        assertEquals(listOf("read"), narrowAllowedTools(roleAllows, IdentityRestriction(id, tools = listOf("read", "write"))))
        assertEquals(emptyList(), narrowAllowedTools(roleAllows, IdentityRestriction(id, tools = listOf("write"))))
        assertTrue(narrowAllowedTools(roleAllows, IdentityRestriction(id, tools = listOf("write", "read")))!!.all { it in roleAllows })
    }

    @Test
    fun limitsPersistLiftAndSurviveOtherWritesAndOldBooks() = runTest {
        val settings = MapSettings()
        val store = SpecialistProfileStore(settings) { 100L }
        val id = "c".repeat(64)
        store.restrict(id, noTools = true)
        store.bindManaged("s1", BuiltInRoles.Architect, "provider-a")
        store.observeSkill(id, "k")
        assertEquals(true, SpecialistProfileStore(settings) { 200L }.restriction(id)?.noTools)
        store.restrict(id, noTools = false)
        assertEquals(null, store.restriction(id))
        assertFailsWith<IllegalArgumentException> { store.restrict("short", noTools = true) }
        // A book written before limits existed reads as none.
        val old = MapSettings().also { it.putString("aive.collective.specialists.v1", """{"profiles":[],"bindings":[]}""") }
        assertTrue(SpecialistProfileStore(old) { 1L }.restrictions().isEmpty())
    }
}
