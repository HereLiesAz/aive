// Regenerates rust/crates/aive-core/tests/data/jvm_lights_fixture.txt: Kotlin's `spatialLights` (SpatialLights.kt) with `blueGlow`, `blueSpores`,
// `beatLight`, `pulsesInFlight`, `burstLight` (SpatialSignals.kt), `pointAlong` and `spatialHyphaPoints` (SpatialHiveGeometry.kt), transcribed into Java
// with the same float operations (the double sin/cos/sqrt/pow rounded to float, as Kotlin's are), drawing `kotlin.random.Random(seed)` from the real
// Kotlin standard library, so a Rust test can compare `aive_core::lights` with it.
// Run (the jar is any kotlin-stdlib 2.x):
//   java -cp kotlin-stdlib.jar scripts/gen-jvm-lights-fixture.java > rust/crates/aive-core/tests/data/jvm_lights_fixture.txt
// A case is "W <bodies> <spores> <connections> <uses> <pulses> <rates> <phases> <pulseRates> <bursts> <now>" then its input lines, then its output lines
// ("=" separates them). Floats are the raw bits of the float; ids have no spaces.
//   B <id> <x y z bits> <radius bits> <queen 0|1> <insane 0|1> <surface 0|1>      S <id> <x y z bits> <radius bits>      C <from> <to>
//   U <spore> <at>      P <from> <to> <at>      R <id> <rate bits>      H <id> <phase bits>      Q <id> <rate bits>      X <task> <at>
//   l <x y z bits> <radius bits> <red green blue bits> <strength bits>
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class gen_jvm_lights_fixture {
    static long state = 29;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static float rnd(float span) { return (float) (((next() >>> 11) / (double) (1L << 53) - .5) * span); }
    static int below(int n) { return (int) Long.remainderUnsigned(next(), n); }

    static final float PI = (float) Math.PI;
    static float ksin(float x) { return (float) Math.sin((double) x); }
    static float kcos(float x) { return (float) Math.cos((double) x); }
    static float ksqrt(float x) { return (float) Math.sqrt((double) x); }
    static float kpow(float x, int n) { return (float) Math.pow((double) x, (double) n); }
    static float coerce(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }
    static float[] p(float x, float y, float z) { return new float[]{x, y, z}; }
    static float[] plus(float[] a, float[] b) { return p(a[0] + b[0], a[1] + b[1], a[2] + b[2]); }
    static float[] minus(float[] a, float[] b) { return p(a[0] - b[0], a[1] - b[1], a[2] - b[2]); }
    static float[] times(float[] a, float s) { return p(a[0] * s, a[1] * s, a[2] * s); }
    static float length(float[] a) { return ksqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); }
    static float[] unit(float[] a) { float l = length(a); return l > 0.00001f ? times(a, 1f / l) : p(0f, 0f, 0f); }
    static float[] cross(float[] a, float[] b) { return p(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]); }
    static String bits(float v) { return Integer.toString(Float.floatToRawIntBits(v)); }
    static String bits(float[] v) { return bits(v[0]) + " " + bits(v[1]) + " " + bits(v[2]); }

    static int spatialSeed(String key) {
        int hash = 0x811c9dc5;
        for (int i = 0; i < key.length(); i++) hash = (hash ^ (int) key.charAt(i)) * 0x01000193;
        return hash;
    }
    static int hyphaSeed(String id) { return spatialSeed("hypha\u0000" + id); }

    static float[][] hypha(int seed, float[] from, float[] to) {
        float[] direction = unit(minus(to, from));
        if (Float.compare(direction[0], 0f) == 0 && Float.compare(direction[1], 0f) == 0 && Float.compare(direction[2], 0f) == 0) return new float[][]{from, to};
        float[] reference = Math.abs(direction[1]) < .8f ? p(0f, 1f, 0f) : p(1f, 0f, 0f);
        float[] a = unit(cross(direction, reference));
        float[] b = unit(cross(direction, a));
        float phase = kotlin.random.RandomKt.Random(seed).nextFloat() * 2f * PI;
        float amplitude = Math.min(.55f, length(minus(to, from)) * .17f);
        float[][] out = new float[13][];
        for (int i = 0; i <= 12; i++) {
            if (i == 0) out[i] = from;
            else if (i == 12) out[i] = to;
            else {
                float t = i / 12f;
                float envelope = ksin(PI * t) * amplitude;
                out[i] = plus(plus(plus(from, times(minus(to, from), t)), times(a, ksin(phase + t * 5f) * envelope)), times(b, kcos(phase + t * 7f) * envelope * .55f));
            }
        }
        return out;
    }

    // SpatialLights.kt: pointAlong.
    static float[] pointAlong(float[][] points, float fraction) {
        if (points.length < 2) return points.length == 0 ? p(0f, 0f, 0f) : points[0];
        float[] lengths = new float[points.length - 1];
        for (int i = 0; i + 1 < points.length; i++) {
            float[] d = minus(points[i + 1], points[i]);
            lengths[i] = ksqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        }
        float total = 0f;
        for (float l : lengths) total += l;
        if (total <= 0f) return points[0];
        float remaining = coerce(fraction, 0f, 1f) * total;
        for (int i = 0; i < lengths.length; i++) {
            if (remaining <= lengths[i] || i == lengths.length - 1) {
                float t = lengths[i] <= 0f ? 0f : coerce(remaining / lengths[i], 0f, 1f);
                return plus(points[i], times(minus(points[i + 1], points[i]), t));
            }
            remaining -= lengths[i];
        }
        return points[points.length - 1];
    }

    // SpatialSignals.kt.
    static final long BLUE_GLOW_MILLIS = 2_500L, BLUE_RISE_MILLIS = 150L, BLUE_HOLD_MILLIS = 1_000L;
    static float blueGlow(long now, long usedAt) {
        long dt = now - usedAt;
        if (dt < 0 || dt >= BLUE_GLOW_MILLIS) return 0f;
        if (dt < BLUE_RISE_MILLIS) return (float) dt / (float) BLUE_RISE_MILLIS;
        if (dt < BLUE_RISE_MILLIS + BLUE_HOLD_MILLIS) return 1f;
        float x = (float) (dt - BLUE_RISE_MILLIS - BLUE_HOLD_MILLIS) / (float) (BLUE_GLOW_MILLIS - BLUE_RISE_MILLIS - BLUE_HOLD_MILLIS);
        return 1f - x * x * (3f - 2f * x);
    }
    static float beatLight(float phase) { return kpow(1f - coerce(phase, 0f, 1f), 3); }
    static final long PULSE_WINDOW_MILLIS = 4_000L, PULSE_TRAVEL_MILLIS = 1_200L;
    static List<Float> pulsesInFlight(long now, long at, float rate) {
        List<Float> out = new ArrayList<>();
        if (Float.isNaN(rate) || Float.isInfinite(rate) || rate <= 0f) return out;
        float interval = 1_000f / rate;
        int sent = (int) ((float) PULSE_WINDOW_MILLIS / interval) + 1;
        for (int k = 0; k < sent; k++) {
            long travelled = now - (at + (long) ((float) k * interval));
            if (travelled < 0 || travelled > PULSE_TRAVEL_MILLIS) continue;
            out.add((float) travelled / (float) PULSE_TRAVEL_MILLIS);
        }
        out.sort((a, b) -> Float.compare(b, a));
        return out;
    }
    static final long BURST_MILLIS = 1_800L, BURST_RISE_MILLIS = 150L;
    static float burstLight(long now, long at) {
        long dt = now - at;
        if (dt < 0 || dt >= BURST_MILLIS) return 0f;
        if (dt < BURST_RISE_MILLIS) return (float) dt / (float) BURST_RISE_MILLIS;
        return kpow(1f - (float) (dt - BURST_RISE_MILLIS) / (float) (BURST_MILLIS - BURST_RISE_MILLIS), 2);
    }

    static class Body { String id; float[] at; float radius; boolean queen, insane, surface; }
    static class Spore { String id; float[] at; float radius; }
    static class Pulse { String from, to; long at; }
    static class Use { String spore; long at; }
    static class Burst { String task; long at; }
    static class Light { float[] at; float radius, red, green, blue, strength; }

    static String id(String prefix, int n) { return prefix + n; }
    static String pick(List<String> ids, String miss) { return below(7) == 0 ? miss : ids.get(below(ids.size())); }
    static float rate() {
        switch (below(12)) {
            case 0: return 0f;
            case 1: return -1f;
            case 2: return Float.NaN;
            case 3: return Float.POSITIVE_INFINITY;
            case 4: return .05f;
            case 5: return 40f;
            default: return .5f + Math.abs(rnd(5f));
        }
    }
    static float phase() {
        switch (below(10)) {
            case 0: return -.3f;
            case 1: return 1.7f;
            case 2: return Float.NaN;
            default: return Math.abs(rnd(2f));
        }
    }
    static long when(long now) { return now - below(5400) + (below(8) == 0 ? 900 : 0) - (below(9) == 0 ? 6000 : 0); }

    public static void main(String[] args) throws Exception {
        PrintStream out = new PrintStream(System.out, false, "UTF-8");
        for (int n = 0; n < 80; n++) {
            long now = 1_700_000_000_000L + below(100_000);
            boolean big = n % 8 == 7;
            int nb = big ? 30 + below(30) : below(9), ns = below(big ? 90 : 14), nc = big ? 20 + below(30) : below(8), nu = big ? 40 + below(60) : below(12), np = big ? 20 + below(30) : below(8), nr = big ? 20 + below(30) : below(7), nbu = big ? 10 + below(20) : below(5);
            List<Body> bodies = new ArrayList<>();
            List<String> bodyIds = new ArrayList<>();
            for (int i = 0; i < nb; i++) {
                Body b = new Body();
                b.id = below(9) == 0 && !bodyIds.isEmpty() ? bodyIds.get(below(bodyIds.size())) : id("b", i);
                bodyIds.add(b.id);
                b.at = p(rnd(12f), rnd(6f), rnd(12f));
                b.radius = below(11) == 0 ? Float.NaN : .1f + Math.abs(rnd(1.2f));
                b.queen = i == 0 || below(9) == 0;
                b.insane = below(4) == 0; b.surface = below(4) == 0;
                bodies.add(b);
            }
            if (bodyIds.isEmpty()) bodyIds.add("lone");
            List<Spore> spores = new ArrayList<>();
            List<String> sporeIds = new ArrayList<>();
            for (int i = 0; i < ns; i++) {
                Spore s = new Spore();
                s.id = below(10) == 0 && !sporeIds.isEmpty() ? sporeIds.get(below(sporeIds.size())) : id("s", i);
                sporeIds.add(s.id);
                s.at = p(rnd(16f), rnd(8f), rnd(16f));
                s.radius = below(13) == 0 ? Float.NaN : .05f + Math.abs(rnd(.3f));
                spores.add(s);
            }
            if (sporeIds.isEmpty()) sporeIds.add("nospore");
            List<String[]> conns = new ArrayList<>();
            for (int i = 0; i < nc; i++) conns.add(new String[]{pick(bodyIds, "ghost"), pick(bodyIds, "phantom")});
            List<Use> uses = new ArrayList<>();
            for (int i = 0; i < nu; i++) { Use u = new Use(); u.spore = pick(sporeIds, "s-absent"); u.at = when(now); uses.add(u); }
            List<Pulse> pulses = new ArrayList<>();
            for (int i = 0; i < np; i++) {
                Pulse q = new Pulse();
                if (!conns.isEmpty() && below(3) != 0) { String[] c = conns.get(below(conns.size())); q.from = c[0]; q.to = c[1]; }
                else { q.from = pick(bodyIds, "ghost"); q.to = pick(bodyIds, "phantom"); }
                q.at = when(now);
                pulses.add(q);
            }
            Map<String, Float> rates = new LinkedHashMap<>(), phases = new LinkedHashMap<>(), pulseRates = new LinkedHashMap<>();
            for (int i = 0; i < nr; i++) {
                String k = pick(bodyIds, "nobody");
                rates.put(k, rate());
                if (below(4) != 0) phases.put(k, phase());
                if (below(3) != 0) pulseRates.put(pick(bodyIds, "nobody"), rate());
            }
            List<Burst> bursts = new ArrayList<>();
            for (int i = 0; i < nbu; i++) { Burst b = new Burst(); b.task = pick(bodyIds, "nobody"); b.at = now - below(1900) + (below(8) == 0 ? 500 : 0) - (below(5) == 0 ? 3000 : 0); bursts.add(b); }

            out.println("W " + bodies.size() + " " + spores.size() + " " + conns.size() + " " + uses.size() + " " + pulses.size() + " " + rates.size() + " " + phases.size() + " " + pulseRates.size() + " " + bursts.size() + " " + now);
            for (Body b : bodies) out.println("B " + b.id + " " + bits(b.at) + " " + bits(b.radius) + " " + (b.queen ? 1 : 0) + " " + (b.insane ? 1 : 0) + " " + (b.surface ? 1 : 0));
            for (Spore s : spores) out.println("S " + s.id + " " + bits(s.at) + " " + bits(s.radius));
            for (String[] c : conns) out.println("C " + c[0] + " " + c[1]);
            for (Use u : uses) out.println("U " + u.spore + " " + u.at);
            for (Pulse q : pulses) out.println("P " + q.from + " " + q.to + " " + q.at);
            for (Map.Entry<String, Float> e : rates.entrySet()) out.println("R " + e.getKey() + " " + bits(e.getValue()));
            for (Map.Entry<String, Float> e : phases.entrySet()) out.println("H " + e.getKey() + " " + bits(e.getValue()));
            for (Map.Entry<String, Float> e : pulseRates.entrySet()) out.println("Q " + e.getKey() + " " + bits(e.getValue()));
            for (Burst b : bursts) out.println("X " + b.task + " " + b.at);
            out.println("=");

            // ---- spatialLights ----
            Map<String, Body> byId = new LinkedHashMap<>();
            for (Body b : bodies) byId.put(b.id, b);
            Map<String, Spore> sporeById = new LinkedHashMap<>();
            for (Spore s : spores) sporeById.put(s.id, s);
            List<Light> lights = new ArrayList<>();
            // blueSpores: the uses of a spore in the frame, glow above zero, grouped by spore in first-appearance order, the strongest of each.
            Map<String, Float> blue = new LinkedHashMap<>();
            for (Use u : uses) {
                if (!sporeById.containsKey(u.spore)) continue;
                float glow = blueGlow(now, u.at);
                if (!(glow > 0f)) continue;
                Float prior = blue.get(u.spore);
                blue.put(u.spore, prior == null ? glow : (Float.isNaN(prior) || Float.isNaN(glow) ? Float.NaN : Math.max(prior, glow)));
            }
            for (Map.Entry<String, Float> e : blue.entrySet()) {
                Spore s = sporeById.get(e.getKey());
                Light l = new Light();
                l.at = s.at; l.radius = Math.max(.2f, s.radius * 2.4f); l.red = .25f; l.green = .55f; l.blue = 1f; l.strength = 1.7f * e.getValue();
                lights.add(l);
            }
            for (Map.Entry<String, Float> e : rates.entrySet()) {
                Body body = byId.get(e.getKey());
                if (body == null) continue;
                float rate = e.getValue();
                if (rate <= 0f) continue;
                Float ph = phases.get(e.getKey());
                float glow = beatLight(ph == null ? 0f : ph);
                boolean queen = body.queen;
                if (glow > .01f) {
                    Light l = new Light();
                    l.at = body.at; l.radius = body.radius * (queen ? 3.2f : 2.2f); l.red = 1f; l.green = .72f; l.blue = .35f; l.strength = (queen ? 1.4f : .5f) * glow;
                    lights.add(l);
                }
            }
            for (Pulse q : pulses) {
                Body a = byId.get(q.from), b = byId.get(q.to);
                if (a == null || b == null) continue;
                boolean linked = false;
                for (String[] c : conns) if (c[0].equals(q.from) && c[1].equals(q.to)) linked = true;
                if (!linked) continue;
                Float rate = pulseRates.get(q.from);
                if (rate == null) continue;
                float[][] path = hypha(hyphaSeed("link:" + q.from + ":" + q.to), a.at, b.at);
                for (float fraction : pulsesInFlight(now, q.at, rate)) {
                    Light l = new Light();
                    l.at = pointAlong(path, fraction); l.radius = .42f; l.red = 1f; l.green = .86f; l.blue = .55f; l.strength = 1.3f;
                    lights.add(l);
                }
            }
            for (Burst bu : bursts) {
                Body body = byId.get(bu.task);
                if (body == null) continue;
                float flash = burstLight(now, bu.at);
                if (flash > .01f) {
                    Light l = new Light();
                    l.at = body.at; l.radius = body.radius * 3.4f; l.red = 1f; l.green = .85f; l.blue = .6f; l.strength = 1f * flash;
                    lights.add(l);
                }
            }
            for (Body body : bodies) {
                if (body.insane) {
                    Light l = new Light();
                    l.at = body.at; l.radius = body.radius * 3.2f; l.red = .5f; l.green = .64f; l.blue = .29f; l.strength = .9f;
                    lights.add(l);
                }
                if (body.surface) {
                    Light l = new Light();
                    l.at = body.at; l.radius = body.radius * 2.6f; l.red = 1f; l.green = .78f; l.blue = .2f; l.strength = 1.1f;
                    lights.add(l);
                }
            }
            lights.sort((x, y) -> Float.compare(y.strength, x.strength));
            for (int i = 0; i < Math.min(48, lights.size()); i++) {
                Light l = lights.get(i);
                out.println("l " + bits(l.at) + " " + bits(l.radius) + " " + bits(l.red) + " " + bits(l.green) + " " + bits(l.blue) + " " + bits(l.strength));
            }
            out.println("end");
        }
        out.flush();
    }
}
