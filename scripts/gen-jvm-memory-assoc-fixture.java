// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_assoc_fixture.txt: the Kotlin ProgrammaticAssociationLinker (ProgrammaticMemoryClerks.kt) --
// SimilarTo edges between tags (MemorySimilarity.tags) and between texts (tf-idf + trigram, MinHash/LSH candidate pairs for a large neighbourhood) --
// DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar of the memoryServer install), not transcribed. The linker reads no language resource
// (the generator asserts MemoryLanguageResources.loadedOrNull() is still null at the end), so WordNet is "not loaded". The clock is fixed.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-assoc-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_assoc_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; lists are comma-joined, "-" is empty. Every case is two lines: "I ..." (the input) and "O ..." (what Kotlin
// returned). SplitMix64, seed 31.
import com.hereliesaz.geministrator.memory.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_assoc_fixture {
    // ---------------------------------------------------------------- random
    static long state = 31;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(List<T> xs) { return xs.get(rnd(xs.size())); }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }

    // ---------------------------------------------------------------- encoding
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String hs(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_assoc_fixture::h).collect(Collectors.joining(",")); }
    static String ints(Collection<Integer> xs) { return xs.isEmpty() ? "-" : xs.stream().map(String::valueOf).collect(Collectors.joining(",")); }
    static String meta(Map<String, String> m) { return m.isEmpty() ? "-" : new TreeMap<>(m).entrySet().stream().map(e -> h(e.getKey()) + "=" + h(e.getValue())).collect(Collectors.joining(",")); }
    static String fbits(float f) { return Integer.toString(Float.floatToRawIntBits(f)); }
    static String dbits(double d) { return Long.toString(Double.doubleToRawLongBits(d)); }
    static final StringBuilder out = new StringBuilder();
    static void emit(String in, String res) { out.append("I ").append(in).append('\n').append("O ").append(res).append('\n'); }

    // ---------------------------------------------------------------- text material
    static final String[] SUBJECTS = { "The build", "The gradle build", "Our CI pipeline", "The release workflow", "The test suite", "The login screen", "The API client", "The database migration",
        "The Compose layout", "The model", "The cache", "The ONNX model", "The token", "The readme", "The dependency bump", "The pull request", "The upload", "The viewModel", "The user_session", "The parseJson helper" };
    static final String[] VERBS = { "failed", "passed", "succeeded", "was fixed", "was resolved", "crashed", "timed out", "was merged", "was deployed", "was rebased", "was optimized", "was configured", "was upgraded", "was documented", "was reviewed", "stopped working", "is slow", "was not ready" };
    static final String[] TAILS = { "", " on the CI runner", " after the latest commit", " (see the changelog for details)", ", which blocked the release", ", where the schema changed", " because of a missing secret", " in 42 seconds", " with 3 errors", " and it returned \"BUILD FAILED\"", " at version 1.2.3",
        " after we decided to use sqlite", " and nobody noticed", " [flaky]", " with the key 'abc'", " while the heap grew past 512", " before the Straße deploy", " near the café", " twice", " and the user can't sign in", " without any warning" };
    static final String[] LEADS = { "", "", "", "So ", "Okay, ", "Basically ", "Actually, ", "Also ", "Note that ", "I think ", "Then " };

    static String sentence() {
        String s = pick(LEADS) + pick(SUBJECTS) + " " + pick(VERBS) + pick(TAILS) + ".";
        if (s.startsWith("So the") || s.startsWith("Okay, the")) return s;
        return s;
    }
    static final String[] CLEAN_VERBS = { "failed", "passed", "was fixed", "was merged", "was deployed", "was rebased", "was optimized", "was configured", "was upgraded", "was reviewed", "is slow" };
    static final String[] CLEAN_TAILS = { "", " on the CI runner", " after the latest commit", " (see the changelog for details)", ", which blocked the release", " because of a missing secret", " near the café", " twice", " before the Straße deploy" };
    static String clean() { return pick(LEADS) + pick(SUBJECTS) + " " + pick(CLEAN_VERBS) + pick(CLEAN_TAILS) + "."; }
    static String cleans(int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) { if (i > 0) b.append(" "); b.append(clean()); } return b.toString(); }
    static String sentences(int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) { if (i > 0) b.append(chance(10) ? "\n\n" : chance(10) ? "  " : " "); b.append(sentence()); } return b.toString(); }
    static String lexiconText() {
        String[] terms = { "gradle", "gradlew", "compile", "kapt", "build.gradle.kts", "JUnit", "pytest", "unit test", "flaky mock", "git rebase", "cherry-pick", "pull request", "merge conflict", "GitHub Actions", "CI/CD", "dependabot",
            "version catalog", "Compose", "composableFunction", "dark mode", "ViewModel", "GraphQL", "status code", "retrofit", "sqlite", "schema_migration", "json", "OAuth", "signing key", "latency", "memory leak", "jank", "gradle.properties",
            "environment variable", "deploy", "play store", "readme", "changelog", "onnx", "LoRA", "quantize", "stack trace", "NullPointerException", "bug", "regression", "timeout", "test data", "build number", "release build", "model class",
            "Tests", "builds", "dependencies", "queries", "branches", "caches", "fixes", "databases", "fast", "tag", "make", "status", "key", "color", "header", "table", "weight", "problem", "launch", "comment", "check", "version", "store", "index" };
        String[] fill = { "the", "we", "after", "again", "needs", "was", "because", "of", "with", "new", "old", "and" };
        int n = 2 + rnd(9);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) { if (i > 0) b.append(chance(75) ? " " : ", "); b.append(chance(55) ? pick(terms) : pick(fill)); }
        if (chance(30)) b.append(' ').append(pick(terms));
        if (chance(30)) b.append(". ").append(pick(terms)).append(' ').append(pick(fill)).append(' ').append(pick(terms));
        return b.toString();
    }

    // ---------------------------------------------------------------- driving the Kotlin objects
    static List<String> toList(Collection<String> c) { return new ArrayList<>(c); }

    static MemoryWorkItem item(String id, String kind, String text, Map<String, String> m) { return new MemoryWorkItem(id, kind, text, m); }
    static String items(List<MemoryWorkItem> xs) {
        if (xs.isEmpty()) return "-";
        return xs.stream().map(x -> h(x.getId()) + ";" + h(x.getKind()) + ";" + h(x.getText()) + ";" + meta(x.getMetadata())).collect(Collectors.joining("|"));
    }
    static String edges(MemoryMutationBatch b) {
        if (!b.getNodesToAdd().isEmpty() || !b.getSectionsToAdd().isEmpty()) throw new IllegalStateException("the linker only writes edges");
        return b.getEdgesToAdd().isEmpty() ? "-" : b.getEdgesToAdd().stream().map(e -> String.join(";", h(e.getId().getValue()), h(e.getFrom().getValue()), h(e.getTo().getValue()), e.getRelation().name(), fbits(e.getWeight()),
            Long.toString(e.getCreatedAtEpochMillis()), meta(e.getMetadata()))).collect(Collectors.joining("|"));
    }

    static void clerk(List<MemoryWorkItem> items, List<MemoryWorkItem> near) throws Exception {
        long now = 1_700_000_000_000L + rnd(1000);
        String queue = "q" + rnd(5), episode = "ep" + rnd(5), key = "k" + rnd(9);
        MemoryWorkPacket packet = new MemoryWorkPacket(new MemoryQueueId(queue), new MemoryEpisodeId(episode), MemoryConsolidationStage.Associations, key, items, near, "do it");
        MemoryMicroAgent agent = ProgrammaticMemoryClerks.INSTANCE.forRole(MemoryMicroAgentRole.AssociationLinker, () -> now);
        String res;
        try {
            res = edges((MemoryMutationBatch) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> agent.process(packet, cont)));
        } catch (IllegalArgumentException e) { res = "ERR"; }
        emit("LINK " + h(queue) + " " + h(episode) + " " + h(key) + " " + now + " " + items(items) + " " + items(near), res);
    }

    static final String[] TAG_WORDS = { "build", "builds", "building", "built", "test", "tests", "testing", "gradle", "grade", "cache", "caches", "cached", "release", "releases", "model", "models", "modell", "deploy", "deployed", "deploys",
        "readme", "readmes", "database", "databases", "migrate", "migration", "schema", "scheme", "token", "tokens", "login", "log in", "Build", "BUILD", "run", "ran", "fix", "fixes", "fixed", "fail", "failed", "fails", "café", "cafe" };
    static final String[] ALIAS_WORDS = { "compile", "assemble", "verify", "check", "ship", "publish", "store", "persist", "build", "test" };

    static MemoryWorkItem tag(String id, String kind) {
        Map<String, String> m = new LinkedHashMap<>();
        if (chance(35)) m.put("conceptKey", pick(new String[] { "c1", "c2", "c3", "c1", "" }));
        if (chance(35)) { int n = 1 + rnd(3); List<String> a = new ArrayList<>(); for (int i = 0; i < n; i++) a.add(pick(ALIAS_WORDS)); m.put("aliases", String.join(" | ", a)); }
        return item(id, kind, pick(TAG_WORDS), m);
    }

    static void tagCase() throws Exception {
        int n = 2 + rnd(7);
        List<MemoryWorkItem> all = new ArrayList<>();
        String kind = pick(new String[] { "node:NounTag", "node:VerbTag" });
        for (int i = 0; i < n; i++) all.add(tag(pick(new String[] { "t", "u", "é" }) + i, chance(85) ? kind : pick(new String[] { "node:NounTag", "node:VerbTag", "node:Context" })));
        int split = 1 + rnd(n);
        List<MemoryWorkItem> items = new ArrayList<>(all.subList(0, split)), near = new ArrayList<>(all.subList(split, n));
        if (!items.isEmpty() && chance(15)) near.add(items.get(rnd(items.size())));
        if (chance(10) && !near.isEmpty()) items.add(near.get(rnd(near.size())));
        if (chance(10)) { items.clear(); }
        clerk(items, near);
    }

    static String similarText(String base) {
        String t = base;
        if (chance(40)) t = t.replace("The ", "A ");
        if (chance(30)) t = t + " " + sentence();
        if (chance(25)) t = t.replaceFirst("\\.", " again.");
        return t;
    }

    static void textCase() throws Exception {
        int n = 2 + rnd(7);
        String base = chance(70) ? cleans(1 + rnd(3)) : sentences(1 + rnd(3));
        List<MemoryWorkItem> all = new ArrayList<>();
        String kind = pick(new String[] { "node:Context", "node:Summary", "node:Phrase" });
        for (int i = 0; i < n; i++) {
            String text = chance(60) ? similarText(base) : chance(50) ? cleans(1 + rnd(2)) : base;
            String id = chance(8) ? pick(new String[] { "\uD835\uDCB3" + i, "\uFF5A" + i, "m" + i }) : pick(new String[] { "m", "n" }) + i;
            all.add(item(id, chance(88) ? kind : pick(new String[] { "node:Context", "node:Summary", "node:Phrase", "bogus" }), text, Map.of()));
        }
        int split = 1 + rnd(n);
        List<MemoryWorkItem> items = new ArrayList<>(all.subList(0, split)), near = new ArrayList<>(all.subList(split, n));
        if (chance(10) && !near.isEmpty()) near.add(near.get(0));
        clerk(items, near);
    }

    /** More than ALL_PAIRS_UP_TO texts: MinHash/LSH picks the candidate pairs; near-copies of a few bases fill the 96-edge budget. */
    static void bigTextCase() throws Exception {
        int groups = 1 + rnd(3);
        List<String> bases = new ArrayList<>();
        for (int i = 0; i < groups; i++) bases.add(cleans(2 + rnd(3)));
        int n = 49 + rnd(70);
        List<MemoryWorkItem> all = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String text = chance(70) ? pick(bases) + (chance(50) ? " " + clean() : "") : chance(50) ? sentences(2) : lexiconText();
            all.add(item("m" + String.format("%03d", i), "node:Context", text, Map.of()));
        }
        int split = 1 + rnd(Math.min(n, chance(50) ? 6 : 70));
        clerk(new ArrayList<>(all.subList(0, split)), new ArrayList<>(all.subList(split, n)));
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 300; i++) tagCase();
        for (int i = 0; i < 300; i++) textCase();
        for (int i = 0; i < 40; i++) bigTextCase();
        if (MemoryLanguageResources.Companion.loadedOrNull() != null) throw new IllegalStateException("WordNet got loaded before the association linker ran");
        System.out.print(out);
    }
}
