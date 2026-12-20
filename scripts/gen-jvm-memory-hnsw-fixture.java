// Regenerates rust/crates/aive-memory/tests/data/jvm_memory_hnsw_fixture.txt: the Kotlin HnswVectorIndex (vector/HnswVectorIndex.kt) -- the seeded
// hierarchical navigable small-world graph recall uses past 250,000 memories when the bank saves no vectors -- DRIVEN FROM THE REAL KOTLIN JAR
// (the shared-desktop.jar of the memoryServer install), not transcribed. A case is one index (dimension, m, efConstruction, efSearch, seed) and a list of
// operations; the output is what each answers: the hits of a search (id and raw score bits, in order), whether a removal found its id, size and
// deletedCount after a compaction, and the state at the end.
// Run (any JDK 21; no Gradle), with the install's lib directory as the classpath:
//   java -cp "<memoryServer/build/install/aive-memory/lib>/*" scripts/gen-jvm-memory-hnsw-fixture.java > rust/crates/aive-memory/tests/data/jvm_memory_hnsw_fixture.txt
// Floats are their raw IEEE-754 bits as decimal ints; "-" is empty. Input line
//   I HNSW <dim> <m> <efConstruction> <efSearch> <seed> <ops>
// ops = "/"-joined: U:<id>:<bits,...> (upsert), R:<id> (remove), S:<k>:<excludeEvery>:<bits,...> (search, excluding ids whose number is a multiple of
// excludeEvery; 0 excludes none), C (compact: the index becomes the rebuilt one), E:<efSearch> (set the beam). Output line
//   O <result per op, "/"-joined> ~ <size>,<deletedCount>
// with U -> "-", R -> 1 or 0, S -> "id:bits,id:bits" or "-", C -> "size,deletedCount", E -> "-".
import com.hereliesaz.geministrator.vector.*;
import java.util.*;
import java.util.stream.*;

public class gen_jvm_memory_hnsw_fixture {
    static long state = 71;
    static long next() { state += 0x9E3779B97F4A7C15L; long z = state; z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L; z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL; return z ^ (z >>> 31); }
    static int rnd(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return rnd(100) < percent; }

    static String fbits(float f) { return Integer.toString(Float.floatToRawIntBits(f)); }
    static String vbits(float[] v) { StringBuilder b = new StringBuilder(); for (int i = 0; i < v.length; i++) { if (i > 0) b.append(','); b.append(fbits(v[i])); } return b.toString(); }
    static final StringBuilder out = new StringBuilder();

    static float[] fresh(int dim, boolean coarse) {
        float[] v = new float[dim];
        for (int i = 0; i < dim; i++) v[i] = coarse ? (rnd(5) - 2) : (rnd(2001) - 1000) / 100f;
        if (chance(3)) Arrays.fill(v, 0f);
        return v;
    }

    static void scenario(int index) {
        int dim = 2 + rnd(11);
        int[] ms = { 2, 3, 4, 8, 16, 16 };
        int m = ms[rnd(ms.length)];
        int efC = m + rnd(m < 8 ? 6 : 220);
        int efS = 1 + rnd(80);
        long seed = chance(50) ? 42L : (long) rnd(1 << 30) - (chance(30) ? (1L << 31) : 0);
        boolean big = index % 40 == 39;
        int count = big ? 500 + rnd(300) : 1 + rnd(index % 4 == 0 ? 160 : 40);
        boolean coarse = chance(30);
        HnswVectorIndex idx = new HnswVectorIndex(dim, m, efC, efS, seed);
        List<float[]> pool = new ArrayList<>();
        List<String> ops = new ArrayList<>(), outs = new ArrayList<>();
        int next = 0, maxId = 0;
        for (int step = 0; step < count; step++) {
            int kind = rnd(100);
            if (kind < 70 || pool.isEmpty()) {
                float[] v;
                if (!pool.isEmpty() && chance(25)) { float[] b = pool.get(rnd(pool.size())); v = b.clone(); if (chance(60)) for (int i = 0; i < dim; i++) v[i] += (rnd(21) - 10) / 100f; }
                else v = fresh(dim, coarse);
                pool.add(v);
                int n = chance(15) && maxId > 0 ? rnd(maxId) : next++;
                maxId = Math.max(maxId, n + 1);
                idx.upsert("n" + n, v);
                ops.add("U:n" + n + ":" + vbits(v)); outs.add("-");
            } else if (kind < 80) {
                int n = rnd(Math.max(1, maxId) + 2);
                boolean r = idx.remove("n" + n);
                ops.add("R:n" + n); outs.add(r ? "1" : "0");
            } else if (kind < 97) {
                int k = 1 + rnd(chance(20) ? 90 : 12);
                int ex = chance(50) ? 0 : 2 + rnd(3);
                float[] q = chance(40) && !pool.isEmpty() ? pool.get(rnd(pool.size())).clone() : fresh(dim, coarse);
                final int exf = ex;
                List<VectorHit> hits = idx.search(q, k, id -> exf == 0 || Integer.parseInt(id.substring(1)) % exf != 0);
                ops.add("S:" + k + ":" + ex + ":" + vbits(q));
                outs.add(hits.isEmpty() ? "-" : hits.stream().map(h -> h.getId() + ":" + fbits(h.getScore())).collect(Collectors.joining(",")));
            } else if (kind < 99) {
                idx = idx.compact();
                ops.add("C"); outs.add(idx.getSize() + "," + idx.getDeletedCount());
            } else {
                int e = 1 + rnd(120);
                idx.setEfSearch(e);
                ops.add("E:" + e); outs.add("-");
            }
        }
        // A last search of everything, so every scenario ends on the graph's whole answer.
        float[] q = fresh(dim, coarse);
        List<VectorHit> hits = idx.search(q, 25, id -> true);
        ops.add("S:25:0:" + vbits(q));
        outs.add(hits.isEmpty() ? "-" : hits.stream().map(h -> h.getId() + ":" + fbits(h.getScore())).collect(Collectors.joining(",")));
        out.append("I HNSW ").append(dim).append(' ').append(m).append(' ').append(efC).append(' ').append(efS).append(' ').append(seed).append(' ').append(String.join("/", ops)).append('\n');
        out.append("O ").append(String.join("/", outs)).append(" ~ ").append(idx.getSize()).append(',').append(idx.getDeletedCount()).append('\n');
    }

    public static void main(String[] args) {
        for (int i = 0; i < 400; i++) scenario(i);
        System.out.print(out);
    }
}
