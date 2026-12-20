// Regenerates rust/crates/aive-core/tests/data/jvm_frame_fixture.txt: Kotlin's `SpatialHiveScene.renderFrame` (SpatialHiveRenderFrame.kt), with
// `drawnMemoryInKotlin` (SpatialMemoryDraw.kt), `outgoingTissueOrigin` (SpatialHiveMesh.kt), `spatialHyphaPoints` and `spatialSeed`
// (SpatialHiveGeometry.kt) and `withoutAntagonist`, transcribed into Java with the same float operations (the double sin/cos rounded to float, as
// Kotlin's are), drawing `kotlin.random.Random(seed)` from the real Kotlin standard library, so a Rust test can compare `aive_core::frame` with it.
// Run (the jar is any kotlin-stdlib 2.x):
//   java -cp kotlin-stdlib.jar scripts/gen-jvm-frame-fixture.java > rust/crates/aive-core/tests/data/jvm_frame_fixture.txt
// A case is "F <bodies> <connections> <branches> <spores> <associations> <maxSpores> <maxAssociations> <focus 0|1> <fx fy fz bits> <workflowId>"
// then its input lines, then its output lines ("=" separates them). Floats are the raw bits of the float; ids have no spaces ("-" is none).
//   B <id> <form> <x y z bits> <seed> <growth bits> <genome 0|1> <bodySeed> <arborSeed> <tailSeed>      C <from> <to> <knot 0|1|2> <active 0|1>
//   T <from> <to> <burrowed 0|1> (the attacked tissue)      P <from> <to> (the previewed tether)
//   R <id> <fromOrganism> <fromBranch> <toOrganism> <toBranch>      S <id> <weight bits> <x y z bits>      L <id> <from> <to> <weight bits> <lazy 0|1> <6 bits>
//   ob <source> <radius bits>      os <source> <seed> <radius bits>      cb <source>
//   cl <source> <kind> <width bits> <startsAtTail 0|1> <count> <count * 3 bits>      cm <source> <width bits> <hypha 0|1> <6 bits> <seed>      sub <seed>
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class gen_jvm_frame_fixture {
    static long state = 11;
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
    static float coerce(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }
    static float[] p(float x, float y, float z) { return new float[]{x, y, z}; }
    static float[] plus(float[] a, float[] b) { return p(a[0] + b[0], a[1] + b[1], a[2] + b[2]); }
    static float[] minus(float[] a, float[] b) { return p(a[0] - b[0], a[1] - b[1], a[2] - b[2]); }
    static float[] times(float[] a, float s) { return p(a[0] * s, a[1] * s, a[2] * s); }
    static float length(float[] a) { return ksqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]); }
    static float[] unit(float[] a) { float l = length(a); return l > 0.00001f ? times(a, 1f / l) : p(0f, 0f, 0f); }
    static float[] cross(float[] a, float[] b) { return p(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]); }
    // A data class compares floats with Float.compare.
    static boolean same(float[] a, float[] b) { return Float.compare(a[0], b[0]) == 0 && Float.compare(a[1], b[1]) == 0 && Float.compare(a[2], b[2]) == 0; }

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

    // ---- the neuron models ----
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
        float[] offset(float radius, float s) {
            float[] shape;
            switch (model) {
                case 5: shape = p(-.83f * ksin(2f * PI * s) - .52f * s, -length * s, .41f * ksin(PI * s)); break;
                case 6: shape = p(-.74f * s, -3.10f * s, .36f * s); break;
                case 7: shape = p(-1.90f * s + .40f * ksin(PI * s), -length * s, -.62f * ksin(PI * s)); break;
                case 8: {
                    float curl = coerce((s - .58f) / .42f, 0f, 1f);
                    float turn = curl * PI * 1.85f;
                    float hook = ksin(curl * PI * .81f);
                    shape = p(1.04f * s - .77f * ksin(s * PI * 1.4f) + .76f * hook * (kcos(turn) - 1f),
                        -length * s + .70f * hook * ksin(turn), .62f * ksin(s * PI * 2.3f) * ksin(PI * s));
                    break;
                }
                default: shape = p(bendX * ksin(s * PI * 1.7f) * s * 1.6f, -length * s, bendZ * ksin(s * PI * 1.2f) * s * 1.2f);
            }
            return times(shape, radius);
        }
    }

    static final class Body {
        String id, form; float[] position; int seed; float growth; boolean genome; int bodySeed, arborSeed, tailSeed; float radius;
    }

    static Tail neuronTail(Body b, int model) {
        kotlin.random.Random rng = kotlin.random.RandomKt.Random(b.genome ? b.tailSeed : b.seed);
        int tailModel = b.genome ? modelFor(b.tailSeed) : model;
        boolean manyEyed = tailModel == 5;
        Tail t = new Tail();
        t.length = (manyEyed ? 3.25f : 2.4f) + 2.2f * rng.nextFloat();
        t.bendX = (rng.nextFloat() - .5f) * 2.2f;
        t.bendZ = (rng.nextFloat() - .5f) * 2f;
        t.model = tailModel;
        return t;
    }

    static float[] outgoingTissueOrigin(Body b) {
        if (!b.form.equals("Creature") && !b.form.equals("ProgrammaticNeuron")) return b.position;
        float r = b.radius * 1.5f;
        int model = modelFor(b.seed);
        if (model == 6) {
            Tail tail = neuronTail(b, model);
            if (tail.model == 6) return plus(b.position, times(p(-.34f, -2.16f, .18f), r));
            return plus(b.position, tail.offset(r, TAIL_STUB));
        }
        if (model == 4 || model == 5 || model == 7 || model == 8) {
            return plus(plus(b.position, p(0f, (BULB_TOP[model] - BULB_HEIGHT[model]) * r, 0f)), neuronTail(b, model).offset(r, TAIL_STUB));
        }
        return b.position;
    }

    static final class Spore { String id; float weight; float[] position; }
    static final class Link { String id, from, to; float weight; boolean lazy; float[] a, b; }
    static final class Conn { String from, to; int knot; boolean active; }
    static final class Branch { long id; String fromOrg, toOrg; Long fromBranch, toBranch; }

    static float squaredDistance(float[] a, float[] b) {
        float dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return dx * dx + dy * dy + dz * dz;
    }

    static String bits(float v) { return Integer.toString(Float.floatToRawIntBits(v)); }
    static String bits(float[] v) { return bits(v[0]) + " " + bits(v[1]) + " " + bits(v[2]); }

    static final String[] FORMS = {"Nucleus", "Creature", "ProgrammaticNeuron", "Egg", "WitheredEgg", "Site", "Antagonist"};
    static final String[] IDS = {"a", "b", "c", "d", "e", "\u00e9", "z\u00e9", "\uD83D\uDE00", "\uFF21", "role:antagonist", "link", "x:y"};
    static String id() { return IDS[below(IDS.length)]; }

    public static void main(String[] args) throws Exception {
        PrintStream out = new PrintStream(System.out, false, "UTF-8");
        for (int n = 0; n < 60; n++) {
            int nb = 1 + below(7), nc = below(9), nbr = below(9), ns = below(n % 6 == 5 ? 60 : 14), na = ns == 0 ? 0 : below(n % 6 == 5 ? 90 : 24);
            int maxSpores = n % 6 == 5 ? 12 : 1200, maxAssoc = n % 6 == 5 ? 20 : 3000;
            boolean hasFocus = n % 3 != 0;
            float[] focus = p(rnd(20f), rnd(6f), rnd(20f));
            String workflow = n % 4 == 0 ? "wf-\u00e9\uD83D\uDE00-" + n : "workflow" + n;
            List<Body> bodies = new ArrayList<>();
            for (int i = 0; i < nb; i++) {
                Body b = new Body();
                b.form = i == 0 ? "Nucleus" : FORMS[below(FORMS.length)];
                b.id = i == 0 ? "n" : (below(5) == 0 ? id() : "b" + i);
                b.position = i == 0 ? p(0f, 0f, 0f) : p(rnd(12f), rnd(6f), rnd(12f));
                b.seed = below(3) == 0 ? (int) next() : below(40);
                b.growth = below(5) == 0 ? rnd(8f) : (below(7) == 0 ? Float.NaN : rnd(1.4f) + .5f);
                b.genome = below(2) == 0;
                b.bodySeed = (int) next(); b.arborSeed = (int) next(); b.tailSeed = below(3) == 0 ? below(48) : (int) next();
                float radius;
                switch (b.form) {
                    case "Nucleus": radius = .42f; break;
                    case "Site": radius = .19f; break;
                    case "Antagonist": radius = .5f; break;
                    case "Egg": radius = .26f + .15f * coerce(b.growth, 0f, 1f); break;
                    case "WitheredEgg": radius = .29f; break;
                    default: radius = (.43f + (b.seed & 255) / 255f * .2f) * .65f;
                }
                b.radius = radius;
                bodies.add(b);
            }
            Map<String, Body> byId = new HashMap<>();
            for (Body b : bodies) byId.put(b.id, b);
            List<Conn> conns = new ArrayList<>();
            for (int i = 0; i < nc; i++) {
                Conn c = new Conn();
                c.from = below(6) == 0 ? "missing" : bodies.get(below(nb)).id;
                c.to = below(6) == 0 ? "gone" : bodies.get(below(nb)).id;
                c.knot = below(3); c.active = below(2) == 0;
                conns.add(c);
            }
            String[] attacked = null; boolean burrowed = false;
            if (nc > 0 && below(2) == 0) { Conn c = conns.get(below(nc)); attacked = new String[]{c.from, c.to}; burrowed = below(2) == 0; }
            String[] preview = null;
            if (nc > 0 && below(2) == 0) { Conn c = conns.get(below(nc)); preview = new String[]{c.from, c.to}; }
            List<Branch> branches = new ArrayList<>();
            for (int i = 0; i < nbr; i++) {
                Branch b = new Branch();
                b.id = below(6) == 0 && i > 0 ? branches.get(below(i)).id : i + 1;
                b.fromOrg = below(4) == 0 ? "role:antagonist" : below(2) == 0 ? id() : null;
                b.toOrg = below(5) == 0 ? "role:antagonist" : null;
                b.fromBranch = below(2) == 0 && nbr > 0 ? Long.valueOf(1 + below(nbr)) : null;
                b.toBranch = below(4) == 0 ? Long.valueOf(1 + below(nbr)) : null;
                branches.add(b);
            }
            List<Spore> spores = new ArrayList<>();
            for (int i = 0; i < ns; i++) {
                Spore s = new Spore();
                s.id = below(10) == 0 && i > 0 ? spores.get(below(i)).id : id() + "-" + i;
                s.weight = below(12) == 0 ? Float.NaN : below(5) == 0 ? rnd(4f) + 1f : (below(8) == 0 ? 0.5f : (rnd(1f) + .5f) * 1.5f);
                s.position = p(rnd(30f), rnd(4f), rnd(30f));
                spores.add(s);
            }
            List<Link> links = new ArrayList<>();
            for (int i = 0; i < na; i++) {
                Link l = new Link();
                l.id = "l" + i + id();
                l.from = spores.get(below(ns)).id; l.to = spores.get(below(ns)).id;
                l.weight = below(10) == 0 ? 0.5f : rnd(1f) + .5f;
                l.lazy = below(3) != 0;
                l.a = p(rnd(30f), rnd(4f), rnd(30f)); l.b = below(8) == 0 ? l.a : p(rnd(30f), rnd(4f), rnd(30f));
                links.add(l);
            }

            out.println("F " + nb + " " + nc + " " + nbr + " " + ns + " " + na + " " + maxSpores + " " + maxAssoc + " " + (hasFocus ? 1 : 0) + " " + bits(focus) + " " + workflow);
            for (Body b : bodies) out.println("B " + b.id + " " + java.util.Arrays.asList(FORMS).indexOf(b.form) + " " + bits(b.position) + " " + b.seed + " " + bits(b.growth) + " " + (b.genome ? 1 : 0) + " " + b.bodySeed + " " + b.arborSeed + " " + b.tailSeed);
            for (Conn c : conns) out.println("C " + c.from + " " + c.to + " " + c.knot + " " + (c.active ? 1 : 0));
            if (attacked != null) out.println("T " + attacked[0] + " " + attacked[1] + " " + (burrowed ? 1 : 0));
            if (preview != null) out.println("P " + preview[0] + " " + preview[1]);
            for (Branch b : branches) out.println("R " + b.id + " " + (b.fromOrg == null ? "-" : b.fromOrg) + " " + (b.fromBranch == null ? "-" : b.fromBranch) + " " + (b.toOrg == null ? "-" : b.toOrg) + " " + (b.toBranch == null ? "-" : b.toBranch));
            for (Spore s : spores) out.println("S " + s.id + " " + bits(s.weight) + " " + bits(s.position));
            for (Link l : links) out.println("L " + l.id + " " + l.from + " " + l.to + " " + bits(l.weight) + " " + (l.lazy ? 1 : 0) + " " + bits(l.a) + " " + bits(l.b));
            out.println("=");

            // ---- renderFrame ----
            for (int i = 0; i < nb; i++) out.println("ob " + i + " " + bits(bodies.get(i).radius));

            // drawnMemoryInKotlin
            Comparator<Spore> strongest = (x, y) -> { int c = Float.compare(y.weight, x.weight); return c != 0 ? c : x.id.compareTo(y.id); };
            Map<String, Spore> chosen = new LinkedHashMap<>();
            if (hasFocus && ns > maxSpores) {
                int nearShare = (int) (maxSpores * (3f / 5f));
                List<Spore> byDistance = new ArrayList<>(spores);
                byDistance.sort((x, y) -> { int c = Float.compare(squaredDistance(x.position, focus), squaredDistance(y.position, focus)); return c != 0 ? c : x.id.compareTo(y.id); });
                for (int i = 0; i < Math.min(nearShare, byDistance.size()); i++) chosen.put(byDistance.get(i).id, byDistance.get(i));
            }
            List<Spore> sorted = new ArrayList<>(spores);
            sorted.sort(strongest);
            for (Spore s : sorted) {
                if (chosen.size() >= maxSpores) break;
                chosen.putIfAbsent(s.id, s);
            }
            List<Spore> drawn = new ArrayList<>(chosen.values());
            drawn.sort(strongest);
            if (drawn.size() > maxSpores) drawn = new ArrayList<>(drawn.subList(0, maxSpores));
            Set<String> drawnIds = new HashSet<>();
            for (Spore s : drawn) drawnIds.add(s.id);
            List<Link> drawnLinks = new ArrayList<>();
            for (Link l : links) if (drawnIds.contains(l.from) && drawnIds.contains(l.to)) drawnLinks.add(l);
            drawnLinks.sort((x, y) -> { int c = Float.compare(y.weight, x.weight); return c != 0 ? c : x.id.compareTo(y.id); });
            if (drawnLinks.size() > maxAssoc) drawnLinks = new ArrayList<>(drawnLinks.subList(0, maxAssoc));
            // The source of a drawn spore is its position in the input; the first one with that object (duplicate ids share the first occurrence's value after putIfAbsent).
            for (Spore s : drawn) {
                int source = spores.indexOf(s);
                float w = coerce(s.weight, 0f, 1.5f);
                out.println("os " + source + " " + spatialSeed(s.id) + " " + bits(.055f + .09f * ksqrt(w)));
            }

            // withoutAntagonist
            Set<Long> dropped = new HashSet<>();
            int before;
            do {
                before = dropped.size();
                for (Branch b : branches) {
                    if (!dropped.contains(b.id) && ("role:antagonist".equals(b.fromOrg) || "role:antagonist".equals(b.toOrg) ||
                        (b.fromBranch != null && dropped.contains(b.fromBranch)) || (b.toBranch != null && dropped.contains(b.toBranch)))) dropped.add(b.id);
                }
            } while (dropped.size() != before);
            for (int i = 0; i < nbr; i++) if (!dropped.contains(branches.get(i).id)) out.println("cb " + i);

            for (int i = 0; i < nc; i++) {
                Conn c = conns.get(i);
                Body source = byId.get(c.from);
                if (source == null) continue;
                float[] a = outgoingTissueOrigin(source);
                Body target = byId.get(c.to);
                if (target == null) continue;
                float[] b = target.position;
                boolean tissue = attacked != null && attacked[0].equals(c.from) && attacked[1].equals(c.to);
                String kind;
                if (tissue && burrowed) kind = "0";
                else if (tissue) kind = "1";
                else if (c.knot == 1) kind = "2";
                else if (c.knot == 2) kind = "3";
                else if (c.active) kind = "4";
                else kind = "5";
                boolean previewed = preview != null && preview[0].equals(c.from) && preview[1].equals(c.to);
                float[][] pts = hypha(hyphaSeed("link:" + c.from + ":" + c.to), a, b);
                StringBuilder sb = new StringBuilder("cl " + i + " " + kind + " " + bits(previewed ? .095f : .06f) + " " + (same(a, source.position) ? 0 : 1) + " " + pts.length);
                for (float[] q : pts) sb.append(' ').append(bits(q));
                out.println(sb);
            }
            for (Link l : drawnLinks) {
                int source = links.indexOf(l);
                String h = l.lazy ? "1 " + bits(l.a) + " " + bits(l.b) + " " + hyphaSeed(l.id) : "0 0 0 0 0 0 0 0";
                out.println("cm " + source + " " + bits(.015f + .032f * l.weight) + " " + h);
            }
            out.println("sub " + spatialSeed(workflow));
            out.println("end");
        }
        out.flush();
    }
}
