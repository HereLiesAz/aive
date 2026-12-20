package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind
import com.hereliesaz.conveyance.h2g2.H2g2WorkflowState
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Rust lights (`aive_core::lights::build_lights`, reached through rust/crates/aive-ffi) must answer as the Kotlin rule they replaced on
 * the JVM targets: [spatialLightsInKotlin] is that rule, unchanged, kept as the oracle. Each instant is worked out by both and the lights
 * compared, in order; floats within the tolerance of docs/RUST-FLOAT-PARITY.md (relative 2e-5, floor 1), the colours exactly.
 */
class NativeLightsParityTest {
    private fun near(want: Float, got: Float, what: String) {
        if (want.isNaN() && got.isNaN()) return
        assertTrue(abs(want - got) <= 2e-5f * max(abs(want), 1f), "$what: kotlin $want, rust $got")
    }

    private fun same(want: List<SpatialLight>, got: List<SpatialLight>, name: String) {
        assertEquals(want.size, got.size, "$name: lights")
        for ((i, pair) in want.zip(got).withIndex()) {
            val (a, b) = pair
            near(a.at.x, b.at.x, "$name: light $i x"); near(a.at.y, b.at.y, "$name: light $i y"); near(a.at.z, b.at.z, "$name: light $i z")
            near(a.radius, b.radius, "$name: light $i radius")
            near(a.strength, b.strength, "$name: light $i strength")
            assertEquals(Triple(a.red, a.green, a.blue), Triple(b.red, b.green, b.blue), "$name: light $i colour")
        }
    }

    private fun point(rng: Random, span: Float) = SpatialPoint((rng.nextFloat() - .5f) * span, (rng.nextFloat() - .5f) * span / 4f, (rng.nextFloat() - .5f) * span)

    private fun world(seed: Int, crowd: Boolean) {
        val rng = Random(seed)
        val now = 1_700_000_000_000L + rng.nextInt(100_000)
        val ids = List(if (crowd) 40 else 6) { "c$it" }
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val bodies = listOf(SpatialRenderBody("queen", SpatialPoint.Origin, 1, "Nucleus", "Running", 0f, .42f)) + ids.map { id ->
            SpatialRenderBody(id, point(rng, 14f), rng.nextInt(), "Creature", "Running", 0f, .3f + rng.nextFloat() * .5f,
                marks = listOfNotNull(SPATIAL_MARK_INSANE.takeIf { rng.nextInt(4) == 0 }, SPATIAL_MARK_SURFACE.takeIf { rng.nextInt(4) == 0 }))
        }
        val spores = List(if (crowd) 80 else 8) { i ->
            SpatialRenderBody("node:$i", point(rng, 16f), 1, "Spore", "Phrase", 0f, .05f + rng.nextFloat() * .2f)
        }
        val everyone = listOf("queen") + ids
        val links = List(if (crowd) 30 else 5) { everyone.random(rng) to everyone.random(rng) }
        val scene = SpatialHiveScene("run", "workflow", queen, emptyList(),
            links.map { (a, b) -> SpatialConnection(a, b, H2g2TerrariumRelationshipKind.entries.first(), true) },
            SpatialMemoryProjection(emptyList(), emptyList()))
        val frame = SpatialRenderFrame(bodies, spores, emptyList())
        val uses = List(if (crowd) 70 else 8) { SporeUse(TaskDefinitionId("t"), "node:${rng.nextInt(if (crowd) 100 else 10)}", now - rng.nextInt(3_000)) }
        val pulses = List(if (crowd) 30 else 5) { i ->
            val (a, b) = links[i % links.size]
            TransferPulse(TaskDefinitionId(a), TaskDefinitionId(b), now - rng.nextInt(5_200))
        }
        // The maps keep their order: Kotlin and Rust add the lights in it, and it decides ties.
        val rates = everyone.shuffled(rng).take(everyone.size / 2 + 1).associateWith { .5f + rng.nextFloat() * 4f }
        val phases = rates.keys.associateWith { rng.nextFloat() }
        val pulseRates = everyone.shuffled(rng).take(everyone.size / 2 + 1).associateWith { .5f + rng.nextFloat() * 4f }
        val bursts = List(if (crowd) 15 else 2) { CompletionBurst(TaskDefinitionId(everyone.random(rng)), now - rng.nextInt(1_900), emptySet()) }
        val want = spatialLightsInKotlin(now, scene, frame, uses, pulses, rates, phases, bursts, pulseRates)
        val got = spatialLights(now, scene, frame, uses, pulses, rates, phases, bursts, pulseRates)
        same(want, got, "world $seed")
    }

    @Test
    fun theNativeLightsAreTheKotlinLights() {
        for (seed in 1..40) world(seed, crowd = seed % 4 == 0)
    }

    @Test
    fun aQuietWorldHasNoLight() {
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val scene = SpatialHiveScene("run", "workflow", queen, emptyList(), emptyList(), SpatialMemoryProjection(emptyList(), emptyList()))
        val frame = SpatialRenderFrame(listOf(SpatialRenderBody("queen", SpatialPoint.Origin, 1, "Nucleus", "Running", 0f, .42f)), emptyList(), emptyList())
        assertEquals(emptyList(), spatialLights(5L, scene, frame, emptyList(), emptyList(), emptyMap(), emptyMap()))
    }
}
