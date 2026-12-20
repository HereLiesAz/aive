// Regenerates rust/crates/aive-core/tests/data/jvm_backoff_fixture.txt: Kotlin's `retryBackoffMillis`
// (shared/.../workflow/WorkflowEngine.kt) transcribed into Java, with `String.hashCode()` (the very function Kotlin calls) over
// seeds that include non-ASCII text and surrogate pairs, and attempts that include 0, negatives and the 32-bit extremes. Run:
//   java scripts/gen-jvm-backoff-fixture.java > rust/crates/aive-core/tests/data/jvm_backoff_fixture.txt
// Inputs come from SplitMix64, seed 67. A case is one line:  <attempt> <seed as hex code points, comma separated | -> = <millis>
import java.util.*;

public class gen_jvm_backoff_fixture {
    static long state = 67;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static int below(int n) { return (int) Long.remainderUnsigned(next(), n); }

    static final long BASE = 5_000L, MAX = 60_000L;
    static long retryBackoffMillis(int attempt, String seed) {
        int doublings = Math.max(0, Math.min(10, attempt - 1));
        long raw = Math.min(BASE << doublings, MAX);
        int hash = (seed.hashCode() * 31 + attempt) & 0x7fffffff;
        int jitterPerMille = (hash % 401) - 200;
        return raw + raw * jitterPerMille / 1000;
    }

    public static void main(String[] args) {
        int[] extremes = {Integer.MIN_VALUE, Integer.MIN_VALUE + 1, -1000, -1, 0, 1, 2, 11, 12, 100, Integer.MAX_VALUE - 1, Integer.MAX_VALUE};
        for (int c = 0; c < 2000; c++) {
            int attempt = c < extremes.length * 4 ? extremes[c % extremes.length] : below(4) == 0 ? (int) next() : 1 + below(14);
            int len = below(5) == 0 ? 0 : 1 + below(24);
            StringBuilder seed = new StringBuilder();
            List<String> hex = new ArrayList<>();
            for (int i = 0; i < len; i++) {
                int cp;
                switch (below(4)) {
                    case 0: cp = 0x20 + below(0x5f); break;           // ASCII
                    case 1: cp = 0xA0 + below(0x2000); break;         // Latin to punctuation
                    case 2: cp = 0x4E00 + below(0x5000); break;       // CJK
                    default: cp = 0x1F300 + below(0x300); break;      // supplementary plane: a surrogate pair
                }
                seed.appendCodePoint(cp);
                hex.add(Integer.toHexString(cp));
            }
            System.out.println(attempt + " " + (hex.isEmpty() ? "-" : String.join(",", hex)) + " = " + retryBackoffMillis(attempt, seed.toString()));
        }
    }
}
