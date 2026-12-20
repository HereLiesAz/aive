// Regenerates the fixtures of the small creature builders in rust/crates/aive-core/tests/data: Kotlin's `SpatialMeshBuilder.tardigrade` and
// `queen`, `marker` and `sporeBead` and the primitives it draws with (`tube`, `sphere`, SpatialHiveMesh.kt) transcribed into Java with the same float operations (the
// double sin/cos rounded to float, as Kotlin's are), drawing `kotlin.random.Random(seed).nextFloat()` from the real Kotlin standard
// library. Run with the builder's name (the jar is any kotlin-stdlib 2.x):
//   java -cp kotlin-stdlib.jar scripts/gen-jvm-creature-fixtures.java tardigrade > rust/crates/aive-core/tests/data/jvm_tardigrade_fixture.txt
// (likewise `queen`, `marker`, `spore`; a spore's colour alternates released and blue, its radius is a tenth of the printed one)
// Lines: "<tag> <seed> <pos x y z bits> <radius bits> <blur bits> <flag> <keepEvery> <vertex count> <sampled count>", then one line
// "V <index> <16 float bits>" for every STRIDEth vertex (a builder with a translucent part, `queen`, prints the opaque vertices, then the
// translucent ones, after a header with both counts). Inputs come from SplitMix64, seed 3.
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public class gen_jvm_creature_fixtures {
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

    // The builder: opaque vertices, an optical anchor, a multiplier.
    static List<float[]> out = new ArrayList<>();
    static List<float[]> glassOut = new ArrayList<>();
    static boolean glass = false;
    static float[] anchor; static float multiplier;
    static void vertex(float[] p, float[] n, float[] c, float[] m) {
        (glass ? glassOut : out).add(new float[]{p[0], p[1], p[2], n[0], n[1], n[2], c[0], c[1], c[2], anchor[0], anchor[1], anchor[2], multiplier, m[0], m[1], m[2]});
    }
    // A sample is {p, n, tint-or-null}
    static void triangle(float[][] a, float[][] b, float[][] c, float[] color, float[] m) {
        vertex(a[0], a[1], a[2] != null ? a[2] : color, m); vertex(b[0], b[1], b[2] != null ? b[2] : color, m); vertex(c[0], c[1], c[2] != null ? c[2] : color, m);
    }
    static final float[] CLERK_GEL = {.19f, .27f, 0f};
    static final float[] EMBER_FUZZ = {.38f, 0f, 1.3f};
    static final float[] CORNEA = {.09f, .16f, 0f};
    static final float[] CATCHLIGHT = {.1f, 0f, 1.6f};
    static final float[] ORGANELLE = {.29f, .24f, 2.1f};
    static final float[] QUEEN_CORE = {.28f, .08f, 1.27f};
    static final float[] QUEEN_RAY = {.25f, .26f, .26f};
    static final float[] QUEEN_HALO = {.95f, 0f, 0f};
    static final float[] MEMBRANE = {.23f, .72f, 0f};
    static final float[] HAIR = {.38f, .22f, 0f};

    static int keepEvery;

    static void tube(List<float[]> points, float width, float[] color, int sidesIn, float[] material, Function<Float, Float> profile) {
        tube(points, width, color, sidesIn, material, null, profile);
    }

    static void tube(List<float[]> points, float width, float[] color, int sidesIn, float[] material, Function<Float, float[]> tintAt, Function<Float, Float> profile) {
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
            float[] center = add(q, new float[]{0f, 0f, 0f});
            float[][][] samples = new float[sides][][];
            for (int j = 0; j < sides; j++) {
                float angle = 2f * PI * j / sides;
                float[] n = add(mul(right, kcos(angle)), mul(up, ksin(angle)));
                float scale = 1f;
                samples[j] = new float[][]{add(center, mul(n, width * profile.apply((float) i / last) * scale)), n, tintAt != null ? tintAt.apply((float) i / last) : null};
            }
            rs.add(samples);
        }
        for (int i = 1; i < rs.size(); i++) for (int j = 0; j < sides; j++) {
            int k = (j + 1) % sides;
            float[][] a = rs.get(i - 1)[j], b = rs.get(i)[j], c = rs.get(i)[k], d = rs.get(i - 1)[k];
            triangle(a, b, c, color, material); triangle(a, c, d, color, material);
        }
    }

    /** `sphere` for a form that is not sculpted: plain when stretch is null, else stretched. */
    static void sphere(float[] center, float radius, float[] color, int detail, float[] material, float[] stretch) {
        float[][][][] rings = new float[detail + 1][detail * 2][][];
        for (int i = 0; i <= detail; i++) for (int j = 0; j < detail * 2; j++) {
            float phi = PI * i / detail, theta = PI * j / detail;
            float[] d = i == 0 ? new float[]{0f, 1f, 0f} : i == detail ? new float[]{0f, -1f, 0f} : new float[]{ksin(phi) * kcos(theta), kcos(phi), ksin(phi) * ksin(theta)};
            float[] pos = stretch != null ? p(d[0] * stretch[0], d[1] * stretch[1], d[2] * stretch[2]) : d;
            float[] normal = stretch != null ? unit(p(d[0] / stretch[0], d[1] / stretch[1], d[2] / stretch[2])) : d;
            float warm = 0f, grain = 1f;
            float[] tint = mul(add(mul(color, 1f - warm), mul(p(.97f, .29f, .105f), warm)), grain);
            rings[i][j] = new float[][]{add(center, mul(pos, radius)), normal, tint};
        }
        for (int i = 0; i < detail; i++) for (int j = 0; j < detail * 2; j++) {
            int k = (j + 1) % (detail * 2);
            float[][] a = rings[i][j], b = rings[i + 1][j], c = rings[i + 1][k], d = rings[i][k];
            triangle(a, b, c, color, material); triangle(a, c, d, color, material);
        }
    }

    static float ease(float a, float b, float x) { float t = Math.min(Math.max((x - a) / (b - a), 0f), 1f); return t * t * (3f - 2f * t); }

    static float[] direction(kotlin.random.Random rng) {
        float y = rng.nextFloat() * 2f - 1f;
        float angle = rng.nextFloat() * 2f * PI;
        float radial = (float) Math.sqrt((double) Math.max(1f - y * y, 0f));
        return p(kcos(angle) * radial, y, ksin(angle) * radial);
    }
    static float[] sideOf(float[] d) { return unit(cross(d, Math.abs(d[1]) > .9f ? p(1f, 0f, 0f) : p(0f, 1f, 0f))); }

    static void queen(float[] c, float r, int seed) {
        kotlin.random.Random rng = kotlin.random.RandomKt.Random(seed);
        float[] gold = p(1.16f, .48f, .018f);
        float[] hot = mul(gold, .65f), dim = mul(gold, .24f);
        float[] violet = p(.42f, .105f, .88f), orchid = p(.65f, .13f, .77f);
        sphere(c, r * .42f, p(1.08f, .58f, .12f), 14, QUEEN_CORE, null);
        int rays = 52;
        glass = true;
        sphere(c, r * 4.8f, gold, 20, QUEEN_HALO, null);
        for (int it = 0; it < 16; it++) {
            float[] d = direction(rng);
            float[] side = sideOf(d);
            List<float[]> path = new ArrayList<>();
            for (int k = 0; k <= 6; k++) { float t = k / 6f; path.add(add(add(c, mul(d, r * .2f + r * 1.0f * t)), mul(side, r * .25f * t * ksin(it + t * 3f)))); }
            tube(path, r * .105f, hot, 6, MEMBRANE, t -> mix(dim, hot, ease(0f, .8f, t)), t -> 1f - .85f * t);
        }
        for (int i = 0; i < rays; i++) {
            float[] d = direction(rng);
            float[] side = sideOf(d);
            float reach = r * (1.1f + 2.1f * rng.nextFloat() * rng.nextFloat() + (i % 9 == 0 ? 1.2f : 0f));
            float curl = (rng.nextFloat() - .5f) * 1.4f;
            float phase = rng.nextFloat() * 2f * PI;
            List<float[]> path = new ArrayList<>();
            for (int k = 0; k <= 12; k++) {
                float t = k / 12f;
                path.add(add(add(add(c, mul(d, r * .22f + reach * t)), mul(side, reach * curl * .3f * t * ksin(phase + t * 3f))), p(0f, -reach * .08f * t * t, 0f)));
            }
            float[] tail = i % 3 == 0 ? violet : orchid;
            tube(path, r * (.045f + .038f * rng.nextFloat()), hot, 5, QUEEN_RAY, t -> mix(mix(dim, hot, ease(.08f, .38f, t)), tail, ease(.34f, .92f, t)), t -> 1f - .85f * t);
        }
        glass = false;
        for (int n = 0; n < 46; n++) {
            float[] d = direction(rng);
            float reach = r * (.8f + 1.3f * rng.nextFloat());
            float[] bend = mul(direction(rng), reach * .25f);
            List<float[]> path = new ArrayList<>();
            for (int k = 0; k <= 7; k++) { float t = k / 7f; path.add(add(add(c, mul(d, r * .25f + reach * t)), mul(bend, t * t))); }
            float[] rootTint = mix(hot, dim, rng.nextFloat());
            tube(path, r * .012f, rootTint, 3, HAIR, t -> mix(rootTint, violet, ease(.40f, 1f, t)), t -> 1f - .85f * t);
        }
        for (int n = 0; n < 9; n++) {
            float[] d = direction(rng);
            sphere(add(c, mul(d, r * (.55f + .9f * rng.nextFloat()))), r * .06f, dim, 7, ORGANELLE, null);
        }
    }

    static void marker(float r) {
        float[] yellow = p(.94f, .83f, .16f);
        for (int axis = 0; axis < 3; axis++) {
            List<float[]> ring = new ArrayList<>();
            for (int i = 0; i < 33; i++) {
                float a = 2f * PI * i / 32f;
                ring.add(axis == 0 ? p(kcos(a) * r, ksin(a) * r, 0f) : axis == 1 ? p(kcos(a) * r, 0f, ksin(a) * r) : p(0f, kcos(a) * r, ksin(a) * r));
            }
            tube(ring, .022f, yellow, 5, ORGANELLE, t -> 1f);
        }
    }

    static void sporeBead(float[] position, float r, float[] color) {
        sphere(position, r, color, 9, ORGANELLE, null);
        glass = true;
        sphere(position, r * 2.4f, mul(color, .35f), 8, MEMBRANE, null);
        glass = false;
    }

    static void tardigrade(float[] c, float r, int seed, boolean collecting) {
        kotlin.random.Random rng = kotlin.random.RandomKt.Random(seed);
        float[] gel = p(.025f, .95f, .83f), face = p(.018f, 1.03f, .93f), paw = p(1.22f, .025f, .49f);
        float[] warmGlow = p(1.12f, .82f, .025f);
        java.util.function.Function<float[], float[]> at = v -> add(c, mul(v, r));
        float[] back = p(-.46f, .03f, 0f), neck = p(.79f, .23f, 0f), head = p(1.45f, .18f, 0f);
        float[] backShape = p(1.66f, 1.10f, 1.03f), neckShape = p(.87f, .89f, .87f), headShape = p(.67f, .60f, .62f);
        sphere(at.apply(back), r, gel, 22, CLERK_GEL, backShape);
        sphere(at.apply(neck), r, gel, 20, CLERK_GEL, neckShape);
        sphere(at.apply(head), r, face, 20, CLERK_GEL, headShape);
        sphere(at.apply(p(1.93f, .04f, 0f)), r, face, 16, CLERK_GEL, p(.34f, .29f, .40f));
        for (float side : new float[]{-1f, 1f}) {
            for (float x : new float[]{-1.34f, -.28f, .83f}) {
                float[] shoulder = at.apply(p(x, -.43f, side * .60f));
                float[] ankle = at.apply(p(x + .13f, -1.13f, side * .91f));
                List<float[]> leg = new ArrayList<>();
                for (int i = 0; i < 9; i++) {
                    float t = i / 8f;
                    leg.add(add(mix(shoulder, ankle, t), mul(p(-.13f, 0f, side * .10f), r * ksin(PI * t))));
                }
                tube(leg, r * .29f, paw, 12, CLERK_GEL, t -> 1f - .77f * t);
                for (int toe = -1; toe <= 1; toe++) {
                    float[] root = add(ankle, mul(p(toe * .047f, .015f, 0f), r));
                    float[] knuckle = add(root, mul(p(.035f + toe * .025f, -.083f, side * .055f), r));
                    float[] tip = add(knuckle, mul(p(.045f, -.020f, side * .032f), r));
                    List<float[]> toes = new ArrayList<>(); toes.add(root); toes.add(knuckle); toes.add(tip);
                    tube(toes, r * .023f, p(1.08f, .48f, .63f), 5, CLERK_GEL, t -> 1f - .91f * t);
                }
            }
            float[] eye = at.apply(p(1.78f, .38f, side * .50f));
            sphere(eye, r * .105f, p(.014f, .035f, .069f), 10, CORNEA, null);
            sphere(add(eye, mul(p(.04f, .045f, side * .078f), r)), r * .026f, p(.21f, .85f, 1f), 6, CATCHLIGHT, null);
        }
        sphere(at.apply(p(2.25f, .15f, 0f)), r * .135f, p(.23f, .055f, .15f), 10, CORNEA, p(.72f, .77f, 1.45f));
        float[][] shapes = {backShape, neckShape, headShape};
        float[][] centers = {back, neck, head};
        int[] counts = {1700, 490, 550};
        float[] coverage = {.889f, .94f, .98f};
        for (int s = 0; s < 3; s++) {
            for (int n = 0; n < counts[s]; n++) {
                float longitudinal = (rng.nextFloat() * 2f - 1f) * coverage[s];
                float angle = (rng.nextFloat() - .5f) * 2.65f;
                float ring = (float) Math.sqrt((double) (1f - longitudinal * longitudinal));
                float[] local = p(longitudinal, ring * kcos(angle), ring * ksin(angle));
                float[] root = add(c, mul(add(centers[s], p(local[0] * shapes[s][0], local[1] * shapes[s][1], local[2] * shapes[s][2])), r));
                float len = r * (.115f + .19f * rng.nextFloat());
                float[] tip = add(root, mul(p(-.22f, kcos(angle), ksin(angle)), len));
                List<float[]> hair = new ArrayList<>(); hair.add(root); hair.add(tip);
                tube(hair, r * .0085f, warmGlow, 3, EMBER_FUZZ, t -> 1f - .72f * t);
            }
        }
        if (collecting) for (int k = 0; k < 5; k++) {
            float[] spot = add(c, p(r * (.4f + .45f * k), r * (1.15f + .22f * (k % 2)), r * .22f * (k - 2)));
            sphere(spot, r * .2f, p(1.1f, .85f, .3f), 7, ORGANELLE, null);
        }
    }

    static void emit(String tag, int seed, float[] pos, float radius, float blur, int flag, int keep, int stride) {
        StringBuilder sb = new StringBuilder(tag + " " + seed);
        for (float v : pos) sb.append(' ').append(Float.floatToRawIntBits(v));
        sb.append(' ').append(Float.floatToRawIntBits(radius)).append(' ').append(Float.floatToRawIntBits(blur)).append(' ').append(flag).append(' ').append(keep);
        int sampled = 0; for (int i = 0; i < out.size(); i += stride) sampled++;
        sb.append(' ').append(out.size()).append(' ').append(sampled);
        System.out.println(sb);
        for (int i = 0; i < out.size(); i += stride) {
            StringBuilder v = new StringBuilder("V " + i);
            for (float f : out.get(i)) v.append(' ').append(Float.floatToRawIntBits(f));
            System.out.println(v);
        }
    }

    static void emitLayered(String tag, int seed, float[] pos, float radius, float blur, int keep, int stride) {
        StringBuilder sb = new StringBuilder(tag + " " + seed);
        for (float v : pos) sb.append(' ').append(Float.floatToRawIntBits(v));
        sb.append(' ').append(Float.floatToRawIntBits(radius)).append(' ').append(Float.floatToRawIntBits(blur)).append(' ').append(keep);
        int a = 0; for (int i = 0; i < out.size(); i += stride) a++;
        int g = 0; for (int i = 0; i < glassOut.size(); i += stride) g++;
        sb.append(' ').append(out.size()).append(' ').append(glassOut.size()).append(' ').append(a).append(' ').append(g);
        System.out.println(sb);
        for (List<float[]> layer : List.of(out, glassOut)) for (int i = 0; i < layer.size(); i += stride) {
            StringBuilder v = new StringBuilder("V " + i);
            for (float f : layer.get(i)) v.append(' ').append(Float.floatToRawIntBits(f));
            System.out.println(v);
        }
    }

    public static void main(String[] args) {
        int[] keeps = {1, 2, 3, 1, 2, 3};
        for (int n = 0; n < 6; n++) {
            int seed = (int) next();
            float[] pos = {rnd(30f), rnd(4f), rnd(30f)};
            float radius = .2f + Math.abs(rnd(1f));
            float blur = n == 5 ? Float.NaN : 1f + Math.abs(rnd(2f));
            out.clear(); glassOut.clear(); glass = false; anchor = pos; keepEvery = keeps[n];
            multiplier = Float.isFinite(blur) ? Math.min(Math.max(blur, 0f), 4f) : 1f;
            if (args[0].equals("tardigrade")) {
                boolean collecting = n % 2 == 1;
                tardigrade(pos, radius, seed, collecting);
                emit("T", seed, pos, radius, blur, collecting ? 1 : 0, keeps[n], 211);
            } else if (args[0].equals("marker")) {
                marker(radius);
                emit("M", seed, pos, radius, blur, 0, keeps[n], 17);
            } else if (args[0].equals("spore")) {
                sporeBead(pos, radius * .1f, n % 2 == 0 ? p(1.1f, .8f, .3f) : p(.3f, .55f, 1.3f));
                emitLayered("S", seed, pos, radius, blur, keeps[n], 7);
            } else if (args[0].equals("queen")) {
                queen(pos, radius, seed);
                emitLayered("Q", seed, pos, radius, blur, keeps[n], 53);
            }
        }
    }
}
