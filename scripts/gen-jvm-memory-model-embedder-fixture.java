// FROZEN: the Kotlin this drove, or the jar it was driven from (`memoryServer`), is gone, so it cannot be run again. It is kept to say how the fixture was made.
// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_model_embedder_fixture.txt: the Kotlin ModelTextEmbedder (memory/ModelTextEmbedder.kt) -- the
// installed model with the built-in space behind it, the switch to the fallback on a failure, the retry, the blank-text rule, the width checks -- DRIVEN FROM
// THE REAL KOTLIN JAR (the shared-desktop.jar of the memoryServer install). The model is a scripted function (a pure function of each text and the width the
// step asks for), the fallback is BuiltInTextEmbedder(64) (no WordNet), the clock is the real monotonic one: a scenario's retryAfter is 0 ms ("R": a failed model
// is tried again on the next call) or an hour ("N": it is not, within the run).
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-model-embedder-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_model_embedder_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; floats are raw IEEE-754 bits as decimal ints; "-" is empty. A scenario is one line
//   S <R|N> <step>;<step>;...        step = <behaviour>:<hexText>,<hexText>,...  (behaviour: ok<width>, count, width (the width grows by one on the second use), throw)
// and one line O <result>;<result>;... per step: <id>/<version>/<dimension>/<usingModel>/<calls>/<vector>|<vector>|... (a vector is its float bits comma-joined; "x" for an exception).
// The model's answer for a text and a width d is ((hashCode*31 + j) % 17 - 8) / 4 for component j.
import com.hereliesaz.geministrator.memory.*;
import com.hereliesaz.geministrator.vector.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlin.time.TimeSource;
import kotlinx.coroutines.BuildersKt;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.stream.*;

public class gen_jvm_memory_model_embedder_fixture {
    static long state = 91;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }

    static final String[] TEXTS = { "the gradle build failed", "we rebased twice", "", "   ", "\n", "café au lait", "retry the upload", "ok", "a much longer sentence about the cache and the daemon restarting", "Straße", "x" };

    public static void main(String[] args) throws Exception {
        StringBuilder out = new StringBuilder();
        for (int scenario = 0; scenario < 300; scenario++) {
            boolean retry = chance(50);
            int steps = 2 + rnd(6);
            List<String> behaviours = new ArrayList<>();
            List<List<String>> texts = new ArrayList<>();
            for (int i = 0; i < steps; i++) {
                String b = chance(55) ? "ok" + pick(new String[] { "8", "8", "8", "16", "5" }) : pick(new String[] { "count", "width", "throw", "ok8" });
                behaviours.add(b);
                List<String> t = new ArrayList<>();
                int n = chance(8) ? 0 : 1 + rnd(4);
                for (int k = 0; k < n; k++) t.add(pick(TEXTS));
                texts.add(t);
            }
            AtomicReference<String> mode = new AtomicReference<>("ok8");
            AtomicInteger calls = new AtomicInteger();
            AtomicInteger widthUses = new AtomicInteger();
            kotlin.jvm.functions.Function2<List<String>, kotlin.coroutines.Continuation<? super List<? extends List<Float>>>, Object> model = (asked, cont) -> {
                calls.incrementAndGet();
                String m = mode.get();
                if (m.equals("throw")) throw new IllegalStateException("model down");
                int d = m.startsWith("ok") ? Integer.parseInt(m.substring(2)) : 8;
                if (m.equals("width")) d = 8 + widthUses.getAndIncrement();
                List<List<Float>> vectors = new ArrayList<>();
                int count = m.equals("count") ? Math.max(0, asked.size() - 1) : asked.size();
                for (int i = 0; i < count; i++) {
                    List<Float> v = new ArrayList<>();
                    int width = m.equals("width") && i == 0 ? d : d;
                    for (int j = 0; j < width; j++) v.add((((asked.get(i).hashCode() * 31 + j) % 17) - 8) / 4f);
                    vectors.add(v);
                }
                return vectors;
            };
            long retryAfterRaw = retry ? 0L : ((3_600_000L << 1) | 1L); // kotlin.time.Duration: 0 is Duration.ZERO; (millis << 1) | 1 is whole milliseconds
            // The constructor Kotlin keeps private (the public one is a default-arguments bridge): same parameters, with no defaults used.
            java.lang.reflect.Constructor<ModelTextEmbedder> ctor = ModelTextEmbedder.class.getDeclaredConstructor(String.class, kotlin.jvm.functions.Function2.class, TextEmbedder.class, long.class, TimeSource.class);
            ctor.setAccessible(true);
            ModelTextEmbedder embedder = ctor.newInstance("m1", model, new BuiltInTextEmbedder(64, null), retryAfterRaw, TimeSource.Monotonic.INSTANCE);
            StringBuilder in = new StringBuilder("S ").append(retry ? 'R' : 'N').append(' ');
            StringBuilder res = new StringBuilder("O ");
            for (int i = 0; i < steps; i++) {
                if (i > 0) { in.append(';'); res.append(';'); }
                mode.set(behaviours.get(i));
                in.append(behaviours.get(i)).append(':').append(texts.get(i).isEmpty() ? "-" : texts.get(i).stream().map(gen_jvm_memory_model_embedder_fixture::h).collect(Collectors.joining(",")));
                final List<String> asked = texts.get(i);
                int before = calls.get();
                String vectors;
                try {
                    @SuppressWarnings("unchecked")
                    List<float[]> v = (List<float[]>) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> embedder.embed(asked, cont));
                    vectors = v.isEmpty() ? "-" : v.stream().map(a -> { StringBuilder b = new StringBuilder(); for (int k = 0; k < a.length; k++) { if (k > 0) b.append(','); b.append(Float.floatToRawIntBits(a[k])); } return a.length == 0 ? "e" : b.toString(); }).collect(Collectors.joining("|"));
                } catch (Exception e) { vectors = "x"; }
                res.append(embedder.getId()).append('/').append(embedder.getVersion()).append('/').append(embedder.getDimension()).append('/').append(embedder.getUsingModel()).append('/').append(calls.get() - before).append('/').append(vectors);
            }
            out.append(in).append('\n').append(res).append('\n');
        }
        System.out.print(out);
    }
}
