// Regenerates the fixtures of the creature-mesh port (`aive_core::mesh`): Kotlin's `SpatialMeshBuilder` (SpatialHiveMesh.kt) transcribed into
// Java with the same float operations (the double sin/cos/pow/exp rounded to float, as Kotlin's are), drawing `kotlin.random.Random(seed)` from the
// real Kotlin standard library. Run with a mode (the jar is any kotlin-stdlib 2.x):
//   java -cp kotlin-stdlib.jar scripts/gen-jvm-agent-fixture.java prims > rust/crates/aive-core/tests/data/jvm_prims_fixture.txt
//   java -cp kotlin-stdlib.jar scripts/gen-jvm-agent-fixture.java agents > rust/crates/aive-core/tests/data/jvm_agents_fixture.txt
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


    // ---- the agents: Kotlin `agent` and `plumedAgent`, from the models up ----
    static final M TISSUE = new M(.27f, .58f, 0f), ARMOUR = new M(.19f, .06f, 0f), PORE = new M(.42f, .18f, 0f), FIXED_HUE_HAIR = new M(.38f, 0f, 1.05f),
        PLUMED_SKIN = new M(.86f, .08f, 0f), NEURON_SKIN = new M(.17f, .86f, 0f);
    static float substrateNoise(int seed) { double x = Math.sin((double) seed * 999.0) * 43758.5453; return (float) (x - Math.floor(x)); }
    static boolean sameP(P a, P b) { return b != null && Float.compare(a.x, b.x) == 0 && Float.compare(a.y, b.y) == 0 && Float.compare(a.z, b.z) == 0; }

    static final class Genome { int bodySeed, arborSeed, tailSeed, pigment, accent; /* signals 0..3; accent -1 for none */ }
    static final class Body { P position; float radius; int seed; float blurScale; Genome genome; boolean cinematic; }
    static P signalTint(int s) { return s == 0 ? rgb(.88f, .26f, .10f) : s == 1 ? rgb(.24f, .35f, .86f) : s == 2 ? rgb(.10f, .67f, .59f) : rgb(.36f, .48f, .48f); }

    // The models: 0 Pear, 1 Saucer, 2 Cluster, 3 TwinEye, 4 Eyestalk, 5 ManyEye, 6 Plumed, 7 Sail, 8 Fan.
    static int modelFor(int seed) {
        int slot = Integer.remainderUnsigned(seed, 32);
        if (slot == 21) return 7;
        if (slot == 22) return 8;
        int legacy = slot % 16;
        return legacy == 13 ? 4 : legacy == 14 ? 5 : legacy == 15 ? 6 : legacy % 4;
    }
    static final float[] BULB_TOP = {.79f, .35f, 1.68f, 2.05f, .60f, 1.33f, 0f, 1.39f, 1.08f};
    static final float[] BULB_HEIGHT = {1.52f, .72f, 3.18f, 3.27f, 1.58f, 2.46f, 0f, 2.80f, 2.42f};
    static final float TAIL_STUB = .14f;

    static final class Tail {
        float length, bendX, bendZ; int model;
        P offset(float radius, float s) {
            P shape;
            switch (model) {
                case 5: shape = new P(-.83f * ksin(2f * PI * s) - .52f * s, -length * s, .41f * ksin(PI * s)); break;
                case 6: shape = new P(-.74f * s, -3.10f * s, .36f * s); break;
                case 7: shape = new P(-1.90f * s + .40f * ksin(PI * s), -length * s, -.62f * ksin(PI * s)); break;
                case 8: {
                    float curl = coerce((s - .58f) / .42f, 0f, 1f);
                    float turn = curl * PI * 1.85f;
                    float hook = ksin(curl * PI * .81f);
                    shape = new P(1.04f * s - .77f * ksin(s * PI * 1.4f) + .76f * hook * (kcos(turn) - 1f),
                        -length * s + .70f * hook * ksin(turn), .62f * ksin(s * PI * 2.3f) * ksin(PI * s));
                    break;
                }
                default: shape = new P(bendX * ksin(s * PI * 1.7f) * s * 1.6f, -length * s, bendZ * ksin(s * PI * 1.2f) * s * 1.2f);
            }
            return shape.times(radius);
        }
    }
    static Tail neuronTail(Body b, int model) {
        kotlin.random.Random rng = kotlin.random.RandomKt.Random(b.genome != null ? b.genome.tailSeed : b.seed);
        int tailModel = b.genome != null ? modelFor(b.genome.tailSeed) : model;
        boolean manyEyed = tailModel == 5;
        Tail t = new Tail();
        t.length = (manyEyed ? 3.25f : 2.4f) + 2.2f * rng.nextFloat();
        t.bendX = (rng.nextFloat() - .5f) * 2.2f;
        t.bendZ = (rng.nextFloat() - .5f) * 2f;
        t.model = tailModel;
        return t;
    }
    static P outgoingTissueOrigin(Body b) {
        float r = b.radius * 1.5f;
        Tail tail = neuronTail(b, 6);
        if (tail.model == 6) return b.position.plus(new P(-.34f, -2.16f, .18f).times(r));
        return b.position.plus(tail.offset(r, TAIL_STUB));
    }
    static boolean hasPores(int seed) { return substrateNoise(seed * 31 + 17) < .25f; }
    static boolean hasHitchhikers(int seed) { return substrateNoise(seed * 37 + 29) < .3f; }

    static final P[] AGENT_SKINS = {new P(.12f, .55f, .54f), new P(.14f, .34f, .66f), new P(.12f, .55f, .54f), new P(.14f, .34f, .66f), new P(.40f, .24f, .70f),
        new P(.20f, .24f, .66f), new P(.12f, .60f, .38f), new P(.66f, .22f, .50f), new P(.10f, .50f, .78f)};
    static final P[] AGENT_WARM = {new P(1f, .46f, .12f), new P(.96f, .20f, .12f), new P(.96f, .20f, .66f), new P(1f, .78f, .20f), new P(1f, .46f, .76f), new P(.50f, .95f, .30f)};
    static final P[] AGENT_COOL = {new P(.18f, .90f, 1f), new P(.16f, .42f, 1f), new P(.62f, .32f, 1f)};
    static float agentNoise(int seed, int k) { return substrateNoise(seed * 13 + k * 7 + 3); }
    static int agentPick(int seed, int k, int size) { return (int) Math.max(0, Math.min(size - 1, (int) (agentNoise(seed, k) * size))); }
    static P[] agentColors(int seed) { // skin, belly, pop, second, cool
        P a = AGENT_SKINS[agentPick(seed, 1, AGENT_SKINS.length)], b = AGENT_SKINS[agentPick(seed, 2, AGENT_SKINS.length)];
        P skin = glowing(a.plus(b.minus(a).times(.2f + .6f * agentNoise(seed, 3))), .85f + .45f * agentNoise(seed, 4));
        int first = agentPick(seed, 5, AGENT_WARM.length);
        int second = (first + 1 + agentPick(seed, 6, AGENT_WARM.length - 1)) % AGENT_WARM.length;
        P pop = glowing(AGENT_WARM[first], 1.05f + .35f * agentNoise(seed, 7));
        P belly = skin.plus(pop.minus(skin).times(.45f + .4f * agentNoise(seed, 8)));
        return new P[]{skin, belly, pop, glowing(AGENT_WARM[second], 1.0f + .4f * agentNoise(seed, 9)), glowing(AGENT_COOL[agentPick(seed, 10, AGENT_COOL.length)], 1.0f + .3f * agentNoise(seed, 11))};
    }
    static M spatialSkin(float teal) { return new M(.17f, .86f, coerce(teal, 0f, 1f)); }

    // The body's surface, for the functions that read it back (the builder's local functions in Kotlin).
    static List<P> sSpine; static List<Float> sRadius; static int sBulbRings, sVariant; static boolean sManyEye; static float sPhase, sFace, sR; static P sC;
    static float sculpt(int i, float angle) {
        if (i > sBulbRings || sVariant == 1) return 1f;
        float w = (float) i / sBulbRings;
        float a = angle + sPhase;
        float relief;
        switch (sVariant) {
            case 0: {
                float seam = kpow(kcos(2f * (a + .24f * ksin(w * 14f))), 12f);
                relief = .20f * kcos(a + w * 4f) - .21f * seam + .115f * ksin(8f * a + 1.6f * ksin(w * 19f)) * kcos(w * 22f + 2f * a);
                break;
            }
            case 2: {
                float lobes = .14f * kcos(a + w * 5f);
                for (int lobe = 0; lobe < 6; lobe++) {
                    float longitude = lobe * 2.39996f;
                    float latitude = .29f + .087f * ((lobe * 5) % 6);
                    float distance = (w - latitude) / .17f;
                    float around = kpow(.5f + .5f * kcos(a - longitude), 9f);
                    lobes += (.60f + .105f * (lobe % 3)) * around * kexp(-distance * distance);
                }
                relief = lobes;
                break;
            }
            case 4: relief = .19f * kcos(a + w * 3f) + .088f * ksin(5f * a - w * 7f); break;
            case 5: relief = .17f * kcos(2f * a + w * 5f) + .14f * ksin(3f * a - w * 9f) + .12f * kcos(a + w * 5f) + .036f * ksin(14f * a + w * 27f) * kcos(w * 59f); break;
            case 7: relief = .17f * kcos(a + w * 4f) + .12f * ksin(3f * a - w * 7f); break;
            case 8:
                relief = .12f * kcos(2f * angle + w) + .28f * kcos(angle + w * 3f) + .19f * ksin(4f * a + w * 9f) + .13f * kcos(a * 8f - w * 17f)
                    + .07f * ksin(a * 17f + w * 35f) * kcos(w * 41f)
                    + .39f * kexp(-kpow((w - .38f) / .23f, 2f)) * kpow(Math.max(Math.max(kcos(angle - sFace - .83f), kcos(angle - sFace + .83f)), 0f), 12f)
                    + .42f * kexp(-kpow((w - .24f) / .17f, 2f)) * kpow(Math.max(Math.max(kcos(angle - sFace - 1.70f), kcos(angle - sFace + 1.61f)), 0f), 8f);
                break;
            default: relief = .18f * kcos(a - w * 3.1f) + .11f * kcos(2f * a + w * 2.3f) - .055f * kpow(kcos(7f * (a + w * .42f)), 6f);
        }
        return 1f + relief * ksin(PI * w);
    }
    static P bulbOffset(int i) {
        if (i > sBulbRings) return P.O;
        float w = (float) i / sBulbRings;
        if (sManyEye) return new P(-.48f * w * w * ksin(PI * w), 0f, .15f * ksin(2f * PI * w)).times(sR);
        if (sVariant == 2) { float swell = ksin(PI * w); return new P(.31f * ksin(w * 7f + sPhase), 0f, .27f * kcos(w * 5f + sPhase)).times(sR * swell); }
        if (sVariant == 8) return new P(.41f * ksin(w * 6f + .5f), 0f, .24f * ksin(4f * w)).times(sR * ksin(PI * w));
        if (sVariant != 3) return P.O;
        float crown = kpow(1f - w, 2.45f);
        return new P(1.11f * crown, 0f, .47f * crown * kcos(sPhase)).times(sR);
    }
    static P surfacePoint(float angle, float w) {
        float slot = coerce(w, 0f, 1f) * sBulbRings;
        int i = (int) slot;
        int next = Math.min(i + 1, sBulbRings);
        float t = slot - i;
        P radial = new P(kcos(angle), 0f, ksin(angle));
        P a = sSpine.get(i).plus(bulbOffset(i)).plus(radial.times(sRadius.get(i) * sculpt(i, angle)));
        P b = sSpine.get(next).plus(bulbOffset(next)).plus(radial.times(sRadius.get(next) * sculpt(next, angle)));
        return mix(a, b, t);
    }
    static P outward(float angle, float w) {
        P direction = new P(kcos(angle), 0f, ksin(angle));
        float height = coerce(w, .025f, .975f);
        P around = surfacePoint(angle + .014f, height).minus(surfacePoint(angle - .014f, height));
        P along = surfacePoint(angle, height + .018f).minus(surfacePoint(angle, height - .018f));
        P normal = around.cross(along).unit();
        return normal.isOrigin() ? direction : dot(normal, direction) < 0f ? normal.times(-1f) : normal;
    }
    static void catchlight(P at, P d, float eyeRadius) {
        P up = new P(0f, 1f, 0f);
        P side = d.cross(up).unit(); if (side.isOrigin()) side = new P(1f, 0f, 0f);
        sphere(at.plus(d.plus(up.times(.18f)).plus(side.times(.18f)).unit().times(eyeRadius * 1.035f)), eyeRadius * .067f, rgb(.85f, 1f, 1f), 6, CATCHLIGHT);
    }
    static kotlin.random.Random aRng;
    static float aBulbTop, aBulbHeight;
    static boolean aPlain;
    static void portraitEye(float angle, float height, float eyeRadius, P tint, int irisColor, boolean turret) {
        P at = surfacePoint(angle, height);
        P radial = new P(kcos(angle), 0f, ksin(angle));
        P normal = mix(radial, outward(angle, height), .38f);
        P forward = new P(kcos(sFace), 0f, ksin(sFace));
        final P d = (turret ? mix(normal, forward, .54f) : normal).unit();
        int eyeSeed = aRng.nextInt();
        int paletteSlot = irisColor >= 0 ? irisColor : aPlain ? 0 : eyeSeed & 3;
        final float er = eyeRadius;
        eye(at, d, eyeRadius, (eyeSeed & -4) | paletteSlot, tint, turret ? .55f : .90f, turret ? 1.21f : 1f, turret, p -> {
            P local = p.minus(sC);
            float w = coerce((aBulbTop - local.y) / aBulbHeight, 0f, 1f);
            float slot = w * sBulbRings;
            int ring = (int) slot;
            P lean = mix(bulbOffset(ring), bulbOffset(Math.min(ring + 1, sBulbRings)), slot - ring);
            P radialPoint = local.minus(lean);
            float socketAngle = katan2(radialPoint.z, radialPoint.x);
            return surfacePoint(socketAngle, w).minus(d.times(er * .06f));
        });
        catchlight(at.minus(d.times(eyeRadius * .16f)), d, eyeRadius);
    }

    static int sIndex(float u, int size) { return (int) Math.rint(u * (size - 1)); }

    static P hairColor(kotlin.random.Random arbor, P pigment, P accent, P warm, P ember, P cyan) {
        float pick = arbor.nextFloat();
        P c;
        if (pigment != null && pick < .2f) c = pigment;
        else if (accent != null && pick < .4f) c = accent;
        else if (pick < .6f) c = mix(warm, ember, arbor.nextFloat());
        else if (pick < .8f) c = mix(cyan, rgb(.55f, .55f, .95f), arbor.nextFloat());
        else c = mix(ember, cyan, arbor.nextFloat() * .5f);
        return sameP(c, pigment) || sameP(c, accent) ? c : glowing(c, 1.25f);
    }
    static void hair(P root, P dir, float length, float curl, P wind, kotlin.random.Random rng, float width, P color) { filament(root, dir, length, curl, wind, rng, width, color, true, .6f, NEON_HAIR); }
    static void hair(P root, P dir, float length, float curl, P wind, kotlin.random.Random rng, float width, P color, boolean fork, float dew) { filament(root, dir, length, curl, wind, rng, width, color, fork, dew, NEON_HAIR); }

    static TO tubeOpts(M material, FP tintAt, F1 profile) { TO o = new TO(); o.material = material; o.tintAt = tintAt; if (profile != null) o.profile = profile; return o; }
    static void poreDish(boolean lean, P mid, P up, float half, P dish, P lip, List<P> cornerPoints, List<P> cornerNormals) {
        float lift = half * .35f, lipHeight = half * .14f;
        List<S> corners = new ArrayList<>();
        for (int k = 0; k < 6; k++) {
            P p = cornerPoints.get(k), n = cornerNormals.get(k);
            corners.add(new S(p.plus(up.times(lift + lipHeight)), n.plus(mid.minus(p).unit().times(.55f)).unit(), dish.times(1.25f)));
        }
        S floor = new S(mid.plus(up.times(lift)), up, dish.times(.7f));
        if (lean()) {
            for (int k = 0; k < 6; k++) triangle(corners.get(k), corners.get((k + 1) % 6), floor, dish, PORE);
        } else {
            List<S> inner = new ArrayList<>();
            for (int k = 0; k < 6; k++) { P pp = cornerPoints.get(k); inner.add(new S(mix(pp, mid, .45f).plus(up.times(lift + lipHeight * .3f)), up.plus(mid.minus(pp).unit().times(.25f)).unit(), dish.times(.85f))); }
            for (int k = 0; k < 6; k++) {
                int n = (k + 1) % 6;
                triangle(corners.get(k), corners.get(n), inner.get(n), dish, PORE);
                triangle(corners.get(k), inner.get(n), inner.get(k), dish, PORE);
                triangle(inner.get(k), inner.get(n), floor, dish, PORE);
            }
        }
        List<P> rim = new ArrayList<>();
        for (int k = 0; k <= 6; k++) rim.add(cornerPoints.get(k % 6).plus(up.times(lift + lipHeight * 1.1f)));
        tube(rim, half * .11f, lip, lean() ? 3 : 4, tubeOpts(MEMBRANE, null, null));
    }
    static void hitchhiker(kotlin.random.Random riders, P at, P along, float radius, float unitLength, float l0, float l1, float w0, float w1) {
        P shell = rgb(.05f, .20f, .22f), glint = rgb(.18f, .8f, .95f);
        P ref = Math.abs(along.y) > .9f ? new P(1f, 0f, 0f) : new P(0f, 1f, 0f);
        P s1 = along.cross(ref).unit(), s2 = along.cross(s1);
        float angle = riders.nextFloat() * 2f * PI;
        P out = s1.times(kcos(angle)).plus(s2.times(ksin(angle)));
        float length = unitLength * (l0 + l1 * riders.nextFloat()), width = unitLength * (w0 + w1 * riders.nextFloat());
        P base = at.plus(out.times(radius + width * .45f));
        P heading = along.times(riders.nextBoolean() ? 1f : -1f).plus(out.times(.28f)).unit();
        List<P> path = new ArrayList<>();
        for (int k = 0; k <= 16; k++) { float t = k / 16f; path.add(base.plus(heading.times(length * t)).plus(out.times(width * .3f * ksin(PI * t)))); }
        final int plates = 4 + riders.nextInt(0, 2);
        F1 scallop = u -> kpow(ksin(PI * (.06f + .88f * u)), .55f) * (.7f + .3f * kpow(Math.abs(ksin(PI * plates * u)), .6f));
        tube(path, width, shell, 6, tubeOpts(ARMOUR, u -> mix(shell.times(.7f), shell.times(1.5f), Math.abs(ksin(PI * plates * u))), scallop));
        glassly(() -> tube(path, width * 1.25f, glint.times(.22f), 6, tubeOpts(VEIL, null, scallop)));
        for (int k : new int[]{5, 11}) { List<P> leg = new ArrayList<>(); leg.add(path.get(k)); leg.add(at.plus(out.times(radius * .9f))); tube(leg, width * .2f, shell, 3, tubeOpts(ARMOUR, null, null)); }
        sphere(path.get(path.size() - 1).plus(heading.times(width * .3f)), width * .45f, glowing(glint, 1.1f), 5, SPORE);
    }

    static void agent(Body b) {
        kotlin.random.Random rng = kotlin.random.RandomKt.Random(b.genome != null ? b.genome.bodySeed : b.seed);
        kotlin.random.Random arborRng = kotlin.random.RandomKt.Random(b.genome != null ? b.genome.arborSeed : b.seed);
        P pigment = b.genome != null ? signalTint(b.genome.pigment) : null;
        P accent = b.genome != null && b.genome.accent >= 0 ? signalTint(b.genome.accent) : null;
        float r = b.radius * 1.5f; P c = b.position;
        int model = modelFor(b.seed);
        if (model == 6) { plumedAgent(b); return; }
        int variant = model;
        boolean hasCrookedEyestalk = model == 4, manyEye = model == 5, finned = model == 7 || model == 8;
        float phase = (float) Integer.remainderUnsigned(b.seed, 628) / 100f;
        P[] colors = agentColors(b.seed);
        P skin = model == 7 ? rgb(.055f, .68f, .65f) : model == 8 ? rgb(.11f, .40f, .91f) : colors[0];
        P warm = finned ? rgb(1f, .29f, .042f) : colors[2];
        P ember = finned ? rgb(.95f, .082f, .32f) : colors[3];
        P cyan = finned ? rgb(.062f, .84f, 1f) : colors[4];
        P belly = variant == 2 || finned ? warm : colors[1];
        float skinRoughness = model == 7 ? .158f : model == 8 ? .184f : .17f;
        final M bodyMaterial = new M(skinRoughness, .86f, 0f);
        float windDraw = rng.nextFloat();
        float windAngle = (b.genome != null ? kotlin.random.RandomKt.Random(b.genome.arborSeed).nextFloat() : windDraw) * 2f * PI;
        P wind = new P(kcos(windAngle), .25f, ksin(windAngle)).unit();
        surfaceMaterial = MEMBRANE;

        float bulbTop = r * BULB_TOP[model], bulbHeight = r * BULB_HEIGHT[model];
        Tail tail = neuronTail(b, model);
        int bulbRings = variant == 1 ? 16 : 34, stalkRings = 40;
        List<P> spine = new ArrayList<>(); List<Float> radius = new ArrayList<>(); List<P> tint = new ArrayList<>(); List<M> skins = new ArrayList<>();
        P stalkTeal = new P(.12f, .55f, .54f).plus(colors[4].minus(new P(.12f, .55f, .54f)).times(.2f));
        P stalkFoot = new P(1f, .42f, .10f).plus(colors[3].minus(new P(1f, .42f, .10f)).times(.3f));
        float bulbR = r * (variant == 0 ? 1.26f : variant == 1 ? 1.76f : variant == 2 ? 1.24f : variant == 4 ? 1.39f : variant == 5 ? 1.35f : variant == 7 ? .91f : variant == 8 ? 1.36f : 1.12f);
        float neck = r * (finned ? .29f : .20f);
        for (int i = 0; i <= bulbRings; i++) {
            float w = (float) i / bulbRings;
            spine.add(c.plus(new P(0f, bulbTop - bulbHeight * w, 0f)));
            float dome = w < .5f ? ksqrt(Math.max(1f - ((.5f - w) / .5f) * ((.5f - w) / .5f), 0f)) : 1f;
            float taper = w < .5f ? 1f : (1f - kpow(ease(.5f, 1f, w), variant == 1 ? .6f : .85f)) * (1f - neck / bulbR) + neck / bulbR;
            float skirt;
            switch (variant) {
                case 0: skirt = kpow(Math.max(ksin(PI * w), 0f), .46f); break;
                case 2: skirt = kpow(Math.max(ksin(PI * w), 0f), .67f) * (.94f + .07f * ksin(w * 8f + phase)); break;
                case 3: skirt = kpow(Math.max(ksin(PI * kpow(w, 2.05f)), 0f), .79f); break;
                case 4: skirt = kpow(Math.max(ksin(PI * w), 0f), 1.4f) * (1f - ease(.38f, 1f, w) * .62f); break;
                case 5: skirt = kpow(Math.max(ksin(PI * w), 0f), .53f) * (1.03f + .09f * ksin(w * 7f)); break;
                case 7: skirt = kpow(Math.max(ksin(PI * kpow(w, .77f)), 0f), .72f); break;
                case 8: skirt = kpow(Math.max(ksin(PI * w), 0f), .72f) * (1.06f - .23f * w); break;
                default: skirt = dome * taper;
            }
            float bulbRadius = bulbR * skirt * (1f + .04f * ksin(w * 9f + phase));
            float funnel = variant == 1 ? bulbRadius : bulbRadius + neck * ease(.78f, 1f, w);
            radius.add(Math.max(funnel, .02f * r));
            float joined = ease(.9f, 1f, w);
            tint.add(mix(mix(skin, belly, ease(.4f, 1f, w) * .9f), stalkTeal, joined));
            skins.add(new M(skinRoughness, .86f, coerce(joined, 0f, 1f)));
        }
        for (int j = 1; j <= stalkRings; j++) {
            float s = (float) j / stalkRings;
            spine.add(c.plus(new P(0f, bulbTop - bulbHeight, 0f)).plus(tail.offset(r, s * TAIL_STUB)));
            radius.add(neck * kpow(1f - s, 1.7f) * (1f + .3f * ksin(s * 11f + phase) * (1f - s)) + .012f * r);
            tint.add(mix(stalkTeal, stalkFoot, ease(.12f, .85f, s)));
            skins.add(new M(skinRoughness, .86f, coerce(1f - ease(.12f, .7f, s), 0f, 1f)));
        }
        float face = PI / 2f + (rng.nextFloat() - .5f) * (hasCrookedEyestalk || manyEye || finned ? .34f : 1.8f);
        sSpine = spine; sRadius = radius; sBulbRings = bulbRings; sVariant = variant; sManyEye = manyEye; sPhase = phase; sFace = face; sR = r; sC = c;
        aRng = rng; aBulbTop = bulbTop; aBulbHeight = bulbHeight; aPlain = hasCrookedEyestalk || manyEye || finned;
        java.util.function.Consumer<Boolean> skinSurface = inner -> {
            TO o = new TO();
            o.material = inner ? TISSUE : NEURON_SKIN;
            o.tintAt = u -> tint.get(sIndex(u, tint.size())).times(inner ? .24f : 1f);
            o.follow = true;
            o.radialShape = (ring, angle) -> sculpt(ring, PI / 2f - angle);
            if (variant == 2 || variant == 3 || variant == 8 || manyEye) o.lateral = ring -> bulbOffset(ring);
            if (!inner) o.materialAt = u -> skins.get(sIndex(u, skins.size()));
            o.profile = u -> radius.get(sIndex(u, radius.size())) * (inner ? .70f : 1f);
            tube(spine, 1f, skin, variant == 1 ? 22 : 54, o);
        };
        if (finned) {
            skinSurface.accept(true);
            glassly(() -> skinSurface.accept(false));
            kotlin.random.Random organs = kotlin.random.RandomKt.Random(b.seed ^ 0x51A11);
            P tissue = rgb(.82f, .19f, .34f);
            M luminousTissue = new M(.27f, .58f, .76f);
            for (int i = 0; i < 8; i++) {
                float angle = i * PI / 4f + .3f * organs.nextFloat();
                float height = .62f + .11f * organs.nextFloat();
                P lo = interior(angle + .43f, .81f, .78f), hi = interior(angle - .35f, .34f, .83f), organ = interior(angle, height, .82f);
                List<P> branch = catmullRom(java.util.Arrays.asList(lo, interior(angle + .24f, .68f, .86f), organ, interior(angle - .19f, .43f, .86f), hi), 5);
                tube(branch, r * .051f, tissue, 7, tubeOpts(luminousTissue, null, t -> .48f + .52f * ksin(PI * t)));
                P color = i % 3 == 0 ? rgb(1f, .38f, .052f) : mix(tissue, cyan, .42f);
                sphere(organ, Math.min(r * .135f, organ.minus(interior(angle, height, 1f)).length() * .82f), color, 10, luminousTissue);
            }
        } else skinSurface.accept(false);
        int[] swellings = finned ? new int[]{6, 14, 23, 29, 35} : manyEye ? new int[]{3, 8, 12, 18, 25, 31} : hasCrookedEyestalk ? new int[]{7, 14, 22} : new int[]{9, 19, 29};
        for (int j : swellings) {
            int i = bulbRings + j;
            float swell = hasCrookedEyestalk || manyEye || finned ? radius.get(i) * 1.26f : radius.get(i) * 1.9f + .01f * r;
            sphere(spine.get(i), swell, glowing(tint.get(i), 1.15f + .6f * (1f - (float) j / stalkRings)), 8, MEMBRANE);
        }
        boolean veiled = !hasCrookedEyestalk && !manyEye && !finned && (variant == 1 || Integer.remainderUnsigned(b.seed, 3) == 0);
        if (veiled) {
            P violet = mix(colors[3], cyan, .5f), aqua = mix(skin, cyan, .4f);
            for (float k : new float[]{-1f, 1f}) {
                float a = face + k * (PI / 2f + .25f * (rng.nextFloat() - .5f));
                P root = surfacePoint(a, variant == 1 ? .5f : .4f);
                P out = outward(a, .45f);
                float vw = r * (.9f + .4f * rng.nextFloat()), vl = r * (1.0f + .5f * rng.nextFloat()), vp = rng.nextFloat() * 6f;
                veil(root, new P(out.x, out.y * .3f + .15f, out.z).unit(), new P(0f, 1f, 0f), vw, vl, vp, violet, aqua);
            }
        }
        if (model == 7) {
            P front = new P(kcos(face), 0f, ksin(face));
            P left = new P(-front.z, 0f, front.x);
            float rear = face + PI;
            P root = surfacePoint(rear, .38f).minus(outward(rear, .38f).times(r * .06f));
            perforatedSail(root, left.times(.91f).minus(front.times(.56f)).plus(new P(0f, -.22f, 0f)), front, r * 1.56f, r * 3.13f);
        } else if (model == 8) {
            float[][] frillSpec = {{-1.61f, .23f}, {1.70f, .18f}};
            P[] frillDir = {new P(.65f, .88f, .20f), new P(-.53f, 1f, .17f)};
            for (int i = 0; i < 2; i++) {
                float angle = frillSpec[i][0], height = frillSpec[i][1];
                float size = r * (i == 0 ? .98f : .82f);
                float reach = (i == 0 ? 1.52f : 1.28f) * r;
                float at = face + angle;
                P root = surfacePoint(at, height).minus(outward(at, height).times(size * .18f));
                P rootTint = mix(skin, belly, ease(.4f, 1f, height));
                trumpet(root, frillDir[i], reach, size, i * 1.96f + .49f, rootTint);
            }
            P root = surfacePoint(face, .53f);
            P forward = new P(kcos(face), 0f, ksin(face));
            P upv = new P(0f, 1f, 0f);
            List<P> snout = catmullRom(java.util.Arrays.asList(root.minus(forward.times(r * .13f)),
                root.plus(forward.times(.27f).minus(upv.times(.12f)).times(r)),
                root.plus(forward.times(.60f).minus(upv.times(.22f)).times(r)),
                root.plus(forward.times(.91f).minus(upv.times(.24f)).times(r))), 5);
            float wall = r * .145f;
            TO bo = tubeOpts(TISSUE, null, null); bo.thinnable = false;
            List<List<S>> bore = tube(snout, wall * .70f, skin.times(.23f), 24, bo);
            final P fskin = skin, fcyan = cyan;
            glassly(() -> {
                TO so = tubeOpts(bodyMaterial, t -> mix(fskin, fcyan, .24f * t), t -> 1f + .50f * (1f - ease(0f, .29f, t)));
                so.follow = true;
                List<List<S>> shell = tube(snout, wall, fskin, 24, so);
                List<S> outside = shell.get(shell.size() - 1), inside = bore.get(bore.size() - 1);
                P end = snout.get(snout.size() - 1).minus(snout.get(snout.size() - 2)).unit();
                for (int j = 0; j < outside.size(); j++) {
                    int next = (j + 1) % outside.size();
                    S a = new S(outside.get(j).p, end), bb = new S(outside.get(next).p, end), cc = new S(inside.get(next).p, end), d = new S(inside.get(j).p, end);
                    triangle(a, bb, cc, fskin, bodyMaterial);
                    triangle(a, cc, d, fskin, bodyMaterial);
                }
            });
        }
        float[][] colonyEyes = manyEye ? new float[][]{{-.65f, .27f, .45f}, {.50f, .43f, .35f}, {.11f, .57f, .22f}, {-1.21f, .59f, .34f}, {1.08f, .27f, .25f}, {.61f, .70f, .22f},
            {-.29f, .75f, .18f}, {1.75f, .52f, .33f}, {2.30f, .30f, .22f}, {2.98f, .58f, .32f}, {3.58f, .38f, .34f}, {4.37f, .55f, .23f}} : new float[0][];
        switch (variant) {
            case 3: portraitEye(face - .50f, .51f, r * .38f, skin, -1, false); portraitEye(face + .55f, .62f, r * .33f, skin, -1, false); break;
            case 2:
                portraitEye(face, .41f, r * .42f, warm, -1, false); portraitEye(face - .84f, .25f, r * .31f, skin, -1, false);
                portraitEye(face - .90f, .69f, r * .29f, warm, -1, false); portraitEye(face + .93f, .57f, r * .37f, warm, -1, false);
                portraitEye(face + 1.48f, .30f, r * .29f, skin, -1, false); portraitEye(face + 2.24f, .62f, r * .34f, warm, -1, false);
                portraitEye(face + 3.10f, .38f, r * .32f, skin, -1, false); portraitEye(face + 4.17f, .57f, r * .31f, warm, -1, false);
                break;
            case 4: portraitEye(face + .32f, .27f, r * .39f, skin, -1, false); break;
            case 5: for (float[] e : colonyEyes) portraitEye(face + e[0], e[1], r * e[2], mix(skin, belly, e[1]), -1, false); break;
            case 7:
                portraitEye(face - .20f, .43f, r * .66f, skin, -1, false); portraitEye(face + .74f, .29f, r * .26f, warm, -1, false);
                portraitEye(face - 1.14f, .58f, r * .21f, skin, -1, false);
                break;
            case 8:
                portraitEye(face - .83f, .38f, r * .77f, skin, 0, true); portraitEye(face + .83f, .38f, r * .70f, skin, 2, true);
                portraitEye(face - 1.38f, .57f, r * .27f, skin, 3, false); portraitEye(face + 1.44f, .58f, r * .25f, skin, 1, false);
                break;
            default: portraitEye(face, .42f, r * (.38f + .10f * rng.nextFloat()), skin, -1, false);
        }
        if (hasCrookedEyestalk) {
            P root = surfacePoint(face - .65f, .09f);
            P front = new P(kcos(face), 0f, ksin(face));
            P across = new P(front.z, 0f, -front.x);
            P up = new P(0f, 1f, 0f);
            List<P> curve = catmullRom(java.util.Arrays.asList(
                root.minus(up.times(r * .07f)),
                root.plus(across.times(.37f).plus(up.times(.69f)).times(r)),
                root.plus(across.times(.63f).plus(up.times(1.40f)).plus(front.times(.08f)).times(r)),
                root.plus(across.times(.12f).plus(up.times(1.75f)).plus(front.times(.15f)).times(r)),
                root.plus(across.times(-.31f).plus(up.times(2.07f)).plus(front.times(.29f)).times(r)),
                root.plus(across.times(-.34f).plus(up.times(2.58f)).plus(front.times(.47f)).times(r))), 5);
            final P fskin = skin, fcyan = cyan;
            TO co = tubeOpts(VEIL, t -> mix(fskin, fcyan, .26f * t), t -> 1f + .38f * kpow(ksin(t * 9f), 2f) - .49f * t);
            co.follow = true;
            tube(curve, r * .10f, skin, 14, co);
            P gaze = front.plus(up.times(.17f)).minus(across.times(.19f)).unit();
            float eyeRadius = r * .27f;
            eye(curve.get(curve.size() - 1), gaze, eyeRadius, rng.nextInt() & -4, skin);
            catchlight(curve.get(curve.size() - 1).plus(gaze.times(eyeRadius * .26f)), gaze, eyeRadius);
        }
        if (finned) {
            P front = new P(kcos(face), 0f, ksin(face));
            P up = new P(0f, 1f, 0f);
            float[][] stalks = model == 7 ? new float[][]{{-.94f, 1.47f}, {1.31f, 1.00f}} : new float[0][];
            for (float[] st : stalks) {
                float angle = st[0], reach = st[1];
                P across = new P(kcos(face + angle), 0f, ksin(face + angle));
                P root = surfacePoint(face + angle, reach < .7f ? .39f : .17f);
                List<P> path = catmullRom(java.util.Arrays.asList(root,
                    root.plus(up.times(.32f * reach).plus(across.times(.14f)).times(r)),
                    root.plus(up.times(.69f * reach).plus(across.times(.34f)).times(r)),
                    root.plus(up.times(reach).plus(across.times(.26f)).plus(front.times(.19f)).times(r))), 5);
                final P fskin = skin, fwarm = warm;
                TO po = tubeOpts(bodyMaterial, t -> mix(fskin, fwarm, .44f * t), t -> 1f - .38f * t);
                po.follow = true;
                tube(path, r * .095f, skin, 12, po);
                P gaze = front.plus(across.times(.3f)).plus(up.times(.22f)).unit();
                float size = r * (reach < .7f ? .18f : .24f);
                eye(path.get(path.size() - 1), gaze, size, rng.nextInt() & -4, skin);
                catchlight(path.get(path.size() - 1).plus(gaze.times(size * .26f)), gaze, size);
            }
        }
        int periscopes = variant == 2 || hasCrookedEyestalk || manyEye || finned ? 0 : rng.nextInt(0, 3);
        for (int rep = 0; rep < periscopes; rep++) {
            float a = face + PI * (.5f + rng.nextFloat());
            P root = surfacePoint(a, .12f), up = new P(0f, 1f, 0f);
            P out = new P(kcos(a), 0f, ksin(a));
            List<P> path = new ArrayList<>();
            for (int s = 0; s <= 10; s++) { float t = s / 10f; path.add(root.plus(up.times(r * 1.5f * t)).plus(out.times(r * .45f * ksin(t * PI * .9f))).plus(new P(0f, 0f, 0f))); }
            tube(path, r * .075f, skin, 6, tubeOpts(MEMBRANE, null, u -> 1f - .45f * u));
            P d = path.get(path.size() - 1).minus(path.get(path.size() - 2)).unit();
            eye(path.get(path.size() - 1), d, r * .17f, rng.nextInt(), skin);
        }
        if (hasPores(b.seed) && !sparse()) {
            kotlin.random.Random pores = kotlin.random.RandomKt.Random(b.seed ^ 0x70DE5);
            List<Float> taken = new ArrayList<>();
            if (variant == 3) { taken.add(face - .50f); taken.add(face + .55f); }
            else if (variant == 2) { for (float o : new float[]{0f, -.84f, -.90f, .93f, 1.48f, 2.24f, 3.10f, 4.17f}) taken.add(face + o); }
            else taken.add(face);
            if (veiled) { taken.add(face - PI / 2f); taken.add(face + PI / 2f); }
            float start = pores.nextFloat() * 2f * PI;
            float a0 = face; float bestScore = 0f; boolean first = true;
            for (int k = 0; k < 24; k++) {
                float a = start + 2f * PI * k / 24f;
                float gap = Float.POSITIVE_INFINITY;
                for (float t : taken) gap = Math.min(gap, Math.abs(katan2(ksin(a - t), kcos(a - t))));
                float turn = Math.abs(katan2(ksin(a - face), kcos(a - face)));
                float score = Math.min(gap, .9f) - .1f * turn;
                if (first || bestScore < score) { first = false; bestScore = score; a0 = a; }
            }
            float w0 = variant == 1 ? .32f : .58f + .1f * pores.nextFloat();
            boolean lean = lean();
            int rings = lean ? 1 : 2;
            float pitch = r * (lean ? .15f : .115f);
            float half = pitch * .5f * .94f;
            P dish = mix(skin, belly, .4f).times(.95f);
            P lip = mix(cyan, warm, .5f).times(.85f);
            float[] sc = scaleAt(a0, w0, r);
            float roundScale = sc[0], downScale = sc[1];
            for (int q = -rings; q <= rings; q++) for (int row = -rings; row <= rings; row++) {
                if (Math.abs(q + row) > rings) continue;
                float cx = pitch * (q + row * .5f), cy = pitch * row * .866f;
                float ca = a0 + cx / roundScale, cw = w0 + cy / downScale;
                P mid = surfacePoint(ca, cw), up = outward(ca, cw);
                float[] rd = scaleAt(ca, cw, r);
                List<P> cp = new ArrayList<>(), cn = new ArrayList<>();
                for (int k = 0; k < 6; k++) {
                    float t = PI / 6f + PI / 3f * k;
                    float ka = ca + half * kcos(t) / rd[0], kw = cw + half * ksin(t) / rd[1];
                    cp.add(surfacePoint(ka, kw)); cn.add(outward(ka, kw));
                }
                poreDish(lean, mid, up, half, dish, lip, cp, cn);
            }
        }
        if (hasHitchhikers(b.seed) && !lean()) {
            kotlin.random.Random riders = kotlin.random.RandomKt.Random(b.seed ^ 0x417C4);
            List<Integer> slots = new ArrayList<>();
            for (int j = 5; j <= 30; j++) { boolean near = false; for (int k : new int[]{9, 19, 29}) if (Math.abs(k - j) < 3) near = true; if (!near) slots.add(j); }
            int count = 2 + riders.nextInt(0, b.cinematic ? 4 : 3);
            for (int rep = 0; rep < count; rep++) {
                int i = bulbRings + slots.get(riders.nextInt(slots.size()));
                P along = spine.get(i + 1).minus(spine.get(i - 1)).unit();
                hitchhiker(riders, spine.get(i), along, radius.get(i), r, .25f, .10f, .04f, .015f);
            }
        }
        if (variant != 1 && !hasCrookedEyestalk && !manyEye && !finned && rng.nextFloat() < .35f) {
            List<P> horn = new ArrayList<>();
            for (P p : new P[]{new P(0f, -r * .05f, 0f), new P(r * .12f, r * .55f, 0f), new P(r * .3f, r * 1.0f, 0f)}) horn.add(spine.get(0).plus(bulbOffset(0)).plus(p));
            tube(horn, r * .13f, rgb(.78f, .42f, .74f), 7, tubeOpts(TISSUE, null, u -> 1f - .95f * u));
        }

        float hairWidth = r * .02f;
        int arborModel = b.genome != null ? modelFor(b.genome.arborSeed) : model;
        int crownHairs = arborModel == 1 ? 18 : arborModel == 4 ? 11 : arborModel == 5 ? 14 : arborModel == 6 ? 42 : 30;
        int crownCount = hairs(crownHairs + arborRng.nextInt(0, 14));
        for (int rep = 0; rep < crownCount; rep++) {
            float a = arborRng.nextFloat() * 2f * PI;
            P root = surfacePoint(a, .1f);
            P dir = new P(kcos(a) * .5f, 1f, ksin(a) * .5f);
            float length = r * (.6f + .6f * arborRng.nextFloat());
            P color = hairColor(arborRng, pigment, accent, warm, ember, cyan);
            hair(root, dir, length, .95f, wind, arborRng, hairWidth, color, true, hasCrookedEyestalk || manyEye ? .06f : .6f);
        }
        int plumeCount = hairs(12 + arborRng.nextInt(0, 8));
        for (int rep = 0; rep < plumeCount; rep++) {
            float a = face + PI + (arborRng.nextFloat() - .5f) * 1.6f; float w = .3f + .4f * arborRng.nextFloat();
            P root = surfacePoint(a, w);
            P dir = new P(kcos(a) * .7f, -.25f, ksin(a) * .7f);
            float length = r * (1.2f + .9f * arborRng.nextFloat());
            P color = hairColor(arborRng, pigment, accent, warm, ember, cyan);
            hair(root, dir, length, .8f, wind, arborRng, hairWidth, color, true, manyEye ? .06f : .6f);
        }
        if (variant == 1) {
            List<P> rim = new ArrayList<>();
            for (int j = 0; j <= 96; j++) { float t = 2f * PI * j / 96f; rim.add(spine.get((int) (bulbRings * .5f)).plus(new P(kcos(t) * (bulbR * .99f), ksin(t * 9f) * r * .05f, ksin(t) * (bulbR * .99f)))); }
            tube(rim, r * .07f, mix(skin, cyan, .55f), 6, tubeOpts(MEMBRANE, null, null));
            for (int j = 0; j < 40; j++) {
                if (j % keepEvery() != 0) continue;
                float t = 2f * PI * j / 40f;
                hair(rim.get(j * 2), new P(kcos(t), -.35f, ksin(t)), r * .32f, .3f, wind, arborRng, hairWidth * .8f, j % 2 == 0 ? (accent != null ? accent : cyan) : (pigment != null ? pigment : ember), false, .6f);
            }
        }
        if (arborModel == 4) {
            int n = hairs(260);
            for (int rep = 0; rep < n; rep++) {
                float angle = arborRng.nextFloat() * 2f * PI;
                float height = .33f + .31f * arborRng.nextFloat();
                P outwardDir = new P(kcos(angle), -.30f + .47f * arborRng.nextFloat(), ksin(angle));
                float length = r * (.29f + .62f * arborRng.nextFloat());
                P fringeTint = ksin(angle * 2f + phase) > .37f ? rgb(.025f, .82f, 1f) : kcos(angle * 2f + phase) < -.42f ? rgb(.66f, .04f, .94f) : height > .53f ? rgb(1f, .24f, .019f) : hairColor(arborRng, pigment, accent, warm, ember, cyan);
                hair(surfacePoint(angle, height), outwardDir, length, .82f, wind, arborRng, r * .0085f, fringeTint, false, .025f);
            }
        }
        if (manyEye || model == 8) {
            kotlin.random.Random pores = kotlin.random.RandomKt.Random(b.seed);
            int n = hairs(87);
            for (int rep = 0; rep < n; rep++) {
                float angle = face + pores.nextFloat() * 2f * PI;
                float w = manyEye ? .23f + .53f * pores.nextFloat() : .57f + .38f * pores.nextFloat();
                boolean skip = false;
                for (float[] e : colonyEyes) if (Math.abs(w - e[1]) < .17f * e[2] + .02f && kcos(angle - face - e[0]) > .96f) { skip = true; break; }
                if (skip) continue;
                P normal = outward(angle, w);
                float size = r * (.020f + .049f * pores.nextFloat());
                P center = surfacePoint(angle, w).plus(normal.times(size * .20f));
                P side = normal.cross(new P(0f, 1f, 0f)).unit();
                P up = side.cross(normal);
                List<P> rim = new ArrayList<>();
                for (int i = 0; i < 13; i++) { float a = 2f * PI * i / 12f; rim.add(center.plus(side.times(kcos(a)).plus(up.times(ksin(a))).times(size))); }
                tube(rim, size * .21f, mix(skin, belly, w), 4, tubeOpts(MEMBRANE, null, null));
                for (int i = 0; i < rim.size() - 1; i++) triangle(new S(center, normal), new S(rim.get(i), normal), new S(rim.get(i + 1), normal), rgb(.049f, .012f, .022f), SOLID);
            }
        }
        if (arborModel == 5) {
            int n = hairs(405);
            for (int it = 0; it < n; it++) {
                float angle = arborRng.nextFloat() * 2f * PI;
                float w = .12f + .76f * arborRng.nextFloat();
                float spread = arborRng.nextFloat();
                P direction = new P(kcos(angle), .85f - w * 1.5f, ksin(angle));
                P blue = rgb(.055f, .29f, 1f), rust = rgb(1f, .19f, .025f);
                P color = mix(blue, rust, ease(.40f, .76f, w + .18f * ksin(angle * 2f + phase)));
                float length = r * (.21f + 1.18f * spread * spread);
                hair(surfacePoint(angle, w), direction, length, 1.1f, wind, arborRng, r * .0075f, color, it % 5 == 0, .015f);
            }
        }
        if (finned) {
            for (int strand = 0; strand <= 1; strand++) {
                List<P> wrap = new ArrayList<>();
                for (int j = 1; j <= stalkRings; j++) {
                    float t = (float) j / stalkRings;
                    float turn = t * 13.5f + strand * PI;
                    int i = bulbRings + j;
                    float reach = (radius.get(i) * 1.36f + r * .06f * ksin(PI * t)) * (1f - ease(.78f, 1f, t));
                    wrap.add(spine.get(i).plus(new P(kcos(turn), 0f, ksin(turn)).times(reach)));
                }
                final P cool = strand == 0 ? rgb(.13f, .73f, 1f) : rgb(.83f, .20f, .69f);
                final P fwarm = warm;
                tube(wrap, r * .034f, cool, 7, tubeOpts(VEIL, t -> mix(cool, fwarm, .24f + .18f * ksin(t * 11f)), t -> 1f - .92f * t));
            }
            for (int it = 0; it < 19; it++) {
                int i = bulbRings + 2 + arborRng.nextInt(stalkRings - 4);
                float angle = arborRng.nextFloat() * 2f * PI;
                P direction = new P(kcos(angle), -.35f, ksin(angle));
                P root = spine.get(i).plus(new P(direction.x, 0f, direction.z).times(radius.get(i)));
                hair(root, direction, r * (.17f + .41f * arborRng.nextFloat()), .71f, wind, arborRng, r * .0058f, it % 3 == 0 ? cyan : warm, false, .34f);
            }
        }
        if (arborModel == 7 || arborModel == 8) {
            int n = hairs(145);
            for (int it = 0; it < n; it++) {
                float a = arborRng.nextFloat() * 2f * PI;
                float h = .15f + .63f * arborRng.nextFloat();
                P direction = new P(kcos(a), .64f - h, ksin(a));
                P color = it % 3 == 0 ? rgb(.13f, .80f, 1f) : rgb(1f, .30f, .038f);
                hair(surfacePoint(a, h), direction, r * (.23f + 1.49f * kpow(arborRng.nextFloat(), 1.42f)), .87f, wind, arborRng, r * .0068f, color, it % 6 == 0, .20f);
            }
        }
        P tip = spine.get(spine.size() - 1);
        int fuzz = manyEye || hasCrookedEyestalk || finned ? 0 : hairs(24);
        for (int rep = 0; rep < fuzz; rep++) {
            float a = arborRng.nextFloat() * 2f * PI;
            hair(tip, new P(kcos(a) * .9f, -.5f, ksin(a) * .9f), r * (.9f + .6f * arborRng.nextFloat()), .5f, wind, arborRng, hairWidth,
                glowing(mix(cyan, rgb(.30f, .42f, 1f), arborRng.nextFloat() * .8f), 1.2f));
        }
    }
    static P interior(float angle, float w, float depth) {
        int ring = Math.max(0, Math.min(sBulbRings, (int) (w * sBulbRings)));
        return sSpine.get(ring).plus(bulbOffset(ring)).plus(new P(kcos(angle), 0f, ksin(angle)).times(sRadius.get(ring) * sculpt(ring, angle) * depth));
    }
    static float[] scaleAt(float a, float w, float r) {
        float e = .01f;
        float round = surfacePoint(a + e, w).minus(surfacePoint(a - e, w)).length() / (2f * e);
        float down = surfacePoint(a, Math.min(w + e, 1f)).minus(surfacePoint(a, Math.max(w - e, 0f))).length() / (2f * e);
        return new float[]{Math.max(round, .05f * r), Math.max(down, .05f * r)};
    }

    static void plumedAgent(Body b) {
        float r = b.radius * 1.5f;
        kotlin.random.Random rng = kotlin.random.RandomKt.Random(b.genome != null ? b.genome.arborSeed : b.seed);
        java.util.function.Function<float[], P> at = v -> b.position.plus(new P(v[0], v[1], v[2]).times(r));
        P mint = rgb(.31f, .83f, .62f), pink = rgb(1.06f, .65f, .79f), orange = rgb(1f, .39f, .014f);
        P head = at.apply(new float[]{.43f, .15f, .16f});
        Tail tail = neuronTail(b, 6);
        List<P> tailPoints = new ArrayList<>();
        if (tail.model == 6) { tailPoints.add(at.apply(new float[]{-.67f, -.54f, -.19f})); tailPoints.add(at.apply(new float[]{-.54f, -1.36f, -.04f})); tailPoints.add(at.apply(new float[]{-.34f, -2.16f, .18f})); }
        else for (float k : new float[]{.16f, .43f, .72f}) tailPoints.add(b.position.plus(tail.offset(r, k * TAIL_STUB)));
        List<P> knots = new ArrayList<>(java.util.Arrays.asList(at.apply(new float[]{1.37f, .24f, .44f}), head, at.apply(new float[]{-.25f, .06f, -.13f})));
        knots.addAll(tailPoints);
        if (tail.model != 6) knots.add(outgoingTissueOrigin(b));
        final List<P> curve = catmullRom(knots, 12);
        final int sides = 28;
        int[][] lumpSpec = {{8, 14}, {13, 23}, {19, 10}, {25, 16}, {32, 3}, {38, 17}, {44, 24}, {50, 10}, {57, 15}, {63, 2}, {68, 19}};
        int[][] lumps = new int[lumpSpec.length][2];
        for (int i = 0; i < lumpSpec.length; i++) {
            int scaled = Math.round(lumpSpec[i][0] * (curve.size() - 1) / 72f);
            lumps[i][0] = Math.max(1, Math.min(curve.size() - 2, scaled)); lumps[i][1] = lumpSpec[i][1];
        }
        final float[][] relief = new float[curve.size()][sides];
        for (int ring = 0; ring < curve.size(); ring++) for (int side = 0; side < sides; side++) {
            float best = Float.NEGATIVE_INFINITY;
            for (int[] lump : lumps) {
                float axial = (ring - lump[0]) / 2.25f;
                int gap = Math.abs(side - lump[1]);
                float radial = Math.min(gap, sides - gap) / 3.15f;
                best = Math.max(best, kexp(-(axial * axial + radial * radial)));
            }
            relief[ring][side] = best;
        }
        TO so = new TO();
        so.material = PLUMED_SKIN; so.follow = true;
        so.radialShape = (ring, angle) -> { int side = (int) Math.rint(angle * sides / (2f * PI)) % sides; return 1f + .59f * relief[ring][side] + .07f * ksin(3f * angle - ring * .36f); };
        so.radialTint = (ring, side) -> mix(mint, pink, ease(.08f, .91f, relief[ring][side]));
        so.profile = u -> .102f;
        List<List<S>> skin = tube(curve, r, mint, sides, so);
        P gaze = new P(.44f, .075f, .90f).unit();
        P lens = at.apply(new float[]{1.22f, .22f, .42f});
        float eyeRadius = r * .20f;
        eye(lens, gaze, eyeRadius, b.seed & -4, mint);
        sphere(lens.plus(gaze.times(eyeRadius * 1.255f)).plus(new P(0f, eyeRadius * .13f, 0f)), eyeRadius * .064f, rgb(.80f, .96f, 1f), 6, CATCHLIGHT);

        P sweep = new P(-1f, .31f, -.16f).unit();
        for (int it = 0; it < 166; it++) {
            P root = curve.get(2 + rng.nextInt(5)).plus(new P(0f, .071f + rng.nextFloat() * .025f, (rng.nextFloat() - .5f) * .095f).times(r));
            P direction = new P(-.65f - rng.nextFloat() * .82f, .42f + rng.nextFloat() * .56f, (rng.nextFloat() - .5f) * .69f);
            float length = r * (.72f + 1.64f * rng.nextFloat());
            P tint = mix(orange, rgb(1f, .15f, .019f), rng.nextFloat() * .60f);
            filament(root, direction, length, .53f, sweep, rng, r * .0085f, tint, it % 9 == 0, 0f, FIXED_HUE_HAIR);
        }
        P hotPink = rgb(1f, .022f, .48f), tealHair = rgb(.01f, .91f, .74f);
        for (int[] lump : lumps) {
            int ring = lump[0], side = lump[1];
            S sample = skin.get(ring).get(side);
            P forward = curve.get(ring + 1).minus(curve.get(ring - 1)).unit();
            for (int hair = -1; hair <= 1; hair++) {
                P middle = sample.p.plus(sample.n.times(.11f).plus(forward.times(hair * .06f)).times(r));
                P tip = middle.plus(sample.n.times(.11f).plus(forward.times(.07f + hair * .045f)).times(r));
                P tint = rng.nextBoolean() ? hotPink : tealHair;
                tube(java.util.Arrays.asList(sample.p, middle, tip), r * .0058f, tint, 3, tubeOpts(FIXED_HUE_HAIR, null, u -> 1f - u * .92f));
            }
        }
        float tubeRadius = r * .102f;
        if (hasPores(b.seed) && !sparse()) {
            kotlin.random.Random pores = kotlin.random.RandomKt.Random(b.seed ^ 0x70DE5);
            int ring0 = 16 + pores.nextInt(0, 40); int side0 = pores.nextInt(sides);
            final P centre = curve.get(ring0);
            final P axis = curve.get(ring0 + 1).minus(curve.get(ring0 - 1)).unit();
            final S first = skin.get(ring0).get(side0);
            P across = first.n.cross(axis).unit();
            boolean lean = lean();
            int rings = lean ? 1 : 2;
            float pitch = tubeRadius * (lean ? 1.15f : .85f);
            float half = pitch * .5f * .94f;
            P dish = mix(mint, pink, .4f).times(.95f);
            P lip = mix(mint, orange, .5f).times(.85f);
            for (int q = -rings; q <= rings; q++) for (int row = -rings; row <= rings; row++) {
                if (Math.abs(q + row) > rings) continue;
                P flat = first.p.plus(axis.times(pitch * row * .866f)).plus(across.times(pitch * (q + row * .5f)));
                P[] mu = onTube(flat, centre, axis, first.n, tubeRadius);
                P mid = mu[0], up = mu[1];
                List<P> cp = new ArrayList<>(), cn = new ArrayList<>();
                for (int k = 0; k < 6; k++) {
                    float t = PI / 6f + PI / 3f * k;
                    P[] pn = onTube(mid.plus(axis.times(ksin(t)).plus(across.times(kcos(t))).times(half)), centre, axis, first.n, tubeRadius);
                    cp.add(pn[0]); cn.add(pn[1]);
                }
                poreDish(lean, mid, up, half, dish, lip, cp, cn);
            }
        }
        if (hasHitchhikers(b.seed) && !lean()) {
            kotlin.random.Random riders = kotlin.random.RandomKt.Random(b.seed ^ 0x417C4);
            int from = curve.size() / 2;
            int count = 2 + riders.nextInt(0, b.cinematic ? 4 : 3);
            for (int rep = 0; rep < count; rep++) {
                int i = from + riders.nextInt(curve.size() - 4 - from);
                P along = curve.get(i + 1).minus(curve.get(i - 1)).unit();
                hitchhiker(riders, curve.get(i), along, tubeRadius, tubeRadius, 2.4f, 1.0f, .40f, .15f);
            }
        }
    }
    static P[] onTube(P q, P centre, P axis, P fallback, float tubeRadius) {
        P v = q.minus(centre);
        P radial = v.minus(axis.times(dot(v, axis))).unit();
        if (radial.isOrigin()) radial = fallback;
        return new P[]{centre.plus(axis.times(dot(v, axis))).plus(radial.times(tubeRadius)), radial};
    }

    static void agents() {
        int[] slots = {0, 1, 2, 3, 13, 14, 15, 21, 22};
        int cases = 9 * 8;
        for (int n = 0; n < cases; n++) {
            Body b = new Body();
            int slot = slots[n % 9];
            int k = (int) (next() >>> 40) - (1 << 23);
            b.seed = slot + 32 * k;
            b.position = pt(6f);
            b.radius = .15f + Math.abs(rnd(.9f));
            b.blurScale = 1f + Math.abs(rnd(1.5f));
            b.cinematic = n % 5 == 4;
            if (n % 3 == 1) {
                Genome g = new Genome();
                g.bodySeed = (int) next(); g.arborSeed = (int) next(); g.tailSeed = (int) next();
                g.pigment = (int) (next() >>> 62); g.accent = n % 2 == 0 ? -1 : (int) (next() >>> 62);
                b.genome = g;
            }
            detail = n / 9 % 3;
            reset();
            opticalAnchor = b.position; opticalMultiplier = b.blurScale;
            surfaceMaterial = MEMBRANE; // organism() sets it before agent()
            agent(b);
            Genome g = b.genome;
            System.out.println("G " + n + " " + detail + " " + b.seed + " " + (b.cinematic ? 1 : 0) + " " + (g == null ? 0 : 1) + " "
                + (g == null ? "0 0 0 0 0" : g.bodySeed + " " + g.arborSeed + " " + g.tailSeed + " " + g.pigment + " " + g.accent));
            System.out.println(line("I", b.position.x, b.position.y, b.position.z, b.radius, b.blurScale));
            report("agent", n, 1499);
        }
    }

    // ---- reports ----
    static void report(String name, int n) { report(name, n, 199); }
    static void report(String name, int n, int step) {
        System.out.println("X " + name + " " + n + " " + opaque.size() + " " + glass.size());
        for (List<float[]> list : java.util.Arrays.asList(opaque, glass)) {
            double[] sum = new double[16], abs = new double[16];
            for (float[] v : list) for (int k = 0; k < 16; k++) { sum[k] += v[k]; abs[k] += Math.abs((double) v[k]); }
            StringBuilder sb = new StringBuilder(list == opaque ? "SO" : "SG");
            for (int k = 0; k < 16; k++) sb.append(' ').append(sum[k]).append(' ').append(abs[k]);
            System.out.println(sb);
        }
        for (int i = 0; i < opaque.size(); i += step) System.out.println(line("V " + i, opaque.get(i)));
        for (int i = 0; i < glass.size(); i += step) System.out.println(line("W " + i, glass.get(i)));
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
            case "agents": agents(); break;
            default: throw new IllegalArgumentException("mode: prims, parts or agents");
        }
    }
}
