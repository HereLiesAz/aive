// FROZEN: the Kotlin this drove, or the jar it was driven from (`memoryServer`), is gone, so it cannot be run again. It is kept to say how the fixture was made.
// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_contrast_lexicon_fixture.txt: the Kotlin WordNet contrast lexicon (MemoryContrastLexicon in
// MemoryContrast.kt: synonymy over the three most frequent senses, sameWords, sibling concepts under a common hypernym within two levels) and the
// contrast detector that reads it (MemoryContrast.between / contrasts / anyContrast with a WordNet), DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar of
// the memoryServer install), over the repository's own resource (shared/src/commonMain/composeResources/files/aive-wordnet-v1.txt.gz). Run (any JDK 21; no Gradle),
// from the repository root:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-contrast-lexicon-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_contrast_lexicon_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; lists are comma-joined hex, "-" is empty; "N" is null. SplitMix64, seed 47. Cases:
//   Y <a> <b>                      O <synonyms 0|1>
//   S <hex list> <hex list>        O <sameWords 0|1> <siblings 0|1>
//   B <text> <text>                O N | <frameKey> <frameText> <subject> <leftFiller> <rightFiller> <leftFillerText> <rightFillerText>; then <contrasts 0|1>
//   A <text> <text> <text>         O <anyContrast 0|1>
import com.hereliesaz.geministrator.memory.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;
import java.util.zip.GZIPInputStream;

public class gen_jvm_memory_contrast_lexicon_fixture {
    static long state = 47;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static <T> T pick(List<T> xs) { return xs.get(rnd(xs.size())); }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String hs(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_contrast_lexicon_fixture::h).collect(Collectors.joining(",")); }
    static String o(String s) { return s == null ? "N" : h(s); }
    static int b(boolean v) { return v ? 1 : 0; }

    static final String[] FRAMES = {
        "The %s service uses %s for storage", "We chose %s as the %s of record", "Deploys run on %s every %s",
        "The cache is %s and the queue is %s", "Use %s when you need %s", "The default timeout is %s seconds",
        "Alice prefers %s over %s", "The build uses %s", "The team reviews %s on %s", "Set the mode to %s",
    };

    static String word(List<String> pool) { return pick(pool); }

    public static void main(String[] args) throws Exception {
        byte[] gz = Files.readAllBytes(Paths.get("shared/src/commonMain/composeResources/files/aive-wordnet-v1.txt.gz"));
        String text = new String(new GZIPInputStream(new ByteArrayInputStream(gz)).readAllBytes(), StandardCharsets.UTF_8);
        WordNetLexicon wn = WordNetLexicon.Companion.parse(text);
        MemoryContrastLexicon lex = new MemoryContrastLexicon(wn);
        List<List<String>> synsets = new ArrayList<>();
        Map<Integer, List<Integer>> children = new HashMap<>();
        for (int i = 0; ; i++) {
            try {
                synsets.add(wn.lemmas(i));
                for (int p : wn.hypernyms(i)) children.computeIfAbsent(p, k -> new ArrayList<>()).add(i);
            } catch (RuntimeException e) { break; }
        }
        // single-word lemmas that are not capitalised: what a contrast slot would hold
        List<String> pool = new ArrayList<>();
        for (List<String> ls : synsets) for (String l : ls) if (l.matches("[a-z]{3,12}")) pool.add(l);
        List<Integer> parents = new ArrayList<>();
        for (var e : children.entrySet()) if (e.getValue().size() >= 2) parents.add(e.getKey());
        Collections.sort(parents);
        PrintStream out = System.out;
        // synonyms: same synset, sibling synsets, random
        for (int i = 0; i < 1500; i++) {
            String a, c;
            int kind = rnd(4);
            if (kind == 0) { List<String> ls = pick(synsets); a = pick(ls); c = pick(ls); }
            else if (kind == 1) { int p = pick(parents); List<Integer> ch = children.get(p); a = pick(synsets.get(pick(ch))); c = pick(synsets.get(pick(ch))); }
            else if (kind == 2) { a = word(pool); c = a; }
            else { a = word(pool); c = word(pool); }
            if (!a.matches("[A-Za-z_ .-]+") || !c.matches("[A-Za-z_ .-]+")) { i--; continue; }
            out.println("Y " + h(a) + " " + h(c) + " O " + b(lex.synonyms(a, c)));
        }
        // sameWords / siblings over word lists
        for (int i = 0; i < 2500; i++) {
            List<String> l = new ArrayList<>(), r = new ArrayList<>();
            int kind = rnd(4);
            if (kind <= 1) {
                int p = pick(parents); List<Integer> ch = children.get(p);
                l.add(pick(synsets.get(pick(ch)))); r.add(pick(synsets.get(pick(ch))));
            } else if (kind == 2) {
                List<String> ls = pick(synsets); l.add(pick(ls)); r.add(pick(ls));
                if (rnd(2) == 0) { String w = word(pool); l.add(w); r.add(w); }
            } else {
                for (int k = 0, n = 1 + rnd(3); k < n; k++) l.add(word(pool));
                for (int k = 0, n = 1 + rnd(3); k < n; k++) r.add(word(pool));
            }
            out.println("S " + hs(l) + " " + hs(r) + " O " + b(lex.sameWords(l, r)) + " " + b(lex.siblings(l, r)));
        }
        // the detector with WordNet: two statements of one frame whose filler differs
        List<String> fillerPool = new ArrayList<>(pool.subList(0, Math.min(pool.size(), 4000)));
        List<String[]> pairs = new ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            String frame = pick(Arrays.asList(FRAMES));
            int slots = frame.length() - frame.replace("%s", "").length();
            slots /= 2;
            String[] la = new String[slots], ra = new String[slots];
            int differ = rnd(slots);
            for (int s = 0; s < slots; s++) {
                la[s] = word(pool);
                if (s == differ) {
                    int kind = rnd(3);
                    if (kind == 0) { int p = pick(parents); List<Integer> ch = children.get(p); la[s] = pick(synsets.get(pick(ch))); ra[s] = pick(synsets.get(pick(ch))); }
                    else if (kind == 1) { List<String> ls = pick(synsets); la[s] = pick(ls); ra[s] = pick(ls); }
                    else ra[s] = word(pool);
                } else ra[s] = la[s];
                if (!la[s].matches("[A-Za-z]+") || !ra[s].matches("[A-Za-z]+")) { la[s] = "alpha"; ra[s] = s == differ ? "beta" : "alpha"; }
            }
            String left = String.format(frame, (Object[]) la), right = String.format(frame, (Object[]) ra);
            pairs.add(new String[] { left, right });
            MemoryContrast.Contrast c = MemoryContrast.INSTANCE.between(left, right, wn);
            out.println("B " + h(left) + " " + h(right) + " O " + (c == null ? "N" : String.join(" ", h(c.getFrameKey()), h(c.getFrameText()), h(c.getSubject()), h(c.getLeftFiller()), h(c.getRightFiller()), h(c.getLeftFillerText()), h(c.getRightFillerText()))) + " " + b(MemoryContrast.INSTANCE.contrasts(left, right, wn)));
        }
        for (int i = 0; i < 600; i++) {
            String[] x = pick(pairs), y = pick(pairs);
            List<String> ts = rnd(2) == 0 ? List.of(x[0], x[1], y[0]) : List.of(x[0], y[1], x[1]);
            out.println("A " + h(ts.get(0)) + " " + h(ts.get(1)) + " " + h(ts.get(2)) + " O " + b(MemoryContrast.INSTANCE.anyContrast(ts, wn)));
        }
    }
}
