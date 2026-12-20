// Regenerates rust/crates/aive-core/tests/data/jvm_status_fixture.txt: Kotlin's `WorkflowEngine.deriveWorkflowStatus`
// (shared/.../workflow/WorkflowEngine.kt) transcribed into Java over the raw blocking-reason code. Run:
//   java scripts/gen-jvm-status-fixture.java > rust/crates/aive-core/tests/data/jvm_status_fixture.txt
// Inputs come from SplitMix64, seed 31. A case is one line:
//   <runStatus> <taskStatus>:<code|-> ,... | -   =  <derived runStatus>
import java.util.*;

public class gen_jvm_status_fixture {
    static long state = 31;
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

    static boolean runTerminal(String s) { return s.equals("Completed") || s.equals("Failed") || s.equals("Cancelled"); }

    static String derive(String run, List<String[]> tasks) {
        if (runTerminal(run)) return run;
        List<String> statuses = new ArrayList<>();
        for (String[] t : tasks) statuses.add(t[0].equals("Failed") && t[1].equals("OPTIONAL_STEP_SKIPPED") ? "Cancelled" : t[0]);
        boolean nonEmpty = !statuses.isEmpty();
        if (nonEmpty && statuses.stream().allMatch(s -> s.equals("Cancelled"))) return "Cancelled";
        if (nonEmpty && statuses.stream().allMatch(s -> s.equals("Completed") || s.equals("Cancelled"))) return "Completed";
        if (statuses.stream().anyMatch(s -> s.equals("AwaitingApproval") || s.equals("Escalated"))) return "AwaitingHuman";
        if (statuses.stream().anyMatch(s -> s.equals("Failed"))) return "Failed";
        return "Running";
    }

    public static void main(String[] args) {
        String[] codes = {"-", "-", "OPTIONAL_STEP_SKIPPED", "CONDITION_NOT_MET", "SPEND_CAP_STOP"};
        for (int c = 0; c < 1500; c++) {
            String run = c % 3 == 0 ? RUN[below(RUN.length)] : RUN[below(3)];
            int n = c < 20 ? c % 4 : below(7);
            // Biased runs: sometimes everything has settled, so Completed and Cancelled come up.
            int bias = below(4);
            List<String[]> tasks = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String status = bias == 0 ? (below(2) == 0 ? "Completed" : "Cancelled")
                    : bias == 1 ? (below(5) == 0 ? "Failed" : "Completed")
                    : TASK[below(TASK.length)];
                tasks.add(new String[]{status, codes[below(codes.length)]});
            }
            StringBuilder sb = new StringBuilder(run).append(' ');
            if (tasks.isEmpty()) sb.append('-');
            for (int i = 0; i < tasks.size(); i++) sb.append(i > 0 ? "," : "").append(tasks.get(i)[0]).append(':').append(tasks.get(i)[1]);
            System.out.println(sb + " = " + derive(run, tasks));
        }
    }
}
