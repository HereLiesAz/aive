package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind
import com.hereliesaz.conveyance.h2g2.H2g2WorkflowState
import com.hereliesaz.geministrator.domain.AntagonistStage
import com.hereliesaz.geministrator.memory.WebGroup
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Rust render frame (`aive_core::frame::build_frame`, reached through rust/crates/aive-ffi) must answer as the Kotlin rule it replaced
 * on the JVM targets: [spatialFramePartsInKotlin] is that rule, unchanged, kept as the oracle. Each world is worked out by both and the
 * parts compared; floats within the tolerance of docs/RUST-FLOAT-PARITY.md (relative 2e-5, floor 1), everything else exactly.
 */
class NativeFrameParityTest {
    private fun near(want: Float, got: Float, what: String) {
        if (want.isNaN() && got.isNaN()) return
        assertTrue(abs(want - got) <= 2e-5f * max(abs(want), 1f), "$what: kotlin $want, rust $got")
    }

    private fun near(want: SpatialPoint, got: SpatialPoint, what: String) {
        near(want.x, got.x, "$what x"); near(want.y, got.y, "$what y"); near(want.z, got.z, "$what z")
    }

    private fun same(want: SpatialFrameParts, got: SpatialFrameParts, name: String) {
        assertEquals(want.substrateSeed, got.substrateSeed, "$name: substrate seed")
        assertEquals(want.radii.size, got.radii.size, "$name: bodies")
        want.radii.indices.forEach { near(want.radii[it], got.radii[it], "$name: radius $it") }
        assertEquals(want.spores.size, got.spores.size, "$name: spores")
        for ((a, b) in want.spores.zip(got.spores)) {
            assertEquals(a.id, b.id, "$name: spore")
            assertEquals(a.seed, b.seed, "$name: spore seed ${a.id}")
            assertEquals(a.position, b.position, "$name: spore position ${a.id}")
            assertEquals(a.state, b.state, "$name: spore group ${a.id}")
            near(a.radius, b.radius, "$name: spore radius ${a.id}")
        }
        assertEquals(want.cords.size, got.cords.size, "$name: cords")
        for ((i, pair) in want.cords.zip(got.cords).withIndex()) {
            val (a, b) = pair
            assertEquals(a.kind, b.kind, "$name: cord $i kind")
            assertEquals(a.startsAtTail, b.startsAtTail, "$name: cord $i starts at the tail")
            near(a.width, b.width, "$name: cord $i width")
            assertEquals(a.hypha == null, b.hypha == null, "$name: cord $i strand")
            if (a.hypha != null && b.hypha != null) {
                assertEquals(a.hypha.seed, b.hypha.seed, "$name: cord $i strand seed")
                near(a.hypha.from, b.hypha.from, "$name: cord $i strand from"); near(a.hypha.to, b.hypha.to, "$name: cord $i strand to")
            }
            // A strand between two spores is made by the native mesh from its ends, never from its points: only the points of the others are compared.
            if (a.hypha == null) {
                assertEquals(a.points.size, b.points.size, "$name: cord $i points")
                a.points.indices.forEach { near(a.points[it], b.points[it], "$name: cord $i point $it") }
            }
        }
    }

    private fun point(rng: Random, span: Float) = SpatialPoint((rng.nextFloat() - .5f) * span, (rng.nextFloat() - .5f) * span / 4f, (rng.nextFloat() - .5f) * span)

    private fun world(seed: Int, spores: Int, links: Int, withAntagonist: Boolean): Triple<SpatialHiveScene, List<SpatialTissueBranch>, Pair<String, String>?> {
        val rng = Random(seed)
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, rng.nextInt(), H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val forms = listOf(SpatialForm.Creature, SpatialForm.ProgrammaticNeuron, SpatialForm.Egg, SpatialForm.WitheredEgg, SpatialForm.Site)
        val creatures = List(14) { i ->
            val genome = if (i % 2 == 0) SpatialAgentGenome(rng.nextInt(), rng.nextInt(), rng.nextInt(), if (i % 4 == 0) rng.nextInt(0, 48) else rng.nextInt(),
                SpatialCellSignal.Excitatory, null) else null
            SpatialCreature("c$i", "C$i", null, point(rng, 14f), if (i < 8) i + 13 else rng.nextInt(), H2g2WorkflowState.Pending,
                forms[i % forms.size], rng.nextFloat() * 1.6f - .3f, genome)
        } + if (withAntagonist) listOf(SpatialCreature(SPATIAL_ANTAGONIST_ID, "Antagonist", null, point(rng, 14f), rng.nextInt(), H2g2WorkflowState.Pending, SpatialForm.Antagonist)) else emptyList()
        val ids = listOf("queen") + creatures.map { it.id }
        val kinds = H2g2TerrariumRelationshipKind.entries
        val connections = List(24) {
            SpatialConnection(ids.random(rng), if (it % 9 == 0) "gone" else ids.random(rng), kinds.random(rng), rng.nextBoolean(),
                listOf(null, TerrariumKnot.OnSuccess.name, TerrariumKnot.OnFailure.name, TerrariumKnot.OnAnyOutcome.name).random(rng))
        }
        val attacked = connections.firstOrNull { it.to != "gone" }?.let { SpatialAttackedTissue(it.from, it.to, AntagonistStage.entries.random(rng)) }
        val sporeList = List(spores) { SpatialSpore("s$it", WebGroup.Phrase, "note", rng.nextFloat() * 1.9f, point(rng, 40f)) }
        val linkList = List(links) {
            val id = "l$it"
            val a = sporeList[rng.nextInt(spores)]
            val b = sporeList[rng.nextInt(spores)]
            SpatialAssociation(id, a.id, b.id, "near", rng.nextFloat(), if (it % 7 == 0) listOf(a.position, b.position) else lazyHyphaPoints(id, a.position, b.position))
        }
        val scene = SpatialHiveScene("run", "workflow-é\uD83D\uDE00", queen, creatures, connections, SpatialMemoryProjection(sporeList, linkList), attacked)
        val styles = SpatialGrowthStyle.entries
        val branches = List(10) {
            val from = if (it % 4 == 0) SpatialTissueAnchor(point(rng, 5f), SPATIAL_ANTAGONIST_ID) else SpatialTissueAnchor(point(rng, 5f), ids.random(rng), if (it > 0 && it % 3 == 0) it.toLong() else null)
            SpatialTissueBranch(it + 1L, from, SpatialTissueAnchor(point(rng, 5f), null, if (it > 1 && it % 5 == 0) (it - 1).toLong() else null),
                styles.random(rng), List(4) { point(rng, 6f) })
        }
        val preview = connections.firstOrNull { it.to != "gone" }?.let { it.from to it.to }
        return Triple(scene, branches, preview)
    }

    private fun check(seed: Int, spores: Int, links: Int, withAntagonist: Boolean, name: String) {
        val (scene, branches, preview) = world(seed, spores, links, withAntagonist)
        for (focus in listOf(null, SpatialPoint(3f, -2f, 1f))) {
            same(spatialFramePartsInKotlin(scene, branches, preview, focus), spatialFrameParts(scene, branches, preview, focus), "$name, focus $focus")
        }
        same(spatialFramePartsInKotlin(scene, branches, null, null), spatialFrameParts(scene, branches, null, null), "$name, no preview")
    }

    @Test
    fun aSmallWorldIsWorkedOutLikeKotlin() = check(1, spores = 30, links = 60, withAntagonist = false, name = "small")

    @Test
    fun theAntagonistsBranchesAreLeftOutLikeKotlin() = check(2, spores = 30, links = 60, withAntagonist = true, name = "antagonist")

    @Test
    fun aMemoryBeyondTheBudgetIsChosenLikeKotlin() {
        // More than the 1,200 spores and 3,000 links the world draws, so the focus and the strongest both decide.
        check(3, spores = 1_500, links = 3_600, withAntagonist = true, name = "over budget")
    }

    @Test
    fun aWorldWithNoMemoryOrTissueIsJustItsBodies() {
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val scene = SpatialHiveScene("run", "workflow", queen, emptyList(), emptyList(), SpatialMemoryProjection(emptyList(), emptyList()))
        same(spatialFramePartsInKotlin(scene, emptyList(), null, null), spatialFrameParts(scene, emptyList(), null, null), "empty")
    }
}
