// Regenerates rust/crates/aive-core/tests/data/jvm_antagonist_fixture.txt: Kotlin's `SpatialMeshBuilder.antagonist`, `tube` and the plain
// `sphere` (SpatialHiveMesh.kt) transcribed into Java with the same float operations (the double sin/cos rounded to float, as Kotlin's
// are), drawing `kotlin.random.Random(seed).nextFloat()` from the real Kotlin standard library. Run (the jar is any kotlin-stdlib 2.x):
//   java -cp kotlin-stdlib.jar scripts/gen-jvm-antagonist-fixture.java > rust/crates/aive-core/tests/data/jvm_antagonist_fixture.txt
// Lines: "A <seed> <pos x y z bits> <radius bits> <blur bits> <keepEvery> <vertex count> <sampled count>", then one line "V <index> <16 float bits>"
// for every 61st vertex. Inputs come from SplitMix64, seed 3.
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public class gen_jvm_antagonist_fixture {
    static long state = 3;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static final float PI = (float) Math.PI;
    static float ksin(float x) { return (float) Math.sin((double) x); }
    static float kcos(float x) { return (float) Math.cos((double) x); }
    static float length(float[] a) { return (float) Math.sqrt((double) (a[0] * a[0] + a[1] * a[1] + a[2] * a[2])); }
    static float[] unit(float[] a) { float l = length(a); if (l > 0.00001f) { float s = 1f / l; return new float[]{a[0] * s, a[1] * s, a[2] * s}; } return new float[]{0f, 0f, 0f}; }
    static float[] cross(float[] a, float[] b) { return new float[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]}; }
    static float[] sub(float[] a, float[] b) { return new float[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    static float[] add(float[] a, float[] b) { return new float[]{a[0] + b[0], a[1] + b[1], a[2] + b[2]}; }
    static float[] mul(float[] a, float s) { return new float[]{a[0] * s, a[1] * s, a[2] * s}; }
    static float dot(float[] a, float[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
    static boolean origin(float[] a) { return a[0] == 0f && a[1] == 0f && a[2] == 0f; }
    static boolean finite(float[] a) { return Float.isFinite(a[0]) && Float.isFinite(a[1]) && Float.isFinite(a[2]); }
    static float ease(float a, float b, float x) { float t = Math.min(Math.max((x - a) / (b - a), 0f), 1f); return t * t * (3f - 2f * t); }

    // The builder: opaque vertices, an optical anchor, a multiplier.
    static List<float[]> out = new ArrayList<>();
    static float[] anchor; static float multiplier;
    static void vertex(float[] p, float[] n, float[] c, float[] m) {
        out.add(new float[]{p[0], p[1], p[2], n[0], n[1], n[2], c[0], c[1], c[2], anchor[0], anchor[1], anchor[2], multiplier, m[0], m[1], m[2]});
    }
    static void triangle(float[][] a, float[][] b, float[][] c, float[] color, float[] m) {
        // A sample is {p, n, tint-or-null}
        vertex(a[0], a[1], a[2] != null ? a[2] : color, m); vertex(b[0], b[1], b[2] != null ? b[2] : color, m); vertex(c[0], c[1], c[2] != null ? c[2] : color, m);
    }
    static final float[] SLICK = {.14f, .04f, 0f};
    static final float[] ENAMEL = {.3f, .1f, 0f};

    static void tube(List<float[]> points, float width, float[] color, int sidesIn, float[] material, int keepEvery, Function<Float, Float> profile) {
        if (width <= 0f || !Float.isFinite(width)) return;
        boolean thin = keepEvery > 1;
        int sides = (thin && sidesIn > 6) ? Math.max(5, sidesIn / 2) : sidesIn;
        List<float[]> path = new ArrayList<>();
        List<float[]> source = new ArrayList<>();
        if (thin && points.size() > 8) { for (int i = 0; i < points.size(); i++) if (i % keepEvery == 0 || i == points.size() - 1) source.add(points.get(i)); } else source = points;
        for (float[] p : source) if (finite(p) && (path.isEmpty() || length(sub(p, path.get(path.size() - 1))) > .00001f)) path.add(p);
        if (path.size() < 2) return;
        float[] right = {0f, 0f, 0f};
        int last = path.size() - 1;
        for (int i = 0; i < path.size(); i++) {
            float[] p = path.get(i);
            float[] incoming = i > 0 ? unit(sub(p, path.get(i - 1))) : new float[]{0f, 0f, 0f};
            float[] outgoing = i < last ? unit(sub(path.get(i + 1), p)) : new float[]{0f, 0f, 0f};
            float[] t = unit(add(incoming, outgoing));
            float[] tangent = origin(t) ? outgoing : t;
            float[] projected = unit(sub(right, mul(tangent, dot(right, tangent))));
            right = !origin(projected) ? projected : unit(cross(tangent, Math.abs(tangent[1]) > .9f ? new float[]{1f, 0f, 0f} : new float[]{0f, 1f, 0f}));
            float[] up = cross(right, tangent);
            float[] center = add(p, new float[]{0f, 0f, 0f});
            float[][][] samples = new float[sides][][];
            for (int j = 0; j < sides; j++) {
                float angle = 2f * PI * j / sides;
                float[] n = add(mul(right, kcos(angle)), mul(up, ksin(angle)));
                float scale = 1f;
                samples[j] = new float[][]{add(center, mul(n, width * profile.apply((float) i / last) * scale)), n, null};
            }
            ringsHolder.add(samples);
        }
        List<float[][][]> rs = new ArrayList<>(ringsHolder); ringsHolder.clear();
        for (int i = 1; i < rs.size(); i++) for (int j = 0; j < sides; j++) {
            int k = (j + 1) % sides;
            float[][] a = rs.get(i - 1)[j], b = rs.get(i)[j], c = rs.get(i)[k], d = rs.get(i - 1)[k];
            triangle(a, b, c, color, material); triangle(a, c, d, color, material);
        }
    }
    static List<float[][][]> ringsHolder = new ArrayList<>();

    static void sphere(float[] center, float radius, float[] color, int detail, float[] material) {
        float[][][][] rings = new float[detail + 1][detail * 2][][];
        for (int i = 0; i <= detail; i++) for (int j = 0; j < detail * 2; j++) {
            float phi = PI * i / detail, theta = PI * j / detail;
            float[] d = i == 0 ? new float[]{0f, 1f, 0f} : i == detail ? new float[]{0f, -1f, 0f} : new float[]{ksin(phi) * kcos(theta), kcos(phi), ksin(phi) * ksin(theta)};
            float warm = 0f, grain = 1f;
            float[] tint = mul(add(mul(color, 1f - warm), mul(new float[]{.97f, .29f, .105f}, warm)), grain);
            rings[i][j] = new float[][]{add(center, mul(d, radius)), d, tint};
        }
        for (int i = 0; i < detail; i++) for (int j = 0; j < detail * 2; j++) {
            int k = (j + 1) % (detail * 2);
            float[][] a = rings[i][j], b = rings[i + 1][j], c = rings[i + 1][k], d = rings[i][k];
            triangle(a, b, c, color, material); triangle(a, c, d, color, material);
        }
    }

    static void antagonist(float[] position, float radius, int seed, int keepEvery) {
        kotlin.random.Random rng = kotlin.random.RandomKt.Random(seed);
        float length = radius * 8f;
        float phase = rng.nextFloat() * 2f * PI;
        List<float[]> spine = new ArrayList<>();
        for (int i = 0; i < 321; i++) {
            float u = i / 320f;
            spine.add(add(position, new float[]{length * (u - .5f), radius * .85f * ksin(u * 2f * PI * 1.3f + phase), radius * .55f * kcos(u * 2f * PI * 1.3f + phase)}));
        }
        float[] black = {.045f, .045f, .055f};
        float segments = 40f;
        float bodyRadius = radius * .56f;
        tube(spine, bodyRadius, black, 16, SLICK, keepEvery, u -> {
            float taper = .24f + .76f * ease(0f, .35f, u);
            float ridge = .84f + .16f * kcos(u * segments * 2f * PI);
            return taper * ridge;
        });
        float[] head = spine.get(spine.size() - 1);
        float[] forward = unit(sub(head, spine.get(spine.size() - 2)));
        float[] side = unit(cross(forward, Math.abs(forward[1]) > .9f ? new float[]{1f, 0f, 0f} : new float[]{0f, 1f, 0f}));
        float[] up = cross(forward, side);
        for (int ring = 0; ring < 3; ring++) {
            float thickness = radius * (.07f - .012f * ring);
            float rr = bodyRadius * (1f - .18f * ring) - thickness;
            float[] centre = sub(head, mul(forward, radius * .12f * ring));
            List<float[]> loop = new ArrayList<>();
            for (int j = 0; j < 25; j++) {
                float angle = 2f * PI * j / 24f;
                loop.add(add(add(centre, mul(side, rr * kcos(angle))), mul(up, rr * ksin(angle))));
            }
            tube(loop, thickness, black, 7, SLICK, keepEvery, u -> 1f);
        }
        sphere(sub(head, mul(forward, radius * .4f)), bodyRadius * .62f, new float[]{0f, 0f, 0f}, 12, SLICK);
        float[] enamel = {1.7f, 1.5f, 1.3f};
        int[] teethOf = {18, 13, 9}; float[] reachOf = {1f, .70f, .45f};
        for (int rank = 0; rank < 3; rank++) {
            int teeth = teethOf[rank]; float reach = reachOf[rank];
            for (int tooth = 0; tooth < teeth; tooth++) {
                float angle = 2f * PI * (tooth + .5f * rank) / teeth;
                float toothWidth = radius * .046f * (.7f + .3f * reach);
                float ringRadius = bodyRadius * (1f - .22f * rank) - toothWidth;
                float[] root = add(add(sub(head, mul(forward, radius * .135f * rank)), mul(side, ringRadius * kcos(angle))), mul(up, ringRadius * ksin(angle)));
                float[] inward = add(mul(side, -kcos(angle)), mul(up, -ksin(angle)));
                List<float[]> fang = new ArrayList<>();
                for (int j = 0; j <= 8; j++) {
                    float t = j / 8f;
                    fang.add(add(root, mul(add(mul(forward, .61f * t), mul(inward, .32f * t * t)), radius * reach)));
                }
                tube(fang, toothWidth, enamel, 6, ENAMEL, keepEvery, u -> 1f - u * .96f);
            }
        }
    }
    static float rnd(float span) { return (float) (((next() >>> 11) / (double) (1L << 53) - .5) * span); }
    public static void main(String[] args) {
        int[] keeps = {1, 2, 3, 1, 2, 3};
        for (int n = 0; n < 6; n++) {
            int seed = (int) next();
            float[] pos = {rnd(30f), rnd(4f), rnd(30f)};
            float radius = .2f + Math.abs(rnd(1f));
            float blur = n == 5 ? Float.NaN : 1f + Math.abs(rnd(2f));
            out.clear(); anchor = pos;
            multiplier = Float.isFinite(blur) ? Math.min(Math.max(blur, 0f), 4f) : 1f;
            antagonist(pos, radius, seed, keeps[n]);
            StringBuilder sb = new StringBuilder("A " + seed);
            for (float v : pos) sb.append(' ').append(Float.floatToRawIntBits(v));
            sb.append(' ').append(Float.floatToRawIntBits(radius)).append(' ').append(Float.floatToRawIntBits(blur)).append(' ').append(keeps[n]);
            int sampled = 0; for (int i = 0; i < out.size(); i += 61) sampled++;
            sb.append(' ').append(out.size()).append(' ').append(sampled);
            System.out.println(sb);
            for (int i = 0; i < out.size(); i += 61) {
                StringBuilder v = new StringBuilder("V " + i);
                for (float f : out.get(i)) v.append(' ').append(Float.floatToRawIntBits(f));
                System.out.println(v);
            }
        }
    }
}
