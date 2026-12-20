// Regenerates the fixtures of the creature-mesh port (`aive_core::mesh`): Kotlin's `SpatialMeshBuilder` (SpatialHiveMesh.kt) transcribed into
// Java with the same float operations (the double sin/cos/pow/exp rounded to float, as Kotlin's are), drawing `kotlin.random.Random(seed)` from the
// real Kotlin standard library. Run with a mode (the jar is any kotlin-stdlib 2.x):
//   java -cp kotlin-stdlib.jar scripts/gen-jvm-agent-fixture.java prims > rust/crates/aive-core/tests/data/jvm_prims_fixture.txt
// Inputs come from SplitMix64. Every number is the raw bits of an int or float, so the Rust test compares exactly what the JVM computed.
//
// prims: "R <seed>" then ints (the draws of Random(seed)); "M <6 floats> <factor> <mix t>" the colour helpers; "K <n> <perSegment>" a Catmull-Rom curve;
// "C <case> <mask> <keepEvery> <sides> <opaque count> <glass count>" a tube built with the options its mask names, then every vertex
// ("V <16 bits>" opaque, "W <16 bits>" glass) and the rings ("Q <ring> <side> <6 bits>" the point and normal).
import java.util.ArrayList;
import java.util.List;

public class gen_jvm_agent_fixture {
    // ---- inputs ----
    static long state = 5;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static float rnd(float span) { return (float) (((next() >>> 11) / (double) (1L << 53) - .5) * span); }

    // ---- Kotlin's float functions: the double function, rounded to float ----
    static final float PI = (float) Math.PI;
    static float ksin(float x) { return (float) Math.sin((double) x); }
    static float kcos(float x) { return (float) Math.cos((double) x); }
    static float kpow(float x, float y) { return (float) Math.pow((double) x, (double) y); }
    static float kexp(float x) { return (float) Math.exp((double) x); }
    static float ksqrt(float x) { return (float) Math.sqrt((double) x); }
    static float katan2(float y, float x) { return (float) Math.atan2((double) y, (double) x); }
    static float coerce(float x, float lo, float hi) { return x < lo ? lo : x > hi ? hi : x; }
    static float ease(float a, float b, float x) { float t = coerce((x - a) / (b - a), 0f, 1f); return t * t * (3f - 2f * t); }

    // ---- SpatialPoint ----
    static final class P {
        final float x, y, z;
        P(float x, float y, float z) { this.x = x; this.y = y; this.z = z; }
        static final P O = new P(0f, 0f, 0f);
        P plus(P o) { return new P(x + o.x, y + o.y, z + o.z); }
        P minus(P o) { return new P(x - o.x, y - o.y, z - o.z); }
        P times(float s) { return new P(x * s, y * s, z * s); }
        float length() { return ksqrt(x * x + y * y + z * z); }
        boolean finite() { return Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z); }
        P cross(P o) { return new P(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x); }
        P unit() { float l = length(); return l > 0.00001f ? times(1f / l) : O; }
        // A data class compares floats with Float.compare.
        boolean isOrigin() { return Float.compare(x, 0f) == 0 && Float.compare(y, 0f) == 0 && Float.compare(z, 0f) == 0; }
    }
    static P rgb(float r, float g, float b) { return new P(r, g, b); }
    static float dot(P a, P b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
    static P mix(P a, P b, float t) { return a.plus(b.minus(a).times(coerce(t, 0f, 1f))); }
    static P glowing(P color, float scale) {
        P raw = color.times(scale);
        float over = Math.max(0f, Math.max(raw.x, Math.max(raw.y, raw.z)) - 1f);
        return new P(Math.min(1f, raw.x + over * .35f), Math.min(1f, raw.y + over * .35f), Math.min(1f, raw.z + over * .35f));
    }
    static List<P> catmullRom(List<P> points, int perSegment) {
        if (points.size() < 3) return points;
        List<P> out = new ArrayList<>();
        for (int i = 0; i < points.size() - 1; i++) {
            P p0 = points.get(Math.max(i - 1, 0)), p1 = points.get(i), p2 = points.get(i + 1), p3 = points.get(Math.min(i + 2, points.size() - 1));
            for (int s = 0; s < perSegment; s++) {
                float t = (float) s / perSegment, t2 = t * t, t3 = t2 * t;
                out.add(p1.times(2f).plus(p2.minus(p0).times(t)).plus(p0.times(2f).minus(p1.times(5f)).plus(p2.times(4f)).minus(p3).times(t2))
                    .plus(p1.times(3f).minus(p0).minus(p2.times(3f)).plus(p3).times(t3)).times(.5f));
            }
        }
        out.add(points.get(points.size() - 1));
        return out;
    }

    // ---- SpatialMaterial and the builder's state ----
    static final class M { final float roughness, transmission, emission; M(float r, float t, float e) { roughness = r; transmission = t; emission = e; } }
    static final class S { // Sample
        final P p, n, tint; final M material;
        S(P p, P n) { this(p, n, null, null); }
        S(P p, P n, P tint) { this(p, n, tint, null); }
        S(P p, P n, P tint, M material) { this.p = p; this.n = n; this.tint = tint; this.material = material; }
        S withNormal(P normal) { return new S(p, normal, tint, material); }
    }
    static final M SOLID = new M(.58f, 0f, 0f);
    static final M MEMBRANE = new M(.23f, .72f, 0f);

    static final List<float[]> opaque = new ArrayList<>(), glass = new ArrayList<>();
    static boolean inGlass = false;
    static P opticalAnchor = null;
    static float opticalMultiplier = 1f;
    static M surfaceMaterial = SOLID;
    static int detail = 0; // 0 Full, 1 Reduced, 2 Sparse
    static boolean sparse() { return detail == 2; }
    static boolean lean() { return detail != 0; }
    static int keepEvery() { return sparse() ? 3 : lean() ? 2 : 1; }
    static int hairs(int count) { return sparse() ? (count + 2) / 3 : lean() ? (count * 2 + 2) / 3 : count; }
    static void glassly(Runnable block) { boolean before = inGlass; inGlass = true; block.run(); inGlass = before; }
    static void reset() { opaque.clear(); glass.clear(); inGlass = false; opticalAnchor = null; opticalMultiplier = 1f; surfaceMaterial = SOLID; }

    static void vertex(P p, P n, P c, M m) {
        P anchor = opticalAnchor != null ? opticalAnchor : p;
        (inGlass ? glass : opaque).add(new float[]{p.x, p.y, p.z, n.x, n.y, n.z, c.x, c.y, c.z, anchor.x, anchor.y, anchor.z, opticalMultiplier, m.roughness, m.transmission, m.emission});
    }
    static void triangle(S a, S b, S c, P color, M material) {
        vertex(a.p, a.n, a.tint != null ? a.tint : color, a.material != null ? a.material : material);
        vertex(b.p, b.n, b.tint != null ? b.tint : color, b.material != null ? b.material : material);
        vertex(c.p, c.n, c.tint != null ? c.tint : color, c.material != null ? c.material : material);
    }
    static void triangle(S a, S b, S c, P color) { triangle(a, b, c, color, surfaceMaterial); }

    // ---- sphere (a plain one: Kotlin's `sphere` for a form that is not sculpted, with no stretch) ----
    static void sphere(P center, float radius, P color, int det, M material) {
        S[][] rings = new S[det + 1][det * 2];
        for (int i = 0; i <= det; i++) for (int j = 0; j < det * 2; j++) {
            float phi = PI * i / det, theta = PI * j / det;
            P d = i == 0 ? new P(0f, 1f, 0f) : i == det ? new P(0f, -1f, 0f) : new P(ksin(phi) * kcos(theta), kcos(phi), ksin(phi) * ksin(theta));
            float warm = 0f, grain = 1f;
            P tint = color.times(1f - warm).plus(rgb(.97f, .29f, .105f).times(warm)).times(grain);
            rings[i][j] = new S(center.plus(d.times(radius)), d, tint);
        }
        for (int i = 0; i < det; i++) for (int j = 0; j < det * 2; j++) {
            int k = (j + 1) % (det * 2);
            S a = rings[i][j], b = rings[i + 1][j], c = rings[i + 1][k], d = rings[i][k];
            triangle(a, b, c, color, material); triangle(a, c, d, color, material);
        }
    }

    // ---- tube ----
    interface F1 { float f(float u); }
    interface F2 { float f(int ring, float angle); }
    interface FP { P f(float u); }
    interface FI { P f(int ring); }
    interface FIJ { P f(int ring, int side); }
    interface FM { M f(float u); }
    static final class TO {
        M material; FP tintAt; boolean follow; F2 radialShape; FI lateral; FIJ radialTint; FM materialAt; boolean thinnable = true; F1 profile = u -> 1f;
    }
    static final TO PLAIN = new TO();

    static List<List<S>> tube(List<P> points, float width, P color, int sidesIn, TO o) {
        if (width <= 0f || !Float.isFinite(width)) return new ArrayList<>();
        boolean thin = o.thinnable && keepEvery() > 1 && o.radialShape == null && o.radialTint == null && o.materialAt == null && o.lateral == null && !o.follow;
        final int sides = thin && sidesIn > 6 ? Math.max(5, sidesIn / 2) : sidesIn;
        List<P> path = new ArrayList<>();
        List<P> source = new ArrayList<>();
        if (thin && points.size() > 8) { for (int i = 0; i < points.size(); i++) if (i % keepEvery() == 0 || i == points.size() - 1) source.add(points.get(i)); } else source = points;
        for (P p : source) if (p.finite() && (path.isEmpty() || p.minus(path.get(path.size() - 1)).length() > .00001f)) path.add(p);
        if (path.size() < 2) return new ArrayList<>();
        int lastIndex = path.size() - 1;
        P right = P.O;
        List<List<S>> samples = new ArrayList<>();
        for (int i = 0; i < path.size(); i++) {
            P p = path.get(i);
            P incoming = i > 0 ? p.minus(path.get(i - 1)).unit() : P.O;
            P outgoing = i < lastIndex ? path.get(i + 1).minus(p).unit() : P.O;
            P sum = incoming.plus(outgoing).unit();
            P tangent = sum.isOrigin() ? outgoing : sum;
            P projected = right.minus(tangent.times(dot(right, tangent))).unit();
            right = !projected.isOrigin() ? projected : tangent.cross(Math.abs(tangent.y) > .9f ? new P(1f, 0f, 0f) : new P(0f, 1f, 0f)).unit();
            P up = right.cross(tangent);
            P center = p.plus(o.lateral != null ? o.lateral.f(i) : P.O);
            List<S> ring = new ArrayList<>();
            for (int j = 0; j < sides; j++) {
                float angle = 2f * PI * j / sides;
                P n = right.times(kcos(angle)).plus(up.times(ksin(angle)));
                float scale = o.radialShape != null ? o.radialShape.f(i, angle) : 1f;
                P tint = o.radialTint != null ? o.radialTint.f(i, j) : o.tintAt != null ? o.tintAt.f((float) i / lastIndex) : null;
                ring.add(new S(center.plus(n.times(width * o.profile.f((float) i / lastIndex) * scale)), n, tint, o.materialAt != null ? o.materialAt.f((float) i / lastIndex) : null));
            }
            samples.add(ring);
        }
        List<List<S>> rings = samples;
        if (o.follow) {
            rings = new ArrayList<>();
            for (int i = 0; i < samples.size(); i++) {
                List<S> ring = samples.get(i);
                List<S> previous = samples.get(Math.max(i - 1, 0));
                List<S> next = samples.get(Math.min(i + 1, samples.size() - 1));
                List<S> shaped = new ArrayList<>();
                for (int j = 0; j < ring.size(); j++) {
                    S sample = ring.get(j);
                    P along = next.get(j).p.minus(previous.get(j).p);
                    P around = ring.get((j + 1) % sides).p.minus(ring.get((j + sides - 1) % sides).p);
                    P normal = around.cross(along).unit();
                    shaped.add(normal.isOrigin() ? sample : dot(normal, sample.n) < 0f ? sample.withNormal(normal.times(-1f)) : sample.withNormal(normal));
                }
                rings.add(shaped);
            }
        }
        M material = o.material != null ? o.material : surfaceMaterial;
        for (int i = 1; i < rings.size(); i++) for (int j = 0; j < sides; j++) {
            int k = (j + 1) % sides;
            S a = rings.get(i - 1).get(j), b = rings.get(i).get(j), c = rings.get(i).get(k), d = rings.get(i - 1).get(k);
            triangle(a, b, c, color, material); triangle(a, c, d, color, material);
        }
        return rings;
    }

    // ---- output ----
    static void bits(StringBuilder sb, float... v) { for (float f : v) sb.append(' ').append(Float.floatToRawIntBits(f)); }
    static String line(String tag, float... v) { StringBuilder sb = new StringBuilder(tag); bits(sb, v); return sb.toString(); }
    static void dump(String tag, List<float[]> vertices) { for (float[] v : vertices) System.out.println(line(tag, v)); }

    // ---- prims ----
    static P pt(float span) { return new P(rnd(span), rnd(span), rnd(span)); }

    static void prims() {
        // The generator: Random(seed), the draws the creature builders use.
        for (int n = 0; n < 8; n++) {
            int seed = n == 0 ? 0 : n == 1 ? -1 : n == 2 ? Integer.MIN_VALUE : (int) next();
            kotlin.random.Random r = kotlin.random.RandomKt.Random(seed);
            StringBuilder sb = new StringBuilder("R " + seed);
            for (int k = 0; k < 4; k++) sb.append(' ').append(r.nextInt());
            for (int k = 0; k < 4; k++) sb.append(' ').append(r.nextBoolean() ? 1 : 0);
            int[][] ranges = {{0, 3}, {0, 4}, {0, 14}, {0, 40}, {0, 24}, {5, 30}, {0, 1}, {0, 8}, {0, 2}, {3, 1000003}, {-5, 11}, {0, 3}, {0, 26}};
            for (int[] range : ranges) sb.append(' ').append(r.nextInt(range[0], range[1]));
            sb.append(' ').append(r.nextInt(7));
            for (int k = 0; k < 3; k++) sb.append(' ').append(Float.floatToRawIntBits(r.nextFloat()));
            System.out.println(sb);
        }
        // The colour helpers and the curve.
        for (int n = 0; n < 24; n++) {
            P a = new P(Math.abs(rnd(2f)), Math.abs(rnd(2f)), Math.abs(rnd(2f))), b = new P(Math.abs(rnd(2f)), Math.abs(rnd(2f)), Math.abs(rnd(2f)));
            float factor = .5f + Math.abs(rnd(2f)), t = rnd(3f);
            P g = glowing(a, factor), m = mix(a, b, t);
            System.out.println(line("M", a.x, a.y, a.z, b.x, b.y, b.z, factor, t, g.x, g.y, g.z, m.x, m.y, m.z));
        }
        for (int n = 0; n < 6; n++) {
            int count = n == 0 ? 2 : 3 + n;
            int per = n % 2 == 0 ? 5 : 12;
            List<P> pts = new ArrayList<>();
            for (int i = 0; i < count; i++) pts.add(pt(6f));
            List<P> c = catmullRom(pts, per);
            StringBuilder sb = new StringBuilder("K " + count + " " + per + " " + c.size());
            for (P p : pts) bits(sb, p.x, p.y, p.z);
            for (P p : c) bits(sb, p.x, p.y, p.z);
            System.out.println(sb);
        }
        // Tubes, with the options a mask names: 1 tintAt, 2 followProfileNormals, 4 radialShape, 8 lateralOffset, 16 radialTint, 32 materialAt,
        // 64 not thinnable, 128 a material of its own, 256 a profile, 512 built in the translucent range.
        int[] masks = {0, 1, 2, 4, 8, 16, 32, 64, 128, 256, 512, 3, 7, 11, 31, 63, 127, 255, 1023, 66, 4 | 256, 2 | 32 | 512, 0, 256, 1 | 16, 0, 2, 4 | 8};
        for (int n = 0; n < masks.length; n++) {
            int mask = masks[n];
            detail = n % 3;
            int count = n % 9 == 8 ? 10 : 4 + n % 5;
            List<P> pts = new ArrayList<>();
            P at = pt(2f);
            for (int i = 0; i < count; i++) { pts.add(at); at = at.plus(pt(1.5f)); }
            if (n % 7 == 3) pts.add(2, pts.get(2)); // a repeated point is dropped
            if (n % 9 == 5) pts.add(1, new P(Float.NaN, 0f, 0f)); // a point that is not finite is dropped
            if (n % 11 == 7) pts.set(1, pts.get(0).plus(new P(.000001f, 0f, 0f))); // too near the last is dropped
            int sides = new int[]{3, 5, 7, 9, 12, 8}[n % 6];
            float width = .1f + Math.abs(rnd(.6f));
            TO o = new TO();
            if ((mask & 1) != 0) o.tintAt = u -> new P(u, 1f - u, .5f * u);
            if ((mask & 2) != 0) o.follow = true;
            if ((mask & 4) != 0) o.radialShape = (i, a) -> 1f + .2f * ksin(a * 3f + i * .7f);
            if ((mask & 8) != 0) o.lateral = i -> new P(.05f * i, .02f * i * i, -.03f * i);
            if ((mask & 16) != 0) o.radialTint = (i, j) -> new P(.1f * j, .05f * i, .3f);
            if ((mask & 32) != 0) o.materialAt = u -> new M(.1f + .5f * u, u, .3f - .2f * u);
            if ((mask & 64) != 0) o.thinnable = false;
            if ((mask & 128) != 0) o.material = MEMBRANE;
            if ((mask & 256) != 0) o.profile = u -> 1f - .6f * u;
            reset();
            opticalAnchor = (n % 2 == 0) ? pt(1f) : null;
            opticalMultiplier = 1f + Math.abs(rnd(2f));
            surfaceMaterial = n % 4 == 1 ? MEMBRANE : SOLID;
            P color = new P(Math.abs(rnd(2f)), Math.abs(rnd(2f)), Math.abs(rnd(2f)));
            @SuppressWarnings("unchecked") final List<List<S>>[] rings = new List[1];
            final int fsides = sides; final float fwidth = width; final TO fo = o; final List<P> fpts = pts; final P fcolor = color;
            if ((mask & 512) != 0) glassly(() -> rings[0] = tube(fpts, fwidth, fcolor, fsides, fo)); else rings[0] = tube(pts, width, color, sides, o);
            int ringPoints = 0;
            for (List<S> ring : rings[0]) ringPoints += ring.size();
            StringBuilder head = new StringBuilder("C " + n + " " + mask + " " + detail + " " + sides + " " + count + " " + opaque.size() + " " + glass.size() + " " + ringPoints + " " + pts.size());
            bits(head, width, color.x, color.y, color.z, opticalMultiplier, surfaceMaterial.roughness);
            if (opticalAnchor != null) bits(head, 1f, opticalAnchor.x, opticalAnchor.y, opticalAnchor.z); else bits(head, 0f, 0f, 0f, 0f);
            System.out.println(head);
            for (P p : pts) System.out.println(line("P", p.x, p.y, p.z));
            dump("V", opaque); dump("W", glass);
            for (int i = 0; i < rings[0].size(); i++) for (int j = 0; j < rings[0].get(i).size(); j++) {
                S s = rings[0].get(i).get(j);
                System.out.println(line("Q " + i + " " + j, s.p.x, s.p.y, s.p.z, s.n.x, s.n.y, s.n.z));
            }
        }
    }


    // ---- the parts ----
    static final M CORNEA = new M(.09f, .16f, 0f), IRIS = new M(.12f, .1f, .55f), SPORE = new M(.32f, .32f, .35f), VEIL = new M(.21f, .93f, 0f),
        FRILL = new M(.201f, .93f, 0f), NEON_HAIR = new M(.38f, 0f, .83f), CATCHLIGHT = new M(.1f, 0f, 1.6f);
    static P mixP(P a, P b, float t) { return mix(a, b, t); }
    interface FA { float f(float angle); }
    interface FTA { P f(float t, float angle); }
    interface FUV { P f(float u, float v); }
    static P axisFor(P d) { return Math.abs(d.y) > .9f ? new P(1f, 0f, 0f) : new P(0f, 1f, 0f); }

    static void eye(P center, P d, float r, int seed, P membrane, float apertureWidth, float apertureHeight, boolean roundAperture, java.util.function.Function<P, P> socket) {
        float phase = (float) Integer.remainderUnsigned(seed, 628) / 100f;
        P side = d.cross(axisFor(d)).unit();
        P up = side.cross(d);
        int pick = Integer.remainderUnsigned(seed, 4);
        P iris = pick == 0 ? rgb(.94f, .29f, .065f) : pick == 1 ? rgb(.88f, .17f, .25f) : pick == 2 ? rgb(.13f, .62f, .69f) : rgb(.56f, .23f, .69f);
        P globe = center.plus(d.times(r * (socket != null ? -.16f : .26f)));
        float pupil = .31f + .07f * ksin(phase * 2f);
        float irisRadius = pupil * 1.88f;
        float glassRadius = 1.035f;
        P dark = rgb(.012f, .025f, .038f);
        if (socket == null) sphere(globe.minus(d.times(r * .37f)), r * .78f, membrane, 12, CORNEA);
        FA aperture = angle -> {
            float x = kcos(angle) / apertureWidth;
            float halfHeight = ksin(angle) > 0f ? .47f : .44f;
            float y = ksin(angle) / (halfHeight * apertureHeight);
            return (roundAperture ? 1f : 1f - .15f * Math.abs(ksin(2f * angle))) / ksqrt(x * x + y * y);
        };
        FUV lensPosition = (t, angle) -> globe.plus(side.times(kcos(angle)).plus(up.times(ksin(angle))).times(r * t)).plus(d.times(r * ksqrt(glassRadius * glassRadius - t * t)));
        class Sampler { S sample(float t, float angle, int band) {
            P p = lensPosition.f(t, angle);
            P shade = band == 0 ? dark : band == 1 ? iris.times(.74f + .26f * kpow(ksin(angle * 37f + phase + t * 13f), 2f)) : mix(dark, membrane, .27f);
            return new S(p, p.minus(globe).unit(), shade);
        } }
        Sampler sampler = new Sampler();
        float[] angles = new float[48];
        for (int j = 0; j < 48; j++) angles[j] = 2f * PI * j / 48f;
        P[] lid = new P[49];
        for (int j = 0; j < 49; j++) { float angle = angles[j % 48]; lid[j] = lensPosition.f(aperture.f(angle), angle).plus(d.times(r * .105f)); }
        float[] bands = {0f, pupil, (pupil + irisRadius) * .5f, irisRadius, glassRadius};
        for (int j = 0; j < 48; j++) {
            float angle = angles[j], next = angles[(j + 1) % 48];
            float edge = aperture.f(angle), nextEdge = aperture.f(next);
            for (int i = 0; i < bands.length - 1; i++) {
                int band = i == 0 ? 0 : i == bands.length - 2 ? 2 : 1;
                M material = band == 1 ? IRIS : CORNEA;
                S a = sampler.sample(Math.min(bands[i], edge), angle, band);
                S b = sampler.sample(Math.min(bands[i + 1], edge), angle, band);
                S c = sampler.sample(Math.min(bands[i + 1], nextEdge), next, band);
                S e = sampler.sample(Math.min(bands[i], nextEdge), next, band);
                triangle(a, b, c, iris, material);
                triangle(a, c, e, iris, material);
            }
        }
        S[][] collar = new S[9][48];
        for (int ring = 0; ring < 9; ring++) {
            float t = ring / 8f;
            for (int j = 0; j < 48; j++) {
                float angle = 2f * PI * j / 48f;
                P radial = side.times(kcos(angle)).plus(up.times(ksin(angle)));
                P outer = socket != null ? socket.apply(center.plus(radial.times(r * 1.40f))) : globe.plus(radial.times(r * .88f)).minus(d.times(r * .43f));
                P inner = lid[j];
                float folds = ksin(PI * t) * ksin(19f * t + 5f * ksin(angle * 3f + phase));
                float mound = r * (.22f * ksin(PI * t) + .064f * folds);
                P p = mix(outer, inner, t).plus(d.times(mound));
                P n = radial.times(.65f - .29f * t).plus(d.times(.63f + .55f * folds)).unit();
                P tint = mix(membrane.times(.77f + folds * .30f), rgb(.72f, .19f, .12f), t * .36f);
                collar[ring][j] = new S(p, n, tint);
            }
        }
        for (int i = 0; i < collar.length - 1; i++) for (int j = 0; j < 48; j++) {
            int k = (j + 1) % 48;
            S a = collar[i][j], b = collar[i + 1][j], c = collar[i + 1][k], e = collar[i][k];
            triangle(a, b, c, membrane, MEMBRANE);
            triangle(a, c, e, membrane, MEMBRANE);
        }
        TO o = new TO();
        o.profile = t -> .85f + .15f * kcos(t * 20f * PI);
        tube(java.util.Arrays.asList(lid), r * .11f, membrane, 8, o);
    }
    static void eye(P center, P d, float r, int seed, P membrane) { eye(center, d, r, seed, membrane, .90f, 1f, false, null); }

    static void filament(P root, P dir, float length, float curl, P wind, kotlin.random.Random rng, float width, P color, boolean fork, float dew, M material) {
        List<P> points = new ArrayList<>();
        P p = root; P d = dir.unit(); points.add(p);
        int steps = keepEvery() > 1 ? 4 : 7;
        for (int k = 1; k <= steps; k++) {
            float jx = rng.nextFloat() - .5f, jy = rng.nextFloat() - .5f, jz = rng.nextFloat() - .5f;
            d = d.plus(new P(jx, jy, jz).times(curl)).plus(wind.times(.16f)).unit();
            p = p.plus(d.times(length / steps)); points.add(p);
            if (fork && k == 3 && rng.nextFloat() < .7f) {
                float sx = rng.nextFloat() - .5f, sy = rng.nextFloat() - .5f, sz = rng.nextFloat() - .5f;
                P side = d.plus(new P(sx, sy, sz).times(1.4f)).unit();
                filament(p, side, length * .5f, curl, wind, rng, width * .7f, color, false, dew, material);
            }
        }
        TO o = new TO(); o.material = material; o.profile = u -> 1f - .85f * u;
        tube(points, width, color, 3, o);
        if (rng.nextFloat() < dew) sphere(points.get(points.size() - 1), width * 2.6f, color.times(1.25f), 4, SPORE);
    }

    static void veil(P root, P out, P up, float width, float length, float phase, P tintA, P tintB) {
        P tangent = out.cross(up).unit();
        FUV at = (u, v) -> root.plus(out.times(length * v)).plus(tangent.times((u - .5f) * width * (.3f + .9f * v))).plus(up.times(length * .25f * v * v + length * .09f * v * ksin(u * 11f + v * 6f + phase)));
        int nu = 8, nv = 6;
        class Sm { S sample(int i, int j) {
            float u = (float) i / nu, v = (float) j / nv;
            P du = at.f(Math.min(u + .02f, 1f), v).minus(at.f(Math.max(u - .02f, 0f), v));
            P dv = at.f(u, Math.min(v + .02f, 1f)).minus(at.f(u, Math.max(v - .02f, 0f)));
            return new S(at.f(u, v), du.cross(dv).unit());
        } }
        Sm sm = new Sm();
        glassly(() -> {
            for (int i = 0; i < nu; i++) for (int j = 0; j < nv; j++) {
                S a = sm.sample(i, j), b = sm.sample(i + 1, j), c = sm.sample(i + 1, j + 1), d = sm.sample(i, j + 1);
                P col = mix(tintA, tintB, (i + j * .5f) / (nu + nv * .5f)).times(.16f + .14f * j / nv);
                triangle(a, b, c, col, VEIL); triangle(a, c, d, col, VEIL);
            }
        });
    }

    static void perforatedSail(P root, P direction, P facing, float width, float reach) {
        P axis = direction.unit();
        P span = facing.cross(axis).unit();
        P normal = axis.cross(span);
        P cyan = rgb(.12f, .76f, 1f), rose = rgb(1f, .19f, .55f);
        FUV point = (u, t) -> {
            float web = coerce(t, 0f, 1f);
            float free = Math.max(t - 1f, 0f);
            float length = 1f + .13f * kcos(u * PI * 2f) - .18f * u;
            float spread = .14f + .96f * ksin(web * PI * .72f);
            float flutter = .12f * ksin(t * 5.5f + u * 4f) * t + .10f * ksin(t * 8f - u * 6f) * free;
            float spanOffset = width * (u * (spread + .55f * free) + flutter);
            float depth = reach * (.19f * ksin(t * 3.7f + u * 3.2f) * t + .18f * ksin(t * 5f) + .22f * free * free);
            return root.plus(axis.times(reach * (t * length + .15f * kcos(u * PI * 3f) * web * web))).plus(span.times(spanOffset)).plus(normal.times(depth));
        };
        float[][] holes = {{-.37f, .43f, .15f}, {.18f, .66f, .20f}, {-.67f, .77f, .12f}, {.51f, .32f, .11f}, {.63f, .85f, .10f}};
        int columns = sparse() ? 16 : lean() ? 24 : 40;
        int rows = sparse() ? 12 : lean() ? 18 : 28;
        S[][] grid = new S[rows + 1][columns + 1];
        for (int i = 0; i <= rows; i++) for (int j = 0; j <= columns; j++) {
            float u = 2f * j / columns - 1f;
            float t = (float) i / rows;
            P du = point.f(u + .01f, t).minus(point.f(u - .01f, t));
            P dv = point.f(u, t + .01f).minus(point.f(u, t - .01f));
            P n = du.cross(dv).unit();
            P tint = mix(rose, cyan, coerce(.48f + .38f * ksin(u * 5f - t * 7f), 0f, 1f)).times(.32f + .15f * kpow(kcos(u * 9f), 2f));
            grid[i][j] = new S(point.f(u, t), n, tint);
        }
        final int fcolumns = columns, frows = rows;
        glassly(() -> {
            for (int i = 0; i < frows; i++) for (int j = 0; j < fcolumns; j++) {
                float u = 2f * (j + .5f) / fcolumns - 1f;
                float t = (i + .5f) / frows;
                boolean open = false;
                for (float[] h : holes) if (kpow((u - h[0]) * .79f, 2f) + kpow(t - h[1], 2f) < h[2] * h[2]) { open = true; break; }
                if (open) continue;
                S a = grid[i][j], b = grid[i + 1][j], c = grid[i + 1][j + 1], d = grid[i][j + 1];
                triangle(a, b, c, cyan, FRILL);
                triangle(a, c, d, cyan, FRILL);
            }
            List<P> edge = new ArrayList<>();
            for (S[] row : grid) edge.add(row[0].p);
            for (int j = 1; j < grid[grid.length - 1].length; j++) edge.add(grid[grid.length - 1][j].p);
            for (int i = grid.length - 2; i >= 0; i--) edge.add(grid[i][grid[i].length - 1].p);
            TO eo = new TO(); eo.material = FRILL;
            tube(edge, width * .010f, mix(rose, cyan, .64f).times(.54f), 5, eo);
            for (float[] h : holes) {
                List<P> rim = new ArrayList<>();
                for (int i = 0; i < 29; i++) { float a = i * 2f * PI / 28f; rim.add(point.f(h[0] + h[2] / .79f * kcos(a), h[1] + h[2] * ksin(a))); }
                tube(rim, width * .012f, mix(rose, cyan, .38f).times(.58f), 5, eo);
            }
            float[] ribs = {-1f, -.76f, -.49f, -.18f, .12f, .39f, .69f, 1f};
            for (int i = 0; i < ribs.length; i++) {
                float u = ribs[i];
                float extension = 1.43f + .14f * ((i * 5) % 4);
                List<P> path = new ArrayList<>();
                for (int k = 0; k < 40; k++) path.add(point.f(u, extension * k / 39f));
                P tint = i % 3 == 0 ? cyan.times(.80f) : mix(rose, rgb(1f, .42f, .10f), .52f).times(.82f);
                TO ro = new TO(); ro.material = FRILL; ro.tintAt = t -> mix(tint, cyan, .24f * t); ro.profile = t -> .96f - .94f * kpow(t, 1.4f);
                tube(path, width * (i % 3 == 0 ? .044f : .038f), tint, 7, ro);
                sphere(path.get(path.size() - 1), width * .024f, tint, 6, SPORE);
            }
        });
    }

    static void trumpet(P root, P direction, float length, float mouth, float phase, P rootTint) {
        P axis = direction.unit();
        P up = new P(0f, 1f, 0f);
        P sweep = axis.cross(up).unit();
        List<P> path = new ArrayList<>();
        for (int i = 0; i < 33; i++) { float t = i / 32f; path.add(root.plus(axis.times(t).plus(up.times(.14f * ksin(PI * t))).plus(sweep.times(.26f * ksin(PI * t + phase) * t)).times(length))); }
        P violet = rgb(.53f, .16f, .86f), rose = rgb(.95f, .23f, .47f), cyan = rgb(.11f, .72f, .96f);
        glassly(() -> {
            int frillSides = lean() ? 24 : 44;
            TO o = new TO(); o.material = FRILL;
            o.tintAt = t -> mix(rose, mix(violet, cyan, t), ease(.10f, .95f, t)).times(.66f);
            o.follow = true;
            o.radialShape = (row, a) -> {
                float t = row / 32f;
                float pleats = .14f * ksin(9f * a + phase - 3f * t) + .10f * kcos(13f * a + 2f * t);
                float folds = .25f * ksin(3f * a + phase + 2f * t) + .17f * kcos(2f * a - phase);
                return 1f + (pleats + folds) * kpow(t, 1.35f);
            };
            o.radialTint = (row, col) -> {
                float t = row / 32f;
                float a = col * 2f * PI / frillSides;
                return mix(rootTint, mix(rose, mix(violet, cyan, .58f + .40f * ksin(a * 2f + phase)), ease(.14f, .98f, t)), ease(0f, .54f, t)).times(.48f + .25f * kpow(kcos(a * 5f + t * 6f), 2f));
            };
            o.profile = t -> .36f - .13f * ksin(PI * t) + .64f * kpow(t, 1.32f);
            List<List<S>> surface = tube(path, mouth, cyan, frillSides, o);
            List<P> lip = new ArrayList<>();
            for (S s : surface.get(surface.size() - 1)) lip.add(s.p);
            List<P> closed = new ArrayList<>(lip); closed.add(lip.get(0));
            TO lo = new TO(); lo.material = FRILL;
            tube(closed, mouth * .010f, mix(violet, cyan, .64f).times(.70f), 5, lo);
            for (int j = 0; j < lip.size(); j += 3) {
                List<P> rib = new ArrayList<>();
                for (List<S> ring : surface) rib.add(ring.get(j).p);
                P tint = mix(rose, cyan, .54f + .42f * ksin(j * .45f + phase));
                TO ro = new TO(); ro.material = FRILL; ro.profile = u -> 1f - .70f * u;
                tube(rib, mouth * .012f, tint, 5, ro);
                List<P> fork = new ArrayList<>();
                for (int row = 0; row < surface.size() - 13; row++) { List<S> ring = surface.get(row + 13); fork.add(ring.get((j + (row / 5) + ring.size()) % ring.size()).p); }
                TO fo = new TO(); fo.material = FRILL; fo.profile = u -> 1f - .90f * u;
                tube(fork, mouth * .006f, tint, 4, fo);
            }
        });
    }

    // ---- reports ----
    static void report(String name, int n) {
        System.out.println("X " + name + " " + n + " " + opaque.size() + " " + glass.size());
        for (List<float[]> list : java.util.Arrays.asList(opaque, glass)) {
            double[] sum = new double[16], abs = new double[16];
            for (float[] v : list) for (int k = 0; k < 16; k++) { sum[k] += v[k]; abs[k] += Math.abs((double) v[k]); }
            StringBuilder sb = new StringBuilder(list == opaque ? "SO" : "SG");
            for (int k = 0; k < 16; k++) sb.append(' ').append(sum[k]).append(' ').append(abs[k]);
            System.out.println(sb);
        }
        for (int i = 0; i < opaque.size(); i += 199) System.out.println(line("V " + i, opaque.get(i)));
        for (int i = 0; i < glass.size(); i += 199) System.out.println(line("W " + i, glass.get(i)));
    }

    static void parts() {
        for (int n = 0; n < 9; n++) {
            detail = n % 3;
            int seed = (int) next();
            P center = pt(4f), d = pt(2f).unit();
            if (d.isOrigin()) d = new P(0f, 0f, 1f);
            float r = .1f + Math.abs(rnd(.8f));
            P membrane = new P(Math.abs(rnd(1f)) + .1f, Math.abs(rnd(1f)) + .1f, Math.abs(rnd(1f)) + .1f);
            reset(); surfaceMaterial = MEMBRANE; opticalAnchor = n % 2 == 0 ? center : null; opticalMultiplier = 1.5f;
            if (n % 3 == 2) {
                float aw = .55f, ah = 1.21f; final P dd = d; final float rr = r;
                eye(center, d, r, seed, membrane, aw, ah, true, p -> p.minus(dd.times(rr * .06f)).times(.97f));
                System.out.println("E " + n + " " + detail + " " + seed + " 1");
            } else {
                eye(center, d, r, seed, membrane);
                System.out.println("E " + n + " " + detail + " " + seed + " 0");
            }
            System.out.println(line("I", center.x, center.y, center.z, d.x, d.y, d.z, r, membrane.x, membrane.y, membrane.z));
            report("eye", n);
        }
        for (int n = 0; n < 9; n++) {
            detail = n % 3;
            int seed = (int) next();
            P root = pt(3f), dir = pt(2f), wind = pt(2f).unit();
            float length = .3f + Math.abs(rnd(1.5f)), curl = .3f + Math.abs(rnd(1f)), width = .005f + Math.abs(rnd(.05f));
            P color = new P(Math.abs(rnd(2f)), Math.abs(rnd(2f)), Math.abs(rnd(2f)));
            boolean fork = n % 4 != 3; float dew = n % 3 == 0 ? .6f : n % 3 == 1 ? 0f : .9f;
            reset(); surfaceMaterial = MEMBRANE; opticalAnchor = root; opticalMultiplier = 1f;
            kotlin.random.Random rng = kotlin.random.RandomKt.Random(seed);
            for (int h = 0; h < 6; h++) filament(root, dir, length, curl, wind, rng, width, color, fork, dew, NEON_HAIR);
            System.out.println("F " + n + " " + detail + " " + seed + " " + (fork ? 1 : 0));
            System.out.println(line("I", root.x, root.y, root.z, dir.x, dir.y, dir.z, length, curl, wind.x, wind.y, wind.z, width, color.x, color.y, color.z, dew, (float) rng.nextInt()));
            report("filament", n);
        }
        for (int n = 0; n < 6; n++) {
            detail = n % 3;
            P root = pt(3f), out = pt(2f).unit(), up = new P(0f, 1f, 0f);
            float width = .5f + Math.abs(rnd(2f)), length = .5f + Math.abs(rnd(2f)), phase = Math.abs(rnd(6f));
            P ta = new P(Math.abs(rnd(2f)), Math.abs(rnd(2f)), Math.abs(rnd(2f))), tb = new P(Math.abs(rnd(2f)), Math.abs(rnd(2f)), Math.abs(rnd(2f)));
            reset(); surfaceMaterial = MEMBRANE; opticalAnchor = root; opticalMultiplier = 1f;
            veil(root, out, up, width, length, phase, ta, tb);
            System.out.println("L " + n + " " + detail);
            System.out.println(line("I", root.x, root.y, root.z, out.x, out.y, out.z, width, length, phase, ta.x, ta.y, ta.z, tb.x, tb.y, tb.z));
            report("veil", n);
        }
        for (int n = 0; n < 6; n++) {
            detail = n % 3;
            P root = pt(3f), direction = pt(2f), facing = pt(2f);
            float width = .5f + Math.abs(rnd(2f)), reach = .5f + Math.abs(rnd(4f));
            reset(); surfaceMaterial = MEMBRANE; opticalAnchor = root; opticalMultiplier = 1f;
            perforatedSail(root, direction, facing, width, reach);
            System.out.println("A " + n + " " + detail);
            System.out.println(line("I", root.x, root.y, root.z, direction.x, direction.y, direction.z, facing.x, facing.y, facing.z, width, reach));
            report("sail", n);
        }
        for (int n = 0; n < 6; n++) {
            detail = n % 3;
            P root = pt(3f), direction = pt(2f), tint = new P(Math.abs(rnd(2f)), Math.abs(rnd(2f)), Math.abs(rnd(2f)));
            float length = .5f + Math.abs(rnd(2f)), mouth = .1f + Math.abs(rnd(1f)), phase = Math.abs(rnd(6f));
            reset(); surfaceMaterial = MEMBRANE; opticalAnchor = root; opticalMultiplier = 1f;
            trumpet(root, direction, length, mouth, phase, tint);
            System.out.println("T " + n + " " + detail);
            System.out.println(line("I", root.x, root.y, root.z, direction.x, direction.y, direction.z, length, mouth, phase, tint.x, tint.y, tint.z));
            report("trumpet", n);
        }
    }

    public static void main(String[] args) {
        String mode = args.length > 0 ? args[0] : "prims";
        switch (mode) {
            case "prims": prims(); break;
            case "parts": parts(); break;
            default: throw new IllegalArgumentException("mode: prims or parts");
        }
    }
}
