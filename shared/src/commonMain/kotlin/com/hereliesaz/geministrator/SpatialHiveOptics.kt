package com.hereliesaz.geministrator

import kotlin.math.exp

/**
 * Macro-lens tuning. Aperture scales the circle of confusion per unit of camera-range difference past the sharp slab: at 1.4 (times gain 6)
 * blur is full strength about .12 units beyond it. Memory overview keeps its wide focus. Gain is shared with the GLSL.
 */
internal const val SPATIAL_FOCUS_APERTURE = 1.4f

/** Half-thickness, in world units, of the sharp slab round the focal plane: a subject's own depth, so only what is beyond its skin blurs. */
internal const val SPATIAL_FOCAL_SLAB = .6f
internal const val SPATIAL_MEMORY_APERTURE = .012f
internal const val SPATIAL_COC_GAIN = 6f

/** Maximum blur radius as a fraction of surface height, and its pixel clamps: near (in front of focus) and far (behind it). */
internal const val SPATIAL_NEAR_BLUR_FRACTION = .28f
internal const val SPATIAL_FAR_BLUR_FRACTION = .42f
internal const val SPATIAL_NEAR_BLUR_MIN_PX = 12f
internal const val SPATIAL_NEAR_BLUR_MAX_PX = 220f
internal const val SPATIAL_FAR_BLUR_MIN_PX = 20f
internal const val SPATIAL_FAR_BLUR_MAX_PX = 420f

/** Focal element range measured from the camera, not distance between elements or eye-space Z. */
internal data class SpatialOptics(val eye: SpatialPoint, val focusDepth: Float, val aperture: Float)

/** Retain the wider focus range of the memory overview. */
internal fun SpatialRenderCamera.optics(): SpatialOptics {
    val distance = (focusPoint-eye).length()
    return SpatialOptics(eye, if(distance.isFinite()) distance else (gaze-eye).length(),
        if(memory) SPATIAL_MEMORY_APERTURE else SPATIAL_FOCUS_APERTURE)
}

/** Camera-to-subject range the world is framed at (fitDistance on a phone is about this); the typical-blur estimate below is taken there. */
internal const val SPATIAL_NOMINAL_FOCUS_RANGE = 18f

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
    val optics = SpatialOptics(SpatialPoint.Origin, SPATIAL_NOMINAL_FOCUS_RANGE, SPATIAL_FOCUS_APERTURE)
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

/**
 * Signed, normalized circle of confusion of a surface [range] from the eye: positive in front of focus, negative behind it,
 * CoC = (|focus - range| - slab) * aperture * gain, linear in depth, zero inside the sharp slab, clamped to +-1.
 * The optics pass computes exactly this per pixel from the depth buffer ([SPATIAL_COC_GLSL]).
 */
internal fun SpatialOptics.cocAtRange(range: Float): Float {
    if(!range.isFinite() || !focusDepth.isFinite()) return 0f
    val delta=focusDepth.coerceAtLeast(.1f)-range.coerceAtLeast(.1f)
    val off=if(delta>0f) maxOf(0f,delta-SPATIAL_FOCAL_SLAB) else minOf(0f,delta+SPATIAL_FOCAL_SLAB)
    return (off*aperture*SPATIAL_COC_GAIN).coerceIn(-1f,1f)
}

/** The circle of confusion of a point in the world. */
internal fun SpatialOptics.blurAt(anchor: SpatialPoint): Float =
    if(anchor.finite() && eye.finite()) cocAtRange((anchor-eye).length()) else 0f

/** Distance from the eye of a surface at view depth [z] seen at normalized device coordinates ([ex], [ey]); what `cocFor` reconstructs per pixel. */
internal fun spatialRangeFromDepth(z: Float, ex: Float, ey: Float, aspect: Float): Float {
    val x=ex*SPATIAL_FOCAL_SCALE*aspect; val y=ey*SPATIAL_FOCAL_SCALE
    return z*kotlin.math.sqrt(x*x+y*y+1f)
}

/** The same expression in GLSL; [range] is the distance from the eye, not the view depth. */
internal const val SPATIAL_COC_GLSL = """
float cocOf(float range,float focusDepth,float aperture){
    float delta=max(.1,focusDepth)-max(.1,range);
    float off=sign(delta)*max(0.,abs(delta)-${SPATIAL_FOCAL_SLAB});
    return clamp(off*aperture*${SPATIAL_COC_GAIN},-1.,1.);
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

/**
 * Resolve signed defocus using depth-tested, matched color/depth samples.
 * The far layer gathers only into an already defocused center, while a nearer defocused
 * silhouette can contribute coverage over the farther layer. Background highlights get
 * a restrained bokeh emphasis and a radially compressed aperture toward frame edges.
 * The same bounded sample pattern gathers bright color into a separate focus-independent halo.
 * This is LDR screen-space bloom, not a traced lens or HDR light transport.
 */
internal const val SPATIAL_OPTICS_FRAGMENT_SHADER = """#version 300 es
precision highp float;
// In a fragment shader an int is mediump and a sampler lowp unless said otherwise. A phone's GPU honours that (a desktop's and a browser's do
// not): the depth read below was quantised to nothing, so the blur never resolved and what it gathered flickered.
precision highp int;
precision highp sampler2D;
in vec2 uv;
uniform sampler2D sceneColor,sceneDepth;
uniform float focusDepth,aperture;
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
    float range=z*length(vec3(e.x*${SPATIAL_FOCAL_SCALE}*size.x/size.y,e.y*${SPATIAL_FOCAL_SCALE},1.));
    return cocOf(range,focusDepth,aperture);
}
float diskWeight(float radius,float footprint){
    return 1.-smoothstep(max(0.,footprint-.75),footprint+.75,radius);
}
vec3 farHighlight(vec3 color,float defocus){
    float luminance=dot(color,vec3(.2126,.7152,.0722));
    return color*(1.+.18*smoothstep(.55,.95,luminance)*defocus);
}
void main(){
    ivec2 extent=textureSize(sceneColor,0);
    vec2 size=vec2(extent);
    ivec2 centerPixel=clamp(ivec2(uv*size),ivec2(0),extent-1);
    vec4 center=texelFetch(sceneColor,centerPixel,0);
    float centerZ=eyeDepth(centerPixel),centerCoc=cocFor(centerPixel,centerZ);
    float limit=clamp(size.y*${SPATIAL_NEAR_BLUR_FRACTION},${SPATIAL_NEAR_BLUR_MIN_PX},${SPATIAL_NEAR_BLUR_MAX_PX});
    // What is far away is blurred much more than what is near: a wide, soft defocus that grows with the screen, so the distance reads as water, not as small sharp things.
    float farLimit=clamp(size.y*${SPATIAL_FAR_BLUR_FRACTION},${SPATIAL_FAR_BLUR_MIN_PX},${SPATIAL_FAR_BLUR_MAX_PX});
    float reach=max(limit,farLimit);
    // A wide disc is gathered from the colour's mip levels, not its pixels: few taps, smooth blobs (each level averages the pixels under it).
    float lodFar=clamp(log2(max(1.,farLimit*.22)),0.,6.),lodNear=clamp(log2(max(1.,limit*.22)),0.,6.);
    float lodBase=centerCoc<0.?lodFar:lodNear;
    float centerRadius=abs(centerCoc)*(centerCoc<0.?farLimit:limit*1.15);
    // A per-pixel turn of the sample spiral turns its structure into fine noise, which a wide far blur would otherwise show as rings.
    float turn=fract(sin(dot(vec2(centerPixel),vec2(12.9898,78.233)))*43758.5453)*6.2831853;
    vec2 edge=uv*2.-1.;
    vec2 radial=length(edge)>.001?normalize(edge):vec2(1.,0.);
    float compression=1.-.35*smoothstep(.35,1.25,length(edge));
    vec3 base=farHighlight(center.rgb,max(0.,-centerCoc));
    float baseWeight=1.;
    vec3 foreground=vec3(0.);
    float foregroundWeight=0.;
    vec3 glow=vec3(0.);
    float glowWeight=0.;
    for(int i=0;i<32;i++){
        float q=(float(i)+.5)/32.;
        float radius=reach*1.15*pow(q,1.5);
        float angle=float(i)*2.39996323+turn;
        vec2 wide=vec2(cos(angle),sin(angle))*radius;
        // Only the far gather reaches wide. The near gather and the glow keep their own, shorter reach (the same samples, drawn in).
        float shorten=limit/reach;
        vec2 offset=wide*shorten;
        float nearRadius=radius*shorten;
        // Only the far gather uses cat-eye compression; near coverage keeps a circular footprint.
        vec2 farOffset=wide-radial*dot(wide,radial)*(1.-compression);
        vec2 baseOffset=centerCoc<0.?farOffset:offset;
        ivec2 p=clamp(ivec2(vec2(centerPixel)+.5+baseOffset),ivec2(0),extent-1);
        vec4 sampleColor=textureLod(sceneColor,(vec2(p)+.5)/size,lodBase);
        float z=eyeDepth(p),sampleCoc=cocFor(p,z);
        // A sharp center never gathers background. A far center does not gather nearer surfaces.
        // A near center may reveal farther colors as its defocused silhouette softens.
        if(centerRadius>=.35 && (z>=centerZ-.12 || abs(z-centerZ)<.12)){
            float w=diskWeight(centerCoc<0.?radius:nearRadius,centerRadius);
            if(centerCoc<0. && sampleCoc>=0.)w=0.;
            base+=farHighlight(sampleColor.rgb,max(0.,-sampleCoc))*w;
            baseWeight+=w;
        }
        ivec2 nearPixel=clamp(ivec2(vec2(centerPixel)+.5+offset),ivec2(0),extent-1);
        vec4 nearColor=textureLod(sceneColor,(vec2(nearPixel)+.5)/size,lodNear);
        float nearZ=eyeDepth(nearPixel),nearCoc=cocFor(nearPixel,nearZ);
        // Bloom is optical scatter: bright sources can illuminate adjacent image pixels even
        // when both are in focus. Use a bounded color excess, not the signed alpha channel.
        float scatter=exp(-3.8*nearRadius*nearRadius/(limit*limit));
        float brightness=max(nearColor.r,max(nearColor.g,nearColor.b));
        vec3 bright=nearColor.rgb*max(0.,brightness-.72);
        glow+=bright*scatter;
        glowWeight+=scatter;
        if(nearCoc>0. && nearZ<centerZ-.12){
            float footprint=nearCoc*limit*1.15;
            if(footprint>=.35){
                float w=diskWeight(nearRadius,footprint);
                foreground+=nearColor.rgb*w;
                foregroundWeight+=w;
            }
        }
    }
    vec3 resolved=base/baseWeight;
    if(foregroundWeight>0.){
        float coverage=clamp(foregroundWeight/12.,0.,1.);
        resolved=mix(resolved,foreground/foregroundWeight,coverage);
    }
    resolved+=glow/max(1.,glowWeight)*.64;
    // Colour is pushed hard: chroma about the pixel's own luminance is multiplied, less for what is already vivid, so the dull
    // greys and browns of the water turn teal, violet and coral while the pops of colour stay clear of white.
    float lum=dot(resolved,vec3(.2126,.7152,.0722));
    vec3 chroma=resolved-vec3(lum);
    float vivid=length(chroma);
    float boost=2.3*(1.-.4*smoothstep(.3,.8,vivid));
    resolved=max(vec3(0.),vec3(lum)+chroma*boost);
    // The prototype's vignette: the corners fall away toward the deep water.
    float vignette=1.-.55*smoothstep(.55,1.45,length(uv*2.-1.));
    frag=vec4(resolved*vignette,1.);
}"""
