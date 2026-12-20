// Regenerates rust/crates/aive-core/tests/data/jvm_substrate_deep_fixture.txt: Kotlin's `deepField`, `substrateDeepLayout` and `substrateBokeh`
// (SpatialSubstrate.kt) transcribed into Java with the same float operations, so a Rust test can compare `aive_core::mesh::substrate` with it. Run:
//   java scripts/gen-jvm-substrate-deep-fixture.java > rust/crates/aive-core/tests/data/jvm_substrate_deep_fixture.txt
// Lines: "D <launchSeed> <quality 0..2> <exclusion count> <count * 3 f32 bits> <cell count>" then one "C <id> <x y z size bits> <hue>" per cell;
// "B <launchSeed> <quality> <disc count>" then one "O <x y z radius bits> <hue> <glow bits>" per disc. Inputs from SplitMix64, seed 5.
public class gen_jvm_substrate_deep_fixture {
    static long state = 5;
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
    static int coerce(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
    static final float PI = (float) Math.PI;
    static final int HUES = 10;

    static class Pocket { float[] center; float radius; int[] hues; int[] families; float sizeScale; }
    static class Void { float[] center; float radius; }
    static Pocket[] pockets;
    static Void[] voids;

    static void field(int launchSeed) {
        final int salt = launchSeed & 0xFFFF;
        pockets = new Pocket[9];
        voids = new Void[3];
        for (int i = 0; i < 9; i++) {
            int k = 100 + i * 10;
            int first = coerce((int) (n(salt, k + 3) * HUES), 0, HUES - 1);
            int second = (first + 1 + coerce((int) (n(salt, k + 4) * (HUES - 1)), 0, HUES - 2)) % HUES;
            int family = coerce((int) (n(salt, k + 5) * 4), 0, 3);
            Pocket p = new Pocket();
            p.center = spot(salt, k, 13f, 32f);
            p.radius = 4.5f + 5.5f * n(salt, k + 6);
            p.hues = new int[]{first, second};
            p.families = n(salt, k + 7) < .4f ? new int[]{family, (family + 2) % 4} : new int[]{family};
            p.sizeScale = .6f + 1.0f * n(salt, k + 8);
            pockets[i] = p;
        }
        for (int i = 0; i < 3; i++) {
            int k = 400 + i * 10;
            float radius = 9f + 6f * n(salt, k + 3);
            Void v = new Void();
            v.radius = radius;
            v.center = spot(salt, k, radius + 9f, 36f);
            voids[i] = v;
        }
    }
    static float n(int salt, int k) { return noise(k * 37 + salt * 11 + 5); }
    static float[] spot(int salt, int k, float minR, float maxR) {
        float y = 2f * n(salt, k) - 1f;
        float theta = 2f * PI * n(salt, k + 1);
        float r = minR + (maxR - minR) * n(salt, k + 2);
        float radial = ksqrt(1f - y * y);
        return new float[]{radial * kcos(theta) * r, y * r, radial * ksin(theta) * r};
    }
    static boolean inVoid(float[] p) {
        for (Void v : voids) {
            float[] d = {v.center[0] - p[0], v.center[1] - p[1], v.center[2] - p[2]};
            if (length(d) < v.radius) return true;
        }
        return false;
    }

    static java.util.List<float[]> deep(java.util.List<float[]> exclusions, int launchSeed, int quality) {
        int want = quality == 2 ? 180 : quality == 0 ? 48 : 120;
        int salt = launchSeed & 0xFFFF;
        field(launchSeed);
        java.util.List<float[]> cells = new java.util.ArrayList<>();
        int attempt = 0;
        while (cells.size() < want && attempt < want * 6) {
            final int i = attempt++;
            final int fs = salt;
            boolean clustered = nn(i, fs, 1) < .62f;
            Pocket pocket = clustered ? pockets[coerce((int) (nn(i, fs, 2) * pockets.length), 0, pockets.length - 1)] : null;
            float[] position;
            if (pocket != null) {
                float dx = (nn(i, fs, 3) + nn(i, fs, 4) + nn(i, fs, 5) - 1.5f) / 1.5f;
                float dy = (nn(i, fs, 6) + nn(i, fs, 7) + nn(i, fs, 8) - 1.5f) / 1.5f;
                float dz = (nn(i, fs, 9) + nn(i, fs, 10) + nn(i, fs, 11) - 1.5f) / 1.5f;
                position = new float[]{pocket.center[0] + dx * pocket.radius, pocket.center[1] + dy * pocket.radius, pocket.center[2] + dz * pocket.radius};
            } else {
                float y = 2f * nn(i, fs, 12) - 1f;
                float theta = 2f * PI * nn(i, fs, 13);
                float r = 11f + 24f * kpow(nn(i, fs, 14), .8f);
                float radial = ksqrt(1f - y * y);
                position = new float[]{radial * kcos(theta) * r, y * r, radial * ksin(theta) * r};
            }
            float distance = length(position);
            if (distance < 10.5f || distance > 38f) continue;
            if (inVoid(position) && nn(i, fs, 15) < .93f) continue;
            boolean dialect = pocket != null && nn(i, fs, 16) < .8f;
            int hue = dialect ? pocket.hues[coerce((int) (nn(i, fs, 17) * pocket.hues.length), 0, pocket.hues.length - 1)] : coerce((int) (nn(i, fs, 18) * HUES), 0, HUES - 1);
            int family = dialect ? pocket.families[coerce((int) (nn(i, fs, 19) * pocket.families.length), 0, pocket.families.length - 1)] : coerce((int) (nn(i, fs, 20) * 4), 0, 3);
            int key = 1000 + i * 4 + family;
            float spread = (.5f + 2.2f * kpow(nn(i, fs, 21), 1.8f)) * (.7f + distance / 28f);
            float size = dialect ? spread * (.3f + .7f * pocket.sizeScale) : spread;
            boolean touches = false;
            for (float[] e : exclusions) {
                float[] d = {e[0] - position[0], e[1] - position[1], e[2] - position[2]};
                if (length(d) < 1.05f + size) { touches = true; break; }
            }
            if (touches) continue;
            cells.add(new float[]{key, position[0], position[1], position[2], size, hue});
        }
        return cells;
    }
    static float nn(int i, int salt, int k) { return noise((1000 + i) * 7 + k + salt * 13); }

    static java.util.List<float[]> bokeh(int quality, int launchSeed) {
        int want = quality == 2 ? 110 : quality == 0 ? 24 : 70;
        int salt = launchSeed & 0xFFFF;
        field(launchSeed);
        java.util.List<float[]> discs = new java.util.ArrayList<>();
        int attempt = 0;
        while (discs.size() < want && attempt < want * 6) {
            int i = attempt++;
            int key = 7100 + i * 23 + salt;
            Pocket pocket = noise(key + 5) < .55f ? pockets[coerce((int) (noise(key + 6) * pockets.length), 0, pockets.length - 1)] : null;
            float[] position;
            if (pocket != null) {
                float s = pocket.radius * 1.3f;
                position = new float[]{pocket.center[0] + (noise(key + 7) + noise(key + 8) - 1f) * s, pocket.center[1] + (noise(key + 9) + noise(key + 10) - 1f) * s, pocket.center[2] + (noise(key + 11) + noise(key + 12) - 1f) * s};
            } else {
                position = new float[]{(noise(key) - .5f) * 56f, (noise(key + 1) - .5f) * 34f, (noise(key + 2) - .5f) * 56f};
            }
            if (inVoid(position) && noise(key + 13) < .96f) continue;
            int hue = pocket != null && noise(key + 14) < .8f ? pocket.hues[coerce((int) (noise(key + 15) * pocket.hues.length), 0, pocket.hues.length - 1)] % HUES
                : coerce((int) (noise(key + 4) * HUES), 0, HUES - 1);
            discs.add(new float[]{position[0], position[1], position[2], .3f + .9f * kpow(noise(key + 3), 1.6f), hue, .5f + 1.2f * kpow(noise(key + 16), 2.2f)});
        }
        return discs;
    }

    static float rnd(float span) { return (float) (((next() >>> 11) / (double) (1L << 53) - .5) * span); }

    public static void main(String[] args) {
        for (int c = 0; c < 120; c++) {
            int seed = c == 0 ? 0 : c == 1 ? 65536 : c == 2 ? -1 : (int) next();
            int quality = c % 3;
            int exCount = c % 4 == 0 ? 0 : c % 4 == 1 ? 3 : c % 4 == 2 ? 8 : 20;
            java.util.List<float[]> ex = new java.util.ArrayList<>();
            for (int k = 0; k < exCount; k++) ex.add(new float[]{rnd(60f), rnd(30f), rnd(60f)});
            java.util.List<float[]> cells = deep(ex, seed, quality);
            StringBuilder sb = new StringBuilder("D " + seed + " " + quality + " " + exCount);
            for (float[] e : ex) for (float v : e) sb.append(' ').append(Float.floatToRawIntBits(v));
            sb.append(' ').append(cells.size());
            System.out.println(sb);
            for (float[] cell : cells) {
                StringBuilder line = new StringBuilder("C " + (int) cell[0]);
                for (int k = 1; k < 5; k++) line.append(' ').append(Float.floatToRawIntBits(cell[k]));
                line.append(' ').append((int) cell[5]);
                System.out.println(line);
            }
            java.util.List<float[]> discs = bokeh(quality, seed);
            System.out.println("B " + seed + " " + quality + " " + discs.size());
            for (float[] d : discs) {
                StringBuilder line = new StringBuilder("O");
                for (int k = 0; k < 4; k++) line.append(' ').append(Float.floatToRawIntBits(d[k]));
                line.append(' ').append((int) d[4]).append(' ').append(Float.floatToRawIntBits(d[5]));
                System.out.println(line);
            }
        }
    }
}
