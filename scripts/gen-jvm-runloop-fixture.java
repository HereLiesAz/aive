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
//   S:<id>:<status> a session observed in that status (a change the transition table forbids is ignored, as reconcile does).
// An unknown id or an answer with no question pending is `ERR:unknown:<id>` or `ERR:notpending:<id>`.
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

    // ---- open: a run opened and ticked (with the settling of slice 2: a tick can release tasks and change the run).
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
        M m = new M();
        m.run = run;
        for (Task t : tasks) m.tasks.add(t);
        String start = tasksText(tasks);
        List<String> in = new ArrayList<>(), out = new ArrayList<>();
        for (int s = 0; s < Math.max(steps, 1); s++) { String tick = "T" + (1000 * (s + 1) + below(900)); in.add(tick); out.add(step(m, List.of(tick))); }
        return "open " + run + " " + start + " " + String.join("|", in) + " = " + String.join("|", out) + " ## " + snapshot(m.run, m.tasks);
    }


    // ---- settle (slice 2): the dependency half of refreshReadiness to a fixed point, deriveWorkflowStatus, the release
    // check and TaskRunTransitions, over the machine's own state.
    static final Map<String, Set<String>> ALLOWED = new HashMap<>();
    static void allow(String from, String... to) { ALLOWED.put(from, new HashSet<>(Arrays.asList(to))); }
    static {
        allow("Created", "Blocked", "Ready", "Cancelled");
        allow("Blocked", "Ready", "Running", "Verifying", "Completed", "Failed", "Cancelled");
        allow("Ready", "Blocked", "Planning", "AwaitingApproval", "Running", "Verifying", "Completed", "Failed", "Cancelled");
        allow("Planning", "Blocked", "AwaitingApproval", "Running", "Failed", "Cancelled");
        allow("AwaitingApproval", "Ready", "Running", "Failed", "Retrying", "Escalated", "Cancelled");
        allow("Running", "Blocked", "AwaitingApproval", "Verifying", "Completed", "Failed", "Retrying", "Escalated", "Cancelled");
        allow("Verifying", "Blocked", "Completed", "Retrying", "Failed", "Escalated", "Cancelled");
        allow("Retrying", "Blocked", "Planning", "AwaitingApproval", "Running", "Verifying", "Completed", "Failed", "Escalated", "Cancelled");
        allow("Completed");
        allow("Failed", "Retrying", "Escalated");
        allow("Escalated", "Retrying", "Failed", "Cancelled");
        allow("Cancelled");
    }

    static boolean isTerminal(String s) { return s.equals("Completed") || s.equals("Failed") || s.equals("Escalated") || s.equals("Cancelled"); }
    static boolean isHeld(String c) { return c.equals("EXECUTOR_INTEGRATION_UNAVAILABLE") || c.equals("ROLE_BUDGET_SPENT") || c.equals("SPEND_CAP_STOP"); }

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

    static boolean visit(String id, Map<String, Task> defs, Map<String, Task> run, Set<String> visited) {
        if (!visited.add(id)) return false;
        Task task = defs.get(id);
        if (task == null) return false;
        for (String dep : task.deps) {
            Task d = defs.get(dep);
            if (d == null) continue;
            Task r = run.get(dep);
            if ((d.human && r != null && r.status.equals("Completed")) || visit(dep, defs, run, visited)) return true;
        }
        return false;
    }

    /** settleInKotlin: id -> waiting | met | metgranted | unreachable, for blocked tasks that can move, in run order. */
    static LinkedHashMap<String, String> settle(List<Task> tasks) {
        Map<String, Task> byId = new LinkedHashMap<>();
        Map<String, R> outcomes = new LinkedHashMap<>();
        for (Task t : tasks) {
            byId.put(t.id, t);
            outcomes.put(t.id, t.undecided && t.status.equals("Failed") ? new R("Running", t.code) : new R(t.status, t.code));
        }
        LinkedHashMap<String, String> found = new LinkedHashMap<>();
        for (Task task : tasks) {
            if (!task.status.equals("Blocked") || isHeld(task.code)) continue;
            List<R> dependencyRuns = new ArrayList<>();
            for (String d : task.deps) { R r = outcomes.get(d); if (r != null) dependencyRuns.add(r); }
            boolean allTerminal = dependencyRuns.size() == task.deps.size() && dependencyRuns.stream().allMatch(r -> isTerminal(r.status));
            boolean allCompletedOrSkipped = allTerminal && dependencyRuns.stream().allMatch(r -> r.status.equals("Completed") || isSkippedBranch(r));
            boolean anyCompleted = dependencyRuns.isEmpty() || dependencyRuns.stream().anyMatch(r -> r.status.equals("Completed") || isSkippedOptional(r));
            R target = task.cond.equals("A") ? null : outcomes.get(task.target);
            boolean conditionSettled = allTerminal && (target == null || isTerminal(target.status));
            boolean met;
            switch (task.cond) {
                case "A": met = allCompletedOrSkipped && anyCompleted; break;
                case "O": met = conditionSettled && target != null; break;
                default: met = conditionSettled && target != null && isFailureOutcome(target);
            }
            boolean unreachable = task.cond.equals("A")
                ? allTerminal && !met && dependencyRuns.stream().allMatch(r -> r.status.equals("Completed") || r.status.equals("Cancelled") || isSkippedOptional(r))
                : conditionSettled && !met;
            found.put(task.id, met ? (visit(task.id, byId, byId, new HashSet<>()) ? "metgranted" : "met") : unreachable ? "unreachable" : "waiting");
        }
        return found;
    }

    static String derive(String current, List<Task> tasks) {
        if (current.equals("Completed") || current.equals("Failed") || current.equals("Cancelled")) return current;
        List<String> st = new ArrayList<>();
        for (Task t : tasks) st.add(t.status.equals("Failed") && t.code.equals("OPTIONAL_STEP_SKIPPED") ? "Cancelled" : t.status);
        boolean any = !st.isEmpty();
        if (any && st.stream().allMatch(x -> x.equals("Cancelled"))) return "Cancelled";
        if (any && st.stream().allMatch(x -> x.equals("Completed") || x.equals("Cancelled"))) return "Completed";
        if (st.stream().anyMatch(x -> x.equals("AwaitingApproval") || x.equals("Escalated"))) return "AwaitingHuman";
        if (st.stream().anyMatch(x -> x.equals("Failed"))) return "Failed";
        return "Running";
    }

    static class M {
        String run; List<Task> tasks = new ArrayList<>(); Set<String> pending = new TreeSet<>();
        M copy() { M m = new M(); m.run = run; for (Task t : tasks) m.tasks.add(t.copy()); m.pending = new TreeSet<>(pending); return m; }
        Task find(String id) { for (Task t : tasks) if (t.id.equals(id)) return t; return null; }
    }

    /** One step; returns the result text, and replaces m's state on success. */
    static String step(M m, List<String> inputs) {
        M n = m.copy();
        for (String in : inputs) {
            String[] f = in.split(":");
            char k = f[0].charAt(0);
            if (k == 'T') continue;
            Task t = n.find(f[1]);
            if (t == null) return "ERR:unknown:" + f[1];
            switch (k) {
                case 'U': t.undecided = true; break;
                case 'D': t.undecided = false; break;
                case 'S':
                    if (!f[2].equals(t.status) && ALLOWED.get(t.status).contains(f[2])) { t.status = f[2]; t.undecided = false; }
                    break;
                case 'R':
                    if (!n.pending.remove(f[1])) return "ERR:notpending:" + f[1];
                    t.status = "Ready"; t.code = ""; t.message = "";
                    break;
                default: // V
                    if (!n.pending.remove(f[1])) return "ERR:notpending:" + f[1];
                    if (f[3].equals("cancel")) t.status = "Cancelled";
                    t.code = f[2]; t.message = "veto " + f[2];
                    break;
            }
        }
        List<String> effects = new ArrayList<>();
        boolean moved = true;
        while (moved) {
            moved = false;
            for (Map.Entry<String, String> e : settle(n.tasks).entrySet()) {
                Task t = n.find(e.getKey());
                String a = e.getValue();
                if (a.equals("waiting")) continue;
                if (a.startsWith("met")) {
                    if (t.check) {
                        if (n.pending.add(t.id)) effects.add((a.equals("metgranted") ? "CheckReleaseGranted" : "CheckRelease") + "@" + t.id + "#" + t.attempt);
                    } else { t.status = "Ready"; t.code = ""; t.message = ""; moved = true; }
                } else { t.status = "Cancelled"; t.code = "CONDITION_NOT_MET"; t.message = ""; moved = true; }
            }
        }
        n.run = derive(n.run, n.tasks);
        List<String> deltas = new ArrayList<>();
        for (int i = 0; i < n.tasks.size(); i++) {
            Task a = n.tasks.get(i), b = m.tasks.get(i);
            List<String> parts = new ArrayList<>();
            if (!a.status.equals(b.status)) parts.add("s=" + a.status);
            if (!a.code.equals(b.code)) parts.add("c=" + dash(a.code));
            if (!a.message.equals(b.message)) parts.add("m=" + dash(a.message.replace(' ', '_')));
            if (!parts.isEmpty()) deltas.add(a.id + ">" + String.join("+", parts));
        }
        boolean runChanged = !n.run.equals(m.run);
        String text = (runChanged ? n.run : "-") + ";" + (deltas.isEmpty() ? "-" : String.join(",", deltas)) + ";-;" + (effects.isEmpty() ? "-" : String.join(",", effects)) + ";" + (!deltas.isEmpty() || runChanged ? 1 : 0);
        m.run = n.run; m.tasks = n.tasks; m.pending = n.pending;
        return text;
    }

    static String settleCase() {
        int n = 2 + below(7);
        boolean tame = below(2) == 0;
        M m = new M();
        for (int i = 0; i < n; i++) {
            Task t = new Task();
            t.id = "t" + i;
            t.attempt = 1 + below(3);
            int roll = below(10);
            t.status = i > 0 && roll < 6 ? "Blocked" : roll < 8 ? "Running" : STATUSES[below(STATUSES.length)];
            if (tame && i == 0) t.status = below(3) == 0 ? "Running" : "Completed";
            String[] codes = {"", "", "", "ROLE_BUDGET_SPENT", "CONDITION_NOT_MET", "OPTIONAL_STEP_SKIPPED", "CONTRACT_INPUT_MISSING"};
            t.code = below(5) == 0 ? codes[below(codes.length)] : "";
            if (!t.code.isEmpty() && below(2) == 0) t.message = "reason " + i;
            t.undecided = below(10) == 0;
            int d = below(3);
            for (int k = 0; k < d && i > 0; k++) { String dep = "t" + below(i); if (!t.deps.contains(dep)) t.deps.add(dep); }
            int k = below(10);
            if (i > 0 && k < 2) { t.cond = "O"; t.target = "t" + below(i); }
            else if (i > 0 && k < 4) { t.cond = "F"; t.target = "t" + below(i); }
            t.human = below(4) == 0;
            t.check = below(4) == 0;
            m.tasks.add(t);
        }
        m.run = new String[]{"Created", "Running", "Running", "AwaitingHuman", "Completed", "Failed"}[below(6)];
        String start = tasksText(m.tasks) ;
        String startRun = m.run;
        List<String> ins = new ArrayList<>(), outs = new ArrayList<>();
        int steps = 1 + below(5);
        for (int s = 0; s < steps; s++) {
            List<String> inputs = new ArrayList<>();
            inputs.add("T" + (1000 * (s + 1)));
            int cnt = below(4);
            for (int c = 0; c < cnt; c++) {
                String id = below(25) == 0 ? "zz" : "t" + below(n);
                switch (below(6)) {
                    case 0: inputs.add("U:" + id); break;
                    case 1: inputs.add("D:" + id); break;
                    case 2: case 3: inputs.add("S:" + id + ":" + (below(3) == 0 ? STATUSES[below(STATUSES.length)] : new String[]{"Completed", "Failed", "Running", "Cancelled"}[below(4)])); break;
                    default:
                        List<String> pend = new ArrayList<>(m.pending);
                        String pid = pend.isEmpty() || below(12) == 0 ? id : pend.get(below(pend.size()));
                        if (below(2) == 0) inputs.add("R:" + pid);
                        else inputs.add("V:" + pid + ":" + new String[]{"CONTRACT_INPUT_MISSING", "CHECK_WORK_REFUSED", "APPROVAL_NOT_GRANTED"}[below(3)] + ":" + (below(2) == 0 ? "cancel" : "keep"));
                }
            }
            ins.add(String.join(",", inputs));
            outs.add(step(m, inputs));
        }
        return "settle " + startRun + " " + start + " " + String.join("|", ins) + " = " + String.join("|", outs) + " ## " + snapshot(m.run, m.tasks);
    }

    public static void main(String[] args) {
        for (int c = 0; c < 400; c++) System.out.println(openCase());
        for (int c = 0; c < 1500; c++) System.out.println(settleCase());
    }
}
