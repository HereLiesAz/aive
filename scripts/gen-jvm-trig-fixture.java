// Regenerates rust/crates/aive-core/tests/data/jvm_trig_fixture.txt: what the JVM's StrictMath (fdlibm, the same on every JVM)
// answers for the sine, cosine and `substrateNoise` the Kotlin world uses, so a Rust test can state how far Rust's f64 sin/cos may
// sit from it. Run: java scripts/gen-jvm-trig-fixture.java > rust/crates/aive-core/tests/data/jvm_trig_fixture.txt
// Lines: "N <seed> <noise f32 bits>", "T <arg f32 bits> <sin f64 bits> <cos f64 bits>". Arguments come from SplitMix64, seed 1.
public class gen_jvm_trig_fixture {
    static long state = 1;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    public static void main(String[] args) {
        for (int i = 0; i < 3000; i++) {
            int seed = (int) next();
            double x = StrictMath.sin(seed * 999.0) * 43758.5453;
            float noise = (float) (x - StrictMath.floor(x));
            System.out.println("N " + seed + " " + Float.floatToRawIntBits(noise));
        }
        for (int i = 0; i < 3000; i++) {
            // The world's trig arguments: angles, and the motion field's phase * up to 19 plus a position term, within a few hundred.
            float arg = (float) (((next() >>> 11) / (double) (1L << 53) - .5) * 400.0);
            double s = StrictMath.sin((double) arg), c = StrictMath.cos((double) arg);
            System.out.println("T " + Float.floatToRawIntBits(arg) + " " + Double.doubleToRawLongBits(s) + " " + Double.doubleToRawLongBits(c));
        }
    }
}
