import com.hereliesaz.geministrator.memory.*;
import java.io.File;
import java.util.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;

/**
 * Writes tests/fixtures/kotlin-bank/memory.db with the REAL Kotlin SqlMemoryStore (desktopSqlMemoryStore), so
 * the Rust crate's tests read a file Kotlin produced. See tests/fixtures/README.md for how to run it.
 * Usage: java -cp "<install lib>/*" GenerateBank.java <output db file>
 */
public class GenerateBank {
    interface Suspend { Object call(kotlin.coroutines.Continuation<Object> k); }

    static Object run(Suspend f) throws Exception {
        return BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> f.call((kotlin.coroutines.Continuation<Object>) (kotlin.coroutines.Continuation<?>) cont));
    }

    static Map<String, String> meta(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    static MemoryNode node(String id, MemoryNodeKind kind, String text, Set<MemoryEpisodeId> eps, Set<MemorySectionId> secs, float sal, float conf, long at, Map<String, String> md) {
        return new MemoryNode(new MemoryNodeId(id), kind, text, eps, secs, sal, conf, at, md, at);
    }

    static MemoryEdge edge(String id, String from, String to, MemoryRelationKind rel, float w, long at, Map<String, String> md) {
        return new MemoryEdge(new MemoryEdgeId(id), new MemoryNodeId(from), new MemoryNodeId(to), rel, w, at, md);
    }

    public static void main(String[] args) throws Exception {
        File file = new File(args[0]);
        file.getParentFile().mkdirs();
        file.delete();
        SqlMemoryStore store = DesktopSqlMemoryStoreKt.desktopSqlMemoryStore(file, false);
        MemoryEpisodeId e1 = new MemoryEpisodeId("episode-1000-1a2b");
        MemoryEpisodeId e2 = new MemoryEpisodeId("episode-2000-3c4d");
        MemorySectionId s1 = new MemorySectionId("section-1");
        MemoryChunkId c1 = new MemoryChunkId("chunk-1");
        MemoryEpisode ep1 = new MemoryEpisode(e1, "session-a", "project-x", "run-1", null, null, null, "coder", "Make the gradle build faster",
            List.of(new MemorySourceChunk(c1, e1, 0, MemorySourceKind.Message, "Agent", "The gradle build takes four minutes because daemon startup repeats. Caf\u00e9 \uD83D\uDE00 unicode.", List.of()),
                    new MemorySourceChunk(new MemoryChunkId("chunk-2"), e1, 1, MemorySourceKind.Artifact, "mcp", "ran ./gradlew build", List.of("n-old"))),
            1000L, null, 900L);
        MemoryEpisode ep2 = new MemoryEpisode(e2, "session-b", null, null, null, null, null, null, "Second session", List.of(), 2000L, null, null);
        MemorySection sec1 = new MemorySection(s1, e1, new LinkedHashSet<>(List.of(c1)), 0, "The gradle build takes four minutes because daemon startup repeats.", meta("heading", "Build"));

        MemoryNode ctx = node("ctx-1", MemoryNodeKind.Context, "The gradle build takes four minutes because daemon startup repeats.", Set.of(e1), Set.of(s1), 0.8f, 1f, 1001L, meta());
        MemoryNode noun = node("noun-gradle", MemoryNodeKind.NounTag, "gradle", Set.of(e1), Set.of(), 0.7f, 0.9f, 1002L, meta("aliases", "gradlew build-tool", "keywords", "gradle:1.00|build tool:0.60"));
        MemoryNode verb = node("verb-build", MemoryNodeKind.VerbTag, "build", Set.of(e1), Set.of(), 0.5f, 1f, 1003L, meta());
        MemoryNode sum1 = node("sum-1", MemoryNodeKind.Summary, "The gradle build is slow because the daemon starts again for every run of the tool.", Set.of(e1), Set.of(s1), 0.6f, 0.8f, 1004L, meta("note", "first draft"));
        MemoryNode sum2 = node("sum-2", MemoryNodeKind.Summary, "Gradle builds are slow: the daemon restarts each run.", Set.of(e1), Set.of(s1), 0.6f, 0.8f, 1100L, meta());
        MemoryNode caf = node("ctx-2", MemoryNodeKind.Context, "Caf\u00e9 \uD83D\uDE00 s\u00e9ance: unicode text for the tokenizer.", Set.of(e2), Set.of(), 0.5f, 1f, 2001L, meta());

        MemoryStoreMutation m1 = new MemoryStoreMutation(List.of(ep1), List.of(sec1), List.of(ctx, noun, verb, sum1), List.of(
            edge("noun-gradle:indexes:ctx-1", "noun-gradle", "ctx-1", MemoryRelationKind.Indexes, 1f, 1005L, meta("basis", "lexical:NounLemma")),
            edge("verb-build:indexes:ctx-1", "verb-build", "ctx-1", MemoryRelationKind.Indexes, 0.9f, 1006L, meta()),
            edge("sum-1:summarizes:ctx-1", "sum-1", "ctx-1", MemoryRelationKind.Summarizes, 0.82f, 1007L, meta("group", "session-a", "basis", "scope:session"))
        ), List.of(new MemoryQueueEntry(new MemoryQueueId("q-1"), 1L, e1, MemoryConsolidationStage.Sectioning, 0, 0, MemoryQueueStatus.Pending, MemoryQueuePriority.Normal, 0, null, 1000L)), List.of());
        if (!(Boolean) run(k -> store.commit(0L, m1, k))) throw new IllegalStateException("commit 1 refused");

        MemoryStoreMutation m2 = new MemoryStoreMutation(List.of(ep2), List.of(), List.of(sum2, caf), List.of(
            edge("sum-2:supersedes:sum-1", "sum-2", "sum-1", MemoryRelationKind.Supersedes, 1f, 1100L, meta("validUntil", "1100")),
            edge("caf:similar:ctx-1", "ctx-2", "ctx-1", MemoryRelationKind.SimilarTo, 0.83f, 2002L, meta())
        ), List.of(), List.of("noun-gradle|verb-build"));
        if (!(Boolean) run(k -> store.commit(1L, m2, k))) throw new IllegalStateException("commit 2 refused");

        MemoryStoreMutation m3 = new MemoryStoreMutation(List.of(), List.of(), List.of(), List.of(), List.of(
            new MemoryQueueEntry(new MemoryQueueId("q-1"), 1L, e1, MemoryConsolidationStage.Tags, 3, 1, MemoryQueueStatus.Failed, MemoryQueuePriority.Next, 2, "model said no", 1000L)), List.of());
        if (!(Boolean) run(k -> store.commit(2L, m3, k))) throw new IllegalStateException("commit 3 refused");

        run(k -> store.getVectors().save("hash:test:4", List.of(new StoredVector("ctx-1", "The gradle build takes four minutes because daemon startup repeats.".hashCode(), new float[]{1f, 0f, 0.5f, -0.25f}),
            new StoredVector("noun-gradle", "gradle".hashCode(), new float[]{0f, 1f, 0f, 0f})), k));
        store.close();
        System.out.println("wrote " + file);
    }
}
