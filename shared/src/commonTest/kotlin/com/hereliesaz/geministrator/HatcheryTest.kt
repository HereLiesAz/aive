package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.RoleAuthority
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.effectiveTokenBudget
import com.hereliesaz.geministrator.domain.RoleSurface
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.domain.effectiveAllowedTools
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.promptInstructions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HatcheryTest {
    private val engineer = BuiltInRoles.ImplementationEngineer
    private val qa = BuiltInRoles.QaEngineer.copy(preferredProviderId = AgentProviderId("b"))

    private fun run(status: WorkflowRunStatus, vararg tasks: Pair<String, RoleDefinition>) = WorkflowRun(
        id = WorkflowRunId("r1"),
        projectId = ProjectId("p"),
        workflowDefinitionId = WorkflowDefinitionId("w"),
        objective = "o",
        status = status,
        taskRuns = tasks.associate { (t, role) ->
            TaskDefinitionId(t) to TaskRun(TaskRunId("r-$t"), TaskDefinitionId(t), TaskRunStatus.Completed, assignedRoleId = role.id)
        },
        createdAtEpochMillis = 1,
        updatedAtEpochMillis = 1,
    )

    /** Test evidence names the actual session, not the role's preferred source. */
    private fun observed(source: WorkflowRun, roles: List<RoleDefinition>): WorkflowRun = source.copy(
        roleSnapshot = roles,
        taskRuns = source.taskRuns.mapValues { (id, task) ->
            task.copy(assignedProviderId = AgentProviderId("a"), providerRunId = ProviderRunId("session-${id.value}"))
        },
    )

    private fun evidence(source: WorkflowRun) = source.taskRuns.values.map { task ->
        ProviderUsageRecorded(source.id, task.taskDefinitionId, requireNotNull(task.assignedProviderId),
            requireNotNull(task.providerRunId), model = "shared-model", modelConsistent = true, occurredAtEpochMillis = 2L)
    }

    @Test
    fun aClearedRunRecombinesTheTwoThatDidTheMostWork() {
        val compatible = qa.copy(instructions = engineer.instructions, keeperInstructions = engineer.keeperInstructions)
        val roster = listOf(engineer, compatible)
        val source = observed(run(WorkflowRunStatus.Completed, "a" to engineer, "b" to engineer, "c" to compatible), roster)
        val child = assertNotNull(hatchFromRun(source, roster, reports = evidence(source)))
        assertEquals(listOf(engineer.id, qa.id), child.parents)
        assertEquals("hatch-r1", child.id.value)
        assertEquals(AgentProviderId("b"), child.preferredProviderId)
        assertEquals(engineer.capabilitiesRequired + qa.capabilitiesRequired, child.capabilitiesRequired)
        assertFalse(child.enabled)
    }

    @Test
    fun oneContributorHatchesAClone() {
        val child = assertNotNull(hatchFromRun(run(WorkflowRunStatus.Completed, "a" to engineer), listOf(engineer)))
        assertEquals(listOf(engineer.id), child.parents)
        assertEquals(engineer.instructions, child.instructions)
    }

    @Test
    fun functionalMutationChangesTheActualPromptWithoutChangingAuthority() {
        val source = run(WorkflowRunStatus.Completed, "a" to engineer)
            .copy(id = WorkflowRunId("mutation-58"))
        val variant = assertNotNull(hatchFromRun(source, listOf(engineer)))
        assertEquals(engineer.instructions + "\n\nWhen otherwise comparable approaches are available within the assigned scope, favor reversible choices and identify material trade-offs.", variant.instructions)
        assertEquals(variant.instructions, variant.promptInstructions())
        assertEquals(engineer.authorities, variant.authorities)
        assertEquals(engineer.capabilitiesRequired, variant.capabilitiesRequired)
        assertEquals(engineer.surfaces, variant.surfaces)
        assertEquals(engineer.toolCeiling, variant.toolCeiling)
        assertEquals(engineer.keeperInstructions, variant.keeperInstructions)
        assertEquals(engineer.preferredProviderId, variant.preferredProviderId)
        assertFalse(variant.enabled)
        assertEquals(listOf(engineer.id), variant.parents)
        assertEquals(variant, hatchFromRun(source, listOf(engineer)))
        assertEquals(70, configurationKinship(engineer, "p", variant, "p", "m", "m"))
    }

    @Test
    fun highEchoIncreasesTheChanceButNeverForcesMutation() {
        val source = run(WorkflowRunStatus.Completed, "a" to engineer)
            .copy(id = WorkflowRunId("mutation-0"))
        assertEquals(engineer.instructions, assertNotNull(hatchFromRun(source, listOf(engineer))).instructions)
        val high = assertNotNull(hatchFromRun(source, listOf(engineer), mapOf(engineer.id to 6_000)))
        kotlin.test.assertNotEquals(engineer.instructions, high.instructions)
        val noDraw = source.copy(id = WorkflowRunId("mutation-1"))
        assertEquals(engineer.instructions, assertNotNull(hatchFromRun(noDraw, listOf(engineer),
            mapOf(engineer.id to 10_000))).instructions)
        val historical = source.copy(roleSnapshot = listOf(engineer))
        val edited = engineer.copy(instructions = "Later roster edit")
        assertEquals(high, hatchFromRun(historical, listOf(edited), mapOf(engineer.id to 6_000)))
    }

    @Test
    fun echoAddsToTheGeneratorsAmountOfMutation() {
        assertEquals(listOf(200, 350, 500, 800, 800), listOf(0, 1_500, 3_000, 6_000, 10_000).map(::mutationChance))
    }

    @Test
    fun parentsMoreThanSixtyPercentAlikeHaveMoreMutatedChildren() {
        assertEquals(listOf(0, 0, 150, 1_500, 3_000, 6_000), listOf(0, 60, 61, 70, 80, 100).map(::inbreedingEcho))
        // The same run with no Echo known for either parent: this draw needs a 3.06% chance.
        fun pairWith(partner: RoleDefinition): Pair<WorkflowRun, List<RoleDefinition>> {
            val roster = listOf(engineer, partner)
            return observed(run(WorkflowRunStatus.Completed, "a" to engineer, "b" to partner), roster)
                .copy(id = WorkflowRunId("mutation-0")) to roster
        }
        fun match(partner: RoleDefinition) = pairWith(partner).let { (source, roster) ->
            hatchMatches(source, roster, evidence(source)).values.single()
        }
        fun childOf(partner: RoleDefinition) = pairWith(partner).let { (source, roster) ->
            assertNotNull(hatchFromRun(source, roster, reports = evidence(source)))
        }
        // The engineer's own child is the engineer: every gene. A stranger on the same Source and model, permitted
        // nothing and born of another, shares three genes of five.
        val kin = engineer.copy(id = com.hereliesaz.geministrator.domain.RoleDefinitionId("twin"),
            instructions = "Something else entirely.", parents = listOf(engineer.id))
        val stranger = engineer.copy(id = com.hereliesaz.geministrator.domain.RoleDefinitionId("twin"), authorities = emptySet(),
            parents = listOf(com.hereliesaz.geministrator.domain.RoleDefinitionId("other")))
        assertEquals(100, match(kin))
        assertEquals(60, match(stranger))
        assertFalse(childOf(kin).instructions in setOf(engineer.instructions + "\n\n" + kin.instructions,
            kin.instructions + "\n\n" + engineer.instructions))
        assertEquals(engineer.instructions, childOf(stranger).instructions)
    }

    @Test
    fun instructionsAreNotGenesAndUnreportedModelsLeaveTheMatchUnknown() {
        val twin = engineer.copy(id = com.hereliesaz.geministrator.domain.RoleDefinitionId("twin"))
        val other = twin.copy(instructions = "Something else entirely.", keeperInstructions = "Be brief.")
        for (partner in listOf(twin, other)) {
            val roster = listOf(engineer, partner)
            val source = observed(run(WorkflowRunStatus.Completed, "a" to engineer, "b" to partner), roster)
            assertEquals(listOf(100), hatchMatches(source, roster, evidence(source)).values.toList())
            assertEquals(emptyMap(), hatchMatches(source, roster, emptyList()))
        }
    }

    @Test
    fun toolMutationOnlyNarrowsANonemptyCeiling() {
        val parent = engineer.copy(toolCeiling = listOf("read", "search"))
        val source = run(WorkflowRunStatus.Completed, "a" to parent).copy(id = WorkflowRunId("tool-17"))
        val child = assertNotNull(hatchFromRun(source, listOf(parent)))
        assertEquals(listOf("read"), child.toolCeiling)
        assertEquals(listOf("read"), effectiveAllowedTools(listOf("read", "search", "write"), child.toolCeiling))
        val single = parent.copy(toolCeiling = listOf("read"))
        assertEquals(listOf("read"), assertNotNull(hatchFromRun(source, listOf(single))).toolCeiling)
        assertEquals(emptyList<String>(), assertNotNull(hatchFromRun(source, listOf(engineer))).toolCeiling)
        assertFalse(child.enabled)
    }

    @Test
    fun modelSourceMutationRequiresDistinctObservedAndStillConfiguredModels() {
        val a = AgentProviderId("a")
        val b = AgentProviderId("b")
        val parent = engineer.copy(preferredProviderId = a)
        val source = run(WorkflowRunStatus.Completed, "a" to parent, "b" to parent).let { original ->
            original.copy(id = WorkflowRunId("source-14"), taskRuns = original.taskRuns.mapValues { (id, task) ->
                task.copy(assignedProviderId = AgentProviderId(id.value), providerRunId = ProviderRunId("session-${id.value}"))
            })
        }
        val reports = source.taskRuns.values.map { task ->
            ProviderUsageRecorded(source.id, task.taskDefinitionId, requireNotNull(task.assignedProviderId),
                requireNotNull(task.providerRunId), model = "model-${task.taskDefinitionId.value}", modelConsistent = true,
                occurredAtEpochMillis = 2L)
        }
        val configured = mapOf(a to "model-a", b to "model-b")
        val child = assertNotNull(hatchFromRun(source, listOf(parent), reports = reports, configuredModels = configured))
        assertEquals(b, child.preferredProviderId)
        assertEquals(parent.authorities, child.authorities)
        assertFalse(child.enabled)
        assertEquals(a, assertNotNull(hatchFromRun(source, listOf(parent), configuredModels = configured)).preferredProviderId)
        assertEquals(a, assertNotNull(hatchFromRun(source, listOf(parent), reports = reports,
            configuredModels = mapOf(a to "model-a", b to "new-model"))).preferredProviderId)
        val stale = reports.map { if (it.providerId == b) it.copy(providerRunId = ProviderRunId("old")) else it }
        assertEquals(a, assertNotNull(hatchFromRun(source, listOf(parent), reports = stale,
            configuredModels = configured)).preferredProviderId)
    }

    @Test
    fun aPairIsBornWithoutKnownKinshipAndWithCeilingsThatShareNothing() {
        val clone = engineer.copy(id = com.hereliesaz.geministrator.domain.RoleDefinitionId("clone"))
        val roster = listOf(engineer, clone)
        val source = observed(run(WorkflowRunStatus.Completed, "a" to engineer, "b" to clone), roster)
        val reports = evidence(source)
        val child = assertNotNull(hatchFromRun(source, roster, reports = reports))
        assertEquals(engineer.instructions, child.instructions) // identical inherited instructions are not doubled
        assertEquals(child.parents, assertNotNull(hatchFromRun(source, roster)).parents)
        assertEquals(child.parents, assertNotNull(hatchFromRun(source, roster, reports = reports.dropLast(1))).parents)
        val a = engineer.copy(toolCeiling = listOf("read"))
        val b = clone.copy(toolCeiling = listOf("search"))
        val disjoint = source.copy(roleSnapshot = listOf(a,b))
        // Nothing in common leaves the first parent's ceiling ("clone" sorts first): never an empty one, which would mean no ceiling.
        assertEquals(listOf("search"), assertNotNull(hatchFromRun(disjoint, disjoint.roleSnapshot, reports = reports)).toolCeiling)
    }

    @Test
    fun unlikeParentsAreNeverRefusedAndLikenessDoesNotChooseThePair() {
        val unlike = engineer.copy(id = com.hereliesaz.geministrator.domain.RoleDefinitionId("unlike"),
            instructions = "Another approach")
        val clone = engineer.copy(id = com.hereliesaz.geministrator.domain.RoleDefinitionId("zz-clone"))
        val two = listOf(engineer, unlike)
        val source = observed(run(WorkflowRunStatus.Completed, "a" to engineer, "b" to unlike), two)
        val reports = evidence(source).map { it.copy(model = "model-${it.taskDefinitionId.value}") }
        assertEquals(setOf(40), hatchKinships(source, two, reports).values.toSet())
        assertEquals(setOf(60), hatchMatches(source, two, reports).values.toSet())
        val hybrid = assertNotNull(hatchFromRun(source, two, reports = reports))
        assertEquals(setOf(engineer.id, unlike.id), hybrid.parents.toSet())
        assertFalse(hybrid.enabled)
        // The clone is the engineer's nearest kin, but the unlike one did more of the work.
        val three = listOf(engineer, unlike, clone)
        val busy = observed(run(WorkflowRunStatus.Completed, "a" to engineer, "b" to engineer, "c" to engineer,
            "d" to unlike, "e" to unlike, "f" to clone), three)
        val pair = assertNotNull(hatchFromRun(busy, three, reports = evidence(busy)))
        assertEquals(listOf(engineer.id, unlike.id), pair.parents.take(2))
    }

    @Test
    fun budgetsUseParentalMedianAndTheFirstParentKeepsAContestedSurface() {
        val solo = assertNotNull(hatchFromRun(run(WorkflowRunStatus.Completed, "a" to engineer), listOf(engineer)))
        assertEquals(engineer.effectiveTokenBudget(), solo.geneticTokenCap)
        assertNull(solo.tokenBudget)
        assertEquals(engineer.effectiveTokenBudget(), solo.effectiveTokenBudget())
        val a = engineer.copy(tokenBudget = 900L)
        val b = engineer.copy(id = com.hereliesaz.geministrator.domain.RoleDefinitionId("second"), tokenBudget = 400L)
        val source = observed(run(WorkflowRunStatus.Completed, "a" to a, "b" to b), listOf(a,b))
        val child = assertNotNull(hatchFromRun(source, listOf(a,b), reports = evidence(source)))
        assertNull(child.tokenBudget)
        assertEquals(650L, child.geneticTokenCap)
        assertEquals(650L, child.effectiveTokenBudget())
        assertEquals(900L, child.copy(tokenBudget = 900L).effectiveTokenBudget())
        val first = a.copy(surfaces = listOf(RoleSurface.Flowchart("diagram", source = "graph TD; A-->B")))
        val second = b.copy(surfaces = listOf(RoleSurface.Flowchart("diagram", source = "graph TD; C-->D")))
        val conflict = source.copy(roleSnapshot = listOf(first,second))
        assertEquals(first.surfaces, assertNotNull(hatchFromRun(conflict, conflict.roleSnapshot, reports = evidence(conflict))).surfaces)
    }

    @Test
    fun medianHandlesOddTotalsUnlimitedParentsAndLargeCaps() {
        assertEquals(650L, medianParentalCap(900L, 400L))
        assertEquals(650L, medianParentalCap(400L, 901L))
        assertEquals(900L, medianParentalCap(null, 900L))
        assertEquals(400L, medianParentalCap(400L, null))
        assertNull(medianParentalCap(null, null))
        assertEquals(Long.MAX_VALUE - 1L, medianParentalCap(Long.MAX_VALUE, Long.MAX_VALUE - 2L))
    }

    @Test
    fun aRunThatHasNotClearedHatchesNothing() {
        assertNull(hatchFromRun(run(WorkflowRunStatus.Failed, "a" to engineer), listOf(engineer)))
    }

    @Test
    fun actualHatchedConfigurationsExpressFunctionalInheritanceWithoutNewAuthority() {
        val parent=assertNotNull(spatialAgentGenome(engineer))
        val clone=assertNotNull(hatchFromRun(run(WorkflowRunStatus.Completed,"a" to engineer),listOf(engineer)))
        assertEquals(parent,spatialAgentGenome(clone))
        val compatible = qa.copy(instructions = engineer.instructions, keeperInstructions = engineer.keeperInstructions)
        val roster = listOf(engineer, compatible)
        val source = observed(run(WorkflowRunStatus.Completed,"a" to engineer,"b" to engineer,"c" to compatible), roster)
        val hybrid = assertNotNull(hatchFromRun(source, roster, reports = evidence(source)))
        val genes=assertNotNull(spatialAgentGenome(hybrid))
        assertEquals(SpatialCellSignal.Excitatory,genes.pigment)
        assertEquals(SpatialCellSignal.Inhibitory,genes.accent)
        assertEquals(engineer.authorities,hybrid.authorities)
        assertFalse(hybrid.enabled)
        kotlin.test.assertNotEquals(parent.configurationSeed,genes.configurationSeed)
    }

    @Test
    fun cosmeticLociUseWholeParentPartsAndIncrementFromTheDeepestParent() {
        val anatomy = com.hereliesaz.geministrator.domain.CreatureAnatomy(21, 13, 14, generation = 4)
        val parent = engineer.copy(inheritedAnatomy = anatomy)
        val child = assertNotNull(hatchFromRun(run(WorkflowRunStatus.Completed, "a" to parent), listOf(parent)))
            .withInheritedAnatomy(mapOf(parent.id to parent))
        assertEquals(anatomy.copy(generation = 5), child.inheritedAnatomy)
        assertEquals(21, assertNotNull(spatialAgentGenome(child)).bodySeed)

        val second = qa.copy(inheritedAnatomy = anatomy.copy(tendrils = 8, generation = 1))
        val third = qa.copy(id = com.hereliesaz.geministrator.domain.RoleDefinitionId("third"),
            inheritedAnatomy = anatomy.copy(tail = 7, generation = 9))
        val hybrid = child.copy(parents = listOf(parent.id, second.id, third.id), inheritedAnatomy = null)
        val roster = listOf(parent, second, third).associateBy { it.id }
        val mixed = hybrid.withInheritedAnatomy(roster)
        assertEquals(anatomy.copy(tendrils = 8, tail = 7, generation = 10), mixed.inheritedAnatomy)
        assertEquals(spatialAgentGenome(mixed), spatialLineageGenomes(roster + (hybrid.id to hybrid))[hybrid.id])
    }

    /** Kinship 80 with the engineer, so not a near-clone; their genes match 100%, since capabilities are not genes. */
    private val partner = engineer.copy(id = com.hereliesaz.geministrator.domain.RoleDefinitionId("partner"),
        capabilitiesRequired = engineer.capabilitiesRequired + AgentCapability.Testing)
    private val extra = engineer.copy(
        id = com.hereliesaz.geministrator.domain.RoleDefinitionId("extra"),
        instructions = "Extra approach",
        capabilitiesRequired = engineer.capabilitiesRequired + AgentCapability.Research,
        surfaces = listOf(RoleSurface.Flowchart("extra-diagram", source = "graph TD; X-->Y")),
        preferredProviderId = AgentProviderId("z"),
    )

    /** engineer and partner did the most work; [third] also did completed work in the same run. */
    private fun withThird(n: Int, third: RoleDefinition): Pair<WorkflowRun, List<RoleDefinition>> {
        val roster = listOf(engineer, partner, third)
        val source = observed(run(WorkflowRunStatus.Completed, "a" to engineer, "b" to partner, "c" to third,
            "d" to engineer, "e" to partner), roster)
            .copy(id = WorkflowRunId("r$n"))
        return source to roster
    }

    @Test
    fun anAdditionalContributorGivesExactlyOneFunctionalLocusAndNoAuthority() {
        val loci = mutableSetOf<String>()
        for (n in 1..60) {
            val (source, roster) = withThird(n, extra)
            val reports = evidence(source)
            val grown = assertNotNull(hatchFromRun(source, roster, reports = reports))
            // The same run without the third contributor's work is the pair alone.
            val pair = assertNotNull(hatchFromRun(source.copy(taskRuns = source.taskRuns - TaskDefinitionId("c")), roster, reports = reports))
            assertEquals(listOf(engineer.id, partner.id), pair.parents)
            // All four loci would add something here, so the contributor always becomes a parent.
            assertEquals(listOf(engineer.id, partner.id, extra.id), grown.parents)
            assertEquals(pair.authorities, grown.authorities)
            assertEquals(pair.toolCeiling, grown.toolCeiling)
            assertFalse(grown.enabled)
            val changed = listOfNotNull(
                "instructions".takeIf { "Extra approach" in grown.instructions && "Extra approach" !in pair.instructions },
                "capabilities".takeIf { grown.capabilitiesRequired != pair.capabilitiesRequired },
                "surfaces".takeIf { grown.surfaces != pair.surfaces },
                "source".takeIf { grown.preferredProviderId != pair.preferredProviderId },
            )
            assertEquals(1, changed.size, "run r$n gave $changed")
            loci += changed
            assertEquals(grown, hatchFromRun(source, roster, reports = reports)) // retrying a hatch gives the same child
        }
        assertEquals(setOf("instructions", "capabilities", "surfaces", "source"), loci)
    }

    @Test
    fun anAntagonistOrAnUnauthorisedContributorIsNotAParent() {
        val antagonist = extra.copy(id = com.hereliesaz.geministrator.domain.RoleDefinitionId("antagonist"), name = "Antagonist")
        for (n in 1..20) {
            val (source, roster) = withThird(n, antagonist)
            assertEquals(listOf(engineer.id, partner.id), assertNotNull(hatchFromRun(source, roster, reports = evidence(source))).parents)
        }
        // The extra's own completed task needs an authority the pair's child does not hold.
        val needed = RoleAuthority.entries.first { it !in engineer.authorities }
        val demanding = TaskDefinition(id = TaskDefinitionId("c"), name = "c", objective = "Do c", roleId = extra.id,
            requiredRoleAuthority = needed)
        var seenWithoutRequirement = false
        for (n in 1..20) {
            val (source, roster) = withThird(n, extra)
            val restricted = source.copy(definitionSnapshot = WorkflowDefinition(WorkflowDefinitionId("w"), "w", tasks = listOf(demanding)))
            assertEquals(listOf(engineer.id, partner.id), assertNotNull(hatchFromRun(restricted, roster, reports = evidence(restricted))).parents)
            if (assertNotNull(hatchFromRun(source, roster, reports = evidence(source))).parents.size == 3) seenWithoutRequirement = true
        }
        kotlin.test.assertTrue(seenWithoutRequirement)
    }

    @Test
    fun aChildOfThreeParentsInheritsEchoFromItsPairAlone() {
        val a = engineer.id
        val b = partner.id
        val c = extra.id
        val alike = mapOf(setOf(a, b) to 100, setOf(a, c) to 50, setOf(b, c) to 50)
        val seed = EchoBirthSeed(WorkflowRunId("r1"), setOf(a, b, c), mapOf(a to 1_000, b to 2_000, c to 9_000), alike, alike)
        assertEquals(9_000, seed.inherited(listOf(a, b, c))) // near-clone pair: their sum and 60 for identical genes; the extra adds nothing
        // What makes a pair inbred is the genes they share, not the configuration that makes them near-clones.
        assertEquals(3_000, seed.copy(matches = alike + (setOf(a, b) to 60)).inherited(listOf(a, b, c)))
        assertNull(seed.copy(matches = emptyMap()).inherited(listOf(a, b, c)))
        val distant = seed.copy(kinships = alike + (setOf(a, b) to 40), matches = alike + (setOf(a, b) to 40))
        assertEquals(12_000 / 12, distant.inherited(listOf(a, b, c))) // a quarter of the contributors' mean
        assertNull(seed.copy(kinships = emptyMap()).inherited(listOf(a, b, c)))
    }

    @Test
    fun theAntagonistIsNeverAParentHoweverItIsNamed() {
        val antagonist = BuiltInRoles.Antagonist
        val renamed = antagonist.copy(name = "Quiet Reader")
        // Alone, it hatches nothing.
        assertNull(hatchFromRun(run(WorkflowRunStatus.Completed, "a" to antagonist), listOf(antagonist)))
        assertNull(hatchFromRun(run(WorkflowRunStatus.Completed, "a" to renamed), listOf(renamed)))
        // Beside others, it is not a contributor: so never a pair member.
        val roster = listOf(engineer, partner, antagonist)
        val source = observed(run(WorkflowRunStatus.Completed, "a" to engineer, "b" to partner, "c" to antagonist), roster)
        assertEquals(listOf(engineer.id, partner.id), hatchContributors(source, roster).map { it.id })
        assertEquals(listOf(engineer.id, partner.id), assertNotNull(hatchFromRun(source, roster, reports = evidence(source))).parents)
    }
}
