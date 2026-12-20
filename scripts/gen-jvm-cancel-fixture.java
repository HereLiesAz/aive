// Regenerates rust/crates/aive-core/tests/data/jvm_cancel_fixture.txt: Kotlin's `cancelledRunView`
// (shared/.../workflow/WorkflowEngine.kt) transcribed into Java: a run that ended is returned as it is, otherwise every task
// that has not completed or failed becomes Cancelled. Run:
//   java scripts/gen-jvm-cancel-fixture.java > rust/crates/aive-core/tests/data/jvm_cancel_fixture.txt
// Inputs come from SplitMix64, seed 53. A case is one line:
//   <runStatus> <taskStatus,taskStatus|-> = <same | the tasks' statuses afterwards>
import java.util.*;

public class gen_jvm_cancel_fixture {
    static long state = 53;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static int below(int n) { return (int) Long.remainderUnsigned(next(), n); }

    static final String[] RUN = {"Created", "Running", "AwaitingHuman", "Completed", "Failed", "Cancelled"};
    static final String[] TASK = {"Created", "Blocked", "Ready", "Planning", "AwaitingApproval", "Running", "Verifying", "Retrying", "Completed", "Failed", "Escalated", "Cancelled"};

    public static void main(String[] args) {
        for (int c = 0; c < 1200; c++) {
            String run = RUN[below(RUN.length)];
            int n = c < 10 ? c % 3 : below(8);
            List<String> tasks = new ArrayList<>();
            for (int i = 0; i < n; i++) tasks.add(TASK[below(TASK.length)]);
            boolean ended = run.equals("Completed") || run.equals("Failed") || run.equals("Cancelled");
            String result;
            if (ended) result = "same";
            else {
                List<String> after = new ArrayList<>();
                for (String t : tasks) after.add(t.equals("Completed") || t.equals("Failed") ? t : "Cancelled");
                result = after.isEmpty() ? "-" : String.join(",", after);
            }
            System.out.println(run + " " + (tasks.isEmpty() ? "-" : String.join(",", tasks)) + " = " + result);
        }
    }
}
