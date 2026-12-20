// Regenerates rust/crates/aive-core/tests/data/jvm_downstream_fixture.txt: Kotlin's `downstreamOf`
// (shared/.../workflow/WorkflowEngine.kt) transcribed into Java over the same collections (LinkedHashSet, the wave-by-wave
// re-scan of every task). Run:
//   java scripts/gen-jvm-downstream-fixture.java > rust/crates/aive-core/tests/data/jvm_downstream_fixture.txt
// Inputs come from SplitMix64, seed 41. A case is one line:
//   <failed> <id>:<dep,dep|-> <id>:<deps> ... = <id,id,...|->
// (repeated ids, ids that name no task, self edges and cycles all come up).
import java.util.*;

public class gen_jvm_downstream_fixture {
    static long state = 41;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static int below(int n) { return (int) Long.remainderUnsigned(next(), n); }

    static class Task { String id; LinkedHashSet<String> dependsOn = new LinkedHashSet<>(); }

    static Set<String> downstreamOf(List<Task> tasks, String failed) {
        Set<String> found = new LinkedHashSet<>();
        Set<String> frontier = new LinkedHashSet<>(List.of(failed));
        while (!frontier.isEmpty()) {
            Set<String> next = new LinkedHashSet<>();
            for (Task t : tasks) {
                if (found.contains(t.id)) continue;
                boolean any = false;
                for (String d : t.dependsOn) if (frontier.contains(d)) { any = true; break; }
                if (any) next.add(t.id);
            }
            found.addAll(next);
            frontier = next;
        }
        return found;
    }

    public static void main(String[] args) {
        for (int c = 0; c < 1500; c++) {
            int n = c < 20 ? c % 5 : below(12);
            boolean dag = c % 2 == 1;
            List<Task> tasks = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Task t = new Task();
                t.id = (!dag && below(15) == 0 && i > 0) ? "t" + below(i) : "t" + i; // now and then a repeated id
                int deps = below(4);
                for (int d = 0; d < deps; d++) {
                    t.dependsOn.add("t" + (dag ? (i == 0 ? 0 : below(i)) : below(n + 2)));
                }
                if (dag && i == 0) t.dependsOn.clear();
                tasks.add(t);
            }
            String failed = "t" + (dag ? below(Math.max(1, n)) : below(n + 2));
            StringBuilder sb = new StringBuilder(failed);
            for (Task t : tasks) sb.append(' ').append(t.id).append(':').append(t.dependsOn.isEmpty() ? "-" : String.join(",", t.dependsOn));
            Set<String> out = downstreamOf(tasks, failed);
            System.out.println(sb + " = " + (out.isEmpty() ? "-" : String.join(",", out)));
        }
    }
}
