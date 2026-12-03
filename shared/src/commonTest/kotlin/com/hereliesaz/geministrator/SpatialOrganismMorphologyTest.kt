package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotEquals

class SpatialOrganismMorphologyTest {
    @Test fun recoveredFamiliesRetainDistinctSilhouettesAndSeedOrder() {
        assertEquals(SpatialMorphology.Knotted,spatialMorphology(0))
        assertEquals(SpatialMorphology.Canopy,spatialMorphology(3))
        assertEquals(SpatialMorphology.Elongated,spatialMorphology(-1))
        assertEquals(7,(0..15).map(::spatialMorphology).toSet().size)
        assertTrue(spatialMorphology(3).shape.x > 3f*spatialMorphology(3).shape.y)
        assertTrue(spatialMorphology(2).shape.y > 2f*spatialMorphology(2).shape.x)
    }

    @Test fun tissueHasWideRootsAndNarrowAsymmetricNeck() {
        assertEquals(1f,spatialNeuriteProfile(0f,1f),.0001f)
        assertEquals(1f,spatialNeuriteProfile(1f,1f),.0001f)
        assertTrue(spatialNeuriteProfile(.5f,1f) < .4f)
        assertNotEquals(spatialNeuriteProfile(.2f,1f),spatialNeuriteProfile(.8f,1f))
    }

    @Test fun liveMeshConsumesTheMorphologyAndRemainsDeterministic() {
        fun mesh(seed: Int): FloatArray {
            val b=SpatialRenderBody("creature",SpatialPoint.Origin,seed,"Creature","Pending",0f,1f)
            return SpatialRenderFrame(listOf(b),emptyList(),emptyList()).triangles()
        }
        val compact=mesh(1)
        val canopy=mesh(3)
        assertTrue(compact.contentEquals(mesh(1)))
        assertTrue(canopy.all(Float::isFinite))
        assertTrue(!compact.contentEquals(canopy))
    }
    @Test fun irregularLidAndCurvedIrisAreRendered() {
        val a=spatialEyelidProfile(0f,1f)
        val b=spatialEyelidProfile(3.1415927f,1f)
        assertNotEquals(a,b)
        assertTrue(a.first in .7f..1f && b.first in .7f..1f)
        val creature=SpatialRenderBody("agent",SpatialPoint.Origin,3,"Creature","Pending",0f,1f)
        val data=SpatialRenderFrame(listOf(creature),emptyList(),emptyList()).triangles()
        val colors=(6 until data.size step 16).map { Triple(data[it],data[it+1],data[it+2]) }.toSet()
        assertTrue(Triple(.012f,.025f,.038f) in colors)
        assertTrue(colors.size>20)
    }

    @Test fun sculptPullsRootShouldersOutAndRecessesEyeSockets() {
        val x=SpatialPoint(1f,0f,0f)
        val y=SpatialPoint(0f,1f,0f)
        val shape=SpatialPoint(1f,1f,1f)
        val neutral=spatialSomaOffset(x,shape,3,.15f,0f,emptyList(),emptyList())
        val shoulder=spatialSomaOffset(x,shape,3,.15f,0f,listOf(x),emptyList())
        val socket=spatialSomaOffset(x,shape,3,.15f,0f,emptyList(),listOf(x))
        assertTrue(shoulder.x-neutral.x>.25f)
        assertTrue(neutral.x-socket.x>.17f)
        assertEquals(spatialSomaOffset(y,shape,3,.15f,0f,emptyList(),emptyList()),
            spatialSomaOffset(y,shape,3,.15f,0f,listOf(x),listOf(x)))
        assertEquals(1f,spatialRootProfile(0f,0f),.0001f)
        assertEquals(.025f,spatialRootProfile(1f,0f),.0001f)
        assertTrue(spatialRootProfile(.75f,0f)<.25f)
    }

    @Test fun liveCreatureHasUnitNormalsHairAndAStalk() {
        val creature=SpatialRenderBody("weaver",SpatialPoint.Origin,3,"Creature","Pending",0f,1f)
        val data=SpatialRenderFrame(listOf(creature),emptyList(),emptyList()).triangles()
        for(i in 0 until data.size step 16) assertEquals(1f,SpatialPoint(data[i+3],data[i+4],data[i+5]).length(),.01f)
        // Hair is drawn in three materials now (plain, neon and ember fuzz); all of them share the hair roughness.
        val hairVertices=(0 until data.size step 16).count { data[it+13]==SPATIAL_HAIR_ROUGHNESS }
        assertTrue(hairVertices>1000,"sparse, fine hair, but a good deal of it")
        // One long stalk hangs well below the body, which is about its own radius tall.
        val lowest=(0 until data.size step 16).minOf { data[it+1] }
        assertTrue(lowest < -3f,"the stalk is long: lowest y was $lowest")
        assertTrue(data.all(Float::isFinite))
    }

    @Test fun dominantTaperedExtensionBelongsToSomeFamiliesOnly() {
        assertTrue(spatialMorphology(2).dominantAxon)
        assertTrue(spatialMorphology(3).dominantAxon)
        assertTrue(spatialMorphology(5).dominantAxon)
        assertTrue(!spatialMorphology(0).dominantAxon)
        assertTrue(!spatialMorphology(1).dominantAxon)
        assertTrue(!spatialMorphology(4).dominantAxon)
        assertTrue(!spatialMorphology(7).dominantAxon)
    }
}
