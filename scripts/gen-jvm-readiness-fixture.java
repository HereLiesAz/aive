// Regenerates rust/crates/aive-core/tests/data/jvm_readiness_fixture.txt: the dependency half of Kotlin's
// `WorkflowRunFactory.refreshReadiness` (shared/.../workflow/WorkflowRunFactory.kt) transcribed into Java over the same
// collections (insertion-ordered maps for `taskRuns`, `mapNotNull(outcomes::get)`, the `undecidedFailures` view that
// shows a just-failed task as Running, the recursive `hasGrantedApprovalAncestor` with its visited set). It transcribes the
// rule over the raw `blockingReason.code` strings, so the fixture also checks the reduction of a code to what the Rust
// port reads. What it does not transcribe is what refreshReadiness does with the answer (input checks, policy decisions,
// building the new TaskRun): that stays in Kotlin. Run:
//   java scripts/gen-jvm-readiness-fixture.java > rust/crates/aive-core/tests/data/jvm_readiness_fixture.txt
// Inputs come from SplitMix64, seed 23. A case is "C <tasks>", one "T" line per task, then one "S" line per blocked task
// that Kotlin's loop reaches a decision for:
//   T <id> <status|-> <code|-> <undecided> <def> <deps,|-> <always|any|fail> <target|-> <humanApproval>
//   S <id> <waiting|met|metgranted|unreachable>
// status is "-" for a task the run has no TaskRun for; def is 0 for a task the definition does not have (its other
// definition columns are then ignored). The tasks are listed runs first, in run order, then definitions without a run.
import java.util.*;

public class gen_jvm_readiness_fixture {
    static long state = 23;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static int below(int n) { return (int) Long.remainderUnsigned(next(), n); }

    static final String[] STATUSES = {"Created", "Blocked", "Ready", "Planning", "AwaitingApproval", "Running", "Verifying", "Retrying", "Completed", "Failed", "Escalated", "Cancelled"};
    static final String[] CODES = {"-", "CONTRACT_INPUT_MISSING", "EXECUTOR_INTEGRATION_UNAVAILABLE", "ROLE_BUDGET_SPENT", "SPEND_CAP_STOP", "CONDITION_NOT_MET", "APPROVAL_NOT_GRANTED", "OPTIONAL_STEP_SKIPPED", "CHECK_WORK_REFUSED"};

    static class Task {
        String id; String status; String code; boolean undecided; boolean hasDef;
        LinkedHashSet<String> dependsOn = new LinkedHashSet<>(); String cond = "always"; String target = null; boolean human;
    }

    static boolean isTerminal(String s) { return s.equals("Completed") || s.equals("Failed") || s.equals("Escalated") || s.equals("Cancelled"); }

    // The run as the loop reads it: id -> (status, code), with just-failed undecided tasks showing as Running.
    static class R { String status; String code; R(String s, String c) { status = s; code = c; } }

    static boolean isFailureOutcome(R r) {
        switch (r.status) {
            case "Failed": case "Escalated": return true;
            case "Cancelled": return !(r.code.equals("CONDITION_NOT_MET") || r.code.equals("APPROVAL_NOT_GRANTED"));
            default: return false;
        }
    }
    static boolean isSkippedOptional(R r) { return r.status.equals("Failed") && r.code.equals("OPTIONAL_STEP_SKIPPED"); }
    static boolean isSkippedBranch(R r) { return (r.status.equals("Cancelled") && r.code.equals("CONDITION_NOT_MET")) || isSkippedOptional(r); }

    static boolean hasGrantedApprovalAncestor(String taskId, Map<String, Task> defs, Map<String, R> run) {
        Set<String> visited = new HashSet<>();
        return visit(taskId, defs, run, visited);
    }
    static boolean visit(String id, Map<String, Task> defs, Map<String, R> run, Set<String> visited) {
        if (!visited.add(id)) return false;
        Task task = defs.get(id);
        if (task == null) return false;
        for (String dep : task.dependsOn) {
            Task d = defs.get(dep);
            if (d == null) continue;
            R r = run.get(dep);
            if ((d.human && r != null && r.status.equals("Completed")) || visit(dep, defs, run, visited)) return true;
        }
        return false;
    }

    public static void main(String[] args) {
        for (int c = 0; c < 800; c++) {
            int n = c < 30 ? c % 5 : 1 + below(10);
            int ids = n + 2; // a couple of ids that name no task
            List<Task> tasks = new ArrayList<>();
            boolean tame = c % 2 == 1; // half the cases are mostly settled DAGs, so the met and granted-approval paths are covered
            for (int i = 0; i < n; i++) {
                Task t = new Task();
                t.id = "t" + i;
                boolean hasRun = tame ? below(25) != 0 : below(10) != 0;
                String[] settled = {"Completed", "Completed", "Completed", "Failed", "Cancelled", "Escalated"};
                t.status = !hasRun ? "-" : below(3) == 0 ? "Blocked" : tame ? settled[below(settled.length)] : STATUSES[below(STATUSES.length)];
                t.code = below(3) == 0 ? CODES[below(CODES.length)] : below(4) == 0 ? "CONDITION_NOT_MET" : "-";
                if (t.status.equals("-")) t.code = "-";
                t.undecided = below(6) == 0;
                t.hasDef = below(12) != 0;
                int deps = below(4);
                for (int d = 0; d < deps; d++) {
                    if (tame) { if (i > 0) t.dependsOn.add("t" + below(i)); }
                    else t.dependsOn.add("t" + (below(8) == 0 ? below(ids + 2) : below(ids)));
                }
                int k = below(10);
                int tgt = tame ? (i == 0 ? 0 : below(i)) : below(ids);
                if (k < 2) { t.cond = "any"; t.target = "t" + tgt; }
                else if (k < 4) { t.cond = "fail"; t.target = "t" + tgt; }
                t.human = tame ? below(3) == 0 : below(4) == 0;
                tasks.add(t);
            }
            // Runs first, in run order, then definitions without a run.
            List<Task> ordered = new ArrayList<>();
            for (Task t : tasks) if (!t.status.equals("-")) ordered.add(t);
            for (Task t : tasks) if (t.status.equals("-")) ordered.add(t);

            Map<String, Task> defs = new LinkedHashMap<>();
            for (Task t : ordered) if (t.hasDef) defs.put(t.id, t);
            Map<String, R> run = new LinkedHashMap<>();
            Map<String, R> outcomes = new LinkedHashMap<>();
            for (Task t : ordered) {
                if (t.status.equals("-")) continue;
                run.put(t.id, new R(t.status, t.code));
                outcomes.put(t.id, t.undecided && t.status.equals("Failed") ? new R("Running", t.code) : new R(t.status, t.code));
            }

            System.out.println("C " + ordered.size());
            for (Task t : ordered) {
                System.out.println("T " + t.id + " " + t.status + " " + t.code + " " + (t.undecided ? 1 : 0) + " " + (t.hasDef ? 1 : 0) + " "
                    + (t.dependsOn.isEmpty() ? "-" : String.join(",", t.dependsOn)) + " " + t.cond + " " + (t.target == null ? "-" : t.target) + " " + (t.human ? 1 : 0));
            }
            for (Map.Entry<String, R> e : run.entrySet()) {
                String taskId = e.getKey();
                R taskRun = e.getValue();
                if (!taskRun.status.equals("Blocked")) continue;
                if (taskRun.code.equals("EXECUTOR_INTEGRATION_UNAVAILABLE") || taskRun.code.equals("ROLE_BUDGET_SPENT") || taskRun.code.equals("SPEND_CAP_STOP")) continue;
                Task task = defs.get(taskId);
                if (task == null) continue;
                List<R> dependencyRuns = new ArrayList<>();
                for (String d : task.dependsOn) { R r = outcomes.get(d); if (r != null) dependencyRuns.add(r); }
                boolean allTerminal = dependencyRuns.size() == task.dependsOn.size() && dependencyRuns.stream().allMatch(r -> isTerminal(r.status));
                boolean allCompletedOrSkipped = allTerminal && dependencyRuns.stream().allMatch(r -> r.status.equals("Completed") || isSkippedBranch(r));
                boolean anyCompleted = dependencyRuns.isEmpty() || dependencyRuns.stream().anyMatch(r -> r.status.equals("Completed") || isSkippedOptional(r));
                R target = task.cond.equals("always") ? null : outcomes.get(task.target);
                boolean conditionSettled = allTerminal && (target == null || isTerminal(target.status));
                boolean met;
                switch (task.cond) {
                    case "always": met = allCompletedOrSkipped && anyCompleted; break;
                    case "any": met = conditionSettled && target != null; break;
                    default: met = conditionSettled && target != null && isFailureOutcome(target);
                }
                boolean unreachable = task.cond.equals("always")
                    ? allTerminal && !met && dependencyRuns.stream().allMatch(r -> r.status.equals("Completed") || r.status.equals("Cancelled") || isSkippedOptional(r))
                    : conditionSettled && !met;
                String answer = met ? (hasGrantedApprovalAncestor(taskId, defs, run) ? "metgranted" : "met") : unreachable ? "unreachable" : "waiting";
                System.out.println("S " + taskId + " " + answer);
            }
        }
    }
}
