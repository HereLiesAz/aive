package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpatialHiveOpticsTest {
    /** A camera at the origin looking down +z at [focus] units, with the lens given. */
    private fun camera(focus: Float, focalMm: Float = 80f, memory: Boolean = false) =
        SpatialRenderCamera(SpatialPoint(0f,0f,0f),SpatialPoint(0f,0f,focus),memory,focalMm=focalMm)

    @Test fun theBlurIsTheThinLensDisc() {
        val focus=30f
        val optics=camera(focus).optics()
        assertEquals(focus,optics.focusDepth)
        // c = f^2 / (N (s1 - f)) * |s2 - s1| / s2, on the sensor, in mm; the radius in dp is half of it times the dp per mm.
        val f=80f; val n=SpatialLens.F_NUMBER
        val s1=focus*SpatialLens.METERS_PER_UNIT*1000f
        val infinity=f*f/(n*(s1-f))
        assertEquals(infinity*SpatialLens.DP_PER_MM,optics.discDp,.001f)
        val at=45f
        val expected=.5f*infinity*SpatialLens.DP_PER_MM*(focus-at)/at
        assertEquals(expected,optics.radiusDpAtRange(at),.001f)
        // In focus is exactly sharp, in front is positive, behind is negative, and the same depth difference is a smaller disc the further away it is.
        assertEquals(0f,optics.radiusDpAtRange(focus))
        assertTrue(optics.radiusDpAtRange(20f)>0f && optics.radiusDpAtRange(40f)<0f)
        assertTrue(kotlin.math.abs(optics.radiusDpAtRange(focus-10f))>kotlin.math.abs(optics.radiusDpAtRange(focus+10f)),"ten units nearer blurs more than ten units farther")
    }

    @Test fun whatIsInfinitelyFarSaturatesAtTheInfinityDisc() {
        val optics=camera(30f).optics()
        // Half the infinity disc, unless that is wider than the renderer draws.
        val limit=minOf(.5f*optics.discDp,SpatialLens.MAX_RADIUS_DP)
        assertEquals(-limit,optics.radiusDpAtRange(1_000_000f),limit*.001f)
        assertTrue(kotlin.math.abs(optics.radiusDpAtRange(300f))<=limit)
        val wide=camera(300f,focalMm=60f,memory=true).optics()
        assertEquals(-.5f*wide.discDp,wide.radiusDpAtRange(1_000_000f),.5f*wide.discDp*.001f)
    }

    @Test fun aLongerLensOrAWiderApertureBlursMore() {
        val shortLens=camera(30f,focalMm=60f).optics()
        val longLens=camera(30f,focalMm=105f).optics()
        assertTrue(longLens.discDp>shortLens.discDp)
        // The overview stops down, so the same camera is softer in the working view than in it.
        assertTrue(camera(30f).optics().discDp>camera(30f,memory=true).optics().discDp)
        // Blur follows 1/N exactly.
        assertEquals(SpatialLens.F_NUMBER_OVERVIEW/SpatialLens.F_NUMBER,camera(30f).optics().discDp/camera(30f,memory=true).optics().discDp,.001f)
    }

    @Test fun theBlurIsAlwaysTheSameSizeInDpWhateverTheWindow_theWindowOnlyCrops() {
        // The disc depends on the lens and the focus, never the window: only the focal length (which the frame chooses) differs.
        val a=camera(30f,focalMm=SpatialLens.focalMm(400f,800f)).optics()
        val b=camera(30f,focalMm=SpatialLens.focalMm(400f,800f)).copy(density=3f).optics()
        assertEquals(a.discDp,b.discDp)
        assertEquals(a.lensPx*3f,b.lensPx*1f,.001f*a.lensPx*3f,"pixels are dp times the density")
        // A bigger window shows more sensor at the same scale: the same height in dp is the same field for the same lens.
        assertTrue(SpatialLens.tanHalf(900f,60f)>SpatialLens.tanHalf(900f,105f),"a longer lens frames narrower")
        assertEquals(SPATIAL_FOCAL_SCALE,SpatialLens.tanHalf(SpatialLens.SENSOR_HEIGHT_MM*SpatialLens.DP_PER_MM,SpatialLens.DEFAULT_FOCAL_MM),.0001f)
    }

    @Test fun theFrameChoosesTheFocalLengthAlongACurve() {
        assertEquals(SpatialLens.FOCAL_MIN_MM,SpatialLens.focalMm(300f,500f))
        assertEquals(SpatialLens.FOCAL_MAX_MM,SpatialLens.focalMm(2000f,1400f))
        var last=SpatialLens.focalMm(300f,300f)
        var biggestStep=0f
        var side=300f
        while(side<=1400f) {
            val now=SpatialLens.focalMm(side,side)
            assertTrue(now>=last-.0001f,"never shorter on a bigger frame")
            biggestStep=maxOf(biggestStep,now-last)
            last=now;side+=5f
        }
        assertTrue(biggestStep<1f,"no step: $biggestStep mm")
        assertEquals(SpatialLens.DEFAULT_FOCAL_MM,SpatialLens.focalMm(0f,100f))
    }

    @Test fun theLensCannotFocusNearerThanLifeSize() {
        val focal=100f
        assertEquals(SpatialLens.infinityDiscDp(2f*focal/(SpatialLens.METERS_PER_UNIT*1000f),focal,2.8f),SpatialLens.infinityDiscDp(1f,focal,2.8f),.0001f)
        assertEquals(0f,SpatialLens.infinityDiscDp(Float.NaN,focal,2.8f))
        assertEquals(0f,SpatialLens.infinityDiscDp(30f,focal,0f))
    }

    @Test fun theCameraRangeNotTheAxisDecidesTheBlur() {
        val optics=camera(30f).optics()
        assertEquals(optics.blurAt(SpatialPoint(0f,0f,45f)),optics.blurAt(SpatialPoint(0f,45f,0f)),.0001f)
        assertEquals(0f,optics.blurAt(SpatialPoint(Float.NaN,0f,0f)))
        assertTrue(optics.blurAt(SpatialPoint(0f,0f,1_000f))>=-1f)
    }

    @Test fun walkingAwayFromTheSubjectTheBlurNeverJumps() {
        val optics=camera(30f).optics()
        var previous=optics.radiusDpAtRange(.1f)
        var z=.2f
        var biggest=0f
        while(z<=300f) {
            val now=optics.radiusDpAtRange(z)
            biggest=maxOf(biggest,kotlin.math.abs(now-previous)/.05f)
            previous=now;z+=.05f
        }
        // Past the nearest 1.0 the slope is the lens's own, |A/2 * s1 / s2^2|, never a step; near the eye it is steep but finite.
        assertTrue(biggest<2_000f,"steepest ${biggest} dp per unit")
    }

    @Test fun movingTheCameraMovesTheFocalPlane() {
        val cam=SpatialRenderCamera(SpatialPoint.Origin,SpatialPoint(0f,0f,5f),false)
        val point=SpatialPoint(0f,0f,6f)
        assertTrue(cam.optics().blurAt(point)<0f)
        // An eye halfway between focus and the point puts the point in front of the new focus by a little, behind it by nothing.
        val moved=cam.copy(eye=SpatialPoint(0f,0f,5.5f),focusPoint=SpatialPoint(0f,0f,5.5f+.5f))
        assertEquals(0f,moved.optics().blurAt(SpatialPoint(0f,0f,6f)),.0001f)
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
        // Further from the subject is never sharper; the deep field is well past it.
        assertTrue(spatialDetailScale(spatialTypicalBlur(16f)) >= spatialDetailScale(spatialTypicalBlur(40f)))
        assertTrue(spatialDetailScale(spatialTypicalBlur(90f)) < 1f)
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
