package com.hereliesaz.geministrator

import kotlin.math.exp

/**
 * Pixels of translucent geometry that should stay sharp (the memory network) carry this alpha in the scene colour; the lens reads anything
 * below [SPATIAL_GLASS_SHARP_ALPHA] as in focus. Everything else is written with alpha 1, and the lens writes alpha 1 to the screen.
 */
internal const val SPATIAL_GLASS_SHARP_MARK = .5f
internal const val SPATIAL_GLASS_SHARP_ALPHA = .75f

/**
 * The lens, as the blur needs it: where the eye is, how far away the focus is, and the disc ([discDp], on the sensor, in dp) a point at infinity makes
 * ([SpatialLens.infinityDiscDp]). [density] turns dp into the pixels the renderer works in. Everything else follows from the thin-lens equation.
 */
internal data class SpatialOptics(val eye: SpatialPoint, val focusDepth: Float, val discDp: Float, val density: Float = 1f) {
    /** [discDp] in pixels: the one number the optics shader needs from the lens. */
    val lensPx: Float get() = discDp * density

    /** The widest disc radius drawn, in pixels. */
    val maxRadiusPx: Float get() = SpatialLens.MAX_RADIUS_DP * density
}

/** The lens the camera has: its focal length and f-number (the overview stops down), focused where the camera is looking. */
internal fun SpatialRenderCamera.optics(): SpatialOptics {
    val distance = (focusPoint-eye).length()
    val focus = if(distance.isFinite()) distance else (gaze-eye).length()
    val fNumber = if(memory) SpatialLens.F_NUMBER_OVERVIEW else SpatialLens.F_NUMBER
    return SpatialOptics(eye, focus, SpatialLens.infinityDiscDp(focus, focalMm, fNumber), density)
}

/**
 * Radius, in dp, of the blur disc of a point [range] from the eye: the thin-lens disc `c = A |s2 - s1| / s2` (A the infinity disc), halved to a
 * radius, positive in front of the focus and negative behind it, held to the widest the renderer draws. Not finite is no blur. The optics pass
 * computes exactly this per pixel from the depth buffer ([SPATIAL_COC_GLSL]).
 */
internal fun SpatialOptics.radiusDpAtRange(range: Float): Float {
    if(!range.isFinite() || !focusDepth.isFinite() || !discDp.isFinite()) return 0f
    val focus=focusDepth.coerceAtLeast(.1f)
    val at=range.coerceAtLeast(.1f)
    val radius=.5f*discDp*kotlin.math.abs(focus-at)/at
    return kotlin.math.sign(focus-at)*minOf(radius,SpatialLens.MAX_RADIUS_DP)
}

/** The same, as a share of the widest disc, -1 to 1: what the level-of-detail and the name labels' fade want. */
internal fun SpatialOptics.cocAtRange(range: Float): Float = radiusDpAtRange(range)/SpatialLens.MAX_RADIUS_DP

/** The circle of confusion of a point in the world. */
internal fun SpatialOptics.blurAt(anchor: SpatialPoint): Float =
    if(anchor.finite() && eye.finite()) cocAtRange((anchor-eye).length()) else 0f

/** The blur disc's radius in dp of a point in the world. */
internal fun SpatialOptics.radiusDpAt(anchor: SpatialPoint): Float =
    if(anchor.finite() && eye.finite()) radiusDpAtRange((anchor-eye).length()) else 0f

/** Camera-to-subject range the world is framed at, with the middle of the macro range on a typical window; the typical-blur estimate below is taken there. */
internal const val SPATIAL_NOMINAL_FOCUS_RANGE = 28f

/** The share of mesh detail a fully dissolved element keeps. Its fine structure is invisible under the blur, so it is not built. */
internal const val SPATIAL_DISSOLVED_DETAIL = .4f

/** Below this |blur| an element is treated as sharp and keeps full detail; at [SPATIAL_DISSOLVED_BLUR] it keeps only [SPATIAL_DISSOLVED_DETAIL]. */
internal const val SPATIAL_SHARP_BLUR = .15f
internal const val SPATIAL_DISSOLVED_BLUR = .9f

/** Level of detail from a signed circle of confusion: 1 in the focal plane, falling linearly to [SPATIAL_DISSOLVED_DETAIL]. Not finite is full detail. */
internal fun spatialDetailScale(blur: Float): Float {
    if (!blur.isFinite()) return 1f
    val t = ((kotlin.math.abs(blur) - SPATIAL_SHARP_BLUR) / (SPATIAL_DISSOLVED_BLUR - SPATIAL_SHARP_BLUR)).coerceIn(0f, 1f)
    return 1f + (SPATIAL_DISSOLVED_DETAIL - 1f) * t
}

/**
 * The blur an element is likely to have, however the keeper orbits: the camera stands [SPATIAL_NOMINAL_FOCUS_RANGE] from the subject, so an
 * element [distanceFromSubject] off it is, seen side-on (the median view), hypot(focus, distance) from the camera. The mesh is built once,
 * so its detail cannot follow the live focus; this is the focus-independent stand-in.
 */
internal fun spatialTypicalBlur(distanceFromSubject: Float): Float {
    if (!distanceFromSubject.isFinite()) return 0f
    val focalMm = (SpatialLens.FOCAL_MIN_MM + SpatialLens.FOCAL_MAX_MM) / 2f
    val optics = SpatialOptics(SpatialPoint.Origin, SPATIAL_NOMINAL_FOCUS_RANGE, SpatialLens.infinityDiscDp(SPATIAL_NOMINAL_FOCUS_RANGE, focalMm, SpatialLens.F_NUMBER))
    val range = kotlin.math.sqrt(SPATIAL_NOMINAL_FOCUS_RANGE * SPATIAL_NOMINAL_FOCUS_RANGE + distanceFromSubject * distanceFromSubject)
    return optics.cocAtRange(range)
}

/** Ease optical focus independently of camera aim. */
internal fun advanceSpatialFocus(from: SpatialPoint, to: SpatialPoint, seconds: Float, reduced: Boolean): SpatialPoint {
    if(!to.finite()) return from
    if(reduced || !from.finite() || (to-from).length()<.0001f) return to
    if(!seconds.isFinite() || seconds<=0f) return from
    return from+(to-from)*(1f-exp(-seconds*5f))
}

/** Zero stays sharp; one is the normal response. Each element independently controls this scale. */
internal fun spatialBlurScale(value: Float): Float = if(value.isFinite()) value.coerceIn(0f,4f) else 1f

/** Distance from the eye of a surface at view depth [z] seen at normalized device coordinates ([ex], [ey]); what `cocFor` reconstructs per pixel. */
internal fun spatialRangeFromDepth(z: Float, ex: Float, ey: Float, aspect: Float, tanHalf: Float = SPATIAL_FOCAL_SCALE): Float {
    val x=ex*tanHalf*aspect; val y=ey*tanHalf
    return z*kotlin.math.sqrt(x*x+y*y+1f)
}

/** The same expression in GLSL; [range] is the distance from the eye, not the view depth. */
internal const val SPATIAL_COC_GLSL = """
// The thin lens: a point [range] from the eye, the focus at [focusDepth], makes a disc of radius .5 * lensPx * |focus - range| / range
// (lensPx is the disc of a point at infinity, in pixels). Positive in front of the focus, negative behind it, held to [maxRadius].
float cocOf(float range,float focusDepth,float lensPx,float maxRadius){
    float delta=max(.1,focusDepth)-max(.1,range);
    return sign(delta)*min(.5*lensPx*abs(delta)/max(.1,range),maxRadius);
}
"""

/** Fullscreen triangle, requiring no extra mesh or vertex buffer. */
internal const val SPATIAL_OPTICS_VERTEX_SHADER = """#version 300 es
precision highp float;
out vec2 uv;
void main(){
    uv=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));
    gl_Position=vec4(uv*2.-1.,0.,1.);
}"""

/** Taps of the gather in a surface's own disc, and of the pass that lets nearer, defocused surfaces spread over it. */
internal const val SPATIAL_OPTICS_OWN_TAPS = 32
internal const val SPATIAL_OPTICS_NEAR_TAPS = 24
/** The aperture's blades: an out-of-focus point is the shape of the opening, a nonagon here: near enough round to read as a lens, not a smudge. */
internal const val SPATIAL_OPTICS_BLADES = 9
/** How much more a bright pixel weighs in a gather than its 8-bit value says: a lamp is far brighter than white paper, so its disc stands out of the blur. */
internal const val SPATIAL_BOKEH_GAIN = 6f
/** The luminance where a pixel starts counting as a highlight. */
/** The share of the colour push an element keeps once fully out of focus: all of it (saturated looked better); lower it to quiet the distance. */
internal const val SPATIAL_DEFOCUS_CHROMA = 1f
internal const val SPATIAL_BOKEH_KNEE = .8f

/** Mip levels the gather may read: past this a texel is wider than any disc is. */
internal const val SPATIAL_OPTICS_MAX_LOD = 8f

/**
 * Resolve signed defocus, every edge of it soft.
 *  - A surface blurs over a disc of its own radius (the circle of confusion), however small: its taps are spread over that disc and each reads the
 *    colour's mip level whose texel matches the spacing between taps, so a wide disc is smooth and a narrow one is nearly the pixel itself (the
 *    mip level follows the radius, never a fixed one, or any blur at all would be the widest).
 *  - What lies nearer reaches the surface only through its own disc: a tap nearer than the surface counts by how far the tap's own radius reaches,
 *    so a sharp thing never bleeds into the blur behind it, and a blurred thing over another one (both beyond focus too) softens its edge outward.
 *    The nearness is a ramp, not a threshold.
 *  - A second, wider pass lets nearer surfaces in front of focus spread over what is sharper than they are, by the share of the surface they cover.
 * Background highlights get a restrained bokeh emphasis and a radially compressed aperture toward frame edges. The same taps gather bright color
 * into a separate focus-independent halo. This is LDR screen-space bloom, not a traced lens or HDR light transport.
 */
internal const val SPATIAL_OPTICS_FRAGMENT_SHADER = """#version 300 es
precision highp float;
// In a fragment shader an int is mediump and a sampler lowp unless said otherwise. A phone's GPU honours that (a desktop's and a browser's do
// not): the depth read below was quantised to nothing, so the blur never resolved and what it gathered flickered.
precision highp int;
precision highp sampler2D;
in vec2 uv;
uniform sampler2D sceneColor,sceneDepth;
uniform float focusDepth,lensPx,maxRadius,tanHalf;
out vec4 frag;
float eyeDepth(ivec2 p){
    float ndc=texelFetch(sceneDepth,p,0).r*2.-1.;
    return .20002/max(.0002,1.0002-ndc);
}
${SPATIAL_COC_GLSL}
// Per-pixel circle of confusion from the depth buffer: view depth becomes distance from the eye along this pixel's ray.
float cocFor(ivec2 p,float z){
    vec2 size=vec2(textureSize(sceneColor,0));
    vec2 e=(vec2(p)+.5)/size*2.-1.;
    float range=z*length(vec3(e.x*tanHalf*size.x/size.y,e.y*tanHalf,1.));
    return cocOf(range,focusDepth,lensPx,maxRadius);
}
vec3 farHighlight(vec3 color,float defocus){
    float luminance=dot(color,vec3(.2126,.7152,.0722));
    return color*(1.+.18*smoothstep(.55,.95,luminance)*defocus);
}
// The aperture's outline: how far out a heptagon's edge lies in this direction, relative to its inscribed circle. Fixed on screen.
float blade(float angle){
    float k=6.2831853/${SPATIAL_OPTICS_BLADES}.;
    return cos(.5*k)/cos(mod(angle,k)-.5*k);
}
// Highlights outweigh their stored value, so a bright point spreads into a bright disc instead of fading into the average.
float highlight(vec3 color){
    return 1.+${SPATIAL_BOKEH_GAIN}*smoothstep(${SPATIAL_BOKEH_KNEE},1.,dot(color,vec3(.2126,.7152,.0722)));
}
// How much nearer than the centre a tap is: 0 at the same depth (a surface's own tilt, a neighbouring cell), 1 once it is clearly in front.
float nearer(float centerZ,float z){
    return smoothstep(.02*centerZ,.09*centerZ,centerZ-z);
}
// Whether a disc of [reach] pixels covers a tap [radius] pixels away: one inside it, none outside, a soft edge between, so no tap flips on or off.
float reaches(float reach,float radius){
    return clamp((reach-radius)/max(1.,reach*.4)+.5,0.,1.);
}
// The mip level whose texel is about as wide as the gap between taps spread over a disc of [radius] pixels.
float tapLod(float radius,float taps){
    return clamp(log2(max(1.,radius*inversesqrt(taps)*1.3)),0.,${SPATIAL_OPTICS_MAX_LOD});
}
void main(){
    ivec2 extent=textureSize(sceneColor,0);
    vec2 size=vec2(extent);
    ivec2 centerPixel=clamp(ivec2(uv*size),ivec2(0),extent-1);
    vec4 center=texelFetch(sceneColor,centerPixel,0);
    float centerZ=eyeDepth(centerPixel),centerCoc=center.a<${SPATIAL_GLASS_SHARP_ALPHA}?0.:cocFor(centerPixel,centerZ);
    // The widest a disc is drawn, in pixels (a limit of the gather: the lens itself has none). Its radius is the lens's, in pixels, whatever the window is.
    // What is far away is blurred much more than what is near: a wide, soft defocus that grows with the screen, so the distance reads as water, not as small sharp things.
    float nearReach=maxRadius;
    float limit=max(8.,maxRadius*.3);
    float centerRadius=abs(centerCoc);
    // A per-pixel turn of the sample spiral turns its structure into fine noise, which a wide blur would otherwise show as rings.
    float turn=fract(sin(dot(vec2(centerPixel),vec2(12.9898,78.233)))*43758.5453)*6.2831853;
    vec2 edge=uv*2.-1.;
    vec2 radial=length(edge)>.001?normalize(edge):vec2(1.,0.);
    float compression=1.-.35*smoothstep(.35,1.25,length(edge));
    // 1. The surface's own disc.
    float centerLight=highlight(center.rgb);
    vec3 base=farHighlight(center.rgb,clamp(-centerCoc/maxRadius,0.,1.))*centerLight;
    float baseWeight=centerLight;
    if(centerRadius>.5){
        float lod=tapLod(centerRadius,${SPATIAL_OPTICS_OWN_TAPS}.);
        for(int i=0;i<${SPATIAL_OPTICS_OWN_TAPS};i++){
            float q=(float(i)+.5)/${SPATIAL_OPTICS_OWN_TAPS}.;
            float angle=float(i)*2.39996323+turn;
            // Squared into the polygon: the disc's edge is the aperture's, and its density is kept even.
            float edgeScale=blade(angle);
            float radius=centerRadius*sqrt(q)*edgeScale;
            vec2 offset=vec2(cos(angle),sin(angle))*radius;
            // Only the far gather uses cat-eye compression; near coverage keeps a circular footprint.
            if(centerCoc<0.)offset-=radial*dot(offset,radial)*(1.-compression);
            vec2 at=vec2(centerPixel)+.5+offset;
            ivec2 p=clamp(ivec2(at),ivec2(0),extent-1);
            float z=eyeDepth(p),sampleCoc=cocFor(p,z);
            float sampleRadius=abs(sampleCoc);
            // Not nearer: the centre's own disc decides, and this tap is inside it. Nearer: only if its own disc reaches here.
            float w=mix(1.,reaches(sampleRadius,radius),nearer(centerZ,z))/(edgeScale*edgeScale);
            vec3 tap=textureLod(sceneColor,at/size,lod).rgb;
            float light=highlight(tap);
            base+=farHighlight(tap,clamp(-sampleCoc/maxRadius,0.,1.))*w*light;
            baseWeight+=w*light;
        }
    }
    // 2. Nearer surfaces in front of focus spread over what lies behind them, by the share of the neighbourhood they cover.
    vec3 foreground=vec3(0.);
    float foregroundWeight=0.,coverage=0.;
    vec3 glow=vec3(0.);
    float glowWeight=0.;
    float glowLod=tapLod(nearReach,${SPATIAL_OPTICS_NEAR_TAPS}.);
    for(int i=0;i<${SPATIAL_OPTICS_NEAR_TAPS};i++){
        float q=(float(i)+.5)/${SPATIAL_OPTICS_NEAR_TAPS}.;
        float radius=nearReach*pow(q,1.5);
        float angle=float(i)*2.39996323+turn+1.7;
        vec2 at=vec2(centerPixel)+.5+vec2(cos(angle),sin(angle))*radius;
        ivec2 p=clamp(ivec2(at),ivec2(0),extent-1);
        float z=eyeDepth(p),sampleCoc=cocFor(p,z);
        // Bloom is optical scatter: bright sources can illuminate adjacent image pixels even
        // when both are in focus. Use a bounded color excess, not the signed alpha channel.
        float scatter=exp(-3.8*radius*radius/(limit*limit));
        vec3 glowColor=textureLod(sceneColor,at/size,glowLod).rgb;
        float brightness=max(glowColor.r,max(glowColor.g,glowColor.b));
        glow+=glowColor*max(0.,brightness-.72)*scatter;
        glowWeight+=scatter;
        if(sampleCoc>0.){
            float sampleRadius=sampleCoc;
            float covered=reaches(sampleRadius,radius)*nearer(centerZ,z);
            if(covered>0.){
                foreground+=textureLod(sceneColor,at/size,tapLod(sampleRadius,${SPATIAL_OPTICS_NEAR_TAPS}.)).rgb*covered;
                foregroundWeight+=covered;
                // Each tap stands for the ring of area its radius sweeps; a disc of its own radius spreads one unit of light over its area.
                coverage+=covered*3.*q*q*nearReach*nearReach/(max(sampleRadius,1.)*max(sampleRadius,1.)*${SPATIAL_OPTICS_NEAR_TAPS}.);
            }
        }
    }
    vec3 resolved=base/baseWeight;
    if(foregroundWeight>0.)resolved=mix(resolved,foreground/foregroundWeight,clamp(coverage,0.,1.));
    resolved+=glow/max(1.,glowWeight)*.64;
    // Colour is pushed hard: chroma about the pixel's own luminance is multiplied, less for what is already vivid, so the dull
    // greys and browns of the water turn teal, violet and coral while the pops of colour stay clear of white.
    float lum=dot(resolved,vec3(.2126,.7152,.0722));
    vec3 chroma=resolved-vec3(lum);
    float vivid=length(chroma);
    // What is out of focus is pushed less: averaging has already mixed its colours, and a lens leaves the distance quieter than the subject.
    float boost=2.3*(1.-.4*smoothstep(.3,.8,vivid))*mix(1.,${SPATIAL_DEFOCUS_CHROMA},clamp(abs(centerCoc)/maxRadius,0.,1.));
    resolved=max(vec3(0.),vec3(lum)+chroma*boost);
    // The prototype's vignette: the corners fall away toward the deep water.
    float vignette=1.-.55*smoothstep(.55,1.45,length(uv*2.-1.));
    frag=vec4(resolved*vignette,1.);
}"""
