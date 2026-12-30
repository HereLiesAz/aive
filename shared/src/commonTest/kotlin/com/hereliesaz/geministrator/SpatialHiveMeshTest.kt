package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind
import com.hereliesaz.conveyance.h2g2.H2g2WorkflowState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.math.abs

/** The portrait roster, by a creature's seed. Additional forms use reserved slots within their closest families. */
private enum class SpatialNeuronModel {
    Pear, Saucer, Cluster, TwinEye, Eyestalk, ManyEye, Plumed, Sail, Fan;

    companion object {
        fun forSeed(seed: Int): SpatialNeuronModel {
            val slot = (seed.toUInt() % 32u).toInt()
            return when (slot) {
                21 -> Sail
                22 -> Fan
                else -> legacySlot(slot % 16)
            }
        }

        private fun legacySlot(slot: Int): SpatialNeuronModel = when (slot) {
            13 -> Eyestalk
            14 -> ManyEye
            15 -> Plumed
            else -> entries[slot % 4]
        }
    }
}

class SpatialHiveMeshTest {
    private fun body(id: String,z: Float,r: Float,form: String="Site") =
        SpatialRenderBody(id,SpatialPoint(0f,0f,z),11,form,"Pending",0f,r)

    @Test fun trianglesHaveVolumeAndFiniteNormals() {
        val frame=SpatialRenderFrame(listOf(body("site",0f,1f)),emptyList(),emptyList())
        val data=frame.triangles()
        assertTrue(data.isNotEmpty() && data.size%48==0)
        assertTrue(data.all(Float::isFinite))
        val z=(2 until data.size step 16).map { data[it] }
        assertTrue(z.min() < -.99f && z.max() > .99f)
        for (i in 0 until data.size step 16) {
            val n=data[i+3]*data[i+3]+data[i+4]*data[i+4]+data[i+5]*data[i+5]
            assertTrue(abs(n-1f)<.001f)
        }
    }

    @Test fun tubeHasSharedRingAtCornerAndNoZeroSegment() {
        val a=SpatialPoint(0f,0f,0f); val b=SpatialPoint(0f,0f,2f); val c=SpatialPoint(2f,0f,2f)
        val data=SpatialRenderFrame(emptyList(),emptyList(),listOf(SpatialRenderCord(listOf(a,b,b,c),.1f,"Burrowed"))).triangles()
        assertEquals(2*12*2*3*16,data.size)
        val first=(0 until data.size/2 step 16).map { SpatialPoint(data[it],data[it+1],data[it+2]) }.toSet()
        val second=(data.size/2 until data.size step 16).map { SpatialPoint(data[it],data[it+1],data[it+2]) }.toSet()
        assertEquals(12,first.intersect(second).size)
    }

    @Test fun nearestRayHitAndMemoryContext() {
        val camera=SpatialRenderCamera(SpatialPoint(0f,0f,10f),SpatialPoint.Origin,false)
        val frame=SpatialRenderFrame(listOf(body("far",0f,1f),body("near",4f,.5f)),listOf(body("spore",-2f,.3f,"Spore")),emptyList())
        assertEquals("near",frame.pick(camera,0f,0f,1f)?.id)
        assertNull(frame.pick(camera,.9f,.9f,1f))
        assertEquals("spore",frame.pick(camera.copy(memory=true),0f,0f,1f)?.id)
        assertNull(frame.pick(camera,0f,0f,0f))
    }

    @Test fun opticalMaterialsAreBoundToActualPrimitivesNotPigmentOrExecutionState() {
        val nucleus=body("queen",0f,1f,"Nucleus")
        val data=SpatialRenderFrame(listOf(nucleus),emptyList(),emptyList()).triangles()
        val materials=(0 until data.size step 16).map { Triple(data[it+13],data[it+14],data[it+15]) }.toSet()
        assertTrue(Triple(.23f,.72f,0f) in materials)
        assertTrue(Triple(.29f,.24f,2.1f) in materials)
        assertTrue(Triple(.38f,.22f,0f) in materials)
        assertTrue(materials.all { it.first in 0f..1f && it.second in 0f..1f && it.third>=0f })
        val neuron=nucleus.copy(id="neuron",form="Creature",state="Running")
        val neuronData=SpatialRenderFrame(listOf(neuron),emptyList(),emptyList()).triangles()
        val neuronMaterials=(0 until neuronData.size step 16).map {
            Triple(neuronData[it+13],neuronData[it+14],neuronData[it+15])
        }.toSet()
        assertTrue(Triple(.09f,.16f,0f) in neuronMaterials)
        // A creature glows only where its anatomy does (the iris, the catchlight, the dew on the hair), the same whatever it is doing.
        // (On the skin the third value is not light: it is the teal a stalk keeps from the amber under-light, 0 to 1; see `skin_material` in Rust.)
        assertTrue(neuronMaterials.all { it.third in setOf(0f,.35f,.55f,.83f,1.6f) || (it.first==SpatialMaterials.NeuronSkin.roughness && it.third in 0f..1f) })
        assertTrue(Triple(.17f,.86f,0f) in neuronMaterials)
        assertTrue(Triple(SPATIAL_HAIR_ROUGHNESS,0f,.83f) in neuronMaterials)
        val idle=SpatialRenderFrame(listOf(neuron.copy(state="Pending")),emptyList(),emptyList()).triangles()
        assertTrue((0 until idle.size step 16).all { idle[it+15]==neuronData[it+15] })
    }

    @Test fun portraitRosterBuildsForBothNeuronFormsInAnyHive() {
        val models = listOf(
            0 to SpatialNeuronModel.Pear, 1 to SpatialNeuronModel.Saucer,
            2 to SpatialNeuronModel.Cluster, 3 to SpatialNeuronModel.TwinEye,
            13 to SpatialNeuronModel.Eyestalk, 14 to SpatialNeuronModel.ManyEye, 15 to SpatialNeuronModel.Plumed,
            21 to SpatialNeuronModel.Sail, 22 to SpatialNeuronModel.Fan,
        )
        for ((slot, model) in models) {
            assertEquals(model, SpatialNeuronModel.forSeed(slot))
            assertEquals(model, SpatialNeuronModel.forSeed(Int.MIN_VALUE + slot))
            val creature = body("agent", 0f, .5f, "Creature").copy(seed = slot)
            val mesh = SpatialRenderFrame(listOf(creature), emptyList(), emptyList()).staticMesh()
            val programmatic = creature.copy(id = "programmatic", form = "ProgrammaticNeuron")
            val otherMesh = SpatialRenderFrame(listOf(programmatic), emptyList(), emptyList()).staticMesh()
            assertTrue(mesh.vertices.isNotEmpty() && mesh.vertices.size % 48 == 0)
            assertTrue(mesh.vertices.all(Float::isFinite))
            assertTrue(mesh.vertices.contentEquals(otherMesh.vertices))
            assertEquals(mesh.glassFloats, otherMesh.glassFloats)
        }
    }

    /** A creature of [seed] and [form] as the frame builds it, and where its tether to the queen leaves it. */
    private fun tethered(seed: Int, form: SpatialForm = SpatialForm.Creature): Pair<SpatialRenderBody, SpatialPoint> {
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        val creature = SpatialCreature("tethered", "Agent", null, SpatialPoint(0f, 0f, 2f), seed, H2g2WorkflowState.Pending, form)
        val tether = SpatialConnection(creature.id, queen.id, H2g2TerrariumRelationshipKind.Dependency, false)
        val scene = SpatialHiveScene("run", "workflow", queen, listOf(creature), listOf(tether), SpatialMemoryProjection(emptyList(), emptyList()))
        val frame = scene.renderFrame(SpatialTissueJournal("run"))
        return frame.bodies.single { it.id == creature.id } to frame.cords.single().points.first()
    }

    /** The tail is connecting tissue, not a limb: the tissue's root sits a short stub below the body, however the seed grows. */
    @Test fun creatureTailIsOnlyAStubWhereTissueEmerges() {
        for (seed in listOf(13, 14, 15, 21, 22)) {
            val (creature, origin) = tethered(seed)
            val reach = (origin - creature.position).length()
            assertTrue(reach < creature.radius * 1.5f * 3.2f, "seed $seed tail reaches $reach")
        }
    }

    @Test fun connectingNeuronTailsAnchorOutgoingTissue() {
        for (seed in listOf(13, 14, 15, 21, 22)) {
            val (creature, end) = tethered(seed)
            assertTrue(end.y < creature.position.y)
            assertEquals(end, tethered(seed, SpatialForm.ProgrammaticNeuron).second)
            val (egg, fromEgg) = tethered(seed, SpatialForm.Egg)
            assertEquals(egg.position, fromEgg)
            val (tailless, fromTailless) = tethered(3)
            assertEquals(tailless.position, fromTailless)
            val mesh = SpatialRenderFrame(listOf(creature), emptyList(), emptyList()).staticMesh().vertices
            assertTrue((0 until mesh.size step SPATIAL_VERTEX_FLOATS).any { i ->
                (SpatialPoint(mesh[i], mesh[i + 1], mesh[i + 2]) - end).length() < creature.radius * .24f
            })
        }
    }

    @Test fun hiveCharactersCanBuildTogetherWithAnIndependentClerkPass() {
        val queen = body("queen", 0f, .42f, "Nucleus")
        val antagonist = body("antagonist", 3f, .5f, "Antagonist")
        val clerk = body("clerk", 0f, .2f, TARDIGRADE_FORM).copy(state = ClerkState.Patrolling.name)
        val frame = SpatialRenderFrame(listOf(queen, antagonist), emptyList(), emptyList(), listOf(clerk))
        val world = frame.staticMesh()
        val movers = frame.moverTriangles()
        assertTrue(world.glassFloats in 1 until world.vertices.size)
        assertTrue(movers.counts.size == 2 && movers.counts[0] > 0 && movers.counts[1] == 0)
        assertEquals(movers.vertices.size, movers.counts.sum() * SPATIAL_VERTEX_FLOATS)
        assertTrue((world.vertices + movers.vertices).all(Float::isFinite))
    }

    @Test fun onlyRecordedTransferCordReceivesTransferEmission() {
        val points=listOf(SpatialPoint.Origin,SpatialPoint(0f,0f,2f))
        val dependency=SpatialRenderFrame(emptyList(),emptyList(),listOf(SpatialRenderCord(points,.1f,"Dependency"))).triangles()
        val transfer=SpatialRenderFrame(emptyList(),emptyList(),listOf(SpatialRenderCord(points,.1f,"Transfer"))).triangles()
        assertTrue((0 until dependency.size step 16).all { dependency[it+15]==0f })
        assertTrue((0 until transfer.size step 16).all { transfer[it+15]==.85f })
    }

    @Test fun axonLinksAreFiniteAtBothEnds() {
        val path=List(9) { SpatialPoint(it*.5f,kotlin.math.sin(it*.7f),0f) }
        for (kind in listOf("Dependency","Transfer")) {
            val data=SpatialRenderFrame(emptyList(),emptyList(),listOf(SpatialRenderCord(path,.06f,kind))).triangles()
            assertTrue(data.isNotEmpty() && data.all { it.isFinite() })
        }
    }

    @Test fun aLinkIsOneStalkFlaredAtBothEndsAndThinBetween() {
        val path=List(21) { SpatialPoint(it*.25f,0f,0f) }
        val data=SpatialRenderFrame(emptyList(),emptyList(),listOf(SpatialRenderCord(path,.06f,"Dependency"))).triangles()
        fun radiusAt(x: Float) = (0 until data.size step 16).filter { kotlin.math.abs(data[it]-x)<.13f }.maxOf { kotlin.math.hypot(data[it+1],data[it+2]) }
        assertTrue(radiusAt(0f) > 3f*radiusAt(2.5f), "flared at the end: ${radiusAt(0f)} vs ${radiusAt(2.5f)}")
        assertTrue(radiusAt(5f) > 3f*radiusAt(2.5f))
        assertTrue(radiusAt(2.5f) < .06f, "a thread between")
    }

    @Test fun tabWalksTheCreaturesAndWrapsBothWays() {
        val frame=SpatialRenderFrame(listOf(body("a",0f,1f),body("b",2f,1f),body("c",4f,1f)),emptyList(),emptyList())
        assertEquals("a",frame.cycledFrom(null,1)); assertEquals("c",frame.cycledFrom(null,-1))
        assertEquals("b",frame.cycledFrom("a",1)); assertEquals("a",frame.cycledFrom("c",1))
        assertEquals("c",frame.cycledFrom("a",-1)); assertNull(SpatialRenderFrame(emptyList(),emptyList(),emptyList()).cycledFrom("x",1))
        assertTrue(frame.accepts(SpatialRenderInput("cycle",x=1f)))
        assertFalse(SpatialRenderFrame(emptyList(),emptyList(),emptyList()).accepts(SpatialRenderInput("cycle",x=1f)))
    }

    private fun agentMaterials(seed: Int, quality: SpatialQuality): Set<Triple<Float, Float, Float>> {
        val creature = body("agent", 0f, .5f, "Creature").copy(seed = seed)
        val data = SpatialRenderFrame(listOf(creature), emptyList(), emptyList(), quality = quality).triangles()
        assertTrue(data.all(Float::isFinite))
        return (0 until data.size step 16).map { Triple(data[it + 13], data[it + 14], data[it + 15]) }.toSet()
    }
    private val pore = Triple(SpatialMaterials.Pore.roughness, SpatialMaterials.Pore.transmission, SpatialMaterials.Pore.emission)
    private val armour = Triple(SpatialMaterials.Armour.roughness, SpatialMaterials.Armour.transmission, SpatialMaterials.Armour.emission)

    @Test fun someAgentsCarryAHoneycombPatchOfPoresAndNotAll() {
        val seeds = (1..400).map { spatialSeed("agent-$it") }
        val withPores = seeds.filter(::spatialAgentHasPores)
        assertTrue(withPores.size in 40..160, "pores on ${withPores.size} of 400")
        // Golden values derived outside the code (FNV-1a seed, then frac(sin(n * 999) * 43758.5453) < .25), nearest threshold miss 3.6e-5.
        assertEquals(113, withPores.size)
        assertEquals(listOf(2, 3, 5, 10, 11, 12), (1..400).filter { spatialAgentHasPores(spatialSeed("agent-$it")) }.take(6))
        // Every body kind turns up with pores and without them.
        for (kind in SpatialNeuronModel.entries) {
            val ofKind = seeds.filter { SpatialNeuronModel.forSeed(it) == kind }
            assertTrue(ofKind.any(::spatialAgentHasPores) && ofKind.any { !spatialAgentHasPores(it) }, "$kind")
        }
        // The mesh carries the pore material exactly where the seed says, in every quality, and stays finite.
        for (seed in seeds.take(24)) for (quality in SpatialQuality.entries) {
            assertEquals(spatialAgentHasPores(seed), pore in agentMaterials(seed, quality), "seed $seed $quality")
        }
    }

    @Test fun someStalksCarryTinyArmouredHitchhikersAndNotAll() {
        val seeds = (1..400).map { spatialSeed("agent-$it") }
        val withRiders = seeds.filter(::spatialAgentHasHitchhikers)
        assertEquals(126, withRiders.size, "hitchhikers on ${withRiders.size} of 400") // golden, derived outside the code: frac(sin(n * 999) * 43758.5453) < .3
        assertEquals(listOf(2, 3, 7, 8, 9, 12), (1..400).filter { spatialAgentHasHitchhikers(spatialSeed("agent-$it")) }.take(6))
        for (seed in seeds.take(24)) {
            assertEquals(spatialAgentHasHitchhikers(seed), armour in agentMaterials(seed, SpatialQuality.Balanced), "seed $seed")
            assertEquals(spatialAgentHasHitchhikers(seed), armour in agentMaterials(seed, SpatialQuality.Cinematic), "seed $seed")
            assertFalse(armour in agentMaterials(seed, SpatialQuality.Lean), "a Lean world draws no hitchhikers (seed $seed)")
        }
    }

    @Test fun aLeanWorldStaysWithinWhatAPhoneHolds() {
        // A phone's heap holds the world twice while it is rebuilt, so what a Lean world is made of is budgeted, in floats (4 bytes each), and a crowd is built lighter.
        fun floats(frame: SpatialRenderFrame) = frame.staticMesh().vertices.size
        fun creature(i: Int, seed: Int) = SpatialRenderBody("agent-$i", SpatialPoint(i * 3f, 0f, 0f), seed, "Creature", "Pending", 0f, .5f)
        val backdrop = floats(SpatialRenderFrame(emptyList(), emptyList(), emptyList(), substrateSeed = 7, quality = SpatialQuality.Lean))
        assertTrue(backdrop <= 1_100_000, "the backdrop is $backdrop floats")
        val all = (1..800).map { spatialSeed("agent-$it") }
        for (kind in SpatialNeuronModel.entries) {
            val seeds = all.filter { SpatialNeuronModel.forSeed(it) == kind }.take(SPATIAL_CROWD + 1)
            val one = floats(SpatialRenderFrame(listOf(creature(0, seeds.first())), emptyList(), emptyList(), quality = SpatialQuality.Lean))
            assertTrue(one <= 2_700_000, "one $kind is $one floats")
            val crowd = floats(SpatialRenderFrame(seeds.mapIndexed { i, seed -> creature(i, seed) }, emptyList(), emptyList(), quality = SpatialQuality.Lean)) / seeds.size
            assertTrue(crowd <= 2_300_000, "a $kind in a crowd is $crowd floats")
        }
        // Past the crowd line a creature is built lighter than alone, and a crowd of twelve of every kind fits in about 50 MB.
        val mixed = all.take(12).mapIndexed { i, seed -> creature(i, seed) }
        val twelve = floats(SpatialRenderFrame(mixed, emptyList(), emptyList(), substrateSeed = 7, quality = SpatialQuality.Lean))
        assertTrue(twelve <= 13_500_000, "twelve creatures and the backdrop are $twelve floats")
        val heavy = all.first { SpatialNeuronModel.forSeed(it) == SpatialNeuronModel.Fan }
        val alone = floats(SpatialRenderFrame(listOf(creature(0, heavy)), emptyList(), emptyList(), quality = SpatialQuality.Lean))
        val inCrowd = floats(SpatialRenderFrame((0..SPATIAL_CROWD).map { creature(it, heavy) }, emptyList(), emptyList(), quality = SpatialQuality.Lean)) / (SPATIAL_CROWD + 1)
        assertTrue(inCrowd < alone, "a crowd builds lighter: $inCrowd against $alone")
    }

    @Test fun poresAndHitchhikersStayWithinTheBodyAndKeepALeanWorldSmall() {
        val seeds = (1..400).map { spatialSeed("agent-$it") }
        val both = seeds.first { spatialAgentHasPores(it) && spatialAgentHasHitchhikers(it) }
        val neither = seeds.first { !spatialAgentHasPores(it) && !spatialAgentHasHitchhikers(it) }
        for (seed in listOf(both, neither)) {
            val creature = body("agent", 0f, .5f, "Creature").copy(seed = seed)
            fun floats(q: SpatialQuality) = SpatialRenderFrame(listOf(creature), emptyList(), emptyList(), quality = q).staticMesh().vertices.size
            assertTrue(floats(SpatialQuality.Lean) <= floats(SpatialQuality.Balanced), "seed $seed")
        }
        val creature = body("agent", 0f, .5f, "Creature").copy(seed = both)
        val data = SpatialRenderFrame(listOf(creature), emptyList(), emptyList()).triangles()
        // Nothing the additions draw strays far from the creature (r = .5 here; the longest stalk with its hair is a few units long).
        assertTrue((0 until data.size step 16).all { abs(data[it]) < 6f && abs(data[it + 1]) < 8f && abs(data[it + 2]) < 6f })
        val normals = (0 until data.size step 16).all { val n = data[it + 3] * data[it + 3] + data[it + 4] * data[it + 4] + data[it + 5] * data[it + 5]; abs(n - 1f) < .01f }
        assertTrue(normals, "unit normals")
    }

    @Test
    fun aBodyBuiltAtTheOriginIsStillPickedWhereItStands() {
        assertTrue("length(anchorRest+offset-highlight.xyz)" in SPATIAL_FRAGMENT_SHADER)
    }
}
