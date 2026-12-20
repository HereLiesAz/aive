// Regenerates rust/crates/aive-core/tests/data/jvm_runloop_fixture.txt: the observable behaviour of the run loop
// (docs/RUST-ENGINE-RUNLOOP.md), as a Java transcription of the Kotlin rules in shared/.../workflow (WorkflowEngine,
// WorkflowRunFactory.refreshReadiness, TaskRunTransitions, deriveWorkflowStatus). Run:
//   java scripts/gen-jvm-runloop-fixture.java > rust/crates/aive-core/tests/data/jvm_runloop_fixture.txt
// Inputs come from SplitMix64, seed 71. A case is one line:
//   <mode> <run status> <tasks> <steps> = <step results> ## <snapshot>
// <tasks> is `id:status:attempt:code:message:cond:deps:flags` joined by `;` (code and message `-` for none, `_` for spaces; cond `A`, `F=id` or `O=id`;
// deps `a+b` or `-`; flags `-` or letters H human approval, C release check, U undecided failure), in run order.
// <steps> is the inputs of each step joined by `,`, the steps joined by `|`:
//   T<now> tick; U:<id> / D:<id> undecided failure marked / decided; R:<id> release; V:<id>:<code>:<keep|cancel> veto;
//   S:<id>:<status> a session observed in that status.
// A step result is `<run status|-> ; deltas ; events ; effects ; <persist 0|1>` or `ERR:<from>><to>`, steps joined by `|`.
// A delta is `id>` and its changes joined by `+`: s=<status>, c=<code|->, m=<message>. An event is `kind@task`, an effect
// `kind@task#attempt`; lists are joined by `,`, `-` for none. The snapshot is `run=<status>` then `id:status:attempt:code:message:undecided`
// per task, sorted by id, a message with `_` for spaces.
import java.util.*;

public class gen_jvm_runloop_fixture {
    static long state = 71;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static int below(int n) { return (int) Long.remainderUnsigned(next(), n); }

    static final String[] STATUSES = {"Created", "Blocked", "Ready", "Planning", "AwaitingApproval", "Running", "Verifying", "Retrying", "Completed", "Failed", "Escalated", "Cancelled"};

    static class Task {
        String id, status, code = "", message = "", cond = "A", target = null;
        int attempt;
        boolean undecided, human, check;
        List<String> deps = new ArrayList<>();
        Task copy() {
            Task t = new Task();
            t.id = id; t.status = status; t.code = code; t.message = message; t.cond = cond; t.target = target;
            t.attempt = attempt; t.undecided = undecided; t.human = human; t.check = check; t.deps = new ArrayList<>(deps);
            return t;
        }
    }

    static String dash(String s) { return s.isEmpty() ? "-" : s; }

    static String snapshot(String run, List<Task> tasks) {
        List<Task> sorted = new ArrayList<>(tasks);
        sorted.sort(Comparator.comparing(t -> t.id));
        StringBuilder b = new StringBuilder("run=" + run);
        for (Task t : sorted) {
            b.append(' ').append(t.id).append(':').append(t.status).append(':').append(t.attempt).append(':').append(dash(t.code))
             .append(':').append(dash(t.message.replace(' ', '_'))).append(':').append(t.undecided ? 1 : 0);
        }
        return b.toString();
    }

    static String tasksText(List<Task> tasks) {
        List<String> parts = new ArrayList<>();
        for (Task t : tasks) {
            String cond = t.cond.equals("A") ? "A" : t.cond + "=" + t.target;
            String flags = (t.human ? "H" : "") + (t.check ? "C" : "") + (t.undecided ? "U" : "");
            parts.add(t.id + ":" + t.status + ":" + t.attempt + ":" + dash(t.code) + ":" + dash(t.message.replace(' ', '_')) + ":" + cond + ":" + (t.deps.isEmpty() ? "-" : String.join("+", t.deps)) + ":" + (flags.isEmpty() ? "-" : flags));
        }
        return String.join(";", parts);
    }

    // ---- open: the rails. A run opened and ticked answers nothing and snapshots as it was.
    static String openCase() {
        int n = 1 + below(7);
        List<Task> tasks = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Task t = new Task();
            t.id = "t" + i;
            t.status = STATUSES[below(STATUSES.length)];
            t.attempt = 1 + below(4);
            String[] codes = {"", "", "ROLE_BUDGET_SPENT", "CONDITION_NOT_MET", "OPTIONAL_STEP_SKIPPED"};
            t.code = codes[below(codes.length)];
            if (!t.code.isEmpty() && below(2) == 0) t.message = "reason " + i + " given";
            t.undecided = below(8) == 0;
            tasks.add(t);
        }
        Collections.shuffle(tasks, new Random(below(1 << 20)));
        String[] runs = {"Created", "Running", "AwaitingHuman", "Completed", "Failed", "Cancelled"};
        String run = runs[below(runs.length)];
        int steps = below(4);
        List<String> in = new ArrayList<>(), out = new ArrayList<>();
        for (int s = 0; s < steps; s++) { in.add("T" + (1000 * (s + 1) + below(900))); out.add("-;-;-;-;0"); }
        if (steps == 0) { in.add("T0"); out.add("-;-;-;-;0"); }
        return "open " + run + " " + tasksText(tasks) + " " + String.join("|", in) + " = " + String.join("|", out) + " ## " + snapshot(run, tasks);
    }

    public static void main(String[] args) {
        for (int c = 0; c < 400; c++) System.out.println(openCase());
    }
}
