// FROZEN: the Kotlin programmatic associator this drove was removed after 4d97a66e0 (Rust owns it); regenerate only from a jar built at that commit or earlier.
// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_programmatic_fixture.txt: the Kotlin programmatic associator's candidate pass
// (MemorySnapshot.programmaticAssociationCandidates, MemoryProgrammaticAssociations.kt) over generated banks, DRIVEN FROM THE REAL KOTLIN JAR (the
// shared-desktop.jar of the memoryServer install), not transcribed: episodes sharing sessions, runs, definitions, roles and projects, with ingest and
// valid times that fill the temporal rollup caps and open events; memories with exact cues, identifiers, shared sections and categories; condensations
// whose sources share associations (the overlap rule, with correlated evidence families); superseded memories; edges that already exist; limits.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-programmatic-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_programmatic_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; "-" is empty or null. Every case is two lines: "I ..." (the input) and "O ..." (what Kotlin returned).
// SplitMix64, seed 43.
import com.hereliesaz.geministrator.memory.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_programmatic_fixture {
    static long state = 43;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String hn(String s) { return s == null ? "-" : h(s); }
    static String hs(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_programmatic_fixture::h).collect(Collectors.joining(",")); }
    static String fbits(float f) { return Integer.toString(Float.floatToRawIntBits(f)); }
    static String meta(Map<String, String> m) { return m.isEmpty() ? "-" : new TreeMap<>(m).entrySet().stream().map(e -> h(e.getKey()) + "=" + h(e.getValue())).collect(Collectors.joining(",")); }
    static final StringBuilder out = new StringBuilder();

    @SuppressWarnings("unchecked")
    static <T> T run(java.util.function.Function<kotlin.coroutines.Continuation<? super T>, Object> f) throws Exception {
        return (T) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> f.apply((kotlin.coroutines.Continuation) cont));
    }

    static final String[] SESSIONS = { "s1", "s2", "sé" };
    static final String[] PROJECTS = { "p1", "p2", null, "p1" };
    static final String[] RUNS = { "r1", "r2", null, null };
    static final String[] DEFS = { "d1", "d2", null };
    static final String[] TASKS = { "t1", "t2", null };
    static final String[] ROLES = { "ro1", "ro2", null };
    static final String[] TEXTS = {
        "Deploy the release to production", "the cache is slow, optimise latency", "see https://example.com/a/b. for details", "fixed in commit abcdef1234567",
        "review #42 touched src/main/App.kt", "`fooBar` threw IllegalStateException", ":task-one is done", "update the readme documentation", "rotate the secret token and the auth key",
        "the build uses gradle to compile", "plain words with nothing special", "unit tests assert behaviour", "the schema migration persists json", "embedding model inference",
        "ui screen layout button", "ci workflow pipeline", "merge the branch and push", "configure the environment flags", "dependency upgrade bump", "api endpoint request response",
    };
    static final String[] TAGS = { "cache", "Cache", " cache ", "deploy", "Deploy", "security", "build", "the  cache" };

    static void scenario(int index) throws Exception {
        int ne = 1 + rnd(index % 25 == 24 ? 40 : 9);
        boolean wide = index % 25 == 24;
        List<MemoryEpisode> episodes = new ArrayList<>(); List<String> eenc = new ArrayList<>();
        long base = 1_700_000_000_000L;
        for (int i = 0; i < ne; i++) {
            String id = "e" + i + (chance(15) ? "é" : "");
            String project = pick(PROJECTS), wr = pick(RUNS), wd = pick(DEFS), td = pick(DEFS), tr = pick(TASKS), role = pick(ROLES);
            long gap = wide ? (long) rnd(40) * 3L * 3_600_000L : (chance(60) ? rnd(40) * 60_000L : rnd(5) * 3_600_000L * (1 + rnd(30)));
            long created = base + (i == 0 ? 0 : gap) + i * (chance(50) ? 0 : 1000L) + (chance(20) ? 0 : rnd(10_000_000));
            Long occurred = chance(40) ? Long.valueOf(base - (wide ? rnd(60) * 86_400_000L : rnd(3) * 7_200_000L) + rnd(4) * 300_000L) : null;
            episodes.add(new MemoryEpisode(new MemoryEpisodeId(id), pick(SESSIONS), project, wr, wd, tr, td, role, "prompt", List.of(), created, null, occurred));
            eenc.add(String.join(";", h(id), h(pick(SESSIONS)), hn(project), hn(wr), hn(wd), hn(tr), hn(td), hn(role), Long.toString(created), occurred == null ? "-" : Long.toString(occurred)));
        }
        // The encoding must say what the episode really holds: rebuild it from the objects.
        eenc.clear();
        for (MemoryEpisode e : episodes) eenc.add(String.join(";", h(e.getId().getValue()), h(e.getSourceSessionId()), hn(e.getProjectId()), hn(e.getWorkflowRunId()), hn(e.getWorkflowDefinitionId()), hn(e.getTaskRunId()), hn(e.getTaskDefinitionId()), hn(e.getRoleId()), Long.toString(e.getCreatedAtEpochMillis()), e.getOccurredAtEpochMillis() == null ? "-" : Long.toString(e.getOccurredAtEpochMillis())));

        int nn = 2 + rnd(wide ? 60 : 14);
        MemoryNodeKind[] kinds = { MemoryNodeKind.Context, MemoryNodeKind.NounTag, MemoryNodeKind.VerbTag, MemoryNodeKind.Phrase, MemoryNodeKind.Summary, MemoryNodeKind.Category, MemoryNodeKind.Frame };
        List<MemoryNode> nodes = new ArrayList<>(); List<String> nenc = new ArrayList<>();
        for (int i = 0; i < nn; i++) {
            String id = "n" + i + (chance(10) ? "é" : "");
            MemoryNodeKind kind = chance(90) ? kinds[rnd(6)] : kinds[6];
            boolean tagged = kind == MemoryNodeKind.NounTag || kind == MemoryNodeKind.VerbTag || kind == MemoryNodeKind.Category;
            String text = tagged ? pick(TAGS) : pick(TEXTS) + (chance(30) ? " " + pick(TEXTS) : "");
            Set<MemoryEpisodeId> eps = new LinkedHashSet<>();
            int k = rnd(3);
            for (int j = 0; j < k; j++) eps.add(episodes.get(rnd(ne)).getId());
            if (eps.isEmpty() && chance(80)) eps.add(episodes.get(rnd(ne)).getId());
            Set<MemorySectionId> secs = new LinkedHashSet<>();
            if (chance(40)) secs.add(new MemorySectionId("sec" + rnd(4)));
            float salience = pick(new Float[] { 0.5f, 0.5f, 0.9f, 0.1f, 0.75f });
            long created = base + (chance(30) ? 5L : rnd(100_000_000));
            nodes.add(new MemoryNode(new MemoryNodeId(id), kind, text, eps, secs, salience, 1f, created, Map.of(), created));
            nenc.add(String.join(";", h(id), kind.name(), Long.toString(created), fbits(salience), hs(eps.stream().map(MemoryEpisodeId::getValue).collect(Collectors.toList())), hs(secs.stream().map(MemorySectionId::getValue).collect(Collectors.toList())), h(text)));
        }
        List<MemoryEdge> edges = new ArrayList<>(); List<String> edenc = new ArrayList<>();
        java.util.function.BiConsumer<MemoryEdge, String> addEdge = (e, rel) -> { edges.add(e); edenc.add(String.join(";", h(e.getId().getValue()), h(e.getFrom().getValue()), h(e.getTo().getValue()), rel, fbits(e.getWeight()), Long.toString(e.getCreatedAtEpochMillis()), meta(e.getMetadata()))); };
        Set<String> used = new HashSet<>();
        if (chance(35)) for (int i = 0, m = 1 + rnd(2); i < m && nn > 3; i++) {
            String a = nodes.get(rnd(nn)).getId().getValue(), b = nodes.get(rnd(nn)).getId().getValue();
            if (a.equals(b) || !used.add("sup:" + i)) continue;
            addEdge.accept(new MemoryEdge(new MemoryEdgeId("sup:" + i), new MemoryNodeId(a), new MemoryNodeId(b), MemoryRelationKind.Supersedes, 1f, 1L, Map.of()), "Supersedes");
        }
        // Condensations with sources that share associations.
        int ncond = chance(55) ? 1 + rnd(2) : 0;
        for (int q = 0; q < ncond && nn >= 6; q++) {
            String gen = nodes.get(rnd(nn)).getId().getValue();
            List<String> srcs = new ArrayList<>();
            for (int j = 0, m = 2 + rnd(3); j < m; j++) { String s = nodes.get(rnd(nn)).getId().getValue(); if (!s.equals(gen) && !srcs.contains(s)) srcs.add(s); }
            for (String s : srcs) addEdge.accept(new MemoryEdge(new MemoryEdgeId("cf:" + q + ":" + s), new MemoryNodeId(gen), new MemoryNodeId(s), MemoryRelationKind.ConsolidatedFrom, 1f, 1L, Map.of()), "ConsolidatedFrom");
            for (int j = 0, m = 3 + rnd(8); j < m; j++) {
                String s = pick(srcs.toArray(new String[0])), t = nodes.get(rnd(nn)).getId().getValue();
                if (s.equals(t)) continue;
                Map<String, String> md = new HashMap<>();
                if (chance(40)) md.put("evidenceFamily", pick(new String[] { "fa", "fb" }));
                if (chance(30)) md.put("evidencePolicy", pick(new String[] { "latest", "strongest" }));
                String eid = "ev:" + q + ":" + j;
                MemoryRelationKind rel = chance(50) ? MemoryRelationKind.SimilarTo : MemoryRelationKind.AssociatedWith;
                addEdge.accept(new MemoryEdge(new MemoryEdgeId(eid), new MemoryNodeId(s), new MemoryNodeId(t), rel, pick(new Float[] { 0.3f, 0.5f, 0.8f, 0.95f, 0.62f }), 2L + j, md), rel.name());
            }
        }
        List<MemorySection> sections = new ArrayList<>();
        for (int i = 0; i < 4; i++) sections.add(new MemorySection(new MemorySectionId("sec" + i), episodes.get(0).getId(), Set.of(), i, "section", Map.of()));
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        long rev0 = run(c -> store.revision(c));
        if (!(boolean) run(c -> store.commit(rev0, new MemoryStoreMutation(episodes, sections, nodes, edges, List.of(), List.of()), c))) throw new IllegalStateException();
        MemorySnapshot s1 = run(c -> store.read(c));
        List<MemoryEdge> first = MemoryProgrammaticAssociationsKt.programmaticAssociationCandidates(s1, 1L, Integer.MAX_VALUE, null, false);
        List<MemoryEdge> have = new ArrayList<>();
        for (MemoryEdge e : first) if (chance(20)) have.add(e);
        for (MemoryEdge e : have) edenc.add(String.join(";", h(e.getId().getValue()), h(e.getFrom().getValue()), h(e.getTo().getValue()), "AssociatedWith", fbits(e.getWeight()), Long.toString(e.getCreatedAtEpochMillis()), meta(e.getMetadata())));
        if (!have.isEmpty()) if (!(boolean) run(c -> store.commit(s1.getRevision(), new MemoryStoreMutation(List.of(), List.of(), List.of(), have, List.of(), List.of()), c))) throw new IllegalStateException();
        MemorySnapshot s2 = run(c -> store.read(c));
        long now = 100 + rnd(900);
        int limit = (wide || chance(60)) ? Integer.MAX_VALUE : 1 + rnd(30);
        boolean overlapOnly = chance(12);
        List<MemoryEdge> got = MemoryProgrammaticAssociationsKt.programmaticAssociationCandidates(s2, now, limit, null, overlapOnly);
        out.append("I PRG ").append(now).append(' ').append(limit == Integer.MAX_VALUE ? -1 : limit).append(' ').append(overlapOnly ? 1 : 0).append(' ')
            .append(String.join("|", eenc)).append(' ').append(String.join("|", nenc)).append(' ').append(edenc.isEmpty() ? "-" : String.join("|", edenc)).append('\n');
        out.append("O ").append(got.isEmpty() ? "-" : got.stream().map(e -> String.join(";", h(e.getId().getValue()), h(e.getFrom().getValue()), h(e.getTo().getValue()), fbits(e.getWeight()), Long.toString(e.getCreatedAtEpochMillis()), meta(e.getMetadata()))).collect(Collectors.joining("|"))).append('\n');
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 300; i++) scenario(i);
        System.out.print(out);
    }
}
