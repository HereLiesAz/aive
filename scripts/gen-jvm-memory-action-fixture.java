// FROZEN: the Kotlin this drove, or the jar it was driven from (`memoryServer`), is gone, so it cannot be run again. It is kept to say how the fixture was made.
// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_action_fixture.txt: the Kotlin action fold, ActionFrameText.kt and ActionFold.kt
// (parse, render, readFolded, fold, plan, stepsOf, contrast, register), `actionFolds` and the action `BridgeFold.batch` of MemoryConsolidation.kt,
// and the contrast step with real action steps (MemoryVariantRegister.contrastMutation), transcribed into Java. The JSON elements are the REAL
// kotlinx.serialization-json 1.13.0 ones (the version in gradle/libs.versions.toml): `Json.parseToJsonElement`, `JsonElement.toString` and
// `equals` are not transcribed, they run. The contrast code is the same transcription as scripts/gen-jvm-memory-variant-fixture.java.
// Needs kotlinx-serialization-json-jvm 1.13.0, kotlinx-serialization-core-jvm 1.13.0 and kotlin-stdlib 2.x on the class path (the
// memoryServer install has them under lib/) and any JDK 21:
//   L=memoryServer/build/install/aive-memory/lib
//   java -cp $L/kotlinx-serialization-json-jvm-1.13.0.jar:$L/kotlinx-serialization-core-jvm-1.13.0.jar:$L/kotlin-stdlib-2.4.21.jar \
//     scripts/gen-jvm-memory-action-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_action_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; lists are comma-joined, "-" is empty; "N" is null. SplitMix64, seed 29.
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;
import kotlinx.serialization.json.*;

public class gen_jvm_memory_action_fixture {
    // ---------------------------------------------------------------- random
    static long state = 29;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static <T> T pick(List<T> xs) { return xs.get(rnd(xs.size())); }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }

    // ---------------------------------------------------------------- encoding
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String list(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_action_fixture::h).collect(Collectors.joining(",")); }
    static String ids(Collection<N> xs) { return xs.isEmpty() ? "-" : xs.stream().map(n -> h(n.id)).collect(Collectors.joining(",")); }
    static int fbits(float f) { return Float.floatToRawIntBits(f); }

    // ---------------------------------------------------------------- model + variant register
    // ---------------------------------------------------------------- model
    static class N { String id, kind, text; List<String> eps = new ArrayList<>(), secs = new ArrayList<>(); long created; float sal = 0.5f, conf = 1f; Map<String, String> meta = new TreeMap<>(); }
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
        Map<String, Step> steps = sections.isEmpty() ? Map.of() : stepsOf(b, sections);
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
                Step ls = steps.get(left.id), rs = steps.get(right.id);
                Contrast c = ls != null && rs != null ? afContrast(ls, rs) : derivedFromAction(left, sections) && derivedFromAction(right, sections) ? null : between(left.text, right.text);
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
            List<String> l = slot.get(0).stream().filter(gen_jvm_memory_action_fixture::contentWord).toList(), r = slot.get(1).stream().filter(gen_jvm_memory_action_fixture::contentWord).toList();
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


    // ---------------------------------------------------------------- ActionFrameText / ActionFold (the JSON is the real kotlinx one)
    static JsonElement pj(String s) { try { return Json.Default.parseToJsonElement(s); } catch (Exception e) { return null; } }
    static final Pattern BARE_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]*");
    static final Pattern HEADER = Pattern.compile("ACTION (\\S+) (ok|error) gate=(\\w+) effect=(true|false)");
    static final Pattern FHEADER = Pattern.compile("ACTION (\\S+) (ok|error) gate=(\\w+) effect=(\\w+)");
    static final List<String> GATES = List.of("None", "McpConsentAlways", "McpConsentRun", "McpConsentEach");
    static String nameText(String name) { return BARE_NAME.matcher(name).matches() ? name : JsonElementKt.JsonPrimitive(name).toString(); }
    record Rec(String op, List<String[]> args, String result, boolean err, String gate, boolean effect) {}
    static String renderRec(Rec r) {
        StringBuilder b = new StringBuilder("ACTION ").append(r.op).append(' ').append(r.err ? "error" : "ok").append(" gate=").append(r.gate).append(" effect=").append(r.effect);
        for (String[] a : r.args) b.append("\n ").append(nameText(a[0])).append(" = ").append(pj(a[1]).toString());
        return b.append("\nRESULT\n").append(r.result).toString();
    }
    static String[] splitArgument(String line) {
        try {
            int nameEnd; String name;
            if (line.startsWith("\"")) {
                int i = 1; while (i < line.length() && line.charAt(i) != '"') i += line.charAt(i) == '\\' ? 2 : 1;
                if (i >= line.length()) return null;
                nameEnd = i + 1;
                JsonElement e = Json.Default.parseToJsonElement(line.substring(0, nameEnd));
                if (!(e instanceof JsonPrimitive p) || !p.isString()) return null;
                name = p.getContent();
            } else {
                nameEnd = line.indexOf(' '); if (nameEnd <= 0) return null;
                name = line.substring(0, nameEnd); if (!BARE_NAME.matcher(name).matches()) return null;
            }
            if (!line.startsWith(" = ", nameEnd)) return null;
            return new String[]{name, line.substring(nameEnd + 3)};
        } catch (Exception e) { return null; }
    }
    record Parsed(String op, boolean err, String gate, boolean effect, LinkedHashMap<String, JsonElement> args, String result) {}
    static Parsed parse(String text) {
        int headerEnd = text.indexOf('\n'); if (headerEnd < 0) headerEnd = text.length();
        Matcher header = HEADER.matcher(text.substring(0, headerEnd)); if (!header.matches()) return null;
        String gate = GATES.stream().filter(g -> g.equals(header.group(3))).findFirst().orElse(null); if (gate == null) return null;
        LinkedHashMap<String, JsonElement> args = new LinkedHashMap<>(); int cursor = headerEnd;
        while (true) {
            if (cursor >= text.length()) return null;
            int lineStart = cursor + 1; int lineEnd = text.indexOf('\n', lineStart); if (lineEnd < 0) lineEnd = text.length();
            String line = text.substring(lineStart, lineEnd);
            if (line.equals("RESULT")) return new Parsed(header.group(1), header.group(2).equals("error"), gate, header.group(4).equals("true"), args, lineEnd >= text.length() ? "" : text.substring(lineEnd + 1));
            if (!line.startsWith(" ")) return null;
            String[] nv = splitArgument(line.substring(1)); if (nv == null) return null;
            JsonElement v = pj(nv[1]); if (v == null) return null;
            if (args.put(nv[0], v) != null) return null;
            cursor = lineEnd;
        }
    }
    static class Step {
        String op, gate, effect; boolean err; TreeMap<String, JsonElement> args = new TreeMap<>();
        String frame() { return String.join("\u001e", op, String.join("\u001f", args.keySet()), err ? "error" : "ok"); }
        List<String> slots() { List<String> l = args.entrySet().stream().filter(e -> e.getValue() == null).map(Map.Entry::getKey).sorted().collect(Collectors.toCollection(ArrayList::new)); if (gate.equals("_")) l.add("gate"); if (effect.equals("_")) l.add("effect"); return l; }
        String valueOf(String n) { switch (n) { case "gate": return gate.equals("_") ? null : gate; case "effect": return effect.equals("_") ? null : effect; default: JsonElement v = args.get(n); return v == null ? null : v.toString(); } }
    }
    static Step raw(Parsed p) { Step s = new Step(); s.op = p.op(); s.err = p.err(); s.gate = p.gate(); s.effect = Boolean.toString(p.effect()); s.args.putAll(p.args()); return s; }
    static String renderStep(Step s) {
        StringBuilder b = new StringBuilder("ACTION ").append(s.op).append(' ').append(s.err ? "error" : "ok").append(" gate=").append(s.gate).append(" effect=").append(s.effect);
        s.args.forEach((n, v) -> b.append("\n ").append(nameText(n)).append(" = ").append(v == null ? "_" : v.toString()));
        return b.toString();
    }
    static Step readFolded(String text) {
        String t = text; int e = t.length(); while (e > 0 && kws(t.charAt(e - 1))) e--; t = t.substring(0, e);
        String[] lines = t.split("\n", -1);
        Matcher header = FHEADER.matcher(lines[0]); if (!header.matches()) return null;
        String gate = header.group(3); if (!(gate.equals("_") || GATES.contains(gate))) return null;
        String effect = header.group(4); if (!(effect.equals("_") || effect.equals("true") || effect.equals("false"))) return null;
        LinkedHashMap<String, JsonElement> args = new LinkedHashMap<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i]; if (!line.startsWith(" ")) return null;
            String[] nv = splitArgument(line.substring(1)); if (nv == null) return null;
            JsonElement el = null;
            if (!nv[1].equals("_")) { el = pj(nv[1]); if (el == null) return null; }
            if (args.containsKey(nv[0])) return null; args.put(nv[0], el);
        }
        Step s = new Step(); s.op = header.group(1); s.err = header.group(2).equals("error"); s.gate = gate; s.effect = effect; s.args.putAll(args); return s;
    }
    static <T> T merged(List<T> values) { T head = values.get(0); return head != null && values.stream().allMatch(head::equals) ? head : null; }
    static Step fold(List<Step> steps) {
        if (steps.isEmpty()) return null; Step first = steps.get(0);
        for (Step s : steps) if (!s.frame().equals(first.frame())) return null;
        Step r = new Step(); r.op = first.op; r.err = first.err;
        String g = merged(steps.stream().map(s -> s.gate.equals("_") ? null : s.gate).toList()); r.gate = g == null ? "_" : g;
        String f = merged(steps.stream().map(s -> s.effect.equals("_") ? null : s.effect).toList()); r.effect = f == null ? "_" : f;
        for (String name : first.args.keySet()) r.args.put(name, merged(steps.stream().map(s -> s.args.get(name)).toList()));
        return r;
    }
    static class Plan { Step step; String text; List<N> nodes = new ArrayList<>(); List<Step> steps = new ArrayList<>(); String frame() { return step.frame(); } }
    static Plan plan(List<N> nodes, List<Step> steps) { if (nodes.size() < 2) return null; Step s = fold(steps); if (s == null) return null; Plan p = new Plan(); p.step = s; p.text = renderStep(s); p.nodes = nodes; p.steps = steps; return p; }
    static Map<String, Step> stepsOf(Bank b, Set<String> sections) {
        Map<String, Step> steps = new LinkedHashMap<>();
        for (N n : b.nodes) {
            if (!n.kind.equals("Context")) continue;
            Step st;
            if (n.id.startsWith("action:") && "action-fold".equals(n.meta.get("semanticSource"))) st = readFolded(n.text);
            else if (derivedFromAction(n, sections)) { Parsed p = parse(n.text); st = p == null ? null : raw(p); }
            else st = null;
            if (st != null) steps.put(n.id, st);
        }
        return steps;
    }
    static Contrast afContrast(Step l, Step r) {
        if (!l.op.equals(r.op) || l.err == r.err || !l.args.equals(r.args)) return null;
        if (l.args.values().stream().anyMatch(Objects::isNull)) return null;
        String skeleton = l.op + l.args.entrySet().stream().map(e -> " " + e.getKey() + " " + e.getValue()).collect(Collectors.joining());
        String frameKey = tokens(skeleton).stream().map(Tok::norm).collect(Collectors.joining(" ")) + " _";
        String ol = l.err ? "error" : "ok", or = r.err ? "error" : "ok";
        return new Contrast(frameKey, skeleton + " _", l.op, List.of(List.of(List.of(ol), List.of(or))), ol, or, ol, or);
    }
    static Out register(Bank b, Plan plan, N version, Set<String> sourceIds, long now) {
        List<String> slots = plan.step.slots(); if (slots.isEmpty()) return new Out(List.of(), List.of());
        Set<String> existingNodes = b.nodes.stream().map(n -> n.id).collect(Collectors.toSet()), existingEdges = b.edges.stream().map(e -> e.id).collect(Collectors.toSet());
        Set<String> inherited = b.edges.stream().filter(e -> e.rel.equals("Attests") && sourceIds.contains(e.from)).map(e -> e.to).collect(Collectors.toSet());
        Map<String, Ep> eps = new HashMap<>(); for (Ep e : b.episodes) eps.put(e.id, e);
        Map<String, N> nodes = new LinkedHashMap<>(); Map<String, E> edges = new LinkedHashMap<>();
        java.util.function.Consumer<N> addNode = n -> { if (!existingNodes.contains(n.id)) nodes.putIfAbsent(n.id, n); };
        java.util.function.Consumer<E> addEdge = e -> { if (!existingEdges.contains(e.id)) edges.putIfAbsent(e.id, e); };
        String frameKey = plan.frame(); String frameId = "frame:" + stableHash(frameKey);
        Step sk = new Step(); sk.op = plan.step.op; sk.err = plan.step.err; sk.gate = "_"; sk.effect = "_"; for (String n : plan.step.args.keySet()) sk.args.put(n, null);
        N frame = new N(); frame.id = frameId; frame.kind = "Frame"; frame.text = renderStep(sk); frame.created = now; frame.meta.put("frameKey", frameKey); frame.meta.put("subject", plan.step.op); addNode.accept(frame);
        LinkedHashSet<String> attestedByVersion = new LinkedHashSet<>();
        for (int m = 0; m < plan.nodes.size(); m++) {
            N member = plan.nodes.get(m); Step step = plan.steps.get(m);
            for (String slot : slots) {
                String value = step.valueOf(slot); if (value == null) continue;
                String key = slot + " = " + value; String variantId = "variant:" + stableHash(frameKey + "\u0000" + key);
                N variant = new N(); variant.id = variantId; variant.kind = "Variant"; variant.text = key; variant.created = now; variant.meta.put("frameKey", frameKey); variant.meta.put("filler", key); addNode.accept(variant);
                E vo = new E(); vo.id = "variantof:" + variantId; vo.from = variantId; vo.to = frameId; vo.rel = "VariantOf"; vo.created = now; addEdge.accept(vo);
                E at = new E(); at.id = "attests:" + member.id + "|" + variantId; at.from = member.id; at.to = variantId; at.rel = "Attests"; at.created = now; at.meta = new TreeMap<>(attestation(member, plan.step.op, eps)); addEdge.accept(at);
                if (!inherited.contains(variantId)) attestedByVersion.add(variantId);
            }
        }
        for (String variantId : attestedByVersion) {
            E at = new E(); at.id = "attests:" + version.id + "|" + variantId; at.from = version.id; at.to = variantId; at.rel = "Attests"; at.created = now; at.meta = new TreeMap<>(attestation(version, plan.step.op, eps)); addEdge.accept(at);
        }
        return new Out(new ArrayList<>(nodes.values()), new ArrayList<>(edges.values()));
    }
    static List<Plan> actionFolds(Bank b, Set<String> sections, int policyBatch, String episodeId, Set<String> protectedEps, String projectId) {
        Map<String, Step> steps = stepsOf(b, sections); if (steps.isEmpty()) return List.of();
        Map<String, Ep> eps = new HashMap<>(); for (Ep e : b.episodes) eps.put(e.id, e);
        Set<String> superseded = b.edges.stream().filter(e -> e.rel.equals("Supersedes")).map(e -> e.to).collect(Collectors.toSet());
        Set<String> folded = b.edges.stream().filter(e -> e.rel.equals("ConsolidatedFrom")).map(e -> e.to).collect(Collectors.toSet());
        List<N> current = b.nodes.stream().filter(n -> steps.containsKey(n.id) && !superseded.contains(n.id) && !folded.contains(n.id) && !n.eps.isEmpty() && n.eps.stream().noneMatch(protectedEps::contains)
            && n.eps.stream().allMatch(e -> Objects.equals(eps.get(e) == null ? null : eps.get(e).project, projectId))).toList();
        java.util.function.ToLongFunction<N> latest = n -> n.eps.stream().map(eps::get).filter(Objects::nonNull).mapToLong(e -> e.created).max().orElse(Long.MAX_VALUE);
        int batch = Math.max(policyBatch, 3);
        Map<String, List<N>> groups = new LinkedHashMap<>(); for (N n : current) groups.computeIfAbsent(steps.get(n.id).frame(), k -> new ArrayList<>()).add(n);
        List<Plan> out = new ArrayList<>();
        groups.entrySet().stream().filter(en -> en.getValue().size() >= 2 && en.getValue().stream().anyMatch(n -> n.eps.contains(episodeId))).sorted(Map.Entry.comparingByKey()).forEach(en -> {
            List<N> members = en.getValue().stream().sorted(Comparator.<N, Boolean>comparing(n -> "action-fold".equals(n.meta.get("semanticSource"))).reversed().thenComparingLong(latest).thenComparing(n -> n.id)).limit(batch).toList();
            Plan p = plan(new ArrayList<>(members), members.stream().map(n -> steps.get(n.id)).toList()); if (p != null) out.add(p);
        });
        return out;
    }
    static N actionVersion(Plan p, long now) {
        List<String> ids = p.nodes.stream().map(n -> n.id).sorted().toList();
        N node = new N(); node.id = "action:" + stableHash(String.join("|", ids)); node.kind = p.nodes.get(0).kind; node.text = p.text;
        node.eps = p.nodes.stream().flatMap(n -> n.eps.stream()).distinct().toList(); node.secs = p.nodes.stream().flatMap(n -> n.secs.stream()).distinct().toList();
        node.sal = p.nodes.stream().map(n -> Math.max(0f, Math.min(1f, n.sal))).reduce(-Float.MAX_VALUE, Math::max);
        node.conf = p.nodes.stream().map(n -> n.conf).reduce(Float.MAX_VALUE, Math::min);
        node.created = now; node.meta.put("semanticSource", "action-fold"); node.meta.put("actionFrame", p.frame()); node.meta.put("slots", String.join(",", p.step.slots())); node.meta.put("folded", p.nodes.stream().map(n -> n.id).collect(Collectors.joining(",")));
        return node;
    }
    static List<E> actionVersionEdges(N version, Plan p, long now) {
        List<E> edges = new ArrayList<>();
        for (N m : p.nodes) { E e = new E(); e.id = version.id + ":condensedfrom:" + m.id; e.from = version.id; e.to = m.id; e.rel = "ConsolidatedFrom"; e.created = now; edges.add(e); }
        return edges;
    }

    // ---------------------------------------------------------------- encoding of what the fixture checks
    static String enc(Step s) {
        StringBuilder b = new StringBuilder(h(s.op)).append(' ').append(s.err ? 1 : 0).append(' ').append(h(s.gate)).append(' ').append(h(s.effect)).append(' ').append(s.args.size());
        s.args.forEach((n, v) -> b.append(' ').append(h(n)).append(' ').append(v == null ? "N" : h(v.toString())));
        return b.toString();
    }
    static String encOpt(Step s) { return s == null ? "N" : enc(s); }
    static String fullNode(N n) { return "FN " + h(n.id) + " " + n.kind + " " + h(n.text) + " " + list(n.eps) + " " + list(n.secs) + " " + n.created + " " + fbits(n.sal) + " " + fbits(n.conf) + " " + meta(n.meta); }

    // ---------------------------------------------------------------- generation
    static final String[] STRINGS = {"\"flaky test\"", "\"a\\\"b\"", "\"line\\nbreak\"", "\"\\u00e9\\u0001\"", "\"\u65e5\u672c\u8a9e\"", "\"\\/\"", "\"tab\\t\"", "\"\"", "\"\\ud83d\\ude00\"", "\"x\\\\y\"", "\"\\u007f\"", "\"\\u2028\"", "\"\\b\\f\\r\"", "\"caf\u00e9\"", "\"42\""};
    static final String[] NUMS = {"1", "1.0", "-0", "1e5", "12345678901234567890", "0.1", "-12.50", "5", "3", "1E+2"};
    static String jv(int depth) {
        switch (rnd(depth > 1 ? 6 : 10)) {
            case 0: return pick(NUMS);
            case 1: return pick(new String[]{"true", "false", "null"});
            case 2: case 3: return pick(STRINGS);
            case 4: return pick(NUMS);
            case 5: return pick(STRINGS);
            case 6: { int n = rnd(4); List<String> xs = new ArrayList<>(); for (int i = 0; i < n; i++) xs.add(jv(depth + 1)); return "[" + String.join(pick(new String[]{",", ", ", " , "}), xs) + "]"; }
            case 7: { int n = rnd(4); List<String> xs = new ArrayList<>(); for (int i = 0; i < n; i++) xs.add(pick(STRINGS) + pick(new String[]{":", " : ", ": "}) + jv(depth + 1)); return "{" + String.join(",", xs) + "}"; }
            case 8: return pick(new String[]{" 7 ", "\n[1,\t2]\r\n", "{\"a\":1,\"a\":2}", "{\"b\":1,\"a\":{\"z\":[],\"y\":{}}}", "[[],{},[[]]]"});
            default: return pick(new String[]{"abc", "+1", "1.2.3", "--", "NaN", "Infinity", "tru", "0x1F", "1_000", "\u00e9t\u00e9", "\u2028"});
        }
    }
    static final String[] WEIRD_JSON = {"", " ", "null", "true", "1", "-", "1.", ".5", "+1", "01", "1e", "abc", "NaN", "\"a\"", "'a'", "\"a", "a\"", "\"\\x\"", "\"\\u12\"", "\"\\u12G4\"", "\"\\ud83d\\ude00\"", "\"\\ud83d\"x", "\"a\nb\"", "\"a\tb\"", "\"\u0001\"", "\"\u007f\"",
        "[]", "[ ]", "[1,]", "[,1]", "[1 2]", "[1,,2]", "{}", "{ }", "{\"a\"}", "{\"a\":}", "{a:1}", "{\"a\":1,}", "{,}", "{\"a\":1 \"b\":2}", "{\"a\":1}x", "{\"a\":1} {\"b\":2}", "[1] ", " [1]", "[1]\u00a0", "\u00a0[1]", "[1]//c", "/*c*/1", "{\"a\":nul}", "{\"a\":tru e}", "[true,false,null]", "[null]", "{\"a\":null}", "\"\"", "\"\\\"\"", "1 2", "1,2", ":", ",", "{\"a\":1,\"a\":null,\"b\":2}", "{\"é\":1}", "[\"a\\u0000b\"]", "1\u0000", "tr\\ue", "[\\]", "{\"a\\\"b\":1}", "-1.5E-3", "[1.0,1,1e0]"};

    public static void main(String[] args) {
        StringBuilder out = new StringBuilder();
        // ---- JSON: the real parser and printer, case by case
        List<String> jsonCases = new ArrayList<>(Arrays.asList(WEIRD_JSON));
        for (int i = 0; i < 150; i++) jsonCases.add(jv(0));
        for (int i = 0; i < 100; i++) { String base = jv(0); if (base.isEmpty()) continue; int at = rnd(base.length()); String ins = pick(new String[]{"", "{", "}", "[", "]", ",", ":", "\"", "\\", " ", "\n", "x", "1"}); jsonCases.add(rnd(2) == 0 ? base.substring(0, at) + ins + base.substring(at) : base.substring(0, at) + base.substring(Math.min(base.length(), at + 1))); }
        List<String> okCases = new ArrayList<>();
        for (String c : jsonCases) {
            JsonElement e = pj(c);
            if (e == null) { out.append("J ").append(h(c)).append(" ERR\n"); continue; }
            String kind = e instanceof JsonNull ? "n" : e instanceof JsonPrimitive p ? (p.isString() ? "s" : "l") : e instanceof JsonArray ? "a" : "o";
            out.append("J ").append(h(c)).append(" OK ").append(h(e.toString())).append(' ').append(kind).append('\n'); okCases.add(c);
        }
        for (int i = 0; i < 300; i++) { String a = pick(okCases), b = rnd(3) == 0 ? a : pick(okCases); out.append("JE ").append(h(a)).append(' ').append(h(b)).append(' ').append(pj(a).equals(pj(b)) ? 1 : 0).append('\n'); }
        out.append("JEND\n");

        // ---- the action text: render, parse, readFolded
        String[] OPS = {"mcp:srv01/search_issues", "mcp:srv01/get_file", "cli:agent/read", "mcp:srv02/write", "mcp:s_/\u00e9"};
        String[] ANAMES = {"query", "limit", "path", "a b", "x\"y", "\u00e9", "k.v-1", "_u", "0lead", "mode", "", "q\\z"};
        List<String> texts = new ArrayList<>(), folded = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            List<String[]> as = new ArrayList<>(); int na = rnd(4); Set<String> seen = new HashSet<>();
            for (int k = 0; k < na; k++) { String n = pick(ANAMES); if (seen.add(n)) as.add(new String[]{n, jv(1)}); }
            String result = pick(new String[]{"", "ok", "line1\nline2", "ACTION x ok gate=None effect=false\nRESULT\nzzz", "RESULT\nRESULT", "trailing\n", "\n\n", " lead", "\u00e9\ud83d\ude00"});
            Rec r = new Rec(pick(OPS), as, result, rnd(3) == 0, pick(GATES), rnd(2) == 0);
            String text = renderRec(r); texts.add(text);
            out.append("RR ").append(h(r.op())).append(' ').append(r.err() ? 1 : 0).append(' ').append(r.gate()).append(' ').append(r.effect() ? 1 : 0).append(' ').append(as.size());
            for (String[] a : as) out.append(' ').append(h(a[0])).append(' ').append(h(pj(a[1]).toString()));
            out.append(' ').append(h(result)).append(' ').append(h(text)).append('\n');
        }
        String[] BAD_LINES = {"", " ", "x = 1", " x = ", " x=1", " x  = 1", " \"x = 1", " \"x\\\" = 1", " \"x\" = 1", " \"\" = 1", " \"a\\u00e9\" = [1]", " 1x = 1", " x = {", " x = nul", " x = _", " ACTION = 1", "RESULT", " RESULT = 1", "\u00a0x = 1", " x = 1 "};
        for (int i = 0; i < 160; i++) {
            String t = pick(texts);
            switch (rnd(8)) {
                case 0: t = t.replace("ACTION", "ACTIO"); break;
                case 1: t = t.replace("\nRESULT", ""); break;
                case 2: { int at = t.indexOf('\n'); if (at >= 0) t = t.substring(0, at + 1) + pick(BAD_LINES) + t.substring(at); break; }
                case 3: t = t.replaceFirst(" gate=\\w+", " gate=" + pick(new String[]{"Nope", "_", "none", "McpConsentRun"})); break;
                case 4: t = t.replaceFirst(" effect=\\w+", " effect=" + pick(new String[]{"yes", "_", "TRUE", "true"})); break;
                case 5: t = t.replace(" ok ", pick(new String[]{" okay ", "  ok ", " ok\t"})); break;
                case 6: { int at = t.indexOf('\n'); if (at >= 0) { int e = t.indexOf('\n', at + 1); if (e > 0) t = t.substring(0, e + 1) + t.substring(at + 1, e + 1) + t.substring(e + 1); } break; }
                default: break;
            }
            Parsed p = parse(t);
            out.append("P ").append(h(t)).append(' ');
            if (p == null) out.append("N\n"); else { out.append(h(p.op())).append(' ').append(p.err() ? 1 : 0).append(' ').append(p.gate()).append(' ').append(p.effect() ? 1 : 0).append(' ').append(p.args().size()); p.args().forEach((n, v) -> out.append(' ').append(h(n)).append(' ').append(h(v.toString()))); out.append(' ').append(h(p.result())).append('\n'); }
        }
        // folded texts: made by render of a fold of several steps, then damaged
        for (int i = 0; i < 80; i++) {
            List<Step> ss = new ArrayList<>(); int n = 2 + rnd(3); String op = pick(OPS); boolean err = rnd(4) == 0; List<String> names = new ArrayList<>(); for (int k = 0, m = rnd(4); k < m; k++) { String nm = pick(ANAMES); if (!names.contains(nm)) names.add(nm); }
            for (int k = 0; k < n; k++) { Step s = new Step(); s.op = op; s.err = err; s.gate = pick(GATES); s.effect = rnd(3) == 0 ? "true" : "false"; for (String nm : names) s.args.put(nm, pj(pick(new String[]{"1", "2", "\"a\"", "[1,2]", "null"}))); ss.add(s); }
            Step f = fold(ss); String t = renderStep(f); if (rnd(4) == 0) t += pick(new String[]{"\n", "  \n", "\nRESULT\nx"});
            folded.add(t);
        }
        for (int i = 0; i < 200; i++) {
            String t = rnd(5) == 0 ? pick(texts) : pick(folded);
            switch (rnd(7)) {
                case 0: t = t.replaceFirst(" gate=\\w+", " gate=" + pick(new String[]{"Nope", "_", "none", "McpConsentRun"})); break;
                case 1: t = t.replaceFirst(" effect=\\w+", " effect=" + pick(new String[]{"yes", "_", "TRUE", "true"})); break;
                case 2: { int at = t.indexOf('\n'); if (at >= 0) t = t.substring(0, at + 1) + pick(BAD_LINES) + t.substring(at); break; }
                case 3: { int at = t.indexOf('\n'); if (at >= 0) t = t.substring(0, at) + "\r" + t.substring(at); break; }
                case 4: t = t + pick(new String[]{"\n _x = 1", "\n", " ", "\n\t", "\n x = 1\n x = 2"}); break;
                default: break;
            }
            out.append("FD ").append(h(t)).append(' ').append(encOpt(readFolded(t))).append('\n');
        }
        out.append("PEND\n");

        // ---- banks of actions: stepsOf, actionFolds, the version and its register, the contrast step with real steps
        for (int caseNo = 0; caseNo < 50; caseNo++) {
            Bank b = new Bank(); int nEps = 2 + rnd(4);
            for (int i = 0; i < nEps; i++) { Ep e = new Ep(); e.id = "ep" + i; e.project = rnd(4) == 0 ? null : "p" + rnd(2); e.session = "s" + rnd(3); e.workflow = rnd(3) == 0 ? null : "w" + rnd(2); e.task = "t" + rnd(2); e.role = rnd(2) == 0 ? null : "r" + rnd(2); e.created = 1000L * (i + 1) + rnd(300); b.episodes.add(e); }
            Set<String> sections = new LinkedHashSet<>(); if (rnd(8) != 0) { sections.add("act0"); sections.add("act1"); }
            // a few frames; each argument has a small pool of values, so some are constants and some are slots
            int nScen = 1 + rnd(2); String[] sop = new String[nScen]; List<List<String>> snames = new ArrayList<>(); List<Map<String, List<String>>> pools = new ArrayList<>();
            for (int s = 0; s < nScen; s++) { sop[s] = pick(OPS); List<String> nm = new ArrayList<>(); for (int k = 0, m = rnd(4); k < m; k++) { String x = pick(ANAMES); if (!nm.contains(x)) nm.add(x); } snames.add(nm); Map<String, List<String>> pool = new HashMap<>(); for (String x : nm) { List<String> vs = new ArrayList<>(); for (int k = 0, m = 1 + rnd(3); k < m; k++) vs.add(jv(1)); pool.put(x, vs); } pools.add(pool); }
            int nA = 4 + rnd(7);
            for (int i = 0; i < nA; i++) {
                int s = rnd(nScen); List<String[]> as = new ArrayList<>(); for (String x : snames.get(s)) as.add(new String[]{x, pick(pools.get(s).get(x))});
                Rec r = new Rec(sop[s], as, pick(new String[]{"done", "boom", "x\nACTION y ok gate=None effect=false\nRESULT\nz", ""}), rnd(4) == 0, rnd(3) == 0 ? pick(GATES) : GATES.get(2), rnd(5) == 0);
                N n = new N(); n.id = "a" + i + (rnd(8) == 0 ? "\u00e9" : ""); n.kind = rnd(10) == 0 ? "Phrase" : "Context"; n.text = renderRec(r);
                n.eps.add("ep" + rnd(nEps)); if (rnd(6) == 0) { String e2 = "ep" + rnd(nEps); if (!n.eps.contains(e2)) n.eps.add(e2); }
                n.secs.add(rnd(7) == 0 ? "msg" : "act" + rnd(2)); if (rnd(10) == 0) n.secs.add("secX");
                n.created = 500L * (1 + rnd(20)); n.sal = rnd(3) == 0 ? 0.25f * rnd(5) : 0.5f; n.conf = rnd(3) == 0 ? 0.5f + 0.125f * rnd(4) : 1f;
                if (rnd(3) == 0) n.meta.put("salience", "0.5");
                b.nodes.add(n);
            }
            // folds the engine wrote earlier, and look-alikes it did not
            for (int i = 0, k = 1 + rnd(3); i < k; i++) {
                int s = rnd(nScen); List<Step> ss = new ArrayList<>(); for (int j = 0; j < 2; j++) { Step st = new Step(); st.op = sop[s]; st.err = false; st.gate = GATES.get(2); st.effect = "false"; for (String x : snames.get(s)) st.args.put(x, pj(pick(pools.get(s).get(x)))); ss.add(st); }
                Step f = fold(ss); N n = new N(); n.id = "action:f" + i; n.kind = "Context"; n.text = renderStep(f); n.eps.add("ep" + (rnd(2) == 0 ? nEps - 1 : rnd(nEps))); n.secs.add("act" + rnd(2)); n.created = 500L * (1 + rnd(20)); n.meta.put("semanticSource", rnd(8) == 0 ? "other" : "action-fold"); b.nodes.add(n);
            }
            if (rnd(2) == 0) { N n = new N(); n.id = "action:decoy"; n.kind = "Context"; n.text = b.nodes.get(0).text; n.eps.add("ep0"); n.created = 5; n.meta.put("semanticSource", "action-fold"); b.nodes.add(n); }
            if (rnd(2) == 0) { N n = new N(); n.id = "typed"; n.kind = "Context"; n.text = b.nodes.get(0).text; n.eps.add("ep1"); n.secs.add("msg"); n.created = 6; b.nodes.add(n); }
            int nEdges = rnd(4); for (int i = 0; i < nEdges; i++) { E e = new E(); e.id = "e" + i; e.from = pick(b.nodes).id; e.to = pick(b.nodes).id; if (e.from.equals(e.to)) continue; e.rel = pick(new String[]{"Supersedes", "ConsolidatedFrom", "Attests"}); e.created = i; b.edges.add(e); }
            int policyBatch = 2 + rnd(4); String project = rnd(3) == 0 ? null : "p" + rnd(2); Set<String> prot = new LinkedHashSet<>(); if (rnd(3) == 0) prot.add("ep" + rnd(nEps));
            out.append("AB ").append(nEps).append(' ').append(b.nodes.size()).append(' ').append(b.edges.size()).append(' ').append(list(sections)).append(' ').append(policyBatch).append(' ').append(opt(project)).append(' ').append(list(prot)).append('\n');
            for (Ep e : b.episodes) out.append("EP ").append(h(e.id)).append(' ').append(opt(e.project)).append(' ').append(e.created).append(' ').append(h(e.session)).append(' ').append(opt(e.workflow)).append(' ').append(opt(e.task)).append(' ').append(opt(e.role)).append('\n');
            for (N n : b.nodes) out.append("ND ").append(h(n.id)).append(' ').append(n.kind).append(' ').append(h(n.text)).append(' ').append(list(n.eps)).append(' ').append(list(n.secs)).append(' ').append(n.created).append(' ').append(fbits(n.sal)).append(' ').append(fbits(n.conf)).append(' ').append(meta(n.meta)).append('\n');
            for (E e : b.edges) out.append("ED ").append(h(e.id)).append(' ').append(h(e.from)).append(' ').append(h(e.to)).append(' ').append(e.rel).append(' ').append(fbits(e.weight)).append(' ').append(e.created).append('\n');
            Map<String, Step> steps = stepsOf(b, sections);
            out.append("STEPS ").append(steps.size()).append('\n');
            for (var en : steps.entrySet()) out.append("S ").append(h(en.getKey())).append(' ').append(enc(en.getValue())).append('\n');
            long now = 9000 + rnd(100);
            for (Ep ep : b.episodes) {
                List<Plan> plans = actionFolds(b, sections, policyBatch, ep.id, prot, project);
                out.append("CL ").append(h(ep.id)).append(' ').append(plans.size()).append('\n');
                for (Plan p : plans) {
                    N version = actionVersion(p, now);
                    out.append("CM ").append(ids(p.nodes)).append(' ').append(h(p.text)).append(' ').append(h(p.frame())).append(' ').append(enc(p.step)).append('\n');
                    out.append(fullNode(version)).append('\n');
                    List<E> ve = actionVersionEdges(version, p, now); out.append("VE ").append(ve.size()).append('\n'); for (E e : ve) out.append("E ").append(h(e.id)).append(' ').append(h(e.from)).append(' ').append(h(e.to)).append(' ').append(e.rel).append(' ').append(fbits(e.weight)).append(' ').append(e.created).append(' ').append(meta(e.meta)).append('\n');
                    Set<String> src = p.nodes.stream().map(n -> n.id).collect(Collectors.toCollection(LinkedHashSet::new));
                    Out reg = register(b, p, version, src, now); out.append("RG "); emit(out, reg);
                    // the keep-the-frame check of the size-limit step: the version text is its own frame, a cut one is not
                    String cut = p.text.contains("\n") ? p.text.substring(0, p.text.lastIndexOf('\n')) : p.text.substring(0, p.text.length() / 2);
                    Step kept = readFolded(cut);
                    out.append("KF ").append(h(cut)).append(' ').append(kept != null && kept.frame().equals(p.frame()) ? 1 : 0).append('\n');
                }
                if (b.episodes.indexOf(ep) >= 2) continue;
                Out o = mutationFor(b, ep.id, now, sections); out.append("MUT ").append(h(ep.id)).append(' ').append(now).append(' '); emit(out, o);
            }
            for (int m = 0; m < 1; m++) {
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
