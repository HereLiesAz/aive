// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_section_fixture.txt: the Kotlin text-analysis half of the memory clerks, transcribed into Java:
// MemorySectioning.kt (typedBlocks, sectionBlocks, TextTiling, the recursive split, memorySentences), the Sectioner and Salience clerks of
// ProgrammaticMemoryClerks.kt over MemorySalienceFeatures.kt, MemoryMinHash and MemorySimilarity (MemorySynthesis.kt), and MemoryTechnicalLexicon.kt, which is
// READ FROM THE KOTLIN SOURCE (so the Rust tables are checked against the file, not against a second copy). Every regex is the Kotlin one verbatim, on
// java.util.regex (what Kotlin/JVM uses). The language resources are the state Kotlin is in before they load: no WordNet (the salience clerk's dictionary
// check also runs against a fixed stand-in lexicon, so that branch is covered too). Run from the repository root (any JDK 21):
//   java scripts/gen-jvm-memory-section-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_section_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes (no non-BMP text); lists are comma-joined, "-" is empty. SplitMix64, seed 13.
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

public class gen_jvm_memory_section_fixture {
    static long state = 13;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String list(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_section_fixture::h).collect(Collectors.joining(",")); }
    static String meta(Map<String, String> m) { StringBuilder b = new StringBuilder().append(m.size()); for (var e : new TreeMap<>(m).entrySet()) b.append(' ').append(h(e.getKey())).append(' ').append(h(e.getValue())); return b.toString(); }
    static int fbits(float f) { return Float.floatToRawIntBits(f); }

    // ---- Kotlin text helpers
    static boolean kws(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }
    static boolean blank(String s) { for (int i = 0; i < s.length(); i++) if (!kws(s.charAt(i))) return false; return true; }
    static String ktTrim(String s) { int a = 0, b = s.length(); while (a < b && kws(s.charAt(a))) a++; while (b > a && kws(s.charAt(b - 1))) b--; return s.substring(a, b); }
    static String trimEnd(String s) { int b = s.length(); while (b > 0 && kws(s.charAt(b - 1))) b--; return s.substring(0, b); }
    // Kotlin String.lines(): \r\n, \n or \r
    static List<String> lines(String s) { return new ArrayList<>(Arrays.asList(s.split("\r\n|\n|\r", -1))); }

    // ================================================================ MemoryTechnicalLexicon, from the Kotlin source
    record Term(String canonical, List<String> synonyms, List<String> broader) {}
    static final Map<String, Term> NOUNS = new HashMap<>(), VERBS = new HashMap<>();
    static List<String> splitCsv(String v) { List<String> out = new ArrayList<>(); for (String p : v.split(",")) { String t = p.trim(); if (!t.isEmpty()) out.add(t); } return out; }
    static void register(Map<String, Term> map, Term t) { map.putIfAbsent(t.canonical, t); for (String s : t.synonyms) map.putIfAbsent(s, t); }
    static final Map<String, String> ACRONYMS = new TreeMap<>(), EXTENSIONS = new TreeMap<>();
    static final TreeSet<String> PHRASAL = new TreeSet<>();
    static String lexSource;
    static String between(String from, String to) { int a = lexSource.indexOf(from); int b = lexSource.indexOf(to, a); return lexSource.substring(a, b); }
    static void loadLexicon() throws Exception {
        lexSource = Files.readString(Path.of("shared/src/commonMain/kotlin/com/hereliesaz/geministrator/memory/MemoryTechnicalLexicon.kt"));
        Pattern pair = Pattern.compile("\"([^\"]*)\" to \"([^\"]*)\"");
        Matcher m = pair.matcher(between("val acronyms", "/** File extension")); while (m.find()) ACRONYMS.put(m.group(1), m.group(2));
        m = pair.matcher(between("val extensions", "/** Phrasal verbs")); while (m.find()) EXTENSIONS.put(m.group(1), m.group(2));
        m = Pattern.compile("\"([^\"]*)\"").matcher(between("val phrasalVerbs", "init {")); while (m.find()) PHRASAL.add(m.group(1));
        String init = lexSource.substring(lexSource.indexOf("    init {"));
        Pattern call = Pattern.compile("^\\s+(noun|verb)\\((.*)\\)\\s*$", Pattern.MULTILINE), arg = Pattern.compile("(?:(\\w+) = )?\"([^\"]*)\"");
        m = call.matcher(init);
        while (m.find()) {
            Matcher a = arg.matcher(m.group(2)); List<String> pos = new ArrayList<>(); String broader = "";
            while (a.find()) { if ("broader".equals(a.group(1))) broader = a.group(2); else pos.add(a.group(2)); }
            String syn = pos.size() > 1 ? pos.get(1) : ""; if (pos.size() > 2) broader = pos.get(2);
            Term t = new Term(pos.get(0), splitCsv(syn), splitCsv(broader));
            register(m.group(1).equals("noun") ? NOUNS : VERBS, t);
        }
    }

    // ================================================================ MemorySectioning
    static final Pattern FENCE_OPEN = Pattern.compile("^(```+|~~~+).*");
    static final Pattern HEADING = Pattern.compile("^\\s{0,3}#{1,6}\\s+\\S");
    static final Pattern TRACE_HEADER = Pattern.compile("^\\s*(?:Exception in thread .*|[\\w.$]*(?:Exception|Error)(?::.*)?|Traceback \\(most recent call last\\):)\\s*$");
    static final Pattern TRACE_LINE = Pattern.compile("^\\s+at\\s+\\S+|^\\s*File \".*\", line \\d+|^\\s*Caused by:|^\\s*\\.\\.\\. \\d+ more");
    static final Pattern DIFF_START = Pattern.compile("^diff --git |^@@ -\\d+(?:,\\d+)? \\+\\d+|^--- a/|^\\+\\+\\+ b/");
    static final Pattern DIFF_HUNK = Pattern.compile("^@@ -\\d+");
    static final Pattern DIFF_LINE = Pattern.compile("^[+\\- ]|^@@ |^index [0-9a-f]|^\\\\ No newline");
    static final Pattern LOG_LINE = Pattern.compile("^\\s*\\[?\\d{4}-\\d\\d-\\d\\d[T ]\\d\\d:\\d\\d|^\\s*\\[?(?:TRACE|DEBUG|INFO|WARN|WARNING|ERROR|FATAL|E|W|I|D)\\]?[\\s/:]|^\\s*\\d\\d:\\d\\d:\\d\\d|^> Task :");
    static final Pattern TABLE_LINE = Pattern.compile("^\\s*\\|.*\\|\\s*$");
    static final Pattern QUOTE_LINE = Pattern.compile("^\\s*>");
    static final Pattern LIST_LINE = Pattern.compile("^\\s*(?:[-*+]|\\d+[.)])\\s+\\S");
    static final Pattern TILING_WORD = Pattern.compile("[a-z][a-z0-9_]+");
    static final Pattern PROTECTED = Pattern.compile("https?://\\S*[\\w/=#&%-]|`[^`\\n]*`|(?:[\\w.@-]+/)+[\\w.@-]*[\\w@-]|\\bv?\\d+(?:\\.\\d+)+\\b|\\b\\d+\\.\\d+\\b|" +
        "[A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+(?:\\(\\))?|\\b[\\w-]+\\.[a-z]{1,5}\\b(?=\\s|$|[,;:)])|\\b(?:e\\.g|i\\.e|etc|vs|cf)\\.");
    static final Set<String> ABBR = Set.of("e.g", "i.e", "etc", "vs", "approx", "cf", "fig", "no", "mr", "mrs", "ms", "dr", "st", "jr", "sr", "inc", "ltd", "al", "eg", "ie", "esp", "incl", "min", "max", "sec", "ref");
    static final Set<String> TILING_STOP = Set.of("the", "and", "for", "with", "that", "this", "from", "was", "were", "are", "but", "not", "you", "have", "has", "had", "will",
        "would", "can", "could", "should", "its", "into", "than", "then", "there", "their", "they", "them", "which", "what", "when",
        "where", "who", "how", "all", "any", "also", "just", "only", "very", "about", "after", "before", "because", "been", "being");
    enum BT { Heading, Fence, StackTrace, Diff, Log, ListItems, Table, Quote, Paragraph }
    record Block(BT type, String text) {}
    static boolean find(Pattern p, String s) { return p.matcher(s).find(); }
    static boolean full(Pattern p, String s) { return p.matcher(s).matches(); }
    interface Pred { boolean test(String s); }
    static int run(List<String> lines, int from, Pred p) { int n = 0; while (from + n < lines.size() && p.test(lines.get(from + n))) n++; return n; }
    static boolean startsBlock(String line) { String t = ktTrim(line); return full(FENCE_OPEN, t) || find(HEADING, line) || find(DIFF_START, line) || find(TABLE_LINE, line) || find(QUOTE_LINE, line) || find(LIST_LINE, line) || find(TRACE_LINE, line); }
    static List<Block> typedBlocks(String text) {
        List<String> lines = lines(text.replace("\r\n", "\n").replace('\r', '\n'));
        List<Block> raw = new ArrayList<>(); int i = 0;
        while (i < lines.size()) {
            String line = lines.get(i), trimmed = ktTrim(line);
            int to; BT type;
            if (trimmed.isEmpty()) { i++; continue; }
            else if (full(FENCE_OPEN, trimmed)) {
                int k = 0; while (k < trimmed.length() && (trimmed.charAt(k) == '`' || trimmed.charAt(k) == '~')) k++; String marker = trimmed.substring(0, k);
                int j = i + 1; while (j < lines.size() && !ktTrim(lines.get(j)).startsWith(marker)) j++;
                to = j < lines.size() ? j + 1 : lines.size(); type = BT.Fence;
            } else if (find(HEADING, line)) { to = i + 1; type = BT.Heading; }
            else if ((find(TRACE_HEADER, line) && i + 1 < lines.size() && find(TRACE_LINE, lines.get(i + 1))) || find(TRACE_LINE, line)) {
                int j = i + 1; while (j < lines.size() && (find(TRACE_LINE, lines.get(j)) || find(TRACE_HEADER, lines.get(j)))) j++; to = j; type = BT.StackTrace;
            } else if (find(DIFF_START, line)) {
                int j = i + 1; while (j < lines.size() && (find(DIFF_LINE, lines.get(j)) || find(DIFF_START, lines.get(j)))) j++; to = j; type = BT.Diff;
            } else if (find(LOG_LINE, line) && run(lines, i, s -> find(LOG_LINE, s)) >= 3) {
                to = i + run(lines, i, s -> find(LOG_LINE, s) || (s.startsWith(" ") && !blank(s))); type = BT.Log;
            } else if (find(TABLE_LINE, line)) { to = i + run(lines, i, s -> find(TABLE_LINE, s)); type = BT.Table; }
            else if (find(QUOTE_LINE, line)) { to = i + run(lines, i, s -> find(QUOTE_LINE, s)); type = BT.Quote; }
            else if (find(LIST_LINE, line)) { to = i + run(lines, i, s -> find(LIST_LINE, s) || (s.startsWith("  ") && !blank(s))); type = BT.ListItems; }
            else { int j = i + 1; while (j < lines.size() && !blank(lines.get(j)) && !startsBlock(lines.get(j))) j++; to = j; type = BT.Paragraph; }
            String t = trimEnd(String.join("\n", lines.subList(i, to)));
            if (!blank(t)) { int a = 0; while (a < t.length() && t.charAt(a) == '\n') a++; raw.add(new Block(type, t.substring(a))); }
            i = to;
        }
        List<Block> out = new ArrayList<>(); String pending = null;
        for (Block b : raw) {
            if (b.type == BT.Heading) pending = pending != null ? pending + "\n" + b.text : b.text;
            else { out.add(pending != null ? new Block(b.type, pending + "\n" + b.text) : b); pending = null; }
        }
        if (pending != null) out.add(new Block(BT.Heading, pending));
        return out;
    }
    static final Set<BT> LINE_BLOCKS = Set.of(BT.Log, BT.StackTrace, BT.Table, BT.ListItems, BT.Quote);
    static List<Block> sectionBlocks(String text, int maxChars, int minChars) {
        List<Block> out = new ArrayList<>();
        for (Block b : typedBlocks(text)) {
            List<String> pieces;
            if (b.text.length() <= maxChars || b.type == BT.Fence) pieces = List.of(b.text);
            else if (b.type == BT.Diff) pieces = splitLines(b.text, maxChars, s -> find(DIFF_HUNK, s));
            else if (LINE_BLOCKS.contains(b.type)) pieces = splitLines(b.text, maxChars, s -> true);
            else pieces = splitProse(b.text, maxChars, minChars);
            for (String p : pieces) out.add(new Block(b.type, p));
        }
        return out;
    }
    static List<String> splitLines(String text, int maxChars, Pred boundary) {
        List<String> out = new ArrayList<>(); StringBuilder current = new StringBuilder();
        for (String line : lines(text)) {
            if (current.length() > 0 && current.length() + line.length() + 1 > maxChars && (boundary.test(line) || current.length() > maxChars * 2)) { out.add(current.toString()); current.setLength(0); }
            if (current.length() > 0) current.append('\n');
            current.append(line);
        }
        if (current.length() > 0) out.add(current.toString());
        return out;
    }
    static List<String> splitProse(String text, int maxChars, int minChars) {
        List<String> sentences = sentences(text);
        List<List<String>> topics = text.length() >= 2000 ? textTiling(sentences) : List.of(sentences);
        List<String> pieces = new ArrayList<>(); for (List<String> g : topics) pieces.addAll(recursiveSplit(String.join(" ", g), maxChars, 0));
        List<String> out = new ArrayList<>();
        for (String piece : pieces) {
            String last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && (last.length() < minChars || piece.length() < minChars) && last.length() + piece.length() + 1 <= maxChars) out.set(out.size() - 1, last + " " + piece); else out.add(piece);
        }
        return out;
    }
    static final Pattern[] SEPARATORS = {Pattern.compile("\\n\\s*\\n"), Pattern.compile("\\n"), null, Pattern.compile("(?<=;)\\s+"), Pattern.compile("(?<=,)\\s+"), Pattern.compile("\\s+")};
    // Kotlin CharSequence.split(Regex): every piece between matches, empties kept
    static List<String> ktSplit(Pattern p, String text) { List<String> out = new ArrayList<>(); Matcher m = p.matcher(text); int from = 0; while (m.find()) { out.add(text.substring(from, m.start())); from = m.end(); } out.add(text.substring(from)); return out; }
    static List<String> recursiveSplit(String text, int maxChars, int level) {
        if (text.length() <= maxChars) { String t = ktTrim(text); return t.isEmpty() ? List.of() : List.of(t); }
        if (level >= SEPARATORS.length) { List<String> out = new ArrayList<>(); for (int i = 0; i < text.length(); i += maxChars) out.add(text.substring(i, Math.min(text.length(), i + maxChars))); return out; }
        Pattern sep = SEPARATORS[level];
        List<String> parts = (sep == null ? sentences(text) : ktSplit(sep, text)).stream().map(gen_jvm_memory_section_fixture::ktTrim).filter(s -> !s.isEmpty()).collect(Collectors.toList());
        if (parts.size() <= 1) return recursiveSplit(text, maxChars, level + 1);
        String joiner = level == 0 ? "\n\n" : level == 1 ? "\n" : " ";
        List<String> out = new ArrayList<>(); StringBuilder current = new StringBuilder();
        for (String part : parts) {
            if (part.length() > maxChars) { if (current.length() > 0) { out.add(current.toString()); current.setLength(0); } out.addAll(recursiveSplit(part, maxChars, level + 1)); continue; }
            if (current.length() > 0 && current.length() + joiner.length() + part.length() > maxChars) { out.add(current.toString()); current.setLength(0); }
            if (current.length() > 0) current.append(joiner);
            current.append(part);
        }
        if (current.length() > 0) out.add(current.toString());
        return out;
    }
    static List<List<String>> textTiling(List<String> sentences) {
        if (sentences.size() < 6) return List.of(sentences);
        List<String> words = new ArrayList<>(); List<Integer> ends = new ArrayList<>();
        for (String s : sentences) { Matcher m = TILING_WORD.matcher(s.toLowerCase(Locale.ROOT)); while (m.find()) { String w = m.group(); if (!TILING_STOP.contains(w) && w.length() > 2) words.add(w.endsWith("s") ? w.substring(0, w.length() - 1) : w); } ends.add(words.size()); }
        int gaps = words.size() / 20; if (gaps < 4) return List.of(sentences);
        List<List<String>> pseudo = new ArrayList<>(); for (int g = 0; g < gaps; g++) pseudo.add(words.subList(g * 20, Math.min(words.size(), (g + 1) * 20)));
        int block = Math.min(6, Math.max(2, gaps / 3));
        List<Double> scores = new ArrayList<>();
        for (int gap = 1; gap < pseudo.size(); gap++) {
            Map<String, Integer> left = new LinkedHashMap<>(), right = new LinkedHashMap<>();
            for (int k = Math.max(0, gap - block); k < gap; k++) for (String w : pseudo.get(k)) left.merge(w, 1, Integer::sum);
            for (int k = gap; k < Math.min(pseudo.size(), gap + block); k++) for (String w : pseudo.get(k)) right.merge(w, 1, Integer::sum);
            double dot = 0; for (var e : left.entrySet()) dot += e.getValue().doubleValue() * right.getOrDefault(e.getKey(), 0);
            double l = 0; for (int c : left.values()) l += (double) c * c; double r = 0; for (int c : right.values()) r += (double) c * c;
            double norm = Math.sqrt(l) * Math.sqrt(r); scores.add(norm == 0.0 ? 0.0 : dot / norm);
        }
        List<Double> depths = new ArrayList<>();
        for (int k = 0; k < scores.size(); k++) {
            double lp = scores.get(k); int l = k; while (l > 0 && scores.get(l - 1) >= lp) lp = scores.get(--l);
            double rp = scores.get(k); int r = k; while (r < scores.size() - 1 && scores.get(r + 1) >= rp) rp = scores.get(++r);
            depths.add((lp - scores.get(k)) + (rp - scores.get(k)));
        }
        double sum = 0; for (double d : depths) sum += d; double mean = sum / depths.size();
        double sq = 0; for (double d : depths) sq += (d - mean) * (d - mean); double sd = Math.sqrt(sq / depths.size());
        List<Integer> cutWords = new ArrayList<>(); for (int i = 0; i < depths.size(); i++) if (depths.get(i) > mean - sd / 2 && depths.get(i) > 0) cutWords.add((i + 1) * 20);
        if (cutWords.isEmpty()) return List.of(sentences);
        TreeSet<Integer> cuts = new TreeSet<>();
        for (int cut : cutWords) { int best = 0; for (int i = 1; i < ends.size(); i++) if (Math.abs(ends.get(i) - cut) < Math.abs(ends.get(best) - cut)) best = i; int c = best + 1; if (c >= 1 && c < sentences.size()) cuts.add(c); }
        List<List<String>> out = new ArrayList<>(); int from = 0;
        for (int cut : cuts) { if (cut > from) out.add(sentences.subList(from, cut)); from = cut; }
        if (from < sentences.size()) out.add(sentences.subList(from, sentences.size()));
        return out;
    }
    static List<String> sentences(String text) {
        boolean[] prot = new boolean[text.length()]; Matcher m = PROTECTED.matcher(text); while (m.find()) for (int k = m.start(); k < m.end(); k++) prot[k] = true;
        List<String> out = new ArrayList<>(); int start = 0, k = 0;
        while (k < text.length()) {
            char c = text.charAt(k);
            if ((c == '.' || c == '!' || c == '?') && !prot[k]) {
                int end = k + 1; while (end < text.length() && (text.charAt(end) == '.' || text.charAt(end) == '!' || text.charAt(end) == '?' || text.charAt(end) == '"' || text.charAt(end) == '\'' || text.charAt(end) == ')')) end++;
                boolean followed = end >= text.length() || kws(text.charAt(end));
                String head = text.substring(start, k); int a = head.length(); while (a > 0 && (Character.isLetter(head.charAt(a - 1)) || head.charAt(a - 1) == '.')) a--;
                String word = head.substring(a).toLowerCase(Locale.ROOT); String trimmed = word; while (trimmed.endsWith(".")) trimmed = trimmed.substring(0, trimmed.length() - 1);
                if (followed && !ABBR.contains(trimmed) && !(word.length() == 1 && Character.isLetter(word.charAt(0)))) { String s = ktTrim(text.substring(start, end)); if (!s.isEmpty()) out.add(s); start = end; }
                k = end; continue;
            }
            if (c == '\n' && k + 1 < text.length() && text.charAt(k + 1) == '\n') { String s = ktTrim(text.substring(start, k)); if (!s.isEmpty()) out.add(s); start = k + 1; }
            k++;
        }
        String s = ktTrim(text.substring(start)); if (!s.isEmpty()) out.add(s);
        return out;
    }

    // ================================================================ MemorySalienceFeatures (regexes verbatim)
    static final Pattern WHITESPACE = Pattern.compile("\\s+");
    static final Pattern TERM = Pattern.compile("[a-z][a-z0-9_]+");
    static final Pattern SPECIFIC = Pattern.compile("https?://\\S+|(?:[\\w.-]+/)+[\\w.-]+|\\b[a-z]+[A-Z]\\w*\\b|\\b\\w+_\\w+\\b|`[^`]+`|\\b\\d+(?:\\.\\d+)*\\b");
    static final Pattern TIMESTAMP = Pattern.compile("\\d{4}-\\d\\d-\\d\\d[T ]\\d\\d:\\d\\d(?::\\d\\d(?:[.,]\\d+)?)?(?:Z|[+-]\\d\\d:?\\d\\d)?|\\b\\d\\d:\\d\\d:\\d\\d(?:[.,]\\d+)?");
    static final Pattern QUOTED_V = Pattern.compile("\"[^\"]*\"|'[^']*'");
    static final Pattern PATHISH = Pattern.compile("(?:[\\w.@-]+/)+[\\w.@-]+");
    static final Pattern HEX = Pattern.compile("\\b(?:0x)?[0-9a-fA-F]{6,}\\b|\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");
    static final Pattern NUMBER_V = Pattern.compile("\\d+(?:\\.\\d+)?");
    static final Pattern TOOL_NOISE = Pattern.compile("^\\s*> Task :\\S+ (?:UP-TO-DATE|NO-SOURCE|SKIPPED|FROM-CACHE)\\s*$|^\\s*(?:Downloading|Download|Downloaded|Resolving|Fetching|Progress)\\b.*\\d+\\s*%|" + "^\\s*\\[[=#>\\-. ]{5,}\\]|^\\s*\\d+%\\s*[|\\[]", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern DECISION = Pattern.compile("\\b(decid\\w*|chose|choose|prefer\\w*|must|never|always|should|instead|because|agreed|requirement|will use|going with)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern ERROR = Pattern.compile("\\b(error|exception|fail\\w*|crash\\w*|bug|FAIL)\\b|error:", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern ACTION_ITEM = Pattern.compile("\\b(TODO|FIXME|next step|follow[- ]up|need(?:s)? to|remaining|blocked on)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern TECH_PATH = Pattern.compile("(?:^|\\s)([A-Za-z0-9_.-]+/)+(?:[A-Za-z0-9_.-]+)");
    static final Pattern TECH_ID = Pattern.compile("\\b(?:[a-z]+[A-Z][A-Za-z0-9]*|[A-Za-z][A-Za-z0-9]*_[A-Za-z0-9_]+)\\b");
    static final Pattern TECH_CMD = Pattern.compile("\\b(?:git|gradle|gradlew|mvn|npm|pnpm|yarn|cargo|pytest|GET|POST|PUT|PATCH|DELETE)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Set<String> STOP = Set.of("the", "and", "for", "with", "that", "this", "from", "was", "were", "are", "but", "not", "you", "have", "has", "had", "will", "would", "can", "could", "should", "its", "into", "than", "then", "there", "their", "they", "them", "which", "what", "when", "where", "who", "how", "all", "any", "also", "just", "only", "very", "about", "after", "before", "because", "been", "being", "our", "your", "please", "make", "let", "use");
    static boolean technical(String t) { String l = t.toLowerCase(Locale.ROOT); return t.indexOf('`') >= 0 || t.indexOf('(') >= 0 || t.indexOf('{') >= 0 || t.contains("::") || l.contains("http://") || l.contains("https://") || find(TECH_PATH, t) || find(TECH_ID, t) || find(TECH_CMD, t); }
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
    static String fmt(float v) { return Float.toString(Math.round(v * 100) / 100f); }
    record Score(float score, List<Map.Entry<String, Float>> parts) { String explain() { return parts.stream().map(p -> p.getKey() + "=" + fmt(p.getValue())).collect(Collectors.joining(" ")); } }
    static Score salience(String text, String kind, Set<String> prompt, Map<String, Double> idf, int duplicates, float position) {
        List<Map.Entry<String, Float>> parts = new ArrayList<>();
        parts.add(Map.entry("kind", kind == null ? 0.5f : kind.equals("AgentNote") ? 0.8f : kind.equals("UserPrompt") || kind.equals("Objective") ? 0.75f : kind.equals("Failure") ? 0.7f : kind.equals("Plan") ? 0.6f : 0.5f));
        if (technical(text)) parts.add(Map.entry("technical", 0.1f)); if (find(DECISION, text)) parts.add(Map.entry("decision", 0.15f)); if (find(ERROR, text)) parts.add(Map.entry("error", 0.1f)); if (find(ACTION_ITEM, text)) parts.add(Map.entry("actionItem", 0.08f));
        float rel = relevance(text, prompt, idf); if (rel > 0f) parts.add(Map.entry("promptRelevance", 0.15f * rel));
        float spec = specificity(text); if (spec > 0f) parts.add(Map.entry("specificity", 0.05f * spec));
        if (duplicates > 0) parts.add(Map.entry("repeated", 0.05f * Math.min(1f, duplicates / 2f)));
        if (position > 0f) parts.add(Map.entry("recency", 0.05f * Math.min(1f, Math.max(0f, position))));
        double sum = 0; for (var p : parts) sum += (double) p.getValue(); float total = Math.min(1f, Math.max(0f, (float) sum));
        return new Score(Math.round(total * 100) / 100f, parts);
    }
    static String lineTemplate(String line) { String t = ktTrim(line); t = TIMESTAMP.matcher(t).replaceAll("<t>"); t = QUOTED_V.matcher(t).replaceAll("<q>"); t = PATHISH.matcher(t).replaceAll("<p>"); t = HEX.matcher(t).replaceAll("<h>"); return NUMBER_V.matcher(t).replaceAll("<n>"); }
    static Object[] collapse(String text) {
        String[] lines = text.split("\r\n|\n|\r", -1); if (lines.length < 4) return new Object[]{text, 0};
        String[] templates = new String[lines.length]; Map<String, Integer> counts = new HashMap<>(), last = new HashMap<>();
        for (int i = 0; i < lines.length; i++) { templates[i] = lineTemplate(lines[i]); counts.merge(templates[i], 1, Integer::sum); last.put(templates[i], i); }
        Set<String> seen = new HashSet<>(); int dropped = 0; List<String> kept = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) { String t = templates[i]; boolean repeats = counts.getOrDefault(t, 0) >= 3 && !blank(t); boolean keep = !repeats || seen.add(t) || last.get(t) == i; if (!keep) dropped++; if (keep || blank(lines[i])) kept.add(lines[i]); }
        return dropped == 0 ? new Object[]{text, 0} : new Object[]{String.join("\n", kept), dropped};
    }
    static boolean toolNoise(String text) { List<String> ls = Arrays.stream(text.split("\r\n|\n|\r", -1)).filter(l -> !blank(l)).toList(); return !ls.isEmpty() && ls.stream().allMatch(l -> find(TOOL_NOISE, l)); }
    static TreeSet<String> shingles(String text) {
        String normalized = ktTrim(text.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ")); TreeSet<String> out = new TreeSet<>();
        long spaces = normalized.chars().filter(c -> c == ' ').count();
        if (technical(text) || spaces < 6) { for (int i = 0; i <= normalized.length() - 5; i++) out.add(normalized.substring(i, i + 5)); }
        else { String[] words = normalized.split(" ", -1); for (int i = 0; i <= words.length - 3; i++) out.add(String.join(" ", Arrays.asList(words).subList(i, i + 3))); }
        return out;
    }
    static double jaccard(Set<String> l, Set<String> r) { if (l.isEmpty() || r.isEmpty()) return 0.0; Set<String> small = l.size() <= r.size() ? l : r, large = small == l ? r : l; long shared = small.stream().filter(large::contains).count(); return (double) shared / (l.size() + r.size() - shared); }
    static String semanticKey(String s) { return ktTrim(s).toLowerCase(Locale.ROOT).replaceAll("\\s+", " "); }

    // ================================================================ the clerks
    static final Pattern ACK = Pattern.compile("^(ok(ay)?|done|thanks?( you)?|sure|got it|yes|no|on it|working on it|let me (check|look|see)[^.]*|sounds good)[.!]*$");
    static final Pattern DICT_WORD = Pattern.compile("[A-Za-z]{2,}");
    static final Pattern LOG_OR_TRACE = Pattern.compile("^\\s*(at |Caused by:|\\[?(INFO|WARN|ERROR|DEBUG|TRACE)\\b|\\d{4}-\\d\\d-\\d\\d)", Pattern.MULTILINE);
    static final Set<String> COMMON = Set.of("the", "a", "an", "and", "or", "but", "if", "of", "to", "in", "on", "at", "by", "for", "with", "from", "as", "is", "are",
        "was", "were", "be", "been", "it", "its", "this", "that", "these", "those", "we", "you", "they", "he", "she", "i", "not", "no");
    static boolean standInKnows(String w) { return Math.floorMod(w.hashCode(), 3) != 0; }
    static boolean isNoise(String text0) {
        String text = ktTrim(text0); if (text.length() < 12) return true; if (ACK.matcher(text.toLowerCase(Locale.ROOT)).matches()) return true;
        int meaningful = 0; for (int i = 0; i < text.length(); i++) if (Character.isLetterOrDigit(text.charAt(i))) meaningful++;
        return meaningful < text.length() * 0.3;
    }
    static boolean isFewWords(String text, boolean wordNet) {
        if (!wordNet || technical(text) || find(LOG_OR_TRACE, text)) return false;
        List<String> words = new ArrayList<>(); Matcher m = DICT_WORD.matcher(text); while (m.find()) words.add(m.group().toLowerCase(Locale.ROOT));
        if (words.size() < 6) return false;
        long known = words.stream().filter(w -> COMMON.contains(w) || standInKnows(w) || NOUNS.containsKey(w) || VERBS.containsKey(w)).count();
        return known < words.size() * 0.3;
    }
    record Item(String id, String kind, String text, Map<String, String> meta) {}
    static Map<String, String> md(String role, String... extra) { Map<String, String> m = new TreeMap<>(); m.put("microAgentRole", role); m.put("semanticSource", "programmatic"); for (int i = 0; i < extra.length; i += 2) m.put(extra[i], extra[i + 1]); return m; }
    static void sectioner(StringBuilder out, List<Item> items) {
        List<Object[]> pieces = new ArrayList<>(); int total = 0;
        for (Item it : items) for (Block b : sectionBlocks(it.text, 1200, 160)) { pieces.add(new Object[]{it, b.text}); total += b.text.length(); }
        if (pieces.isEmpty()) { out.append("SECOUT 0\n"); return; }
        int target = Math.max(1200, (total + 96 - 1) / 96);
        List<Object[]> packed = new ArrayList<>();
        for (Object[] p : pieces) {
            Object[] last = packed.isEmpty() ? null : packed.get(packed.size() - 1); Item it = (Item) p[0]; String block = (String) p[1];
            if (last != null && ((Item) last[0]).id.equals(it.id) && (((StringBuilder) last[1]).length() < 160 || ((StringBuilder) last[1]).length() + block.length() + 2 <= target)) ((StringBuilder) last[1]).append("\n\n").append(block);
            else packed.add(new Object[]{it, new StringBuilder(block)});
        }
        String ns = "q1:Sectioning:k1:Sectioner:programmatic"; List<String> lines = new ArrayList<>();
        for (int index = 0; index < packed.size(); index++) {
            Item it = (Item) packed.get(index)[0]; String text = ktTrim(packed.get(index)[1].toString()); int ord = 0; try { if (it.meta.get("ordinal") != null) ord = Integer.parseInt(it.meta.get("ordinal")); } catch (NumberFormatException e) { ord = 0; }
            Map<String, String> m = md("Sectioner"); if (it.meta.get("label") != null) m.put("label", it.meta.get("label")); m.put("sourceKind", it.kind.startsWith("source:") ? it.kind.substring(7) : it.kind);
            if (!blank(text)) lines.add("SECTION " + h(ns + ":section:" + index) + " " + h("ep1") + " " + list(List.of(it.id)) + " " + (ord * 1000 + index) + " " + h(text) + " " + meta(m));
        }
        out.append("SECOUT ").append(lines.size()).append('\n'); lines.forEach(l -> out.append(l).append('\n'));
    }
    static void salienceClerk(StringBuilder out, List<Item> items, boolean wordNet) {
        long createdAt = 1700000000000L; String ns = "q1:Salience:k1:SalienceFilter:programmatic";
        Set<String> promptKinds = new HashSet<>(List.of("UserPrompt", "Objective"));
        Map<String, Double> idf = idf(items.stream().map(i -> i.text).toList());
        LinkedHashSet<String> promptTerms = new LinkedHashSet<>(); for (Item i : items) if (promptKinds.contains(i.meta.get("sourceKind"))) promptTerms.addAll(terms(i.text));
        class Kept { int index; Item section; String text; int collapsed; Set<String> sh; int dup; }
        Set<String> seen = new HashSet<>(); List<Kept> kept = new ArrayList<>();
        for (int index = 0; index < items.size(); index++) {
            Item section = items.get(index); String kind = section.meta.get("sourceKind"); boolean prompt = promptKinds.contains(kind); boolean action = "Action".equals(kind);
            Object[] c = collapse(ktTrim(section.text)); String text = (String) c[0]; int collapsed = (Integer) c[1];
            if (!prompt && !action && (isNoise(text) || toolNoise(text) || isFewWords(text, wordNet))) continue;
            if (blank(text)) continue;
            TreeSet<String> sh = shingles(text);
            if (!seen.add(semanticKey(text))) { for (Kept k : kept) if (semanticKey(k.text).equals(semanticKey(text))) { k.dup++; break; } continue; }
            Kept original = null; for (Kept k : kept) if (jaccard(k.sh, sh) >= 0.8) { original = k; break; }
            if (original != null && !prompt && !action) { original.dup++; continue; }
            Kept k = new Kept(); k.index = index; k.section = section; k.text = text; k.collapsed = collapsed; k.sh = sh; kept.add(k);
        }
        List<String> lines = new ArrayList<>();
        for (Kept k : kept) {
            String kind = k.section.meta.get("sourceKind");
            Score f = salience(k.text, kind, promptKinds.contains(kind) ? Set.of() : promptTerms, idf, k.dup, items.size() > 1 ? (float) k.index / (items.size() - 1) : 0f);
            Map<String, String> m = md("SalienceFilter", "salienceFeatures", f.explain()); if (k.collapsed > 0) m.put("collapsedRepeatedLines", Integer.toString(k.collapsed)); if (k.dup > 0) m.put("nearDuplicatesDropped", Integer.toString(k.dup));
            lines.add("NODE " + h(ns + ":node:" + k.index) + " " + h(k.text) + " " + fbits(f.score) + " " + h(k.section.id) + " " + meta(m));
            if (lines.size() >= 96) break;
        }
        out.append("SALOUT ").append(lines.size()).append('\n'); lines.forEach(l -> out.append(l).append('\n'));
    }

    // ================================================================ MemoryMinHash and MemorySimilarity
    static long mix(long value) { long z = value + -0x61c8864680b583ebL; z = (z ^ (z >>> 30)) * -0x40a7b892e31b1a47L; z = (z ^ (z >>> 27)) * -0x6b2fb644ecceee15L; return z ^ (z >>> 31); }
    static long fnv(String value) { long hash = -0x340d631b7bdddcdbL; for (int i = 0; i < value.length(); i++) { hash = hash ^ (long) value.charAt(i); hash *= 0x100000001b3L; } return hash; }
    static Map<String, Set<String>> candidates(LinkedHashMap<String, String> texts) {
        Map<Long, List<String>> buckets = new HashMap<>();
        for (var e : texts.entrySet()) {
            String normalized = ktTrim(e.getValue().toLowerCase(Locale.ROOT).replaceAll("\\s+", " "));
            Set<Long> sh = new HashSet<>(); if (normalized.length() < 5) sh.add(fnv(normalized)); else for (int i = 0; i <= normalized.length() - 5; i++) sh.add(fnv(normalized.substring(i, i + 5)));
            long[] sig = new long[60]; for (int i = 0; i < 60; i++) { long seed = mix(i + 1L); long min = Long.MAX_VALUE; for (long s : sh) min = Math.min(min, mix(s ^ seed)); sig[i] = min; }
            for (int band = 0; band < 20; band++) { long key = band * 1_000_003L; for (int row = 0; row < 3; row++) key = mix(key ^ sig[band * 3 + row]); buckets.computeIfAbsent(key, x -> new ArrayList<>()).add(e.getKey()); }
        }
        Map<String, Set<String>> out = new HashMap<>();
        for (List<String> members : buckets.values()) if (members.size() > 1) for (String id : members) { Set<String> s = out.computeIfAbsent(id, x -> new LinkedHashSet<>()); for (String o : members) if (!o.equals(id)) s.add(o); }
        return out;
    }
    static double jaroWinkler(String a, String b) {
        if (a.equals(b)) return 1.0; if (a.isEmpty() || b.isEmpty()) return 0.0;
        int window = Math.max(0, Math.max(a.length(), b.length()) / 2 - 1); boolean[] am = new boolean[a.length()], bm = new boolean[b.length()]; int matches = 0;
        for (int i = 0; i < a.length(); i++) for (int j = Math.max(0, i - window); j <= Math.min(b.length() - 1, i + window); j++) if (!bm[j] && a.charAt(i) == b.charAt(j)) { am[i] = true; bm[j] = true; matches++; break; }
        if (matches == 0) return 0.0; int transpositions = 0, k = 0;
        for (int i = 0; i < a.length(); i++) { if (!am[i]) continue; while (!bm[k]) k++; if (a.charAt(i) != b.charAt(k)) transpositions++; k++; }
        double m = matches; double jaro = (m / a.length() + m / b.length() + (m - transpositions / 2.0) / m) / 3.0;
        int prefix = 0; while (prefix < Math.min(a.length(), b.length()) && a.charAt(prefix) == b.charAt(prefix)) prefix++; prefix = Math.min(prefix, 4);
        return jaro + prefix * 0.1 * (1 - jaro);
    }
    static Map<Integer, Float> trigram(String s) {
        String text = " " + ktTrim(s.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ")) + " "; Map<Integer, Float> counts = new HashMap<>();
        for (int i = 0; i <= text.length() - 3; i++) { int key = text.substring(i, i + 3).hashCode(); counts.put(key, counts.getOrDefault(key, 0f) + 1f); }
        return counts;
    }
    static float cosine(Map<Integer, Float> l, Map<Integer, Float> r) {
        if (l.isEmpty() || r.isEmpty()) return 0f; Map<Integer, Float> small = l.size() <= r.size() ? l : r, large = l.size() <= r.size() ? r : l;
        double dot = 0; for (var e : small.entrySet()) { Float o = large.get(e.getKey()); if (o != null) dot += e.getValue() * o; }
        double ln = 0, rn = 0; for (float v : l.values()) ln += (double) (v * v); for (float v : r.values()) rn += (double) (v * v);
        double norm = Math.sqrt(ln) * Math.sqrt(rn); return norm == 0.0 ? 0f : Math.min(1f, Math.max(0f, (float) (dot / norm)));
    }
    static double tfidf(List<String> l, List<String> r, Map<String, Double> idf) {
        if (l.isEmpty() || r.isEmpty()) return 0.0;
        Map<String, Double> a = vector(l, idf), b = vector(r, idf); double dot = 0; for (var e : a.entrySet()) dot += e.getValue() * b.getOrDefault(e.getKey(), 0.0);
        double an = 0; for (double v : a.values()) an += v * v; double bn = 0; for (double v : b.values()) bn += v * v; double norm = Math.sqrt(an) * Math.sqrt(bn); return norm == 0.0 ? 0.0 : dot / norm;
    }
    static Map<String, Double> vector(List<String> terms, Map<String, Double> idf) { Map<String, Integer> c = new LinkedHashMap<>(); for (String t : terms) c.merge(t, 1, Integer::sum); Map<String, Double> out = new LinkedHashMap<>(); for (var e : c.entrySet()) out.put(e.getKey(), (1 + Math.log(e.getValue().doubleValue())) * idf.getOrDefault(e.getKey(), 1.0)); return out; }
    static float simText(String l, String r, Map<String, Double> idf) { double lex = tfidf(terms(l), terms(r), idf); double ch = cosine(trigram(l), trigram(r)); return Math.min(1f, Math.max(0f, (float) (0.6 * lex + 0.4 * ch))); }
    static Set<String> aliases(Item it) { String a = it.meta.get("aliases"); if (a == null) return new HashSet<>(); Set<String> s = new HashSet<>(); for (String p : a.split(" \\| ", -1)) s.add(semanticKey(p)); return s; }
    static float simTags(Item l, Item r) {
        String lk = l.meta.get("conceptKey"), rk = r.meta.get("conceptKey"); if (lk != null && lk.equals(rk)) return 1f;
        String a = semanticKey(l.text), b = semanticKey(r.text); if (a.equals(b)) return 1f;
        Set<String> la = aliases(l); la.add(a); Set<String> ra = aliases(r); ra.add(b); for (String x : la) if (ra.contains(x)) return 0.9f;
        double jw = jaroWinkler(a, b); return jw >= 0.92 ? (float) jw : 0f;
    }

    // ================================================================ generation
    static final String[] PIECES = {"The cache is Redis.", "We use Postgres for the database.", "See https://example.com/a/b for details.", "Version 1.2.3 shipped on 2026-03-02.", "It is e.g. fine, i.e. working, etc.", "Port 8080 is not exposed.",
        "Dr. Smith said no.", "Use `snake_case_id` and foo.bar() here.", "The retry limit is \"3\"; the timeout is 30 seconds, and it never changes.", "A very long clause, that goes on and on: of the many things which just keep going and going really far.",
        "Deploy target is staging!", "Is it done?", "Paths like src/main/Foo.kt matter.", "We saw 3.5 percent growth.", "Caf\u00e9 \u65e5\u672c\u8a9e is fine.", "x", "OK.", "Compare cf. the spec, fig. 3 and approx. 5 items vs. the rest.", "Mr. Jones met Mrs. Lee.", "Release v2.0 is out.", "Call a.b.c() now.", "He said (really.) Then left.", "File notes.txt is here, see it.", "End?! Yes...", "We decided to use Postgres because the requirement is durable storage.", "TODO next step is to call fooBar() again.", "The build failed with an error in the compile step."};
    static final String[][] TOPICS = {
        {"database", "postgres", "index", "query", "table", "schema", "migration", "column", "transaction", "replica", "vacuum", "cursor"},
        {"render", "shader", "texture", "pipeline", "vertex", "fragment", "buffer", "frame", "pixel", "sampler", "uniform", "mesh"},
        {"network", "socket", "packet", "latency", "gateway", "timeout", "retry", "bandwidth", "handshake", "proxy", "tunnel", "route"},
        {"release", "version", "changelog", "tag", "deploy", "rollout", "canary", "rollback", "artifact", "signing", "channel", "notes"}};
    static String topicSentence(String[] topic) { StringBuilder b = new StringBuilder("The"); int n = 6 + rnd(8); for (int i = 0; i < n; i++) b.append(' ').append(pick(topic)).append(rnd(4) == 0 ? "s" : ""); return b.append(rnd(5) == 0 ? "?" : ".").toString(); }
    static String longProse() { StringBuilder b = new StringBuilder(); int topics = 2 + rnd(3); for (int t = 0; t < topics; t++) { String[] topic = pick(TOPICS); int n = 8 + rnd(14); for (int i = 0; i < n; i++) { if (b.length() > 0) b.append(rnd(12) == 0 ? "\n\n" : " "); b.append(topicSentence(topic)); } } return b.toString(); }
    static String prose(int n) { StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) { if (i > 0) b.append(pick(new String[]{" ", " ", "  ", "\n", "\n\n"})); b.append(pick(PIECES)); } return b.toString(); }
    static String piece() {
        switch (rnd(15)) {
            case 0: return pick(new String[]{"# Title", "## Sub heading here", "### Deeper", "   #### Indented heading"}) ;
            case 1: return prose(1 + rnd(4));
            case 2: return pick(new String[]{"```kotlin\nfun a() {}\n\nfun b() {}\n```", "```\nunclosed fence\nstill code", "~~~\nx = 1\n~~~", "````\nnested ``` marker\n````"});
            case 3: { StringBuilder b = new StringBuilder(pick(new String[]{"java.lang.IllegalStateException: boom", "Exception in thread \"main\" java.lang.Error", "Traceback (most recent call last):"})); int n = 1 + rnd(30); for (int i = 0; i < n; i++) b.append(pick(new String[]{"\n\tat com.foo.Bar.baz(Bar.java:" + rnd(99) + ")", "\n  File \"x.py\", line " + rnd(99), "\nCaused by: java.io.IOException: nope", "\n\t... " + rnd(30) + " more"})); return b.toString(); }
            case 4: { StringBuilder b = new StringBuilder("diff --git a/x b/x\nindex 123abc..456def\n--- a/x\n+++ b/x"); int hunks = 1 + rnd(6); for (int hk = 0; hk < hunks; hk++) { b.append("\n@@ -").append(1 + rnd(50)).append(",3 +").append(1 + rnd(50)).append(",4 @@"); int n = 2 + rnd(12); for (int i = 0; i < n; i++) b.append(pick(new String[]{"\n context line", "\n+added line " + rnd(99), "\n-removed line " + rnd(99), "\n\\ No newline at end of file"})); } return b.toString(); }
            case 5: { StringBuilder b = new StringBuilder(); int n = 2 + rnd(30); for (int i = 0; i < n; i++) { if (i > 0) b.append('\n'); b.append(pick(new String[]{"2026-03-02T10:11:12Z INFO started worker " + rnd(9), "2026-03-02 10:11:13,456 WARN slow", "12:34:56.789 tick", "[ERROR] bad thing", "> Task :app:compileKotlin", "  continuation of the line"})); } return b.toString(); }
            case 6: { StringBuilder b = new StringBuilder("| a | b |\n|---|---|"); int n = rnd(25); for (int i = 0; i < n; i++) b.append("\n| ").append(rnd(999)).append(" | cell ").append(i).append(" |"); return b.toString(); }
            case 7: { StringBuilder b = new StringBuilder(); int n = 1 + rnd(20); for (int i = 0; i < n; i++) { if (i > 0) b.append('\n'); b.append("> ").append(pick(PIECES)); } return b.toString(); }
            case 8: { StringBuilder b = new StringBuilder(); int n = 1 + rnd(20); for (int i = 0; i < n; i++) { if (i > 0) b.append('\n'); b.append(pick(new String[]{"- ", "* ", "1. ", "2) ", "+ "})).append(pick(PIECES)); if (rnd(4) == 0) b.append("\n  continued ").append(pick(PIECES)); } return b.toString(); }
            case 9: return rnd(3) == 0 ? longProse() : prose(3);
            case 10: return rnd(3) == 0 ? longProse() + "\n\n" + longProse() : prose(2);
            case 11: return "";
            case 12: return "   \t ";
            default: return prose(1 + rnd(3));
        }
    }
    static String doc() {
        StringBuilder b = new StringBuilder(); int n = 1 + rnd(5); String nl = pick(new String[]{"\n\n", "\n", "\r\n\r\n", "\n\n\n", "\r\n"});
        for (int i = 0; i < n; i++) { if (i > 0) b.append(nl); b.append(piece()); }
        return b.toString();
    }
    static final String[] SAL_KINDS = {"UserPrompt", "Objective", "Message", "Message", "AgentNote", "Failure", "Plan", "Action", "Artifact", null};
    static final String[] SAL_TEXTS = {"ok", "Thanks!", "!!!!!!!!!!!!!!!", "Let me check the logs for that.", "> Task :app:compileKotlin UP-TO-DATE\n> Task :app:test FROM-CACHE", "Downloading kotlin-stdlib.jar 45%", "xk3j9qz7vbn2 mlp0 qwe8rty5 uio1 asd6fgh4 jkl9zxc3 vbn7",
        "The retry limit is 3 and the timeout is 30 seconds for the worker.", "We decided to use Postgres because durable storage is a requirement here.", "2026-03-02T10:11:12Z INFO started worker 3\n2026-03-02T10:11:13Z INFO started worker 4\n2026-03-02T10:11:14Z INFO started worker 5\n2026-03-02T10:11:15Z INFO started worker 6",
        "error: could not compile `aive-memory` due to a previous failure in foo_bar", "TODO next step is to call fooBar() with snake_case_id", "Use the cache layer for the project database always and never skip it.", "plain words here and some more plain words to make it long enough",
        "at com.foo.Bar.baz(Bar.java:12)\nCaused by: java.io.IOException: nope", "the quick brown fox jumps over the lazy dog every single day of the week", "the quick brown fox jumps over the lazy dog every single day of the year", "a b c d e f g h i j k l m n o p"};
    static final String[] WORD_POOL = ("alpha bravo charlie delta echo foxtrot golf hotel india juliet kilo lima mike november oscar papa quebec romeo sierra tango uniform victor whiskey xray yankee zulu apple banana cherry damson elder fig grape").split(" ");
    static String salad() {
        List<String> known = new ArrayList<>(), unknown = new ArrayList<>(); for (String w : WORD_POOL) (standInKnows(w) ? known : unknown).add(w);
        int q = pick(new Integer[]{4, 6, 8, 9}); int n = 6 + rnd(9); StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) { if (i > 0) b.append(' '); List<String> pool = rnd(10) < q && !unknown.isEmpty() ? unknown : known; b.append(pool.get(rnd(pool.size()))); }
        return b.toString();
    }
    static Item item(int i) {
        String kind = pick(SAL_KINDS); String text = rnd(3) == 0 ? salad() : pick(SAL_TEXTS); if (rnd(3) == 0) text = prose(1 + rnd(3)); if (rnd(6) == 0) text = text + "\n" + text + "\n" + text + "\n" + text;
        Map<String, String> m = new TreeMap<>(); if (kind != null) m.put("sourceKind", kind); return new Item("i" + i, "source:Message", text, m);
    }

    public static void main(String[] args) throws Exception {
        loadLexicon();
        StringBuilder out = new StringBuilder();
        for (var e : new TreeMap<>(NOUNS).entrySet()) out.append("NOUN ").append(h(e.getKey())).append(' ').append(h(e.getValue().canonical)).append(' ').append(list(e.getValue().synonyms)).append(' ').append(list(e.getValue().broader)).append('\n');
        for (var e : new TreeMap<>(VERBS).entrySet()) out.append("VERB ").append(h(e.getKey())).append(' ').append(h(e.getValue().canonical)).append(' ').append(list(e.getValue().synonyms)).append(' ').append(list(e.getValue().broader)).append('\n');
        for (var e : ACRONYMS.entrySet()) out.append("ACR ").append(h(e.getKey())).append(' ').append(h(e.getValue())).append('\n');
        for (var e : EXTENSIONS.entrySet()) out.append("EXT ").append(h(e.getKey())).append(' ').append(h(e.getValue())).append('\n');
        for (String p : PHRASAL) out.append("PHR ").append(h(p)).append('\n');
        int[][] sizes = {{1200, 160}, {1200, 160}, {300, 160}, {600, 50}, {160, 80}, {2500, 160}};
        for (int i = 0; i < 110; i++) {
            String d = doc(); int[] s = sizes[rnd(sizes.length)]; List<Block> blocks = sectionBlocks(d, s[0], s[1]);
            out.append("BLK ").append(h(d)).append(' ').append(s[0]).append(' ').append(s[1]).append(' ').append(blocks.size()).append('\n');
            for (Block b : blocks) out.append(b.type).append(' ').append(h(b.text)).append('\n');
        }
        for (int i = 0; i < 24; i++) {
            List<Item> items = new ArrayList<>(); int n = 1 + rnd(3);
            for (int k = 0; k < n; k++) { Map<String, String> m = new TreeMap<>(); if (rnd(2) == 0) m.put("ordinal", Integer.toString(rnd(5))); if (rnd(3) == 0) m.put("label", "label " + k); items.add(new Item("c" + k, rnd(4) == 0 ? "Message" : "source:Artifact", doc(), m)); }
            out.append("SECIN ").append(items.size()).append('\n'); for (Item it : items) out.append("ITEM ").append(h(it.id)).append(' ').append(h(it.kind)).append(' ').append(h(it.text)).append(' ').append(meta(it.meta)).append('\n');
            sectioner(out, items);
        }
        for (int i = 0; i < 130; i++) {
            List<Item> items = new ArrayList<>(); int n = 1 + rnd(7); for (int k = 0; k < n; k++) items.add(item(k)); boolean wordNet = rnd(2) == 0;
            out.append("SALIN ").append(items.size()).append(' ').append(wordNet ? 1 : 0).append('\n'); for (Item it : items) out.append("ITEM ").append(h(it.id)).append(' ').append(h(it.kind)).append(' ').append(h(it.text)).append(' ').append(meta(it.meta)).append('\n');
            salienceClerk(out, items, wordNet);
        }
        for (int i = 0; i < 80; i++) {
            LinkedHashMap<String, String> texts = new LinkedHashMap<>(); int n = 1 + rnd(12); List<String> bases = new ArrayList<>(); for (int k = 0; k < 3; k++) bases.add(prose(1 + rnd(3)));
            for (int k = 0; k < n; k++) { String t = pick(bases.toArray(new String[0])); int mode = rnd(7); if (mode == 5 || mode == 6) { String[] ws = t.split(" ", -1); int step = 2 + rnd(4); for (int w = 0; w < ws.length; w += step) ws[w] = "zz" + rnd(99); t = String.join(" ", ws); } else if (mode == 0) t = t + " extra words"; else if (mode == 1) t = t.toUpperCase(Locale.ROOT); else if (mode == 2) t = t.substring(0, Math.min(t.length(), rnd(6))); texts.put("t" + k, t); }
            Map<String, Set<String>> c = candidates(texts);
            out.append("MH ").append(texts.size()).append('\n'); for (var e : texts.entrySet()) out.append("TXT ").append(h(e.getKey())).append(' ').append(h(e.getValue())).append(' ').append(list(new TreeSet<>(c.getOrDefault(e.getKey(), Set.of())))).append('\n');
        }
        for (int i = 0; i < 200; i++) {
            List<String> ts = new ArrayList<>(); for (int k = 0; k < 4; k++) ts.add(rnd(3) == 0 ? pick(SAL_TEXTS) : prose(1 + rnd(2)));
            Map<String, Double> idf = idf(ts); int a = rnd(4), b = rnd(4);
            out.append("SIMT ").append(h(ts.get(a))).append(' ').append(h(ts.get(b))).append(' ').append(h(String.join("\u0001", ts))).append(' ').append(fbits(simText(ts.get(a), ts.get(b), idf))).append('\n');
        }
        String[] tagWords = {"Refactor", "refactoring", "refactor", "commit", "Commit ", "committed", "database", "databse", "postgres", "Postgres", "cache", "caches", "build", "builds", "x", ""};
        for (int i = 0; i < 300; i++) {
            Map<String, String> ma = new TreeMap<>(), mb = new TreeMap<>(); if (rnd(3) == 0) ma.put("conceptKey", "k" + rnd(3)); if (rnd(3) == 0) mb.put("conceptKey", "k" + rnd(3));
            if (rnd(3) == 0) ma.put("aliases", pick(tagWords) + " | " + pick(tagWords)); if (rnd(3) == 0) mb.put("aliases", pick(tagWords) + " | " + pick(tagWords));
            Item l = new Item("a", "node:NounTag", pick(tagWords), ma), r = new Item("b", "node:NounTag", pick(tagWords), mb);
            out.append("SIMG ").append(h(l.text)).append(' ').append(meta(ma)).append(' ').append(h(r.text)).append(' ').append(meta(mb)).append(' ').append(fbits(simTags(l, r))).append(' ').append(Double.doubleToRawLongBits(jaroWinkler(l.text, r.text))).append('\n');
        }
        out.append("END\n");
        System.out.print(out);
    }
}
