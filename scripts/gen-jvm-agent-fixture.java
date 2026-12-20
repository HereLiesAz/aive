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

    public static void main(String[] args) {
        String mode = args.length > 0 ? args[0] : "prims";
        switch (mode) {
            case "prims": prims(); break;
            default: throw new IllegalArgumentException("mode: prims");
        }
    }
}
