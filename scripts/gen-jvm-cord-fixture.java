// Regenerates rust/crates/aive-core/tests/data/jvm_cords_fixture.txt: Kotlin's `SpatialMeshBuilder.cord` for every kind but `Memory` (`axon`,
// the dashed conditional tethers, `Attacked`, `Burrowed` and the plain neurite with its strands), `cordTint`, `spatialNeuriteProfile` and
// `tube` (SpatialHiveMesh.kt, SpatialOrganismMorphology.kt) transcribed into Java with the same float operations (the double sin/cos/exp/pow
// rounded to float, as Kotlin's are). Run:
//   java scripts/gen-jvm-cord-fixture.java > rust/crates/aive-core/tests/data/jvm_cords_fixture.txt
// Lines: "K <case> <keepEvery> <cord count> <vertex count> <sampled count>", then one line for each cord
// "C <kind> <startsAtTail> <blur bits> <width bits> <point count> <3 * count point bits>", then one "V <index> <16 float bits>" for every 37th
// vertex. A cord's anchor is its own vertex (the builder's `opticalAnchor = null`). Inputs come from SplitMix64, seed 3.
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public class gen_jvm_cord_fixture {
    static long state = 3;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static float rnd(float span) { return (float) (((next() >>> 11) / (double) (1L << 53) - .5) * span); }

    static final float PI = (float) Math.PI;
    static float ksin(float x) { return (float) Math.sin((double) x); }
    static float kcos(float x) { return (float) Math.cos((double) x); }
    static float length(float[] a) { return (float) Math.sqrt((double) (a[0] * a[0] + a[1] * a[1] + a[2] * a[2])); }
    static float[] unit(float[] a) { float l = length(a); if (l > 0.00001f) { float s = 1f / l; return new float[]{a[0] * s, a[1] * s, a[2] * s}; } return new float[]{0f, 0f, 0f}; }
    static float[] cross(float[] a, float[] b) { return new float[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]}; }
    static float[] sub(float[] a, float[] b) { return new float[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    static float[] add(float[] a, float[] b) { return new float[]{a[0] + b[0], a[1] + b[1], a[2] + b[2]}; }
    static float[] mul(float[] a, float s) { return new float[]{a[0] * s, a[1] * s, a[2] * s}; }
    static float[] p(float x, float y, float z) { return new float[]{x, y, z}; }
    static float dot(float[] a, float[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    static boolean origin(float[] a) { return a[0] == 0f && a[1] == 0f && a[2] == 0f; }
    static boolean finite(float[] a) { return Float.isFinite(a[0]) && Float.isFinite(a[1]) && Float.isFinite(a[2]); }
    static float[] mix(float[] a, float[] b, float t) { return add(a, mul(sub(b, a), Math.min(Math.max(t, 0f), 1f))); }

    static List<float[]> out = new ArrayList<>();
    static float multiplier;
    static int keepEvery;
    static void vertex(float[] p, float[] n, float[] c, float[] m) {
        out.add(new float[]{p[0], p[1], p[2], n[0], n[1], n[2], c[0], c[1], c[2], p[0], p[1], p[2], multiplier, m[0], m[1], m[2]});
    }
    static void triangle(float[][] a, float[][] b, float[][] c, float[] color, float[] m) {
        vertex(a[0], a[1], a[2] != null ? a[2] : color, m); vertex(b[0], b[1], b[2] != null ? b[2] : color, m); vertex(c[0], c[1], c[2] != null ? c[2] : color, m);
    }
    static final float[] SOLID = {.58f, 0f, 0f};
    static final float[] MEMBRANE = {.23f, .72f, 0f};
    static final float[] TISSUE = {.27f, .58f, 0f};
    static final float[] TRANSFER = {.28f, .28f, .85f};
    static float ease(float a, float b, float x) { float t = Math.min(Math.max((x - a) / (b - a), 0f), 1f); return t * t * (3f - 2f * t); }
    static float kpow(float x, float y) { return (float) Math.pow((double) x, (double) y); }
    static float kexp(float x) { return (float) Math.exp((double) x); }

    static float neurite(float fraction, float phase) {
        float t = Math.min(Math.max(fraction, 0f), 1f);
        float a = .14f + .045f * ksin(phase);
        float b = .16f + .055f * kcos(phase + 1.3f);
        float left = kexp(-kpow(t / a, 1.7f));
        float right = kexp(-kpow((1f - t) / b, 1.7f));
        float neck = .19f + .10f * (.5f + .5f * ksin(phase * 1.7f));
        return (neck + (1f - neck) * Math.max(left, right)) * (1f + .18f * ksin(PI * t) * ksin(phase + t * 11f));
    }

    static void tube(List<float[]> points, float width, float[] color, int sidesIn, float[] mat, Function<Float, float[]> tintAt, Function<Float, Float> profile) {
        if (width <= 0f || !Float.isFinite(width)) return;
        boolean thin = keepEvery > 1;
        int sides = (thin && sidesIn > 6) ? Math.max(5, sidesIn / 2) : sidesIn;
        List<float[]> path = new ArrayList<>();
        List<float[]> source = new ArrayList<>();
        if (thin && points.size() > 8) { for (int i = 0; i < points.size(); i++) if (i % keepEvery == 0 || i == points.size() - 1) source.add(points.get(i)); } else source = points;
        for (float[] q : source) if (finite(q) && (path.isEmpty() || length(sub(q, path.get(path.size() - 1))) > .00001f)) path.add(q);
        if (path.size() < 2) return;
        float[] right = {0f, 0f, 0f};
        int last = path.size() - 1;
        List<float[][][]> rs = new ArrayList<>();
        for (int i = 0; i < path.size(); i++) {
            float[] q = path.get(i);
            float[] incoming = i > 0 ? unit(sub(q, path.get(i - 1))) : new float[]{0f, 0f, 0f};
            float[] outgoing = i < last ? unit(sub(path.get(i + 1), q)) : new float[]{0f, 0f, 0f};
            float[] t = unit(add(incoming, outgoing));
            float[] tangent = origin(t) ? outgoing : t;
            float[] projected = unit(sub(right, mul(tangent, dot(right, tangent))));
            right = !origin(projected) ? projected : unit(cross(tangent, Math.abs(tangent[1]) > .9f ? new float[]{1f, 0f, 0f} : new float[]{0f, 1f, 0f}));
            float[] up = cross(right, tangent);
            float[][][] samples = new float[sides][][];
            for (int j = 0; j < sides; j++) {
                float angle = 2f * PI * j / sides;
                float[] n = add(mul(right, kcos(angle)), mul(up, ksin(angle)));
                samples[j] = new float[][]{add(q, mul(n, width * profile.apply((float) i / last))), n, tintAt != null ? tintAt.apply((float) i / last) : null};
            }
            rs.add(samples);
        }
        for (int i = 1; i < rs.size(); i++) for (int j = 0; j < sides; j++) {
            int k = (j + 1) % sides;
            float[][] a = rs.get(i - 1)[j], b = rs.get(i)[j], c = rs.get(i)[k], d = rs.get(i - 1)[k];
            triangle(a, b, c, color, mat); triangle(a, c, d, color, mat);
        }
    }

    static final String[] KINDS = {"Neural", "Exploratory", "Reticulate", "Cord", "Dependency", "Transfer", "ConditionalFailure", "ConditionalAny", "Attacked", "Burrowed", "Unknown"};

    static float[] tint(String kind) {
        switch (kind) {
            case "Neural": return p(.15f, .54f, .62f);
            case "Exploratory": return p(.2f, .48f, .37f);
            case "Reticulate": return p(.32f, .3f, .62f);
            case "Cord": return p(.7f, .27f, .16f);
            case "Dependency": return p(.18f, .36f, .5f);
            case "Transfer": return p(1f, .55f, .18f);
            case "ConditionalFailure": return p(.82f, .25f, .25f);
            case "ConditionalAny": return p(.95f, .8f, .25f);
            case "Attacked": return p(.62f, .1f, .1f);
            case "Burrowed": return p(.3f, .03f, .09f);
            default: return p(.15f, .5f, .46f);
        }
    }

    static void cord(List<float[]> pts, float width, String kind, float blur, boolean startsAtTail) {
        multiplier = Float.isFinite(blur) ? Math.min(Math.max(blur, 0f), 4f) : 1f;
        float[] surface;
        switch (kind) {
            case "Transfer": surface = TRANSFER; break;
            case "Dependency": surface = SOLID; break;
            case "Attacked": case "Burrowed": surface = MEMBRANE; break;
            default: surface = TISSUE;
        }
        final float phase = pts.isEmpty() ? 0f : pts.get(0)[0] * 2f + pts.get(0)[2] * 3f;
        float[] color = tint(kind);
        if (kind.equals("Dependency") || kind.equals("Transfer")) {
            float[] teal = p(.12f, .55f, .54f), warm = p(.78f, .30f, .14f);
            boolean transfer = kind.equals("Transfer");
            tube(pts, width, color, 12, transfer ? TRANSFER : MEMBRANE, u -> {
                if (transfer) return mix(warm, p(1f, .55f, .18f), u);
                if (startsAtTail) return mix(warm, teal, ksin(PI * u));
                return mix(teal, warm, ease(.35f, 1f, u));
            }, u -> {
                float s = ksin(PI * u); if (s < 0f) s = 0f;
                float ends = 1f - kpow(s, .5f);
                float flare = startsAtTail ? ease(.45f, 1f, u) : 1f;
                return .42f + 2.6f * ends * ends * flare + .08f * ksin(u * 9f + phase);
            });
            return;
        }
        if (kind.equals("ConditionalFailure") || kind.equals("ConditionalAny")) {
            for (int i = 0; i < pts.size() - 1; i += 2) tube(List.of(pts.get(i), pts.get(i + 1)), width * 1.15f, color, 6, surface, null, u -> 1f);
            return;
        }
        if (kind.equals("Attacked")) { tube(pts, width * 2.4f, color, 10, surface, null, u -> 1f + .35f * ksin(PI * u * 5f) * ksin(PI * u)); return; }
        if (kind.equals("Burrowed")) { tube(pts, width * 2.6f, color, 12, surface, null, u -> 1f + 1.1f * ksin(PI * u) * ksin(PI * u)); return; }
        tube(pts, width * 2.1f, color, 9, surface, null, u -> neurite(u, phase));
        if (pts.size() < 3) return;
        for (int strand = 0; strand <= 1; strand++) {
            List<float[]> path = new ArrayList<>();
            for (int i = 0; i < pts.size(); i++) {
                float[] q = pts.get(i);
                float t = (float) i / (pts.size() - 1);
                float envelope = ksin(PI * t) * width * .65f;
                path.add(add(q, mul(p(kcos(t * 19f + phase + strand * PI), ksin(t * 19f + phase + strand * PI), 0f), envelope)));
            }
            tube(path, width * .18f, strand == 0 ? p(.72f, .22f, .09f) : p(.22f, .36f, .88f), 5, surface, null, u -> neurite(u, phase));
        }
    }

    static long irnd(long bound) { return (next() >>> 1) % bound; }

    public static void main(String[] args) {
        for (int n = 0; n < 60; n++) {
            keepEvery = n % 3 + 1;
            out.clear();
            int count = 1 + (int) irnd(6);
            List<String> lines = new ArrayList<>();
            for (int c = 0; c < count; c++) {
                String kind = KINDS[(int) irnd(KINDS.length)];
                int np = irnd(4) == 0 ? 1 + (int) irnd(3) : 2 + (int) irnd(24);
                List<float[]> pts = new ArrayList<>();
                float[] at = p(rnd(20f), rnd(3f), rnd(20f));
                for (int i = 0; i < np; i++) { pts.add(at); at = add(at, p(rnd(2f), rnd(1f), rnd(2f))); }
                if (n == 59 && c == 0 && pts.size() > 2) pts.set(1, p(Float.NaN, 0f, 0f));
                float width = n == 58 && c == 0 ? 0f : .01f + Math.abs(rnd(.08f));
                float blur = n % 20 == 17 ? Float.NaN : 1f + Math.abs(rnd(2f));
                boolean tail = irnd(2) == 0;
                StringBuilder sb = new StringBuilder("C " + kind + " " + (tail ? 1 : 0) + " " + Float.floatToRawIntBits(blur) + " " + Float.floatToRawIntBits(width) + " " + pts.size());
                for (float[] q : pts) for (float v : q) sb.append(' ').append(Float.floatToRawIntBits(v));
                lines.add(sb.toString());
                cord(pts, width, kind, blur, tail);
            }
            int stride = 37, sampled = 0;
            for (int i = 0; i < out.size(); i += stride) sampled++;
            System.out.println("K " + n + " " + keepEvery + " " + count + " " + out.size() + " " + sampled);
            for (String l : lines) System.out.println(l);
            for (int i = 0; i < out.size(); i += stride) {
                StringBuilder v = new StringBuilder("V " + i);
                for (float f : out.get(i)) v.append(' ').append(Float.floatToRawIntBits(f));
                System.out.println(v);
            }
        }
    }
}
