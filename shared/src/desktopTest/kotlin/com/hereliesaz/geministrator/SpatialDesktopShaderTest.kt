package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpatialDesktopShaderTest {
    @Test fun adaptsOnlyEsHeaderAndPrecision() {
        val sample = "#version 300 es\nprecision highp float;\nvoid main(){ gl_Position=vec4(1.0); }"
        assertEquals("#version 150\nvoid main(){ gl_Position=vec4(1.0); }", spatialDesktopShader(sample))
        assertFailsWith<IllegalArgumentException> { spatialDesktopShader("#version 120\n") }
    }

    @Test fun liveShadersKeepTheirProjectionAndMaterialExpressions() {
        val vertex = spatialDesktopShader(SPATIAL_VERTEX_SHADER)
        val fragment = spatialDesktopShader(SPATIAL_FRAGMENT_SHADER)
        assertTrue(vertex.startsWith("#version 150\n"))
        assertTrue(fragment.startsWith("#version 150\n"))
        assertTrue(vertex.contains("gl_Position=vec4(dot(d,right)/(tanHalf*aspect)"))
        assertTrue(fragment.contains("mix(vec3(.041,.145,.175),lit,fog)"))
        assertTrue(fragment.contains("glassGain>0.?lit*fog*glassGain"))
        assertFalse(vertex.contains("precision highp"))
        assertFalse(fragment.contains("precision highp"))
    }

    @Test fun opticalPassKeepsDepthTextureAndFullscreenTriangle() {
        val vertex=spatialDesktopShader(SPATIAL_OPTICS_VERTEX_SHADER)
        val fragment=spatialDesktopShader(SPATIAL_OPTICS_FRAGMENT_SHADER)
        assertTrue(vertex.contains("gl_VertexID"))
        assertTrue(fragment.contains("texelFetch(sceneDepth,p,0)"))
        assertTrue(fragment.contains("texelFetch(sceneColor,centerPixel,0)"))
        // The circle of confusion is per pixel from the depth buffer (cocFor); the colour alpha only says "in focus" for the memory network's strands.
        assertTrue(fragment.contains("float cocFor(ivec2 p,float z)"))
        // The thin lens, in the shader exactly as in SpatialOptics.radiusDpAtRange: .5 * lensPx * |focus - range| / range, held to the widest disc.
        assertTrue(fragment.contains("min(.5*lensPx*abs(delta)/max(.1,range),maxRadius)"))
        assertTrue(fragment.contains("uniform float focusDepth,lensPx,maxRadius,tanHalf;"))
        assertFalse(spatialDesktopShader(SPATIAL_VERTEX_SHADER).contains("blurAmount"))
        assertFalse(spatialDesktopShader(SPATIAL_FRAGMENT_SHADER).contains("blurAmount"))
        // Every edge of the blur is soft: a nearer tap counts by a ramp and by how far its own disc reaches, never by a hard depth threshold, and the
        // mip level a tap reads follows the radius it is spread over.
        assertTrue(fragment.contains("float nearer(float centerZ,float z)"))
        assertTrue(fragment.contains("float reaches(float reach,float radius)"))
        assertTrue(fragment.contains("float tapLod(float radius,float taps)"))
        // Bokeh: the disc is the aperture's outline, and a highlight outweighs its stored value, so a bright point spreads into a bright disc.
        assertTrue(fragment.contains("float blade(float angle)"))
        assertTrue(fragment.contains("float highlight(vec3 color)"))
        assertTrue(fragment.contains("/(edgeScale*edgeScale)"))
        assertFalse(fragment.contains("centerZ-.12"))
        assertFalse(fragment.contains("centerRadius>=.35"))
        assertTrue(fragment.startsWith("#version 150\n"))
        assertFalse(fragment.contains("precision highp"))
    }

    @Test fun materialResponseAndGlowAreUnrelatedToDefocus() {
        val vertex=spatialDesktopShader(SPATIAL_VERTEX_SHADER)
        val fragment=spatialDesktopShader(SPATIAL_FRAGMENT_SHADER)
        val optics=spatialDesktopShader(SPATIAL_OPTICS_FRAGMENT_SHADER)
        assertTrue(vertex.contains("materialResponse=material"))
        assertTrue(fragment.contains("lit+=pigment*emission"))
        // The skin's third value is the teal a stalk keeps, so the amber under-light is let off by it (and the else branch's glow never reaches the skin).
        assertTrue(fragment.contains("amberLet"))
        assertTrue(optics.contains("resolved+=glow/max(1.,glowWeight)*.64"))
        assertTrue(optics.contains("frag=vec4(resolved*vignette,1.)"))
        // The wide gather reads the colour's mip levels rather than raw pixels.
        assertTrue(optics.contains("textureLod(sceneColor"))
    }

    @Test fun theMemoryNetworkIsMarkedInFocusSoTheLensDoesNotBlurItAsTheWaterBehindIt() {
        val fragment=spatialDesktopShader(SPATIAL_FRAGMENT_SHADER)
        val optics=spatialDesktopShader(SPATIAL_OPTICS_FRAGMENT_SHADER)
        assertTrue(fragment.contains("float mark=(glassGain>0.&&abs(materialResponse.x-"+SPATIAL_MYCELIUM_ROUGHNESS+")<.002)?"+SPATIAL_GLASS_SHARP_MARK+":1."))
        assertTrue(fragment.contains("frag=vec4(shown,mark)"))
        assertTrue(optics.contains("centerCoc=center.a<"+SPATIAL_GLASS_SHARP_ALPHA+"?0.:cocFor(centerPixel,centerZ)"))
        // The mark reads as sharp and an ordinary pixel (alpha 1) does not.
        assertTrue(SPATIAL_GLASS_SHARP_MARK < SPATIAL_GLASS_SHARP_ALPHA && SPATIAL_GLASS_SHARP_ALPHA < 1f)
    }

    @Test fun noOtherMaterialSharesTheMyceliumsRoughness() {
        val others = listOf(
            SpatialMaterials.Solid, SpatialMaterials.Membrane, SpatialMaterials.Tissue, SpatialMaterials.NeuronSkin, SpatialMaterials.PlumedSkin,
            SpatialMaterials.QueenCore, SpatialMaterials.QueenRay, SpatialMaterials.QueenHalo, SpatialMaterials.ClerkGel, SpatialMaterials.EmberFuzz,
            SpatialMaterials.Cornea, SpatialMaterials.Iris, SpatialMaterials.Hair, SpatialMaterials.Organelle, SpatialMaterials.Spore, SpatialMaterials.Transfer,
        )
        assertEquals(SPATIAL_MYCELIUM_ROUGHNESS, SpatialMaterials.Mycelium.roughness)
        others.forEach { assertTrue(kotlin.math.abs(it.roughness - SPATIAL_MYCELIUM_ROUGHNESS) >= .002f, "a material shares the mycelium's roughness: $it") }
    }

    @Test fun aMyceliumStrandIsAFewPixelsAcrossInTheMemoryOverview() {
        // The thinnest strand a recorded association draws has width .015 (weight 0); the heaviest .063. A pixel at range 20 on a 1600 px screen is 2*focal*20/1600 units.
        val pixel = 2f * SPATIAL_FOCAL_SCALE * 20f / 1600f
        // The radius of the first ring of a strand's first tube segment, as the native core builds it (a centre, then the radius).
        fun radius(width: Float): Float {
            val strand = SpatialRenderCord(listOf(SpatialPoint.Origin, SpatialPoint(2f, 1f, 0f)), width, "Memory")
            return SpatialMeshBuilder().apply { memoryCords(listOf(strand)) }.myceliumParts().tubes[3]
        }
        assertEquals(radius(.001f), radius(.015f), "a thin strand is not drawn under the least radius")
        assertTrue(2f * radius(.015f) / pixel >= 3f, "the thinnest strand is under three pixels across")
        assertTrue(radius(.063f) > radius(.015f), "a heavier strand keeps its own, larger radius")
    }
}
