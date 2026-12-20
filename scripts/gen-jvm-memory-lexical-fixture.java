// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_lexical_fixture.txt: the Kotlin lexical associator's candidate pass
// (MemorySnapshot.lexicalAssociationCandidates, MemoryLexicalAssociations.kt) over generated banks, DRIVEN FROM THE REAL KOTLIN JAR (the
// shared-desktop.jar of the memoryServer install), not transcribed: texts built from a small vocabulary so features are shared, superseded and
// non-clerk memories, equal creation times, non-ASCII ids, a feature shared by more than the stop-feature count, edges that already exist, and limits.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-lexical-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_lexical_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; lists are comma- or bar-joined, "-" is empty. Every case is two lines: "I ..." (the input) and "O ..." (what
// Kotlin returned). SplitMix64, seed 41.
import com.hereliesaz.geministrator.memory.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_lexical_fixture {
    static long state = 41;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String fbits(float f) { return Integer.toString(Float.floatToRawIntBits(f)); }
    static String meta(Map<String, String> m) { return m.isEmpty() ? "-" : new TreeMap<>(m).entrySet().stream().map(e -> h(e.getKey()) + "=" + h(e.getValue())).collect(Collectors.joining(",")); }
    static final StringBuilder out = new StringBuilder();

    @SuppressWarnings("unchecked")
    static <T> T run(java.util.function.Function<kotlin.coroutines.Continuation<? super T>, Object> f) throws Exception {
        return (T) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> f.apply((kotlin.coroutines.Continuation) cont));
    }

    static final String[] SUBJECTS = { "the cache", "the queue", "a token", "the session", "the parser", "the bank", "a vector", "the index", "the schema", "the worker", "Aive", "the keeper" };
    static final String[] VERBS = { "builds", "wrote", "saved", "fetches", "deleted", "verify", "deploys", "parses", "sent", "loaded", "removes", "runs", "merged", "reads", "is", "ponders" };
    static final String[] OBJECTS = { "the report", "a bank", "the vector", "records", "the config", "files", "the lineage", "an edge", "caches", "the sessions", "índice" };
    static final String[] CODE = { "`fooBar`", "`MemoryTool.recall()`", "src/main/App.kt", "class Foo", "git commit", "fun parseAll(x)", "https://example.com/a", "POST /api/v1", "MemoryStore_load", "`` ", "Errno_Exception" };
    static final String[] IDS = { "a", "b", "c", "é", "\uD835\uDCB3", "\uFF5A", "n-1", "N1", "x:y" };

    static String text() {
        StringBuilder b = new StringBuilder();
        if (chance(85)) b.append(pick(SUBJECTS)).append(' ').append(pick(VERBS)).append(' ').append(pick(OBJECTS));
        else b.append(pick(OBJECTS));
        if (chance(35)) b.append(' ').append(pick(CODE));
        if (chance(10)) b.append(' ').append(pick(VERBS)).append('.');
        return b.toString();
    }

    static void scenario(int index) throws Exception {
        int n = index % 40 == 39 ? 120 : 2 + rnd(24);
        boolean flood = index % 40 == 39;
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        List<MemoryNode> nodes = new ArrayList<>(); List<String> nenc = new ArrayList<>();
        MemoryNodeKind[] kinds = { MemoryNodeKind.Context, MemoryNodeKind.NounTag, MemoryNodeKind.VerbTag, MemoryNodeKind.Phrase, MemoryNodeKind.Summary, MemoryNodeKind.Category, MemoryNodeKind.Frame, MemoryNodeKind.Outline };
        for (int i = 0; i < n; i++) {
            String id = (i < IDS.length && chance(60)) ? IDS[i] + i : "m" + i + (chance(20) ? "é" : "");
            MemoryNodeKind kind = chance(88) ? kinds[rnd(6)] : kinds[6 + rnd(2)];
            String text = flood ? "the system builds the cache " + (chance(30) ? text() : "") : text();
            long created = chance(30) ? 5L : 1L + rnd(50);
            nodes.add(new MemoryNode(new MemoryNodeId(id), kind, text, Set.of(), Set.of(), 0.5f, 1f, created, Map.of(), created));
            nenc.add(String.join(";", h(id), kind.name(), Long.toString(created), h(text)));
        }
        long rev0 = run(c -> store.revision(c));
        if (!(boolean) run(c -> store.commit(rev0, new MemoryStoreMutation(List.of(), List.of(), nodes, List.of(), List.of(), List.of()), c))) throw new IllegalStateException();
        List<MemoryEdge> edges = new ArrayList<>(); List<String> eenc = new ArrayList<>();
        int sup = chance(40) ? rnd(3) : 0;
        for (int i = 0; i < sup && n > 3; i++) {
            String a = nodes.get(rnd(n)).getId().getValue(), b = nodes.get(rnd(n)).getId().getValue();
            if (a.equals(b)) continue;
            String eid = "sup:" + i;
            edges.add(new MemoryEdge(new MemoryEdgeId(eid), new MemoryNodeId(a), new MemoryNodeId(b), MemoryRelationKind.Supersedes, 1f, 1L, Map.of()));
            eenc.add(String.join(";", h(eid), h(a), h(b), "Supersedes"));
        }
        if (!edges.isEmpty()) { MemorySnapshot s = run(c -> store.read(c)); if (!(boolean) run(c -> store.commit(s.getRevision(), new MemoryStoreMutation(List.of(), List.of(), List.of(), edges, List.of(), List.of()), c))) throw new IllegalStateException(); }
        // Edges that already exist: some of what a first pass would add.
        MemorySnapshot s1 = run(c -> store.read(c));
        List<MemoryEdge> first = MemoryLexicalAssociationsKt.lexicalAssociationCandidates(s1, 1L, RuleBasedMemoryLexicon.INSTANCE, Integer.MAX_VALUE, null);
        List<MemoryEdge> have = new ArrayList<>();
        for (MemoryEdge e : first) if (chance(25)) have.add(e);
        for (MemoryEdge e : have) eenc.add(String.join(";", h(e.getId().getValue()), h(e.getFrom().getValue()), h(e.getTo().getValue()), "AssociatedWith"));
        if (!have.isEmpty()) { if (!(boolean) run(c -> store.commit(s1.getRevision(), new MemoryStoreMutation(List.of(), List.of(), List.of(), have, List.of(), List.of()), c))) throw new IllegalStateException(); }
        MemorySnapshot s2 = run(c -> store.read(c));
        long now = 100 + rnd(900);
        int limit = chance(60) ? Integer.MAX_VALUE : 1 + rnd(12);
        List<MemoryEdge> got = MemoryLexicalAssociationsKt.lexicalAssociationCandidates(s2, now, RuleBasedMemoryLexicon.INSTANCE, limit, null);
        out.append("I LEX ").append(now).append(' ').append(limit == Integer.MAX_VALUE ? -1 : limit).append(' ').append(String.join("|", nenc)).append(' ').append(eenc.isEmpty() ? "-" : String.join("|", eenc)).append('\n');
        out.append("O ").append(got.isEmpty() ? "-" : got.stream().map(e -> String.join(";", h(e.getId().getValue()), h(e.getFrom().getValue()), h(e.getTo().getValue()), fbits(e.getWeight()), Long.toString(e.getCreatedAtEpochMillis()), meta(e.getMetadata()))).collect(Collectors.joining("|"))).append('\n');
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 200; i++) scenario(i);
        System.out.print(out);
    }
}
