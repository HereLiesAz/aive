// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_clerks_fixture.txt: the Kotlin memory-layer clerks of ProgrammaticMemoryClerks.kt, part (a) --
// the summary synthesizer, the category classifier and the condensation rewriter -- and the MemorySynthesis.kt behind them (MemoryExtractiveSummary,
// MemoryCategoryLexicon, MemorySimilarity.text, MemoryCondensation), DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar of the memoryServer install),
// not transcribed. WordNet is "not loaded". The category clerk reads MemoryLanguageResources.get(), which DOES load the WordNet resource inside this jar and would
// put the clerk in the other state, so its ~40 lines of wiring are written out here around the real MemoryCategoryLexicon(null); the summary and condensation
// clerks run as shipped, BEFORE anything can load the resources (the generator asserts MemoryLanguageResources.loadedOrNull() is still null). The clock is fixed.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-clerks-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_clerks_fixture.txt
// The jar must be built from a tree whose MemorySynthesis.kt, ProgrammaticMemoryClerks.kt (summary, category, condensation clerks), MemoryModels.kt work types and
// MemoryContrast.anyContrast match the repository's.
// Strings are "h" + hex of their UTF-8 bytes (BMP text only: a cut through a surrogate pair cannot be written down); lists are comma-joined, "-" is empty.
// Every case is two lines: "I ..." (the input) and "O ..." (what Kotlin returned). SplitMix64, seed 21.
import com.hereliesaz.geministrator.memory.*;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_clerks_fixture {
    // ---------------------------------------------------------------- random
    static long state = 21;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static <T> T pick(List<T> xs) { return xs.get(rnd(xs.size())); }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }

    // ---------------------------------------------------------------- encoding
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String hs(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_clerks_fixture::h).collect(Collectors.joining(",")); }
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

    static void summarizeCase() {
        int n = 1 + rnd(6);
        List<String> sents = new ArrayList<>();
        for (int i = 0; i < n; i++) sents.add(chance(10) ? " " + sentence() + " " : sentence());
        if (n > 1 && chance(25)) sents.add(sents.get(rnd(sents.size())));
        if (chance(10)) sents.add("   ");
        if (chance(15)) sents.set(0, sentences(5) + " " + sentences(4));
        Map<String, Integer> support = new LinkedHashMap<>();
        if (chance(50)) for (String s : sents) if (chance(40)) support.put(chance(85) ? s : s.trim(), 1 + rnd(4));
        int max = chance(60) ? 280 : 60 + rnd(300);
        MemoryExtract e = MemoryExtractiveSummary.INSTANCE.summarize(sents, support, max);
        String sup = support.isEmpty() ? "-" : support.entrySet().stream().map(x -> h(x.getKey()) + ":" + x.getValue()).collect(Collectors.joining(","));
        emit("SUM " + max + " " + hs(sents) + " " + sup, e == null ? "N" : h(e.getText()) + " " + hs(e.getSentences()));
    }

    static void trimCase() {
        String t = sentences(1 + rnd(5));
        if (chance(40)) t = t.replace(".", ", which is not clear.");
        if (chance(30)) t = t + " (a note: 7 items) [and \"quoted\" 9]";
        int max = 30 + rnd(250);
        emit("TRIM " + max + " " + h(t), h(MemoryExtractiveSummary.INSTANCE.trim(t, max)));
    }

    static void categoryCase() {
        String t = lexiconText();
        MemoryCategoryLexicon lexicon = new MemoryCategoryLexicon(null);
        emit("CAT " + h(t), hits(lexicon.classify(t)));
    }
    static String hits(List<MemoryCategoryHit> hits) {
        if (hits.isEmpty()) return "-";
        return hits.stream().map(x -> h(x.getCategory()) + ":" + dbits(x.getScore()) + ":" + hs(x.getEvidence())).collect(Collectors.joining("|"));
    }

    static String similar(String base) {
        String t = base;
        if (chance(40)) t = t.replace("The ", "A ");
        if (chance(30)) t = t + " " + sentence();
        if (chance(25)) t = t.replaceFirst("\\.", " again.");
        return t;
    }

    static String similarClean(String base) {
        String t = base;
        if (chance(40)) t = t.replace("The ", "A ");
        if (chance(35)) t = t + " " + clean();
        if (chance(25)) t = t.replaceFirst("\\.", " again.");
        return t;
    }

    static void similarityCase() {
        String a = chance(70) ? sentences(1 + rnd(3)) : lexiconText();
        String b = chance(50) ? similar(a) : chance(50) ? sentences(1 + rnd(3)) : "  " + a.toUpperCase() + "\t";
        List<String> basis = new ArrayList<>(List.of(a, b)); if (chance(40)) basis.add(sentences(2));
        Map<String, Double> idf = MemorySalienceFeatures.INSTANCE.idf(basis);
        emit("SIM " + h(a) + " " + h(b) + " " + hs(basis), fbits(MemorySimilarity.INSTANCE.text(a, b, idf)));
    }

    static MemoryWorkItem item(String id, String kind, String text, Map<String, String> m) { return new MemoryWorkItem(id, kind, text, m); }

    static void condenseCase() {
        int n = 2 + rnd(3);
        String base = chance(70) ? cleans(1 + rnd(3)) : sentences(1 + rnd(3));
        List<MemoryWorkItem> items = new ArrayList<>();
        String kind = pick(new String[] { "node:Context", "node:Summary", "node:Phrase", "node:Context" });
        for (int i = 0; i < n; i++) items.add(item("m" + i, kind, chance(60) ? similarClean(base) : chance(50) ? cleans(1 + rnd(2)) : base, Map.of()));
        MemoryCondensation.Result r = MemoryCondensation.INSTANCE.condense(items);
        emit("COND " + items.stream().map(x -> h(x.getKind()) + ":" + h(x.getText())).collect(Collectors.joining(",")), h(r.getText()) + " " + r.getRepresentative() + " " + ints(r.getAppendedFrom()));
    }

    // ---------------------------------------------------------------- the clerks, end to end
    static String items(List<MemoryWorkItem> xs) {
        if (xs.isEmpty()) return "-";
        return xs.stream().map(x -> h(x.getId()) + ";" + h(x.getKind()) + ";" + h(x.getText()) + ";" + meta(x.getMetadata())).collect(Collectors.joining("|"));
    }
    static String ids(Collection<?> c, java.util.function.Function<Object, String> f) { return c.isEmpty() ? "-" : c.stream().map(f).collect(Collectors.joining(",")); }
    static String id(Object o) {
        if (o instanceof MemoryEpisodeId e) return h(e.getValue());
        if (o instanceof MemorySectionId e) return h(e.getValue());
        throw new IllegalStateException();
    }
    static String batch(MemoryMutationBatch b) {
        StringBuilder s = new StringBuilder();
        s.append(b.getNodesToAdd().isEmpty() ? "-" : b.getNodesToAdd().stream().map(n -> String.join(";", h(n.getId().getValue()), n.getKind().name(), h(n.getText()), ids(n.getSourceEpisodeIds(), gen_jvm_memory_clerks_fixture::id),
            ids(n.getSourceSectionIds(), gen_jvm_memory_clerks_fixture::id), fbits(n.getSalience()), fbits(n.getConfidence()), Long.toString(n.getCreatedAtEpochMillis()), meta(n.getMetadata()))).collect(Collectors.joining("|")));
        s.append(' ');
        s.append(b.getEdgesToAdd().isEmpty() ? "-" : b.getEdgesToAdd().stream().map(e -> String.join(";", h(e.getId().getValue()), h(e.getFrom().getValue()), h(e.getTo().getValue()), e.getRelation().name(), fbits(e.getWeight()),
            Long.toString(e.getCreatedAtEpochMillis()), meta(e.getMetadata()))).collect(Collectors.joining("|")));
        return s.toString();
    }

    static void clerk(MemoryMicroAgentRole role, MemoryConsolidationStage stage, List<MemoryWorkItem> items, List<MemoryWorkItem> near) throws Exception {
        long now = 1_700_000_000_000L + rnd(1000);
        String queue = "q" + rnd(5), episode = "ep" + rnd(5), key = "k" + rnd(9);
        MemoryWorkPacket packet = new MemoryWorkPacket(new MemoryQueueId(queue), new MemoryEpisodeId(episode), stage, key, items, near, "do it");
        MemoryMicroAgent agent = ProgrammaticMemoryClerks.INSTANCE.forRole(role, () -> now);
        String res;
        try {
            MemoryMutationBatch b = (MemoryMutationBatch) BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, cont) -> agent.process(packet, cont));
            res = batch(b);
        } catch (IllegalArgumentException e) { res = "ERR"; }
        emit("CLERK " + role.name() + " " + h(queue) + " " + h(episode) + " " + stage.name() + " " + h(key) + " " + now + " " + items(items) + " " + items(near), res);
    }

    static Map<String, String> provenance(int i) {
        Map<String, String> m = new LinkedHashMap<>();
        if (chance(80)) m.put("sourceEpisodeIds", chance(50) ? "ep" + rnd(3) : "ep" + rnd(3) + " , ep" + (3 + rnd(2)) + ",,");
        if (chance(80)) m.put("sourceSectionIds", pick(new String[] { "s1", "s2", "s3", "s1,s2", "s3, s1", "é1", "" }));
        if (chance(70)) m.put("salience", pick(new String[] { "0.9", "0.25", "1.0", "0", "2.5", "-1", "abc", "1e-1", "0.5f", " 0.75 ", ".5", "1." }));
        return m;
    }

    static void summaryClerkCase() throws Exception {
        int n = 1 + rnd(6);
        List<MemoryWorkItem> items = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Map<String, String> m = provenance(i);
            if (chance(70)) m.put("sourceSentence", chance(85) ? sentence() : chance(50) ? "   " : " " + sentence() + " ");
            String text = chance(70) ? pick(VERBS) + " " + pick(new String[] { "build", "tests", "cache", "readme" }) : (chance(10) ? "same phrase" : "fails " + pick(new String[] { "build", "test", "x" + i }));
            if (i > 0 && chance(20)) m.put("sourceSentence", items.get(rnd(items.size())).getMetadata().getOrDefault("sourceSentence", sentence()));
            items.add(item("p" + i, "node:Phrase", text, m));
        }
        if (chance(15)) { int more = 20 + rnd(60); for (int i = 0; i < more; i++) { Map<String, String> m = new LinkedHashMap<>(); m.put("sourceSectionIds", "big" + i); m.put("sourceSentence", sentence() + " " + i); items.add(item("b" + i, "node:Phrase", "phrase " + i, m)); } }
        clerk(MemoryMicroAgentRole.SummarySynthesizer, MemoryConsolidationStage.Summaries, items, List.of());
    }

    static List<String> split(String s) { List<String> r = new ArrayList<>(); for (String p : s.split(",")) { String t = p.strip(); if (!t.isEmpty()) r.add(t); } return r; }
    static float salienceOf(MemoryWorkItem it) { Float f = kotlin.text.StringsKt.toFloatOrNull(it.getMetadata().getOrDefault("salience", "")); return f == null ? 0.5f : Math.max(0f, Math.min(1f, f)); }
    static String metaLine(String... extra) { Map<String, String> m = new LinkedHashMap<>(); m.put("microAgentRole", "CategoryClassifier"); m.put("semanticSource", "programmatic"); for (int i = 0; i < extra.length; i += 2) m.put(extra[i], extra[i + 1]); return meta(m); }

    /** ProgrammaticCategoryClassifier.process, wired by hand around the real MemoryCategoryLexicon(null) (see the header). */
    static void categoryClerkCase() throws Exception {
        int n = 1 + rnd(6);
        List<MemoryWorkItem> items = new ArrayList<>();
        for (int i = 0; i < n; i++) items.add(item("c" + i, "node:Summary", chance(85) ? lexiconText() : sentences(1), provenance(i)));
        if (chance(10)) { int more = 30 + rnd(60); for (int i = 0; i < more; i++) items.add(item("z" + i, "node:Summary", lexiconText(), provenance(i))); }
        long now = 1_700_000_000_000L + rnd(1000);
        String queue = "q" + rnd(5), episode = "ep" + rnd(5), key = "k" + rnd(9);
        String namespace = queue + ":Categories:" + key + ":CategoryClassifier:programmatic";
        MemoryCategoryLexicon lexicon = new MemoryCategoryLexicon(null);
        Map<String, List<Object[]>> members = new LinkedHashMap<>();
        for (MemoryWorkItem summary : items) for (MemoryCategoryHit hit : lexicon.classify(summary.getText())) members.computeIfAbsent(hit.getCategory(), k -> new ArrayList<>()).add(new Object[] { summary, hit });
        int budget = 96;
        List<String> order = MemoryCategoryLexicon.Companion.getCATEGORY_ORDER();
        List<String> cats = new ArrayList<>(members.keySet());
        cats.sort(Comparator.comparingInt(order::indexOf));
        List<String> nodes = new ArrayList<>(), edges = new ArrayList<>();
        for (String category : cats) {
            List<Object[]> hits = members.get(category);
            if (budget < 1 + hits.size()) continue;
            budget -= 1 + hits.size();
            String id = namespace + ":node:" + category;
            LinkedHashSet<String> eps = new LinkedHashSet<>(List.of(episode)); LinkedHashSet<String> secs = new LinkedHashSet<>();
            float sal = -1f;
            for (Object[] hv : hits) { MemoryWorkItem s = (MemoryWorkItem) hv[0]; for (String e : split(s.getMetadata().getOrDefault("sourceEpisodeIds", ""))) eps.add(e); for (String e : split(s.getMetadata().getOrDefault("sourceSectionIds", ""))) secs.add(e); sal = Math.max(sal, salienceOf(s)); }
            nodes.add(String.join(";", h(id), "Category", h(category), eps.stream().map(gen_jvm_memory_clerks_fixture::h).collect(Collectors.joining(",")), secs.isEmpty() ? "-" : secs.stream().map(gen_jvm_memory_clerks_fixture::h).collect(Collectors.joining(",")),
                fbits(sal), fbits(0.8f), Long.toString(now), metaLine("taxonomy", "builtin")));
            for (int part = 0; part < hits.size(); part++) {
                MemoryWorkItem s = (MemoryWorkItem) hits.get(part)[0]; MemoryCategoryHit hit = (MemoryCategoryHit) hits.get(part)[1];
                float weight = (float) Math.min(1.0, hit.getScore() / (MemoryCategoryLexicon.MIN_SCORE * 3));
                edges.add(String.join(";", h(namespace + ":edge:" + category + ":" + part), h(id), h(s.getId()), "Categorizes", fbits(weight), Long.toString(now), metaLine("score", Double.toString(hit.getScore()), "evidence", String.join(", ", hit.getEvidence()))));
            }
        }
        emit("CLERK CategoryClassifier " + h(queue) + " " + h(episode) + " Categories " + h(key) + " " + now + " " + items(items) + " -", (nodes.isEmpty() ? "-" : String.join("|", nodes)) + " " + (edges.isEmpty() ? "-" : String.join("|", edges)));
    }

    static void condensationClerkCase() throws Exception {
        int n = 1 + rnd(4);
        boolean tidy = chance(75);
        String base = tidy ? cleans(1 + rnd(3)) : sentences(1 + rnd(3));
        String kind = pick(new String[] { "node:Context", "node:Summary", "node:Phrase", "node:Context", "node:Summary", "bogus", "node:NounTag" });
        List<MemoryWorkItem> items = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Map<String, String> m = provenance(i);
            if (chance(25)) m.put("confidence", pick(new String[] { "0.5", "0.9", "1", "2", "-0.5", "x" }));
            String text = chance(60) ? (tidy ? similarClean(base) : similar(base)) : chance(30) ? (tidy ? clean() : sentences(1)) : base;
            if (chance(12)) text = text.replace("3 errors", chance(50) ? "4 errors" : "no errors");
            if (chance(8)) text = chance(50) ? "The color is blue today." : "The color is red today.";
            items.add(item("n" + i, kind, text, m));
        }
        clerk(MemoryMicroAgentRole.CondensationRewriter, MemoryConsolidationStage.Condensation, items, List.of());
    }

    public static void main(String[] args) throws Exception {
        for (int i = 0; i < 150; i++) summarizeCase();
        for (int i = 0; i < 100; i++) trimCase();
        for (int i = 0; i < 250; i++) categoryCase();
        for (int i = 0; i < 120; i++) similarityCase();
        for (int i = 0; i < 100; i++) condenseCase();
        for (int i = 0; i < 80; i++) summaryClerkCase();
        for (int i = 0; i < 100; i++) condensationClerkCase();
        if (MemoryLanguageResources.Companion.loadedOrNull() != null) throw new IllegalStateException("WordNet got loaded before the condensation clerk ran");
        for (int i = 0; i < 80; i++) categoryClerkCase();
        System.out.print(out);
    }
}
