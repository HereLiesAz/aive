// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_pair_fixture.txt: the Kotlin summarizer chain (MemorySummaryChain.kt: verbatim, LexRank with
// Edmundson signals, Luhn clusters, the last-resort cut) and MemoryPairSummaries.summaryFor (MemorySummaryTree.kt), DRIVEN FROM THE REAL KOTLIN JAR (the
// shared-desktop.jar of the memoryServer install): MemorySummarizerChain().summarize and MemoryPairSummaries.summaryFor on a MemorySnapshot built here.
// The chain is built with no model clerk and no embedder (the Rust port has neither); WordNet is not loaded (the generator asserts
// MemoryLanguageResources.loadedOrNull() is still null at the end). The summaryMillis metadata is a stopwatch and is left out of the fixture.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-pair-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_pair_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes (BMP text only); floats and doubles are raw IEEE-754 bits as decimal ints/longs; "-" is empty. Lines:
//   I CHAIN <S|P separator> <limit> <hexParagraph|...> <salienceDoubleBits,...>      O <engine> <lastResort> <selected,> <hexText>
//   I PAIR <nodes> <edges> <edgeId> <now>                                             O E<hex message>  |  O <node fields>
// nodes = "|"-joined hexId:Kind:salBits:confBits:created:meta:hexEpisodes:hexSections:hexText, edges = "|"-joined hexId:hexFrom:hexTo:Relation:weightBits:created:meta.
import com.hereliesaz.geministrator.memory.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_pair_fixture {
    static long state = 77;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }

    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String hs(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_pair_fixture::h).collect(Collectors.joining(",")); }
    static String fbits(float f) { return Integer.toString(Float.floatToRawIntBits(f)); }
    static String dbits(double d) { return Long.toString(Double.doubleToRawLongBits(d)); }
    static String meta(Map<String, String> m) { return m.isEmpty() ? "-" : new TreeMap<>(m).entrySet().stream().map(e -> h(e.getKey()) + "=" + h(e.getValue())).collect(Collectors.joining(",")); }
    static final StringBuilder out = new StringBuilder();

    static final String[] SUBJECTS = { "The build", "The gradle build", "Our CI pipeline", "The release workflow", "The test suite", "The login screen", "The API client", "The database migration", "The cache", "The token", "The upload", "The parseJson helper", "The user_session" };
    static final String[] VERBS = { "failed", "passed", "was fixed", "was merged", "was deployed", "was rebased", "was optimized", "was configured", "was upgraded", "was reviewed", "is slow", "crashed", "timed out" };
    static final String[] TAILS = { "", " on the CI runner", " after the latest commit", " because of a missing secret", " in 42 seconds", " with 3 errors", " at version 1.2.3", " near the café", " twice", " (see src/main/Foo.kt)", " and nobody noticed", ", which blocked the release" };
    static final String[] CUES = { "We decided to keep the old cache.", "error: failed to resolve the dependency.", "TODO: we should rerun the suite.", "Exception in thread main.", "Next step is to ship it.", "We agreed on the plan." };
    static final String[] SLOTS = { "30", "60", "Monday", "Tuesday", "enabled", "disabled", "red", "blue", "sqlite", "postgres" };
    static final String[] FRAMES = { "The default timeout for the %s is %s seconds.", "The deploy window is on %s for the %s team.", "The cache is %s and the store is %s.", "We use %s for the %s layer." };

    static String sentence() { return pick(SUBJECTS) + " " + pick(VERBS) + pick(TAILS) + "."; }
    static String para() {
        int n = 1 + rnd(chance(25) ? 6 : 3);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) { if (i > 0) b.append(' '); b.append(chance(12) ? pick(CUES) : sentence()); }
        return b.toString();
    }
    static final float[] LEVELS = { 0f, 0.1f, 0.3f, 0.5f, 0.7f, 0.9f, 1f };
    static float level() { return LEVELS[rnd(LEVELS.length)]; }
    static final MemorySummarizerChain CHAIN = new MemorySummarizerChain();

    static void chainCase() throws Exception {
        int n = 1 + rnd(chance(20) ? 12 : 6);
        List<String> ps = new ArrayList<>();
        for (int i = 0; i < n; i++) ps.add(chance(8) ? sentence() : chance(5) ? "ok" : para());
        if (chance(8) && n > 1) ps.set(rnd(n), "  > Task :app:compileKotlin UP-TO-DATE");
        boolean spaced = chance(40);
        String sep = spaced ? " " : "\n\n";
        int total = ps.stream().mapToInt(String::length).sum() + sep.length() * (n - 1);
        int limit = chance(10) ? 1 + rnd(40) : Math.max(1, (int) (total * (0.15 + rnd(100) / 90.0)));
        List<Double> sal = new ArrayList<>();
        for (int i = 0; i < n; i++) sal.add((double) level());
        MemorySummaryRequest req = new MemorySummaryRequest(ps, limit, sal, Set.of(), sep, null, "Summarize.");
        MemorySummary s = (MemorySummary) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> CHAIN.summarize$aive_shared(req, cont));
        out.append("I CHAIN ").append(spaced ? 'S' : 'P').append(' ').append(limit).append(' ').append(hs(ps)).append(' ')
            .append(sal.stream().map(gen_jvm_memory_pair_fixture::dbits).collect(Collectors.joining(","))).append('\n');
        out.append("O ").append(s.getEngine()).append(' ').append(s.getLastResort()).append(' ')
            .append(s.getSelected().isEmpty() ? "-" : s.getSelected().stream().map(String::valueOf).collect(Collectors.joining(","))).append(' ').append(h(s.getText())).append('\n');
    }

    static String memoryText(boolean tiny, boolean long_) {
        if (tiny) return pick(new String[] { "ok", "Bob", "gradle", "yes, shipped", "Tuesday", "the cache" });
        int k = rnd(6);
        if (k == 0) return para() + "\n\n" + para() + "\n\n" + para();
        if (k == 1) return "# Notes\n\n- " + sentence() + "\n- " + sentence() + "\n\n" + para();
        if (k == 2 && long_) return para() + " " + para() + " " + para() + " " + para() + " " + para();
        return para();
    }

    static String enc(MemoryNode n) {
        return String.join(":", h(n.getId().getValue()), n.getKind().name(), fbits(n.getSalience()), fbits(n.getConfidence()), Long.toString(n.getCreatedAtEpochMillis()), meta(n.getMetadata()),
            hs(n.getSourceEpisodeIds().stream().map(MemoryEpisodeId::getValue).collect(Collectors.toList())),
            hs(n.getSourceSectionIds().stream().map(MemorySectionId::getValue).collect(Collectors.toList())), h(n.getText()));
    }
    static String enc(MemoryEdge e) { return String.join(":", h(e.getId().getValue()), h(e.getFrom().getValue()), h(e.getTo().getValue()), e.getRelation().name(), fbits(e.getWeight()), Long.toString(e.getCreatedAtEpochMillis()), meta(e.getMetadata())); }

    static final MemoryRelationKind[] RELS = { MemoryRelationKind.SimilarTo, MemoryRelationKind.AssociatedWith, MemoryRelationKind.Diverges, MemoryRelationKind.CondensedFrom, MemoryRelationKind.Diverges };
    static final MemoryNodeKind[] KINDS = { MemoryNodeKind.Context, MemoryNodeKind.Phrase, MemoryNodeKind.Summary };

    static MemoryNode node(String id, String text) {
        Map<String, String> m = new LinkedHashMap<>();
        if (chance(50)) m.put("originalSize", Integer.toString(text.length() + rnd(300)));
        if (chance(40)) m.put("rewritePass", pick(new String[] { "0", "1", "2.5", "0.5", "9.7", "4" }));
        Set<String> eps = new LinkedHashSet<>(); for (int i = rnd(3); i > 0; i--) eps.add("ep" + rnd(4));
        Set<String> secs = new LinkedHashSet<>(); for (int i = rnd(3); i > 0; i--) secs.add("sec" + rnd(4));
        long created = 100 + rnd(5);
        return new MemoryNode(new MemoryNodeId(id), pick(KINDS), text, eps.stream().map(MemoryEpisodeId::new).collect(Collectors.toCollection(LinkedHashSet::new)),
            secs.stream().map(MemorySectionId::new).collect(Collectors.toCollection(LinkedHashSet::new)), level(), Math.max(0.1f, level()), created, m, created);
    }

    static void pairCase() throws Exception {
        MemoryRelationKind rel = pick(RELS);
        String ta, tb;
        int mode = rnd(10);
        if (rel == MemoryRelationKind.Diverges && mode < 6) {
            String f = pick(FRAMES); String x = pick(SLOTS), y = pick(SLOTS), z = pick(SLOTS);
            ta = String.format(f, "api", x); tb = String.format(f, chance(70) ? "api" : "ui", y.equals(x) ? z : y);
            if (chance(30)) { ta += " " + sentence(); tb += " " + sentence(); }
        } else if (mode == 6) { ta = memoryText(true, false); tb = memoryText(true, false); }
        else { ta = memoryText(false, true); tb = memoryText(false, true); }
        MemoryNode a = node("a", ta), b = node("b", tb);
        List<MemoryNode> nodes = new ArrayList<>(List.of(a, b));
        List<MemoryEdge> edges = new ArrayList<>();
        boolean swap = chance(30);
        MemoryEdge edge = new MemoryEdge(new MemoryEdgeId("e1"), new MemoryNodeId(swap ? "b" : "a"), new MemoryNodeId(swap ? "a" : "b"), rel, level() == 0f ? 0.5f : level(), 100 + rnd(5), new LinkedHashMap<>());
        edges.add(edge);
        for (int i = rnd(3); i > 0; i--) {
            String other = "x" + i;
            nodes.add(node(other, para()));
            edges.add(new MemoryEdge(new MemoryEdgeId("x" + i + "e"), new MemoryNodeId(chance(50) ? "a" : "b"), new MemoryNodeId(other), pick(new MemoryRelationKind[] { MemoryRelationKind.SimilarTo, MemoryRelationKind.AssociatedWith, MemoryRelationKind.CondensedFrom }),
                level() == 0f ? 0.4f : level(), 100 + rnd(5), new LinkedHashMap<>()));
        }
        long now = 1000 + rnd(1000);
        MemorySnapshot snapshot = new MemorySnapshot(3, List.of(), List.of(), nodes, edges, List.of(), List.of());
        Map<MemoryNodeId, MemoryNode> byId = new LinkedHashMap<>(); for (MemoryNode n : nodes) byId.put(n.getId(), n);
        String res;
        try {
            MemoryNode made = (MemoryNode) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) ->
                MemoryPairSummaries.INSTANCE.summaryFor(snapshot, edge, now, CHAIN, byId, null, cont));
            Map<String, String> md = new TreeMap<>(made.getMetadata()); md.remove("summaryMillis");
            res = String.join(":", h(made.getId().getValue()), made.getKind().name(), fbits(made.getSalience()), fbits(made.getConfidence()), Long.toString(made.getCreatedAtEpochMillis()), meta(md),
                hs(made.getSourceEpisodeIds().stream().map(MemoryEpisodeId::getValue).collect(Collectors.toList())),
                hs(made.getSourceSectionIds().stream().map(MemorySectionId::getValue).collect(Collectors.toList())), h(made.getText()));
        } catch (IllegalArgumentException e) { res = "E" + h(e.getMessage()); }
        out.append("I PAIR ").append(nodes.stream().map(gen_jvm_memory_pair_fixture::enc).collect(Collectors.joining("|"))).append(' ')
            .append(edges.stream().map(gen_jvm_memory_pair_fixture::enc).collect(Collectors.joining("|"))).append(" e1 ").append(now).append('\n');
        out.append("O ").append(res).append('\n');
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 500; i++) chainCase();
        for (int i = 0; i < 500; i++) pairCase();
        if (MemoryLanguageResources.Companion.loadedOrNull() != null) throw new IllegalStateException("WordNet was loaded");
        System.out.print(out);
    }
}
