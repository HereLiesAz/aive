package com.hereliesaz.geministrator

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The memory network's mycelium built by the native core (`aive_core::mesh::mycelium`, through rust/crates/aive-ffi) must agree with the
 * Kotlin builder it replaced on the JVM targets: [SpatialMeshBuilder.cord] on a Memory strand is the oracle, kept for the browser. The rule for
 * "agree" is docs/RUST-FLOAT-PARITY.md: the same number of floats, and each within [TOLERANCE] of the other (relative, with one as the floor).
 * Both languages do the arithmetic in the same order in `f32`; they can differ only where `sin` and `cos` do, in the last bit of a double.
 */
class NativeMeshParityTest {
    private companion object { const val TOLERANCE = 2e-5f }

    private fun kotlinMesh(cords: List<SpatialRenderCord>, quality: SpatialQuality, crowded: Boolean): FloatArray =
        SpatialMeshBuilder(quality, crowded).apply { cords.forEach { cord(it) } }.finish()

    private fun nativeMesh(cords: List<SpatialRenderCord>, quality: SpatialQuality, crowded: Boolean): FloatArray =
        SpatialMeshBuilder(quality, crowded).apply { memoryCords(cords) }.finish()

    private fun same(expected: FloatArray, actual: FloatArray, what: String) {
        assertEquals(expected.size, actual.size, "$what: Kotlin and Rust built different numbers of floats")
        for (i in expected.indices) {
            val e = expected[i]; val a = actual[i]
            val agree = (e.isNaN() && a.isNaN()) || e == a || abs(e - a) <= TOLERANCE * maxOf(1f, abs(e))
            assertTrue(agree, "$what: float $i (vertex ${i / SPATIAL_VERTEX_FLOATS}, slot ${i % SPATIAL_VERTEX_FLOATS}) is $e in Kotlin and $a in Rust")
        }
    }

    private fun at(rng: Random) = SpatialPoint(rng.nextFloat() * 40f - 20f, rng.nextFloat() * 4f - 2f, rng.nextFloat() * 40f - 20f)

    /** A strand with points of its own: the native core is sent them. */
    private fun strand(id: String, rng: Random, blur: Float = 1f): SpatialRenderCord =
        SpatialRenderCord(spatialHyphaPoints(id, at(rng), at(rng)), .015f + .032f * rng.nextFloat(), "Memory", blur)

    /** A strand between two spores, as the world makes them: the native core is sent only its ends and seed, and makes the points itself. */
    private fun between(id: String, rng: Random, blur: Float = 1f, from: SpatialPoint = at(rng), to: SpatialPoint = at(rng), width: Float = .015f + .032f * rng.nextFloat()): SpatialRenderCord {
        val points = LazyHyphaPoints(id, from, to)
        return SpatialRenderCord(points, width, "Memory", blur, hypha = points.hypha())
    }

    private val worlds = listOf(
        Triple(SpatialQuality.Balanced, false, "Balanced"), Triple(SpatialQuality.Cinematic, false, "Cinematic"),
        Triple(SpatialQuality.Lean, false, "Lean"), Triple(SpatialQuality.Lean, true, "Lean crowd"),
    )

    @Test
    fun randomStrandsBuildLikeKotlinAtEveryQuality() {
        for ((quality, crowded, name) in worlds) for (seed in 1..6) {
            val rng = Random(seed)
            val cords = List(25) { strand("s$seed-$it", rng, blur = listOf(1f, .5f, 2.5f, 7f).random(rng)) }
            same(kotlinMesh(cords, quality, crowded), nativeMesh(cords, quality, crowded), "$name seed $seed")
        }
    }

    @Test
    fun strandsBetweenTwoSporesBuildLikeKotlinWorkingOutTheirPoints() {
        for ((quality, crowded, name) in worlds) for (seed in 1..6) {
            val rng = Random(seed + 100)
            val cords = List(25) { between("h$seed-$it", rng, blur = listOf(1f, .5f, 2.5f, 7f).random(rng)) }
            same(kotlinMesh(cords, quality, crowded), nativeMesh(cords, quality, crowded), "between, $name seed $seed")
        }
    }

    @Test
    fun strandsBetweenTwoSporesThatCoincideOrAreNotNumbersBuildLikeKotlin() {
        val rng = Random(9)
        val here = SpatialPoint(1f, 2f, 3f)
        val odd = listOf(
            between("same", rng, from = here, to = here),
            between("near", rng, from = here, to = here + SpatialPoint(0f, 0f, .000001f)),
            between("above", rng, from = here, to = here + SpatialPoint(0f, 9f, 0f)),
            between("nan", rng, from = here, to = SpatialPoint(Float.NaN, 0f, 0f)),
            between("wide", rng, from = here, to = here + SpatialPoint(300f, 20f, -80f), width = .04f),
            between("thin", rng, width = 0f),
            between("negative", rng, width = -1f),
        )
        for ((quality, crowded, name) in worlds) same(kotlinMesh(odd, quality, crowded), nativeMesh(odd, quality, crowded), "odd strands between spores, $name")
    }

    @Test
    fun strandsWithAndWithoutPointsOfTheirOwnKeepTheirOrder() {
        val rng = Random(12)
        val mixed = listOf(between("a", rng), strand("b", rng), strand("c", rng), between("d", rng), between("e", rng), strand("f", rng))
        same(kotlinMesh(mixed, SpatialQuality.Balanced, false), nativeMesh(mixed, SpatialQuality.Balanced, false), "mixed")
    }

    @Test
    fun theWorldsOwnFrameHandsTheNativeCoreEveryStrandItDrawsAsEndsAndASeed() {
        val spores = List(40) { SpatialSpore("s$it", com.hereliesaz.geministrator.memory.WebGroup.Phrase, "note", 1f + it / 40f, SpatialPoint(it * .5f, -2f, it * .25f)) }
        val links = (1 until 40).map { i ->
            val id = "l$i"
            SpatialAssociation(id, "s${i - 1}", "s$i", "near", .5f, lazyHyphaPoints(id, spores[i - 1].position, spores[i].position))
        }
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, com.hereliesaz.conveyance.h2g2.H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val frame = SpatialHiveScene("run", "workflow", queen, emptyList(), emptyList(), SpatialMemoryProjection(spores, links))
            .renderFrame(SpatialTissueJournal("run"))
        val memory = frame.cords.filter { it.kind == "Memory" }
        assertEquals(links.size, memory.size)
        assertTrue(memory.all { it.hypha != null }, "a strand the world draws is made between two spores")
        same(kotlinMesh(memory, SpatialQuality.Balanced, false), nativeMesh(memory, SpatialQuality.Balanced, false), "the frame's strands")
    }

    @Test
    fun oddStrandsBuildLikeKotlin() {
        val here = SpatialPoint(1f, 2f, 3f)
        val odd = listOf(
            SpatialRenderCord(emptyList(), .03f, "Memory"),
            SpatialRenderCord(listOf(here), .03f, "Memory"),
            SpatialRenderCord(listOf(here, here + SpatialPoint(2f, 0f, 0f)), .03f, "Memory"),
            SpatialRenderCord(listOf(here, here, here + SpatialPoint(0f, 3f, 0f), here + SpatialPoint(0f, 3f, 0f)), .03f, "Memory"),
            SpatialRenderCord(listOf(here, here + SpatialPoint(5f, 1f, 0f), SpatialPoint(Float.NaN, 0f, 0f), here + SpatialPoint(9f, 0f, 1f)), .03f, "Memory"),
            SpatialRenderCord(listOf(here, here + SpatialPoint(8f, 0f, 0f)), 0f, "Memory"),
            SpatialRenderCord(listOf(here, here + SpatialPoint(8f, 0f, 0f)), Float.NaN, "Memory"),
            SpatialRenderCord(listOf(here, here + SpatialPoint(8f, 0f, 0f)), -1f, "Memory", Float.NaN),
            SpatialRenderCord(listOf(here, here + SpatialPoint(8f, 0f, 0f)), .02f, "Memory", Float.POSITIVE_INFINITY),
            SpatialRenderCord(listOf(here, here + SpatialPoint(0f, 0f, -.0001f)), .02f, "Memory", -3f),
            SpatialRenderCord(spatialHyphaPoints("long", here, here + SpatialPoint(300f, 20f, -80f)), .04f, "Memory"),
        )
        for ((quality, crowded, name) in worlds) same(kotlinMesh(odd, quality, crowded), nativeMesh(odd, quality, crowded), "odd strands, $name")
    }

    @Test
    fun noStrandsBuildNothing() {
        assertEquals(0, nativeMesh(emptyList(), SpatialQuality.Balanced, false).size)
    }

    @Test
    fun theWorldsMeshOfOnlyMemoryIsTheKotlinMesh() {
        val rng = Random(11)
        val cords = List(40) { between("w$it", rng) }
        for (quality in SpatialQuality.entries) {
            val frame = SpatialRenderFrame(emptyList(), emptyList(), cords, quality = quality)
            val mesh = frame.staticMesh()
            same(kotlinMesh(cords, quality, false), mesh.vertices, "staticMesh, $quality")
            assertEquals(mesh.vertices.size, mesh.glassFloats, "all of a memory network is translucent")
        }
    }

    @Test
    fun aBatchLargerThanOneChunkArrivesWhole() {
        // 3,000 strands is over a hundred megabytes: more than a hundred chunks, each handed over in pieces.
        val rng = Random(5)
        val cords = List(300) { strand("b$it", rng) }
        same(kotlinMesh(cords, SpatialQuality.Balanced, false), nativeMesh(cords, SpatialQuality.Balanced, false), "300 strands")
    }
}
