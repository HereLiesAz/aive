// FROZEN: the Kotlin this drove, or the jar it was driven from (`memoryServer`), is gone, so it cannot be run again. It is kept to say how the fixture was made. 111 of its expectations were since changed on purpose: a verb keeps its own verb (tests/jvm_lexical_features_parity.rs).
// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_lexical_features_fixture.txt: the Kotlin lexical analyzer (memoryLexicalFeatures,
// memoryLexicalTerms, strongestMemoryLexicalPairEvidence under RuleBasedMemoryLexicon), DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar
// of the memoryServer install; it must still contain those Kotlin classes, which main deletes), not transcribed.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-lexical-features-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_lexical_features_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; "-" is empty. Lines: "T text FEATURES TERMS" with FEATURES = kind:hvalue:confidenceBits comma-joined,
// TERMS = hterm comma-joined; "P left right EVIDENCE" with EVIDENCE = kind:hvalue:weightBits or "-". SplitMix64, seed 43.
import com.hereliesaz.geministrator.memory.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_lexical_features_fixture {
    static long state = 43;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }
    static String h(String s) { if (s.isEmpty()) return "-"; StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String fbits(float f) { return Integer.toString(Float.floatToRawIntBits(f)); }

    static final String[] SUBJECTS = { "the cache", "the queue", "a token", "the session", "the parser", "the bank", "a vector", "the index", "the schema", "the worker", "Aive", "the keeper", "service", "Les services" };
    static final String[] VERBS = { "builds", "wrote", "saved", "fetches", "deleted", "verify", "deploys", "parses", "sent", "loaded", "removes", "runs", "merged", "reads", "is", "ponders", "writing", "tested", "persists", "got" };
    static final String[] OBJECTS = { "the report", "a bank", "the vector", "records", "the config", "files", "the lineage", "an edge", "caches", "the sessions", "índice", "cache", "boxes", "queries" };
    static final String[] CODE = { "`fooBar`", "`MemoryTool.recall()`", "src/main/App.kt", "class Foo", "git commit", "fun parseAll(x)", "https://example.com/a", "POST /api/v1", "MemoryStore_load", "`` ", "Errno_Exception", "SyncWorker", "x.y" };

    static String text() {
        StringBuilder b = new StringBuilder();
        if (chance(85)) b.append(pick(SUBJECTS)).append(' ').append(pick(VERBS)).append(' ').append(pick(OBJECTS));
        else b.append(pick(OBJECTS));
        if (chance(40)) b.append(' ').append(pick(CODE));
        if (chance(10)) b.append(' ').append(pick(VERBS)).append('.');
        if (chance(3)) return "";
        return b.toString();
    }

    static String ev(MemoryLexicalPairEvidence e) { return e == null ? "-" : e.getKind().name() + ":" + h(e.getValue()) + ":" + fbits(e.getWeight()); }

    public static void main(String[] args) {
        MemoryLexicon lex = RuleBasedMemoryLexicon.INSTANCE;
        for (int i = 0; i < 600; i++) {
            String t = text();
            MemoryLexicalAnalysis a = MemoryLexicalSemanticsKt.memoryLexicalFeatures(t, lex);
            String feats = a.getFeatures().isEmpty() ? "-" : a.getFeatures().stream().map(f -> f.getKind().name() + ":" + h(f.getValue()) + ":" + fbits(f.getConfidence())).collect(Collectors.joining(","));
            Set<String> terms = MemoryLexicalSemanticsKt.memoryLexicalTerms(t, lex);
            String ts = terms.isEmpty() ? "-" : terms.stream().map(gen_jvm_memory_lexical_features_fixture::h).collect(Collectors.joining(","));
            System.out.println("T " + h(t) + " " + feats + " " + ts);
        }
        for (int i = 0; i < 1500; i++) {
            String l = text(), r = chance(30) ? l : text();
            System.out.println("P " + h(l) + " " + h(r) + " " + ev(MemoryLexicalPairEvidenceKt.strongestMemoryLexicalPairEvidence(l, r, lex)));
        }
    }
}
