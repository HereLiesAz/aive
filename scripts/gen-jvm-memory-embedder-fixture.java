// FROZEN: the Kotlin this drove, or the jar it was driven from (`memoryServer`), is gone, so it cannot be run again. It is kept to say how the fixture was made.
// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_embedder_fixture.txt: the Kotlin BuiltInTextEmbedder (vector/TextEmbedder.kt) -- the hashing
// embedder -- DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar of the memoryServer install), not transcribed: its id, version and the raw bits of every
// component of embedOne(text), with and without a concept function (a pure function of the word's String.hashCode, written the same way in the Rust test).
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-embedder-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_embedder_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes (a lone surrogate is written as the replacement character; none is generated); floats are raw IEEE-754 bits.
//   I EMB <dimension> <concepts 0|1> <hexText>        O <id> <version> <bits,bits,...>
import com.hereliesaz.geministrator.vector.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class gen_jvm_memory_embedder_fixture {
    static long state = 81;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }

    static final String[] WORDS = { "retrying", "failed", "builds", "the", "and", "database", "Postgres", "workflow", "SQLWorkflowPersistence", "store_path", "src/main/Kotlin.kt",
        "running", "making", "cases", "stopped", "queries", "classes", "boxes", "matches", "wishes", "process", "glass", "a", "I", "x9", "42", "3rd", "é", "café", "naïve", "ΣΊΣΥΦΟΣ",
        "Straße", "İstanbul", "日本語", "データベース", "\uD835\uDCB3ab", "emoji\uD83D\uDE00go", "HTTPServer", "parseJSONFile", "kebab-case-word", "memory", "recall", "index", "graph", "the-and-of", "ing", "ed", "es", "ies", "ss", "ee", "bb", "ll" };
    static final String[] SEPS = { " ", " ", " ", ", ", ". ", "\n", "  ", " - ", "/", "_" };

    static String text() {
        int n = chance(10) ? 0 : chance(8) ? 40 + rnd(80) : 1 + rnd(14);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) { if (i > 0) b.append(pick(SEPS)); b.append(pick(WORDS)); if (chance(10)) b.append(rnd(100)); }
        return b.toString();
    }

    public static void main(String[] args) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 700; i++) {
            int dim = chance(40) ? 384 : 32 + rnd(400);
            boolean concepts = chance(40);
            String text = text();
            BuiltInTextEmbedder e = concepts
                ? new BuiltInTextEmbedder(dim, w -> { int hc = w.hashCode(); int len = hc & 3; int[] r = new int[len]; for (int k = 0; k < len; k++) r[k] = (hc >>> (3 + 5 * k)) % 50; return r; })
                : new BuiltInTextEmbedder(dim, null);
            float[] v = e.embedOne(text);
            StringBuilder bits = new StringBuilder();
            for (int k = 0; k < v.length; k++) { if (k > 0) bits.append(','); bits.append(Float.floatToRawIntBits(v[k])); }
            out.append("I EMB ").append(dim).append(' ').append(concepts ? 1 : 0).append(' ').append(text.isEmpty() ? "-" : h(text)).append('\n');
            out.append("O ").append(e.getId()).append(' ').append(e.getVersion()).append(' ').append(bits).append('\n');
        }
        System.out.print(out);
    }
}
