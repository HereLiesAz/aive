// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_analyzer_fixture.txt: the Kotlin text analysis of the programmatic noun and verb clerks,
// transcribed into Java: MemoryTextAnalyzer.kt, MemoryCodeSemantics.kt, RuleBasedMemoryLexicon.resolveVerb (MemoryLexicalSemantics.kt), the keyphrase and
// verb-list rules, ProgrammaticTagger and ProgrammaticPhraseSynthesizer (ProgrammaticMemoryClerks.kt). Every regex is the Kotlin one verbatim, on java.util.regex.
// MemoryTechnicalLexicon.kt is READ FROM THE KOTLIN SOURCE. The tagger weights and WordNet are resources the Rust crate does not load, so the analyzer runs over a
// small stand-in of each, written into the fixture itself (the WNS, WNI records and the tagger rules below), which the test rebuilds: the analyzer's own logic is
// what is compared. Run from the repository root (any JDK 21):
//   java scripts/gen-jvm-memory-analyzer-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_analyzer_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes (no non-BMP text); lists are comma-joined, "-" is empty. SplitMix64, seed 17.
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

public class gen_jvm_memory_analyzer_fixture {
    static long state = 17;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static <T> T pick(T[] xs) { return xs[rnd(xs.length)]; }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String list(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_analyzer_fixture::h).collect(Collectors.joining(",")); }
    static String meta(Map<String, String> m) { StringBuilder b = new StringBuilder().append(m.size()); for (var e : new TreeMap<>(m).entrySet()) b.append(' ').append(h(e.getKey())).append(' ').append(h(e.getValue())); return b.toString(); }
    static int fbits(float f) { return Float.floatToRawIntBits(f); }

    // ---- Kotlin text helpers
    static boolean kws(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }
    static boolean blank(String s) { for (int i = 0; i < s.length(); i++) if (!kws(s.charAt(i))) return false; return true; }
    static String ktTrim(String s) { int a = 0, b = s.length(); while (a < b && kws(s.charAt(a))) a++; while (b > a && kws(s.charAt(b - 1))) b--; return s.substring(a, b); }
    static List<String> lines(String s) { return new ArrayList<>(Arrays.asList(s.split("\r\n|\n|\r", -1))); }
    static String lower(String s) { return s.toLowerCase(Locale.ROOT); }
    static String semanticKey(String s) { return lower(ktTrim(s)).replaceAll("\\s+", " "); }
    static boolean upper(char c) { return Character.isUpperCase(c); }
    static boolean anyUpper(String s) { for (int i = 0; i < s.length(); i++) if (upper(s.charAt(i))) return true; return false; }
    static int countUpper(String s) { int n = 0; for (int i = 0; i < s.length(); i++) if (upper(s.charAt(i))) n++; return n; }
    static String take(String s, int n) { return s.substring(0, Math.min(n, s.length())); }
    static List<String> ktSplit(Pattern p, String text) { List<String> out = new ArrayList<>(); Matcher m = p.matcher(text); int from = 0; while (m.find()) { out.add(text.substring(from, m.start())); from = m.end(); } out.add(text.substring(from)); return out; }

    // ================================================================ MemoryTechnicalLexicon, from the Kotlin source
    record Term(String canonical, List<String> synonyms, List<String> broader) {}
    static final Map<String, Term> NOUNS = new HashMap<>(), VERBS = new HashMap<>();
    static final Map<String, String> ACRONYMS = new LinkedHashMap<>(), EXTENSIONS = new LinkedHashMap<>();
    static final Set<String> PHRASAL = new HashSet<>();
    static String lexSource;
    static List<String> csv(String v) { List<String> out = new ArrayList<>(); for (String p : v.split(",")) { String t = p.trim(); if (!t.isEmpty()) out.add(t); } return out; }
    static void register(Map<String, Term> map, Term t) { map.putIfAbsent(t.canonical, t); for (String s : t.synonyms) map.putIfAbsent(s, t); }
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
            register(m.group(1).equals("noun") ? NOUNS : VERBS, new Term(pos.get(0), csv(syn), csv(broader)));
        }
    }
    static Term lookup(String lemma, boolean noun) { return noun ? NOUNS.get(lemma) : VERBS.get(lemma); }

    // ================================================================ the stand-in WordNet and tagger
    record Synset(int id, boolean verb, String lexname, List<String> lemmas, List<Integer> hypernyms, List<Integer> derivations, boolean computing) {}
    static final List<Synset> SYNSETS = new ArrayList<>();
    static final Map<String, List<Integer>> NOUN_INDEX = new LinkedHashMap<>(), VERB_INDEX = new LinkedHashMap<>();
    static void ss(boolean verb, String lex, String lemmas, int[] hyper, int[] deriv, boolean computing) { SYNSETS.add(new Synset(SYNSETS.size(), verb, lex, Arrays.asList(lemmas.split("\\|")), Arrays.stream(hyper).boxed().toList(), Arrays.stream(deriv).boxed().toList(), computing)); }
    static void idx(boolean verb, String lemma, int... senses) { (verb ? VERB_INDEX : NOUN_INDEX).put(lemma, Arrays.stream(senses).boxed().toList()); }
    static void standIn() {
        ss(false, "noun.artifact", "file|document", new int[]{1}, new int[]{}, false);               // 0
        ss(false, "noun.artifact", "artifact", new int[]{}, new int[]{}, false);                    // 1
        ss(false, "noun.cognition", "cache|memory", new int[]{3}, new int[]{}, true);               // 2
        ss(false, "noun.cognition", "storage", new int[]{4}, new int[]{}, false);                   // 3
        ss(false, "noun.object", "object", new int[]{}, new int[]{}, false);                        // 4
        ss(false, "noun.animal", "bug|insect", new int[]{6}, new int[]{}, false);                   // 5
        ss(false, "noun.animal", "animal", new int[]{}, new int[]{}, false);                        // 6
        ss(false, "noun.act", "deletion|removal", new int[]{8}, new int[]{9}, false);               // 7
        ss(false, "noun.act", "act", new int[]{}, new int[]{}, false);                              // 8
        ss(true, "verb.change", "delete|erase|remove", new int[]{10}, new int[]{7}, false);         // 9
        ss(true, "verb.change", "change", new int[]{}, new int[]{}, false);                         // 10
        ss(false, "noun.communication", "message|text", new int[]{12}, new int[]{}, false);         // 11
        ss(false, "noun.communication", "communication", new int[]{}, new int[]{}, false);          // 12
        ss(false, "noun.artifact", "server", new int[]{1}, new int[]{}, true);                      // 13
        ss(true, "verb.creation", "build|make", new int[]{10}, new int[]{15}, false);               // 14
        ss(false, "noun.act", "build|construction", new int[]{8}, new int[]{14}, false);            // 15
        ss(false, "noun.person", "user", new int[]{17}, new int[]{}, false);                        // 16
        ss(false, "noun.person", "person", new int[]{}, new int[]{}, false);                        // 17
        ss(false, "noun.artifact", "database|datastore", new int[]{3}, new int[]{}, true);          // 18
        ss(false, "noun.food", "cake", new int[]{}, new int[]{}, false);                            // 19
        ss(true, "verb.consumption", "eat", new int[]{}, new int[]{}, false);                       // 20
        ss(true, "verb.change", "break", new int[]{10}, new int[]{}, false);                        // 21
        ss(false, "noun.act", "break", new int[]{8}, new int[]{21}, false);                         // 22
        ss(false, "noun.cognition", "design|plan", new int[]{3}, new int[]{}, false);               // 23
        idx(false, "file", 0, 13); idx(false, "document", 0); idx(false, "artifact", 1); idx(false, "cache", 2); idx(false, "memory", 2, 3); idx(false, "storage", 3); idx(false, "object", 4);
        idx(false, "bug", 5); idx(false, "insect", 5); idx(false, "animal", 6); idx(false, "deletion", 7); idx(false, "removal", 7); idx(false, "act", 8); idx(false, "message", 11); idx(false, "text", 11);
        idx(false, "communication", 12); idx(false, "server", 13, 16); idx(false, "build", 15); idx(false, "construction", 15); idx(false, "user", 16); idx(false, "person", 17); idx(false, "database", 18);
        idx(false, "datastore", 18); idx(false, "cake", 19); idx(false, "break", 22); idx(false, "design", 23); idx(false, "plan", 23);
        idx(true, "delete", 9); idx(true, "erase", 9); idx(true, "remove", 9); idx(true, "change", 10); idx(true, "build", 14); idx(true, "make", 14); idx(true, "eat", 20); idx(true, "break", 21);
        idx(true, "design", 23);
    }
    static final String[][] NOUN_RULES = {{"s", ""}, {"ses", "s"}, {"xes", "x"}, {"zes", "z"}, {"ches", "ch"}, {"shes", "sh"}, {"men", "man"}, {"ies", "y"}};
    static final String[][] VERB_RULES = {{"s", ""}, {"ies", "y"}, {"es", "e"}, {"es", ""}, {"ed", "e"}, {"ed", ""}, {"ing", "e"}, {"ing", ""}};
    static boolean wnContains(String lemma, boolean noun) { return (noun ? NOUN_INDEX : VERB_INDEX).containsKey(lemma); }
    static List<String> baseForms(String word, boolean noun) {
        String lw = lower(word); LinkedHashSet<String> out = new LinkedHashSet<>();
        if (noun && lw.equals("children")) out.add("child"); if (!noun && lw.equals("ran") && wnContains("run", false)) out.add("run");
        if (wnContains(lw, noun)) out.add(lw);
        for (String[] r : noun ? NOUN_RULES : VERB_RULES) if (lw.length() > r[0].length() && lw.endsWith(r[0])) { String base = lw.substring(0, lw.length() - r[0].length()) + r[1]; if (wnContains(base, noun)) out.add(base); }
        return new ArrayList<>(out);
    }
    static List<Integer> senses(String lemma, boolean noun) { List<Integer> s = (noun ? NOUN_INDEX : VERB_INDEX).get(lemma); return s == null ? List.of() : s; }
    static final Set<String> TAG_VERBS = Set.of("delete", "remove", "fix", "add", "build", "run", "merge", "deploy", "refactor", "install", "roll", "check", "update", "use", "make", "break", "fail", "restore", "revert", "commit");
    static final Set<String> TAG_ADJ = Set.of("big", "new", "old", "public", "private", "deprecated", "stale", "slow", "fast", "broken");
    static String standInTag(String w) {
        if (w.equals("CODE_TOKEN")) return "NNP";
        String l = lower(w);
        switch (l) {
            case "the": case "a": case "an": case "this": case "that": case "these": return "DT";
            case "of": case "in": case "on": case "for": case "with": case "from": case "at": case "by": case "into": case "after": case "before": return "IN";
            case "to": return "TO"; case "and": case "or": case "but": return "CC"; case "not": case "n't": case "never": case "only": return "RB";
            case "it": case "they": case "them": case "we": return "PRP"; case "is": return "VBZ"; case "was": case "were": return "VBD"; case "are": return "VBP"; case "be": return "VB"; case "been": return "VBN"; case "being": return "VBG";
            case "has": return "VBZ"; case "have": return "VBP"; case "had": return "VBD"; case "did": return "VBD"; case "does": return "VBZ"; case "will": case "can": case "should": case "must": return "MD";
            case "up": case "down": case "back": case "out": case "off": return "RP"; case "its": return "PRP$"; case "which": return "WDT";
            default:
        }
        if (w.length() == 1 && !Character.isLetterOrDigit(w.charAt(0))) return w;
        if (l.chars().allMatch(Character::isDigit)) return "CD";
        if (TAG_ADJ.contains(l)) return "JJ";
        if (TAG_VERBS.contains(l)) return "VB";
        if (l.length() > 4 && l.endsWith("ing")) return "VBG";
        if (l.length() > 3 && l.endsWith("ed")) return Math.floorMod(l.hashCode(), 2) == 0 ? "VBD" : "VBN";
        if (l.endsWith("ly") && l.length() > 4) return "RB";
        if (l.length() > 3 && l.endsWith("s") && !l.endsWith("ss")) return Character.isUpperCase(w.charAt(0)) ? "NNPS" : "NNS";
        if (Character.isUpperCase(w.charAt(0))) return "NNP";
        return "NN";
    }
    static List<String> tagWords(List<String> words) { return words.stream().map(gen_jvm_memory_analyzer_fixture::standInTag).toList(); }
    static boolean isComputing(int synset) { return SYNSETS.get(synset).computing; }

    // ================================================================ MemoryCodeSemantics
    static final String ACTION_WORDS = "create|creates|created|creating|read|reads|reading|write|writes|wrote|writing|update|updates|updated|updating|delete|deletes|deleted|deleting|remove|removes|removed|fetch|fetches|fetched|fetching|get|gets|getting|parse|parses|parsed|parsing|validate|validates|validated|validating|serialize|serializes|serialized|serializing|deserialize|deserializes|deserialized|deserializing|encode|encodes|encoded|decode|decodes|decoded|merge|merges|merged|merging|compile|compiles|compiled|compiling|build|builds|building|assemble|assembles|test|tests|tested|testing|verify|verifies|verified|verifying|deploy|deploys|deployed|deploying|release|releases|released|commit|commits|committed|committing|map|maps|mapped|mapping|filter|filters|filtered|filtering|sort|sorts|sorted|sorting|load|loads|loaded|loading|save|saves|saved|saving|persist|persists|persisted|send|sends|sent|receive|receives|received";
    static final Pattern BACKTICK = Pattern.compile("`([^`\\n]{1,160})`");
    static final Pattern DECLARATION = Pattern.compile("\\b(class|interface|object|enum|data\\s+class|fun|val|var|def|function|struct|type|const|let)\\s+([A-Za-z_$][A-Za-z0-9_$]*)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern CALL = Pattern.compile("\\b([A-Za-z_$][A-Za-z0-9_$.]*)\\s*\\(");
    static final Pattern CPATH = Pattern.compile("(?:^|\\s)([A-Za-z0-9_.-]+/)+(?:[A-Za-z0-9_.-]+)");
    static final Pattern CURL = Pattern.compile("https?://[^\\s)'\\\"]+");
    static final Pattern HTTP = Pattern.compile("\\b(GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS)\\s+([^\\s]+)?", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern SHELL_ACTION = Pattern.compile("\\b(git\\s+(?:add|commit|merge|rebase|checkout|switch|push|pull|fetch)|gradle|gradlew|mvn|npm|pnpm|yarn|cargo|pytest|test|build|deploy|release|compile|assemble)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Pattern CIDENT = Pattern.compile("\\b[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)*\\b");
    static final Pattern ACTION_WORD = Pattern.compile("\\b(" + ACTION_WORDS + ")\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static final Set<String> ACTION_TERMS = Arrays.stream(ACTION_WORDS.split("\\|")).collect(Collectors.toSet());
    static final Set<String> CONTROL_WORDS = Set.of("if", "for", "while", "when", "switch", "catch", "return", "super", "this");
    static final Pattern CAMEL_BOUNDARY = Pattern.compile("([a-z0-9])([A-Z])");
    static String normalizeAction(String value) {
        switch (lower(value)) {
            case "creates": case "created": case "creating": return "create"; case "reads": case "reading": return "read"; case "writes": case "wrote": case "writing": return "write";
            case "updates": case "updated": case "updating": return "update"; case "deletes": case "deleted": case "deleting": case "remove": case "removes": case "removed": return "delete";
            case "fetches": case "fetched": case "fetching": case "gets": case "getting": return "fetch"; case "parses": case "parsed": case "parsing": return "parse";
            case "validates": case "validated": case "validating": return "validate"; case "serializes": case "serialized": case "serializing": case "encode": case "encodes": case "encoded": return "serialize";
            case "deserializes": case "deserialized": case "deserializing": case "decode": case "decodes": case "decoded": return "deserialize"; case "merges": case "merged": case "merging": return "merge";
            case "compiles": case "compiled": case "compiling": case "build": case "builds": case "building": case "assemble": case "assembles": return "build";
            case "tests": case "tested": case "testing": case "verify": case "verifies": case "verified": case "verifying": return "test";
            case "deploys": case "deployed": case "deploying": case "release": case "releases": case "released": return "deploy"; case "commits": case "committed": case "committing": return "commit";
            case "maps": case "mapped": case "mapping": return "map"; case "filters": case "filtered": case "filtering": return "filter"; case "sorts": case "sorted": case "sorting": return "sort";
            case "loads": case "loaded": case "loading": return "load"; case "saves": case "saved": case "saving": case "persist": case "persists": case "persisted": return "persist";
            case "send": case "sends": case "sent": return "send"; case "receive": case "receives": case "received": return "receive"; default: return lower(value);
        }
    }
    static List<String> identifierTerms(String id) {
        String expanded = id.replace('.', ' ').replace('/', ' ').replace('-', ' ').replace('_', ' ');
        expanded = lower(CAMEL_BOUNDARY.matcher(expanded).replaceAll("$1 $2"));
        List<String> out = new ArrayList<>(); for (String p : ktSplit(Pattern.compile("\\s+"), expanded)) { String t = ktTrim(p); if (t.length() > 1) out.add(t); } return out;
    }
    static boolean looksCodeLike(String v) { return anyUpper(v) || v.indexOf('_') >= 0 || v.indexOf('.') >= 0 || v.endsWith("Id") || v.endsWith("DTO"); }
    record Hints(List<String> nouns, List<String> verbs) {}
    static Hints hints(String text) {
        if (blank(text)) return new Hints(List.of(), List.of());
        LinkedHashSet<String> nouns = new LinkedHashSet<>(), verbs = new LinkedHashSet<>(); Matcher m;
        m = BACKTICK.matcher(text); while (m.find()) { String t = ktTrim(m.group(1)); if (!t.isEmpty()) nouns.add(t); }
        m = DECLARATION.matcher(text); while (m.find()) { String t = ktTrim(m.group(2)); if (!t.isEmpty()) nouns.add(t); }
        m = CALL.matcher(text); while (m.find()) { String c = ktTrim(m.group(1)); if (c.isEmpty() || CONTROL_WORDS.contains(c)) continue; nouns.add(c); for (String t : identifierTerms(c)) if (ACTION_TERMS.contains(t)) verbs.add(normalizeAction(t)); }
        m = CPATH.matcher(text); while (m.find()) { String t = ktTrim(m.group()); if (!t.isEmpty()) nouns.add(t); }
        m = CURL.matcher(text); while (m.find()) nouns.add(m.group());
        m = HTTP.matcher(text); while (m.find()) { verbs.add(lower(m.group(1))); String g = m.group(2) == null ? "" : ktTrim(m.group(2)); if (!g.isEmpty()) nouns.add(g); }
        m = SHELL_ACTION.matcher(text); while (m.find()) { String a = normalizeAction(m.group(1)); if (!a.isEmpty()) verbs.add(a); }
        m = CIDENT.matcher(text); while (m.find()) { String id = m.group(); if (!looksCodeLike(id)) continue; nouns.add(id); for (String t : identifierTerms(id)) if (ACTION_TERMS.contains(t)) verbs.add(normalizeAction(t)); }
        m = ACTION_WORD.matcher(lower(text)); while (m.find()) { String a = normalizeAction(m.group()); if (!a.isEmpty()) verbs.add(a); }
        return new Hints(nouns.stream().filter(s -> !blank(s)).limit(64).toList(), verbs.stream().filter(s -> !blank(s)).limit(64).toList());
    }

    // ================================================================ RuleBasedMemoryLexicon.resolveVerb and the keyphrase rules
    static final Map<String, String> ACTION_NORM = Map.ofEntries(Map.entry("wrote", "write"), Map.entry("written", "write"), Map.entry("sent", "send"), Map.entry("built", "build"), Map.entry("ran", "run"), Map.entry("read", "read"), Map.entry("saved", "persist"), Map.entry("saving", "persist"), Map.entry("saves", "persist"), Map.entry("persisted", "persist"), Map.entry("persists", "persist"), Map.entry("removed", "delete"), Map.entry("removes", "delete"), Map.entry("deleted", "delete"), Map.entry("deletes", "delete"), Map.entry("fetched", "fetch"), Map.entry("fetches", "fetch"), Map.entry("got", "fetch"), Map.entry("gets", "fetch"), Map.entry("verified", "verify"), Map.entry("verifies", "verify"));
    static final Set<String> CANON = Set.of("create", "build", "compile", "assemble", "generate", "read", "fetch", "load", "receive", "download", "write", "update", "save", "persist", "serialize", "upload", "send", "delete", "remove", "parse", "deserialize", "decode", "encode", "map", "filter", "sort", "transform", "validate", "test", "verify", "lint", "check", "merge", "commit", "checkout", "rebase", "push", "pull", "deploy", "release", "run");
    static final String[][] DETACH = {{"ies", "y"}, {"es", "e"}, {"es", ""}, {"ed", "e"}, {"ed", ""}, {"ing", "e"}, {"ing", ""}, {"s", ""}};
    static String lexicalToken(String word) { String l = lower(ktTrim(word)); int a = 0, b = l.length(); while (a < b && !(Character.isLetterOrDigit(l.charAt(a)) || l.charAt(a) == '_' || l.charAt(a) == '-')) a++; while (b > a && !(Character.isLetterOrDigit(l.charAt(b - 1)) || l.charAt(b - 1) == '_' || l.charAt(b - 1) == '-')) b--; String t = l.substring(a, b); return blank(t) ? null : t; }
    static String resolveVerb(String word) {
        String n = lexicalToken(word); if (n == null) return null; String lower = semanticKey(n);
        if (ACTION_NORM.containsKey(lower)) return ACTION_NORM.get(lower); if (CANON.contains(lower)) return lower;
        for (String[] r : DETACH) if (lower.length() > r[0].length() + 1 && lower.endsWith(r[0])) { String c = lower.substring(0, lower.length() - r[0].length()) + r[1]; if (CANON.contains(c)) return c; }
        return null;
    }
    static final Pattern WORD = Pattern.compile("[A-Za-z][A-Za-z0-9_'-]*");
    static final Pattern PHRASE_BOUNDARY = Pattern.compile("[.,;:!?()\\[\\]{}\"`\\n]+");
    static final Set<String> STOPWORDS = Set.of("a", "an", "the", "of", "to", "in", "on", "at", "for", "with", "and", "or", "is", "are", "was", "were", "be", "been", "being", "by", "as", "it", "its", "that", "this", "these", "those", "from", "into", "than", "then", "so", "not", "no", "do", "does", "did", "has", "have", "had", "will", "would", "can", "could", "should", "may", "might", "must", "we", "you", "i", "they", "he", "she", "them", "our", "your", "their", "my", "me", "us", "if", "but", "also", "just", "only", "very", "any", "all", "each", "some", "more", "most", "other", "such", "about", "over", "under", "after", "before", "when", "where", "which", "who", "what", "why", "how", "there", "here", "now", "still", "yet", "via", "per", "out", "up", "down", "off");
    static final Set<String> GENERAL_VERBS = Set.of("add", "change", "move", "rename", "refactor", "configure", "install", "uninstall", "migrate", "implement", "replace", "investigate", "debug", "document", "review", "approve", "reject", "decide", "prefer", "choose", "fix", "fail", "break", "require", "use", "need", "enable", "disable", "open", "close", "start", "stop", "restart", "retry", "revert", "restore", "split", "combine", "extract", "inline", "export", "import", "measure", "benchmark", "profile", "train", "quantize", "download", "upload", "sign", "verify", "report");
    static final Map<String, String> GENERAL_FORMS = Map.of("broke", "break", "broken", "break", "chose", "choose", "chosen", "choose", "made", "make", "found", "find", "kept", "keep", "left", "leave", "began", "start");
    static final String[][] GDETACH = {{"ies", "y"}, {"ed", "e"}, {"ed", ""}, {"ing", "e"}, {"ing", ""}, {"es", ""}, {"s", ""}};
    static String generalVerbLemma(String word) {
        String l = lower(word); if (GENERAL_VERBS.contains(l)) return l; if (GENERAL_FORMS.containsKey(l)) return GENERAL_FORMS.get(l);
        for (String[] r : GDETACH) if (l.length() > r[0].length() + 2 && l.endsWith(r[0])) { String c = l.substring(0, l.length() - r[0].length()) + r[1]; if (GENERAL_VERBS.contains(c)) return c; }
        return null;
    }
    static List<String> keyphrases(String text, int max) {
        List<List<String>> phrases = new ArrayList<>();
        for (String fragment : ktSplit(PHRASE_BOUNDARY, text)) {
            List<String> run = new ArrayList<>(); Matcher m = WORD.matcher(fragment);
            while (m.find()) {
                String word = m.group(), l = lower(word);
                boolean boundary = STOPWORDS.contains(l) || word.length() < 3 || generalVerbLemma(word) != null || resolveVerb(word) != null;
                if (boundary) { if (!run.isEmpty()) phrases.add(run); run = new ArrayList<>(); } else { run.add(word); if (run.size() == 3) { phrases.add(run); run = new ArrayList<>(); } }
            }
            if (!run.isEmpty()) phrases.add(run);
        }
        if (phrases.isEmpty()) return List.of();
        Map<String, Integer> frequency = new HashMap<>(), degree = new HashMap<>();
        for (List<String> p : phrases) for (String w : p) { String k = lower(w); frequency.merge(k, 1, Integer::sum); degree.merge(k, p.size(), Integer::sum); }
        List<Object[]> scored = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (List<String> p : phrases) { double sum = 0; for (String w : p) sum += (double) degree.get(lower(w)) / frequency.get(lower(w)); String j = String.join(" ", p); if (seen.add(lower(j))) scored.add(new Object[]{j, sum}); }
        scored.sort((a, b) -> Double.compare((Double) b[1], (Double) a[1]));
        return scored.stream().limit(max).map(a -> (String) a[0]).toList();
    }
    static List<String> nounTags(String text) {
        List<String> all = new ArrayList<>(); for (String n : hints(text).nouns) { String t = ktTrim(n); if (t.length() >= 2 && t.length() <= 80) all.add(t); } all.addAll(keyphrases(text, 6));
        Set<String> seen = new HashSet<>(); List<String> out = new ArrayList<>(); for (String t : all) if (seen.add(semanticKey(t))) out.add(t); return out;
    }
    static List<String> verbTags(String text) {
        List<String> all = new ArrayList<>(hints(text).verbs); Matcher m = WORD.matcher(text);
        while (m.find()) { String l = resolveVerb(m.group()); if (l == null) l = generalVerbLemma(m.group()); if (l != null) all.add(l); }
        return all.stream().map(gen_jvm_memory_analyzer_fixture::lower).distinct().toList();
    }
    static double keyphraseImportance(String text, List<Integer> sections, int count) {
        if (sections.isEmpty()) return 0.0; double spread = (double) new HashSet<>(sections).size() / Math.max(count, 1);
        double casing = (anyUpper(text) || text.indexOf('_') >= 0 || text.indexOf('.') >= 0 || text.indexOf('/') >= 0) ? 0.5 : 0.0;
        double position = Math.log(Math.log(3.0 + Collections.min(sections))); return (spread + casing) / position;
    }
    static final Pattern TECH_PATH = Pattern.compile("(?:^|\\s)([A-Za-z0-9_.-]+/)+(?:[A-Za-z0-9_.-]+)");
    static final Pattern TECH_ID = Pattern.compile("\\b(?:[a-z]+[A-Z][A-Za-z0-9]*|[A-Za-z][A-Za-z0-9]*_[A-Za-z0-9_]+)\\b");
    static final Pattern TECH_CMD = Pattern.compile("\\b(?:git|gradle|gradlew|mvn|npm|pnpm|yarn|cargo|pytest|GET|POST|PUT|PATCH|DELETE)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    static boolean technical(String t) { String l = lower(t); return t.indexOf('`') >= 0 || t.indexOf('(') >= 0 || t.indexOf('{') >= 0 || t.contains("::") || l.contains("http://") || l.contains("https://") || TECH_PATH.matcher(t).find() || TECH_ID.matcher(t).find() || TECH_CMD.matcher(t).find(); }

    // ================================================================ MemoryTextAnalyzer
    enum CK { Entity, Action }
    record Concept(String key, String text, CK kind, List<String> aliases, String impliedBy, boolean negated, float confidence, String sense) {
        static Concept of(String key, String text, CK kind) { return new Concept(key, text, kind, List.of(), null, false, 1f, null); }
        Concept text(String t) { return new Concept(key, t, kind, aliases, impliedBy, negated, confidence, sense); }
        Concept key(String k) { return new Concept(k, text, kind, aliases, impliedBy, negated, confidence, sense); }
        Concept neg() { return new Concept(key, text, kind, aliases, impliedBy, true, confidence, sense); }
        Concept implied(String by) { return new Concept(key, text, kind, aliases, by, negated, confidence, sense); }
        Concept conf(float c) { return new Concept(key, text, kind, aliases, impliedBy, negated, c, sense); }
        Concept aliases(List<String> a) { return new Concept(key, text, kind, a, impliedBy, negated, confidence, sense); }
        Concept sense(String s) { return new Concept(key, text, kind, aliases, impliedBy, negated, confidence, s); }
    }
    record VerbObject(String actionKey, String entityKey, String text, String span, boolean negated, String sentence) {}
    record Analysis(List<Concept> concepts, List<VerbObject> verbObjects) {}
    enum TK { Word, Code, Url, Ref, Path, Hash, Flag, Version, Task, Number, Punct }
    record Tok(String text, TK kind, int start, int end) { boolean masked() { return kind != TK.Word && kind != TK.Number && kind != TK.Punct && kind != TK.Version; } }
    record Sentence(String source, List<Tok> tokens) {}
    record Chunk(int start, int end, Concept concept, boolean plural, boolean code, boolean subject) { Chunk withSubject(boolean s) { return new Chunk(start, end, concept, plural, code, s); } Chunk span(int s, int e) { return new Chunk(s, e, concept, plural, code, subject); } }
    record VerbHit(int start, int end, Concept concept, String tag) {}

    static final TK[] TOKEN_KINDS = {TK.Code, TK.Url, TK.Ref, TK.Task, TK.Path, TK.Version, TK.Hash, TK.Flag, TK.Code, TK.Code, TK.Word, TK.Number};
    static Pattern TOKEN;
    static final Pattern CLITIC = Pattern.compile("[a-z]+'(s|re|ll|ve|m|d)");
    static final Pattern PARAGRAPH = Pattern.compile("\\n\\s*\\n");
    static final Pattern LINE_ENDS_UNIT = Pattern.compile("[.!?:]\\s*$|^\\s*(?:[-*+]|\\d+[.)])\\s|^#");
    static final Pattern LIST_ITEM = Pattern.compile("^\\s*(?:[-*+]|\\d+[.)])\\s|^\\s*#|^\\s*[A-Z]");
    static final Pattern MARKDOWN_PREFIX = Pattern.compile("^\\s*(?:#{1,6}\\s+|[-*+]\\s+|\\d+[.)]\\s+|>\\s*)");
    static final Pattern STACK_FRAME = Pattern.compile("^\\s+at\\s+[\\w$.<>]+\\(|^\\s*File \".*\", line \\d+|^\\s*Caused by:|^\\s*\\.\\.\\. \\d+ more");
    static final Pattern EXCEPTION_NAME = Pattern.compile("\\b[A-Z][\\w$]*(?:Exception|Error)\\b");
    static final Pattern PATH_LIKE = Pattern.compile("(?:[\\w.@-]+/)+[\\w.@-]+|[\\w-]+\\.[A-Za-z]{1,10}");
    static final Pattern GITHUB = Pattern.compile("github\\.com/([\\w.-]+)/([\\w.-]+?)(?:\\.git)?(?:/(pull|issues)/(\\d+))?(?:[/?#]|$)");
    static final Pattern ACRONYM_DEFINITION = Pattern.compile("([A-Za-z][\\w-]*(?:\\s+[\\w-]+){0,9})\\s*\\(([A-Za-z][A-Za-z0-9-]{1,9})\\)");
    static final Pattern NOMINAL_SUFFIX = Pattern.compile("(tion|sion|ment|ance|ence|ure|al)$");
    static final Pattern PLURAL_ACRONYM = Pattern.compile("[A-Z]{2,6}s");
    static final Pattern IDENTIFIER_BOUNDARY = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|[_\\-.$]+");
    static final Set<String> SENTENCE_PUNCT = Set.of(".", "!", "?"), CLAUSE_PUNCT = Set.of(",", ";", ":", "(", ")");
    static final Set<String> CLAUSE_WORDS = Set.of("but", "however", "although", "though", "whereas", "while", "because", "so", "which", "that");
    static final Set<String> ABBREVIATIONS = Set.of("e.g", "i.e", "etc", "vs", "approx", "cf", "fig", "no", "mr", "mrs", "dr", "st", "jr", "sr", "inc", "ltd", "eg", "ie", "al");
    static final Set<String> NEGATION_TRIGGERS = Set.of("not", "n't", "never", "no", "cannot", "without", "neither", "nor");
    static final Set<String> PARTICLES = Set.of("up", "down", "out", "back", "off", "over", "in", "on", "away", "through", "around");
    static final Set<String> DETERMINERS = Set.of("DT", "PDT", "PRP$", "WP$", "POS");
    static final Set<String> HAVE_FORMS = Set.of("has", "have", "had", "having", "'ve"), BE_FORMS = Set.of("is", "was", "were", "are", "be", "been", "being", "got", "gets", "get", "'s", "'re");
    static final Set<String> RESOLVABLE_PRONOUNS = Set.of("it", "them", "they");
    static final Set<String> AUXILIARY_VERBS = Set.of("be", "have", "do", "will", "shall", "may", "might", "must", "can", "could", "would", "should", "let", "seem", "become");
    static final Set<String> LIGHT_VERBS = Set.of("get", "go", "come", "want", "try", "need", "keep", "start", "stop", "help");
    static final Set<String> STOP_NOUNS = Set.of("thing", "things", "way", "lot", "bit", "something", "anything", "nothing", "everything", "stuff", "one", "ones", "time", "kind", "sort", "part", "case", "point");
    static final Set<String> ABSTRACT_TOPS = Set.of("entity", "physical entity", "abstraction", "abstract entity", "object", "whole", "thing", "act", "event", "psychological feature", "attribute", "measure", "group", "relation", "communication", "state", "matter", "artifact", "instrumentality", "human action", "change", "cognition", "content", "location");
    static final Set<String> NON_TECH_LEX = Set.of("noun.animal", "noun.plant", "noun.food", "noun.body", "noun.person", "noun.feeling", "noun.motive", "verb.body", "verb.consumption", "verb.emotion", "verb.weather");
    static final String[][] JARGON = {{"ing", ""}, {"ing", "e"}, {"ed", ""}, {"ed", "e"}, {"es", ""}, {"s", ""}};

    static void initToken() {
        List<String> ext = new ArrayList<>(EXTENSIONS.keySet()); ext.sort((a, b) -> Integer.compare(b.length(), a.length()));
        TOKEN = Pattern.compile(String.join("|", List.of("(`[^`\\n]+`)", "(https?://[^\\s<>\"'`]+)", "((?:[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)?#\\d+\\b)", "((?<![\\w:]):[A-Za-z][\\w-]*(?::[A-Za-z][\\w-]*)+)",
            "((?:~|\\.{1,2})?/?(?:[\\w.@-]+/)+[\\w.@-]*[\\w@-]|\\b[\\w-]+\\.(?:" + String.join("|", ext) + ")\\b)", "(\\bv?\\d+\\.\\d+(?:\\.\\d+){1,3}(?:-[\\w.]+)?\\b|\\bv\\d+(?:\\.\\d+)?\\b)", "(\\b[0-9a-f]{7,40}\\b)", "((?<!\\S)--?[A-Za-z][\\w-]*)",
            "([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+(?:\\(\\))?|[A-Za-z_$][\\w$]*\\(\\))", "(\\b[a-z]+[A-Z][\\w]*\\b|\\b[A-Z][a-z0-9]+[A-Z][\\w]*\\b|\\b[A-Z]\\w*(?:Exception|Error)\\b|\\b[A-Za-z][A-Za-z0-9]*_[\\w]+\\b)", "([A-Za-z]+(?:-[A-Za-z]+)*(?:'[A-Za-z]+)?)", "(\\d+(?:[.,]\\d+)?%?)", "([^\\s\\w])")));
    }

    static class Collector {
        final LinkedHashMap<String, Concept> byKey = new LinkedHashMap<>();
        void add(Concept c) {
            Concept existing = byKey.get(c.key);
            if (existing == null) { byKey.put(c.key, c); return; }
            Concept keep = existing.impliedBy != null && c.impliedBy == null ? c : existing;
            List<String> aliases = Stream.concat(existing.aliases.stream(), c.aliases.stream()).distinct().filter(a -> !a.equals(lower(keep.text))).toList();
            byKey.put(c.key, new Concept(keep.key, keep.text, keep.kind, aliases, keep.impliedBy, keep.negated, Math.max(existing.confidence, c.confidence), keep.sense));
        }
    }

    static Analysis analyze(String text) {
        if (blank(text)) return new Analysis(List.of(), List.of());
        Collector out = new Collector(); String[] sep = separateCode(text); String prose = sep[0], code = sep[1];
        if (!blank(code)) {
            Hints hs = hints(code);
            for (String n : hs.nouns) { String t = ktTrim(n); if (t.length() >= 2 && t.length() <= 80) codeEntity(t, out); }
            for (String a : hs.verbs) out.add(new Concept("v:" + a, a, CK.Action, List.of(), "Identifier", false, 0.6f, null));
            Matcher m = EXCEPTION_NAME.matcher(code); while (m.find()) codeEntity(m.group(), out);
        }
        List<Sentence> sentences = sentences(prose);
        boolean technical = !blank(code) || technical(prose) || sentences.stream().anyMatch(s -> s.tokens.stream().anyMatch(t -> t.kind != TK.Word && t.kind != TK.Number && t.kind != TK.Punct));
        Map<String, String> acronyms = definedAcronyms(prose);
        ArrayDeque<List<Chunk>> history = new ArrayDeque<>(); Map<String, Integer> mentions = new HashMap<>(); LinkedHashMap<String, VerbObject> pairs = new LinkedHashMap<>();
        for (Sentence sentence : sentences) {
            List<String> tags = tagToks(sentence.tokens);
            List<Chunk> chunks = nounPhrases(sentence, tags, technical, acronyms, out);
            for (Chunk c : chunks) mentions.merge(c.concept.key, 1, Integer::sum);
            int firstVerb = -1; for (int i = 0; i < tags.size(); i++) if (tags.get(i).startsWith("VB")) { firstVerb = i; break; }
            final int fv = firstVerb; List<Chunk> subjects = chunks.stream().filter(c -> fv < 0 || c.end <= fv).toList();
            for (VerbHit verb : verbs(sentence, tags, chunks, technical, out)) {
                Chunk obj = objectOf(verb, sentence, tags, chunks);
                if (obj == null) obj = pronounObject(verb, sentence, tags, chunks, subjects, history, mentions);
                if (obj == null) obj = passiveSubject(verb, sentence, tags, chunks);
                if (obj != null) {
                    String t = verb.concept.text + " " + obj.concept.text; int start = Math.min(verb.start, obj.start), end = Math.max(verb.end, obj.end);
                    String span = sentence.source.substring(sentence.tokens.get(start).start, sentence.tokens.get(end - 1).end);
                    pairs.putIfAbsent(verb.concept.key + "|" + obj.concept.key, new VerbObject(verb.concept.key, obj.concept.key, t, span, verb.concept.negated, sentence.source.substring(sentence.tokens.get(0).start, sentence.tokens.get(sentence.tokens.size() - 1).end)));
                }
            }
            history.addLast(chunks.stream().map(c -> c.withSubject(subjects.contains(c))).toList());
            if (history.size() > 3) history.removeFirst();
        }
        return new Analysis(new ArrayList<>(out.byKey.values()), new ArrayList<>(pairs.values()));
    }
    static String[] separateCode(String text) {
        StringBuilder prose = new StringBuilder(), code = new StringBuilder(); String[] fence = {null};
        for (String line : lines(text)) {
            String trimmed = ktTrim(line);
            if (fence[0] != null) { if (trimmed.startsWith(fence[0])) fence[0] = null; else code.append(line).append('\n'); }
            else if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) { fence[0] = take(trimmed, 3); prose.append('\n'); }
            else if (STACK_FRAME.matcher(line).find()) code.append(line).append('\n');
            else prose.append(MARKDOWN_PREFIX.matcher(line).replaceAll("")).append('\n');
        }
        return new String[]{prose.toString(), code.toString()};
    }
    static List<Sentence> sentences(String prose) {
        List<Sentence> out = new ArrayList<>();
        for (String paragraph : ktSplit(PARAGRAPH, prose)) {
            List<String> units = new ArrayList<>();
            for (String line : lines(paragraph)) {
                if (blank(line)) continue; String previous = units.isEmpty() ? null : units.get(units.size() - 1);
                boolean joins = previous != null && !LINE_ENDS_UNIT.matcher(previous).find() && !LIST_ITEM.matcher(line).find();
                if (joins) units.set(units.size() - 1, previous + " " + ktTrim(line)); else units.add(ktTrim(line));
            }
            for (String unit : units) {
                List<Tok> tokens = tokenize(unit); int from = 0;
                for (int i = 0; i < tokens.size(); i++) {
                    Tok tok = tokens.get(i);
                    boolean ends = tok.kind == TK.Punct && SENTENCE_PUNCT.contains(tok.text) && !(tok.text.equals(".") && i > 0 && ABBREVIATIONS.contains(lower(tokens.get(i - 1).text)));
                    if (ends) { if (i + 1 > from) out.add(new Sentence(unit, tokens.subList(from, i + 1))); from = i + 1; }
                }
                if (from < tokens.size()) out.add(new Sentence(unit, tokens.subList(from, tokens.size())));
            }
        }
        return out.stream().filter(s -> s.tokens.stream().anyMatch(t -> t.kind != TK.Punct)).toList();
    }
    static List<Tok> tokenize(String text) {
        List<Tok> out = new ArrayList<>(); Matcher m = TOKEN.matcher(text);
        outer:
        while (m.find()) {
            TK kind = TK.Punct; for (int i = 0; i < TOKEN_KINDS.length; i++) if (m.group(i + 1) != null) { kind = TOKEN_KINDS[i]; break; }
            String value = m.group(); int end = m.end();
            switch (kind) {
                case Code: if (value.startsWith("`")) { int a = 0, b = value.length(); while (a < b && value.charAt(a) == '`') a++; while (b > a && value.charAt(b - 1) == '`') b--; value = ktTrim(value.substring(a, b)); } break;
                case Url: case Path: { int b = value.length(); while (b > 0 && ".,;:!?)".indexOf(value.charAt(b - 1)) >= 0) b--; end -= value.length() - b; value = value.substring(0, b); break; }
                case Hash: { boolean d = false, l = false; for (char c : value.toCharArray()) { if (Character.isDigit(c)) d = true; if (Character.isLetter(c)) l = true; } if (!d || !l) { out.add(new Tok(value, TK.Word, m.start(), end)); continue outer; } break; }
                case Word: {
                    String lw = lower(value); int split;
                    if (lw.endsWith("n't") && lw.length() > 3) split = (lw.equals("can't") || lw.equals("won't")) ? 2 : value.length() - 3; else if (CLITIC.matcher(lw).matches()) split = value.lastIndexOf('\''); else split = -1;
                    if (split > 0) { int first = m.start(); out.add(new Tok(value.substring(0, split), TK.Word, first, first + split)); out.add(new Tok(value.substring(split), TK.Word, first + split, end)); continue outer; }
                    break;
                }
                default:
            }
            if (!value.isEmpty()) out.add(new Tok(value, kind, m.start(), end));
        }
        return out;
    }
    static List<String> tagToks(List<Tok> tokens) {
        List<String> words = tokens.stream().map(t -> t.masked() ? "CODE_TOKEN" : t.text).toList(); List<String> tags = tagWords(words); List<String> out = new ArrayList<>();
        for (int i = 0; i < tags.size(); i++) out.add(tokens.get(i).masked() ? "NNP" : tags.get(i)); return out;
    }
    static boolean isNominal(String tag, Tok tok) { return tok.masked() || tag.equals("NN") || tag.equals("NNS") || tag.equals("NNP") || tag.equals("NNPS") || tag.equals("FW"); }
    static boolean isModifier(String tag, Tok tok) { return tok.kind == TK.Word && (tag.equals("JJ") || tag.equals("JJR") || tag.equals("JJS") || tag.equals("VBG") || tag.equals("VBN")); }
    static List<Chunk> nounPhrases(Sentence sentence, List<String> tags, boolean technical, Map<String, String> acronyms, Collector out) {
        List<Tok> tokens = sentence.tokens; List<Chunk> chunks = new ArrayList<>(); int i = 0;
        while (i < tokens.size()) {
            if (!isNominal(tags.get(i), tokens.get(i)) && !isModifier(tags.get(i), tokens.get(i))) { i++; continue; }
            int j = i; while (j < tokens.size() && (isNominal(tags.get(j), tokens.get(j)) || isModifier(tags.get(j), tokens.get(j)))) j++;
            int head = j - 1; while (head >= i && !isNominal(tags.get(head), tokens.get(head))) head--;
            if (head < i) { i = j; continue; }
            Chunk c = chunkAt(i, head, tokens, tags, technical, acronyms, out); if (c != null) chunks.add(c); i = j;
        }
        return chunks;
    }
    static String acronymStem(String word) {
        String stem = PLURAL_ACRONYM.matcher(word).matches() ? word.substring(0, word.length() - 1) : word;
        boolean allLd = stem.chars().allMatch(Character::isLetterOrDigit);
        return ((stem.length() >= 2 && stem.length() <= 6 && countUpper(stem) >= 2 && allLd) || (stem.length() <= 6 && ACRONYMS.containsKey(lower(stem)))) ? stem : null;
    }
    static String display(Tok tok, String tag) { return tag.equals("NNP") || tag.equals("NNPS") || tok.masked() ? tok.text : lower(tok.text); }
    static String nounLemma(String word, boolean plural) {
        if (!plural) return anyUpper(word) && anyUpper(word.substring(1)) ? word : lower(word);
        List<String> b = baseForms(word, true); if (!b.isEmpty()) return b.get(0);
        String l = lower(word); return l.endsWith("s") && !l.endsWith("ss") ? l.substring(0, l.length() - 1) : l;
    }
    static boolean isKnownNoun(String phrase) { return lookup(phrase, true) != null || wnContains(phrase, true); }
    static Chunk chunkAt(int from, int head, List<Tok> tokens, List<String> tags, boolean technical, Map<String, String> acronyms, Collector out) {
        Tok headTok = tokens.get(head);
        if (headTok.masked()) { Concept c = codeToken(headTok, tokens, head, out); if (c == null) return null; return new Chunk(head, head + 1, c, false, true, false); }
        int compoundStart = head; while (compoundStart > from && head - compoundStart < 3 && isNominal(tags.get(compoundStart - 1), tokens.get(compoundStart - 1))) compoundStart--;
        boolean plural = tags.get(head).equals("NNS") || tags.get(head).equals("NNPS"); String headLemma = nounLemma(headTok.text, plural);
        List<String> words = new ArrayList<>(); for (int k = compoundStart; k < head; k++) words.add(display(tokens.get(k), tags.get(k))); words.add(headLemma);
        if (compoundStart > from && tags.get(compoundStart - 1).startsWith("JJ")) {
            List<String> with = new ArrayList<>(); with.add(lower(tokens.get(compoundStart - 1).text)); with.addAll(words);
            if (isKnownNoun(lower(String.join(" ", with)))) { words = with; compoundStart--; }
        }
        if (words.stream().anyMatch(STOP_NOUNS::contains) && words.size() == 1) return null;
        String phrase = String.join(" ", words); int start = compoundStart;
        Concept concept = words.size() == 1 && acronymStem(headTok.text) != null ? acronym(acronymStem(headTok.text), acronyms, technical, out) : nounConcept(phrase, technical, out);
        if (words.size() > 1 && concept.sense == null) {
            Concept hc = resolveNoun(lower(headLemma), technical);
            if (hc != null && !STOP_NOUNS.contains(lower(headLemma))) out.add(hc.implied("CompoundHead").conf(Math.min(hc.confidence, 0.6f)));
        }
        return new Chunk(start, head + 1, concept, plural, false, false);
    }
    static Concept nounConcept(String phrase, boolean technical, Collector out) {
        String l = lower(phrase); Concept resolved = resolveNoun(l, technical);
        Concept concept = resolved != null ? resolved.text(resolved.sense != null && resolved.sense.startsWith("tech:") ? resolved.text : phrase) : new Concept("n:" + l, phrase, CK.Entity, List.of(), null, false, 0.8f, null);
        out.add(concept); if (resolved != null) for (Concept b : broaderOf(resolved, l, technical, CK.Entity)) out.add(b); return concept;
    }
    static Concept acronym(String surface, Map<String, String> defined, boolean technical, Collector out) {
        String l = lower(surface); String expansion = defined.get(l); if (expansion == null) expansion = ACRONYMS.get(l);
        if (expansion == null || expansion.equals(l)) {
            Concept r = resolveNoun(l, technical); Concept c = r != null ? r.text(surface) : new Concept("n:" + l, surface, CK.Entity, List.of(), null, false, 0.8f, null); out.add(c); return c;
        }
        Concept resolved = resolveNoun(expansion, technical); final String ex = expansion;
        List<String> a = new ArrayList<>(); a.add(ex); if (resolved != null) a.addAll(resolved.aliases);
        Concept c = new Concept(resolved != null ? resolved.key : "n:" + ex, surface, CK.Entity, a.stream().distinct().filter(x -> !x.equals(l)).toList(), null, false, 0.9f, resolved != null ? resolved.sense : null);
        out.add(c); return c;
    }
    static Concept resolveNoun(String lemma, boolean technical) { return resolve(lemma, true, technical, CK.Entity); }
    static Concept resolve(String lemma, boolean noun, boolean technical, CK kind) {
        String prefix = kind == CK.Entity ? "n" : "v"; Term term = lookup(lemma, noun);
        if (term != null) { List<String> a = new ArrayList<>(); a.add(lemma); a.addAll(term.synonyms); return new Concept(prefix + ":" + term.canonical, term.canonical, kind, a.stream().distinct().filter(x -> !x.equals(term.canonical)).toList(), null, false, 0.95f, "tech:" + term.canonical); }
        Object[] sense = chooseSense(lemma, noun, technical); if (sense == null) return null; int synset = (Integer) sense[0]; float conf = (Float) sense[1];
        return new Concept(prefix + "#" + synset, lemma, kind, SYNSETS.get(synset).lemmas.stream().filter(x -> !x.equals(lemma) && x.length() <= 30).limit(5).toList(), null, false, conf, "wn:" + synset);
    }
    static Object[] chooseSense(String lemma, boolean noun, boolean technical) {
        List<Integer> senses = senses(lemma, noun); if (senses.isEmpty()) return null;
        if (technical) {
            for (int k = 0; k < Math.min(6, senses.size()); k++) if (isComputing(senses.get(k))) return new Object[]{senses.get(k), 0.85f};
            Integer plausible = null; for (int s : senses) if (!NON_TECH_LEX.contains(SYNSETS.get(s).lexname)) { plausible = s; break; }
            if (plausible == null) return null; return new Object[]{plausible, senses.size() == 1 ? 0.8f : 0.6f};
        }
        return new Object[]{senses.get(0), senses.size() == 1 ? 0.85f : 0.6f};
    }
    static List<Concept> broaderOf(Concept concept, String lemma, boolean technical, CK kind) {
        String prefix = kind == CK.Entity ? "n" : "v"; String sense = concept.sense; if (sense == null) return List.of();
        if (sense.startsWith("tech:")) {
            boolean noun = kind == CK.Entity; Term t = lookup(lemma, noun); if (t == null) return List.of(); List<Concept> out = new ArrayList<>();
            for (String b : t.broader) { Term bt = lookup(b, noun); String key = bt != null ? prefix + ":" + bt.canonical : prefix + ":" + b; out.add(new Concept(key, b, kind, List.of(), "Broader", false, 0.6f, null)); } return out;
        }
        if (concept.confidence < 0.75f) return List.of();
        int synset; try { synset = Integer.parseInt(sense.substring(3)); } catch (NumberFormatException e) { return List.of(); }
        List<Concept> out = new ArrayList<>(); List<Integer> hy = SYNSETS.get(synset).hypernyms;
        for (int k = 0; k < Math.min(2, hy.size()); k++) { int hypernym = hy.get(k); String name = SYNSETS.get(hypernym).lemmas.get(0); if (ABSTRACT_TOPS.contains(name)) continue; out.add(new Concept(prefix + "#" + hypernym, name, kind, List.of(), "Broader", false, 0.55f, "wn:" + hypernym)); }
        if (!technical && out.isEmpty()) return List.of(); return out;
    }
    static Concept codeToken(Tok tok, List<Tok> tokens, int index, Collector out) {
        List<String> previous = new ArrayList<>(); for (int k = index - 1; k >= Math.max(0, index - 2); k--) previous.add(lower(tokens.get(k).text));
        switch (tok.kind) {
            case Url: return url(tok.text, out);
            case Ref: {
                String label = null; String first = previous.isEmpty() ? null : previous.get(0);
                if ((first != null && (first.equals("pr") || first.equals("mr"))) || (previous.size() >= 2 && previous.get(0).equals("request") && previous.get(1).equals("pull"))) label = "pull request";
                else if (first != null && (first.equals("issue") || first.equals("ticket") || first.equals("bug"))) label = "issue";
                String text = label != null ? label + " " + tok.text : tok.text; Concept c = Concept.of("r:" + lower(text), text, CK.Entity); out.add(c); if (label != null) out.add(implied(label, "Reference")); return c;
            }
            case Hash: { Concept c = Concept.of("h:" + take(lower(tok.text), 7), take(tok.text, 7), CK.Entity); out.add(c); out.add(implied("commit", "Commit")); return c; }
            case Flag: { Concept c = Concept.of("c:" + tok.text, tok.text, CK.Entity); out.add(c); out.add(implied("command-line option", "Option")); return c; }
            case Task: { Concept c = Concept.of("c:" + tok.text, tok.text, CK.Entity); out.add(c); out.add(implied("gradle task", "Task")); return c; }
            case Path: return path(tok.text, out);
            case Code: return codeEntity(tok.text, out);
            default: return null;
        }
    }
    static List<String> identifierWords(String id) { List<String> out = new ArrayList<>(); for (String p : ktSplit(IDENTIFIER_BOUNDARY, id)) { String l = lower(p); if (l.length() > 1 && l.chars().anyMatch(Character::isLetter)) out.add(l); } return out; }
    static Concept codeEntity(String raw, Collector out) {
        String text = ktTrim(raw); if (text.length() < 2 || text.length() > 80) return null;
        if (PATH_LIKE.matcher(text).matches()) return path(text, out);
        Concept concept = Concept.of("c:" + lower(text), text, CK.Entity); out.add(concept);
        String s = text; int p = s.indexOf('('); if (p >= 0) s = s.substring(0, p); int d = s.lastIndexOf('.'); if (d >= 0) s = s.substring(d + 1);
        List<String> terms = identifierWords(s); String head = terms.isEmpty() ? null : terms.get(terms.size() - 1);
        if (text.endsWith("Exception") || text.endsWith("Error")) out.add(implied(text.endsWith("Exception") ? "exception" : "error", "Exception"));
        else if (head != null && terms.size() > 1 && head.length() >= 3 && !STOP_NOUNS.contains(head) && isKnownNoun(head)) out.add(implied(head, "Identifier"));
        return concept;
    }
    static Concept path(String text, Collector out) {
        Concept concept = Concept.of("p:" + lower(text), text, CK.Entity); out.add(concept);
        String name = text.substring(text.lastIndexOf('/') + 1); int dot = name.lastIndexOf('.'); String extension = dot < 0 ? "" : lower(name.substring(dot + 1));
        String lang = EXTENSIONS.get(extension); if (lang != null) out.add(implied(lang, "Language")); if (name.equalsIgnoreCase("Dockerfile")) out.add(implied("dockerfile", "Language")); return concept;
    }
    static Concept url(String text, Collector out) {
        Concept concept = Concept.of("u:" + text, text, CK.Entity); out.add(concept);
        String after = text.contains("://") ? text.substring(text.indexOf("://") + 3) : text; String host = after; int sl = host.indexOf('/'); if (sl >= 0) host = host.substring(0, sl); int co = host.indexOf(':'); if (co >= 0) host = host.substring(0, co);
        if (host.startsWith("www.")) host = host.substring(4); host = lower(host);
        if (!host.isEmpty()) out.add(new Concept("u:" + host, host, CK.Entity, List.of(), "Host", false, 0.8f, null));
        Matcher m = GITHUB.matcher(text);
        if (m.find()) {
            String repository = m.group(1) + "/" + m.group(2); out.add(new Concept("r:" + lower(repository), repository, CK.Entity, List.of(), "Reference", false, 0.9f, null));
            String number = m.group(4) == null ? "" : m.group(4);
            if (!number.isEmpty()) { String label = "pull".equals(m.group(3)) ? "pull request" : "issue"; String ref = repository + "#" + number; out.add(new Concept("r:" + lower(ref), label + " " + ref, CK.Entity, List.of(), "Reference", false, 0.9f, null)); }
        }
        return concept;
    }
    static Concept implied(String text, String by) { Term t = lookup(text, true); return new Concept("n:" + (t != null ? t.canonical : text), t != null ? t.canonical : text, CK.Entity, List.of(), by, false, 0.6f, t != null ? "tech:" + t.canonical : null); }
    static boolean nextIsVerb(int i, List<String> tags) { for (int k = i + 1; k < Math.min(tags.size(), i + 4); k++) if (tags.get(k).startsWith("VB")) return true; return false; }
    static String verbLemma(String word) {
        String l = lower(word); if (l.length() < 2 || !l.chars().allMatch(c -> Character.isLetter(c) || c == '-')) return null;
        List<String> b = baseForms(l, false); if (!b.isEmpty()) return b.get(0);
        for (String[] r : JARGON) if (l.endsWith(r[0]) && l.length() > r[0].length() + 2) {
            String base = l.substring(0, l.length() - r[0].length()) + r[1]; if (VERBS.containsKey(base)) return base;
            if (base.length() > 2 && base.charAt(base.length() - 1) == base.charAt(base.length() - 2)) { String und = base.substring(0, base.length() - 1); if (VERBS.containsKey(und)) return und; }
        }
        return VERBS.containsKey(l) ? l : null;
    }
    static boolean negated(int verb, List<Tok> tokens, List<String> tags) {
        for (int k = verb - 1; k >= Math.max(0, verb - 5); k--) {
            String word = lower(tokens.get(k).text);
            if ((tokens.get(k).kind == TK.Punct && CLAUSE_PUNCT.contains(word)) || CLAUSE_WORDS.contains(word)) return false;
            if (NEGATION_TRIGGERS.contains(word)) { if (word.equals("not") && k + 1 < tokens.size() && lower(tokens.get(k + 1).text).equals("only")) return false; return true; }
            if ((word.equals("failed") || word.equals("fails") || word.equals("fail") || word.equals("unable")) && k + 1 < verb && lower(tokens.get(k + 1).text).equals("to")) return true;
            if (tags.get(k).startsWith("VB") && k < verb - 1) { String l = verbLemma(word); if (l != null && !AUXILIARY_VERBS.contains(l)) return false; }
        }
        return false;
    }
    static List<VerbHit> verbs(Sentence sentence, List<String> tags, List<Chunk> chunks, boolean technical, Collector out) {
        List<Tok> tokens = sentence.tokens; boolean[] inChunk = new boolean[tokens.size()]; for (Chunk c : chunks) for (int k = c.start; k < c.end; k++) inChunk[k] = true;
        List<VerbHit> hits = new ArrayList<>();
        for (int i = 0; i < tokens.size(); i++) {
            Tok tok = tokens.get(i); if (!tags.get(i).startsWith("VB") || tok.kind != TK.Word || inChunk[i]) continue;
            boolean beforeNoun = i + 1 < tokens.size() && (tags.get(i + 1).startsWith("NN") || tokens.get(i + 1).masked());
            boolean afterAux = i > 0 && (BE_FORMS.contains(lower(tokens.get(i - 1).text)) || HAVE_FORMS.contains(lower(tokens.get(i - 1).text)));
            if (tags.get(i).equals("VBG") && beforeNoun && i > 0 && DETERMINERS.contains(tags.get(i - 1))) continue;
            if (tags.get(i).equals("VBN") && beforeNoun && !afterAux) continue;
            if (tags.get(i).equals("VBD") && beforeNoun && tok.text.endsWith("ed") && i > 0 && (tags.get(i - 1).startsWith("VB") || DETERMINERS.contains(tags.get(i - 1)) || tags.get(i - 1).equals("IN") || tags.get(i - 1).startsWith("JJ"))) continue;
            if (tags.get(i).equals("VB") && i > 0 && (DETERMINERS.contains(tags.get(i - 1)) || tags.get(i - 1).equals("IN"))) continue;
            String lemma = verbLemma(tok.text); if (lemma == null) continue; if (AUXILIARY_VERBS.contains(lemma)) continue; if (LIGHT_VERBS.contains(lemma) && nextIsVerb(i, tags)) continue;
            int end = i + 1; String phrasal = lemma;
            for (int p : new int[]{i + 1, i + 2}) {
                if (p < tokens.size() && PARTICLES.contains(lower(tokens.get(p).text)) && (p == i + 1 || tags.get(i + 1).equals("PRP"))) {
                    String cand = lemma + " " + lower(tokens.get(p).text);
                    if (wnContains(cand, false) || PHRASAL.contains(cand) || lookup(cand, false) != null) { phrasal = cand; if (p == i + 1) end = p + 1; break; }
                }
            }
            boolean negated = negated(i, tokens, tags); Concept resolved = resolve(phrasal, false, technical, CK.Action);
            Concept base = resolved != null ? resolved.text(resolved.sense != null && resolved.sense.startsWith("tech:") ? resolved.text : phrasal) : new Concept("v:" + phrasal, phrasal, CK.Action, List.of(), null, false, 0.7f, null);
            Concept concept = negated ? base.key("not:" + base.key).text("not " + base.text).neg() : base;
            out.add(concept); if (!negated && resolved != null) for (Concept b : broaderOf(resolved, phrasal, technical, CK.Action)) out.add(b);
            hits.add(new VerbHit(i, end, concept, tags.get(i)));
        }
        for (Chunk chunk : chunks) {
            if (chunk.code || chunk.concept.sense == null || !chunk.concept.sense.startsWith("wn:") || !NOMINAL_SUFFIX.matcher(chunk.concept.text).find()) continue;
            int synset = Integer.parseInt(chunk.concept.sense.substring(3)); String t = chunk.concept.text; String stem = take(t.substring(t.lastIndexOf(' ') + 1), 4);
            outer:
            for (int target : SYNSETS.get(synset).derivations) for (String lm : SYNSETS.get(target).lemmas) if (lm.startsWith(stem)) { out.add(new Concept("v#" + target, lm, CK.Action, List.of(), "Derivation", false, 0.55f, "wn:" + target)); break outer; }
        }
        return hits;
    }
    static Chunk objectOf(VerbHit verb, Sentence sentence, List<String> tags, List<Chunk> chunks) {
        List<Tok> tokens = sentence.tokens; boolean preposition = false;
        for (int k = verb.end; k < Math.min(tokens.size(), verb.end + 5); k++) {
            final int kk = k; Chunk at = chunks.stream().filter(c -> c.start == kk).findFirst().orElse(null); if (at != null) return at;
            String tag = tags.get(k), word = lower(tokens.get(k).text);
            if (DETERMINERS.contains(tag) || tag.equals("RB") || tag.equals("RP") || tag.equals("CD")) { } else if ((tag.equals("IN") || tag.equals("TO")) && !preposition) preposition = true; else return null;
            if (CLAUSE_WORDS.contains(word)) return null;
        }
        return null;
    }
    static Chunk pronounObject(VerbHit verb, Sentence sentence, List<String> tags, List<Chunk> chunks, List<Chunk> subjects, ArrayDeque<List<Chunk>> history, Map<String, Integer> mentions) {
        List<Tok> tokens = sentence.tokens; int k = verb.end; if (k >= tokens.size()) return null;
        String pronoun = lower(tokens.get(k).text); if (!RESOLVABLE_PRONOUNS.contains(pronoun) || !tags.get(k).equals("PRP")) return null; boolean plural = !pronoun.equals("it");
        List<Object[]> candidates = new ArrayList<>(); int age = 0;
        for (List<Chunk> past : history) { int distance = history.size() - age; for (Chunk c : past) candidates.add(new Object[]{c, 100 - 30 * distance + (c.subject ? 40 : 0)}); age++; }
        List<Chunk> before = chunks.stream().filter(c -> c.end <= verb.start).toList();
        for (int rank = 0; rank < before.size(); rank++) {
            Chunk chunk = before.get(rank); boolean clauseSubject = subjects.contains(chunk) || (chunk.end < tokens.size() && (tags.get(chunk.end).startsWith("VB") || tags.get(chunk.end).equals("MD")));
            int boundaries = 0; for (int q = chunk.end; q < verb.start; q++) { String w = lower(tokens.get(q).text); if ((tokens.get(q).kind == TK.Punct && CLAUSE_PUNCT.contains(w)) || CLAUSE_WORDS.contains(w)) boundaries++; }
            candidates.add(new Object[]{chunk, 100 + 5 * rank + (clauseSubject ? 40 : 0) - 15 * boundaries});
        }
        List<Object[]> scored = new ArrayList<>();
        for (Object[] c : candidates) { Chunk chunk = (Chunk) c[0]; if (!(chunk.plural == plural || chunk.code)) continue; scored.add(new Object[]{chunk, (Integer) c[1] + (chunk.code ? 5 : 0) + 10 * (mentions.getOrDefault(chunk.concept.key, 1) - 1)}); }
        scored.sort((a, b) -> Integer.compare((Integer) b[1], (Integer) a[1]));
        if (scored.isEmpty()) return null; Object[] best = scored.get(0); Object[] runner = null;
        for (int q = 1; q < scored.size(); q++) if (!((Chunk) scored.get(q)[0]).concept.key.equals(((Chunk) best[0]).concept.key)) { runner = scored.get(q); break; }
        if (runner != null && (Integer) runner[1] >= (Integer) best[1] * 0.9) return null;
        return ((Chunk) best[0]).span(k, k + 1);
    }
    static Chunk passiveSubject(VerbHit verb, Sentence sentence, List<String> tags, List<Chunk> chunks) {
        if (!verb.tag.equals("VBN")) return null; List<Tok> tokens = sentence.tokens; int aux = -1;
        for (int k = verb.start - 1; k >= Math.max(0, verb.start - 3); k--) if (BE_FORMS.contains(lower(tokens.get(k).text))) { aux = k; break; }
        if (aux < 0) return null; Chunk last = null; for (Chunk c : chunks) if (c.end <= aux) last = c; return last;
    }
    static Map<String, String> definedAcronyms(String text) {
        Map<String, String> out = new HashMap<>(); Matcher m = ACRONYM_DEFINITION.matcher(text);
        while (m.find()) {
            String shortForm = m.group(2); if (shortForm.length() < 2 || shortForm.length() > 10 || !anyUpper(shortForm)) continue;
            List<String> words = ktSplit(Pattern.compile("\\s+"), ktTrim(m.group(1))); int takeLast = Math.min(shortForm.length() + 5, shortForm.length() * 2);
            List<String> window = words.subList(Math.max(0, words.size() - takeLast), words.size()); String lf = longForm(shortForm, String.join(" ", window)); if (lf != null) out.put(lower(shortForm), lower(lf));
        }
        return out;
    }
    static String longForm(String shortForm, String candidate) {
        int s = shortForm.length() - 1, l = candidate.length() - 1;
        while (s >= 0) {
            char c = Character.toLowerCase(shortForm.charAt(s)); if (!Character.isLetterOrDigit(c)) { s--; continue; }
            while (l >= 0 && (Character.toLowerCase(candidate.charAt(l)) != c || (s == 0 && l > 0 && Character.isLetterOrDigit(candidate.charAt(l - 1))))) l--;
            if (l < 0) return null; l--; s--;
        }
        int start = l < 0 ? 0 : candidate.lastIndexOf(' ', l) + 1; String t = ktTrim(candidate.substring(start)); return !t.isEmpty() && t.length() > shortForm.length() ? t : null;
    }

    // ================================================================ the clerks
    static final String SEP = " | ";
    record Item(String id, String kind, String text, Map<String, String> meta) {}
    static String idPart(String s) { StringBuilder b = new StringBuilder(); for (char c : s.toCharArray()) { if (Character.isLetterOrDigit(c)) b.append(Character.toLowerCase(c)); else if (c == '-' || c == '_') b.append(c); else b.append('-'); } String t = b.toString(); int a = 0, e = t.length(); while (a < e && t.charAt(a) == '-') a++; while (e > a && t.charAt(e - 1) == '-') e--; t = take(t.substring(a, e), 48); return blank(t) ? "tag" : t; }
    static List<String> ids(Item it, String key) { String v = it.meta.getOrDefault(key, ""); List<String> out = new ArrayList<>(); for (String p : v.split(",", -1)) { String t = ktTrim(p); if (!t.isEmpty()) out.add(t); } return out; }
    static float salienceOf(Item it) { String v = it.meta.get("salience"); if (v == null) return 0.5f; try { float f = Float.parseFloat(v); return Math.min(1f, Math.max(0f, f)); } catch (NumberFormatException e) { return 0.5f; } }
    static Float rawSalience(Item it) { String v = it.meta.get("salience"); if (v == null) return null; try { return Float.parseFloat(v); } catch (NumberFormatException e) { return null; } }
    static Map<String, String> md(String role, Map<String, String> extra) { Map<String, String> m = new TreeMap<>(); m.put("microAgentRole", role); m.put("semanticSource", "programmatic"); m.putAll(extra); return m; }
    static void tagClerk(StringBuilder out, List<Item> items, boolean noun, boolean useAnalyzer) {
        String role = noun ? "NounTagger" : "VerbTagger"; String kind = noun ? "NounTag" : "VerbTag"; CK ck = noun ? CK.Entity : CK.Action; String ns = "q1:Tags:k1:" + role + ":programmatic"; long now = 1700000000000L;
        LinkedHashMap<String, Object[]> occ = new LinkedHashMap<>(); Map<String, Integer> itemIndex = new HashMap<>(); for (int i = 0; i < items.size(); i++) itemIndex.put(items.get(i).id, i);
        Map<String, LinkedHashSet<VerbObject>> verbObjects = new HashMap<>();
        for (Item item : items) {
            List<Concept> concepts = new ArrayList<>();
            if (useAnalyzer) { Analysis a = analyze(item.text); for (VerbObject p : a.verbObjects) verbObjects.computeIfAbsent(p.actionKey, x -> new LinkedHashSet<>()).add(p); for (Concept c : a.concepts) if (c.kind == ck) concepts.add(c); }
            else { for (String t : noun ? nounTags(item.text) : verbTags(item.text)) concepts.add(new Concept("legacy:" + semanticKey(t), t, ck, List.of(), null, false, 0.8f, null)); }
            for (Concept c : concepts) {
                Object[] entry = occ.computeIfAbsent(c.key, k -> new Object[]{c, new LinkedHashSet<Item>()}); ((LinkedHashSet<Item>) entry[1]).add(item);
                if (((Concept) entry[0]).impliedBy != null && c.impliedBy == null) occ.put(c.key, new Object[]{c, entry[1]});
            }
        }
        int[] budget = {96 / 2}; List<String> lines = new ArrayList<>(); int nodes = 0, edges = 0;
        List<Map.Entry<String, Object[]>> ranked = new ArrayList<>(occ.entrySet());
        Map<String, Double> imp = new HashMap<>(); for (var e : ranked) { List<Integer> secs = new ArrayList<>(); for (Item i : (LinkedHashSet<Item>) e.getValue()[1]) { Integer ix = itemIndex.get(i.id); if (ix != null) secs.add(ix); } imp.put(e.getKey(), keyphraseImportance(((Concept) e.getValue()[0]).text, secs, items.size())); }
        ranked.sort((a, b) -> { int c = Boolean.compare(((Concept) a.getValue()[0]).impliedBy != null, ((Concept) b.getValue()[0]).impliedBy != null); return c != 0 ? c : Double.compare(imp.get(b.getKey()), imp.get(a.getKey())); });
        for (int index = 0; index < ranked.size(); index++) {
            String key = ranked.get(index).getKey(); Concept concept = (Concept) ranked.get(index).getValue()[0]; LinkedHashSet<Item> its = (LinkedHashSet<Item>) ranked.get(index).getValue()[1];
            int cost = 1 + its.size(); if (cost > budget[0]) continue; budget[0] -= cost;
            String nodeId = ns + ":node:" + index + ":" + idPart(key);
            LinkedHashSet<String> eps = new LinkedHashSet<>(List.of("ep1")); LinkedHashSet<String> secs = new LinkedHashSet<>(); for (Item i : its) { eps.addAll(ids(i, "sourceEpisodeIds")); secs.addAll(ids(i, "sourceSectionIds")); }
            float top = -Float.MAX_VALUE; boolean nan = false; for (Item i : its) { Float r = rawSalience(i); float v = r == null ? 0.5f : r; top = Math.max(top, v); } float salience = top * (concept.impliedBy != null ? 0.6f : 1f);
            Map<String, String> extra = new TreeMap<>(); extra.put("conceptKey", concept.key); if (!concept.aliases.isEmpty()) extra.put("aliases", String.join(SEP, concept.aliases)); if (concept.impliedBy != null) extra.put("impliedBy", concept.impliedBy); if (concept.sense != null) extra.put("sense", concept.sense); if (concept.negated) extra.put("negated", "true");
            Set<VerbObject> pairs = verbObjects.getOrDefault(key, new LinkedHashSet<>());
            if (!pairs.isEmpty()) { extra.put("objectKeys", pairs.stream().map(p -> p.entityKey).collect(Collectors.joining(SEP))); extra.put("objectPhrases", pairs.stream().map(p -> p.text).collect(Collectors.joining(SEP))); extra.put("objectSpans", pairs.stream().map(p -> p.span.replace(SEP, " ")).collect(Collectors.joining(SEP))); extra.put("objectSentences", pairs.stream().map(p -> p.sentence.replace(SEP, " ")).collect(Collectors.joining(SEP))); }
            if (blank(concept.text) || salience < 0f || salience > 1f || Float.isNaN(salience) || concept.confidence < 0f || concept.confidence > 1f) { out.append("TAGERR\n"); return; }
            lines.add("TNODE " + h(nodeId) + " " + kind + " " + h(concept.text) + " " + fbits(salience) + " " + fbits(concept.confidence) + " " + list(eps) + " " + list(secs) + " " + meta(md(role, extra))); nodes++;
            int ii = 0; for (Item i : its) { float w = concept.impliedBy != null ? concept.confidence : 1f; lines.add("TEDGE " + h(ns + ":edge:" + index + ":" + ii) + " " + h(nodeId) + " " + h(i.id) + " " + fbits(w) + " " + meta(md(role, Map.of()))); ii++; edges++; }
        }
        out.append("TAGOUT ").append(nodes).append(' ').append(edges).append('\n'); lines.forEach(l -> out.append(l).append('\n'));
    }
    static void phraseClerk(StringBuilder out, List<Item> items) {
        String ns = "q1:Phrases:k1:PhraseSynthesizer:programmatic"; LinkedHashMap<String, List<Item>> bySection = new LinkedHashMap<>();
        for (Item item : items) { List<String> secs = ids(item, "sourceSectionIds"); if (secs.isEmpty()) secs = List.of(""); for (String s : secs) bySection.computeIfAbsent(s, k -> new ArrayList<>()).add(item); }
        int budget = 96; Set<String> seen = new HashSet<>(); List<String> lines = new ArrayList<>(); int index = 0, edgeCount = 0;
        for (List<Item> group : bySection.values()) {
            List<Item> verbs = group.stream().filter(i -> i.kind.equals("node:VerbTag")).toList(), nouns = group.stream().filter(i -> i.kind.equals("node:NounTag")).toList();
            Map<String, Item> byKey = new HashMap<>(); for (Item n : nouns) if (n.meta.get("conceptKey") != null) byKey.put(n.meta.get("conceptKey"), n);
            for (Item verb : verbs) {
                String objectKeys = verb.meta.get("objectKeys"); List<Item> partners = new ArrayList<>();
                if (objectKeys != null) { for (String k : objectKeys.split(" \\| ", -1)) { Item n = byKey.get(k); if (n != null) partners.add(n); } } else partners.addAll(nouns.subList(0, Math.min(2, nouns.size())));
                for (Item noun : partners) {
                    String text = ktTrim(verb.text) + " " + ktTrim(noun.text); if (budget < 3 || !seen.add(semanticKey(text))) continue; budget -= 3;
                    String id = ns + ":node:" + index + ":" + idPart(text); LinkedHashSet<String> eps = new LinkedHashSet<>(ids(verb, "sourceEpisodeIds")); eps.addAll(ids(noun, "sourceEpisodeIds")); eps.add("ep1");
                    LinkedHashSet<String> secs = new LinkedHashSet<>(ids(verb, "sourceSectionIds")); secs.retainAll(new HashSet<>(ids(noun, "sourceSectionIds")));
                    Map<String, String> extra = new TreeMap<>();
                    if (objectKeys != null) { List<String> keys = Arrays.asList(objectKeys.split(" \\| ", -1)); int at = noun.meta.get("conceptKey") == null ? -1 : keys.indexOf(noun.meta.get("conceptKey"));
                        if (at >= 0) { String sp = verb.meta.get("objectSpans"); if (sp != null) { String[] a = sp.split(" \\| ", -1); if (at < a.length) extra.put("span", a[at]); } String se = verb.meta.get("objectSentences"); if (se != null) { String[] a = se.split(" \\| ", -1); if (at < a.length) extra.put("sourceSentence", a[at]); } } }
                    float salience = (salienceOf(verb) + salienceOf(noun)) / 2f;
                    lines.add("PNODE " + h(id) + " " + h(text) + " " + fbits(salience) + " " + list(eps) + " " + list(secs) + " " + meta(md("PhraseSynthesizer", extra)));
                    lines.add("PEDGE " + h(ns + ":edge:" + index + ":0") + " " + h(id) + " " + h(verb.id) + " " + meta(md("PhraseSynthesizer", Map.of()))); lines.add("PEDGE " + h(ns + ":edge:" + index + ":1") + " " + h(id) + " " + h(noun.id) + " " + meta(md("PhraseSynthesizer", Map.of()))); edgeCount += 2; index++;
                }
            }
        }
        out.append("PHROUT ").append(index).append(' ').append(edgeCount).append('\n'); lines.forEach(l -> out.append(l).append('\n'));
    }

    // ================================================================ generation
    static final String[] SENTENCES = {"We deleted the cache.", "The server was not built.", "Roll back the change and rebuild it.", "PR #12 fixes `FooRepository`.", "See https://github.com/acme/app/pull/34 for details.", "Failed to merge src/main/Foo.kt.",
        "The API (application programming interface) is stable. The API changed.", "Run ./gradlew :app:assemble --stacktrace now.", "Commit abc1234 removed deprecated APIs.", "Version v1.2.3 shipped.", "It was not removed because the user needs the files.", "The deletion of the cache broke the database.",
        "They never fixed the bugs, but the message was updated.", "We can't build it, and it won't run.", "The gradle cache is big. Delete it.", "A public key was stored.", "Users restored the old files and checked the logs.", "Don't merge the PR.",
        "NullPointerException happened in the FooBar.createUser() call.", "The CI (continuous integration) job failed to run the tests.", "Memory is stored in the database; the cache is not.", "Install the package, then run `npm test`.", "Read the Dockerfile and build.gradle.kts first.",
        "It was deployed to production.", "The design plan broke the build.", "OK.", "e.g. the cache, i.e. memory, etc.", "Caf\u00e9 users broke the file.", "The files were removed. They were stale.", "The new server stores the message in storage.", "Ping https://www.example.com:8080/a/b today.", "The cake was eaten.", "Delete the cache and rebuild it.", "The files were stale, so we removed them.", "We checked the logs. Then we restored them.", "We did not, after a long time, fix it.", "The server is not only slow; it was removed.", "We were unable to build the artifact.", "It failed to run.", "Never in the long run did we fix the bug.", "They failed to restore the database."};
    static final String[] NOUNS_FOR_PRONOUNS = {"cache", "file", "files", "server", "servers", "message", "database", "document", "users", "user", "`FooBar`", "src/x.kt"};
    static String pronounText() {
        StringBuilder b = new StringBuilder(); int n = 1 + rnd(3);
        for (int i = 0; i < n; i++) { String a = pick(NOUNS_FOR_PRONOUNS), c = pick(NOUNS_FOR_PRONOUNS); b.append(pick(new String[]{"The " + a + " and the " + c + " were stale. ", "We saw the " + a + ". ", "The " + a + " broke the " + c + ". ", "Check the " + a + ", the " + c + " and the " + pick(NOUNS_FOR_PRONOUNS) + ". "})); b.append(pick(new String[]{"We deleted it. ", "We removed them. ", "They were not fixed. ", "We did not fix it. ", "We never in the long run fixed them. ", "It was deleted. ", "Rebuild it. ", "We checked it and fixed them. "})); }
        return b.toString();
    }
    static String analyzerText() {
        if (rnd(3) == 0) return pronounText();
        StringBuilder b = new StringBuilder(); int n = 1 + rnd(4);
        for (int i = 0; i < n; i++) {
            if (i > 0) b.append(pick(new String[]{" ", " ", "\n", "\n\n", "\r\n"}));
            int r = rnd(14);
            if (r == 0) b.append("```kotlin\nclass UserRepository { fun createUser() {} }\nval x = fetchItems()\n```");
            else if (r == 1) b.append("java.lang.IllegalStateException: boom\n\tat com.foo.Bar.baz(Bar.java:12)\nCaused by: java.io.IOException: nope");
            else if (r == 2) b.append("- ").append(pick(SENTENCES)).append("\n- ").append(pick(SENTENCES));
            else if (r == 3) b.append("# Heading\n").append(pick(SENTENCES));
            else b.append(pick(SENTENCES));
        }
        return b.toString();
    }
    static Item tagItem(String kind, String text, String conceptKey, List<String> secs, Map<String, String> more) {
        Map<String, String> m = new TreeMap<>(more); if (conceptKey != null) m.put("conceptKey", conceptKey); if (!secs.isEmpty()) m.put("sourceSectionIds", String.join(",", secs));
        return new Item("t" + rnd(100000), "node:" + kind, text, m);
    }
    public static void main(String[] args) throws Exception {
        loadLexicon(); initToken(); standIn();
        StringBuilder out = new StringBuilder();
        for (Synset s : SYNSETS) out.append("WNS ").append(s.id).append(' ').append(s.verb ? 'v' : 'n').append(' ').append(h(s.lexname)).append(' ').append(list(s.lemmas)).append(' ').append(s.hypernyms.isEmpty() ? "-" : s.hypernyms.stream().map(String::valueOf).collect(Collectors.joining(","))).append(' ').append(s.derivations.isEmpty() ? "-" : s.derivations.stream().map(String::valueOf).collect(Collectors.joining(","))).append(' ').append(s.computing ? 1 : 0).append('\n');
        for (var e : NOUN_INDEX.entrySet()) out.append("WNI n ").append(h(e.getKey())).append(' ').append(e.getValue().stream().map(String::valueOf).collect(Collectors.joining(","))).append('\n');
        for (var e : VERB_INDEX.entrySet()) out.append("WNI v ").append(h(e.getKey())).append(' ').append(e.getValue().stream().map(String::valueOf).collect(Collectors.joining(","))).append('\n');
        for (String w : TAG_VERBS) out.append("TGV ").append(h(w)).append('\n'); for (String w : TAG_ADJ) out.append("TGA ").append(h(w)).append('\n');
        // code hints, verbs, keyphrases
        for (int i = 0; i < 160; i++) {
            String t = rnd(3) == 0 ? analyzerText() : pick(new String[]{"Call fooBar.createUser() and read src/main/Foo.kt, then `gradlew test` GET /api/items.", "class UserRepository { fun loadItems() }", "git commit -m x && npm test https://example.com/a)", "The cache was deleted; we restored the files. Use the database and refactor the module.", "SELECT id FROM users; parse the JSON and send it", "", "   ", "snake_case_id and CamelCaseId and ItemDTO. Fetching and saving items."}) + (rnd(2) == 0 ? " " + pick(SENTENCES) : "");
            Hints hs = hints(t);
            out.append("HINT ").append(h(t)).append(' ').append(list(hs.nouns)).append(' ').append(list(hs.verbs)).append(' ').append(list(nounTags(t))).append(' ').append(list(verbTags(t))).append(' ').append(list(keyphrases(t, 6))).append('\n');
        }
        for (int i = 0; i < 100; i++) {
            List<Integer> secs = new ArrayList<>(); int n = rnd(5); for (int k = 0; k < n; k++) secs.add(rnd(6)); String t = pick(new String[]{"cache", "FooBar", "src/x.kt", "a_b", "delete files"}); int count = 1 + rnd(8);
            out.append("IMP ").append(h(t)).append(' ').append(secs.isEmpty() ? "-" : secs.stream().map(String::valueOf).collect(Collectors.joining(","))).append(' ').append(count).append(' ').append(Double.doubleToRawLongBits(keyphraseImportance(t, secs, count))).append('\n');
        }
        // analyses
        for (int i = 0; i < 260; i++) {
            String t = analyzerText(); Analysis a = analyze(t);
            out.append("AN ").append(h(t)).append(' ').append(a.concepts.size()).append(' ').append(a.verbObjects.size()).append('\n');
            for (Concept c : a.concepts) out.append("CON ").append(h(c.key)).append(' ').append(h(c.text)).append(' ').append(c.kind).append(' ').append(list(c.aliases)).append(' ').append(c.impliedBy == null ? "-" : c.impliedBy).append(' ').append(c.negated ? 1 : 0).append(' ').append(fbits(c.confidence)).append(' ').append(c.sense == null ? "N" : h(c.sense)).append('\n');
            for (VerbObject v : a.verbObjects) out.append("VOB ").append(h(v.actionKey)).append(' ').append(h(v.entityKey)).append(' ').append(h(v.text)).append(' ').append(h(v.span)).append(' ').append(v.negated ? 1 : 0).append(' ').append(h(v.sentence)).append('\n');
        }
        // taggers
        for (int i = 0; i < 70; i++) {
            List<Item> items = new ArrayList<>(); int n = 1 + rnd(4);
            for (int k = 0; k < n; k++) { Map<String, String> m = new TreeMap<>(); if (rnd(2) == 0) m.put("salience", pick(new String[]{"0.9", "0.3", "0.5", "1.0", "0.75"})); if (rnd(4) == 0) m.put("salience", pick(new String[]{"5", "abc", "-1"})); if (rnd(2) == 0) m.put("sourceEpisodeIds", "ep" + rnd(3) + ",ep" + rnd(3)); if (rnd(2) == 0) m.put("sourceSectionIds", "s" + rnd(3)); items.add(new Item("i" + k, "node:Context", analyzerText(), m)); }
            boolean noun = rnd(2) == 0, useAnalyzer = rnd(3) != 0;
            out.append("TAGIN ").append(items.size()).append(' ').append(noun ? 1 : 0).append(' ').append(useAnalyzer ? 1 : 0).append('\n'); for (Item it : items) out.append("ITEM ").append(h(it.id)).append(' ').append(h(it.kind)).append(' ').append(h(it.text)).append(' ').append(meta(it.meta)).append('\n');
            tagClerk(out, items, noun, useAnalyzer);
        }
        // phrases: tags from the analyzer-backed tagger's own output shapes and hand-made ones
        for (int i = 0; i < 60; i++) {
            List<Item> items = new ArrayList<>(); int n = 2 + rnd(6); List<String> secs = List.of("s" + rnd(2), "s" + rnd(2));
            for (int k = 0; k < n; k++) {
                boolean verb = rnd(2) == 0; Map<String, String> m = new TreeMap<>();
                if (rnd(2) == 0) m.put("salience", pick(new String[]{"0.9", "0.3", "0.5"})); if (rnd(2) == 0) m.put("sourceEpisodeIds", "ep" + rnd(3));
                if (verb && rnd(2) == 0) { List<String> keys = new ArrayList<>(); List<String> spans = new ArrayList<>(), sents = new ArrayList<>(); int c = 1 + rnd(3); for (int q = 0; q < c; q++) { keys.add("n:" + pick(new String[]{"cache", "file", "server", "x"})); spans.add("span " + q); sents.add("sentence " + q + "."); } m.put("objectKeys", String.join(SEP, keys)); m.put("objectSpans", String.join(SEP, spans)); m.put("objectSentences", String.join(SEP, sents)); }
                String text = verb ? pick(new String[]{"delete", "build", "not fix", "run"}) : pick(new String[]{"cache", "file", "server", "x", "  "});
                items.add(tagItem(verb ? "VerbTag" : "NounTag", text, rnd(5) == 0 ? null : (verb ? "v:" + text : "n:" + text), rnd(3) == 0 ? List.of() : secs.subList(0, 1 + rnd(2)), m));
            }
            out.append("PHRIN ").append(items.size()).append('\n'); for (Item it : items) out.append("ITEM ").append(h(it.id)).append(' ').append(h(it.kind)).append(' ').append(h(it.text)).append(' ').append(meta(it.meta)).append('\n');
            phraseClerk(out, items);
        }
        out.append("END\n"); System.out.print(out);
    }
}
