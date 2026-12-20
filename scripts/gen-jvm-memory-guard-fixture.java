// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_guard_fixture.txt: the Kotlin commit rule MemorySnapshot.requireRewritesShrink (MemoryRewrite.kt) --
// a rewrite (a new memory that Supersedes others) may not be longer than the size budget its contributors' S-curve allows, unless it repeats them exactly --
// DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar of the memoryServer install): MemoryRewriteKt.requireRewritesShrink on a MemorySnapshot built here.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-guard-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_guard_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; floats are raw IEEE-754 bits as decimal ints; "-" is empty. Input line
//   I SHRINK <nodes> <edges> <mutationNodes> <mutationEdges>
// nodes = "|"-joined hexId:Kind:salienceBits:confidenceBits:created:meta, edges = "|"-joined hexId:hexFrom:hexTo:Relation:weightBits:created:meta, meta = "-" or
// ","-joined hexKey=hexValue. Output line "O OK", or "O E<hex of the IllegalArgumentException message>".
import com.hereliesaz.geministrator.memory.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_guard_fixture {
    static long state = 61;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }

    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String fbits(float f) { return Integer.toString(Float.floatToRawIntBits(f)); }
    static String meta(Map<String, String> m) { return m.isEmpty() ? "-" : new TreeMap<>(m).entrySet().stream().map(e -> h(e.getKey()) + "=" + h(e.getValue())).collect(Collectors.joining(",")); }
    static final StringBuilder out = new StringBuilder();

    static final String[] WORDS = { "the", "build", "failed", "after", "gradle", "cache", "was", "stale", "and", "tests", "passed", "locally", "but", "not", "on", "CI", "so", "we", "rebased", "twice" };
    static String text(int length) {
        StringBuilder b = new StringBuilder();
        while (b.length() < length) { if (b.length() > 0) b.append(chance(12) ? ". " : " "); b.append(pick(WORDS)); }
        b.setLength(Math.max(1, length));
        String t = b.toString();
        return t.isBlank() ? "x" : t;
    }

    static final MemoryNodeKind[] KINDS = { MemoryNodeKind.Context, MemoryNodeKind.Summary, MemoryNodeKind.Phrase };
    static final float[] LEVELS = { 0f, 0.1f, 0.3f, 0.5f, 0.7f, 0.9f, 1f };
    static final MemoryRelationKind[] RELATIONS = { MemoryRelationKind.SimilarTo, MemoryRelationKind.AssociatedWith, MemoryRelationKind.SimilarTo, MemoryRelationKind.Composes, MemoryRelationKind.Indexes, MemoryRelationKind.Recalled };

    static MemoryNode node(String id, String text, Map<String, String> m, float sal, float conf, long created, MemoryNodeKind kind) {
        return new MemoryNode(new MemoryNodeId(id), kind, text, Set.of(), Set.of(), sal, conf, created, m, created);
    }
    static String enc(MemoryNode n) { return String.join(":", h(n.getId().getValue()), n.getKind().name(), fbits(n.getSalience()), fbits(n.getConfidence()), Long.toString(n.getCreatedAtEpochMillis()), meta(n.getMetadata())) + ":" + h(n.getText()); }
    static String enc(MemoryEdge e) { return String.join(":", h(e.getId().getValue()), h(e.getFrom().getValue()), h(e.getTo().getValue()), e.getRelation().name(), fbits(e.getWeight()), Long.toString(e.getCreatedAtEpochMillis()), meta(e.getMetadata())); }
    static String join(List<String> xs) { return xs.isEmpty() ? "-" : String.join("|", xs); }

    static void scenario() {
        int n = 1 + rnd(4);
        List<MemoryNode> nodes = new ArrayList<>(), mnodes = new ArrayList<>();
        List<MemoryEdge> edges = new ArrayList<>(), medges = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Map<String, String> m = new LinkedHashMap<>();
            int size = 10 + rnd(500);
            if (chance(70)) m.put("originalSize", Integer.toString(size));
            if (chance(60)) m.put("rewritePass", pick(new String[] { "0", "1", "2.5", "0.5", "9.7", "10", "bad", "4" }));
            String t = chance(15) && i > 0 ? nodes.get(0).getText() : text(5 + rnd(size));
            nodes.add(node("c" + i, t, m, pick(boxed(LEVELS)), pick(boxed(LEVELS)), 100 + rnd(5), pick(KINDS)));
        }
        int ne = rnd(7);
        for (int i = 0; i < ne; i++) {
            String a = chance(85) ? "c" + rnd(n) : "outside" + rnd(3), b = chance(85) ? "c" + rnd(n) : "outside" + rnd(3);
            if (a.equals(b)) continue;
            Map<String, String> m = new LinkedHashMap<>();
            if (chance(25)) { m.put("basis", pick(new String[] { "lexical:NounLemma", "lexical:VerbSense", "scope:session", "scope:project", "lexical:Other", "other" })); if (chance(40)) m.put("featureKind", pick(new String[] { "NounLemma", "VerbClass", "CodeAction", "Layout" })); }
            if (chance(15)) { m.put("evidenceFamily", pick(new String[] { "f1", "f2", " " })); m.put("evidencePolicy", pick(new String[] { "latest", "all" })); }
            edges.add(new MemoryEdge(new MemoryEdgeId("e" + i), new MemoryNodeId(a), new MemoryNodeId(b), pick(RELATIONS), pick(boxed(LEVELS)) == 0f ? 0.25f : pick(boxed(LEVELS)), 100 + rnd(5), m));
        }
        int versions = chance(15) ? 2 : 1;
        for (int v = 0; v < versions; v++) {
            String vid = "v" + v;
            int mode = rnd(10);
            String text;
            if (mode < 2) text = nodes.get(rnd(n)).getText();
            else if (mode < 4) text = nodes.get(rnd(n)).getText().toUpperCase() + (chance(50) ? "." : "");
            else text = text(1 + rnd(chance(70) ? 200 : 700));
            mnodes.add(node(vid, text, new LinkedHashMap<>(), 0.5f, 1f, 200, MemoryNodeKind.Context));
            int k = 1 + rnd(n);
            for (int j = 0; j < k; j++) {
                String to = chance(90) ? "c" + rnd(n) : "gone" + rnd(2);
                medges.add(new MemoryEdge(new MemoryEdgeId(vid + ":s" + j), new MemoryNodeId(vid), new MemoryNodeId(to), MemoryRelationKind.Supersedes, 1f, 200, new LinkedHashMap<>()));
            }
        }
        if (chance(10)) medges.add(new MemoryEdge(new MemoryEdgeId("orphan"), new MemoryNodeId("notAdded"), new MemoryNodeId("c0"), MemoryRelationKind.Supersedes, 1f, 200, Map.of()));
        if (chance(10)) medges.add(new MemoryEdge(new MemoryEdgeId("plain"), new MemoryNodeId("v0"), new MemoryNodeId("c0"), MemoryRelationKind.SimilarTo, 0.5f, 200, Map.of()));
        if (chance(8)) { medges.clear(); }
        MemorySnapshot snapshot = new MemorySnapshot(7, List.of(), List.of(), nodes, edges, List.of(), List.of());
        MemoryStoreMutation mutation = new MemoryStoreMutation(List.of(), List.of(), mnodes, medges, List.of(), List.of());
        String res;
        try { MemoryRewriteKt.requireRewritesShrink(snapshot, mutation); res = "OK"; } catch (IllegalArgumentException e) { res = "E" + h(e.getMessage()); }
        out.append("I SHRINK ").append(join(nodes.stream().map(gen_jvm_memory_guard_fixture::enc).collect(Collectors.toList()))).append(' ')
            .append(join(edges.stream().map(gen_jvm_memory_guard_fixture::enc).collect(Collectors.toList()))).append(' ')
            .append(join(mnodes.stream().map(gen_jvm_memory_guard_fixture::enc).collect(Collectors.toList()))).append(' ')
            .append(join(medges.stream().map(gen_jvm_memory_guard_fixture::enc).collect(Collectors.toList()))).append('\n');
        out.append("O ").append(res).append('\n');
    }
    static Float[] boxed(float[] a) { Float[] r = new Float[a.length]; for (int i = 0; i < a.length; i++) r[i] = a[i]; return r; }

    public static void main(String[] args) {
        for (int i = 0; i < 600; i++) scenario();
        System.out.print(out);
    }
}
