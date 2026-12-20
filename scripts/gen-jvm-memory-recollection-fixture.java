// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_recollection_fixture.txt: the Kotlin MemoryRecollectionLinker (MemoryRecollectionLinker.kt) --
// Recalled edges from a consolidated session's strongest memories to what it recalled, and AssociatedWith edges between memories recalled together
// again and again -- DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar of the memoryServer install) against its own InMemoryMemoryStore, not transcribed.
// A case is a scenario: steps over one store and one linker, in order. The commit-conflict retry needs a second writer and is covered by a Rust unit test only.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-recollection-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_recollection_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; "-" is empty. Input line "I REC <linkEvery> <maxLinks> <step>/<step>/..." with steps
//   A;<episode>|<episode>...;<node>|<node>...   add sessions (episode = hexId:chunks:status, chunks = recalled lists joined by "+", each a comma list of hex ids
//                                                or "-"; status P/R/F/C) and memories (node = hexId:Kind:salienceBits:sourceEpisodes joined by "~")
//   Q;<hexEpisodeId>                            the session's queue entry becomes Complete
//   R;<now>;<maxEdges>                          linker.refresh(now, maxEdges)
// Output line "O <count>=<edges added to the store by that refresh, ';'-fields, '|'-joined or '-'>/..." one per R.
import com.hereliesaz.geministrator.memory.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_recollection_fixture {
    static long state = 41;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }

    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String fbits(float f) { return Integer.toString(Float.floatToRawIntBits(f)); }
    static String meta(Map<String, String> m) { return m.isEmpty() ? "-" : new TreeMap<>(m).entrySet().stream().map(e -> h(e.getKey()) + "=" + h(e.getValue())).collect(Collectors.joining(",")); }
    static final StringBuilder out = new StringBuilder();

    static <T> T run(java.util.function.Function<kotlin.coroutines.Continuation<? super T>, Object> f) throws Exception {
        @SuppressWarnings("unchecked") T r = (T) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> f.apply((kotlin.coroutines.Continuation) cont));
        return r;
    }

    static final String[] POOL = { "n0", "n1", "n2", "n3", "n4", "n5", "n6", "é7", "\uD835\uDCB3", "\uFF5Az", "gone" };
    static final String[] KINDS = { "Context", "Summary", "Context", "Summary", "NounTag", "Phrase" };
    static final float[] SALIENCE = { 0.1f, 0.3f, 0.5f, 0.5f, 0.7f, 0.9f, 1.0f, 0.0f };
    static final String[] STATUS = { "P", "R", "F", "C", "C", "C" };
    static int episodeCounter = 0, nodeCounter = 0;

    static void scenario() throws Exception {
        episodeCounter = 0; nodeCounter = 0;
        int linkEvery = pick(new Integer[] { 1, 1, 2, 2, 3, 3, 4 }), maxLinks = pick(new Integer[] { 1, 2, 4, 4, 6 });
        List<String> steps = new ArrayList<>(), outs = new ArrayList<>();
        InMemoryMemoryStore store = new InMemoryMemoryStore();
        MemoryRecollectionLinker linker = new MemoryRecollectionLinker(store, linkEvery, maxLinks);
        Set<String> usedNodes = new HashSet<>();
        List<String> episodes = new ArrayList<>(), pending = new ArrayList<>(); // pending: ids whose queue entry is not Complete
        long sequence = 0;
        int ops = 4 + rnd(9);
        for (int k = 0; k < ops; k++) {
            int kind = rnd(10);
            if (kind < 5 || episodes.isEmpty()) {
                int n = 2 + rnd(4);
                List<MemoryEpisode> eps = new ArrayList<>(); List<MemoryQueueEntry> queue = new ArrayList<>(); List<MemoryNode> nodes = new ArrayList<>();
                List<String> es = new ArrayList<>(), ns = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    String id = "s" + (episodeCounter++);
                    int chunkCount = 1 + rnd(3);
                    List<MemorySourceChunk> chunks = new ArrayList<>(); List<String> enc = new ArrayList<>();
                    for (int c = 0; c < chunkCount; c++) {
                        List<String> recalled = new ArrayList<>();
                        if (chance(70)) { int m = rnd(5); for (int r = 0; r < m; r++) recalled.add(chance(70) ? POOL[rnd(5)] : pick(POOL)); }
                        chunks.add(new MemorySourceChunk(new MemoryChunkId(id + ":" + c), new MemoryEpisodeId(id), c, MemorySourceKind.Message, "label", "text", recalled));
                        enc.add(recalled.isEmpty() ? "-" : recalled.stream().map(gen_jvm_memory_recollection_fixture::h).collect(Collectors.joining(",")));
                    }
                    String st = pick(STATUS);
                    MemoryQueueStatus status = switch (st) { case "P" -> MemoryQueueStatus.Pending; case "R" -> MemoryQueueStatus.Processing; case "F" -> MemoryQueueStatus.Failed; default -> MemoryQueueStatus.Complete; };
                    eps.add(new MemoryEpisode(new MemoryEpisodeId(id), "session-" + id, null, null, null, null, null, null, "prompt", chunks, 100 + episodeCounter, null, null));
                    queue.add(new MemoryQueueEntry(new MemoryQueueId("q" + id), ++sequence, new MemoryEpisodeId(id), MemoryConsolidationStage.Sectioning, 0, 0, status, MemoryQueuePriority.Normal, 0, null, 100 + episodeCounter));
                    es.add(h(id) + ":" + String.join("+", enc) + ":" + st);
                    episodes.add(id);
                    if (status != MemoryQueueStatus.Complete) pending.add(id);
                }
                int nn = rnd(6);
                for (int i = 0; i < nn; i++) {
                    boolean pooled = chance(45);
                    String id = pooled ? POOL[rnd(POOL.length - 1)] : "p" + (nodeCounter++);
                    if (!usedNodes.add(id)) continue;
                    String sk = pick(KINDS); float sal = SALIENCE[rnd(SALIENCE.length)];
                    Set<MemoryEpisodeId> from = new LinkedHashSet<>(); List<String> fromEnc = new ArrayList<>();
                    if (!pooled || chance(30)) { int m = rnd(3); for (int j = 0; j < m; j++) { String e = episodes.get(rnd(episodes.size())); if (from.add(new MemoryEpisodeId(e))) fromEnc.add(h(e)); } }
                    nodes.add(new MemoryNode(new MemoryNodeId(id), MemoryNodeKind.valueOf(sk), "Memory " + id + " says the cache is warm.", from, new LinkedHashSet<>(), sal, 1f, 100 + nodeCounter, Map.of(), 100 + nodeCounter));
                    ns.add(h(id) + ":" + sk + ":" + fbits(sal) + ":" + (fromEnc.isEmpty() ? "-" : String.join("~", fromEnc)));
                }
                MemorySnapshot snap = run(c -> store.read(c));
                boolean ok = run(c -> store.commit(snap.getRevision(), new MemoryStoreMutation(eps, List.of(), nodes, List.of(), queue, List.of()), c));
                if (!ok) throw new IllegalStateException("the store refused a mutation");
                steps.add("A;" + String.join("|", es) + ";" + (ns.isEmpty() ? "-" : String.join("|", ns)));
            } else if (kind < 6 && !pending.isEmpty()) {
                String id = pending.remove(rnd(pending.size()));
                MemorySnapshot snap = run(c -> store.read(c));
                MemoryQueueEntry old = snap.getQueue().stream().filter(q -> q.getEpisodeId().getValue().equals(id)).findFirst().get();
                MemoryQueueEntry done = new MemoryQueueEntry(old.getId(), old.getSequence(), old.getEpisodeId(), old.getStage(), old.getCursor(), old.getPart(), MemoryQueueStatus.Complete, old.getPriority(), old.getAttempt(), old.getLastError(), old.getCreatedAtEpochMillis());
                boolean ok = run(c -> store.commit(snap.getRevision(), new MemoryStoreMutation(List.of(), List.of(), List.of(), List.of(), List.of(done), List.of()), c));
                if (!ok) throw new IllegalStateException("the store refused a queue upsert");
                steps.add("Q;" + h(id));
            } else {
                long now = 1_000 + rnd(1000);
                int max = chance(60) ? Integer.MAX_VALUE : rnd(5);
                MemorySnapshot before = run(c -> store.read(c));
                int count = run(c -> linker.refresh(now, max, c));
                MemorySnapshot after = run(c -> store.read(c));
                List<MemoryEdge> added = after.getEdges().subList(before.getEdges().size(), after.getEdges().size());
                if (added.size() != count) throw new IllegalStateException("count " + count + " added " + added.size());
                steps.add("R;" + now + ";" + max);
                outs.add(count + "=" + (added.isEmpty() ? "-" : added.stream().map(e -> String.join(";", h(e.getId().getValue()), h(e.getFrom().getValue()), h(e.getTo().getValue()), e.getRelation().name(), fbits(e.getWeight()),
                    Long.toString(e.getCreatedAtEpochMillis()), meta(e.getMetadata()))).collect(Collectors.joining("|"))));
            }
        }
        out.append("I REC ").append(linkEvery).append(' ').append(maxLinks).append(' ').append(String.join("/", steps)).append('\n');
        out.append("O ").append(outs.isEmpty() ? "-" : String.join("/", outs)).append('\n');
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 400; i++) scenario();
        System.out.print(out);
    }
}
