package com.hereliesaz.geministrator

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The memory network's mycelium as the native core builds it (`aive_core::mesh::mycelium`, through rust/crates/aive-ffi). A strand made in Rust
 * from its ends and seed must be the one the same strand's Kotlin points ([spatialHyphaPoints]) make, and the bead the renderer places must be
 * the one the builder makes. The rule for "agree" is docs/RUST-FLOAT-PARITY.md: the same number of floats, and each within [TOLERANCE] of
 * the other (relative, with one as the floor).
 */
class NativeMeshParityTest {
    private companion object { const val TOLERANCE = 2e-5f }

    /** What the builder made of the strands: they are instances only (see [SpatialMycelium]), no vertices. */
    private fun nativeMesh(cords: List<SpatialRenderCord>, quality: SpatialQuality, crowded: Boolean): SpatialMycelium =
        SpatialMeshBuilder(quality, crowded).let { b -> b.memoryCords(cords); b.myceliumParts() }

    private fun same(expected: SpatialMycelium, actual: SpatialMycelium, what: String) {
        same(expected.tubes, actual.tubes, "$what, tube segments")
        same(expected.tufts, actual.tufts, "$what, tuft segments")
        same(expected.beads, actual.beads, "$what, beads")
    }

    private fun same(expected: FloatArray, actual: FloatArray, what: String) {
        assertEquals(expected.size, actual.size, "$what: different numbers of floats")
        for (i in expected.indices) {
            val e = expected[i]; val a = actual[i]
            val agree = (e.isNaN() && a.isNaN()) || e == a || abs(e - a) <= TOLERANCE * maxOf(1f, abs(e))
            assertTrue(agree, "$what: float $i (vertex ${i / SPATIAL_VERTEX_FLOATS}, slot ${i % SPATIAL_VERTEX_FLOATS}) is $e and $a")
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

    /** The same strands sent as points (worked out in Kotlin) instead of as ends and a seed. */
    private fun asPoints(cords: List<SpatialRenderCord>) = cords.map { it.copy(hypha = null) }

    @Test
    fun aStrandMadeFromItsEndsAndSeedBuildsAsOneMadeFromItsKotlinPoints() {
        for ((quality, crowded, name) in worlds) for (seed in 1..6) {
            val rng = Random(seed + 100)
            val cords = List(25) { between("h$seed-$it", rng, blur = listOf(1f, .5f, 2.5f, 7f).random(rng)) }
            same(nativeMesh(asPoints(cords), quality, crowded), nativeMesh(cords, quality, crowded), "between, $name seed $seed")
        }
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
        for ((quality, crowded, name) in worlds) same(nativeMesh(asPoints(odd), quality, crowded), nativeMesh(odd, quality, crowded), "odd strands between spores, $name")
    }

    @Test
    fun aBatchIsItsStrandsOneAfterAnother() {
        val rng = Random(12)
        // Strands with and without points of their own go across in separate runs; they must come back in the order given.
        val mixed = listOf(between("a", rng), strand("b", rng), strand("c", rng), between("d", rng), between("e", rng), strand("f", rng))
        val cords = mixed + List(300) { strand("b$it", rng) }
        val each = cords.map { nativeMesh(listOf(it), SpatialQuality.Balanced, false) }
        fun joined(part: (SpatialMycelium) -> FloatArray) = FloatList().also { out -> each.forEach { out.add(part(it)) } }.toArray()
        same(SpatialMycelium(joined { it.tubes }, joined { it.tufts }, joined { it.beads }), nativeMesh(cords, SpatialQuality.Balanced, false), "batch")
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
        same(nativeMesh(asPoints(memory), SpatialQuality.Balanced, false), nativeMesh(memory, SpatialQuality.Balanced, false), "the frame's strands")
    }

    @Test
    fun noStrandsBuildNothing() {
        nativeMesh(emptyList(), SpatialQuality.Balanced, false).let { assertEquals(0, it.tubes.size + it.tufts.size + it.beads.size) }
    }

    @Test
    fun theWorldsMeshOfOnlyMemoryIsItsStrandsAsInstances() {
        val rng = Random(11)
        val cords = List(40) { between("w$it", rng) }
        for (quality in SpatialQuality.entries) {
            val frame = SpatialRenderFrame(emptyList(), emptyList(), cords, quality = quality)
            val mesh = frame.staticMesh()
            // The strands are three translucent shapes, the beads' octahedron and the two prisms of tube segments, and no vertex at all.
            val instances = mesh.instances
            val expected = nativeMesh(cords, quality, false)
            val at = intArrayOf(0)
            fun next(floats: Int) = instances.places.copyOfRange(at[0], at[0] + floats).also { at[0] += floats }
            val beads = next(expected.beads.size); val tubes = next(expected.tubes.size); val tufts = next(expected.tufts.size)
            same(expected, SpatialMycelium(tubes, tufts, beads), "staticMesh, $quality")
            assertEquals(instances.places.size, at[0], "nothing else is placed")
            assertEquals(0, mesh.glassFloats, "no translucent vertex: the strands are instances")
            assertEquals(instances.templateFloats, mesh.vertices.size, "the world is the three templates")
            assertEquals(0, instances.glassFrom, "all three are translucent")
            assertEquals(1, instances.segmentFrom, "the beads, then the segments")
            assertEquals(3, instances.shapes)
        }
    }

    @Test
    fun aBeadIsItsTemplateAtItsPlaceAndRadius() {
        // The renderer draws a bead as the octahedron built at the origin with radius 1, put at `vertex * radius + place` (SPATIAL_VERTEX_SHADER):
        // the vertices of the speck the builder makes there agree with that to the parity tolerance (docs/RUST-FLOAT-PARITY.md).
        val tint = SpatialPoint(.45f, .24f, .05f)
        val template = SpatialMeshBuilder().apply { beadTemplate() }.finish()
        assertEquals(24 * SPATIAL_VERTEX_FLOATS, template.size, "an octahedron is eight triangles")
        val rng = Random(21)
        repeat(50) {
            val at = at(rng)
            val radius = .008f + rng.nextFloat() * .02f
            val built = SpatialMeshBuilder().apply { speck(at, radius, tint) }.finish()
            val where = floatArrayOf(at.x, at.y, at.z)
            val placed = template.copyOf()
            for (v in 0 until 24) for (k in 0..2) {
                val o = v * SPATIAL_VERTEX_FLOATS
                placed[o + k] = template[o + k] * radius + where[k]
                placed[o + 9 + k] = template[o + 9 + k] * radius + where[k]
            }
            same(built, placed, "bead at $at radius $radius")
        }
    }
}
