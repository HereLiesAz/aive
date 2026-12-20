// Regenerates rust/crates/aive-core/tests/data/jvm_hypha_fixture.txt: Kotlin's `spatialHyphaPoints` (SpatialHiveGeometry.kt) transcribed
// into Java with the same float operations, drawing `kotlin.random.Random(seed).nextFloat()` from the real Kotlin standard library, so a Rust
// test can compare `aive_core::mesh::hypha` with it. Run (the jar is any kotlin-stdlib 2.x):
//   java -cp kotlin-stdlib.jar scripts/gen-jvm-hypha-fixture.java > rust/crates/aive-core/tests/data/jvm_hypha_fixture.txt
// Lines: "H <seed> <from x y z f32 bits> <to x y z bits> <count> <count * 3 point bits>". Inputs come from SplitMix64, seed 2.
public class gen_jvm_hypha_fixture {
    static long state = 2;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static float ksin(float x) { return (float) Math.sin((double) x); }
    static float kcos(float x) { return (float) Math.cos((double) x); }
    static float length(float[] a) { return (float) Math.sqrt((double) (a[0] * a[0] + a[1] * a[1] + a[2] * a[2])); }
    static float[] unit(float[] a) { float l = length(a); if (l > 0.00001f) { float s = 1f / l; return new float[]{a[0] * s, a[1] * s, a[2] * s}; } return new float[]{0f, 0f, 0f}; }
    static float[] cross(float[] a, float[] b) { return new float[]{a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]}; }
    static float[] sub(float[] a, float[] b) { return new float[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]}; }
    static float[] add(float[] a, float[] b) { return new float[]{a[0] + b[0], a[1] + b[1], a[2] + b[2]}; }
    static float[] mul(float[] a, float s) { return new float[]{a[0] * s, a[1] * s, a[2] * s}; }
    static boolean origin(float[] a) { return a[0] == 0f && a[1] == 0f && a[2] == 0f; }

    static float[][] hypha(int seed, float[] from, float[] to) {
        float[] direction = unit(sub(to, from));
        if (origin(direction)) return new float[][]{from, to};
        float[] reference = Math.abs(direction[1]) < .8f ? new float[]{0f, 1f, 0f} : new float[]{1f, 0f, 0f};
        float[] a = unit(cross(direction, reference));
        float[] b = unit(cross(direction, a));
        float pi = (float) Math.PI;
        float phase = kotlin.random.RandomKt.Random(seed).nextFloat() * 2f * pi;
        float amplitude = Math.min(.55f, length(sub(to, from)) * .17f);
        float[][] out = new float[13][];
        for (int i = 0; i <= 12; i++) {
            if (i == 0) out[i] = from;
            else if (i == 12) out[i] = to;
            else {
                float t = i / 12f;
                float envelope = ksin(pi * t) * amplitude;
                out[i] = add(add(add(from, mul(sub(to, from), t)), mul(a, ksin(phase + t * 5f) * envelope)), mul(b, kcos(phase + t * 7f) * envelope * .55f));
            }
        }
        return out;
    }
    static float rnd(float span) { return (float) (((next() >>> 11) / (double) (1L << 53) - .5) * span); }
    public static void main(String[] args) {
        for (int n = 0; n < 400; n++) {
            int seed = (int) next();
            float[] from = {rnd(40f), rnd(4f), rnd(40f)};
            float[] to = n % 50 == 49 ? from.clone() : n % 25 == 24 ? new float[]{from[0], from[1] + rnd(10f), from[2]} : new float[]{rnd(40f), rnd(4f), rnd(40f)};
            float[][] pts = hypha(seed, from, to);
            StringBuilder sb = new StringBuilder("H " + seed);
            for (float v : from) sb.append(' ').append(Float.floatToRawIntBits(v));
            for (float v : to) sb.append(' ').append(Float.floatToRawIntBits(v));
            sb.append(' ').append(pts.length);
            for (float[] p : pts) for (float v : p) sb.append(' ').append(Float.floatToRawIntBits(v));
            System.out.println(sb);
        }
    }
}
