// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_rewrite_fixture.txt: the Kotlin size-budget passes MemoryRewrite.kt (the S-curve, compress,
// fit, version metadata, detail spill), MemoryTimeRange.kt, MemoryValidTime.versionValidFrom, MemoryAssociationStrength.kt, memorySentences
// (MemorySectioning.kt) and MemoryConsolidator.fitCondensation + condensationEngineEdges, transcribed into Java. The regexes are the Kotlin ones verbatim, on
// java.util.regex. The retention weight of a sentence is the real one: MemoryRewrite.weigher over MemorySalienceFeatures.kt (score, terms, idf, looksStronglyTechnical),
// regexes verbatim. Deliberation prompt terms are kept to two distinct words, so the Kotlin HashSet's iteration order cannot change a sum. Run (any JDK 21):
//   java scripts/gen-jvm-memory-rewrite-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_rewrite_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes (no non-BMP text: a cut through a surrogate pair cannot be written down); lists are comma-joined, "-" is empty. SplitMix64, seed 11.
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

public class gen_jvm_memory_rewrite_fixture {
    static long state = 11;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String list(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_rewrite_fixture::h).collect(Collectors.joining(",")); }
    static int fbits(float f) { return Float.floatToRawIntBits(f); }
    static String meta(Map<String, String> m) { StringBuilder b = new StringBuilder().append(m.size()); for (var e : m.entrySet()) b.append(' ').append(h(e.getKey())).append(' ').append(h(e.getValue())); return b.toString(); }

    static class N { String id, kind = "Context", text; List<String> eps = new ArrayList<>(); float salience = .5f, confidence = 1f; long created, validFrom; Map<String, String> meta = new TreeMap<>(); }
    static class E { String id, from, to, rel; float weight = 1f; long created; Map<String, String> meta = new TreeMap<>(); }
    static class Ep { String id, project; long created; boolean delib; }
    static class Bank { List<Ep> episodes = new ArrayList<>(); List<N> nodes = new ArrayList<>(); List<E> edges = new ArrayList<>(); }

    // ---- kotlin helpers
    static boolean kws(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }
    static boolean blank(String s) { for (int i = 0; i < s.length(); i++) if (!kws(s.charAt(i))) return false; return true; }
    static String ktTrim(String s) { int a = 0, b = s.length(); while (a < b && kws(s.charAt(a))) a++; while (b > a && kws(s.charAt(b - 1))) b--; return s.substring(a, b); }
    static long fnv(String text) { long hash = -0x340d631b7bdddcdbL; for (int i = 0; i < text.length(); i++) { hash ^= (long) text.charAt(i); hash *= 0x100000001b3L; } return hash; }

    // ---- MemoryRewrite curve
    static final int LIFESPAN = 10; static final double MID = 0.6, STEEP = 1.0, FLOOR = 0.2;
    record S(int size, int original, double pass, double weight) {}
    static int floorOf(int original) { return (int) Math.ceil(FLOOR * original); }
    static int budget(int original, double pass) {
        int floorSize = floorOf(original); double m = MID * LIFESPAN;
        java.util.function.DoubleUnaryOperator sigma = x -> 1.0 / (1.0 + Math.exp(-x));
        double s0 = sigma.applyAsDouble(-m / STEEP);
        double f = Math.min(1.0, Math.max(0.0, (sigma.applyAsDouble((pass - m) / STEEP) - s0) / (1 - s0)));
        return floorSize + (int) Math.floor((original - floorSize) * (1 - f));
    }
    static Object[] state(List<S> c) {
        if (c.size() == 1) return new Object[]{c.get(0).original(), c.get(0).pass() + 1};
        double size = c.get(0).size(), pass = c.get(0).pass(), weight = c.get(0).weight();
        for (S next : c.subList(1, c.size())) { double total = weight + next.weight(); size = (weight * size + next.weight() * next.size()) / total; pass = (weight * pass + next.weight() * next.pass()) / total; weight = total; }
        return new Object[]{(int) Math.floor(size), pass + 1};
    }
    static int limit(List<S> c) {
        if (c.isEmpty()) return Integer.MAX_VALUE;
        Object[] st = state(c); int original = (Integer) st[0]; double pass = (Double) st[1];
        int fl = floorOf(original); int previous = c.stream().mapToInt(S::size).max().getAsInt();
        if (previous <= fl) return previous;
        return Math.max(fl, Math.min(budget(original, pass), previous - 1));
    }
    static double join(double a, double b) { return 1 - (1 - Math.min(1.0, Math.max(0.0, a))) * (1 - Math.min(1.0, Math.max(0.0, b))); }

    // ---- association strength
    static float strengthOf(List<Float> ws) { double complement = 1.0; boolean saw = false; for (float w : ws) { if (w <= 0f) continue; saw = true; complement *= 1.0 - (double) w; } if (!saw) return 0f; return Math.min(1f, Math.max(0f, (float) (1.0 - complement))); }
    static String family(E e) {
        String basis = e.meta.get("basis"); if (basis == null) return null;
        if (basis.startsWith("scope:")) return "scope";
        if (basis.startsWith("lexical:")) { String k = e.meta.getOrDefault("featureKind", basis.substring("lexical:".length())); switch (k) { case "NounLemma": case "NounSense": case "CodeEntity": return "lexical-noun"; case "VerbLemma": case "VerbSense": case "VerbClass": case "CodeAction": return "lexical-verb"; default: return "lexical-structure"; } }
        return null;
    }
    static float evidence(List<E> edges) {
        List<Float> independent = new ArrayList<>(); LinkedHashMap<String, E> latest = new LinkedHashMap<>(); LinkedHashMap<String, Float> strongest = new LinkedHashMap<>();
        for (E e : edges) {
            String fam = family(e);
            if (fam != null) { strongest.put(fam, Math.max(strongest.getOrDefault(fam, 0f), e.weight)); continue; }
            String explicit = e.meta.get("evidenceFamily"); if (explicit != null && explicit.isBlank()) explicit = null;
            boolean isLatest = "latest".equals(e.meta.get("evidencePolicy"));
            String f = explicit != null && isLatest ? explicit : null;
            if (f == null) { independent.add(e.weight); continue; }
            E cur = latest.get(f); if (cur == null || e.created >= cur.created) latest.put(f, e);
        }
        List<Float> all = new ArrayList<>(independent); for (E e : latest.values()) all.add(e.weight); all.addAll(strongest.values());
        return strengthOf(all);
    }

    // ---- time range
    static final Pattern STATED_DATE = Pattern.compile("\\b((?:19|20)\\d\\d)-(0[1-9]|1[0-2])-(0[1-9]|[12]\\d|3[01])\\b");
    static long daysFromCivil(int year, int month, int day) { long y = (month <= 2 ? year - 1 : year); long era = Math.floorDiv(y, 400L); long yoe = y - era * 400; int mp = (month + 9) % 12; long doy = (153L * mp + 2) / 5 + day - 1; long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy; return era * 146097 + doe - 719468; }
    static long exactTime(Bank b, N n) {
        Matcher m = STATED_DATE.matcher(n.text); if (m.find()) return daysFromCivil(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))) * 86_400_000L;
        Map<String, Ep> eps = new HashMap<>(); for (Ep e : b.episodes) eps.put(e.id, e);
        OptionalLong min = n.eps.stream().map(eps::get).filter(Objects::nonNull).mapToLong(e -> e.created).min(); return min.isPresent() ? min.getAsLong() : n.created;
    }
    static long[] rangeOf(Bank b, N n) {
        String from = n.meta.get("timeFrom"), to = n.meta.get("timeTo");
        try { if (from != null && to != null) return new long[]{Long.parseLong(from), Long.parseLong(to)}; } catch (NumberFormatException e) { /* falls through, as toLongOrNull */ }
        long x = exactTime(b, n); return new long[]{x, x};
    }

    // ---- sentences
    static final Pattern PROTECTED = Pattern.compile("https?://\\S*[\\w/=#&%-]|`[^`\\n]*`|(?:[\\w.@-]+/)+[\\w.@-]*[\\w@-]|\\bv?\\d+(?:\\.\\d+)+\\b|\\b\\d+\\.\\d+\\b|" +
        "[A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+(?:\\(\\))?|\\b[\\w-]+\\.[a-z]{1,5}\\b(?=\\s|$|[,;:)])|\\b(?:e\\.g|i\\.e|etc|vs|cf)\\.");
    static final Set<String> ABBR = Set.of("e.g", "i.e", "etc", "vs", "approx", "cf", "fig", "no", "mr", "mrs", "ms", "dr", "st", "jr", "sr", "inc", "ltd", "al", "eg", "ie", "esp", "incl", "min", "max", "sec", "ref");
    static List<String> sentences(String text) {
        boolean[] prot = new boolean[text.length()]; Matcher m = PROTECTED.matcher(text); while (m.find()) for (int k = m.start(); k < m.end(); k++) prot[k] = true;
        List<String> out = new ArrayList<>(); int start = 0, k = 0;
        while (k < text.length()) {
            char c = text.charAt(k);
            if ((c == '.' || c == '!' || c == '?') && !prot[k]) {
                int end = k + 1; while (end < text.length() && (text.charAt(end) == '.' || text.charAt(end) == '!' || text.charAt(end) == '?' || text.charAt(end) == '"' || text.charAt(end) == '\'' || text.charAt(end) == ')')) end++;
                boolean followed = end >= text.length() || kws(text.charAt(end));
                String head = text.substring(start, k); int a = head.length(); while (a > 0 && (Character.isLetter(head.charAt(a - 1)) || head.charAt(a - 1) == '.')) a--;
                String word = head.substring(a).toLowerCase(Locale.ROOT);
                String trimmed = word; while (trimmed.endsWith(".")) trimmed = trimmed.substring(0, trimmed.length() - 1);
                if (followed && !ABBR.contains(trimmed) && !(word.length() == 1 && Character.isLetter(word.charAt(0)))) { String s = ktTrim(text.substring(start, end)); if (!s.isEmpty()) out.add(s); start = end; }
                k = end; continue;
            }
            if (c == '\n' && k + 1 < text.length() && text.charAt(k + 1) == '\n') { String s = ktTrim(text.substring(start, k)); if (!s.isEmpty()) out.add(s); start = k + 1; }
            k++;
        }
        String s = ktTrim(text.substring(start)); if (!s.isEmpty()) out.add(s);
        return out;
    }

    // ---- compress
    static final Pattern DETAIL = Pattern.compile("\\d|\"[^\"]+\"|`[^`]+`|\\b[A-Za-z]+[_.][A-Za-z0-9_.]+\\b|\\b(not|never|no)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern CLAUSE = Pattern.compile("[,;:]\\s+");
    static final Pattern FUNCTION_WORDS = Pattern.compile("\\b(the|a|an|of|that|which|very|just|really)\\s+", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static boolean hasDetail(String t) { return DETAIL.matcher(t).find(); }
    static java.util.function.ToDoubleFunction<String> W = x -> 0.0;
    static double weight(String s) { return W.applyAsDouble(s); }
    static String normalize(String t) { String x = ktTrim(t.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ")); int e = x.length(); while (e > 0 && ".!?".indexOf(x.charAt(e - 1)) >= 0) e--; return x.substring(0, e); }
    static String cut(String text, int limit) {
        String terse = ktTrim(FUNCTION_WORDS.matcher(text).replaceAll("").replaceAll("\\s+", " "));
        if (terse.length() <= limit) return terse;
        String head = terse.substring(0, Math.min(limit, terse.length())); int at = head.lastIndexOf(' ');
        String before = at < 0 ? head : head.substring(0, at); return before.isEmpty() ? head : before;
    }
    static List<Integer> select(List<String> parts, int limit, String sep) {
        List<Integer> order = new ArrayList<>(); for (int i = 0; i < parts.size(); i++) order.add(i);
        order.sort((a, b) -> { int c = Double.compare(weight(parts.get(b)), weight(parts.get(a))); return c != 0 ? c : Integer.compare(a, b); });
        TreeSet<Integer> chosen = new TreeSet<>(); int length = 0;
        for (int i : order) { int extra = parts.get(i).length() + (chosen.isEmpty() ? 0 : sep.length()); if (length + extra <= limit) { chosen.add(i); length += extra; } }
        return new ArrayList<>(chosen);
    }
    record Comp(String text, List<String> dropped) {}
    static Comp compress(String text, int limit) {
        if (text.length() <= limit) return new Comp(text, List.of());
        List<String> sents = sentences(text).stream().map(gen_jvm_memory_rewrite_fixture::ktTrim).filter(x -> !x.isEmpty()).toList();
        List<Integer> kept = select(sents, limit, " ");
        if (!kept.isEmpty()) { List<String> dropped = new ArrayList<>(); for (int i = 0; i < sents.size(); i++) if (!kept.contains(i)) dropped.add(sents.get(i)); return new Comp(kept.stream().map(sents::get).collect(Collectors.joining(" ")), dropped); }
        List<Integer> order = new ArrayList<>(); for (int i = 0; i < sents.size(); i++) order.add(i);
        order.sort((a, b) -> { int c = Double.compare(weight(sents.get(b)), weight(sents.get(a))); return c != 0 ? c : Integer.compare(a, b); });
        if (order.isEmpty()) return new Comp(cut(text, limit), List.of(text));
        int bestIndex = order.get(0); String best = sents.get(bestIndex);
        List<String> clauses = new ArrayList<>(); Matcher m = CLAUSE.matcher(best); int from = 0; while (m.find()) { clauses.add(best.substring(from, m.start())); from = m.end(); } clauses.add(best.substring(from));
        clauses = clauses.stream().map(gen_jvm_memory_rewrite_fixture::ktTrim).filter(x -> !x.isEmpty()).toList();
        List<Integer> keptClauses = select(clauses, limit, "; ");
        String gist = keptClauses.isEmpty() ? cut(best, limit) : final_join(keptClauses, clauses);
        List<String> dropped = new ArrayList<>(); for (int i = 0; i < sents.size(); i++) if (i != bestIndex) dropped.add(sents.get(i));
        return new Comp(gist, dropped);
    }
    static String final_join(List<Integer> idx, List<String> parts) { return idx.stream().map(parts::get).collect(Collectors.joining("; ")); }


    static final Pattern TIMESTAMP = Pattern.compile("\\d{4}-\\d\\d-\\d\\d[T ]\\d\\d:\\d\\d(?::\\d\\d(?:[.,]\\d+)?)?(?:Z|[+-]\\d\\d:?\\d\\d)?|\\b\\d\\d:\\d\\d:\\d\\d(?:[.,]\\d+)?");
    static final Pattern QUOTED_V = Pattern.compile("\"[^\"]*\"|'[^']*'");
    static final Pattern PATHISH = Pattern.compile("(?:[\\w.@-]+/)+[\\w.@-]+");
    static final Pattern HEX = Pattern.compile("\\b(?:0x)?[0-9a-fA-F]{6,}\\b|\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");
    static final Pattern NUMBER_V = Pattern.compile("\\d+(?:\\.\\d+)?");
    static final Pattern TOOL_NOISE = Pattern.compile("^\\s*> Task :\\S+ (?:UP-TO-DATE|NO-SOURCE|SKIPPED|FROM-CACHE)\\s*$|^\\s*(?:Downloading|Download|Downloaded|Resolving|Fetching|Progress)\\b.*\\d+\\s*%|" + "^\\s*\\[[=#>\\-. ]{5,}\\]|^\\s*\\d+%\\s*[|\\[]", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static String lineTemplate(String line) { String t = ktTrim(line); t = TIMESTAMP.matcher(t).replaceAll("<t>"); t = QUOTED_V.matcher(t).replaceAll("<q>"); t = PATHISH.matcher(t).replaceAll("<p>"); t = HEX.matcher(t).replaceAll("<h>"); return NUMBER_V.matcher(t).replaceAll("<n>"); }
    static Object[] collapse(String text) {
        String[] lines = text.split("\r\n|\n|\r", -1); if (lines.length < 4) return new Object[]{text, 0};
        String[] templates = new String[lines.length]; Map<String, Integer> counts = new HashMap<>(), last = new HashMap<>();
        for (int i = 0; i < lines.length; i++) { templates[i] = lineTemplate(lines[i]); counts.merge(templates[i], 1, Integer::sum); last.put(templates[i], i); }
        Set<String> seen = new HashSet<>(); int dropped = 0; List<String> kept = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) { String t = templates[i]; boolean repeats = counts.getOrDefault(t, 0) >= 3 && !blank(t); boolean keep = !repeats || seen.add(t) || last.get(t) == i; if (!keep) dropped++; if (keep || blank(lines[i])) kept.add(lines[i]); }
        return dropped == 0 ? new Object[]{text, 0} : new Object[]{String.join("\n", kept), dropped};
    }
    static boolean toolNoise(String text) { List<String> ls = Arrays.stream(text.split("\r\n|\n|\r", -1)).filter(l -> !blank(l)).toList(); return !ls.isEmpty() && ls.stream().allMatch(l -> TOOL_NOISE.matcher(l).find()); }
    static TreeSet<String> shingles(String text) {
        String normalized = ktTrim(text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ")); TreeSet<String> out = new TreeSet<>();
        long spaces = normalized.chars().filter(c -> c == ' ').count();
        if (technical(text) || spaces < 6) { for (int i = 0; i <= normalized.length() - 5; i++) out.add(normalized.substring(i, i + 5)); }
        else { String[] words = normalized.split(" ", -1); for (int i = 0; i <= words.length - 3; i++) out.add(String.join(" ", Arrays.asList(words).subList(i, i + 3))); }
        return out;
    }
    static double jaccard(Set<String> l, Set<String> r) { if (l.isEmpty() || r.isEmpty()) return 0.0; Set<String> small = l.size() <= r.size() ? l : r, large = small == l ? r : l; long shared = small.stream().filter(large::contains).count(); return (double) shared / (l.size() + r.size() - shared); }
    static final String[] LOGLINES = {"> Task :app:compileKotlin UP-TO-DATE", "> Task :app:test FROM-CACHE", "Downloading kotlin-stdlib.jar 45%", "Resolving dependencies 100 %", "[=====>    ]", " 45% [###   ]", "2026-03-02T10:11:12Z INFO started worker 3", "2026-03-02 10:11:13,456 WARN slow", "12:34:56.789 tick",
        "src/main/kotlin/Foo.kt:12 error: bad thing", "id 123e4567-e89b-12d3-a456-426614174000 done", "hash deadbeef and 0xCAFEBABE12 here", "value 'quoted' and \"double\" 3.14 items", "plain words here", "  ", "", "Error: it failed\tbadly", "TODO next step is to call fooBar() with snake_case_id", "GET /api/v1/items 200", "Because we decided to use the cache, always."};
    static String logText() { StringBuilder b = new StringBuilder(); int n = 1 + rnd(9); String sep = pick(new String[]{"\n", "\n", "\r\n", "\r"}); for (int i = 0; i < n; i++) { if (i > 0) b.append(sep); String l = pick(LOGLINES); int rep = rnd(4) == 0 ? 1 + rnd(4) : 1; for (int k = 0; k < rep; k++) { if (k > 0) b.append(sep); b.append(l.replace("3", String.valueOf(rnd(10)))); } } return b.toString(); }

    // ---- bank reads
    static List<S> states(Bank b, List<String> ids) {
        Map<String, N> byId = new HashMap<>(); for (N n : b.nodes) byId.put(n.id, n);
        List<N> contributors = new ArrayList<>(); Set<String> seen = new HashSet<>(); for (String id : ids) if (seen.add(id) && byId.get(id) != null) contributors.add(byId.get(id));
        contributors.sort(Comparator.<N>comparingLong(n -> n.created).thenComparing(n -> n.id));
        List<E> ev = b.edges.stream().filter(e -> e.rel.equals("SimilarTo") || e.rel.equals("AssociatedWith")).toList();
        List<S> out = new ArrayList<>();
        for (N n : contributors) {
            double strength = evidence(ev.stream().filter(e -> e.from.equals(n.id) || e.to.equals(n.id)).toList());
            double w = Math.max(n.confidence * join(n.salience, strength), 1e-3);
            int size = n.text.length(); int original = size; double pass = 0.0;
            try { if (n.meta.get("originalSize") != null) original = Integer.parseInt(n.meta.get("originalSize")); } catch (NumberFormatException e) { original = size; }
            try { if (n.meta.get("rewritePass") != null) pass = Double.parseDouble(n.meta.get("rewritePass")); } catch (NumberFormatException e) { pass = 0.0; }
            out.add(new S(size, original, pass, w));
        }
        return out;
    }
    static boolean exactRepeat(Bank b, String text, List<String> ids) { Set<String> s = new HashSet<>(ids); List<String> texts = b.nodes.stream().filter(n -> s.contains(n.id)).map(n -> normalize(n.text)).toList(); return !texts.isEmpty() && texts.stream().allMatch(t -> t.equals(normalize(text))); }

    // ---- MemorySalienceFeatures + MemoryRewrite.weigher
    static final Pattern SPECIFIC = Pattern.compile("https?://\\S+|(?:[\\w.-]+/)+[\\w.-]+|\\b[a-z]+[A-Z]\\w*\\b|\\b\\w+_\\w+\\b|`[^`]+`|\\b\\d+(?:\\.\\d+)*\\b");
    static final Pattern DECISION = Pattern.compile("\\b(decid\\w*|chose|choose|prefer\\w*|must|never|always|should|instead|because|agreed|requirement|will use|going with)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern ERROR = Pattern.compile("\\b(error|exception|fail\\w*|crash\\w*|bug|FAIL)\\b|error:", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern ACTION_ITEM = Pattern.compile("\\b(TODO|FIXME|next step|follow[- ]up|need(?:s)? to|remaining|blocked on)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern TERM = Pattern.compile("[a-z][a-z0-9_]+");
    static final Pattern TECH_PATH = Pattern.compile("(?:^|\\s)([A-Za-z0-9_.-]+/)+(?:[A-Za-z0-9_.-]+)");
    static final Pattern TECH_ID = Pattern.compile("\\b(?:[a-z]+[A-Z][A-Za-z0-9]*|[A-Za-z][A-Za-z0-9]*_[A-Za-z0-9_]+)\\b");
    static final Pattern TECH_CMD = Pattern.compile("\\b(?:git|gradle|gradlew|mvn|npm|pnpm|yarn|cargo|pytest|GET|POST|PUT|PATCH|DELETE)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Set<String> STOP = Set.of("the", "and", "for", "with", "that", "this", "from", "was", "were", "are", "but", "not", "you", "have", "has", "had", "will", "would", "can", "could", "should", "its", "into", "than", "then", "there", "their", "they", "them", "which", "what", "when", "where", "who", "how", "all", "any", "also", "just", "only", "very", "about", "after", "before", "because", "been", "being", "our", "your", "please", "make", "let", "use");
    static boolean technical(String t) { String l = t.toLowerCase(Locale.ROOT); return t.indexOf('`') >= 0 || t.indexOf('(') >= 0 || t.indexOf('{') >= 0 || t.contains("::") || l.contains("http://") || l.contains("https://") || TECH_PATH.matcher(t).find() || TECH_ID.matcher(t).find() || TECH_CMD.matcher(t).find(); }
    static List<String> terms(String t) { List<String> out = new ArrayList<>(); Matcher m = TERM.matcher(t.toLowerCase(Locale.ROOT)); while (m.find()) { String v = m.group(); if (v.length() > 2 && !STOP.contains(v)) out.add(v); } return out; }
    static Map<String, Double> idf(List<String> texts) {
        Map<String, Integer> df = new HashMap<>(); for (String t : texts) for (String term : new HashSet<>(terms(t))) df.merge(term, 1, Integer::sum);
        double n = texts.size(); Map<String, Double> out = new HashMap<>(); for (var e : df.entrySet()) out.put(e.getKey(), Math.max(0.0, Math.log((n - e.getValue() + 0.5) / (e.getValue() + 0.5) + 1.0))); return out;
    }
    static float relevance(String text, Set<String> prompt, Map<String, Double> idf) {
        if (prompt.isEmpty()) return 0f; Set<String> mine = new HashSet<>(terms(text)); double total = 0; for (String p : prompt) total += idf.getOrDefault(p, 1.0); if (total == 0.0) return 0f;
        double hit = 0; for (String p : prompt) if (mine.contains(p)) hit += idf.getOrDefault(p, 1.0); return (float) (hit / total);
    }
    static float specificity(String text) { if (text.isEmpty()) return 0f; int count = 0; Matcher m = SPECIFIC.matcher(text); while (m.find()) count++; return Math.min(1f, count * 100f / text.length() / 3f); }
    static float salienceScore(String text, Set<String> prompt, Map<String, Double> idf, int duplicates, float position) { return salienceScore(text, null, prompt, idf, duplicates, position); }
    static float salienceScore(String text, String kind, Set<String> prompt, Map<String, Double> idf, int duplicates, float position) {
        List<Float> parts = new ArrayList<>(); parts.add(kind == null ? 0.5f : kind.equals("AgentNote") ? 0.8f : kind.equals("UserPrompt") || kind.equals("Objective") ? 0.75f : kind.equals("Failure") ? 0.7f : kind.equals("Plan") ? 0.6f : 0.5f);
        if (technical(text)) parts.add(0.1f); if (DECISION.matcher(text).find()) parts.add(0.15f); if (ERROR.matcher(text).find()) parts.add(0.1f); if (ACTION_ITEM.matcher(text).find()) parts.add(0.08f);
        float rel = relevance(text, prompt, idf); if (rel > 0f) parts.add(0.15f * rel);
        float spec = specificity(text); if (spec > 0f) parts.add(0.05f * spec);
        if (duplicates > 0) parts.add(0.05f * Math.min(1f, duplicates / 2f));
        if (position > 0f) parts.add(0.05f * Math.min(1f, Math.max(0f, position)));
        double sum = 0; for (float p : parts) sum += (double) p; float total = Math.min(1f, Math.max(0f, (float) sum));
        return Math.round(total * 100) / 100f;
    }
    static java.util.function.ToDoubleFunction<String> weigher(Bank b, List<String> predecessors) {
        Map<String, N> byId = new HashMap<>(); for (N n : b.nodes) byId.put(n.id, n);
        List<N> preds = predecessors.stream().map(byId::get).filter(Objects::nonNull).toList();
        Set<String> inPreds = new HashSet<>(predecessors);
        LinkedHashSet<String> prompt = new LinkedHashSet<>(); for (E e : b.edges) if (e.rel.equals("Deliberates") && inPreds.contains(e.to)) { N from = byId.get(e.from); if (from != null) prompt.addAll(terms(from.text)); }
        List<List<String>> predSentences = preds.stream().map(n -> sentences(n.text).stream().map(gen_jvm_memory_rewrite_fixture::normalize).toList()).toList();
        Map<String, Double> idf = idf(predSentences.stream().flatMap(List::stream).toList());
        return sentence -> {
            String norm = normalize(sentence);
            List<List<String>> holders = predSentences.stream().filter(l -> l.contains(norm)).toList();
            float position = holders.isEmpty() ? 1f : (holders.get(0).size() > 1 ? (float) holders.get(0).indexOf(norm) / (holders.get(0).size() - 1) : 0f);
            double sal = (double) salienceScore(sentence, prompt, idf, Math.max(0, holders.size() - 1), position);
            return hasDetail(sentence) ? sal + 0.1 : sal;
        };
    }
    static Comp fit(Bank b, String text, List<String> preds) { W = weigher(b, preds); if (exactRepeat(b, text, preds)) return new Comp(text, List.of()); return compress(text, limit(states(b, preds))); }
    static Long versionValidFrom(Bank b, List<String> srcs) { Set<String> s = new HashSet<>(srcs); OptionalLong m = b.nodes.stream().filter(n -> s.contains(n.id)).mapToLong(n -> n.validFrom).max(); return m.isPresent() ? m.getAsLong() : null; }
    static Map<String, String> versionMetadata(Bank b, List<String> preds) {
        List<S> st = states(b, preds); Map<String, String> out = new TreeMap<>(); if (st.isEmpty()) return out;
        Object[] s = state(st); out.put("originalSize", s[0].toString()); out.put("rewritePass", s[1].toString());
        Set<String> ids = new HashSet<>(preds); List<long[]> ranges = b.nodes.stream().filter(n -> ids.contains(n.id)).map(n -> rangeOf(b, n)).toList();
        if (!ranges.isEmpty()) { out.put("timeFrom", Long.toString(ranges.stream().mapToLong(r -> r[0]).min().getAsLong())); out.put("timeTo", Long.toString(ranges.stream().mapToLong(r -> r[1]).max().getAsLong())); }
        Set<String> delib = b.episodes.stream().filter(e -> e.delib).map(e -> e.id).collect(Collectors.toSet());
        out.put("occurrences", Integer.toString(b.nodes.stream().filter(n -> ids.contains(n.id)).flatMap(n -> n.eps.stream()).filter(e -> !delib.contains(e)).collect(Collectors.toSet()).size()));
        return out;
    }
    static List<E> engineEdges(Bank b, List<String> sources, N gen) {
        Set<String> src = new HashSet<>(sources); long validUntil = Optional.ofNullable(versionValidFrom(b, sources)).orElse(gen.validFrom);
        Set<String> existing = b.edges.stream().map(e -> e.id).collect(Collectors.toSet()); LinkedHashMap<String, E> inherited = new LinkedHashMap<>();
        for (E e : b.edges) {
            if (e.rel.equals("Diverges")) {
                String partner; if (src.contains(e.from) && !src.contains(e.to)) partner = e.to; else if (src.contains(e.to) && !src.contains(e.from)) partner = e.from; else continue;
                String from = gen.id.compareTo(partner) <= 0 ? gen.id : partner, to = gen.id.compareTo(partner) <= 0 ? partner : gen.id; String id = "diverges:" + from + "|" + to;
                if (!existing.contains(id)) { E c = new E(); c.id = id; c.from = from; c.to = to; c.rel = e.rel; c.weight = e.weight; c.created = gen.created; c.meta = new TreeMap<>(e.meta); c.meta.put("inheritedFrom", e.id); inherited.put(id, c); }
            } else if (e.rel.equals("Attests") && src.contains(e.from)) {
                String id = "attests:" + gen.id + "|" + e.to;
                if (!existing.contains(id)) { E c = new E(); c.id = id; c.from = gen.id; c.to = e.to; c.rel = e.rel; c.weight = e.weight; c.created = gen.created; c.meta = new TreeMap<>(e.meta); c.meta.put("recordedAt", Long.toString(gen.created)); c.meta.put("sourceEpisodeIds", String.join(",", gen.eps)); c.meta.put("inheritedFrom", e.from); inherited.put(id, c); }
            }
        }
        List<E> out = new ArrayList<>(inherited.values());
        for (String id : sources) { E s = new E(); s.id = gen.id + ":supersedes:" + id; s.from = gen.id; s.to = id; s.rel = "Supersedes"; s.created = gen.created; s.meta.put("basis", "condensation"); s.meta.put("validUntil", Long.toString(validUntil)); out.add(s); }
        return out;
    }

    // ---- generation
    static final String[] PIECES = {"The cache is Redis.", "We use Postgres for the database.", "See https://example.com/a/b for details.", "Version 1.2.3 shipped on 2026-03-02.", "It is e.g. fine, i.e. working, etc.", "Port 8080 is not exposed.",
        "Dr. Smith said no.", "Use `snake_case_id` and foo.bar() here.", "The retry limit is \"3\"; the timeout is 30 seconds, and it never changes.", "A very long clause, that goes on and on: of the many things which just keep going and going really far.",
        "Deploy target is staging!", "Is it done?", "Paths like src/main/Foo.kt matter.", "We saw 3.5 percent growth.", "Caf\u00e9 \u65e5\u672c\u8a9e is fine.", "x", "OK.", "Compare cf. the spec, fig. 3 and approx. 5 items vs. the rest.", "Mr. Jones met Mrs. Lee.", "Release v2.0 is out.", "Call a.b.c() now.", "Totally done.\"", "He said (really.) Then left.", "File notes.txt is here, see it.", "An A. B. initial.", "End?! Yes...", "The the a an of that which very just really words here to cut."};
    static String text(int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) { if (i > 0) b.append(pick(new String[]{" ", " ", "  ", "\n\n", "\n"})); b.append(pick(PIECES)); } return b.toString(); }
    static final String[] FAMILIES = {null, null, "scope:session", "scope:run", "lexical:NounLemma", "lexical:VerbSense", "lexical:Odd"};

    public static void main(String[] args) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 120; i++) { String t = text(1 + rnd(7)); List<String> s = sentences(t); out.append("SEN ").append(h(t)).append(' ').append(list(s)).append('\n'); }
        for (int i = 0; i < 300; i++) {
            double v = rnd(8) == 0 ? (rnd(2) == 0 ? 1e-4 * (1 + rnd(9)) : 1e7 * (1 + rnd(5)) + rnd(100)) : rnd(30) + (rnd(3) == 0 ? 0 : rnd(1000) / 997.0);
            out.append("DBL ").append(Double.doubleToRawLongBits(v)).append(' ').append(Double.toString(v)).append('\n');
        }
        for (int i = 0; i < 400; i++) { int original = rnd(3000); double pass = rnd(3) == 0 ? rnd(14) : rnd(14000) / 1000.0; out.append("CUR ").append(original).append(' ').append(Double.doubleToRawLongBits(pass)).append(' ').append(budget(original, pass)).append('\n'); }
        for (int i = 0; i < 160; i++) {
            String t = rnd(2) == 0 ? logText() : text(1 + rnd(3)); String kind = pick(new String[]{null, "AgentNote", "UserPrompt", "Objective", "Failure", "Plan", "Message"});
            LinkedHashSet<String> prompt = new LinkedHashSet<>(); if (rnd(3) == 0) prompt.addAll(terms(pick(new String[]{"cache redis", "port", "database", "retry timeout"}))); Map<String, Double> idf = idf(List.of(t));
            int dup = rnd(4); float pos = pick(new Float[]{0f, 0.25f, 0.5f, 1f, 0.9f});
            out.append("SAL ").append(h(t)).append(' ').append(kind == null ? "N" : kind).append(' ').append(list(prompt)).append(' ').append(dup).append(' ').append(fbits(pos)).append(' ').append(fbits(salienceScore(t, kind, prompt, idf, dup, pos))).append(' ').append(technical(t) ? 1 : 0).append('\n');
            Object[] c = collapse(t); out.append("COL ").append(h(t)).append(' ').append(h((String) c[0])).append(' ').append(c[1]).append(' ').append(toolNoise(t) ? 1 : 0).append(' ').append(list(Arrays.stream(t.split("\r\n|\n|\r", -1)).map(gen_jvm_memory_rewrite_fixture::lineTemplate).toList())).append('\n');
            String u = rnd(2) == 0 ? t : text(1 + rnd(3)); out.append("SHG ").append(h(t)).append(' ').append(h(u)).append(' ').append(list(shingles(t))).append(' ').append(Double.doubleToRawLongBits(jaccard(shingles(t), shingles(u)))).append(' ').append(list(terms(t))).append('\n');
        }
        for (int caseNo = 0; caseNo < 100; caseNo++) {
            Bank b = new Bank(); int nEps = 2 + rnd(4);
            for (int i = 0; i < nEps; i++) { Ep e = new Ep(); e.id = "ep" + i; e.project = "p1"; e.created = 1000L * (i + 1) + rnd(500); e.delib = rnd(8) == 0; b.episodes.add(e); }
            int nNodes = 2 + rnd(5);
            for (int i = 0; i < nNodes; i++) {
                N n = new N(); n.id = "n" + i; n.text = text(1 + rnd(4)); n.created = 100L * (1 + rnd(20)); n.validFrom = rnd(3) == 0 ? n.created + rnd(500) : n.created; n.salience = rnd(5) / 4f; n.confidence = 1f - rnd(4) * .25f;
                int ne = 1 + rnd(2); for (int k = 0; k < ne; k++) { String e = "ep" + rnd(nEps); if (!n.eps.contains(e)) n.eps.add(e); }
                if (rnd(3) == 0) { n.meta.put("originalSize", Integer.toString(n.text.length() + rnd(400))); n.meta.put("rewritePass", rnd(2) == 0 ? Integer.toString(rnd(10)) + ".0" : Double.toString(rnd(9000) / 1000.0)); }
                if (rnd(12) == 0) { n.meta.put("timeFrom", Long.toString(rnd(5000))); n.meta.put("timeTo", Long.toString(5000 + rnd(5000))); }
                if (rnd(15) == 0) n.meta.put("originalSize", "x");
                b.nodes.add(n);
            }
            if (rnd(4) == 0) { N d = new N(); d.id = "d0"; d.text = pick(new String[]{"database", "cache redis", "retry", "port", "deploy staging", "ok"}); d.created = 50; d.validFrom = 50; d.eps.add("ep0"); b.nodes.add(d); E de = new E(); de.id = "dl0"; de.from = "d0"; de.to = "n" + rnd(nNodes); de.rel = "Deliberates"; de.created = 1; b.edges.add(de); if (rnd(2) == 0) { E d2 = new E(); d2.id = "dl1"; d2.from = "d0"; d2.to = "n" + rnd(nNodes); d2.rel = "Deliberates"; d2.created = 2; b.edges.add(d2); } }
            int nEdges = rnd(nNodes * 3);
            for (int i = 0; i < nEdges; i++) {
                N a = b.nodes.get(rnd(nNodes)), c = b.nodes.get(rnd(nNodes)); if (a == c) continue;
                E e = new E(); e.id = "e" + i; e.from = a.id; e.to = c.id; e.rel = pick(new String[]{"SimilarTo", "AssociatedWith", "SimilarTo", "Diverges", "Attests"}); e.weight = pick(new float[]{0.2f, 0.5f, 0.8f, 0.0f, 1.0f, 0.33f}.length == 0 ? new Float[]{} : new Float[]{0.2f, 0.5f, 0.8f, 0.0f, 1.0f, 0.33f}); e.created = rnd(100);
                String fam = pick(FAMILIES); if (fam != null) e.meta.put("basis", fam);
                if (rnd(5) == 0) { e.meta.put("evidenceFamily", pick(new String[]{"f1", "f2", " "})); if (rnd(3) != 0) e.meta.put("evidencePolicy", "latest"); }
                if (e.rel.equals("Attests")) { e.meta.put("subject", "s"); }
                b.edges.add(e);
            }
            List<String> sources = new ArrayList<>(); for (N n : b.nodes) if (rnd(3) != 0 || sources.isEmpty()) sources.add(n.id);
            if (rnd(10) == 0) sources.add("missing");
            Collections.shuffle(sources, new Random(next()));
            String gen = rnd(4) == 0 ? b.nodes.get(0).text : b.nodes.stream().filter(n -> sources.contains(n.id)).map(n -> n.text).collect(Collectors.joining(" ")) + (rnd(2) == 0 ? " " + text(1 + rnd(3)) : "");
            if (gen.isBlank()) gen = "Filler text.";
            out.append("RWB ").append(nEps).append(' ').append(b.nodes.size()).append(' ').append(b.edges.size()).append('\n');
            for (Ep e : b.episodes) out.append("EP ").append(h(e.id)).append(' ').append(h(e.project)).append(' ').append(e.created).append(' ').append(e.delib ? 1 : 0).append('\n');
            for (N n : b.nodes) out.append("ND ").append(h(n.id)).append(' ').append(h(n.text)).append(' ').append(list(n.eps)).append(' ').append(n.created).append(' ').append(n.validFrom).append(' ').append(fbits(n.salience)).append(' ').append(fbits(n.confidence)).append(' ').append(meta(n.meta)).append('\n');
            for (E e : b.edges) out.append("ED ").append(h(e.id)).append(' ').append(h(e.from)).append(' ').append(h(e.to)).append(' ').append(e.rel).append(' ').append(fbits(e.weight)).append(' ').append(e.created).append(' ').append(meta(e.meta)).append('\n');
            out.append("RWC ").append(list(sources)).append(' ').append(h(gen)).append('\n');
            List<S> st = states(b, sources); out.append("LIM ").append(st.isEmpty() ? "-" : limit(st) + "").append('\n');
            Comp c = fit(b, gen, sources); out.append("COMP ").append(h(c.text())).append(' ').append(list(c.dropped())).append('\n');
            // fitCondensation
            N g = new N(); g.id = "bridge:" + Long.toUnsignedString(fnv(String.join("|", sources)), 16); g.text = gen; g.eps = new ArrayList<>(List.of("ep0")); g.created = 777; g.validFrom = 777; g.meta.put("semanticSource", "bridge-fold");
            Map<String, String> vm = versionMetadata(b, sources); Map<String, String> meta = new TreeMap<>(g.meta); meta.putAll(vm);
            Long vf = versionValidFrom(b, sources); long validFrom = vf != null ? vf : g.validFrom;
            out.append("VER ").append(h(c.text())).append(' ').append(meta(meta)).append(' ').append(validFrom);
            if (!c.dropped().isEmpty()) out.append(" SPILL ").append(h("detail:" + g.id)).append(' ').append(h(String.join(" ", c.dropped())));
            out.append('\n');
            List<E> edges = engineEdges(b, sources, g);
            out.append("EDGES ").append(edges.size()).append('\n');
            for (E e : edges) out.append("EE ").append(h(e.id)).append(' ').append(h(e.from)).append(' ').append(h(e.to)).append(' ').append(e.rel).append(' ').append(fbits(e.weight)).append(' ').append(e.created).append(' ').append(meta(e.meta)).append('\n');
            out.append("END\n");
        }
        System.out.print(out);
    }
}
