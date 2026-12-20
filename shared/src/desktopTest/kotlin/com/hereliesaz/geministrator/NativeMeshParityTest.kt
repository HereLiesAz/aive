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

    /** What one builder made of the strands: they are instances only (see [SpatialMycelium]), no vertices. */
    private fun kotlinMesh(cords: List<SpatialRenderCord>, quality: SpatialQuality, crowded: Boolean): SpatialMycelium =
        SpatialMeshBuilder(quality, crowded).let { b -> cords.forEach { b.cord(it) }; b.myceliumParts() }

    private fun nativeMesh(cords: List<SpatialRenderCord>, quality: SpatialQuality, crowded: Boolean): SpatialMycelium =
        SpatialMeshBuilder(quality, crowded).let { b -> b.memoryCords(cords); b.myceliumParts() }

    private fun same(expected: SpatialMycelium, actual: SpatialMycelium, what: String) {
        same(expected.tubes, actual.tubes, "$what, tube segments")
        same(expected.tufts, actual.tufts, "$what, tuft segments")
        same(expected.beads, actual.beads, "$what, beads")
    }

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
        nativeMesh(emptyList(), SpatialQuality.Balanced, false).let { assertEquals(0, it.tubes.size + it.tufts.size + it.beads.size) }
    }

    @Test
    fun theWorldsMeshOfOnlyMemoryIsTheKotlinMesh() {
        val rng = Random(11)
        val cords = List(40) { between("w$it", rng) }
        for (quality in SpatialQuality.entries) {
            val frame = SpatialRenderFrame(emptyList(), emptyList(), cords, quality = quality)
            val mesh = frame.staticMesh()
            // The strands are three translucent shapes, the beads' octahedron and the two prisms of tube segments, and no vertex at all.
            val instances = mesh.instances
            val expected = kotlinMesh(cords, quality, false)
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
    fun aBatchLargerThanOneChunkArrivesWhole() {
        // 3,000 strands is over a hundred megabytes: more than a hundred chunks, each handed over in pieces.
        val rng = Random(5)
        val cords = List(300) { strand("b$it", rng) }
        same(kotlinMesh(cords, SpatialQuality.Balanced, false), nativeMesh(cords, SpatialQuality.Balanced, false), "300 strands")
    }

    @Test
    fun aBeadIsItsTemplateAtItsPlaceAndRadius() {
        // The renderer draws a bead as the octahedron built at the origin with radius 1, put at `vertex * radius + place` (SPATIAL_VERTEX_SHADER):
        // the vertices of the speck the builder used to build there agree with that to the parity tolerance (docs/RUST-FLOAT-PARITY.md).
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

    /** What the vertex shader does to the prism template for one segment (`segmentMode`): vertex, normal, tint, material, in `tube`'s vertex layout. */
    private fun expand(template: FloatArray, segment: FloatArray, at: Int): FloatArray {
        val out = template.copyOf()
        for (v in 0 until template.size / SPATIAL_VERTEX_FLOATS) {
            val o = v * SPATIAL_VERTEX_FLOATS
            val far = template[o] > .5f
            val ring = at + if (far) 12 else 0
            val cos = template[o + 1]; val sin = template[o + 2]
            for (k in 0..2) {
                val normal = segment[ring + 4 + k] * cos + segment[ring + 8 + k] * sin
                out[o + 3 + k] = normal
                out[o + k] = segment[ring + k] + normal * segment[ring + 3]
                out[o + 9 + k] = out[o + k]
            }
        }
        return out
    }

    @Test
    fun aTubeIsItsSegmentsOnTheirRings() {
        // `tube` builds the vertices; the segments and the prism template, placed as the shader places them, must be those vertices.
        val rng = Random(31)
        val gold = SpatialPoint(.6f, .26f, .03f)
        val template = SpatialMeshBuilder().apply { segmentTemplate(gold) }.finish()
        assertEquals(18 * SPATIAL_VERTEX_FLOATS, template.size, "three sides, two triangles each")
        for (keep in 1..3) repeat(20) { round ->
            val points = spatialHyphaPoints("tube$round", at(rng), at(rng))
            val width = .01f + rng.nextFloat() * .03f
            val profile: (Float) -> Float = if (round % 2 == 0) { _ -> 1f } else { u -> 1f - u * .8f }
            val built = SpatialMeshBuilder(if (keep == 1) SpatialQuality.Balanced else SpatialQuality.Lean, keep == 3).apply { plainTube(points, width, gold, profile) }.finish()
            val segments = FloatList().also { spatialTubeSegments(points, width, keep, it, profile) }.toArray()
            val n = segments.size / SPATIAL_SEGMENT_FLOATS
            assertEquals(built.size, n * template.size, "a segment is 18 vertices")
            val placed = FloatArray(built.size)
            for (i in 0 until n) expand(template, segments, i * SPATIAL_SEGMENT_FLOATS).copyInto(placed, i * template.size)
            same(built, placed, "tube $round, keep every $keep")
        }
    }
}
