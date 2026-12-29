// FROZEN: the Kotlin this drove, or the jar it was driven from (`memoryServer`), is gone, so it cannot be run again. It is kept to say how the fixture was made.
// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_wordnet_fixture.txt: the Kotlin WordNetLexicon (WordNetLexicon.kt) -- WordNet's morphy base forms,
// membership, senses, parts of speech and the synset reads -- DRIVEN FROM THE REAL KOTLIN JAR (the shared-desktop.jar of the memoryServer install): the
// repository's own resource (shared/src/commonMain/composeResources/files/aive-wordnet-v1.txt.gz) is read here and handed to WordNetLexicon.Companion.parse,
// the one place the jar's resource loader is bypassed by hand. Run (any JDK 21; no Gradle), from the repository root:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-wordnet-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_wordnet_fixture.txt
// Strings are "h" + hex of their UTF-8 bytes; "-" is empty. Two kinds of case:
//   I W <hexWord>      O <per pos n,v,a,r: B=baseForms(hex,...) C=contains(0|1) S=senses(ids; n,v only)> ; P=partsOfSpeech
//   I Y <synset>       O <pos> <hex lemmas, "|"-joined> <hypernyms> <derivations> <lexname hex> <isComputing 0|1>
import com.hereliesaz.geministrator.memory.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;
import java.util.zip.GZIPInputStream;

public class gen_jvm_memory_wordnet_fixture {
    static long state = 91;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }
    static String h(String s) { StringBuilder b = new StringBuilder("h"); for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff)); return b.toString(); }
    static String hs(Collection<String> xs) { return xs.isEmpty() ? "-" : xs.stream().map(gen_jvm_memory_wordnet_fixture::h).collect(Collectors.joining(",")); }
    static String ints(int[] a) { return a.length == 0 ? "-" : Arrays.stream(a).mapToObj(Integer::toString).collect(Collectors.joining(",")); }

    public static void main(String[] args) throws Exception {
        byte[] gz = Files.readAllBytes(Paths.get("shared/src/commonMain/composeResources/files/aive-wordnet-v1.txt.gz"));
        String text = new String(new GZIPInputStream(new ByteArrayInputStream(gz)).readAllBytes(), StandardCharsets.UTF_8);
        WordNetLexicon wn = WordNetLexicon.Companion.parse(text);
        List<String> lemmas = new ArrayList<>(), exceptions = new ArrayList<>(), others = new ArrayList<>();
        String section = "";
        for (String line : text.split("\n")) {
            if (line.isEmpty()) continue;
            if (line.startsWith("#")) { if (!line.startsWith("# ")) section = line; continue; }
            String[] c = line.split("\t");
            if (section.equals("#index")) lemmas.add(c[0]);
            else if (section.equals("#exceptions")) exceptions.add(c[1]);
            else if (section.equals("#pos")) others.add(c[0]);
        }
        String[] SUFFIXES = { "", "s", "es", "ed", "ing", "er", "est", "ies", "men", "ses", "xes", "ches", "shes", "zes", "d", "ly" };
        String[] GARBAGE = { "", "a", "zzzzqx", "İstanbul", "ÉCOLE", "naïve", "running", "builds", "mice", "children", "better", "worst", "went", "data", "databases", "Memories", "RECALL", "x", "ss", "s", "es", "ing" };
        List<String> words = new ArrayList<>(Arrays.asList(GARBAGE));
        for (int i = 0; i < 1800; i++) {
            String base = lemmas.get(rnd(lemmas.size()));
            String w = base + SUFFIXES[rnd(SUFFIXES.length)];
            if (chance(8) && w.length() > 2) w = w.substring(0, w.length() - 1);
            if (chance(6)) w = w.toUpperCase(Locale.ROOT);
            if (chance(5) && w.length() > 1) w = w.substring(0, 1).toUpperCase(Locale.ROOT) + w.substring(1);
            words.add(w);
        }
        // Inflections that morphy's detachment rules undo, built from the lemma's own ending, so every rule is met many times.
        for (int made = 0; made < 1800; ) {
            String b = lemmas.get(rnd(lemmas.size()));
            if (b.contains(" ") || b.contains("_") || b.length() < 3) continue;
            String w = null;
            if (b.endsWith("ch") || b.endsWith("sh")) w = b + "es";
            else if (b.endsWith("x") || b.endsWith("z") || b.endsWith("s")) w = b + (chance(50) ? "es" : "");
            else if (b.endsWith("y")) w = b.substring(0, b.length() - 1) + (chance(60) ? "ies" : "ied");
            else if (b.endsWith("man")) w = b.substring(0, b.length() - 3) + "men";
            else if (b.endsWith("e")) w = b + (chance(50) ? "d" : "r");
            else if (chance(30)) w = b + (chance(50) ? "ing" : "ed");
            else if (chance(30)) w = b + (chance(50) ? "er" : "est");
            else if (chance(30)) w = b + b.charAt(b.length() - 1) + "ing";
            if (w == null) continue;
            if (b.endsWith("e") && chance(50)) w = b.substring(0, b.length() - 1) + "ing";
            words.add(w); made++;
        }
        for (int i = 0; i < 700; i++) words.add(exceptions.get(rnd(exceptions.size())));
        for (int i = 0; i < 400; i++) { String o = others.get(rnd(others.size())); words.add(o + SUFFIXES[rnd(SUFFIXES.length)]); }
        StringBuilder out = new StringBuilder();
        WordNetLexicon.Pos[] POS = WordNetLexicon.Pos.values();
        for (String w : words) {
            if (w.contains(" ") || w.contains("\n")) continue;
            List<String> parts = new ArrayList<>();
            for (WordNetLexicon.Pos p : POS) {
                String lower = w.toLowerCase(Locale.ROOT);
                parts.add(p.getCode() + "B=" + hs(wn.baseForms(w, p)) + " C=" + (wn.contains(lower, p) ? 1 : 0) + " S=" + ints(wn.senses(lower, p)));
            }
            out.append("I W ").append(w.isEmpty() ? "-" : h(w)).append('\n');
            out.append("O ").append(String.join(" ; ", parts)).append(" ; P=").append(wn.partsOfSpeech(w).isEmpty() ? "-" : wn.partsOfSpeech(w)).append('\n');
        }
        int count = wn.getSynsetCount();
        List<Integer> computing = new ArrayList<>();
        for (int s = 0; s < count; s++) if (wn.isComputing(s, 3)) computing.add(s);
        for (int i = 0; i < 2500; i++) {
            int s = i < 40 ? i : (i % 4 == 0 && !computing.isEmpty()) ? computing.get(rnd(computing.size())) : rnd(count);
            out.append("I Y ").append(s).append('\n');
            out.append("O ").append(wn.posOf(s).getCode()).append(' ').append(wn.lemmas(s).stream().map(gen_jvm_memory_wordnet_fixture::h).collect(Collectors.joining("|")))
                .append(' ').append(ints(wn.hypernyms(s))).append(' ').append(ints(wn.derivations(s))).append(' ').append(wn.lexname(s).isEmpty() ? "-" : h(wn.lexname(s)))
                .append(' ').append(wn.isComputing(s, 3) ? 1 : 0).append('\n');
        }
        System.out.print(out);
    }
}
