package com.hereliesaz.geministrator

import kotlin.math.exp

/**
 * Macro-lens tuning. Aperture scales the circle of confusion per unit of camera-range difference: .14 puts a creature's own depth
 * nearly in focus and anything a few units off well into blur. Memory overview keeps its wide focus. Gain is shared with the GLSL.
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
internal fun spatialTypicalBlur(distanceFromSubject: Float, multiplier: Float = 1f): Float {
    if (!distanceFromSubject.isFinite()) return 0f
    val optics = SpatialOptics(SpatialPoint.Origin, SPATIAL_NOMINAL_FOCUS_RANGE, SPATIAL_FOCUS_APERTURE)
    val range = kotlin.math.sqrt(SPATIAL_NOMINAL_FOCUS_RANGE * SPATIAL_NOMINAL_FOCUS_RANGE + distanceFromSubject * distanceFromSubject)
    return optics.blurAt(SpatialPoint(range, 0f, 0f), multiplier)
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
 * Signed, normalized circle of confusion: positive in front of focus, negative behind it.
 * Reciprocal camera range gives the lens-like asymmetry. Multiplying by squared focal range
 * preserves the previous artist-tuned local blur slope as focus moves through the colony.
 * Equal camera ranges remain sharp; zero multiplier disables defocus. The .1 minimum
 * matches the projection's near plane and keeps coincident camera/anchor positions finite.
 */
internal fun SpatialOptics.blurAt(anchor: SpatialPoint, multiplier: Float): Float {
    if(!anchor.finite() || !eye.finite() || !focusDepth.isFinite()) return 0f
    val scale=spatialBlurScale(multiplier)
    if(scale==0f) return 0f
    val focal=focusDepth.coerceAtLeast(.1f)
    val range=(anchor-eye).length().coerceAtLeast(.1f)
    val delta=focal-range
    val off=if(delta>0f) maxOf(0f,delta-SPATIAL_FOCAL_SLAB) else minOf(0f,delta+SPATIAL_FOCAL_SLAB)
    return (off*(focal/range)*aperture*SPATIAL_COC_GAIN*scale).coerceIn(-1f,1f)
}

/** Equivalent to (1/range - 1/focal) * focal^2, without reciprocal cancellation near focus. */
internal const val SPATIAL_ELEMENT_BLUR_GLSL = """
float elementBlur(vec3 anchor,vec3 eye,float focusDepth,float aperture,float multiplier){
    float focal=max(.1,focusDepth);
    float range=max(.1,distance(anchor,eye));
    float delta=focal-range;
    float off=sign(delta)*max(0.,abs(delta)-${SPATIAL_FOCAL_SLAB});
    return clamp(off*(focal/range)*aperture*${SPATIAL_COC_GAIN}*multiplier,-1.,1.);
}
"""

/** RGBA8 alpha uses byte 128 for exact zero, 1 for maximum far blur, 255 for maximum near blur. */
internal const val SPATIAL_FAR_CLEAR_ALPHA = 1f/255f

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
out vec4 frag;
float eyeDepth(ivec2 p){
    float ndc=texelFetch(sceneDepth,p,0).r*2.-1.;
    return .20002/max(.0002,1.0002-ndc);
}
float signedCoc(vec4 sampleColor){
    return clamp((sampleColor.a*255.-128.)/127.,-1.,1.);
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
    float centerZ=eyeDepth(centerPixel),centerCoc=signedCoc(center);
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
        float z=eyeDepth(p),sampleCoc=signedCoc(sampleColor);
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
        float nearCoc=signedCoc(nearColor),nearZ=eyeDepth(nearPixel);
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
