package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2WorkflowState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Antagonist's resting body: a required agent's presence, not a stage, a host or a takeover. */
class SpatialAntagonistBodyTest {
    private val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, H2g2WorkflowState.Pending, SpatialForm.Nucleus)
    private val worm = SpatialCreature(SPATIAL_ANTAGONIST_ID, "Antagonist", null, SpatialPoint(3f, -2f, 0f), spatialSeed(SPATIAL_ANTAGONIST_ID),
        H2g2WorkflowState.Pending, SpatialForm.Antagonist)

    @Test
    fun theBodyIsInTheFrameAsItsOwnIdentityAndMeshesToFiniteVolume() {
        val scene = SpatialHiveScene("run", "workflow", queen, listOf(worm), emptyList(), SpatialMemoryProjection(emptyList(), emptyList()))
        val frame = scene.renderFrame(SpatialTissueJournal("run"))
        val body = frame.bodies.single { it.id == SPATIAL_ANTAGONIST_ID }
        assertEquals("Antagonist", body.form)
        assertEquals(SpatialPoint(3f, -2f, 0f), body.position)
        assertEquals(.5f, body.radius)
        val data = SpatialRenderFrame(listOf(body), emptyList(), emptyList()).triangles()
        assertTrue(data.isNotEmpty() && data.size % 48 == 0)
        assertTrue(data.all(Float::isFinite))
        // It lies in a coil about its own site, nowhere near the queen's origin.
        val xs = (0 until data.size step 16).map { data[it] }
        assertTrue(xs.min() > -1.5f && xs.max() > 4.5f, "x from ${xs.min()} to ${xs.max()}")
        // A glossy black body; pale enamel fangs.
        val materials = (0 until data.size step 16).map { Triple(data[it + 13], data[it + 14], data[it + 15]) }.toSet()
        assertTrue(Triple(.14f, .04f, 0f) in materials, "glossy black body")
        assertTrue(Triple(.3f, .1f, 0f) in materials, "pale enamel fangs")
    }

    @Test
    fun theBodyIsPickableByItsIdentityButIsNotATask() {
        val frame = SpatialRenderFrame(listOf(SpatialRenderBody(SPATIAL_ANTAGONIST_ID, SpatialPoint.Origin, 1, "Antagonist", "Pending", 0f, .5f)),
            emptyList(), emptyList())
        assertTrue(frame.accepts(SpatialRenderInput("agent", SPATIAL_ANTAGONIST_ID)))
        assertTrue(SPATIAL_ANTAGONIST_ID.startsWith("role:")) // never the id of a task or a host
    }

    @Test
    fun theAntagonistHasNoTissueOfItsOwn() {
        val creature = SpatialCreature("a", "A", null, SpatialPoint(2f, 0f, 0f), 5, H2g2WorkflowState.Pending, SpatialForm.Creature)
        val scene = SpatialHiveScene("run", "workflow", queen, listOf(creature, worm), emptyList(), SpatialMemoryProjection(emptyList(), emptyList()))
        val grown = growSpatialTissue(SpatialTissueJournal("run"), "v1", scene)
        assertTrue(grown.branches.isNotEmpty())
        assertTrue(grown.branches.none { it.from.organismId == SPATIAL_ANTAGONIST_ID || it.to.organismId == SPATIAL_ANTAGONIST_ID })
        // A journal saved before the ruling: the branch to the worm, and one grown from it, are not drawn.
        fun anchor(id: String?, branch: Long? = null) = SpatialTissueAnchor(SpatialPoint.Origin, organismId = id, branchId = branch)
        val old = listOf(
            SpatialTissueBranch(1, anchor("queen"), anchor("a"), SpatialGrowthStyle.Neural, listOf(SpatialPoint.Origin, SpatialPoint(1f, 0f, 0f))),
            SpatialTissueBranch(2, anchor("queen"), anchor(SPATIAL_ANTAGONIST_ID), SpatialGrowthStyle.Neural, listOf(SpatialPoint.Origin, SpatialPoint(3f, 0f, 0f))),
            SpatialTissueBranch(3, anchor(null, 2), anchor("a"), SpatialGrowthStyle.Reticulate, listOf(SpatialPoint(1f, 0f, 0f), SpatialPoint(2f, 0f, 0f))),
        )
        assertEquals(listOf(1L), old.withoutAntagonist().map { it.id })
    }

    @Test
    fun tissueSavedForTheAntagonistIsNeitherGrownFromNorCountsAsOccupied() {
        val creature = SpatialCreature("a", "A", null, SpatialPoint(2f, 0f, 0f), 5, H2g2WorkflowState.Pending, SpatialForm.Creature)
        val scene = SpatialHiveScene("run", "workflow", queen, listOf(creature), emptyList(), SpatialMemoryProjection(emptyList(), emptyList()))
        fun anchor(id: String?, branch: Long? = null) = SpatialTissueAnchor(SpatialPoint.Origin, organismId = id, branchId = branch)
        val saved = SpatialTissueJournal("run", listOf(SpatialGrowthEvent("v0", listOf(
            SpatialTissueBranch(7, anchor("queen"), anchor(SPATIAL_ANTAGONIST_ID), SpatialGrowthStyle.Neural, listOf(SpatialPoint.Origin, SpatialPoint(3f, 0f, 0f))),
            SpatialTissueBranch(8, anchor(null, 7), anchor("a"), SpatialGrowthStyle.Reticulate, listOf(SpatialPoint(3f, 0f, 0f), SpatialPoint(2f, 0f, 0f))),
        ))))
        val grown = growSpatialTissue(saved, "v1", scene)
        val fresh = grown.events.last().branches
        assertTrue(fresh.any { it.to.organismId == "a" }, "the creature reached only through hidden tissue gets tissue of its own")
        assertTrue(fresh.none { it.from.branchId in setOf(7L, 8L) }, "nothing grows from the hidden strands")
        assertTrue(fresh.all { it.id > 8L }, "new ids never collide with the hidden ones")
    }
}

/** The Antagonist's body lies where the run's records put it, and nowhere a takeover the runtime did not grant would. */
class SpatialAntagonistSiteTest {
    private val resting = SpatialPoint(3f, -2f, 0f)
    private val positions = mapOf("a" to SpatialPoint(0f, 5f, 0f), "b" to SpatialPoint(8f, 1f, 2f))
    private val host = com.hereliesaz.geministrator.queen.engineerRole
    private fun task(id: String, status: com.hereliesaz.geministrator.domain.TaskRunStatus, role: com.hereliesaz.geministrator.domain.RoleDefinitionId = host.id) =
        com.hereliesaz.geministrator.queen.qTaskRun(id, status, role = role)

    @Test
    fun itRestsAtItsOwnSiteUntilARunRecordsATakeover() {
        val run = com.hereliesaz.geministrator.queen.qRun(task("a", com.hereliesaz.geministrator.domain.TaskRunStatus.Ready))
        assertEquals(resting, antagonistSite(run, resting, positions))
    }

    @Test
    fun onceGrantedItLiesAgainstTheWorkItWillActForThenTheCreatureItActsFor() {
        val ready = com.hereliesaz.geministrator.domain.TaskRunStatus.Ready
        val granted = com.hereliesaz.geministrator.queen.grantTakeover(
            com.hereliesaz.geministrator.queen.qRun(task("a", ready), task("b", ready)), host,
            com.hereliesaz.geministrator.domain.TakeoverApprover.Queen, "p", 1,
        )!!
        // Granted, nothing passed yet: against the first of the role's unstarted work.
        val a = positions.getValue("a")
        assertEquals(SpatialPoint(a.x + ANTAGONIST_HOST_OFFSET.x, a.y + ANTAGONIST_HOST_OFFSET.y, a.z + ANTAGONIST_HOST_OFFSET.z), antagonistSite(granted, resting, positions))
        // Work has passed to the Antagonist: it lies against the creature it is actually acting for.
        val acting = granted.copy(taskRuns = mapOf(
            com.hereliesaz.geministrator.domain.TaskDefinitionId("a") to task("a", com.hereliesaz.geministrator.domain.TaskRunStatus.Completed),
            com.hereliesaz.geministrator.domain.TaskDefinitionId("b") to task("b", com.hereliesaz.geministrator.domain.TaskRunStatus.Running, com.hereliesaz.geministrator.domain.BuiltInRoles.Antagonist.id),
        ))
        val b = positions.getValue("b")
        assertEquals(SpatialPoint(b.x + ANTAGONIST_HOST_OFFSET.x, b.y + ANTAGONIST_HOST_OFFSET.y, b.z + ANTAGONIST_HOST_OFFSET.z), antagonistSite(acting, resting, positions))
        // A creature the scene does not hold leaves it at rest rather than somewhere invented.
        assertEquals(resting, antagonistSite(granted, resting, emptyMap()))
    }

    @Test
    fun eachAntagonistHasItsOwnBodyAndTheTissueOfItsOwnCase() {
        val ready = com.hereliesaz.geministrator.domain.TaskRunStatus.Ready
        val architect = com.hereliesaz.geministrator.domain.BuiltInRoles.Architect
        var run = com.hereliesaz.geministrator.queen.qRun(task("a", ready), task("b", ready, architect.id))
        run = com.hereliesaz.geministrator.queen.withAttack(run, host.id, com.hereliesaz.geministrator.domain.AntagonistStage.Auditing, 5)
        run = com.hereliesaz.geministrator.queen.withAttack(run, architect.id, com.hereliesaz.geministrator.domain.AntagonistStage.Assessing, 5, seat = 1)
        val link = SpatialConnection("a", "b", com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind.Transfer, false)
        assertEquals(listOf(0, 1), attackedTissues(run, listOf(link), positions).map { it.seat })
        assertEquals(SPATIAL_ANTAGONIST_ID, antagonistBodyId(0))
        assertTrue(antagonistBodyId(1) != antagonistBodyId(0))
    }

    private fun linked(stage: com.hereliesaz.geministrator.domain.AntagonistStage?): Pair<com.hereliesaz.geministrator.domain.WorkflowRun, List<SpatialConnection>> {
        val ready = com.hereliesaz.geministrator.domain.TaskRunStatus.Ready
        var run = com.hereliesaz.geministrator.queen.qRun(task("a", ready), task("b", ready))
        if (stage != null) run = com.hereliesaz.geministrator.queen.withAttack(run, host.id, stage, 5)
        val link = SpatialConnection("a", "b", com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind.Transfer, false)
        return run to listOf(link)
    }

    @Test
    fun whileItAuditsItAttacksTheTissueAndOnceTheQueenHearsItBurrowsIntoIt() {
        val auditing = linked(com.hereliesaz.geministrator.domain.AntagonistStage.Auditing)
        val assessing = linked(com.hereliesaz.geministrator.domain.AntagonistStage.Assessing)
        val tissueAuditing = attackedTissues(auditing.first, auditing.second, positions).single()
        assertEquals(com.hereliesaz.geministrator.domain.AntagonistStage.Auditing, tissueAuditing.stage)
        val middle = tissuePoint(tissueAuditing, positions)!!
        // Attacking: lying over the tissue. Burrowed: in it. Neither enters either creature.
        assertEquals(middle + ANTAGONIST_ATTACK_OFFSET, antagonistSite(auditing.first, resting, positions, tissueAuditing))
        val tissueAssessing = attackedTissues(assessing.first, assessing.second, positions).single()
        assertEquals(middle, antagonistSite(assessing.first, resting, positions, tissueAssessing))
        // With no case recorded, or no tissue to be at, it stays where it rests.
        val none = linked(null)
        assertEquals(emptyList(), attackedTissues(none.first, none.second, positions))
        assertEquals(resting, antagonistSite(none.first, resting, positions, null))
        assertEquals(emptyList(), attackedTissues(auditing.first, emptyList(), positions))
    }

    @Test
    fun theAttackedTissueIsDrawnInflamedThenSwollenAndOnlyThatOne() {
        val creature = { id: String, at: SpatialPoint -> SpatialCreature(id, id, null, at, 1, H2g2WorkflowState.Pending, SpatialForm.Creature) }
        val links = listOf(
            SpatialConnection("a", "b", com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind.Transfer, false),
            SpatialConnection("b", "queen", com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind.Transfer, false),
        )
        fun kinds(stage: com.hereliesaz.geministrator.domain.AntagonistStage?): List<String> {
            val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, H2g2WorkflowState.Pending, SpatialForm.Nucleus)
            val scene = SpatialHiveScene("run", "wf", queen, listOf(creature("a", SpatialPoint(0f, 5f, 0f)), creature("b", SpatialPoint(8f, 1f, 2f))), links,
                SpatialMemoryProjection(emptyList(), emptyList()), listOfNotNull(stage?.let { SpatialAttackedTissue("a", "b", it) }))
            return scene.renderFrame(SpatialTissueJournal("run")).cords.filter { it.kind != "Memory" }.map { it.kind }
        }
        assertEquals(listOf("Dependency", "Dependency"), kinds(null))
        assertEquals(listOf("Attacked", "Dependency"), kinds(com.hereliesaz.geministrator.domain.AntagonistStage.Auditing))
        assertEquals(listOf("Burrowed", "Dependency"), kinds(com.hereliesaz.geministrator.domain.AntagonistStage.Assessing))
    }
}
