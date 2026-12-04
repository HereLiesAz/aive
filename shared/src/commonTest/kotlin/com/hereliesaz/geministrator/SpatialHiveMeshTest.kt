package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.math.abs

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
        // (On the skin the third value is not light: it is the teal a stalk keeps from the amber under-light, 0 to 1; see spatialSkin.)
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

    @Test fun connectingNeuronTailsAnchorOutgoingTissue() {
        for (seed in listOf(13, 14, 15, 21, 22)) {
            val creature = body("connecting-neuron", 2f, .5f, "Creature").copy(seed = seed)
            val end = creature.outgoingTissueOrigin()
            assertTrue(end.y < creature.position.y)
            assertEquals(end, creature.copy(form = "ProgrammaticNeuron").outgoingTissueOrigin())
            assertEquals(creature.position, creature.copy(form = "Egg").outgoingTissueOrigin())
            assertEquals(creature.position, creature.copy(seed = 3).outgoingTissueOrigin())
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
        assertEquals(withPores, seeds.filter(::spatialAgentHasPores), "chosen by the seed alone")
        // Every body kind built by the agent mesh turns up with pores and without them; the plumed kind is built apart and has none.
        for (kind in SpatialNeuronModel.entries.filter { it != SpatialNeuronModel.Plumed }) {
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
        assertTrue(withRiders.size in 50..190, "hitchhikers on ${withRiders.size} of 400")
        for (seed in seeds.take(24)) {
            assertEquals(spatialAgentHasHitchhikers(seed), armour in agentMaterials(seed, SpatialQuality.Balanced), "seed $seed")
            assertEquals(spatialAgentHasHitchhikers(seed), armour in agentMaterials(seed, SpatialQuality.Cinematic), "seed $seed")
            assertFalse(armour in agentMaterials(seed, SpatialQuality.Lean), "a Lean world draws no hitchhikers (seed $seed)")
        }
    }

    @Test fun theSeparatelyBuiltPlumedKindIsNeverSaidToCarryPoresOrHitchhikers() {
        val plumed = (1..2000).map { spatialSeed("agent-$it") }.filter { SpatialNeuronModel.forSeed(it) == SpatialNeuronModel.Plumed }
        assertTrue(plumed.isNotEmpty())
        for (seed in plumed.take(12)) {
            assertFalse(spatialAgentHasPores(seed) || spatialAgentHasHitchhikers(seed), "seed $seed")
            val materials = agentMaterials(seed, SpatialQuality.Balanced)
            assertFalse(pore in materials || armour in materials, "seed $seed")
        }
    }

    @Test fun anAgentsStalkShadesFromTealAtTheBodyToOrangeAtTheFoot() {
        val skin = SpatialMaterials.NeuronSkin
        // The plumed, sail and fan kinds are built with no stalk of this kind: they are not asked to shade teal to orange.
        val noStalk = setOf(SpatialNeuronModel.Plumed, SpatialNeuronModel.Sail, SpatialNeuronModel.Fan)
        val seeds = (1..120).map { spatialSeed("agent-$it") }.filter { SpatialNeuronModel.forSeed(it) !in noStalk }
        for (seed in seeds) for (quality in listOf(SpatialQuality.Lean, SpatialQuality.Balanced)) {
            val creature = body("agent", 0f, .5f, "Creature").copy(seed = seed)
            val data = SpatialRenderFrame(listOf(creature), emptyList(), emptyList(), quality = quality).triangles()
            val at = (0 until data.size step 16).filter { data[it + 13] == skin.roughness && data[it + 14] == skin.transmission }
            fun mean(rows: List<Int>) = Triple(rows.map { data[it + 6] }.average(), rows.map { data[it + 7] }.average(), rows.map { data[it + 8] }.average())
            // Where the body runs into the stalk the shader is told to keep the teal (the skin's third value reaches 1): that is teal.
            val top = mean(at.filter { data[it + 15] >= .99f }.also { assertTrue(it.isNotEmpty(), "seed $seed has a stalk top") })
            assertTrue(top.second > top.first * 1.5 && top.third > top.first * 1.5, "stalk top is teal-dominant: $top (seed $seed)")
            // The far end of the stalk, its lowest skin, is orange: red over green over blue.
            val lowest = at.sortedBy { data[it + 1] }.take(at.size / 40 + 4)
            val foot = mean(lowest)
            assertTrue(foot.first > foot.second * 1.15 && foot.first > foot.third * 1.5, "stalk foot is orange-dominant: $foot (seed $seed)")
            assertTrue(lowest.all { data[it + 15] < .2f }, "the foot lets the amber light back in (seed $seed)")
            // The body keeps its own look: its skin, away from the neck, carries none of the stalk's protection.
            assertTrue(at.any { data[it + 15] == 0f })
        }
        // Teal is not one colour for every creature: the cool pop nudges it, a little, by seed.
        assertTrue(seeds.map { agentStalkEnds(agentColors(it)).first }.toSet().size > 3)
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
}
