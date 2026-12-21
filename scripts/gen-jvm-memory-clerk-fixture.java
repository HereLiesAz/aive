// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_clerk_fixture.txt: the SummarySynthesizer clerk as the summarizer chain runs it
// (ClerkAbstractiveSummarizer over StructuredMemoryMicroAgent), DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar of the memoryServer install).
// The generator's runtime is a fake that records the prompt it is handed and answers with a canned text, so what is compared is everything Kotlin
// does around the model: the one-off summary-chain packet and its rendered prompt (including the packet key), the Qwen chat template, the input-size
// check, and the strict reading of the answer (a decline, fenced or chatty JSON, the sections/nodes/links contract, the visible IDs, the clerk kinds
// and relations, the first Summary node's trimmed text).
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-clerk-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_clerk_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes (BMP text only); "-" is empty. Lines:
//   I CLK <limit> <hexInstruction> <hexParagraph,...> <hexAnswer>
//   O <ok|err> <hexSummary|-> <hexRenderedPrompt|-> <hexChatPrompt|->     (the prompt is "-" when the clerk was never reached)
import com.hereliesaz.geministrator.memory.*;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import kotlinx.serialization.json.Json;
import kotlinx.serialization.json.JsonKt;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_clerk_fixture {
    static long state = 99;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String hd(String s) { return s == null ? "-" : h(s); }
    static final StringBuilder out = new StringBuilder();

    static final String[] SUBJECTS = { "The build", "Our CI pipeline", "The release workflow", "The test suite", "The login screen", "The cache", "The \"token\" store" };
    static final String[] VERBS = { "failed", "passed", "was fixed", "was deployed", "is slow", "timed out", "does not start" };
    static final String[] TAILS = { "", " on the CI runner", " in 42 seconds", " with 3 errors", " near the café", " (see src/Foo.kt)", " with a \\ backslash", " and a tab\there" };
    static String sentence() { return pick(SUBJECTS) + " " + pick(VERBS) + pick(TAILS) + "."; }
    static String para() { int n = 1 + rnd(3); StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) { if (i > 0) b.append(' '); b.append(sentence()); } return b.toString(); }
    static String esc(String s) { return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\t", "\\t") + "\""; }
    static String ids(int n, boolean bad) { List<String> l = new ArrayList<>(); for (int i = 0; i < Math.max(1, rnd(n) + 1); i++) l.add(esc("p" + i)); if (bad) l.add(esc("zz")); return "[" + String.join(",", l) + "]"; }

    static String answer(int n) {
        String text = sentence() + (chance(40) ? " " + sentence() : "");
        String sum = "{\"key\":\"n0\",\"kind\":\"Summary\",\"text\":" + esc(chance(20) ? "  " + text + "\n " : text) + ",\"sourceIds\":" + ids(n, false) + "," + (chance(50) ? "\"salience\":0.7," : "") + "\"confidence\":0.9,\"metadata\":{}}";
        switch (rnd(40)) {
            case 0: return "{\"sections\":[],\"nodes\":[" + sum + "],\"links\":[]}";
            case 1: return "```json\n{\"nodes\":[" + sum + "]}\n```";
            case 2: return "Here is the summary:\n{\"sections\":[],\"nodes\":[" + sum + "],\"links\":[]}\nHope that helps.";
            case 3: return "{\"nodes\":[{\"key\":\"n0\",\"kind\":\"Phrase\",\"text\":" + esc(text) + ",\"sourceIds\":" + ids(n, false) + "}]}";
            case 4: return "{\"nodes\":[{\"key\":\"n0\",\"kind\":\"Outline\",\"text\":" + esc(text) + ",\"sourceIds\":[\"p0\"]}]}";
            case 5: return "{\"nodes\":[{\"key\":\"n0\",\"kind\":\"Bogus\",\"text\":" + esc(text) + ",\"sourceIds\":[\"p0\"]}]}";
            case 6: return "{\"nodes\":[{\"key\":\"n0\",\"kind\":\"Summary\",\"text\":" + esc(text) + ",\"sourceIds\":" + ids(n, true) + "}]}";
            case 7: return "{\"nodes\":[{\"key\":\"n0\",\"kind\":\"Summary\",\"text\":" + esc(text) + ",\"sourceIds\":[]}]}";
            case 8: return "{\"nodes\":[{\"key\":\"n0\",\"kind\":\"Summary\",\"text\":\"   \",\"sourceIds\":[\"p0\"]}]}";
            case 9: return "{\"nodes\":[{\"key\":\" \",\"kind\":\"Summary\",\"text\":" + esc(text) + ",\"sourceIds\":[\"p0\"]}]}";
            case 10: return "{\"nodes\":[" + sum + "," + sum.replace("Summary", "Phrase") + "]}";
            case 11: return "{\"nodes\":[" + sum.replace("\"n0\"", "\"a\"") + "," + sum.replace("\"n0\"", "\"b\"").replace(text, sentence()) + "]}";
            case 12: return "{\"mutations\":[{\"op\":\"add\",\"kind\":\"Summary\",\"text\":" + esc(text) + "}]}";
            case 13: return "{}";
            case 14: return "[]";
            case 15: return "no json here at all";
            case 16: return "DO_NOT_CONDENSE";
            case 17: return "{\"nodes\":[" + sum.replace("\"confidence\":0.9", "\"confidence\":\"high\"") + "]}";
            case 18: return "{\"nodes\":[" + sum.replace("\"confidence\":0.9", "\"confidence\":7,\"salience\":-3") + "]}";
            case 19: return "{\"nodes\":[" + sum + "],\"links\":[{\"from\":\"n0\",\"to\":\"p0\",\"relation\":\"Summarizes\",\"weight\":0.8}]}";
            case 20: return "{\"nodes\":[" + sum + "],\"links\":[{\"from\":\"n0\",\"to\":\"p0\",\"relation\":\"Supersedes\"}]}";
            case 21: return "{\"nodes\":[" + sum + "],\"links\":[{\"from\":\"n0\",\"to\":\"p0\",\"relation\":\"Bogus\"}]}";
            case 22: return "{\"nodes\":[" + sum + "],\"links\":[{\"from\":\"n0\",\"to\":\"n0\",\"relation\":\"SimilarTo\"}]}";
            case 23: return "{\"nodes\":[" + sum + "],\"links\":[{\"from\":\"n0\",\"to\":\"nowhere\",\"relation\":\"SimilarTo\"}]}";
            case 24: return "{\"nodes\":[" + sum + "],\"links\":[{\"from\":\"p0\",\"to\":\"p0\",\"relation\":\"SimilarTo\"}]}";
            case 25: return "{\"nodes\":[" + sum + "],\"links\":[{\"from\":\"n0\",\"to\":\"p0\",\"relation\":\"SimilarTo\",\"weight\":2.5}]}";
            case 26: return "{\"sections\":[{\"text\":\"a section\",\"sourceIds\":[\"p0\"]}],\"nodes\":[" + sum + "]}";
            case 27: return "{\"sections\":[{\"text\":\"a section\",\"sourceIds\":[\"zz\"]}],\"nodes\":[" + sum + "]}";
            case 28: return "{\"sections\":[{\"text\":\" \",\"sourceIds\":[\"p0\"]}],\"nodes\":[" + sum + "]}";
            case 29: return "{\"nodes\":[" + sum + "],\"extra\":{\"a\":1},\"links\":null}";
            case 30: return "{\"nodes\":[" + sum + "],}";
            case 31: return "{\"nodes\":[" + sum.replace("\"metadata\":{}", "\"metadata\":{\"a\":1}") + "]}";
            case 32: return "{\"nodes\":[" + sum.replace("\"metadata\":{}", "\"metadata\":{\"a\":\"b\"}") + "]}";
            case 33: return "x".repeat(4001);
            case 34: return "{\"nodes\":[" + sum + "]}" + " ".repeat(4000);
            case 35: return "```{\"nodes\":[" + sum + "]}```";
            case 36: return "{\"nodes\":[{\"kind\":\"Summary\",\"text\":" + esc(text) + ",\"sourceIds\":[\"p0\"]}]}";
            case 37: return "{\"nodes\":[" + sum.replace("\"sourceIds\":", "\"sourceids\":") + "]}";
            case 38: return "{\"nodes\":[" + sum + "],\"links\":[{\"from\":\"p0\",\"to\":\"n0\",\"relation\":\"Indexes\"}]}";
            default: return "{\"sections\":[],\"nodes\":[" + sum + "],\"links\":[]}";
        }
    }

    static String lastPrompt;
    static String nextAnswer;

    static void clerkCase() throws Exception {
        int n = 1 + rnd(chance(15) ? 8 : 4);
        List<String> ps = new ArrayList<>();
        for (int i = 0; i < n; i++) ps.add(chance(3) ? "x".repeat(2000 + rnd(2000)) : chance(10) ? para() + "\n\n" + para() : para());
        int limit = 1 + rnd(400);
        String instruction = chance(60) ? "Summarize these paragraphs as exactly one Summary node within the character limit. Keep the numbers, quoted values and negation of what you keep; add no facts; do not judge which paragraph is right." : chance(50) ? "Summarize this memory, one side of a linked pair, within the character limit. Add no facts." : "Summarize this side of a divergence within the character limit. State what it says; do not judge whether it is right.";
        String answer = answer(n);
        lastPrompt = null; nextAnswer = answer;

        MemoryMicroAgentModelSpec spec = MemoryEpoch8ModelCatalog.INSTANCE.modelSpec(MemoryMicroAgentRole.SummarySynthesizer);
        MemoryGenerativeInferenceRuntime runtime = new MemoryGenerativeInferenceRuntime() {
            public MemoryMicroAgentPlatform getPlatform() { return MemoryMicroAgentPlatform.Linux; }
            public HardwareCapabilityDetector getCapabilityDetector() { return null; }
            public MemoryComputePreference getComputePreference() { return null; }
            public Object isAvailable(MemoryMicroAgentModelSpec model, MemoryMicroAgentArtifact artifact, Continuation<? super Boolean> c) { return Boolean.TRUE; }
            public Object generate(MemoryGenerativeInferenceRequest request, Continuation<? super MemoryGenerativeInferenceResult> c) { lastPrompt = request.getPrompt(); return new MemoryGenerativeInferenceResult(nextAnswer, null); }
            public Object executionReport(String modelId, Continuation<? super MemoryExecutionReport> c) { return null; }
        };
        Json json = JsonKt.Json(Json.Default, b -> { b.setIgnoreUnknownKeys(true); b.setExplicitNulls(false); return Unit.INSTANCE; });
        StructuredMemoryMicroAgent agent = new StructuredMemoryMicroAgent(MemoryMicroAgentRole.SummarySynthesizer, spec, runtime, json, () -> 0L);
        ClerkAbstractiveSummarizer clerk = new ClerkAbstractiveSummarizer(agent);
        String result = null; boolean ok = true;
        try {
            result = (String) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> clerk.summarize(ps, limit, instruction, cont));
        } catch (Throwable t) { ok = false; }
        String chat = lastPrompt == null ? null : MemoryMicroAgentPrompts.INSTANCE.chatPrompt(MemoryMicroAgentRole.SummarySynthesizer, lastPrompt);
        out.append("I CLK ").append(limit).append(' ').append(h(instruction)).append(' ').append(ps.stream().map(gen_jvm_memory_clerk_fixture::h).collect(Collectors.joining(","))).append(' ').append(h(answer)).append('\n');
        out.append("O ").append(ok ? "ok" : "err").append(' ').append(hd(result)).append(' ').append(hd(lastPrompt)).append(' ').append(hd(chat)).append('\n');
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 1200; i++) clerkCase();
        System.out.print(out);
    }
}
