// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_variant_fixture.txt: the Kotlin contrast step and variant register,
// MemoryVariantRegister.kt (mutationFor, mergeMutationFor, contrastMutation, attestation, stableHash) over MemoryContrast.kt, transcribed into Java
// (the contrast code is the same transcription as scripts/gen-jvm-memory-condense-fixture.java; the stated-date regex is the Kotlin one verbatim). The action fold is not
// ported yet: the banks have no action steps (no text starts with ACTION and none is an `action:` memory), and some carry action SECTIONS so the
// "both derived from an action: no contrast" path runs. Run (any JDK 21):
//   java scripts/gen-jvm-memory-variant-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_variant_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; lists are comma-joined, "-" is empty; "N" is null. SplitMix64, seed 13.
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

public class gen_jvm_memory_variant_fixture {
    // ---------------------------------------------------------------- random
    static long state = 13;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static <T> T pick(List<T> xs) { return xs.get(rnd(xs.size())); }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }

    // ---------------------------------------------------------------- encoding
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String list(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_variant_fixture::h).collect(Collectors.joining(",")); }
    static String ids(Collection<N> xs) { return xs.isEmpty() ? "-" : xs.stream().map(n -> h(n.id)).collect(Collectors.joining(",")); }
    static int fbits(float f) { return Float.floatToRawIntBits(f); }

    // ---------------------------------------------------------------- model + variant register
    // ---------------------------------------------------------------- model
    static class N { String id, kind, text; List<String> eps = new ArrayList<>(), secs = new ArrayList<>(); long created; Map<String, String> meta = new TreeMap<>(); }
    static class E { String id, from, to, rel; float weight = 1f; long created; Map<String, String> meta = new TreeMap<>(); }
    static class Ep { String id, project, session, workflow, task, role; long created; }
    static class Bank { List<Ep> episodes = new ArrayList<>(); List<N> nodes = new ArrayList<>(); List<E> edges = new ArrayList<>(); }
    static final Set<String> CLAIM = Set.of("Context", "Phrase", "Summary");
    static String opt(String s) { return s == null ? "N" : h(s); }
    static String meta(Map<String, String> m) { StringBuilder b = new StringBuilder().append(m.size()); for (var e : m.entrySet()) b.append(' ').append(h(e.getKey())).append(' ').append(h(e.getValue())); return b.toString(); }

    // ---------------------------------------------------------------- MemoryVariantRegister
    static final Pattern STATED_DATE = Pattern.compile("\\b(19|20)\\d\\d-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])\\b");
    static long fnv(String text) { long hash = -0x340d631b7bdddcdbL; for (int i = 0; i < text.length(); i++) { hash ^= (long) text.charAt(i); hash *= 0x100000001b3L; } return hash; }
    static String stableHash(String t) { return Long.toUnsignedString(fnv(t), 16); }
    static String joined(List<String> values) { return values.stream().filter(Objects::nonNull).filter(s -> !blank(s)).distinct().collect(Collectors.joining(",")); }
    static Map<String, String> attestation(N memory, String subject, Map<String, Ep> eps) {
        List<Ep> episodes = memory.eps.stream().map(eps::get).filter(Objects::nonNull).toList();
        Map<String, String> m = new LinkedHashMap<>();
        m.put("recordedAt", Long.toString(memory.created));
        m.put("episodeAt", joined(episodes.stream().map(e -> Long.toString(e.created)).toList()));
        Matcher d = STATED_DATE.matcher(memory.text); if (d.find()) m.put("eventAt", d.group());
        m.put("subject", subject);
        m.put("sourceEpisodeIds", joined(memory.eps));
        m.put("sessions", joined(episodes.stream().map(e -> e.session).toList()));
        m.put("projectId", joined(episodes.stream().map(e -> e.project).toList()));
        m.put("workflowRunId", joined(episodes.stream().map(e -> e.workflow).toList()));
        m.put("taskRunId", joined(episodes.stream().map(e -> e.task).toList()));
        m.put("roleId", joined(episodes.stream().map(e -> e.role).toList()));
        m.values().removeIf(String::isEmpty);
        return m;
    }
    static List<N> claimsOf(Bank b) { Set<String> sup = b.edges.stream().filter(e -> e.rel.equals("Supersedes")).map(e -> e.to).collect(Collectors.toSet()); return b.nodes.stream().filter(n -> CLAIM.contains(n.kind) && !sup.contains(n.id)).toList(); }
    record Out(List<N> nodes, List<E> edges) {}
    static Out mutationFor(Bank b, String episodeId, long now, Set<String> sections) { List<N> claims = claimsOf(b); return contrastMutation(b, claims, claims.stream().filter(n -> n.eps.contains(episodeId)).toList(), now, sections, (x, y) -> true); }
    static Out mergeMutationFor(Bank b, List<Set<String>> sides, long now, Set<String> sections) {
        if (sides.size() < 2) return new Out(List.of(), List.of());
        List<N> claims = claimsOf(b); Set<String> members = sides.stream().flatMap(Set::stream).collect(Collectors.toSet());
        java.util.function.BiPredicate<N, N> apart = (x, y) -> sides.stream().anyMatch(s -> s.contains(x.id) && !s.contains(y.id)) && sides.stream().anyMatch(s -> s.contains(y.id) && !s.contains(x.id));
        return contrastMutation(b, claims, claims.stream().filter(n -> members.contains(n.id)).toList(), now, sections, apart);
    }
    static boolean derivedFromAction(N n, Set<String> sections) { return !sections.isEmpty() && !n.secs.isEmpty() && sections.containsAll(n.secs); }
    static Out contrastMutation(Bank b, List<N> claims, List<N> own, long now, Set<String> sections, java.util.function.BiPredicate<N, N> comparable) {
        if (own.isEmpty()) return new Out(List.of(), List.of());
        Map<String, Ep> eps = new HashMap<>(); for (Ep e : b.episodes) eps.put(e.id, e);
        Set<String> existingNodes = b.nodes.stream().map(n -> n.id).collect(Collectors.toSet()), existingEdges = b.edges.stream().map(e -> e.id).collect(Collectors.toSet());
        Map<String, Set<String>> termsOf = new HashMap<>();
        java.util.function.Function<N, Set<String>> terms = n -> termsOf.computeIfAbsent(n.id, k -> tokens(n.text).stream().filter(Tok::content).map(Tok::norm).collect(Collectors.toCollection(HashSet::new)));
        Map<String, List<N>> postings = new HashMap<>();
        for (N n : claims) for (String t : terms.apply(n)) postings.computeIfAbsent(t, k -> new ArrayList<>()).add(n);
        List<N> nodes = new ArrayList<>(); List<E> edges = new ArrayList<>(); Set<String> newNodes = new HashSet<>(), newEdges = new HashSet<>(), compared = new HashSet<>();
        java.util.function.Consumer<N> addNode = n -> { if (!existingNodes.contains(n.id) && newNodes.add(n.id)) nodes.add(n); };
        java.util.function.Consumer<E> addEdge = e -> { if (!existingEdges.contains(e.id) && newEdges.add(e.id)) edges.add(e); };
        for (N node : own) {
            Map<String, Integer> overlap = new HashMap<>(); Map<String, N> byId = new HashMap<>();
            for (String term : terms.apply(node)) for (N other : postings.getOrDefault(term, List.of())) if (!other.id.equals(node.id) && other.kind.equals(node.kind) && comparable.test(node, other)) { overlap.merge(other.id, 1, Integer::sum); byId.put(other.id, other); }
            List<Map.Entry<String, Integer>> ranked = new ArrayList<>(overlap.entrySet());
            ranked.sort((x, y) -> { int c = Integer.compare(y.getValue(), x.getValue()); return c != 0 ? c : x.getKey().compareTo(y.getKey()); });
            for (Map.Entry<String, Integer> en : ranked.subList(0, Math.min(48, ranked.size()))) {
                N other = byId.get(en.getKey()); N left = node.id.compareTo(other.id) <= 0 ? node : other, right = left == node ? other : node;
                if (!compared.add(left.id + "\u0000" + right.id)) continue;
                Contrast c = derivedFromAction(left, sections) && derivedFromAction(right, sections) ? null : between(left.text, right.text);
                if (c == null) continue;
                String frameId = "frame:" + stableHash(c.frameKey());
                N frame = new N(); frame.id = frameId; frame.kind = "Frame"; frame.text = c.frameText(); frame.created = now; frame.meta.put("frameKey", c.frameKey()); frame.meta.put("subject", c.subject()); addNode.accept(frame);
                E dv = new E(); dv.id = "diverges:" + left.id + "|" + right.id; dv.from = left.id; dv.to = right.id; dv.rel = "Diverges"; dv.created = now;
                dv.meta.put("basis", "contrast"); dv.meta.put("frameKey", c.frameKey()); dv.meta.put("frameId", frameId); dv.meta.put("fromFiller", c.left()); dv.meta.put("toFiller", c.right()); addEdge.accept(dv);
                String[][] sides = {{left.id, c.left(), c.leftText()}, {right.id, c.right(), c.rightText()}};
                for (String[] side : sides) {
                    N memory = side[0].equals(left.id) ? left : right;
                    String variantId = "variant:" + stableHash(c.frameKey() + "\u0000" + side[1]);
                    N variant = new N(); variant.id = variantId; variant.kind = "Variant"; variant.text = blank(side[2]) ? "(nothing in this slot)" : side[2]; variant.created = now; variant.meta.put("frameKey", c.frameKey()); variant.meta.put("filler", side[1]); addNode.accept(variant);
                    E vo = new E(); vo.id = "variantof:" + variantId; vo.from = variantId; vo.to = frameId; vo.rel = "VariantOf"; vo.created = now; addEdge.accept(vo);
                    E at = new E(); at.id = "attests:" + memory.id + "|" + variantId; at.from = memory.id; at.to = variantId; at.rel = "Attests"; at.created = now; at.meta = new TreeMap<>(attestation(memory, c.subject(), eps)); addEdge.accept(at);
                }
            }
        }
        return new Out(nodes, edges);
    }
    static void emit(StringBuilder out, Out o) {
        out.append(o.nodes().size()).append(' ').append(o.edges().size()).append('\n');
        for (N n : o.nodes()) out.append("N ").append(h(n.id)).append(' ').append(n.kind).append(' ').append(h(n.text)).append(' ').append(n.created).append(' ').append(meta(n.meta)).append('\n');
        for (E e : o.edges()) out.append("E ").append(h(e.id)).append(' ').append(h(e.from)).append(' ').append(h(e.to)).append(' ').append(e.rel).append(' ').append(fbits(e.weight)).append(' ').append(e.created).append(' ').append(meta(e.meta)).append('\n');
    }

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
            List<String> l = slot.get(0).stream().filter(gen_jvm_memory_variant_fixture::contentWord).toList(), r = slot.get(1).stream().filter(gen_jvm_memory_variant_fixture::contentWord).toList();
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
        for (int caseNo = 0; caseNo < 60; caseNo++) {
            Bank b = new Bank(); int nEps = 2 + rnd(4);
            for (int i = 0; i < nEps; i++) { Ep e = new Ep(); e.id = "ep" + i; e.project = rnd(4) == 0 ? null : "p" + rnd(2); e.session = rnd(5) == 0 ? "" : "s" + rnd(3); e.workflow = rnd(3) == 0 ? null : "w" + rnd(2); e.task = rnd(3) == 0 ? " " : "t" + rnd(2); e.role = rnd(2) == 0 ? null : "r" + rnd(2); e.created = 1000L * (i + 1) + rnd(300); b.episodes.add(e); }
            int nNodes = 4 + rnd(9); String frame = pick(FRAMES); String x = pick(FILLERS), y = pick(FILLERS);
            Set<String> sections = new LinkedHashSet<>(); if (rnd(3) == 0) { sections.add("sec0"); sections.add("sec1"); }
            for (int i = 0; i < nNodes; i++) {
                N n = new N(); n.id = "n" + i + (rnd(6) == 0 ? "\u00e9" : ""); n.kind = rnd(5) == 0 ? pick(new String[]{"NounTag", "Phrase", "Summary", "Frame"}) : "Context";
                int style = rnd(8); String fx = rnd(2) == 0 ? x : pick(FILLERS), fy = rnd(2) == 0 ? y : pick(FILLERS);
                n.text = style == 0 ? String.format(frame, fx) + "." : style == 1 ? String.format(frame, fy) + "." : style == 2 ? "On 2026-03-02 " + String.format(frame, fx) + "." : style == 3 ? String.format(frame, fx) + ", not " + fy + "." : style == 4 ? noisy() : style == 5 ? "(" + String.format(frame, fx) + ")" : sentence();
                int ne = 1 + (rnd(4) == 0 ? 1 : 0); for (int k = 0; k < ne; k++) { String e = "ep" + rnd(nEps); if (!n.eps.contains(e)) n.eps.add(e); }
                if (!sections.isEmpty() && rnd(2) == 0) { n.secs.add("sec" + rnd(2)); if (rnd(4) == 0) n.secs.add("secX"); }
                n.created = 500L * (1 + rnd(20)); b.nodes.add(n);
            }
            int nEdges = rnd(4); for (int i = 0; i < nEdges; i++) { E e = new E(); e.id = "e" + i; e.from = b.nodes.get(rnd(nNodes)).id; e.to = b.nodes.get(rnd(nNodes)).id; if (e.from.equals(e.to)) continue; e.rel = "Supersedes"; e.created = i; b.edges.add(e); }
            out.append("VRB ").append(nEps).append(' ').append(b.nodes.size()).append(' ').append(b.edges.size()).append(' ').append(list(sections)).append('\n');
            for (Ep e : b.episodes) out.append("EP ").append(h(e.id)).append(' ').append(opt(e.project)).append(' ').append(e.created).append(' ').append(h(e.session)).append(' ').append(opt(e.workflow)).append(' ').append(opt(e.task)).append(' ').append(opt(e.role)).append('\n');
            for (N n : b.nodes) out.append("ND ").append(h(n.id)).append(' ').append(n.kind).append(' ').append(h(n.text)).append(' ').append(list(n.eps)).append(' ').append(list(n.secs)).append(' ').append(n.created).append('\n');
            for (E e : b.edges) out.append("ED ").append(h(e.id)).append(' ').append(h(e.from)).append(' ').append(h(e.to)).append(' ').append(e.rel).append(' ').append(fbits(e.weight)).append(' ').append(e.created).append('\n');
            long now = 9000 + rnd(100);
            for (Ep e : b.episodes) {
                Out o = mutationFor(b, e.id, now, sections); out.append("MUT ").append(h(e.id)).append(' ').append(now).append(' '); emit(out, o);
                // Writing it twice is a no-op: the second run over the bank that holds the first writes nothing.
                Bank again = new Bank(); again.episodes = b.episodes; again.nodes = new ArrayList<>(b.nodes); again.nodes.addAll(o.nodes()); again.edges = new ArrayList<>(b.edges); again.edges.addAll(o.edges());
                Out twice = mutationFor(again, e.id, now, sections); out.append("TWICE ").append(twice.nodes().size()).append(' ').append(twice.edges().size()).append('\n');
            }
            for (int m = 0; m < 2; m++) {
                int k = 1 + rnd(3); List<Set<String>> sides = new ArrayList<>();
                for (int i = 0; i < k; i++) { Set<String> side = new LinkedHashSet<>(); for (N n : b.nodes) if (rnd(2) == 0) side.add(n.id); sides.add(side); }
                Out o = mergeMutationFor(b, sides, now, sections);
                out.append("MRG ").append(now).append(' ').append(sides.size()); for (Set<String> s : sides) out.append(' ').append(list(s)); out.append(' '); emit(out, o);
            }
            out.append("END\n");
        }
        System.out.print(out);
    }
}
