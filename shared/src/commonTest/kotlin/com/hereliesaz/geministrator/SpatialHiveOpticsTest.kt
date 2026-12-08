package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpatialHiveOpticsTest {
    @Test fun equalCameraRangeRatherThanEqualDepthOrElementDistance() {
        val camera=SpatialRenderCamera(SpatialPoint(0f,0f,0f),SpatialPoint(0f,0f,5f),false)
        val optics=camera.optics()
        assertEquals(5f,optics.focusDepth)
        assertEquals(0f,optics.blurAt(SpatialPoint(3f,0f,4f),1f))
        assertEquals(0f,optics.blurAt(SpatialPoint(0f,0f,5f),4f))
        // At focal range 5, range 4 has positive 1/4 - 1/5 = .05; range 6
        // has negative 1/6 - 1/5 = -1/30. Offsets are measured past the sharp slab; both clamp to +-1 at this aperture.
        assertEquals(1f,optics.blurAt(SpatialPoint(0f,0f,4f),1f),.0001f)
        assertEquals(-1f,optics.blurAt(SpatialPoint(0f,0f,6f),1f),.0001f)
        assertTrue(optics.blurAt(SpatialPoint(3f,0f,5f),1f)<0f)
        assertEquals(-(1f-SPATIAL_FOCAL_SLAB)*(5f/6f)*SPATIAL_MEMORY_APERTURE*SPATIAL_COC_GAIN,camera.copy(memory=true).optics().blurAt(SpatialPoint(0f,0f,6f),1f),.0001f)
    }

    @Test fun multiplierAndMovingCameraChangeDefocusIndependently() {
        val camera=SpatialRenderCamera(SpatialPoint.Origin,SpatialPoint(0f,0f,5f),false)
        val point=SpatialPoint(0f,0f,6f)
        assertEquals(0f,camera.optics().blurAt(point,0f))
        // Range 6 against focus 5 is 1 off, .4 past the slab: (5/6) * .4 * aperture * gain, scaled by the multiplier.
        val unit=-(SPATIAL_FOCAL_SLAB.let { 1f-it })*(5f/6f)*SPATIAL_FOCUS_APERTURE*SPATIAL_COC_GAIN
        assertEquals((unit*.1f).coerceIn(-1f,1f),camera.optics().blurAt(point,.1f),.0001f)
        assertEquals((unit*2f).coerceIn(-1f,1f),camera.optics().blurAt(point,2f),.0001f)
        // An eye halfway between two anchors puts both at the same camera range.
        assertEquals(0f,camera.copy(eye=SpatialPoint(0f,0f,5.5f)).optics().blurAt(point,2f))
        assertEquals(1f,spatialBlurScale(Float.NaN))
        val next=advanceSpatialFocus(SpatialPoint.Origin,point,.1f,false)
        assertTrue(next.z in 2.35f..2.37f)
        assertEquals(point,advanceSpatialFocus(SpatialPoint.Origin,point,.1f,true))
    }

    @Test fun entireCreatureSharesAnchorAndIndependentBlurScale() {
        val site=SpatialPoint(2f,3f,4f)
        val body=SpatialRenderBody("focus",site,3,"Creature","Pending",0f,1f,.25f)
        val vertices=SpatialRenderFrame(listOf(body),emptyList(),emptyList()).triangles()
        assertTrue(vertices.isNotEmpty() && vertices.size%48==0)
        for(i in 0 until vertices.size step 16) {
            assertEquals(2f,vertices[i+9]);assertEquals(3f,vertices[i+10]);assertEquals(4f,vertices[i+11])
            assertEquals(.25f,vertices[i+12])
        }
        val line=SpatialRenderCord(listOf(SpatialPoint.Origin,SpatialPoint(0f,0f,2f)),.1f,"Dependency",2f)
        val cord=SpatialRenderFrame(emptyList(),emptyList(),listOf(line)).triangles()
        assertEquals(setOf(0f,2f),(0 until cord.size step 16).map { cord[it+11] }.toSet())
        assertTrue((0 until cord.size step 16).all { cord[it+12]==2f })
    }

    @Test fun selectedMovingElementRetainsOpticalFocusDuringManualAim() {
        val target=SpatialPoint(3f,0f,0f)
        val camera=SpatialCameraState().pan(SpatialPoint(1f,1f,0f)).renderCamera(1.3f,target)
        assertTrue(camera.focusPoint!=camera.gaze)
        assertEquals(0f,camera.optics().blurAt(spatialMotionPoint(target,1.3f),4f))
    }

    @Test fun reciprocalDefocusIsBoundedAndContinuousThroughFocus() {
        val camera=SpatialRenderCamera(SpatialPoint.Origin,SpatialPoint(0f,0f,5f),false)
        val optics=camera.optics()
        assertEquals(1f,optics.blurAt(SpatialPoint.Origin,1f))
        assertEquals(-1f,optics.blurAt(SpatialPoint(0f,0f,100f),4f))
        assertEquals(0f,optics.blurAt(SpatialPoint.Origin,0f))
        val near=optics.blurAt(SpatialPoint(0f,0f,4.999f),1f)
        val far=optics.blurAt(SpatialPoint(0f,0f,5.001f),1f)
        assertTrue(near in 0f.. .001f && far in -.001f..0f)
        assertEquals(0f,camera.copy(focusPoint=SpatialPoint.Origin).optics().blurAt(SpatialPoint.Origin,1f))
    }

    @Test fun macroLensDefocusesQuicklyBehindAndInFrontOfASubjectAtTypicalRange() {
        val camera=SpatialRenderCamera(SpatialPoint.Origin,SpatialPoint(0f,0f,8f),false)
        val optics=camera.optics()
        // The subject is sharp; a neighbour one unit off is already visibly soft; the deep field is fully dissolved.
        // Inside the slab (a subject's own depth) is sharp; just past it, blur is already strong; a few units off is fully dissolved.
        assertEquals(0f,optics.blurAt(SpatialPoint(0f,0f,8f+SPATIAL_FOCAL_SLAB*.9f),1f))
        assertEquals(0f,optics.blurAt(SpatialPoint(0f,0f,8f-SPATIAL_FOCAL_SLAB*.9f),1f))
        assertTrue(optics.blurAt(SpatialPoint(0f,0f,8f+SPATIAL_FOCAL_SLAB+.2f),1f)< -.4f)
        assertTrue(optics.blurAt(SpatialPoint(0f,0f,8f-SPATIAL_FOCAL_SLAB-.2f),1f)> .4f)
        assertEquals(-1f,optics.blurAt(SpatialPoint(0f,0f,14f),1f))
        assertEquals(1f,optics.blurAt(SpatialPoint(0f,0f,4f),1f))
        // Narrow field: the projection scale the shaders and framing share is a long lens.
        assertTrue(SPATIAL_FOCAL_SCALE<.3f)
    }

    @Test fun detailFallsWithDefocusAndNeverBelowTheDissolvedFloor() {
        assertEquals(1f,spatialDetailScale(0f))
        assertEquals(1f,spatialDetailScale(.1f))
        assertEquals(SPATIAL_DISSOLVED_DETAIL,spatialDetailScale(1f),.0001f)
        assertEquals(SPATIAL_DISSOLVED_DETAIL,spatialDetailScale(-1f),.0001f)
        assertTrue(spatialDetailScale(.5f) in SPATIAL_DISSOLVED_DETAIL..1f)
        assertTrue(spatialDetailScale(.3f)>spatialDetailScale(.6f))
        assertEquals(1f,spatialDetailScale(Float.NaN))
    }

    @Test fun peripheralCellsAreTypicallyDissolvedAndTheSubjectIsNot() {
        assertEquals(1f,spatialDetailScale(spatialTypicalBlur(0f)))
        // The near biosphere starts 10.5 units out, the deep field further: both fall to the floor.
        assertEquals(SPATIAL_DISSOLVED_DETAIL,spatialDetailScale(spatialTypicalBlur(11f)),.0001f)
        assertEquals(SPATIAL_DISSOLVED_DETAIL,spatialDetailScale(spatialTypicalBlur(38f)),.0001f)
        assertEquals(0f,spatialTypicalBlur(5f,0f))
    }
}
