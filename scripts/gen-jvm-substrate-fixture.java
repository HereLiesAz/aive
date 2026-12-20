// Regenerates rust/crates/aive-core/tests/data/jvm_substrate_fixture.txt: Kotlin's `substrateLayout` and `substrateNoise` (SpatialSubstrate.kt)
// transcribed into Java with the same float operations, so a Rust test can compare `aive_core::mesh::substrate` with it. Run:
//   java scripts/gen-jvm-substrate-fixture.java > rust/crates/aive-core/tests/data/jvm_substrate_fixture.txt
// Lines: "L <launchSeed> <exclusion count> <count * 3 f32 bits> <cell count>" then one "C <id> <x y z bits> <size bits>" per cell.
// Inputs come from SplitMix64, seed 3. The seeds include 0 (no salt), seeds with the high bits set (masked to 16), and negatives.
public class gen_jvm_substrate_fixture {
    static long state = 3;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static float ksin(float x) { return (float) Math.sin((double) x); }
    static float kcos(float x) { return (float) Math.cos((double) x); }
    static float ksqrt(float x) { return (float) Math.sqrt((double) x); }
    static float kpow(float x, float y) { return (float) Math.pow((double) x, (double) y); }
    static float noise(int seed) {
        double x = Math.sin((double) seed * 999.0) * 43758.5453;
        return (float) (x - Math.floor(x));
    }
    static float length(float[] a) { return ksqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); }

    static final float GOLDEN_ANGLE = 2.399963f;
    static final int[] COUNT = {19, 25, 24};
    static final float[] MIN = {2.0f, 4.8f, 7.1f};
    static final float[] MAX = {4.8f, 7.1f, 10.5f};

    static java.util.List<float[]> layout(java.util.List<float[]> exclusions, int launchSeed) {
        java.util.List<float[]> cells = new java.util.ArrayList<>();
        int salt = launchSeed & 0xFFFF;
        float pi = (float) Math.PI;
        int id = 0;
        for (int zone = 0; zone < 3; zone++) {
            int count = COUNT[zone];
            for (int i = 0; i < count; i++) {
                int key = id++;
                float y = 1f - 2f * (i + .5f) / count;
                float theta = key * GOLDEN_ANGLE + .38f * noise(key + 91)
                    + (salt != 0 ? 2f * pi * noise(salt) + .8f * (noise(salt * 31 + key + 7) - .5f) : 0f);
                float r = MIN[zone] + (MAX[zone] - MIN[zone]) * (salt != 0 ? noise(salt * 17 + key + 411) : noise(key + 411));
                float radial = ksqrt(1f - y * y);
                float[] position = {radial * kcos(theta) * r, y * r, radial * ksin(theta) * r};
                float size = .12f + kpow(noise(key + 712), 1.7f) * .40f;
                boolean touches = false;
                for (float[] e : exclusions) {
                    float[] d = {e[0] - position[0], e[1] - position[1], e[2] - position[2]};
                    if (length(d) < 1.05f + size) { touches = true; break; }
                }
                if (touches) continue;
                cells.add(new float[]{key, position[0], position[1], position[2], size});
            }
        }
        return cells;
    }

    static float rnd(float span) { return (float) (((next() >>> 11) / (double) (1L << 53) - .5) * span); }

    public static void main(String[] args) {
        for (int n = 0; n < 200; n++) {
            int seed = n == 0 ? 0 : n == 1 ? 65536 : n == 2 ? -1 : (int) next();
            int exCount = n % 4 == 0 ? 0 : n % 4 == 1 ? 3 : n % 4 == 2 ? 8 : 20;
            java.util.List<float[]> ex = new java.util.ArrayList<>();
            for (int k = 0; k < exCount; k++) ex.add(new float[]{rnd(14f), rnd(4f), rnd(14f)});
            java.util.List<float[]> cells = layout(ex, seed);
            StringBuilder sb = new StringBuilder("L " + seed + " " + exCount);
            for (float[] e : ex) for (float v : e) sb.append(' ').append(Float.floatToRawIntBits(v));
            sb.append(' ').append(cells.size());
            System.out.println(sb);
            for (float[] c : cells) {
                StringBuilder line = new StringBuilder("C " + (int) c[0]);
                for (int k = 1; k < 5; k++) line.append(' ').append(Float.floatToRawIntBits(c[k]));
                System.out.println(line);
            }
        }
    }
}
