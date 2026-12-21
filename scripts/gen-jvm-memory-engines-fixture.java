// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_engines_fixture.txt: the Kotlin summarizer chain's MODEL engine (the SummarySynthesizer clerk,
// abstractive, kept only if MemorySummarizerChain.validate passes it) and its CENTROID engine (an embedder's vectors, paragraphs ranked by cosine to the
// centroid), DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar of the memoryServer install). The engines are canned: the generator decides what the
// model answers (or that it throws) and what vectors the embedder returns (or that it fails, miscounts or returns an empty vector), and records both in the
// fixture, so the Rust side replays the same answers and only the chain's own logic is compared.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-engines-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_engines_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes (BMP text only); floats and doubles are raw IEEE-754 bits as decimal ints/longs; "-" is empty. Lines:
//   I MCH <S|P separator> <limit> <hexParagraph,...> <salienceDoubleBits,...> <forbid 0|1> <MODEL> <EMB>
//     MODEL = "-" (no model clerk) | "!" (throws) | "T<hexText>" (answers)
//     EMB   = "-" (no embedder) | "!" (throws) | "W" (one vector too few) | "Z" (an empty vector) | "V<floatBits,...;...>" (one vector per paragraph)
//   O <engine> <lastResort> <selected,> <hexText> <modelCalls> <embeddingCalls> <metrics: modelCalls,modelFailures,embeddingCalls,embeddingFailures>
import com.hereliesaz.geministrator.memory.*;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_engines_fixture {
    static long state = 4242;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String hs(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_engines_fixture::h).collect(Collectors.joining(",")); }
    static String fbits(float f) { return Integer.toString(Float.floatToRawIntBits(f)); }
    static String dbits(double d) { return Long.toString(Double.doubleToRawLongBits(d)); }
    static final StringBuilder out = new StringBuilder();

    static final String[] SUBJECTS = { "The build", "The gradle build", "Our CI pipeline", "The release workflow", "The test suite", "The login screen", "The API client", "The cache", "The token", "The upload" };
    static final String[] VERBS = { "failed", "passed", "was fixed", "was merged", "was deployed", "was upgraded", "is slow", "crashed", "timed out", "does not start", "is not enabled" };
    static final String[] TAILS = { "", " on the CI runner", " after the latest commit", " because of a missing secret", " in 42 seconds", " with 3 errors", " at version 1.2.3", " near the café", " twice", " with timeout \"30s\"", " on port 8080", ", which blocked the release" };
    static final String[] CUES = { "We decided to keep the old cache.", "error: failed to resolve the dependency.", "We should rerun the suite.", "Next step is to ship it.", "The right call was to wait.", "It is not safe to retry." };
    static final String[] JUDGES = { "The right answer is the first.", "This is wrong.", "We prefer the newer one.", "It is better now.", "Nothing is outdated.", "It should be the first.", "That one was chosen.", "The older run wins." };
    static String sentence() { return pick(SUBJECTS) + " " + pick(VERBS) + pick(TAILS) + "."; }
    static String para() {
        int n = 1 + rnd(chance(25) ? 5 : 3);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) { if (i > 0) b.append(' '); b.append(chance(12) ? pick(CUES) : sentence()); }
        return b.toString();
    }
    static final float[] LEVELS = { 0f, 0.1f, 0.3f, 0.5f, 0.7f, 0.9f, 1f };

    static List<Float> vectorOf(String text) {
        List<Float> v = new ArrayList<>();
        int hash = text.hashCode();
        for (int d = 0; d < 4; d++) v.add((((hash * (d + 3) * 2654435761L) >>> 7) % 2001 - 1000) / 1000f);
        return v;
    }

    static String firstSentence(String p) { int i = p.indexOf(". "); return i > 0 ? p.substring(0, i + 1) : p; }

    static void chainCase() throws Exception {
        int n = 1 + rnd(chance(20) ? 9 : 5);
        List<String> ps = new ArrayList<>();
        for (int i = 0; i < n; i++) ps.add(chance(6) ? sentence() : para());
        boolean spaced = chance(40);
        String sep = spaced ? " " : "\n\n";
        int total = ps.stream().mapToInt(String::length).sum() + sep.length() * (n - 1);
        int limit = chance(8) ? 1 + rnd(60) : Math.max(1, (int) (total * (0.2 + rnd(100) / 110.0)));
        List<Double> sal = new ArrayList<>();
        for (int i = 0; i < n; i++) sal.add((double) LEVELS[rnd(LEVELS.length)]);
        boolean forbid = chance(30);

        // The model's canned answer.
        String model; String modelText = null; boolean modelThrows = false;
        int mm = rnd(12);
        if (mm < 2) { model = "-"; }
        else if (mm == 2) { model = "!"; modelThrows = true; }
        else {
            List<String> fitting = ps.stream().filter(p -> p.length() <= limit).collect(Collectors.toList());
            String text;
            switch (mm) {
                case 3: case 4: case 5: text = fitting.isEmpty() ? ps.get(0).substring(0, Math.min(limit, ps.get(0).length())) : fitting.get(rnd(fitting.size())); break;
                case 6: text = ps.stream().map(gen_jvm_memory_engines_fixture::firstSentence).collect(Collectors.joining(" ")); break;
                case 7: text = (fitting.isEmpty() ? "x" : fitting.get(0)) + " Total 99999."; break;
                case 8: text = "   "; break;
                case 9: text = (fitting.isEmpty() ? "ok" : fitting.get(0)) + " " + pick(JUDGES); break;
                case 10: text = "  " + (fitting.isEmpty() ? "ok" : fitting.get(0)).replaceAll("not ", "").replaceAll("n't", "") + "  "; break;
                default: text = "y".repeat(limit + 1 + rnd(5)); break;
            }
            if (text.length() > limit && mm != 11 && chance(60)) text = text.substring(0, limit);
            modelText = text;
            model = "T" + h(text);
        }

        // The embedder's canned answer.
        String emb; boolean embThrows = false, embWrong = false, embEmpty = false; Map<String, List<Float>> vectors = new LinkedHashMap<>();
        int em = rnd(12);
        if (em < 4) emb = "-";
        else if (em == 4) { emb = "!"; embThrows = true; }
        else if (em == 5) { emb = "W"; embWrong = true; }
        else if (em == 6) { emb = "Z"; embEmpty = true; }
        else {
            StringBuilder b = new StringBuilder("V");
            for (int i = 0; i < n; i++) {
                List<Float> v = vectors.computeIfAbsent(ps.get(i), gen_jvm_memory_engines_fixture::vectorOf);
                if (i > 0) b.append(';');
                b.append(v.stream().map(gen_jvm_memory_engines_fixture::fbits).collect(Collectors.joining(",")));
            }
            emb = b.toString();
        }

        final String answer = modelText; final boolean mThrows = modelThrows;
        MemoryAbstractiveSummarizer clerk = "-".equals(model) ? null : new MemoryAbstractiveSummarizer() {
            public Object summarize(List<String> paragraphs, int lim, String instruction, Continuation<? super String> c) {
                if (mThrows) throw new IllegalStateException("model down");
                return answer;
            }
        };
        final boolean eThrows = embThrows, eWrong = embWrong, eEmpty = embEmpty; final Map<String, List<Float>> vs = vectors;
        MemoryTextEmbedder embedder = "-".equals(emb) ? null : new MemoryTextEmbedder() {
            public Object embed(List<String> texts, Continuation<? super List<? extends List<Float>>> c) {
                if (eThrows) throw new IllegalStateException("embedder down");
                List<List<Float>> res = new ArrayList<>();
                for (String t : texts) res.add(vs.get(t));
                if (eWrong) res.remove(res.size() - 1);
                if (eEmpty) res.set(0, new ArrayList<>());
                return res;
            }
        };
        MemorySummarizerChain chain = new MemorySummarizerChain(clerk, embedder, new MemorySummaryMetrics());
        MemorySummaryRequest req = new MemorySummaryRequest(ps, limit, sal, Set.of(), sep, forbid ? MemoryPairSummaries.INSTANCE.getJUDGING() : null, "Summarize.");
        MemorySummary s = (MemorySummary) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> chain.summarize$aive_shared(req, cont));
        MemorySummaryMetrics m = chain.getMetrics();
        out.append("I MCH ").append(spaced ? 'S' : 'P').append(' ').append(limit).append(' ').append(hs(ps)).append(' ')
            .append(sal.stream().map(gen_jvm_memory_engines_fixture::dbits).collect(Collectors.joining(","))).append(' ').append(forbid ? 1 : 0).append(' ').append(model).append(' ').append(emb).append('\n');
        out.append("O ").append(s.getEngine()).append(' ').append(s.getLastResort()).append(' ')
            .append(s.getSelected().isEmpty() ? "-" : s.getSelected().stream().map(String::valueOf).collect(Collectors.joining(","))).append(' ').append(h(s.getText())).append(' ')
            .append(s.getModelCalls()).append(' ').append(s.getEmbeddingCalls()).append(' ')
            .append(m.getModelCalls()).append(',').append(m.getModelFailures()).append(',').append(m.getEmbeddingCalls()).append(',').append(m.getEmbeddingFailures()).append('\n');
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 1500; i++) chainCase();
        System.out.print(out);
    }
}
