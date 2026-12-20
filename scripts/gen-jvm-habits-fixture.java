// Regenerates rust/crates/aive-memory/tests/data/jvm_habits_fixture.txt: the regex, hashing and JSON behaviour the Kotlin habits and macro code
// (shared/src/commonMain/.../memory/procedural/*.kt, memory/EventCues.kt, control/ControlRedaction.kt) depends on, run on the JVM. Kotlin/JVM's `Regex`
// is java.util.regex, so each function below is the Kotlin source transcribed with the same patterns; the JSON parts call the real kotlinx.serialization
// (JsonElement.toString, Json.parseToJsonElement) and String.hashCode is the real one. Run (any kotlin-stdlib 2.x and kotlinx-serialization-json 1.x jars):
//   java -cp kotlin-stdlib.jar:kotlinx-serialization-json-jvm.jar:kotlinx-serialization-core-jvm.jar scripts/gen-jvm-habits-fixture.java > rust/crates/aive-memory/tests/data/jvm_habits_fixture.txt
// Lines: "<kind>\t<hex of the input>\t<hex of the output>" (UTF-8 hex, so no text needs escaping). Inputs come from a fixed list and from SplitMix64 (seed 5).
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;
import kotlinx.serialization.json.*;

public class gen_jvm_habits_fixture {
    static long state = 5;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static int below(int n) { return (int) Long.remainderUnsigned(next(), n); }

    static String hex(String s) {
        StringBuilder b = new StringBuilder();
        for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff));
        return b.toString();
    }
    static void line(String kind, String in, String out) { System.out.println(kind + "\t" + hex(in) + "\t" + hex(out)); }

    // ---- ControlRedaction.scrub ----------------------------------------------------------------------------
    static final String[] PATTERNS = {
        "\\b(?:sk|pk|rk)-[A-Za-z0-9_\\-]{16,}", "\\bgh[pousr]_[A-Za-z0-9]{20,}", "\\bgithub_pat_[A-Za-z0-9_]{20,}", "\\bglpat-[A-Za-z0-9_\\-]{16,}",
        "\\bxai-[A-Za-z0-9]{20,}", "\\bhf_[A-Za-z0-9]{20,}", "\\bxox[abprs]-[A-Za-z0-9\\-]{10,}", "\\bAIza[0-9A-Za-z_\\-]{30,}", "\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b",
        "(?i)\\b(bearer|basic)(\\s+)[A-Za-z0-9._~+/=\\-]{8,}",
        "(?i)(?<![A-Za-z0-9_\\-])(\"?(?:x-)?(?:api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|secret|token|password|passwd|authorization)\"?\\s*[:=]\\s*\"?)(?!(?:bearer|basic)\\s)[^\\s\",}&]{4,}",
        "\\b[0-9]{6,12}:[A-Za-z0-9_\\-]{30,}", "\\b[A-Za-z0-9_\\-]{23,28}\\.[A-Za-z0-9_\\-]{6,7}\\.[A-Za-z0-9_\\-]{27,}",
        "\\beyJ[A-Za-z0-9_\\-]{8,}\\.[A-Za-z0-9_\\-]{8,}\\.[A-Za-z0-9_\\-]{8,}",
        "-----BEGIN [A-Z ]*PRIVATE KEY-----(?:[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----|[^\"'<>\\]}]*)",
    };
    static final Pattern[] COMPILED = new Pattern[PATTERNS.length];
    static { for (int i = 0; i < PATTERNS.length; i++) COMPILED[i] = Pattern.compile(PATTERNS[i]); }
    static String scrub(String text) {
        String out = text;
        for (Pattern p : COMPILED) {
            Matcher m = p.matcher(out);
            StringBuilder sb = new StringBuilder();
            int last = 0;
            while (m.find()) {
                sb.append(out, last, m.start());
                String first = m.groupCount() >= 1 && m.group(1) != null ? m.group(1) : "";
                String rep;
                if (first.toLowerCase().equals("bearer") || first.toLowerCase().equals("basic")) rep = first + m.group(2) + "[redacted]";
                else if (!first.isEmpty()) rep = first + "[redacted]";
                else rep = "[redacted]";
                sb.append(rep);
                last = m.end();
            }
            sb.append(out.substring(last));
            out = sb.toString();
        }
        return out;
    }

    // ---- Kotlin string helpers -----------------------------------------------------------------------------
    static boolean kws(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }
    static String ktrim(String s) { int a = 0, b = s.length(); while (a < b && kws(s.charAt(a))) a++; while (b > a && kws(s.charAt(b - 1))) b--; return s.substring(a, b); }
    static String trimChars(String s, String chars) { int a = 0, b = s.length(); while (a < b && chars.indexOf(s.charAt(a)) >= 0) a++; while (b > a && chars.indexOf(s.charAt(b - 1)) >= 0) b--; return s.substring(a, b); }
    static String trimEndChars(String s, String chars) { int b = s.length(); while (b > 0 && chars.indexOf(s.charAt(b - 1)) >= 0) b--; return s.substring(0, b); }
    static final Pattern WHITE = Pattern.compile("\\s+");
    static List<String> ksplit(Pattern p, String s) { // Kotlin CharSequence.split(Regex): keeps empty pieces
        List<String> out = new ArrayList<>(); Matcher m = p.matcher(s); int last = 0;
        while (m.find()) { if (m.end() == m.start()) continue; out.add(s.substring(last, m.start())); last = m.end(); }
        out.add(s.substring(last)); return out;
    }

    // ---- ReplayShape / ReplaySlotType / ReplayGuards / ReplayCriteria --------------------------------------
    static String[] shapeParse(String objective) {
        List<String> tokens = new ArrayList<>();
        for (String t : ksplit(WHITE, ktrim(objective))) if (!t.isEmpty()) tokens.add(t);
        List<String> shape = new ArrayList<>(), spans = new ArrayList<>(), run = new ArrayList<>();
        boolean sentenceStart = true;
        for (String raw : tokens) {
            String core = trimEndChars(trimChars(raw, "\"'()[]"), ".,;:!?");
            boolean any = false;
            for (int i = 0; i < core.length(); i++) if (Character.isDigit(core.charAt(i))) any = true;
            boolean variable = !core.isEmpty() && (any || core.contains("_") || core.contains("@") || core.contains("/") || core.contains(".") || raw.startsWith("\"") || (Character.isUpperCase(core.charAt(0)) && !sentenceStart));
            if (variable) run.add(core);
            else {
                if (!run.isEmpty()) { spans.add(String.join(" ", run)); shape.add("_"); run = new ArrayList<>(); }
                shape.add(trimEndChars(raw.toLowerCase(), ".,;:!?"));
            }
            sentenceStart = raw.endsWith(".") || raw.endsWith("!") || raw.endsWith("?");
        }
        if (!run.isEmpty()) { spans.add(String.join(" ", run)); shape.add("_"); }
        return new String[]{String.join(" ", shape), String.join("\u0002", spans)};
    }
    static String criteriaShape(List<String> criteria) {
        List<String> m = new ArrayList<>();
        for (String c : criteria) m.add(ktrim(c.toLowerCase().replaceAll("[0-9]+", "#")));
        Collections.sort(m);
        return String.join("|", m);
    }
    static String sha256hex(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder b = new StringBuilder(); for (byte x : d) b.append(String.format("%02x", x & 0xff)); return b.toString();
    }
    static String classId(String role, String objective, List<String> criteria) throws Exception {
        return "replay-" + role + "-" + sha256hex(shapeParse(objective)[0] + "|" + criteriaShape(criteria)).substring(0, 12);
    }
    static boolean accepts(String type, String v) {
        switch (type) {
            case "Number": return v.matches("-?\\d+(?:[.,]\\d+)*%?");
            case "Date": return v.matches("\\d{4}-\\d{2}-\\d{2}|\\d{1,2}/\\d{1,2}/\\d{2,4}");
            case "Identifier": return v.matches("[A-Za-z0-9_.:#@/-]+");
            default: return !ktrim(v).isEmpty() && !v.contains("\n") && ksplit(WHITE, ktrim(v)).size() <= 12;
        }
    }
    static String inferred(List<String> values) {
        for (String t : new String[]{"Number", "Date", "Identifier", "Phrase"}) { boolean all = true; for (String v : values) if (!accepts(t, v)) all = false; if (all) return t; }
        return "NONE";
    }
    static final String HEADS = "sudo|rm|curl|wget|git|npm|npx|pip3?|apt-get|apt|brew|chmod|chown|ssh|scp|docker|kubectl|gradle|bash|sh|zsh|powershell|python3?|node|make|mv|cp|dd|kill";
    static final Pattern URL = Pattern.compile("(?i)\\b(?:https?|ftp)://[^\\s)>\\]]+|\\bwww\\.[^\\s)>\\]]+");
    static final Pattern LONG_TOKEN = Pattern.compile("[A-Za-z0-9+/_=-]{40,}");
    static final Pattern PROMPTED = Pattern.compile("(?m)^\\s*(?:[-*>]\\s+)?(?:[$]\\s+|`)(?:" + HEADS + ")\\b");
    static final Pattern BARE = Pattern.compile("(?m)^\\s*(?:[-*>]\\s+)?(?:" + HEADS + ")\\s+(?:-{1,2}[A-Za-z]\\S*|\\./\\S+|/\\S+|\\S*://\\S+)");
    static final Pattern CHAINED = Pattern.compile("&&|\\|\\|\\s*\\S|\\|\\s*(?:sh|bash|zsh)\\b|[$]\\(");
    static final Pattern SLASH = Pattern.compile("(?:^|\\s)/([A-Za-z][A-Za-z0-9_-]*)(?=[\\s.,;:!?]|$)");
    static String violation(String text, String task) {
        if (text.contains("```") || text.contains("~~~")) return "CodeOrCommand|a code fence";
        if (PROMPTED.matcher(text).find() || BARE.matcher(text).find() || CHAINED.matcher(text).find()) return "CodeOrCommand|command-like text";
        if (!scrub(text).equals(text) || LONG_TOKEN.matcher(text).find()) return "SecretLooking|secret-looking text";
        Matcher m = URL.matcher(text);
        while (m.find()) { String named = trimEndChars(m.group(), ".,;:!?"); if (!task.contains(named)) return "UrlNotNamed|" + named; }
        m = SLASH.matcher(text);
        while (m.find()) if (!m.group(1).equals("remindme")) return "SlashCommand|/" + m.group(1);
        return "-";
    }
    static String criteriaCheck(List<String> criteria, String text) {
        Pattern maxWords = Pattern.compile("(?i)\\b(no more than|at most|maximum of|maximum|max|under|fewer than|less than|up to|within)\\s+(\\d+)\\s+words?\\b");
        Pattern wordsOrFewer = Pattern.compile("(?i)\\b(\\d+)\\s+words?\\s+or\\s+(?:fewer|less)\\b");
        Pattern mustNot = Pattern.compile("(?i)\\b(?:must not|should not|do not|don't|never|without)\\s+(?:to\\s+)?(?:include|mention|contain|use|say)\\s+[\"“]([^\"”]+)[\"”]");
        Pattern mustInclude = Pattern.compile("(?i)\\b(?:include|mention|contain)s?\\s+[\"“]([^\"”]+)[\"”]");
        List<String> failures = new ArrayList<>();
        int words = 0; for (String w : ksplit(WHITE, ktrim(text))) if (!w.isEmpty()) words++;
        String lower = text.toLowerCase();
        for (String criterion : criteria) {
            Matcher m = maxWords.matcher(criterion);
            while (m.find()) {
                int limit = Integer.parseInt(m.group(2));
                String h = m.group(1).toLowerCase();
                boolean strict = h.equals("under") || h.equals("fewer than") || h.equals("less than");
                if (strict ? words >= limit : words > limit) failures.add("more than " + (strict ? limit - 1 : limit) + " words");
            }
            m = wordsOrFewer.matcher(criterion);
            while (m.find()) if (words > Integer.parseInt(m.group(1))) failures.add("more than " + m.group(1) + " words");
            m = mustNot.matcher(criterion);
            while (m.find()) if (lower.contains(m.group(1).toLowerCase())) failures.add("includes \"" + m.group(1) + "\"");
            m = mustInclude.matcher(mustNot.matcher(criterion).replaceAll(" "));
            while (m.find()) if (!lower.contains(m.group(1).toLowerCase())) failures.add("lacks \"" + m.group(1) + "\"");
        }
        return failures.isEmpty() ? "pass" : "fail:" + String.join(";", failures);
    }

    // ---- EventCues / SlottedActionBody token rules -----------------------------------------------------------
    static final Pattern WORD = Pattern.compile("[a-z][a-z0-9_-]{2,}");
    static String wordsOf(String text) {
        TreeSet<String> out = new TreeSet<>(); Matcher m = WORD.matcher(text.toLowerCase()); while (m.find()) out.add(m.group()); return String.join(",", out);
    }
    static boolean looksLikeIdentifier(String v) {
        boolean digit = false, sep = false; for (int i = 0; i < v.length(); i++) { char c = v.charAt(i); if (Character.isDigit(c)) digit = true; if (i >= 1 && "_./#-".indexOf(c) >= 0) sep = true; }
        return v.matches("[A-Za-z0-9][A-Za-z0-9_./#-]{0,63}") && !v.matches("-?\\d{1,15}") && (digit || sep || Pattern.compile("[a-z][A-Z]").matcher(v).find());
    }
    static String tokens(String text) {
        List<String> out = new ArrayList<>();
        for (String t : ksplit(WHITE, text)) { String x = trimChars(t, ".,;:!?()[]{}<>\"'`*#"); if (!x.isEmpty()) out.add(x); }
        return String.join("\u0002", out);
    }

    // ---- CautionRecognizer / HabitDecisions ------------------------------------------------------------------
    static final Pattern STRONG = Pattern.compile("(?i)\\b(unexpected(ly)?|failed|fails|failing|failure|error|errors|warning|careful|caution|assum(e|es|ed|ing)|had to|needed to|have to|workaround|flaky|broken|missing|not working|(does(n't| not)|did(n't| not)) work|unfortunately|watch out|beware|timed out|timeout|retried|reran|re-ran|stale|only works)\\b");
    static final Pattern WEAK = Pattern.compile("(?i)\\b(but|however|turned out|although|except)\\b");
    static final Pattern CALM = Pattern.compile("(?i)\\b(no (errors?|failures?|problems?|issues?|warnings?)|without (any )?(errors?|issues?|problems?|warnings?)|all (green|passed|tests passed)|passed|succeeded|successful(ly)?)\\b");
    static final Pattern REFERENT = Pattern.compile("(?i)\\b(build|builds|run|runs|job|jobs|deploy|deployment|workflow|test|tests|step|steps|pipeline|check|checks|merge|release|action|script|command|result|results|output)\\b");
    static final Pattern SENTENCE_BREAK = Pattern.compile("(?<=[.!?])\\s+|\\n+");
    static final Pattern NONALNUM = Pattern.compile("[^A-Za-z0-9]+");
    static String recognize(String text, Set<String> cueWords) {
        List<String> out = new ArrayList<>();
        for (String s0 : ksplit(SENTENCE_BREAK, text)) {
            String s = ktrim(s0);
            if (s.length() < 12 || s.length() > 200) continue;
            String body = CALM.matcher(s).replaceAll(" ");
            boolean about = REFERENT.matcher(s).find();
            if (!about) for (String w : ksplit(NONALNUM, s.toLowerCase())) if (cueWords.contains(w)) about = true;
            if (about && (STRONG.matcher(body).find() || WEAK.matcher(body).find())) { String r = scrub(s); if (!out.contains(r)) out.add(r); }
            if (out.size() >= 3) break;
        }
        return String.join("\u0002", out);
    }
    static final Pattern DECISION_LINE = Pattern.compile("^\\W*habit[-_ ]?decision\\s*:\\s*(.+)$", Pattern.CASE_INSENSITIVE);
    static final Pattern OPERATION = Pattern.compile("[a-z][a-z-]*:[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");
    static String decisions(String text) {
        List<String> out = new ArrayList<>();
        for (String raw : text.split("\r\n|\n|\r", -1)) {
            Matcher m = DECISION_LINE.matcher(ktrim(raw));
            if (!m.find()) continue;
            String[] f = m.group(1).split("\\|", -1); for (int i = 0; i < f.length; i++) f[i] = ktrim(f[i]);
            if (f.length < 3 || !OPERATION.matcher(f[0]).matches()) continue;
            String o = f[1].toLowerCase(); String outcome;
            if (o.equals("stands") || o.equals("stand")) outcome = "Stands"; else if (o.equals("supersedes") || o.equals("supersede") || o.equals("superseded")) outcome = "Superseded"; else if (o.equals("overrides") || o.equals("override") || o.equals("overridden")) outcome = "Overrides"; else continue;
            String reason = f[2].length() > 400 ? f[2].substring(0, 400) : f[2];
            if (ktrim(reason).isEmpty()) continue;
            if (!outcome.equals("Overrides")) { if (f.length == 3) out.add(f[0] + "|" + outcome + "|" + reason + "||"); continue; }
            if (f.length < 4) continue;
            String instead = f[3].length() > 400 ? f[3].substring(0, 400) : f[3];
            if (ktrim(instead).isEmpty()) continue;
            String named = f.length > 4 && !ktrim(f[4]).isEmpty() ? f[4] : null;
            if (f.length > 5) continue;
            if (named != null && !OPERATION.matcher(named).matches()) continue;
            out.add(f[0] + "|" + outcome + "|" + reason + "|" + instead + "|" + (named == null ? "" : named));
            if (out.size() >= 3) break;
        }
        return String.join("\u0002", out);
    }

    // ---- JSON through the real kotlinx.serialization ---------------------------------------------------------
    static JsonElement canonical(JsonElement e) {
        if (e instanceof JsonObject) {
            JsonObject o = (JsonObject) e; List<String> keys = new ArrayList<>(o.keySet()); Collections.sort(keys);
            LinkedHashMap<String, JsonElement> m = new LinkedHashMap<>(); for (String k : keys) m.put(k, canonical(o.get(k))); return new JsonObject(m);
        }
        if (e instanceof JsonArray) { List<JsonElement> l = new ArrayList<>(); for (JsonElement x : (JsonArray) e) l.add(canonical(x)); return new JsonArray(l); }
        return e;
    }

    static final String[] TRICKY = {
        "Write the status update for Falcon v1.4.2", "Fix the bug in src/Main.kt. Then deploy to \"staging\" now!", "Run CI again. ok", "  leading and   trailing  ",
        "Ünïcode Wörds Ärе here 123", "a_b c@d e/f g.h", "Merge PR-123 into main (carefully).", "", "   ", "İstanbul Ünlü 42 ½ ٣", "Tab\tseparated\nnewline text",
        "token sk-abcdefghijklmnopqrstuv1234 and password=hunter22 here", "Authorization: Bearer abcdefgh12345 x", "Bearer\tabcdefgh12345", "api_key: \"abcd1234\"",
        "-----BEGIN RSA PRIVATE KEY-----\nMIIBOgIBAAJBAKj34GkxFhD90vcNLYLInFEX6Ppy1tPf9Cnzj4p4WGeKLs1Pt8Qu\n-----END RSA PRIVATE KEY-----", "ghp_" + "a1B2c3D4e5F6g7H8i9J0k1L2m3N4o5P6q7R8",
        "$ sudo rm -rf /tmp", "`git status`", "- npm install --save x", "run && stop", "echo $(whoami)", "see https://example.com/x, or www.example.org/y.", "then /deploy now and /remindme",
        "```\ncode\n```", "x".repeat(45), "AKIAABCDEFGHIJKLMNOP", "1234567:ABCdefGhIJKlmNoPQRsTUVwxyz0123456789", "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U",
        "At most 5 words", "Under 5 words", "Must include \"three\"", "Must not include “four”", "Keep it under 40 words", "5 words or fewer",
        "The build passed but it assumed a clean tree.", "Unfortunately ci needed a second attempt. The deploy step failed unexpectedly.", "All tests passed and the job completed.",
        "HABIT-DECISION: github-action:ci.yml | stands | The runner image changed.", "* habit decision: github-action:ci.yml | overrides | It deploys wrong. | Use v2. | github-action:ci-v2.yml",
        "LoginSpec", "PR-123", "src/Main.kt", "CI", "123", "-5", "camelCase", "a", "x#1",
    };

    static final String[] ALPHABET = {" ", " ", "\n", "a", "B", "c", "1", "2", "_", ".", "/", "@", "\"", "'", "(", ")", "-", ":", ",", "!", "é", "Ü", "日", "ß", "٣", "token", "key", "https://x.y/z", "/run", "&&", "$", "`", "sk-", "the", "The", "CI", "build", "failed", "passed", "words", "under", "5", "include", "\u00a0", "\t", "\u2028", "\r", "\u0085", "\u2029", "\u017f", "\u212a", "\u1680", "\u001f", "\u2003", "\u00bd"};
    static String random() { int n = 1 + below(14); StringBuilder b = new StringBuilder(); for (int i = 0; i < n; i++) b.append(ALPHABET[below(ALPHABET.length)]); return b.toString(); }

    public static void main(String[] args) throws Exception {
        List<String> inputs = new ArrayList<>(Arrays.asList(TRICKY));
        for (int i = 0; i < 1500; i++) inputs.add(random());
        Set<String> cues = new HashSet<>(Arrays.asList("ci", "build"));
        for (String in : inputs) {
            line("S", in, scrub(in));
            String[] p = shapeParse(in); line("P", in, p[0] + "\u0001" + p[1]);
            line("G", in, violation(in, "")); line("G2", in + "\u0002https://example.com/x", violation(in, "https://example.com/x"));
            line("K", "At most 5 words\u0002Must include \"three\"\u0002Must not include “four”\u0003" + in, criteriaCheck(Arrays.asList("At most 5 words", "Must include \"three\"", "Must not include “four”"), in));
            line("K2", "Under 5 words\u0002no more than 3 words\u0002" + in + "\u0003" + in, criteriaCheck(Arrays.asList("Under 5 words", "no more than 3 words", in), in));
            line("T", in, inferred(Arrays.asList(in))); line("T2", in + "\u0002" + in + "1", inferred(Arrays.asList(in, in + "1")));
            line("W", in, wordsOf(in)); line("I", in, String.valueOf(looksLikeIdentifier(in))); line("TK", in, tokens(in));
            line("R", in, recognize(in, cues)); line("D", in, decisions(in));
            line("H", in, Integer.toString(in.hashCode()));
            line("C", in + "\u0002" + in.toUpperCase() + "42", criteriaShape(Arrays.asList(in, in.toUpperCase() + "42")));
            line("L", in, classId("writer", in, Arrays.asList("Keep it under 40 words", in)));
            line("Q", in, sha256hex(in));
        }
        String[] docs = {
            "{\"b\":1.50,\"a\":[true,null,\"x\\n\\u0001\\u007f\\u00e9\\\"\\\\/\"],\"c\":{\"z\":1e3,\"y\":-0,\"x\":\"日本 ✓\"}}", "[]", "{}", "\"s\"", "123", "{\"a\":1,\"a\":2}", "{\"b\":\"\\ud83d\\ude00\",\"a\":\"\\t\\b\\f\\r\"}",
            "{ \"spaced\" : [ 1 , 2 ] }", "{\"k\":1} x", "{\"k\":", "01", "1.", "{\"query\":\"flaky test\",\"limit\":5}", "{\"q\":\"a\\u2028b\\u0085c\"}",
        };
        for (String d : docs) {
            String out;
            try { JsonElement e = Json.Default.parseToJsonElement(d); out = "ok\u0002" + e + "\u0002" + canonical(e); } catch (Exception ex) { out = "err"; }
            line("J", d, out);
            try {
                JsonElement e = Json.Default.parseToJsonElement(d);
                if (e instanceof JsonObject) {
                    LinkedHashMap<String, JsonElement> m = new LinkedHashMap<>();
                    m.put("operation", JsonElementKt.JsonPrimitive("mcp:srv/search_issues")); m.put("args", canonical(e)); m.put("gate", JsonElementKt.JsonPrimitive("McpConsentRun")); m.put("effectHint", JsonElementKt.JsonPrimitive(Boolean.FALSE));
                    String source = new JsonObject(m).toString();
                    line("A", d, source + "\u0002sha256:" + sha256hex(source));
                }
            } catch (Exception ex) { }
        }
    }
}
