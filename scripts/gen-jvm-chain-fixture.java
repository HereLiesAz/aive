// Regenerates rust/crates/aive-core/tests/data/jvm_chain_fixture.txt: Kotlin's `EventChain.fold`
// (shared/.../events/EventChain.kt) transcribed into Java, with the JDK's SHA-256 (`MessageDigest`) standing in for Kotlin's
// own `Sha256.hex`; it is also an independent check of both. Payloads are the journal's stored text: JSON of every shape,
// non-ASCII text, surrogate pairs, empty strings and long strings (past one SHA-256 block). Run:
//   java scripts/gen-jvm-chain-fixture.java > rust/crates/aive-core/tests/data/jvm_chain_fixture.txt
// Inputs come from SplitMix64, seed 79. A case is one line:
//   <payloads, each as hex code points joined by '.', separated by ',' | -> = <count> <tip>
// (an empty payload is written as "_").
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public class gen_jvm_chain_fixture {
    static long state = 79;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static int below(int n) { return (int) Long.remainderUnsigned(next(), n); }

    static final String GENESIS = "0".repeat(64);

    static String sha256Hex(byte[] input) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(input);
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }
    static String link(String previous, String payload) throws Exception {
        return sha256Hex((previous + "\n" + payload).getBytes(StandardCharsets.UTF_8));
    }

    public static void main(String[] args) throws Exception {
        for (int c = 0; c < 400; c++) {
            int n = c < 10 ? c % 4 : below(9);
            List<String> payloads = new ArrayList<>();
            List<String> encoded = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                StringBuilder p = new StringBuilder();
                List<String> hex = new ArrayList<>();
                int len = below(6) == 0 ? 0 : below(5) == 0 ? 40 + below(200) : 1 + below(40); // some past one 64-byte block
                for (int j = 0; j < len; j++) {
                    int cp;
                    switch (below(5)) {
                        case 0: cp = 0x20 + below(0x5f); break;       // ASCII
                        case 1: cp = "{}[]\":,\n".charAt(below(8)); break; // JSON punctuation and a newline
                        case 2: cp = 0xA0 + below(0x2000); break;
                        case 3: cp = 0x4E00 + below(0x5000); break;
                        default: cp = 0x1F300 + below(0x300); break;  // a surrogate pair
                    }
                    p.appendCodePoint(cp);
                    hex.add(Integer.toHexString(cp));
                }
                payloads.add(p.toString());
                encoded.add(hex.isEmpty() ? "_" : String.join(".", hex));
            }
            String tip = GENESIS;
            for (String p : payloads) tip = link(tip, p);
            System.out.println((encoded.isEmpty() ? "-" : String.join(",", encoded)) + " = " + payloads.size() + " " + tip);
        }
    }
}
