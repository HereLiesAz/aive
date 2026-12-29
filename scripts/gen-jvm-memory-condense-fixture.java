// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_condense_fixture.txt: the Kotlin memory-layer passes MemoryContrast.kt,
// memoryClaimSignature (ProgrammaticMemoryClerks.kt), condensationClustersFrom and bridgeFolds + BridgeFold.batch (MemoryConsolidation.kt),
// transcribed into Java. The three regexes are the Kotlin ones verbatim and run on java.util.regex (what Kotlin/JVM uses); the rest is a
// line-for-line transcription over LinkedHashMap/LinkedHashSet and stable sorts, so ORDER is the Kotlin order. No WordNet (the lexicon is
// not loaded, which is the state the pass defaults to before it loads). Run (any JDK 21):
//   java scripts/gen-jvm-memory-condense-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_condense_fixture.txt
// Strings are written as "h" + hex of their UTF-8 bytes; lists are comma-joined, an empty list is "-". Inputs come from SplitMix64, seed 7.
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

public class gen_jvm_memory_condense_fixture {
    // ---------------------------------------------------------------- random
    static long state = 7;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static <T> T pick(List<T> xs) { return xs.get(rnd(xs.size())); }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }

    // ---------------------------------------------------------------- encoding
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String list(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_condense_fixture::h).collect(Collectors.joining(",")); }
    static String ids(Collection<N> xs) { return xs.isEmpty() ? "-" : xs.stream().map(n -> h(n.id)).collect(Collectors.joining(",")); }
    static int fbits(float f) { return Float.floatToRawIntBits(f); }

    // ---------------------------------------------------------------- model
    static class N { String id, kind, text; List<String> eps = new ArrayList<>(), secs = new ArrayList<>(); float salience = .5f, confidence = 1f; long created; Map<String, String> meta = new TreeMap<>(); }
    static class E { String id, from, to, rel; float weight = 1f; long created; Map<String, String> meta = new TreeMap<>(); }
    static class Ep { String id; String project; long created; }
    static class Bank { List<Ep> episodes = new ArrayList<>(); List<N> nodes = new ArrayList<>(); List<E> edges = new ArrayList<>(); }
    static final Set<String> CLERK = Set.of("Context", "NounTag", "VerbTag", "Phrase", "Summary", "Category");
    static final Set<String> CLAIM = Set.of("Context", "Phrase", "Summary");
    static final Map<String, Integer> MAX_SIMILAR = Map.of("Context", 8, "NounTag", 12, "VerbTag", 12, "Phrase", 8, "Summary", 6, "Category", 8);
    static final float MIN_SIM = 0.82f;
    static final int BATCH = 3;

    // ---------------------------------------------------------------- claim signature (the Kotlin regexes, verbatim)
    static final Pattern NUMBER = Pattern.compile("\\b\\d+(?:[.,]\\d+)?\\b");
    static final Pattern QUOTED = Pattern.compile("\"[^\"]{1,80}\"|'[^'\\s][^']{0,79}'");
    // Kotlin's Regex(pattern, IGNORE_CASE) compiles with CASE_INSENSITIVE | UNICODE_CASE.
    static final Pattern NEGATION = Pattern.compile("\\b(not|never|no|none|cannot|can't|don't|doesn't|isn't|won't|without)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static TreeSet<String> sigValues(String text) {
        TreeSet<String> out = new TreeSet<>();
        Matcher m = NUMBER.matcher(text); while (m.find()) out.add(m.group().toLowerCase(Locale.ROOT));
        m = QUOTED.matcher(text); while (m.find()) out.add(m.group().toLowerCase(Locale.ROOT));
        return out;
    }
    static boolean negated(String text) { return NEGATION.matcher(text).find(); }
    static String sig(String text) { return (negated(text) ? "1" : "0") + "|" + String.join("\u0001", sigValues(text)); }

    // ---------------------------------------------------------------- MemoryContrast
    static final Set<String> NEGATIONS = Set.of("not", "never", "no", "none", "cannot", "can't", "don't", "doesn't", "isn't", "won't", "without", "nor");
    static final Set<String> FUNCTION_WORDS = Set.of("a", "an", "the", "of", "to", "in", "on", "at", "for", "with", "and", "or", "is", "are", "was", "were",
        "be", "been", "being", "by", "as", "it", "its", "that", "this", "these", "those", "from", "into", "than",
        "then", "so", "do", "does", "did", "has", "have", "had", "will", "would", "can", "could", "should", "may",
        "might", "must", "we", "you", "i", "they", "he", "she", "them", "our", "your", "their", "my", "me", "us",
        "if", "but", "also", "just", "only", "very", "any", "all", "each", "some", "more", "most", "other", "such",
        "about", "over", "under", "after", "before", "when", "where", "which", "who", "what", "why", "how", "there",
        "here", "now", "still", "yet", "via", "per", "out", "up", "down", "off", "instead", "again", "too");
    static final Set<String> STARTERS = Set.of("use", "used", "using", "chose", "choose", "set", "fixed", "fix", "added", "add", "removed", "remove",
        "switched", "moved", "changed", "decided", "build", "built", "run", "ran", "test", "tests", "keep", "kept",
        "please", "next", "then", "first", "finally", "yes", "ok", "okay", "memory", "after", "before");
    static final Set<String> VALUE_WORDS = Set.of("true", "false", "on", "off", "enabled", "disabled", "yes", "no", "always", "never", "required", "optional",
        "allowed", "forbidden", "public", "private", "sync", "async", "tabs", "spaces", "debug", "release",
        "dark", "light", "left", "right", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december");
    static final String[][] ALIASES = {
        {"postgresql", "postgres", "psql", "pgsql"}, {"mysql", "my-sql"}, {"sqlite", "sqlite3"}, {"mongodb", "mongo"}, {"javascript", "js", "ecmascript"},
        {"typescript", "ts"}, {"python", "py", "python3"}, {"kubernetes", "k8s"}, {"github", "gh"}, {"macos", "osx", "os-x"}, {"windows", "win32"},
        {"webassembly", "wasm"}, {"nodejs", "node.js"}, {"dotnet", ".net"}, {"redis", "redis-server"}, {"ok", "okay"}};
    static String canonical(String w) { for (String[] g : ALIASES) for (String x : g) if (x.equals(w)) return g[0]; return w; }
    static final Pattern TOKEN = Pattern.compile("\"[^\"]{1,80}\"|`[^`]{1,80}`|[A-Za-z0-9_][A-Za-z0-9_./+#'-]*[A-Za-z0-9_+#]|[A-Za-z0-9]|[.!?;]");

    record Tok(String raw, String norm, boolean content, boolean filler, boolean negation) {}
    static String trimQ(String s) { int a = 0, b = s.length(); while (a < b && "'\"`".indexOf(s.charAt(a)) >= 0) a++; while (b > a && "'\"`".indexOf(s.charAt(b - 1)) >= 0) b--; return s.substring(a, b); }
    // Kotlin Char.isWhitespace = Character.isWhitespace || Character.isSpaceChar
    static boolean kws(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }
    static boolean blank(String s) { for (int i = 0; i < s.length(); i++) if (!kws(s.charAt(i))) return false; return true; }
    static List<Tok> tokens(String text) {
        List<Tok> result = new ArrayList<>();
        boolean sentenceStart = true;
        Matcher mt = TOKEN.matcher(text);
        while (mt.find()) {
            String value = mt.group();
            if (value.length() == 1 && ".!?;".indexOf(value.charAt(0)) >= 0) { sentenceStart = true; continue; }
            String raw = trimQ(value);
            if (blank(raw)) continue;
            String lower = raw.toLowerCase(Locale.ROOT);
            String norm = canonical(lower);
            boolean negation = NEGATIONS.contains(lower);
            boolean function = FUNCTION_WORDS.contains(lower) || negation;
            boolean quoted = value.length() > raw.length() && "'\"`".indexOf(value.charAt(0)) >= 0;
            boolean anyDigit = false, anyLower = false, dropUpper = false;
            for (int i = 0; i < raw.length(); i++) { char c = raw.charAt(i); if (Character.isDigit(c)) anyDigit = true; if (Character.isLowerCase(c)) anyLower = true; if (i >= 1 && Character.isUpperCase(c)) dropUpper = true; }
            boolean identifier = anyDigit || raw.indexOf('_') >= 0 || raw.indexOf('.') >= 0 || raw.indexOf('/') >= 0 || (dropUpper && anyLower);
            boolean name = Character.isUpperCase(raw.charAt(0)) && (!sentenceStart || raw.length() > 1 && dropUpper || !STARTERS.contains(lower));
            boolean filler = !function && (quoted || identifier || name || VALUE_WORDS.contains(lower) || !norm.equals(lower));
            result.add(new Tok(raw, norm, !function, filler, negation));
            sentenceStart = false;
        }
        return result;
    }
    static List<int[]> align(List<String> a, List<String> b) {
        int n = a.size(), m = b.size(); int[][] t = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--) t[i][j] = a.get(i).equals(b.get(j)) ? t[i + 1][j + 1] + 1 : Math.max(t[i + 1][j], t[i][j + 1]);
        List<int[]> pairs = new ArrayList<>(); int i = 0, j = 0;
        while (i < n && j < m) { if (a.get(i).equals(b.get(j))) { pairs.add(new int[]{i, j}); i++; j++; } else if (t[i + 1][j] >= t[i][j + 1]) i++; else j++; }
        return pairs;
    }
    record Contrast(String frameKey, String frameText, String subject, List<List<List<String>>> slots, String left, String right, String leftText, String rightText) {}
    static Contrast between(String left, String right) {
        List<Tok> a = tokens(left); if (a.size() > 512) a = a.subList(0, 512);
        List<Tok> b = tokens(right); if (b.size() > 512) b = b.subList(0, 512);
        if (a.isEmpty() || b.isEmpty()) return null;
        List<int[]> lcs = align(a.stream().map(Tok::norm).toList(), b.stream().map(Tok::norm).toList());
        int shared = 0; for (int[] p : lcs) if (a.get(p[0]).content()) shared++;
        int ca0 = (int) a.stream().filter(Tok::content).count(), cb0 = (int) b.stream().filter(Tok::content).count();
        if (shared == 0 || shared * 2 < Math.min(ca0, cb0)) return null;
        List<List<List<Tok>>> slots = new ArrayList<>(); List<String> frame = new ArrayList<>(), frameText = new ArrayList<>();
        int pi = 0, pj = 0;
        for (int k = 0; k <= lcs.size(); k++) {
            int ti = k < lcs.size() ? lcs.get(k)[0] : a.size(), tj = k < lcs.size() ? lcs.get(k)[1] : b.size();
            List<Tok> ga = a.subList(pi, ti), gb = b.subList(pj, tj);
            if (!ga.isEmpty() || !gb.isEmpty()) { slots.add(List.of(ga, gb)); frame.add("_"); frameText.add("_"); }
            if (k < lcs.size()) { frame.add(a.get(ti).norm()); frameText.add(a.get(ti).raw()); pi = ti + 1; pj = tj + 1; }
        }
        List<List<List<Tok>>> contrasting = new ArrayList<>();
        for (List<List<Tok>> s : slots) {
            List<Tok> ga = s.get(0), gb = s.get(1);
            List<Tok> ca = ga.stream().filter(Tok::content).toList(), cb = gb.stream().filter(Tok::content).toList();
            boolean substitution = !ca.isEmpty() && !cb.isEmpty()
                && !ca.stream().map(Tok::norm).collect(Collectors.toSet()).equals(cb.stream().map(Tok::norm).collect(Collectors.toSet()))
                && (ca.stream().anyMatch(Tok::filler) || cb.stream().anyMatch(Tok::filler));
            boolean polarity = ga.stream().anyMatch(Tok::negation) != gb.stream().anyMatch(Tok::negation);
            if (substitution || polarity) contrasting.add(s);
        }
        if (contrasting.isEmpty()) return null;
        int firstSlot = frame.indexOf("_");
        String subject = String.join(" ", frameText.subList(0, firstSlot < 0 ? frameText.size() : firstSlot));
        List<List<List<String>>> outSlots = new ArrayList<>();
        for (List<List<Tok>> s : contrasting) outSlots.add(List.of(s.get(0).stream().map(Tok::norm).toList(), s.get(1).stream().map(Tok::norm).toList()));
        return new Contrast(String.join(" ", frame), String.join(" ", frameText), subject, outSlots,
            filler(contrasting, 0, false), filler(contrasting, 1, false), filler(contrasting, 0, true), filler(contrasting, 1, true));
    }
    static String filler(List<List<List<Tok>>> side, int which, boolean raw) {
        return side.stream().map(s -> s.get(which).stream().map(t -> raw ? t.raw() : t.norm()).collect(Collectors.joining(" "))).collect(Collectors.joining(" | "));
    }
    static boolean contentWord(String n) { return !FUNCTION_WORDS.contains(n) && !NEGATIONS.contains(n); }
    static LinkedHashSet<String> fillerWords(String f) { return Arrays.stream(f.split(" ", -1)).filter(w -> !blank(w) && contentWord(w)).collect(Collectors.toCollection(LinkedHashSet::new)); }
    record Terms(LinkedHashSet<String> frame, List<List<LinkedHashSet<String>>> slots) {}
    static Terms bridgeTerms(String frameKey, String lf, String rf) {
        LinkedHashSet<String> frame = Arrays.stream(frameKey.split(" ", -1)).filter(w -> !blank(w) && !w.equals("_") && contentWord(w)).collect(Collectors.toCollection(LinkedHashSet::new));
        if (frame.isEmpty()) return null;
        String[] l = lf.split(Pattern.quote(" | "), -1), r = rf.split(Pattern.quote(" | "), -1);
        if (l.length != r.length) return null;
        List<List<LinkedHashSet<String>>> slots = new ArrayList<>();
        for (int i = 0; i < l.length; i++) slots.add(List.of(fillerWords(l[i]), fillerWords(r[i])));
        if (slots.isEmpty() || slots.stream().anyMatch(s -> s.get(0).isEmpty() || s.get(1).isEmpty())) return null;
        return new Terms(frame, slots);
    }
    static Set<String> wordsOf(String text) { Set<String> out = new HashSet<>(); for (Tok t : tokens(text)) { out.add(t.norm()); if (t.norm().indexOf(' ') >= 0) for (String w : t.norm().split(" ", -1)) if (!blank(w)) out.add(w); } return out; }
    static boolean aboutFrame(Terms t, Set<String> w) { return t.frame().stream().filter(w::contains).count() * 2 >= t.frame().size(); }
    static boolean statesSide(Terms t, String text) { Set<String> w = wordsOf(text); return aboutFrame(t, w) && t.slots().stream().anyMatch(s -> w.containsAll(s.get(0)) || w.containsAll(s.get(1))); }
    static boolean statesFillers(Terms t, String text) { Set<String> w = wordsOf(text); return t.slots().stream().allMatch(s -> w.containsAll(s.get(0)) && w.containsAll(s.get(1))); }
    static boolean bridges(Terms t, String text) { Set<String> w = wordsOf(text); return aboutFrame(t, w) && t.slots().stream().allMatch(s -> w.containsAll(s.get(0)) && w.containsAll(s.get(1))); }
    static double frameShare(Terms t, String text) { Set<String> w = wordsOf(text); return (double) t.frame().stream().filter(w::contains).count() / t.frame().size(); }
    static boolean settles(String older, String newer) {
        Contrast c = between(older, newer); if (c == null) return false;
        Set<String> nw = wordsOf(newer), ow = wordsOf(older);
        for (List<List<String>> slot : c.slots()) {
            List<String> l = slot.get(0).stream().filter(gen_jvm_memory_condense_fixture::contentWord).toList(), r = slot.get(1).stream().filter(gen_jvm_memory_condense_fixture::contentWord).toList();
            boolean ok;
            if (!l.isEmpty() && !r.isEmpty()) ok = nw.containsAll(l);
            else if (!l.isEmpty()) ok = slot.get(0).stream().anyMatch(NEGATIONS::contains) && slot.get(1).stream().noneMatch(NEGATIONS::contains);
            else if (!r.isEmpty()) ok = ow.containsAll(r);
            else ok = false;
            if (!ok) return false;
        }
        return true;
    }
    static boolean contrasts(String a, String b) { return between(a, b) != null; }

    // ---------------------------------------------------------------- condensationClustersFrom
    static List<List<N>> clusters(Bank bank, Set<String> protectedEps, String projectId, boolean newestSettles) {
        Set<String> superseded = bank.edges.stream().filter(e -> e.rel.equals("Supersedes")).map(e -> e.to).collect(Collectors.toCollection(HashSet::new));
        Set<String> folded = bank.edges.stream().filter(e -> e.rel.equals("ConsolidatedFrom")).map(e -> e.to).collect(Collectors.toCollection(HashSet::new));
        Map<String, Set<String>> divergent = new HashMap<>();
        for (E e : bank.edges) if (e.rel.equals("Diverges")) { divergent.computeIfAbsent(e.from, k -> new HashSet<>()).add(e.to); divergent.computeIfAbsent(e.to, k -> new HashSet<>()).add(e.from); }
        Map<String, Ep> episodesById = new HashMap<>(); for (Ep e : bank.episodes) episodesById.put(e.id, e);
        List<E> similarLinks = bank.edges.stream().filter(e -> e.rel.equals("SimilarTo") && e.weight >= MIN_SIM).toList();
        LinkedHashMap<String, N> active = new LinkedHashMap<>();
        for (N n : bank.nodes) {
            boolean ok = CLERK.contains(n.kind) && !superseded.contains(n.id) && !folded.contains(n.id)
                && n.eps.stream().noneMatch(protectedEps::contains) && !n.eps.isEmpty()
                && n.eps.stream().allMatch(s -> { Ep e = episodesById.get(s); return e != null && Objects.equals(e.project, projectId); });
            if (ok) active.put(n.id, n);
        }
        List<E> similarEdges = similarLinks.stream().filter(e -> e.rel.equals("SimilarTo") && e.weight >= MIN_SIM && active.containsKey(e.from) && active.containsKey(e.to)
            && active.get(e.from).kind.equals(active.get(e.to).kind)).toList();
        if (similarEdges.isEmpty()) return List.of();
        LinkedHashMap<String, LinkedHashSet<String>> adjacency = new LinkedHashMap<>();
        for (E e : similarEdges) { adjacency.computeIfAbsent(e.from, k -> new LinkedHashSet<>()).add(e.to); adjacency.computeIfAbsent(e.to, k -> new LinkedHashSet<>()).add(e.from); }
        Set<String> visited = new HashSet<>(); List<List<N>> qualifying = new ArrayList<>();
        for (String start : adjacency.keySet()) {
            if (!visited.add(start)) continue;
            List<String> component = new ArrayList<>(); ArrayDeque<String> frontier = new ArrayDeque<>(); frontier.addLast(start);
            while (!frontier.isEmpty()) { String id = frontier.removeFirst(); component.add(id); for (String nx : adjacency.getOrDefault(id, new LinkedHashSet<>())) if (visited.add(nx)) frontier.addLast(nx); }
            List<N> nodes = component.stream().map(active::get).filter(Objects::nonNull).toList();
            if (nodes.isEmpty()) continue;
            int threshold = MAX_SIMILAR.getOrDefault(nodes.get(0).kind, Integer.MAX_VALUE);
            if (nodes.size() > threshold) qualifying.addAll(List.of(nodes));
        }
        return orderClusters(bank, similarEdges, qualifying, episodesById, divergent, newestSettles);
    }
    static List<List<N>> orderClusters(Bank bank, List<E> similarEdges, List<List<N>> qualifying, Map<String, Ep> episodesById, Map<String, Set<String>> divergent, boolean newestSettles) {
        Map<String, Float> weights = new HashMap<>();
        Map<String, List<Float>> byId = new LinkedHashMap<>();
        for (E e : similarEdges) { byId.computeIfAbsent(e.from, k -> new ArrayList<>()).add(e.weight); byId.computeIfAbsent(e.to, k -> new ArrayList<>()).add(e.weight); }
        for (var en : byId.entrySet()) { float s = 0f; for (float v : en.getValue()) s += v; weights.put(en.getKey(), s); }
        List<List<N>> sorted = new ArrayList<>(qualifying); sorted.sort((x, y) -> Integer.compare(y.size(), x.size()));
        List<List<N>> out = new ArrayList<>();
        for (List<N> component : sorted) {
            if (newestSettles) {
                Comparator<N> cmp = Comparator.<N>comparingLong(n -> n.eps.stream().map(episodesById::get).filter(Objects::nonNull).mapToLong(e -> e.created).max().orElse(Long.MIN_VALUE)).thenComparingLong(n -> n.created).thenComparing(n -> n.id);
                N newest = component.get(0); for (int i = 1; i < component.size(); i++) if (cmp.compare(newest, component.get(i)) < 0) newest = component.get(i);
                final N nw = newest;
                List<N> settled = new ArrayList<>(component.stream().filter(n -> !n.id.equals(nw.id) && !sig(n.text).equals(sig(nw.text)) && settles(n.text, nw.text)).toList());
                settled.sort((x, y) -> Float.compare(weights.getOrDefault(y.id, 0f), weights.getOrDefault(x.id, 0f)));
                List<N> agreeing = new ArrayList<>(component.stream().filter(n -> !n.id.equals(nw.id) && sig(n.text).equals(sig(nw.text)) && !contrasts(n.text, nw.text)).toList());
                agreeing.sort((x, y) -> Float.compare(weights.getOrDefault(y.id, 0f), weights.getOrDefault(x.id, 0f)));
                if (settled.isEmpty()) out.add(List.of());
                else { List<N> all = new ArrayList<>(); all.add(nw); all.addAll(settled); all.addAll(agreeing); out.add(all.subList(0, Math.min(BATCH, all.size()))); }
            } else {
                LinkedHashMap<String, List<N>> groups = new LinkedHashMap<>();
                for (N n : component) groups.computeIfAbsent(sig(n.text), k -> new ArrayList<>()).add(n);
                List<List<N>> vals = new ArrayList<>(groups.values());
                List<N> best = vals.get(0);
                for (int i = 1; i < vals.size(); i++) {
                    List<N> g = vals.get(i);
                    int c = Integer.compare(best.size(), g.size());
                    if (c == 0) c = Double.compare(best.stream().mapToDouble(n -> (double) weights.getOrDefault(n.id, 0f)).sum(), g.stream().mapToDouble(n -> (double) weights.getOrDefault(n.id, 0f)).sum());
                    if (c < 0) best = g;
                }
                List<N> members = new ArrayList<>(best); members.sort((x, y) -> Float.compare(weights.getOrDefault(y.id, 0f), weights.getOrDefault(x.id, 0f)));
                List<N> kept = new ArrayList<>();
                for (N n : members) {
                    if (kept.size() < BATCH && kept.stream().noneMatch(o -> (divergent.containsKey(n.id) && divergent.get(n.id).contains(o.id)) || contrasts(n.text, o.text))) kept.add(n);
                }
                out.add(kept);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- bridgeFolds
    record Pair(N a, N b, Terms terms) {}
    record BridgeCluster(N bridge, List<N> members, Terms terms) {}
    static List<BridgeCluster> bridgeFolds(Bank bank, String episodeId, Set<String> protectedEps, String projectId) {
        Map<String, Ep> eps = new HashMap<>(); for (Ep e : bank.episodes) eps.put(e.id, e);
        List<N> bridgeable = bank.nodes.stream().filter(n -> n.eps.contains(episodeId) && CLAIM.contains(n.kind)).toList();
        if (bridgeable.isEmpty()) return List.of();
        Set<String> superseded = bank.edges.stream().filter(e -> e.rel.equals("Supersedes")).map(e -> e.to).collect(Collectors.toSet());
        Set<String> folded = bank.edges.stream().filter(e -> e.rel.equals("ConsolidatedFrom")).map(e -> e.to).collect(Collectors.toSet());
        java.util.function.Predicate<N> current = n -> CLAIM.contains(n.kind) && !superseded.contains(n.id) && !folded.contains(n.id) && !n.eps.isEmpty()
            && n.eps.stream().noneMatch(protectedEps::contains) && n.eps.stream().allMatch(s -> { Ep e = eps.get(s); return e != null && Objects.equals(e.project, projectId); });
        List<N> candidates = new ArrayList<>(bridgeable.stream().filter(current).toList()); candidates.sort(Comparator.comparing(n -> n.id));
        if (candidates.isEmpty()) return List.of();
        Map<String, N> nodesById = new HashMap<>(); for (N n : bank.nodes) nodesById.put(n.id, n);
        java.util.function.Function<N, Long> latest = n -> { OptionalLong m = n.eps.stream().map(eps::get).filter(Objects::nonNull).mapToLong(e -> e.created).max(); return m.isPresent() ? m.getAsLong() : null; };
        List<Pair> pairs = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (E e : bank.edges) {
            if (!e.rel.equals("Diverges")) continue;
            N a = nodesById.get(e.from); if (a == null || !current.test(a)) continue;
            N b = nodesById.get(e.to); if (b == null || !current.test(b)) continue;
            if (!a.kind.equals(b.kind)) continue;
            Terms t = bridgeTerms(e.meta.getOrDefault("frameKey", ""), e.meta.getOrDefault("fromFiller", ""), e.meta.getOrDefault("toFiller", ""));
            if (t == null) continue;
            if (seen.add(a.id + "\u0000" + b.id)) pairs.add(new Pair(a, b, t));
        }
        pairs.sort(Comparator.<Pair, String>comparing(p -> p.a().id).thenComparing(p -> p.b().id));
        if (pairs.isEmpty()) return List.of();
        List<E> similar = bank.edges.stream().filter(e -> e.rel.equals("SimilarTo") && e.weight >= MIN_SIM).toList();
        int batch = Math.max(BATCH, 3);
        Map<String, List<Object[]>> similarTo = new LinkedHashMap<>();
        for (E e : bank.edges) if (e.rel.equals("SimilarTo")) { similarTo.computeIfAbsent(e.from, k -> new ArrayList<>()).add(new Object[]{e.to, e.weight}); similarTo.computeIfAbsent(e.to, k -> new ArrayList<>()).add(new Object[]{e.from, e.weight}); }
        List<BridgeCluster> out = new ArrayList<>();
        for (N m : candidates) {
            Long lm = latest.apply(m); if (lm == null) continue;
            for (Pair p : pairs) {
                if (!(p.a().kind.equals(m.kind) && !p.a().id.equals(m.id) && !p.b().id.equals(m.id))) continue;
                Long la = latest.apply(p.a()), lb = latest.apply(p.b());
                if (!((la == null ? Long.MAX_VALUE : la) < lm && (lb == null ? Long.MAX_VALUE : lb) < lm)) continue;
                if (!statesFillers(p.terms(), m.text)) continue;
                double vector = 0.0; boolean any = false;
                for (Object[] o : similarTo.getOrDefault(m.id, List.of())) if (o[0].equals(p.a().id) || o[0].equals(p.b().id)) { double w = ((Float) o[1]).doubleValue(); if (!any || w > vector) vector = w; any = true; }
                double words = frameShare(p.terms(), m.text);
                double join = 1 - (1 - Math.min(1.0, Math.max(0.0, vector))) * (1 - Math.min(1.0, Math.max(0.0, words)));
                if (!(join >= (double) MIN_SIM)) continue;
                List<N> core = List.of(m, p.a(), p.b()); Set<String> coreIds = core.stream().map(n -> n.id).collect(Collectors.toSet());
                List<Object[]> extras = new ArrayList<>();
                for (E e : similar) {
                    String id = null;
                    if (coreIds.contains(e.from) && !coreIds.contains(e.to)) id = e.to; else if (coreIds.contains(e.to) && !coreIds.contains(e.from)) id = e.from;
                    if (id == null) continue;
                    N n = nodesById.get(id);
                    if (n != null && n.kind.equals(m.kind) && current.test(n) && statesSide(p.terms(), n.text)) extras.add(new Object[]{n, e.weight});
                }
                extras.sort((x, y) -> { int c = Float.compare((Float) y[1], (Float) x[1]); return c != 0 ? c : ((N) x[0]).id.compareTo(((N) y[0]).id); });
                List<N> members = new ArrayList<>(core); Set<String> taken = new HashSet<>(); int limit = batch - core.size();
                for (Object[] o : extras) { N n = (N) o[0]; if (taken.add(n.id) && limit-- > 0) members.add(n); }
                out.add(new BridgeCluster(m, members, p.terms()));
            }
        }
        return out;
    }
    static long fnv(String text) { long hash = -0x340d631b7bdddcdbL; for (int i = 0; i < text.length(); i++) { hash ^= (long) text.charAt(i); hash *= 0x100000001b3L; } return hash; }
    static String stableHash(String t) { return Long.toUnsignedString(fnv(t), 16); }

    // ---------------------------------------------------------------- generation
    static final String[] FRAMES = {"We use %s for the database", "The cache is %s", "Deploy target is %s", "Port %s is open", "Tabs are %s in this repo", "The retry limit is %s"};
    static final String[] FILLERS = {"Postgres", "MySQL", "Redis", "SQLite", "8080", "9090", "enabled", "disabled", "\"alpha\"", "Mongo", "PostgreSQL", "v2.1", "3,5"};
    static String sentence() {
        String f = pick(FRAMES), x = pick(FILLERS), y = pick(FILLERS);
        switch (rnd(9)) {
            case 0: return String.format(f, x) + ".";
            case 1: return String.format(f, x) + " today.";
            case 2: return String.format(f, x) + ", not " + y + ".";
            case 3: return "Maybe " + String.format(f, x) + ", maybe " + String.format(f, y) + ".";
            case 4: return "It is not true that " + String.format(f, x) + ".";
            case 5: return String.format(f, x) + " and also " + y + ".";
            case 6: return "It was thought that " + String.format(f, x) + ", but " + String.format(f, y) + ".";
            default: return String.format(f, x);
        }
    }
    static final String[] NOISE = {"\u00e9t\u00e9", "\u65e5\u672c\u8a9e", "\ud83d\ude00 smile", "\u017fo", "\"quoted \u00e9 text\"", "`code_span`", "snake_case_id", "CamelCaseId", "a.b/c", "v1.2.3", "can't", "DON'T", "NOT", "\u00a0nbsp", "x --- y", "1.5a 12a", "'single quoted'", "foo...", "!?;", "\"\"", "tab\there", "line\nbreak"};
    static String noisy() { StringBuilder b = new StringBuilder(); int n = 1 + rnd(8); for (int i = 0; i < n; i++) { if (i > 0) b.append(pick(new String[]{" ", " ", "  ", ", ", ". "})); b.append(rnd(3) == 0 ? pick(NOISE) : pick(new String[]{"the", "pen", "is", "Blue", "black", "Use", "chose", "Alice", "port", "8080", "not", "never", "enabled", "Postgres", "mysql", "database", "of", "A", "I"})); } return b.toString(); }

    public static void main(String[] args) {
        StringBuilder out = new StringBuilder();
        // 1. claim signatures and tokens over noise
        for (int i = 0; i < 250; i++) {
            String t = i % 2 == 0 ? noisy() : sentence() + " " + noisy();
            out.append("SIG ").append(h(t)).append(' ').append(negated(t) ? 1 : 0).append(' ').append(list(sigValues(t))).append('\n');
            List<Tok> toks = tokens(t);
            out.append("TOK ").append(h(t)).append(' ').append(toks.size());
            for (Tok k : toks) out.append(' ').append(h(k.raw())).append(',').append(h(k.norm())).append(',').append(k.content() ? 1 : 0).append(k.filler() ? 1 : 0).append(k.negation() ? 1 : 0);
            out.append('\n');
        }
        // 2. contrasts, settles, bridge terms over sentence pairs that share frames
        for (int i = 0; i < 700; i++) {
            String a = sentence(), b = rnd(4) == 0 ? noisy() : sentence();
            if (rnd(2) == 0) { b = a.replace(pick(FILLERS), pick(FILLERS)); }
            Contrast c = between(a, b);
            out.append("BTW ").append(h(a)).append(' ').append(h(b)).append(' ');
            if (c == null) out.append("0");
            else {
                out.append("1 ").append(h(c.frameKey())).append(' ').append(h(c.frameText())).append(' ').append(h(c.subject())).append(' ').append(h(c.left())).append(' ').append(h(c.right())).append(' ')
                   .append(h(c.leftText())).append(' ').append(h(c.rightText())).append(' ').append(c.slots().size());
                for (List<List<String>> s : c.slots()) out.append(' ').append(list(s.get(0))).append(' ').append(list(s.get(1)));
                Terms t = bridgeTerms(c.frameKey(), c.left(), c.right());
                out.append(' ').append(t == null ? "N" : "T " + list(t.frame()) + " " + t.slots().size() + t.slots().stream().map(s -> " " + list(s.get(0)) + " " + list(s.get(1))).collect(Collectors.joining()));
                String m = rnd(2) == 0 ? a + " " + b : sentence();
                out.append(' ').append(h(m)).append(' ');
                if (t == null) out.append("N"); else out.append(bridges(t, m) ? 1 : 0).append(statesSide(t, m) ? 1 : 0).append(statesFillers(t, m) ? 1 : 0).append(' ').append(Double.doubleToRawLongBits(frameShare(t, m)));
            }
            out.append(' ').append(contrasts(a, b) ? 1 : 0).append(settles(a, b) ? 1 : 0).append(settles(b, a) ? 1 : 0).append('\n');
        }
        // 3. banks: clusters and bridge folds. Even cases are dense similar-memory banks (clusters), odd cases are bridge scenarios.
        for (int caseNo = 0; caseNo < 140; caseNo++) {
            Bank bank = new Bank();
            boolean dense = caseNo % 2 == 0;
            int nEps = 3 + rnd(5);
            for (int i = 0; i < nEps; i++) { Ep e = new Ep(); e.id = "ep" + i; e.project = rnd(12) == 0 ? "p2" : "p1"; e.created = 1000L * (i + 1) + rnd(900); bank.episodes.add(e); }
            if (rnd(10) == 0) bank.episodes.get(0).project = null;
            String famFrame = pick(FRAMES);
            String fx = pick(FILLERS), fy = pick(FILLERS);
            while (fy.equals(fx)) fy = pick(FILLERS);
            int nNodes = dense ? 10 + rnd(14) : 5 + rnd(8);
            String[] kinds = {"Context", "Phrase", "Summary", "NounTag", "Frame"};
            for (int i = 0; i < nNodes; i++) {
                N n = new N(); n.id = "n" + i + (rnd(5) == 0 ? "\u00e9" : ""); n.kind = rnd(10) == 0 ? pick(kinds) : "Context";
                int style = rnd(dense ? 10 : 6);
                String x = rnd(3) == 0 ? pick(FILLERS) : fx, y = rnd(3) == 0 ? pick(FILLERS) : fy;
                if (dense) {
                    n.text = style < 5 ? String.format(famFrame, fx) + "." : style == 5 ? String.format(famFrame, fx) + " today." : style == 6 ? String.format(famFrame, fx) + ", not " + fy + "." : style == 7 ? String.format(famFrame, x) + "." : style == 8 ? "We weighed " + fx + " against " + fy + ": " + String.format(famFrame, fy) + "." : sentence();
                } else {
                    n.text = style == 0 ? String.format(famFrame, fx) + "." : style == 1 ? String.format(famFrame, fy) + "." : style == 2 ? String.format(famFrame, fy) + ", not " + fx + "." : style == 3 ? "We weighed " + fx + " against " + fy + ": " + String.format(famFrame, fy) + ", not " + fx + "." : style == 4 ? "Maybe " + String.format(famFrame, fx) + ", maybe " + String.format(famFrame, fy) + "." : sentence();
                }
                int ne = 1 + (rnd(5) == 0 ? 1 : 0); for (int k = 0; k < ne; k++) { String e = "ep" + (dense ? rnd(nEps) : Math.min(nEps - 1, (i * nEps) / nNodes + rnd(2))); if (!n.eps.contains(e)) n.eps.add(e); }
                if (rnd(30) == 0) n.eps.clear();
                n.created = 500L * (1 + rnd(30)); n.salience = rnd(4) / 3f; n.confidence = 1f - rnd(3) * .25f;
                bank.nodes.add(n);
            }
            if (rnd(8) == 0 && !bank.nodes.isEmpty()) { N d = bank.nodes.get(rnd(bank.nodes.size())); N dup = new N(); dup.id = d.id; dup.kind = d.kind; dup.text = sentence(); dup.eps = new ArrayList<>(d.eps); dup.created = d.created; bank.nodes.add(dup); }
            float[] wset = {0.7f, 0.82f, 0.85f, 0.9f, 0.95f, 1.0f, 0.81999f, 0.9f, 0.95f, 0.88f};
            int nEdges = nNodes * (dense ? 2 + rnd(3) : 1 + rnd(2));
            int edgeNo = 0;
            for (int i = 0; i < nEdges; i++) {
                N a = pick(bank.nodes), b = pick(bank.nodes); if (a.id.equals(b.id)) continue;
                E e = new E(); e.id = "e" + (edgeNo++); e.from = a.id; e.to = b.id; e.rel = "SimilarTo"; e.weight = wset[rnd(wset.length)]; e.created = i;
                int r = rnd(dense ? 30 : 14);
                if (r == 0) e.rel = "Supersedes"; else if (r == 1) e.rel = "ConsolidatedFrom";
                bank.edges.add(e);
            }
            // divergence markers as the contrast step writes them
            for (int i = 0; i < bank.nodes.size(); i++) for (int j = i + 1; j < bank.nodes.size(); j++) {
                N a = bank.nodes.get(i), b = bank.nodes.get(j);
                if (!a.kind.equals(b.kind) || !CLAIM.contains(a.kind) || a.id.equals(b.id) || rnd(dense ? 5 : 1) != 0) continue;
                N left = a.id.compareTo(b.id) <= 0 ? a : b, right = left == a ? b : a;
                Contrast c = between(left.text, right.text);
                if (c == null) continue;
                E e = new E(); e.id = "diverges:" + left.id + "|" + right.id; e.from = left.id; e.to = right.id; e.rel = "Diverges"; e.created = 1;
                e.meta.put("frameKey", c.frameKey()); e.meta.put("fromFiller", c.left()); e.meta.put("toFiller", c.right());
                bank.edges.add(e);
            }
            Set<String> prot = new LinkedHashSet<>(); if (rnd(6) == 0) prot.add("ep" + rnd(nEps));
            String project = rnd(10) == 0 ? "p2" : "p1";
            out.append("BANK ").append(nEps).append(' ').append(bank.nodes.size()).append(' ').append(bank.edges.size()).append(' ').append(list(prot)).append(' ').append(project == null ? "N" : h(project)).append('\n');
            for (Ep e : bank.episodes) out.append("EP ").append(h(e.id)).append(' ').append(e.project == null ? "N" : h(e.project)).append(' ').append(e.created).append('\n');
            for (N n : bank.nodes) out.append("ND ").append(h(n.id)).append(' ').append(n.kind).append(' ').append(h(n.text)).append(' ').append(list(n.eps)).append(' ').append(n.created).append(' ').append(fbits(n.salience)).append(' ').append(fbits(n.confidence)).append('\n');
            for (E e : bank.edges) {
                out.append("ED ").append(h(e.id)).append(' ').append(h(e.from)).append(' ').append(h(e.to)).append(' ').append(e.rel).append(' ').append(fbits(e.weight)).append(' ').append(e.created);
                out.append(' ').append(e.meta.size()); for (var m : e.meta.entrySet()) out.append(' ').append(h(m.getKey())).append(' ').append(h(m.getValue()));
                out.append('\n');
            }
            for (int mode = 0; mode < 2; mode++) {
                List<List<N>> cl = clusters(bank, prot, project, mode == 1);
                out.append("CLU ").append(mode).append(' ').append(cl.size()).append('\n');
                for (List<N> c : cl) out.append("C ").append(ids(c)).append('\n');
            }
            for (Ep e : bank.episodes) {
                List<BridgeCluster> bf = bridgeFolds(bank, e.id, prot, project);
                out.append("BRG ").append(h(e.id)).append(' ').append(bf.size()).append('\n');
                for (BridgeCluster b : bf) {
                    out.append("B ").append(h(b.bridge().id)).append(' ').append(ids(b.members())).append(' ').append(list(b.terms().frame())).append(' ').append(b.terms().slots().size());
                    for (List<LinkedHashSet<String>> s : b.terms().slots()) out.append(' ').append(list(s.get(0))).append(' ').append(list(s.get(1)));
                    // BridgeFold.batch
                    List<N> items = b.members();
                    List<String> sorted = items.stream().map(n -> n.id).sorted().toList();
                    String id = "bridge:" + stableHash(String.join("|", sorted));
                    LinkedHashSet<String> epIds = new LinkedHashSet<>(); for (N n : items) for (String s : String.join(",", n.eps).split(",")) if (!s.trim().isEmpty()) epIds.add(s.trim());
                    float sal = Float.MIN_VALUE - Float.MIN_VALUE; boolean first = true; float conf = 0f; boolean firstC = true;
                    for (N n : items) { float s = Math.min(1f, Math.max(0f, n.salience)); sal = first ? s : Math.max(sal, s); first = false; conf = firstC ? n.confidence : Math.min(conf, n.confidence); firstC = false; }
                    out.append(" | ").append(h(id)).append(' ').append(list(epIds)).append(' ').append(fbits(sal)).append(' ').append(fbits(conf)).append(' ').append(h(String.join(",", items.stream().map(n -> n.id).toList())));
                    out.append('\n');
                }
            }
            out.append("END\n");
        }
        System.out.print(out);
    }
}
