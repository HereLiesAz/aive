package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CollectiveSpecialistsTest {
    private fun model(source: String, modelId: String = "model-$source"): QueenModel = object : QueenModel {
        override val uses = listOf(ModelUse(source, modelId, false))
        override suspend fun answer(prompt: String): String = error("Selection must not run inference")
    }

    @Test
    fun selectsRelevantDistinctRolesAndDifferentSourcesDespitePinnedFacilitator() {
        val first = RoleDefinition(RoleDefinitionId("database"), "Database indexing", "database indexing", "")
        val second = RoleDefinition(RoleDefinitionId("database-review"), "Database indexing", "database indexing", "")
        val disabled = first.copy(id = RoleDefinitionId("disabled"), enabled = false)
        val missing = first.copy(id = RoleDefinitionId("missing"), preferredProviderId = AgentProviderId("unlinked"))
        val models = mapOf("a" to model("a"), "b" to model("b"))
        val factory: (String?) -> QueenModel? = { pin ->
            if (pin == null) object : QueenModel {
                override val uses = models.values.flatMap { it.uses }
                override suspend fun answer(prompt: String): String = error("Must not call")
            } else models[pin]
        }
        val result = selectCollectiveSpecialists("database indexing",
            listOf(BuiltInRoles.Orchestrator, disabled, missing, second, first),
            models.getValue("a").uses, factory, emptyMap())
        assertEquals(listOf(first.id, second.id), result.map { it.first.id })
        assertEquals(setOf("a", "b"), result.flatMap { it.second.uses }.map { it.sourceId }.toSet())
    }

    @Test
    fun prefersDifferentConfiguredModelOverAnotherSourceWithSameModel() {
        val first = RoleDefinition(RoleDefinitionId("a"), "Indexing", "indexing", "")
        val second = first.copy(id = RoleDefinitionId("b"))
        val models = linkedMapOf("a" to model("a", "shared"), "b" to model("b", "shared"),
            "c" to model("c", "different"))
        val factory: (String?) -> QueenModel? = { pin ->
            if (pin == null) object : QueenModel {
                override val uses = models.values.flatMap { it.uses }
                override suspend fun answer(prompt: String): String = error("Must not call")
            } else models[pin]
        }
        val result = selectCollectiveSpecialists("indexing", listOf(first, second),
            models.getValue("a").uses, factory, emptyMap())
        assertEquals(listOf("a", "c"), result.map { it.second.uses.single().sourceId })
        val pinned = second.copy(preferredProviderId = AgentProviderId("b"))
        val pinnedResult = selectCollectiveSpecialists("indexing", listOf(first, pinned),
            models.getValue("a").uses, factory, emptyMap())
        assertEquals(listOf("a", "b"), pinnedResult.map { it.second.uses.single().sourceId })
    }

    @Test
    fun relevantExactInstanceGetsOneSlotWithoutDisplacingIndependentExploration() {
        val a = RoleDefinition(RoleDefinitionId("a"), "Indexing", "indexing", "")
        val b = a.copy(id = RoleDefinitionId("b"))
        val experienced = a.copy(id = RoleDefinitionId("z"))
        val pinned = experienced.copy(preferredProviderId = AgentProviderId("other"))
        val first = model("a")
        val other = model("other")
        val pointer = com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch(
            experienced.id.value, specialistInstanceId(experienced, other.uses), 2)
        val fallback = mapOf(a.id.value to first, b.id.value to first, experienced.id.value to other)
        val roster = listOf(a, b, experienced)
        val chosen = selectCollectiveSpecialists("indexing", roster, first.uses, null, fallback, listOf(pointer))
        assertEquals(listOf(experienced.id, a.id), chosen.take(2).map { it.first.id })
        assertEquals("other", chosen.first().second.uses.single().sourceId)
        assertEquals(setOf(a.id, b.id, experienced.id), chosen.map { it.first.id }.toSet())
        val revised = experienced.copy(description = "indexing revised")
        val changed = selectCollectiveSpecialists("indexing", listOf(a, b, revised), first.uses, null, fallback, listOf(pointer))
        assertEquals(listOf(a.id, b.id), changed.take(2).map { it.first.id })
        val repinned = selectCollectiveSpecialists("indexing", listOf(a, b, pinned), first.uses, null, fallback, listOf(pointer))
        assertEquals(listOf(a.id, b.id), repinned.take(2).map { it.first.id })
    }

    @Test
    fun returningExactInstanceCanUseItsPreviousSourceButCannotOverridePin() {
        val role = RoleDefinition(RoleDefinitionId("a"), "Indexing", "indexing", "")
        val a = model("a")
        val b = model("b")
        val factory: (String?) -> QueenModel? = { pin ->
            when (pin) {
                "a" -> a
                "b" -> b
                else -> object : QueenModel {
                    override val uses = a.uses + b.uses
                    override suspend fun answer(prompt: String): String = error("No calls during selection")
                }
            }
        }
        val previous = specialistInstanceId(role, b.uses)
        val result = selectCollectiveSpecialists("indexing", listOf(role), a.uses, factory, emptyMap(),
            returningInstances = setOf(previous))
        assertEquals(b.uses, result.single().second.uses)
        val pinned = role.copy(preferredProviderId = AgentProviderId("a"))
        val changed = selectCollectiveSpecialists("indexing", listOf(pinned), a.uses, factory, emptyMap(),
            returningInstances = setOf(previous))
        assertEquals(a.uses, changed.single().second.uses)
    }

    @Test
    fun explicitPinNeverFallsBackToAnotherSource() {
        val role = BuiltInRoles.Architect.copy(preferredProviderId = AgentProviderId("pinned"))
        val result = selectCollectiveSpecialists("Architecture", listOf(role), model("other").uses,
            { model("other") }, emptyMap())
        assertTrue(result.isEmpty())
    }

    @Test
    fun verifiedSkillBreaksOnlyAnExactRelevanceTie() {
        val a = RoleDefinition(RoleDefinitionId("a"), "Indexing", "indexing", "")
        val b = a.copy(id = RoleDefinitionId("b"))
        val m = model("a")
        val fallback = mapOf("a" to m, "b" to m)
        val pointers = listOf(a, b).map {
            com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch(it.id.value, specialistInstanceId(it, m.uses), 1)
        }
        val plain = selectCollectiveSpecialists("indexing", listOf(a, b), m.uses, null, fallback, pointers)
        assertEquals("a", plain.first().first.id.value)
        val skilled = selectCollectiveSpecialists("indexing", listOf(a, b), m.uses, null, fallback, pointers,
            verifiedSkills = mapOf(specialistInstanceId(b, m.uses) to 3L))
        assertEquals("b", skilled.first().first.id.value)
        assertEquals(2, skilled.size)
    }

    @Test
    fun aFresherPointerBeatsAStaleOneOnlyWhenRelevanceAndSkillTie() {
        val a = RoleDefinition(RoleDefinitionId("a"), "Indexing", "indexing", "")
        val b = a.copy(id = RoleDefinitionId("b"))
        val m = model("a")
        val fallback = mapOf("a" to m, "b" to m)
        val day = 24L * 60 * 60 * 1000
        val now = 1_000 * day
        fun pointers(aAt: Long?, bAt: Long?) = listOf(
            com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch("a", specialistInstanceId(a, m.uses), 1, aAt),
            com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch("b", specialistInstanceId(b, m.uses), 1, bAt),
        )
        val fresh = selectCollectiveSpecialists("indexing", listOf(a, b), m.uses, null, fallback, pointers(now - 200 * day, now - day), nowEpochMillis = now)
        assertEquals("b", fresh.first().first.id.value)
        assertEquals(2, fresh.size)
        // Without a clock, or with unknown ages, nothing is aged and the earlier order stands.
        assertEquals("a", selectCollectiveSpecialists("indexing", listOf(a, b), m.uses, null, fallback, pointers(null, null), nowEpochMillis = now).first().first.id.value)
        // Verified skill still outranks freshness.
        val skilled = selectCollectiveSpecialists("indexing", listOf(a, b), m.uses, null, fallback, pointers(now - 200 * day, now - day),
            verifiedSkills = mapOf(specialistInstanceId(a, m.uses) to 4L), nowEpochMillis = now)
        assertEquals("a", skilled.first().first.id.value)
    }

    @Test
    fun aPointerIsStaleOnlyWhenItsAgeIsKnownAndPastTheHorizon() {
        val m = com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch("a", "x", 1, 100L)
        assertTrue(m.isStale(1_000L, 500L))
        assertTrue(!m.isStale(1_000L, 900L))
        assertTrue(!m.copy(lastEpisodeAtEpochMillis = null).isStale(1_000L, 1L))
    }

    @Test
    fun verifiedSkillCountSumsOnlyMatchingRoleKinds() {
        val id = "e".repeat(64)
        val skills = listOf(
            SpecialistSkill(id, "a:json", 0, 0, 5, 2), SpecialistSkill(id, "a:md", 0, 0, 1, 1),
            SpecialistSkill(id, "ab:json", 0, 0, 1, 9), SpecialistSkill(id, "managed-session", 0, 0, 9, 0),
            SpecialistSkill("f".repeat(64), "a:json", 0, 0, 1, 7))
        assertEquals(3L, verifiedSkillCount(skills, id, "a"))
    }
}
