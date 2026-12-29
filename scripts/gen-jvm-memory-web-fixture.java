// FROZEN: the Kotlin force layout (MemoryWebLayout.layout) this drove was removed after 4d97a66e0, and MemoryWeb.graph/notes/markdown and spatialMemoryGraph after the full-graph port (Rust owns them all); regenerate only from a jar built before those removals.
// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_web_fixture.txt: the Kotlin Memory Web (MemoryWeb.graph, MemoryWeb.kt) and its force
// layout (MemoryWebLayout.layout, MemoryWebLayout.kt), DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar of the memoryServer install), not
// transcribed. "W" cases: a generated bank (keeper and ordinary episodes, blank and multi-line and illegal-character prompts, sections, memories of every
// kind with recalls, consolidations, pair summaries, contrasts) plus habits, sequences and procedures; the output is the whole graph and, for each limit,
// the spatial graph (largestSpatialNodes + the spatial edge rules of SpatialHiveScene.spatialMemoryGraph). "L" cases: a random graph and the positions,
// radius and fit radius MemoryWebLayout.layout gives it.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-web-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_web_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; "-" is empty or null. SplitMix64, seed 47.
import com.hereliesaz.geministrator.memory.*;
import com.hereliesaz.geministrator.memory.procedural.*;
import com.hereliesaz.geministrator.SpatialHiveSceneKt;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_web_fixture {
    static long state = 47;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String hn(String s) { return s == null ? "-" : h(s); }
    static String hs(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_web_fixture::h).collect(Collectors.joining(",")); }
    static String fbits(float f) { return Integer.toString(Float.floatToRawIntBits(f)); }
    static String meta(Map<String, String> m) { return m.isEmpty() ? "-" : new TreeMap<>(m).entrySet().stream().map(e -> h(e.getKey()) + "=" + h(e.getValue())).collect(Collectors.joining(",")); }
    static final StringBuilder out = new StringBuilder();

    @SuppressWarnings("unchecked")
    static <T> T run(java.util.function.Function<kotlin.coroutines.Continuation<? super T>, Object> f) throws Exception {
        return (T) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> f.apply((kotlin.coroutines.Continuation) cont));
    }

    static final String[] TEXTS = { "Deploy the release", "the cache: is slow", "a/b\\c*d?e", "  \n  second line only", "see [[link]] now", "Deploy the release", "x", "...dots...", "tab\there", "A very long first line that goes on and on and on well past the sixty character title limit for sure",
        "résumé café", "line one\r\nline two", "#hash ^caret |pipe <angle>", "plain" };
    static final String[] PROMPTS = { "", "  ", "fix the build", "fix the build", "write: the docs/readme", "ship it" };

    static String enc(WebGraph g) {
        String nodes = g.getNodes().isEmpty() ? "-" : g.getNodes().stream().map(n -> String.join(";", h(n.getId()), n.getGroup().name(), h(n.getKind()), h(n.getTitle()), h(n.getText()), fbits(n.getSize()), Long.toString(n.getCreatedAtEpochMillis()), hs(n.getSources()))).collect(Collectors.joining("|"));
        String edges = g.getEdges().isEmpty() ? "-" : g.getEdges().stream().map(e -> String.join(";", h(e.getFrom()), h(e.getTo()), h(e.getRelation()), fbits(e.getWeight()), hn(e.getSummary()))).collect(Collectors.joining("|"));
        return nodes + " " + edges;
    }

    /** SpatialHiveScene.spatialMemoryGraph with its node limit as a parameter. */
    static WebGraph spatial(WebGraph graph, int limit) {
        List<WebNode> seen = new ArrayList<>(); Set<String> ids0 = new HashSet<>();
        for (WebNode n : graph.getNodes()) if (ids0.add(n.getId())) seen.add(n.getSize() >= 0f && Float.isFinite(n.getSize()) ? n : new WebNode(n.getId(), n.getGroup(), n.getKind(), n.getTitle(), n.getText(), 0f, n.getCreatedAtEpochMillis(), n.getSources()));
        List<WebNode> nodes = SpatialHiveSceneKt.largestSpatialNodes(seen, limit);
        Set<String> ids = nodes.stream().map(WebNode::getId).collect(Collectors.toSet());
        List<WebEdge> edges = new ArrayList<>();
        for (WebEdge e : graph.getEdges()) if (ids.contains(e.getFrom()) && ids.contains(e.getTo()) && !e.getFrom().equals(e.getTo()))
            edges.add(new WebEdge(e.getFrom(), e.getTo(), e.getRelation(), Float.isFinite(e.getWeight()) ? Math.max(0f, Math.min(1f, e.getWeight())) : 0f, e.getSummary()));
        return new WebGraph(nodes, edges);
    }

    static String links(List<WebLink> ls) {
        return ls.isEmpty() ? "-" : ls.stream().map(l -> String.join(":", h(l.getTarget()), h(l.getTitle()), h(l.getRelation()), fbits(l.getWeight()), hn(l.getSummary()))).collect(Collectors.joining(","));
    }

    /** MemoryWeb.notes(graph) with each note's markdown: outgoing links, backlinks, markdown, per node in order. */
    static String notes(WebGraph g) {
        List<WebNote> ns = MemoryWeb.INSTANCE.notes(g);
        return ns.isEmpty() ? "-" : ns.stream().map(n -> String.join(";", links(n.getOutgoing()), links(n.getBacklinks()), h(MemoryWeb.INSTANCE.markdown(n)))).collect(Collectors.joining("|"));
    }

    static void web(int index) throws Exception {
        boolean big = index % 10 == 9;
        int ne = 1 + rnd(big ? 25 : 6);
        long base = 1_700_000_000_000L;
        List<MemoryEpisode> episodes = new ArrayList<>(); List<String> eenc = new ArrayList<>();
        for (int i = 0; i < ne; i++) {
            String session = chance(25) ? "keeper:k" + i : "s" + rnd(3);
            String prompt = pick(PROMPTS);
            long created = base + (chance(25) ? 0 : rnd(10_000));
            MemoryEpisode e = new MemoryEpisode(new MemoryEpisodeId("e" + i), session, null, null, null, null, null, null, prompt.isEmpty() ? "" : prompt, List.of(), created, null, null);
            episodes.add(e);
            eenc.add(String.join(";", h(e.getId().getValue()), h(session), h(prompt), Long.toString(created)));
        }
        List<MemorySection> sections = new ArrayList<>(); List<String> senc = new ArrayList<>();
        for (int i = 0, m = rnd(big ? 12 : 4); i < m; i++) {
            MemoryEpisode ep = episodes.get(rnd(ne)); String text = pick(TEXTS);
            sections.add(new MemorySection(new MemorySectionId("sec" + i), ep.getId(), Set.of(), i, text, Map.of()));
            senc.add(String.join(";", h("sec" + i), h(ep.getId().getValue()), h(text)));
        }
        int nn = 2 + rnd(big ? 120 : 14);
        MemoryNodeKind[] kinds = MemoryNodeKind.values();
        List<MemoryNode> nodes = new ArrayList<>(); List<String> nenc = new ArrayList<>();
        for (int i = 0; i < nn; i++) {
            String id = "n" + i + (chance(10) ? "é" : "");
            MemoryNodeKind kind = kinds[rnd(kinds.length)];
            String text = pick(TEXTS);
            Set<MemoryEpisodeId> eps = new LinkedHashSet<>();
            for (int j = 0, k = rnd(3); j < k; j++) eps.add(episodes.get(rnd(ne)).getId());
            float salience = pick(new Float[] { 0.5f, 0.5f, 0.9f, 0.1f, 0.75f, 0f, 1f });
            long created = base + (chance(25) ? 5L : rnd(100_000));
            nodes.add(new MemoryNode(new MemoryNodeId(id), kind, text, eps, Set.of(), salience, 1f, created, Map.of(), created));
            nenc.add(String.join(";", h(id), kind.name(), Long.toString(created), fbits(salience), hs(eps.stream().map(MemoryEpisodeId::getValue).collect(Collectors.toList())), h(text), "-"));
        }
        List<MemoryEdge> edges = new ArrayList<>(); List<String> edenc = new ArrayList<>();
        MemoryRelationKind[] rels = MemoryRelationKind.values();
        for (int i = 0, m = rnd(big ? 150 : 25); i < m; i++) {
            String a = nodes.get(rnd(nn)).getId().getValue(), b = nodes.get(rnd(nn)).getId().getValue();
            if (a.equals(b)) continue;
            MemoryRelationKind rel = chance(20) ? MemoryRelationKind.Recalled : chance(15) ? MemoryRelationKind.ConsolidatedFrom : rels[rnd(rels.length)];
            float w = pick(new Float[] { 0.3f, 0.5f, 0.8f, 1f, 0.62f, 0f });
            int ei = edges.size(); edges.add(new MemoryEdge(new MemoryEdgeId("ed" + ei), new MemoryNodeId(a), new MemoryNodeId(b), rel, w, 1L, Map.of()));
            edenc.add(String.join(";", h("ed" + ei), h(a), h(b), rel.name(), fbits(w)));
        }
        // Pair summaries name an edge: rebuild those nodes with the metadata.
        List<MemoryNode> finalNodes = new ArrayList<>(); List<String> fn = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) {
            MemoryNode n = nodes.get(i);
            if (n.getKind() == MemoryNodeKind.PairSummary && !edges.isEmpty() && chance(80)) {
                String of = edges.get(rnd(edges.size())).getId().getValue();
                finalNodes.add(new MemoryNode(n.getId(), n.getKind(), n.getText(), n.getSourceEpisodeIds(), n.getSourceSectionIds(), n.getSalience(), 1f, n.getCreatedAtEpochMillis(), Map.of("pairOf", of), n.getCreatedAtEpochMillis()));
                String[] f = nenc.get(i).split(";"); f[6] = h(of); fn.add(String.join(";", f));
            } else { finalNodes.add(n); fn.add(nenc.get(i)); }
        }
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        long rev0 = run(c -> store.revision(c));
        if (!(boolean) run(c -> store.commit(rev0, new MemoryStoreMutation(episodes, sections, finalNodes, edges, List.of(), List.of()), c))) throw new IllegalStateException();
        MemorySnapshot snap = run(c -> store.read(c));
        List<com.hereliesaz.geministrator.memory.procedural.FormedHabit> habits = new ArrayList<>(); List<String> henc = new ArrayList<>();
        for (int i = 0, m = rnd(4); i < m; i++) {
            String kind = pick(new String[] { "mcp", "shell", "git" }), op = pick(new String[] { "read", "write", "commit", "read" });
            int uses = rnd(30); long first = base + rnd(100_000);
            habits.add(new FormedHabit(kind, op, uses, uses / 2, uses - uses / 2, rnd(5), rnd(3), List.of(), first, first + 10, pick(HabitStrength.values()), 0, 0, new HabitFlags(), 1, 0, List.of(), null, null, List.of()));
            FormedHabit hb = habits.get(habits.size() - 1);
            henc.add(String.join(";", h(kind), h(op), Integer.toString(uses), Integer.toString(hb.getCompletedUses()), Integer.toString(hb.getFailedUses()), Integer.toString(hb.getVerifiedUses()), Integer.toString(hb.getRejectedUses()), Long.toString(first), hb.getStrength().name()));
        }
        List<FormedSequence> seqs = new ArrayList<>(); List<String> qenc = new ArrayList<>();
        for (int i = 0, m = rnd(3); i < m; i++) {
            List<String> ops = new ArrayList<>(); for (int j = 0, k = 2 + rnd(3); j < k; j++) ops.add(pick(new String[] { "read", "write", "commit", "other" }));
            int runs = rnd(20); long seen = base + rnd(100_000);
            seqs.add(new FormedSequence(ops, runs, runs / 2, seen, false));
            qenc.add(String.join(";", hs(ops), Integer.toString(runs), Integer.toString(runs / 2), Long.toString(seen)));
        }
        List<ProcedureDefinition> procs = new ArrayList<>(); List<String> penc = new ArrayList<>();
        for (int i = 0, m = rnd(3); i < m; i++) {
            Set<MemoryEpisodeId> src = new LinkedHashSet<>(); for (int j = 0, k = 1 + rnd(3); j < k; j++) src.add(chance(85) ? episodes.get(rnd(ne)).getId() : new MemoryEpisodeId("ghost" + j));
            String name = "proc-" + i, summary = pick(TEXTS).isBlank() ? "summary" : "Summary of " + i; long created = base + rnd(100_000);
            procs.add(new ProcedureDefinition(new ProcedureReference("wf" + rnd(2), name, 1 + rnd(3)), ProcedureKind.Reflex, summary, "sha256:" + "a".repeat(64), src, List.of(), List.of(new ProcedureStep("s1", "mcp", "op", ProcedureSideEffect.ReadOnly, Map.of(), Set.of())), List.of(), List.of(), created));
            ProcedureDefinition pd = procs.get(procs.size() - 1);
            penc.add(String.join(";", h(pd.getRef().getWorkflowId()), h(name), Integer.toString(pd.getRef().getVersion()), h(summary), Long.toString(created), hs(src.stream().map(MemoryEpisodeId::getValue).collect(Collectors.toList()))));
        }
        WebGraph whole = MemoryWeb.INSTANCE.graph(new MemoryWebSource(snap, habits, seqs, procs));
        int[] limits = { 3, 7, 25 };
        out.append("I W ").append(String.join("|", eenc)).append(' ').append(senc.isEmpty() ? "-" : String.join("|", senc)).append(' ').append(String.join("|", fn)).append(' ')
            .append(edenc.isEmpty() ? "-" : String.join("|", edenc)).append(' ').append(henc.isEmpty() ? "-" : String.join("|", henc)).append(' ').append(qenc.isEmpty() ? "-" : String.join("|", qenc)).append(' ')
            .append(penc.isEmpty() ? "-" : String.join("|", penc)).append(' ').append(limits[0]).append(',').append(limits[1]).append(',').append(limits[2]).append('\n');
        out.append("O ").append(enc(whole));
        for (int limit : limits) out.append(' ').append(enc(spatial(whole, limit)));
        // The hive's reads of the whole graph: its notes (links, backlinks, markdown) and the real spatialMemoryGraph (its 6000 limit does not bite a bank this size).
        out.append(' ').append(notes(whole)).append(' ').append(enc(SpatialHiveSceneKt.spatialMemoryGraph(whole)));
        out.append('\n');
    }

    static void layout(int index) throws Exception {
        int n = index % 12 == 11 ? 150 : 1 + rnd(40);
        List<WebNode> nodes = new ArrayList<>(); List<String> nenc = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            float size = pick(new Float[] { 0f, 0.05f, 0.25f, 0.5f, 1f, 1.5f, 2.5f, 0.4f, 0.8f });
            nodes.add(new WebNode("n" + i, WebGroup.Phrase, "Phrase", "n" + i, "n" + i, size, 0L, List.of()));
            nenc.add(fbits(size));
        }
        List<WebEdge> edges = new ArrayList<>(); List<String> eenc = new ArrayList<>();
        for (int i = 0, m = rnd(n * 2 + 1); i < m; i++) {
            int a = rnd(n), b = chance(5) ? a : chance(30) ? Math.min(n - 1, a + 1) : rnd(n);
            float w = pick(new Float[] { 0f, 0.3f, 0.5f, 0.9f, 1f, 1.7f, -0.2f });
            edges.add(new WebEdge("n" + a, chance(3) ? "ghost" : "n" + b, "r", w, null)); eenc.add(a + ":" + (edges.get(edges.size() - 1).getTo().equals("ghost") ? -1 : b) + ":" + fbits(w));
        }
        int iterations = pick(new Integer[] { 1, 5, 12, 30, 60, 90, 240 });
        if (n > 100) iterations = Math.min(iterations, 30);
        WebLayout l = MemoryWebLayout.INSTANCE.layout(new WebGraph(nodes, edges), iterations);
        StringBuilder pos = new StringBuilder();
        for (int i = 0; i < n; i++) { WebPoint p = l.getPositions().get("n" + i); if (i > 0) pos.append('|'); pos.append(fbits(p.getX())).append(':').append(fbits(p.getY())); }
        out.append("I L ").append(iterations).append(' ').append(String.join(",", nenc)).append(' ').append(eenc.isEmpty() ? "-" : String.join("|", eenc)).append('\n');
        out.append("O ").append(fbits(l.getRadius())).append(' ').append(fbits(l.getFitRadius())).append(' ').append(pos).append('\n');
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 120; i++) web(i);
        for (int i = 0; i < 60; i++) layout(i);
        System.out.print(out);
    }
}
