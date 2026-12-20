// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_semantic_fixture.txt: the Kotlin MemorySemanticAssociator (MemorySemanticAssociator.kt) -- AssociatedWith
// edges between memories whose saved vectors are close -- DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar of the memoryServer install), over its own
// InMemoryVectorStore and InMemoryMemoryStore, not transcribed. A case is one associator with its vectors, memories and earlier edges, and a list of link calls.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-semantic-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_semantic_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; floats are their raw IEEE-754 bits as decimal ints; "-" is empty. Input line
//   I SEM <thresholdBits> <perMemory> <hexSpace> <vectors> <nodes> <edges> <calls>
// with vectors = "|"-joined hexSpace:hexId:hash:bits,bits,..., nodes = "|"-joined hexIds, edges = "|"-joined hexEdgeId:hexFrom:hexTo, calls = "/"-joined
// <now>;<hexId>,<hexId>... Output line "O <count>=<edges added by that call, ';'-fields, '|'-joined or '-'>/..." one per call.
import com.hereliesaz.geministrator.memory.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_semantic_fixture {
    static long state = 51;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }

    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String fbits(float f) { return Integer.toString(Float.floatToRawIntBits(f)); }
    static String meta(Map<String, String> m) { return m.isEmpty() ? "-" : new TreeMap<>(m).entrySet().stream().map(e -> h(e.getKey()) + "=" + h(e.getValue())).collect(Collectors.joining(",")); }
    static final StringBuilder out = new StringBuilder();

    @SuppressWarnings({ "unchecked", "rawtypes" })
    static <T> T run(java.util.function.Function<kotlin.coroutines.Continuation<? super T>, Object> f) throws Exception {
        return (T) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> f.apply((kotlin.coroutines.Continuation) cont));
    }

    static final String[] IDS = { "a", "b", "c", "d", "e", "f", "g", "h", "é", "\uD835\uDCB3", "\uFF5A", "ghost" };
    static final float[] AXES = { 0f, 1f, -1f, 0.5f, 0.25f, 2f, 0.1f, 3f };

    static float[] vector(int dim, float[] base, int jitter) {
        float[] v = new float[dim];
        for (int i = 0; i < dim; i++) {
            if (base != null && chance(80)) v[i] = base[i] + (jitter == 0 ? 0f : (rnd(2 * jitter + 1) - jitter) / 100f);
            else v[i] = pick(boxed(AXES));
        }
        if (chance(3)) Arrays.fill(v, 0f);
        return v;
    }
    static Float[] boxed(float[] a) { Float[] r = new Float[a.length]; for (int i = 0; i < a.length; i++) r[i] = a[i]; return r; }

    static void scenario() throws Exception {
        int dim = 2 + rnd(3);
        float threshold = pick(new Float[] { 0.75f, 0.75f, 0.9f, 0.5f, 0.99f });
        int perMemory = pick(new Integer[] { 3, 3, 1, 2, 4 });
        String space = pick(new String[] { "s", "mini", "é" });
        float[][] bases = new float[1 + rnd(3)][];
        for (int i = 0; i < bases.length; i++) bases[i] = vector(dim, null, 0);
        InMemoryVectorStore vectors = new InMemoryVectorStore();
        List<StoredVector> saved = new ArrayList<>(); List<String> venc = new ArrayList<>();
        List<String> ids = new ArrayList<>(Arrays.asList(IDS));
        Collections.shuffle(ids, new Random(rnd(1000)));
        int nv = 2 + rnd(IDS.length - 1);
        for (int i = 0; i < nv; i++) {
            String id = ids.get(i);
            int d = chance(8) ? dim + 1 : dim;
            float[] v = chance(85) ? vector(d, d == dim ? bases[rnd(bases.length)] : null, rnd(12)) : vector(d, null, 0);
            int hash = rnd(5);
            String sp = chance(10) ? "other" : space;
            if (sp.equals(space)) saved.add(new StoredVector(id, hash, v));
            else { final String fsp = sp; final StoredVector sv = new StoredVector(id, hash, v); run(c -> vectors.save(fsp, List.of(sv), c)); }
            venc.add(h(sp) + ":" + h(id) + ":" + hash + ":" + IntStream.range(0, v.length).mapToObj(j -> fbits(v[j])).collect(Collectors.joining(",")));
        }
        run(c -> vectors.save(space, saved, c));
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        List<MemoryNode> nodes = new ArrayList<>(); List<String> nenc = new ArrayList<>();
        for (String id : IDS) if (!id.equals("ghost") && chance(88)) { nodes.add(new MemoryNode(new MemoryNodeId(id), MemoryNodeKind.Phrase, "text " + id, Set.of(), Set.of(), 0.5f, 1f, 1L, Map.of(), 1L)); nenc.add(h(id)); }
        MemorySnapshot s0 = run(c -> store.read(c));
        if (!nodes.isEmpty() && !(boolean) run(c -> store.commit(s0.getRevision(), new MemoryStoreMutation(List.of(), List.of(), nodes, List.of(), List.of(), List.of()), c))) throw new IllegalStateException();
        List<String> eenc = new ArrayList<>();
        if (nodes.size() >= 2 && chance(40)) {
            List<MemoryEdge> edges = new ArrayList<>();
            int ne = 1 + rnd(3);
            for (int i = 0; i < ne; i++) {
                String a = nodes.get(rnd(nodes.size())).getId().getValue(), b = nodes.get(rnd(nodes.size())).getId().getValue();
                if (a.equals(b)) continue;
                String lo = a.compareTo(b) < 0 ? a : b, hi = a.compareTo(b) < 0 ? b : a;
                String eid = chance(80) ? "semantic:" + space + ":" + lo + "|" + hi : "other:" + i;
                if (edges.stream().anyMatch(e -> e.getId().getValue().equals(eid))) continue;
                edges.add(new MemoryEdge(new MemoryEdgeId(eid), new MemoryNodeId(a), new MemoryNodeId(b), MemoryRelationKind.AssociatedWith, 0.5f, 1L, Map.of()));
                eenc.add(h(eid) + ":" + h(a) + ":" + h(b));
            }
            MemorySnapshot s1 = run(c -> store.read(c));
            if (!edges.isEmpty() && !(boolean) run(c -> store.commit(s1.getRevision(), new MemoryStoreMutation(List.of(), List.of(), List.of(), edges, List.of(), List.of()), c))) throw new IllegalStateException();
        }
        MemorySemanticAssociator associator = new MemorySemanticAssociator(store, vectors, space, threshold, perMemory);
        List<String> calls = new ArrayList<>(), outs = new ArrayList<>();
        int nc = 1 + rnd(3);
        for (int k = 0; k < nc; k++) {
            long now = 10 + rnd(1000);
            List<String> want = new ArrayList<>(); int m = rnd(6);
            for (int i = 0; i < m; i++) { String id = pick(IDS); if (!want.contains(id)) want.add(id); }
            MemorySnapshot before = run(c -> store.read(c));
            int count = run(c -> associator.link(want, now, c));
            MemorySnapshot after = run(c -> store.read(c));
            List<MemoryEdge> added = after.getEdges().subList(before.getEdges().size(), after.getEdges().size());
            if (added.size() != count) throw new IllegalStateException("count " + count + " added " + added.size());
            calls.add(now + ";" + (want.isEmpty() ? "-" : want.stream().map(gen_jvm_memory_semantic_fixture::h).collect(Collectors.joining(","))));
            outs.add(count + "=" + (added.isEmpty() ? "-" : added.stream().map(e -> String.join(";", h(e.getId().getValue()), h(e.getFrom().getValue()), h(e.getTo().getValue()), e.getRelation().name(), fbits(e.getWeight()),
                Long.toString(e.getCreatedAtEpochMillis()), meta(e.getMetadata()))).collect(Collectors.joining("|"))));
        }
        out.append("I SEM ").append(fbits(threshold)).append(' ').append(perMemory).append(' ').append(h(space)).append(' ').append(String.join("|", venc)).append(' ')
            .append(nenc.isEmpty() ? "-" : String.join("|", nenc)).append(' ').append(eenc.isEmpty() ? "-" : String.join("|", eenc)).append(' ').append(String.join("/", calls)).append('\n');
        out.append("O ").append(String.join("/", outs)).append('\n');
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 500; i++) scenario();
        System.out.print(out);
    }
}
