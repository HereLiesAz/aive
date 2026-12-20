import com.hereliesaz.geministrator.memory.*;
import com.hereliesaz.geministrator.vector.TextEmbedder;
import java.io.File;
import java.nio.file.*;
import java.util.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;

/**
 * The recall oracle: builds a deterministic corpus in a bank with the REAL Kotlin SqlMemoryStore, then runs the REAL Kotlin
 * GraphMemoryTool over a COPY of that bank and records every hit and score. The Rust crate's recall must reproduce them.
 * Usage: java -cp "out:<lib>/*" GenerateRecallOracle <bank.db> <expected.json>
 */
public class GenerateRecallOracle {
    interface Suspend { Object call(kotlin.coroutines.Continuation<Object> k); }

    @SuppressWarnings("unchecked")
    static Object run(Suspend f) throws Exception {
        return BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> f.call((kotlin.coroutines.Continuation<Object>) (kotlin.coroutines.Continuation<?>) cont));
    }

    static Map<String, String> meta(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    static final String[] VOCAB = {"gradle", "build", "daemon", "memory", "recall", "index", "vector", "bank", "lineage", "compile", "kotlin", "rust", "test", "cache", "session", "agent",
        "workflow", "queue", "schema", "sqlite", "token", "prompt", "graph", "edge", "node", "summary", "phrase", "category", "salience", "confidence", "hub", "fan", "decay", "weight", "score", "rank",
        "fusion", "keyword", "alias", "tag"};

    /** The toy embedder both sides implement: 8 dimensions from word hashes. */
    static class Toy implements TextEmbedder {
        public String getId() { return "toy"; }
        public int getVersion() { return 1; }
        public int getDimension() { return 8; }
        public Object embed(List<String> texts, kotlin.coroutines.Continuation<? super List<float[]>> k) {
            List<float[]> out = new ArrayList<>();
            for (String t : texts) {
                float[] v = new float[8];
                for (String w : t.toLowerCase().split("[^\\p{L}\\p{N}]+")) {
                    if (w.length() < 2) continue;
                    int h = w.hashCode();
                    v[Math.floorMod(h, 8)] += 1f;
                    v[Math.floorMod(h >>> 3, 8)] += 0.5f;
                }
                out.add(v);
            }
            return out;
        }
    }

    static String esc(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; }

    static String ids(List<MemoryNode> nodes) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < nodes.size(); i++) b.append(i > 0 ? "," : "").append(esc(nodes.get(i).getId().getValue()));
        return b.append("]").toString();
    }

    static String hits(List<MemoryRecallHit> hits) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < hits.size(); i++) {
            MemoryRecallHit h = hits.get(i);
            b.append(i > 0 ? "," : "").append("{\"id\":").append(esc(h.getNode().getId().getValue())).append(",\"score\":").append(h.getScore())
                .append(",\"conflicts\":").append(ids(h.getConflicts())).append(",\"deliberations\":").append(ids(h.getDeliberations()))
                .append(",\"outline\":").append(ids(h.getOutline())).append(",\"validUntil\":").append(h.getValidUntilEpochMillis() == null ? "null" : h.getValidUntilEpochMillis().toString())
                .append(",\"pairs\":[");
            List<MemoryPairSummary> ps = h.getPairSummaries();
            for (int j = 0; j < ps.size(); j++) b.append(j > 0 ? "," : "").append(esc(ps.get(j).getEdgeId().getValue()));
            b.append("]}");
        }
        return b.append("]").toString();
    }

    static MemoryNode node(String id, MemoryNodeKind kind, String text, Set<MemoryEpisodeId> eps, float sal, float conf, long at, Map<String, String> md) {
        return new MemoryNode(new MemoryNodeId(id), kind, text, eps, new LinkedHashSet<>(), sal, conf, at, md, at);
    }

    static MemoryEdge edge(String id, String from, String to, MemoryRelationKind rel, float w, long at, Map<String, String> md) {
        return new MemoryEdge(new MemoryEdgeId(id), new MemoryNodeId(from), new MemoryNodeId(to), rel, w, at, md);
    }

    /** Kotlin's synthetic default-arguments constructor: every optional parameter defaulted (mask bits 1..6), except the embedder. */
    static GraphMemoryTool tool(SqlMemoryStore store, TextEmbedder embedder) throws Exception {
        for (java.lang.reflect.Constructor<?> c : GraphMemoryTool.class.getDeclaredConstructors()) {
            if (c.getParameterCount() == 9) {
                int mask = 2 | 4 | 8 | 32 | 64 | (embedder == null ? 16 : 0);
                return (GraphMemoryTool) c.newInstance(store, null, null, null, embedder, false, null, mask, null);
            }
        }
        throw new IllegalStateException("no synthetic constructor");
    }

    public static void main(String[] args) throws Exception {
        File bank = new File(args[0]);
        bank.getParentFile().mkdirs();
        bank.delete();
        SqlMemoryStore store = DesktopSqlMemoryStoreKt.desktopSqlMemoryStore(bank, false);
        Random rnd = new Random(42);
        MemoryEpisodeId[] eps = {new MemoryEpisodeId("ep-a"), new MemoryEpisodeId("ep-b"), new MemoryEpisodeId("ep-c")};
        String[] projects = {"p1", "p1", "p2"};
        List<MemoryEpisode> episodes = new ArrayList<>();
        for (int i = 0; i < 3; i++)
            episodes.add(new MemoryEpisode(eps[i], "session-" + i, projects[i], "run-" + i, "wfdef-" + (i % 2), "task-" + i, null, i == 2 ? "reviewer" : "coder", "prompt " + i, List.of(), 1000L + i, null, i == 0 ? 500L : null));
        List<MemoryNode> nodes = new ArrayList<>();
        List<MemoryEdge> edges = new ArrayList<>();
        // 40 contexts
        long t = 2000;
        List<String[]> ctxWords = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            int n = 4 + rnd.nextInt(6);
            String[] w = new String[n];
            for (int j = 0; j < n; j++) w[j] = VOCAB[rnd.nextInt(VOCAB.length)];
            ctxWords.add(w);
            nodes.add(node(String.format("ctx-%02d", i), MemoryNodeKind.Context, String.join(" ", w) + (i % 7 == 0 ? " and the daemon startup repeats" : ""), Set.of(eps[i % 3]),
                0.3f + (rnd.nextInt(7)) / 10f, 0.5f + (rnd.nextInt(6)) / 10f, t += 10, meta()));
        }
        // tags for every vocab word: NounTag with aliases/keywords; Indexes edges to contexts that hold the word
        for (int v = 0; v < VOCAB.length; v++) {
            String w = VOCAB[v];
            Map<String, String> md = (v % 3 == 0) ? meta("aliases", w + "s " + w + "-tool", "keywords", w + ":1.00|" + VOCAB[(v + 1) % VOCAB.length] + ":0.45") : meta("keywords", w + ":1.00");
            nodes.add(node("tag-" + w, v % 5 == 4 ? MemoryNodeKind.VerbTag : MemoryNodeKind.NounTag, w, Set.of(eps[v % 3]), 0.4f + (v % 5) / 10f, 0.9f, t += 10, md));
            for (int i = 0; i < ctxWords.size(); i++)
                if (Arrays.asList(ctxWords.get(i)).contains(w))
                    edges.add(edge("tag-" + w + ":indexes:ctx-" + String.format("%02d", i), "tag-" + w, String.format("ctx-%02d", i), MemoryRelationKind.Indexes, 0.6f + (i % 4) / 10f, t += 1, meta("basis", "lexical:NounLemma")));
        }
        // phrases and categories
        for (int i = 0; i < 8; i++) {
            nodes.add(node("phr-" + i, MemoryNodeKind.Phrase, VOCAB[i] + " " + VOCAB[i + 8] + " handling", Set.of(eps[i % 3]), 0.5f, 1f, t += 10, meta()));
            edges.add(edge("phr-" + i + ":composes:tag-" + VOCAB[i], "phr-" + i, "tag-" + VOCAB[i], MemoryRelationKind.Composes, 0.8f, t += 1, meta()));
            edges.add(edge("phr-" + i + ":composes:ctx-" + String.format("%02d", i), "phr-" + i, String.format("ctx-%02d", i), MemoryRelationKind.Composes, 0.7f, t += 1, meta()));
        }
        for (int i = 0; i < 3; i++) {
            nodes.add(node("cat-" + i, MemoryNodeKind.Category, "area " + VOCAB[20 + i], Set.of(eps[i]), 0.6f, 1f, t += 10, meta("aliases", "topic " + VOCAB[20 + i])));
            for (int k = 0; k < 4; k++) edges.add(edge("cat-" + i + ":categorizes:phr-" + (i + k), "cat-" + i, "phr-" + (i + k), MemoryRelationKind.Categorizes, 0.75f, t += 1, meta()));
        }
        // summaries: short, and superseding three contexts each (the contexts are 4+ words; summaries 3)
        for (int i = 0; i < 3; i++) {
            nodes.add(node("sum-" + i, MemoryNodeKind.Summary, VOCAB[i] + " " + VOCAB[i + 1] + " " + VOCAB[i + 2], Set.of(eps[i]), 0.7f, 0.9f, t += 10, meta()));
            for (int k = 0; k < 2; k++)
                edges.add(edge("sum-" + i + ":supersedes:ctx-" + String.format("%02d", i * 5 + k + 1), "sum-" + i, String.format("ctx-%02d", i * 5 + k + 1), MemoryRelationKind.Supersedes, 1f, t += 1, meta("validUntil", String.valueOf(t))));
        }
        // similar links, some in a hub group
        for (int i = 0; i < 25; i++) {
            int a = rnd.nextInt(40), b = (a + 1 + rnd.nextInt(38)) % 40;
            Map<String, String> md = i < 12 ? meta("group", "session-1", "basis", "scope:session") : (i < 16 ? meta("basis", "lexical:NounSense", "featureKind", "NounSense") : meta());
            edges.add(edge("sim-" + i + ":" + a + ":" + b, String.format("ctx-%02d", a), String.format("ctx-%02d", b), i % 2 == 0 ? MemoryRelationKind.SimilarTo : MemoryRelationKind.AssociatedWith, 0.5f + (i % 5) / 10f, t += 1, md));
        }
        edges.add(edge("div-0", "ctx-30", "ctx-31", MemoryRelationKind.Diverges, 1f, t += 1, meta()));
        final MemoryStoreMutation m1 = new MemoryStoreMutation(episodes, List.of(), List.of(), List.of(), List.of(), List.of());
        final MemoryStoreMutation m2 = new MemoryStoreMutation(List.of(), List.of(), nodes, edges, List.of(), List.of());
        if (!(Boolean) run(k -> store.commit(0L, m1, k))) throw new IllegalStateException("m1");
        if (!(Boolean) run(k -> store.commit(1L, m2, k))) throw new IllegalStateException("m2");
        store.close();

        // Recall runs on a copy: it may write pair summaries into the bank.
        Path copy = Files.createTempFile("oracle", ".db");
        Files.copy(bank.toPath(), copy, StandardCopyOption.REPLACE_EXISTING);
        SqlMemoryStore s2 = DesktopSqlMemoryStoreKt.desktopSqlMemoryStore(copy.toFile(), false);
        GraphMemoryTool plain = tool(s2, null);
        GraphMemoryTool semantic = tool(s2, new Toy());

        String[][] grips = {
            // text, resolution, max, includeConflicts, projectId, expansion (comma), validAt, embedder
            {"gradle build slow", "Tag", "12", "true", "", "", "", "0"},
            {"memory recall index", "Tag", "12", "true", "", "", "", "0"},
            {"daemon startup", "Context", "12", "true", "", "", "", "0"},
            {"daemon startup", "Tag", "5", "true", "", "", "", "0"},
            {"the and of", "Tag", "12", "true", "", "", "", "0"},
            {"vector", "Context", "6", "false", "", "", "", "0"},
            {"vector bank lineage", "Phrase", "12", "true", "", "", "", "0"},
            {"build test cache", "Summary", "12", "true", "", "", "", "0"},
            {"memory area", "Category", "12", "true", "", "", "", "0"},
            {"sqlite schema queue", "Context", "12", "true", "p1", "", "", "0"},
            {"sqlite schema queue", "Context", "12", "true", "p2", "", "", "0"},
            {"score rank fusion", "Tag", "12", "true", "", "compile,kotlin", "", "0"},
            {"gradle", "Context", "40", "true", "", "", "", "0"},
            {"gradle daemon", "Context", "12", "true", "", "", "2300", "0"},
            {"gradle daemon", "Context", "12", "true", "", "", "99999", "0"},
            {"graph edge node", "Tag", "12", "true", "", "", "", "1"},
            {"agent workflow prompt", "Context", "12", "true", "", "", "", "1"},
            {"hub fan decay weight", "Tag", "8", "true", "p1", "", "", "1"},
        };
        StringBuilder out = new StringBuilder("{\"cases\":[");
        boolean first = true;
        for (String[] g : grips) {
            MemoryQuery q = new MemoryQuery(g[0], MemoryResolution.valueOf(g[1]), Integer.parseInt(g[2]), Boolean.parseBoolean(g[3]), g[4].isEmpty() ? null : g[4], null, null, null, null, null,
                g[5].isEmpty() ? List.of() : Arrays.asList(g[5].split(",")), g[6].isEmpty() ? null : Long.valueOf(g[6]));
            GraphMemoryTool tool = g[7].equals("1") ? semantic : plain;
            MemoryRecallBundle b = (MemoryRecallBundle) run(k -> tool.grip(q, (kotlin.coroutines.Continuation<? super MemoryRecallBundle>) (kotlin.coroutines.Continuation<?>) k));
            out.append(first ? "" : ",").append("{\"op\":\"grip\",\"text\":").append(esc(g[0])).append(",\"resolution\":").append(esc(g[1])).append(",\"max\":").append(g[2]).append(",\"conflicts\":").append(g[3])
                .append(",\"project\":").append(g[4].isEmpty() ? "null" : esc(g[4])).append(",\"expansion\":").append(esc(g[5])).append(",\"validAt\":").append(g[6].isEmpty() ? "null" : g[6]).append(",\"embedder\":").append(g[7].equals("1"))
                .append(",\"hits\":").append(hits(b.getHits())).append("}");
            first = false;
        }
        String[][] tagQueries = {{"gradle,daemon", "Tag", "12"}, {"build", "Context", "12"}, {"memory recall", "Category", "12"}, {"vector", "Phrase", "6"}, {"nothing-here", "Tag", "12"}};
        for (String[] g : tagQueries) {
            MemoryTagQuery q = new MemoryTagQuery(Arrays.asList(g[0].split(",")), MemoryResolution.valueOf(g[1]), Integer.parseInt(g[2]), true, new MemoryBankScope(null, null, null, null, null, null), null);
            MemoryRecallBundle b = (MemoryRecallBundle) run(k -> plain.grip(q, (kotlin.coroutines.Continuation<? super MemoryRecallBundle>) (kotlin.coroutines.Continuation<?>) k));
            out.append(",{\"op\":\"tags\",\"tags\":").append(esc(g[0])).append(",\"resolution\":").append(esc(g[1])).append(",\"max\":").append(g[2]).append(",\"hits\":").append(hits(b.getHits())).append("}");
        }
        String[][] expands = {{"tag-gradle", "Context", "12"}, {"ctx-03", "Tag", "12"}, {"phr-2", "Category", "5"}, {"cat-1", "Context", "20"}, {"ctx-01", "Context", "12"}};
        for (String[] g : expands) {
            @SuppressWarnings("unchecked")
            List<MemoryRecallHit> hs = (List<MemoryRecallHit>) run(k -> plain.expand(new MemoryNodeId(g[0]), MemoryResolution.valueOf(g[1]), Integer.parseInt(g[2]), true, (kotlin.coroutines.Continuation<? super List<MemoryRecallHit>>) (kotlin.coroutines.Continuation<?>) k));
            out.append(",{\"op\":\"expand\",\"node\":").append(esc(g[0])).append(",\"resolution\":").append(esc(g[1])).append(",\"max\":").append(g[2]).append(",\"hits\":").append(hits(hs)).append("}");
        }
        for (String term : new String[]{"gradle", "daemon", "the", "nothing", "alias"}) {
            MemoryTermFrequency f = (MemoryTermFrequency) run(k -> plain.termFrequency(term, (kotlin.coroutines.Continuation<? super MemoryTermFrequency>) (kotlin.coroutines.Continuation<?>) k));
            out.append(",{\"op\":\"frequency\",\"term\":").append(esc(term)).append(",\"memories\":").append(f.getMemories()).append(",\"total\":").append(f.getTotal()).append("}");
        }
        out.append("]}");
        Files.writeString(Path.of(args[1]), out.toString());
        System.out.println("wrote " + args[0] + " and " + args[1]);
        s2.close();
    }
}
