package com.hereliesaz.geministrator

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A place where most of what hangs is the same few things: a handful of hues and body families, of one size. */
private data class DeepPocket(val center: SpatialPoint, val radius: Float, val hues: List<Int>, val families: List<Int>, val sizeScale: Float)

/** A great hollow where there is very little of anything. */
private data class DeepVoid(val center: SpatialPoint, val radius: Float)

/** How the deep water is arranged: mixed overall, with pockets of the same few things and a few big voids. Deterministic from the seed. */
private data class DeepField(val pockets: List<DeepPocket>, val voids: List<DeepVoid>) {
    fun inVoid(p: SpatialPoint): Boolean = voids.any { (it.center - p).length() < it.radius }
}

/** The arrangement the native deep layout and bokeh are built over (`aive_core::mesh::substrate`), so a test can look where it put them. */
private fun deepField(launchSeed: Int = 0): DeepField {
    val salt = launchSeed and 0xFFFF
    fun n(k: Int) = substrateNoise(k * 37 + salt * 11 + 5)
    fun spot(k: Int, minR: Float, maxR: Float): SpatialPoint {
        val y = 2f * n(k) - 1f
        val theta = 2f * PI.toFloat() * n(k + 1)
        val r = minR + (maxR - minR) * n(k + 2)
        val radial = sqrt(1f - y * y)
        return SpatialPoint(radial * cos(theta) * r, y * r, radial * sin(theta) * r)
    }
    val pockets = List(9) { i ->
        val k = 100 + i * 10
        val first = (n(k + 3) * DEEP_HUES.size).toInt().coerceIn(0, DEEP_HUES.lastIndex)
        val second = (first + 1 + (n(k + 4) * (DEEP_HUES.size - 1)).toInt().coerceIn(0, DEEP_HUES.size - 2)) % DEEP_HUES.size
        val family = (n(k + 5) * 4).toInt().coerceIn(0, 3)
        DeepPocket(
            spot(k, 13f, 32f), 4.5f + 5.5f * n(k + 6), listOf(first, second),
            if (n(k + 7) < .4f) listOf(family, (family + 2) % 4) else listOf(family), .6f + 1.0f * n(k + 8),
        )
    }
    val voids = List(3) { i ->
        val k = 400 + i * 10
        val radius = 9f + 6f * n(k + 3)
        // Far enough out that the hollow never swallows the colony or the camera.
        DeepVoid(spot(k, radius + 9f, 36f), radius)
    }
    return DeepField(pockets, voids)
}

/** The peripheral biosphere is deterministic, bounded and light. */
class SpatialSubstrateTest {
    private val none = emptyList<SpatialPoint>()

    @Test
    fun theSameSeedMakesTheSameCellsAndOtherSeedsMakeOthers() {
        assertTrue(substrateLayout(none, 7) == substrateLayout(none, 7))
        assertTrue(substrateLayout(none, 7) != substrateLayout(none, 8))
        assertTrue(substrateLayout(none).size in 40..68, "${substrateLayout(none).size} cells")
    }

    @Test
    fun noCellTouchesSomethingReal() {
        val real = listOf(SpatialPoint(3f, 1f, 2f), SpatialPoint(-4f, 0f, 1f))
        for (cell in substrateLayout(real, 3)) real.forEach { assertTrue((it - cell.position).length() >= 1.05f + cell.size) }
    }

    @Test
    fun theBiosphereIsAFewHundredThousandVerticesAtMost() {
        val frame = SpatialRenderFrame(emptyList(), emptyList(), emptyList(), substrateSeed = 123)
        val floats = frame.staticTriangles()
        val vertices = floats.size / SPATIAL_VERTEX_FLOATS
        println("SUBSTRATE verts=$vertices")
        assertTrue(floats.all(Float::isFinite))
        assertTrue(vertices in 1..600_000, "$vertices vertices")
    }
}

/** However long the memory is, the world draws a bounded part of it. */
class SpatialMemoryCapTest {
    @Test
    fun aVeryLongMemoryIsDrawnAsItsStrongestPart() {
        val spores = (0 until 5_000).map { SpatialSpore("s$it", com.hereliesaz.geministrator.memory.WebGroup.Source, "Episode", it / 5_000f, SpatialPoint(it.toFloat(), 0f, 0f)) }
        val links = (0 until 9_000).map { SpatialAssociation("a$it", "s${it % 5_000}", "s${(it * 7) % 5_000}", "Mentions", (it % 100) / 100f, listOf(SpatialPoint.Origin, SpatialPoint(1f, 0f, 0f))) }
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, com.hereliesaz.conveyance.h2g2.H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val scene = SpatialHiveScene("run", "wf", queen, emptyList(), emptyList(), SpatialMemoryProjection(spores, links))
        val frame = scene.renderFrame(SpatialTissueJournal("run"))
        assertTrue(frame.spores.size == SPATIAL_MAX_SPORES)
        assertTrue(frame.cords.count { it.kind == "Memory" } <= SPATIAL_MAX_ASSOCIATIONS)
        assertTrue(frame.spores.all { it.id.removePrefix("s").toInt() >= 5_000 - SPATIAL_MAX_SPORES }, "the strongest are the ones kept")
    }

    @Test fun translucentGeometryIsKeptLastAndFinite() {
        // An egg has no translucent geometry of its own (the queen's rays and a creature's veils are added light).
        val body = SpatialRenderBody("a", SpatialPoint.Origin, 3, "Egg", "Working", 0f, 1f)
        val spore = SpatialRenderBody("s", SpatialPoint(2f, 0f, 0f), 5, "Spore", "Working", 0f, .2f)
        val mesh = SpatialRenderFrame(listOf(body), listOf(spore), emptyList(), substrateSeed = 7).staticMesh()
        assertTrue(mesh.glassFloats > 0 && mesh.glassFloats % SPATIAL_VERTEX_FLOATS == 0 && mesh.glassFloats < mesh.vertices.size)
        assertTrue(mesh.vertices.all { it.isFinite() })
        // No spore is drawn; the memory's strands are glass, even with no biosphere. They are instances of translucent templates, not vertices
        // (SpatialInstances), so the glass is the shapes from glassFrom on, and the templates are finite.
        val strand = SpatialRenderCord(listOf(SpatialPoint.Origin, SpatialPoint(2f, 1f, 0f)), .03f, "Memory")
        val web = SpatialRenderFrame(listOf(body), listOf(spore), listOf(strand)).staticMesh()
        assertTrue(web.instances.glassFrom < web.instances.shapes && web.vertices.all { it.isFinite() })
        assertTrue(web.instances.places.all { it.isFinite() })
        val bare = SpatialRenderFrame(listOf(body), listOf(spore), emptyList()).staticMesh()
        assertEquals(0, bare.glassFloats)
    }

    private val none = emptyList<SpatialPoint>()

    @Test
    fun theDeepFieldIsManyCellsOfEverySizeAndHueFarOut() {
        val deep = substrateDeepLayout(none, 5)
        assertTrue(deep.size in 100..120, "${deep.size} deep cells")
        assertTrue(substrateDeepLayout(none, 5, SpatialQuality.Cinematic).size > deep.size)
        assertEquals(deep, substrateDeepLayout(none, 5))
        assertTrue(deep.all { it.position.length() >= 10f }, "all of it lies beyond the near biosphere")
        assertTrue(deep.map { it.size }.let { it.max() > 3f * it.min() }, "sizes vary")
        assertTrue(deep.map { it.hue }.toSet().size >= 5, "hues vary")
        assertTrue(deep.map { it.id }.toSet().size == deep.size, "ids are unique")
        val real = listOf(SpatialPoint(14f, 2f, 3f))
        for (cell in substrateDeepLayout(real, 5)) assertTrue((real[0] - cell.position).length() >= 1.05f + cell.size)
    }

    @Test
    fun theDeepWaterIsMixedButHasPocketsOfTheSameFewThingsAndBigHollows() {
        for (seed in listOf(5, 11, 40)) {
            val field = deepField(seed)
            val cells = substrateDeepLayout(none, seed)
            assertTrue(field.voids.all { it.center.length() >= it.radius + 8f }, "a hollow never swallows the colony")
            // A pocket: most of what is near its middle takes the pocket's own hues, in at least one pocket (and in several).
            val dominated = field.pockets.count { pocket ->
                val near = cells.filter { (it.position - pocket.center).length() < pocket.radius * .8f }
                near.size >= 5 && near.count { it.hue in pocket.hues } >= near.size * .6f
            }
            assertTrue(dominated >= 3, "seed $seed: $dominated pockets are dominated by their own hues")
            // A hollow: far fewer cells than the same volume of the rest of the shell.
            val shell = 4f / 3f * 3.14159f * (38f * 38f * 38f - 10.5f * 10.5f * 10.5f)
            for (hollow in field.voids) {
                val inside = cells.count { (it.position - hollow.center).length() < hollow.radius }
                val expected = cells.size * (4f / 3f * 3.14159f * hollow.radius * hollow.radius * hollow.radius) / shell
                assertTrue(inside <= expected * .5f + 1f, "seed $seed: $inside cells in a hollow that would hold about $expected")
            }
            // Mixed overall: more than one body family and every hue shows somewhere.
            assertTrue(cells.map { it.id % 4 }.toSet().size >= 3)
            assertTrue(cells.map { it.hue }.toSet().size >= 5)
        }
    }

    @Test
    fun theBokehIsManyLargeSoftDiscsOfSeveralColoursKeepingOutOfTheHollows() {
        val discs = substrateBokeh(SpatialQuality.Balanced, 5)
        assertTrue(discs.size >= 60)
        assertTrue(discs.map { it.hue }.toSet().size >= 5)
        assertTrue(discs.map { it.radius }.let { it.max() > 2f * it.min() })
        assertEquals(discs, substrateBokeh(SpatialQuality.Balanced, 5))
        val field = deepField(5)
        assertTrue(discs.count { field.inVoid(it.position) } <= discs.size / 10, "few discs hang in a hollow")
    }

    @Test
    fun theFarColourVariesAndAFewLightsBurn() {
        val cells = substrateDeepLayout(none, 5)
        val bright = cells.map { deepBrightness(it.id) }
        assertTrue(bright.max() > 2f * bright.min(), "brightness varies")
        assertTrue(bright.count { it < .8f } > bright.size / 2, "most of the deep is dim")
        assertTrue(bright.count { it > 1.1f } in 1..bright.size / 4, "a few bodies burn")
        val discs = substrateBokeh(SpatialQuality.Balanced, 5)
        assertTrue(discs.count { it.glow > 1.05f } in 3..discs.size / 3, "a few lights burn past their colour")
        assertTrue(discs.count { it.glow < .8f } > discs.size / 3, "many are dim")
        assertEquals(DEEP_HUES.size, BOKEH_COLORS.size)
        // Saturated, like the references: every light has one channel at full or nearly, and one well below it.
        for (c in BOKEH_COLORS) assertTrue(maxOf(c.x, c.y, c.z) >= .9f && minOf(c.x, c.y, c.z) <= .5f)
        for (c in cells.map { glowing(DEEP_HUES[it.hue], 3f) }) assertTrue(c.x <= 1f && c.y <= 1f && c.z <= 1f, "no channel past full")
    }
}
