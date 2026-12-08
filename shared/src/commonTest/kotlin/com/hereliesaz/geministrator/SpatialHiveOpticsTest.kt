package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpatialHiveOpticsTest {
    @Test fun cocIsSmoothInDepthPastTheSharpSlab() {
        val camera=SpatialRenderCamera(SpatialPoint(0f,0f,0f),SpatialPoint(0f,0f,5f),false)
        val optics=camera.optics()
        assertEquals(5f,optics.focusDepth)
        // CoC = ramp((|focus - range| - slab) * aperture * gain), signed: positive in front of focus, negative behind.
        val perUnit=SPATIAL_FOCUS_APERTURE*SPATIAL_COC_GAIN
        val half=.5f/perUnit
        assertEquals(0f,optics.blurAt(SpatialPoint(0f,0f,5f)))
        assertEquals(0f,optics.blurAt(SpatialPoint(0f,0f,5f+SPATIAL_FOCAL_SLAB)),.0001f)
        // Halfway up the ramp is half the blur, on either side of focus; the ramp is a smoothstep.
        assertEquals(-.5f,optics.blurAt(SpatialPoint(0f,0f,5f+SPATIAL_FOCAL_SLAB+half)),.0001f)
        assertEquals(spatialCocRamp(.2f),optics.blurAt(SpatialPoint(0f,0f,5f-SPATIAL_FOCAL_SLAB-.2f/perUnit)),.0001f)
        assertEquals(-spatialCocRamp(.2f),optics.blurAt(SpatialPoint(0f,0f,5f+SPATIAL_FOCAL_SLAB+.2f/perUnit)),.0001f)
        // Camera range, not depth along the axis or distance between elements: equal ranges are equal blur.
        assertEquals(optics.blurAt(SpatialPoint(0f,0f,7f)),optics.blurAt(SpatialPoint(0f,7f,0f)),.0001f)
        assertEquals(-1f,optics.blurAt(SpatialPoint(0f,0f,100f)))
        assertEquals(-spatialCocRamp((1f-SPATIAL_FOCAL_SLAB)*SPATIAL_MEMORY_APERTURE*SPATIAL_COC_GAIN),camera.copy(memory=true).optics().blurAt(SpatialPoint(0f,0f,6f)),.0001f)
        assertEquals(0f,optics.blurAt(SpatialPoint(Float.NaN,0f,0f)))
    }

    @Test fun theRampIsFlatAtBothEndsAndNeverSteps() {
        assertEquals(0f,spatialCocRamp(0f));assertEquals(1f,spatialCocRamp(1f));assertEquals(.5f,spatialCocRamp(.5f),.0001f)
        assertEquals(0f,spatialCocRamp(-3f));assertEquals(1f,spatialCocRamp(9f))
        // Walking away from the subject, one hundredth of a unit at a time, the blur never jumps: no line shows where the lens lets go.
        val optics=SpatialRenderCamera(SpatialPoint.Origin,SpatialPoint(0f,0f,18f),false).optics()
        val step=.01f
        val steepest=1.5f*SPATIAL_FOCUS_APERTURE*SPATIAL_COC_GAIN*step
        var previous=optics.blurAt(SpatialPoint(0f,0f,0f))
        var z=step
        while(z<=36f) {
            val now=optics.blurAt(SpatialPoint(0f,0f,z))
            assertTrue(kotlin.math.abs(now-previous)<=steepest+.0002f,"blur jumps by ${now-previous} at range $z")
            previous=now;z+=step
        }
    }

    @Test fun movingTheCameraMovesTheFocalPlane() {
        val camera=SpatialRenderCamera(SpatialPoint.Origin,SpatialPoint(0f,0f,5f),false)
        val point=SpatialPoint(0f,0f,6f)
        assertTrue(camera.optics().blurAt(point)<0f)
        // An eye halfway between focus and the point puts both within the slab of each other.
        assertEquals(0f,camera.copy(eye=SpatialPoint(0f,0f,5.5f)).optics().blurAt(point))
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
        assertEquals(0f,camera.optics().blurAt(spatialMotionPoint(target,1.3f)))
    }

    @Test fun cocIsBoundedAndContinuousThroughTheSlabEdge() {
        val optics=SpatialRenderCamera(SpatialPoint.Origin,SpatialPoint(0f,0f,5f),false).optics()
        // A point at the eye (range clamped to .1) is far in front of focus, but the ramp is gradual, so not yet the full blur.
        assertEquals(spatialCocRamp((4.9f-SPATIAL_FOCAL_SLAB)*SPATIAL_FOCUS_APERTURE*SPATIAL_COC_GAIN),optics.blurAt(SpatialPoint.Origin),.0001f)
        val inside=optics.blurAt(SpatialPoint(0f,0f,5f+SPATIAL_FOCAL_SLAB-.001f))
        val outside=optics.blurAt(SpatialPoint(0f,0f,5f+SPATIAL_FOCAL_SLAB+.001f))
        assertTrue(inside==0f && outside in -.02f..0f)
    }

    @Test fun macroLensKeepsASubjectSharpAndDissolvesTheDeepFieldGradually() {
        val camera=SpatialRenderCamera(SpatialPoint.Origin,SpatialPoint(0f,0f,8f),false)
        val optics=camera.optics()
        // Inside the slab (a subject's own depth) is sharp; just past it the blur has barely begun (no edge); about 3 units past it
        // it is half strength; by 6 units past it the field is fully dissolved, so what is far is blurred, never gone.
        val perUnit=SPATIAL_FOCUS_APERTURE*SPATIAL_COC_GAIN
        assertEquals(0f,optics.blurAt(SpatialPoint(0f,0f,8f+SPATIAL_FOCAL_SLAB*.9f)))
        assertEquals(0f,optics.blurAt(SpatialPoint(0f,0f,8f-SPATIAL_FOCAL_SLAB*.9f)))
        assertTrue(optics.blurAt(SpatialPoint(0f,0f,8f+SPATIAL_FOCAL_SLAB+.2f)) in -.05f..0f)
        assertTrue(optics.blurAt(SpatialPoint(0f,0f,8f-SPATIAL_FOCAL_SLAB-.2f) ) in 0f..1f)
        assertTrue(optics.blurAt(SpatialPoint(0f,0f,8f+SPATIAL_FOCAL_SLAB+.5f/perUnit)) in -.6f..-.4f)
        assertEquals(-1f,optics.blurAt(SpatialPoint(0f,0f,8f+SPATIAL_FOCAL_SLAB+1.05f/perUnit)))
        assertEquals(-1f,optics.blurAt(SpatialPoint(0f,0f,60f)))
        assertTrue(optics.blurAt(SpatialPoint(0f,0f,1f)) in .3f..1f)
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
        // The near biosphere starts 10.5 units out; by 16 it is losing detail; the deep field further falls to the floor.
        assertTrue(spatialDetailScale(spatialTypicalBlur(16f)) < 1f)
        assertEquals(SPATIAL_DISSOLVED_DETAIL,spatialDetailScale(spatialTypicalBlur(90f)),.0001f)
        assertEquals(1f,spatialDetailScale(spatialTypicalBlur(.3f)))
    }

    @Test fun perPixelRangeFollowsTheViewRayAndMatchesTheProjection() {
        // On the axis, range is depth; toward a corner the same depth is farther from the eye.
        assertEquals(10f,spatialRangeFromDepth(10f,0f,0f,1.5f),.0001f)
        assertTrue(spatialRangeFromDepth(10f,1f,1f,1.5f)>10f)
        // A point projected by screenOf's convention lands at the NDC whose ray length is its true distance from the eye.
        val camera=SpatialRenderCamera(SpatialPoint(0f,0f,10f),SpatialPoint.Origin,false)
        val point=SpatialPoint(2f,1f,0f)
        val (fx,fy)=camera.screenOf(point,1.5f)!!
        val range=spatialRangeFromDepth(10f,fx*2f-1f,1f-fy*2f,1.5f)
        assertEquals((point-camera.eye).length(),range,.001f)
    }
}
