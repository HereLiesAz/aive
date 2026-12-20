// Regenerates rust/crates/aive-core/tests/data/jvm_runloop_fixture.txt: the observable behaviour of the run loop
// (docs/RUST-ENGINE-RUNLOOP.md), as a Java transcription of the Kotlin rules in shared/.../workflow (WorkflowEngine,
// WorkflowRunFactory.refreshReadiness, TaskRunTransitions, deriveWorkflowStatus). Run:
//   java scripts/gen-jvm-runloop-fixture.java > rust/crates/aive-core/tests/data/jvm_runloop_fixture.txt
// Inputs come from SplitMix64, seed 71. A case is one line:
//   <mode> <run status> <tasks> <steps> = <step results> ## <snapshot>
// <tasks> is `id:status:attempt:code:message:cond:deps:flags:role:tokens:held:allowance:artifacts:timedOut` joined (artifacts `id~key~notPassed` joined by `+`) by `;` (code and message `-` for none, `_` for spaces; cond `A`, `F=id` or `O=id`;
// deps `a+b` or `-`; flags `-` or letters H human approval, C release check, U undecided failure), in run order.
// <steps> is the inputs of each step joined by `,`, the steps joined by `|`:
//   T<now> tick; U:<id> / D:<id> undecided failure marked / decided; R:<id> release; V:<id>:<code>:<keep|cancel> veto;
//   O:<id>:<session status>:<Pass|Gate|Contract|Rejected>:<usage|->:<id~key joined by +|-> a session report; B:<role>:<budget|-> a role budget; X:<id>:<usage|-> what a stopped session spent;
//   K:<id>:plan:<engine|own>, K:<id>:esc:<yes|no>, K:<id>:timeout, K:<id>:uncertain, K:<id>:human, K:-:cancel keeper commands (approve plan gate, resolve
//   an escalation, escalate a timeout or an uncertain outcome, complete a human approval, cancel); an illegal change is `ERR:<from>><to>`, a finished run `ERR:finished`.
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
        String role = "";
        long tokens, allowance = -1;
        int held, timedOut;
        List<String[]> arts = new ArrayList<>(); // {id, key, notPassed}
        List<String> deps = new ArrayList<>();
        Task copy() {
            Task t = new Task();
            t.timedOut = timedOut; t.role = role; t.tokens = tokens; t.allowance = allowance; t.held = held;
            for (String[] a : arts) t.arts.add(a.clone());
            t.id = id; t.status = status; t.code = code; t.message = message; t.cond = cond; t.target = target;
            t.attempt = attempt; t.undecided = undecided; t.human = human; t.check = check; t.deps = new ArrayList<>(deps);
            return t;
        }
    }

    static String dash(String s) { return s.isEmpty() ? "-" : s; }

    static String artIds(Task t) { List<String> ids = new ArrayList<>(); for (String[] a : t.arts) ids.add(a[0]); return String.join("+", ids); }
    static String artsText(Task t) { List<String> p = new ArrayList<>(); for (String[] a : t.arts) p.add(a[0] + "~" + a[1] + "~" + a[2]); return p.isEmpty() ? "-" : String.join("+", p); }

    static String snapshot(String run, List<Task> tasks) {
        List<Task> sorted = new ArrayList<>(tasks);
        sorted.sort(Comparator.comparing(t -> t.id));
        StringBuilder b = new StringBuilder("run=" + run);
        for (Task t : sorted) {
            b.append(' ').append(t.id).append(':').append(t.status).append(':').append(t.attempt).append(':').append(dash(t.code))
             .append(':').append(dash(t.message.replace(' ', '_'))).append(':').append(t.undecided ? 1 : 0)
             .append(':').append(t.tokens).append(':').append(t.held).append(':').append(t.timedOut).append(':').append(dash(artIds(t)));
        }
        return b.toString();
    }

    static String tasksText(List<Task> tasks) {
        List<String> parts = new ArrayList<>();
        for (Task t : tasks) {
            String cond = t.cond.equals("A") ? "A" : t.cond + "=" + t.target;
            String flags = (t.human ? "H" : "") + (t.check ? "C" : "") + (t.undecided ? "U" : "");
            parts.add(t.id + ":" + t.status + ":" + t.attempt + ":" + dash(t.code) + ":" + dash(t.message.replace(' ', '_')) + ":" + cond + ":" + (t.deps.isEmpty() ? "-" : String.join("+", t.deps)) + ":" + (flags.isEmpty() ? "-" : flags) + ":" + dash(t.role) + ":" + t.tokens + ":" + t.held + ":" + (t.allowance < 0 ? "-" : t.allowance) + ":" + artsText(t) + ":" + t.timedOut);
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
        String run; List<Task> tasks = new ArrayList<>(); Set<String> pending = new TreeSet<>(); Map<String, Long> budgets = new TreeMap<>();
        M copy() { M m = new M(); m.run = run; for (Task t : tasks) m.tasks.add(t.copy()); m.pending = new TreeSet<>(pending); m.budgets = new TreeMap<>(budgets); return m; }
        Task find(String id) { for (Task t : tasks) if (t.id.equals(id)) return t; return null; }
    }

    static final Set<String> STOPPABLE = Set.of("Planning", "Running", "Verifying");

    static void putArt(List<String[]> list, String[] a) {
        for (int i = 0; i < list.size(); i++) if (list.get(i)[0].equals(a[0])) { list.set(i, a); return; }
        list.add(a);
    }

    /** ArtifactRetention.mergeArtifactsKeepingPassed. */
    static List<String[]> mergeKeeping(List<String[]> existing, List<String[]> incoming, boolean hadPassed, boolean attemptPassed) {
        if (incoming.isEmpty()) return existing;
        List<String[]> merged = new ArrayList<>(); for (String[] a : existing) merged.add(a.clone());
        for (String[] art : incoming) {
            String[] held = null; for (String[] h : merged) if (h[0].equals(art[0])) held = h;
            boolean replaces = hadPassed && !attemptPassed && held != null && held[2].equals("0") && !held[1].equals(art[1]);
            if (replaces) putArt(merged, new String[]{art[0] + "#not-passed", art[1], "1"}); else putArt(merged, art.clone());
        }
        return merged;
    }

    static long roleTokens(M n, String role) { long sum = 0; for (Task t : n.tasks) if (t.role.equals(role)) sum += t.tokens; return sum; }

    static boolean isFinished(String run) { return run.equals("Completed") || run.equals("Failed") || run.equals("Cancelled"); }

    /** A keeper command (the WorkflowEngine function of the same name); returns an error text or null. */
    static String keeper(M n, String[] f, List<String> events) {
        String cmd = f[2];
        if (cmd.equals("cancel")) {
            if (isFinished(n.run)) return null;
            for (Task t : n.tasks) if (!t.status.equals("Completed") && !t.status.equals("Failed")) { t.status = "Cancelled"; events.add("TaskCancelled@" + t.id); }
            events.add("WorkflowCancelled@");
            n.run = "Cancelled";
            return null;
        }
        Task t = n.find(f[1]);
        switch (cmd) {
            case "plan": case "esc":
                if (isFinished(n.run)) return "ERR:finished";
                break;
            default: break;
        }
        if (t == null) return "ERR:unknown:" + f[1];
        if (cmd.equals("human")) {
            if (!t.human) return "ERR:nothuman:" + f[1];
            if (isFinished(n.run)) return "ERR:finished";
            if (!t.status.equals("AwaitingApproval") && !ALLOWED.get(t.status).contains("Completed")) return "ERR:" + t.status + ">Completed";
            events.add("TaskCompleted@" + t.id);
            t.status = "Completed"; t.code = "";
            return null;
        }
        String to;
        switch (cmd) {
            case "plan": to = f[3].equals("engine") ? "Ready" : "Running"; break;
            case "esc": to = f[3].equals("yes") ? "Retrying" : "Failed"; break;
            default: to = "Escalated"; break;
        }
        if (!ALLOWED.get(t.status).contains(to)) return "ERR:" + t.status + ">" + to;
        t.status = to;
        switch (cmd) {
            case "plan": t.code = ""; if (f[3].equals("engine")) t.message = ""; break;
            case "esc":
                if (f[3].equals("yes")) { t.attempt++; t.arts.clear(); t.code = ""; t.message = ""; t.timedOut = 0; n.run = "Running"; }
                else { events.add("TaskFailed@" + t.id); events.add("WorkflowFailed@"); n.run = "Failed"; }
                break;
            case "timeout": events.add("HumanDecisionRequired@" + t.id); events.add("TaskEscalated@" + t.id); n.run = "AwaitingHuman"; break;
            default: events.add("HumanDecisionRequired@" + t.id); events.add("TaskEscalated@" + t.id); t.code = "OUTCOME_UNCERTAIN"; t.message = "uncertain outcome"; n.run = "AwaitingHuman"; break;
        }
        return null;
    }

    /** One step; returns the result text, and replaces m's state on success. */
    static String step(M m, List<String> inputs) {
        M n = m.copy();
        List<String> events = new ArrayList<>();
        Set<String> fresh = new LinkedHashSet<>();
        boolean live = !(m.run.equals("Completed") || m.run.equals("Failed") || m.run.equals("Cancelled"));
        for (String in : inputs) {
            String[] f = in.split(":");
            char k = f[0].charAt(0);
            if (k == 'T') continue;
            if (k == 'K') {
                String err = keeper(n, f, events);
                if (err != null) return err;
                continue;
            }
            if (k == 'B') { if (f[2].equals("-")) n.budgets.remove(f[1]); else n.budgets.put(f[1], Long.parseLong(f[2])); continue; }
            Task t = n.find(f[1]);
            if (t == null) return "ERR:unknown:" + f[1];
            switch (k) {
                case 'U': t.undecided = true; break;
                case 'D': t.undecided = false; break;
                case 'S':
                    if (!f[2].equals(t.status) && ALLOWED.get(t.status).contains(f[2])) { t.status = f[2]; t.undecided = false; }
                    break;
                case 'X':
                    if (!f[2].equals("-")) { t.tokens += Long.parseLong(f[2]); events.add("ProviderUsageRecorded@" + t.id); }
                    break;
                case 'O': {
                    if (!live) break;
                    if (t.status.equals("Completed") || t.status.equals("Cancelled")) break;
                    String prev = t.status;
                    String verdict = f[3];
                    if (!f[4].equals("-")) { t.tokens += Long.parseLong(f[4]); events.add("ProviderUsageRecorded@" + t.id); }
                    if (verdict.equals("Rejected") && !prev.equals("Failed")) events.add("VerificationFailed@" + t.id);
                    String mapped = !verdict.equals("Pass") ? "Failed" : f[2].equals("Unknown") ? prev : f[2];
                    String safe = mapped.equals(prev) || ALLOWED.get(prev).contains(mapped) ? mapped : prev;
                    List<String[]> incoming = new ArrayList<>();
                    if (!f[5].equals("-")) for (String a : f[5].split("\\+")) { String[] kv = a.split("~"); incoming.add(new String[]{kv[0], kv[1], "0"}); }
                    List<String[]> merged = mergeKeeping(t.arts, incoming, prev.equals("Completed"), !safe.equals("Failed"));
                    Set<String> before = new HashSet<>(); for (String[] a : t.arts) before.add(a[0]);
                    for (String[] a : merged) if (!before.contains(a[0])) events.add("ArtifactCreated@" + t.id);
                    if (safe.equals("Completed") && !prev.equals("Completed")) events.add("TaskCompleted@" + t.id);
                    t.arts = merged;
                    t.status = safe;
                    switch (verdict) {
                        case "Gate": t.code = "gate-verdict-blocked"; t.message = "verdict Gate"; break;
                        case "Contract": t.code = "OUTPUT_CONTRACT_VIOLATION"; t.message = "verdict Contract"; break;
                        case "Rejected": t.code = "TASK_OUTPUT_REJECTED"; t.message = "verdict Rejected"; break;
                        default: break;
                    }
                    if (safe.equals("Failed") && !prev.equals("Failed")) fresh.add(t.id);
                    break;
                }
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
        if (live) {
            // releaseRoleBudgetHolds
            for (Task t : n.tasks) {
                if (!t.status.equals("Blocked") || !t.code.equals("ROLE_BUDGET_SPENT")) continue;
                Long b = t.role.isEmpty() ? null : n.budgets.get(t.role);
                boolean spent = b != null && roleTokens(n, t.role) >= b;
                if (!spent) { t.status = "Ready"; t.code = ""; t.message = ""; }
            }
        }
        List<String> effects = new ArrayList<>();
        // stopRolesOverBudget
        for (Task t : n.tasks) {
            if (!STOPPABLE.contains(t.status) || t.role.isEmpty()) continue;
            Long budget = n.budgets.get(t.role);
            if (budget == null || roleTokens(n, t.role) < budget) continue;
            effects.add("CancelSession@" + t.id + "#" + t.attempt);
            t.status = "Blocked"; t.attempt++; t.held++; t.code = "ROLE_BUDGET_SPENT"; t.message = "";
        }
        // stopStepsOverAllowance
        for (Task t : n.tasks) {
            if (t.allowance < 0 || !STOPPABLE.contains(t.status) || t.tokens < t.allowance) continue;
            effects.add("CancelSession@" + t.id + "#" + t.attempt);
            t.status = "Failed"; t.code = "STEP_ALLOWANCE_EXCEEDED"; t.message = "";
            fresh.add(t.id);
        }
        for (String id : fresh) { Task t = n.find(id); if (t.status.equals("Failed")) t.undecided = true; }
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
        String derived = derive(n.run, n.tasks);
        if (!derived.equals(n.run)) {
            if (derived.equals("Completed")) events.add("WorkflowCompleted@");
            if (derived.equals("Cancelled")) events.add("WorkflowCancelled@");
        }
        n.run = derived;
        List<String> deltas = new ArrayList<>();
        for (int i = 0; i < n.tasks.size(); i++) {
            Task a = n.tasks.get(i), b = m.tasks.get(i);
            List<String> parts = new ArrayList<>();
            if (!a.status.equals(b.status)) parts.add("s=" + a.status);
            if (!a.code.equals(b.code)) parts.add("c=" + dash(a.code));
            if (!a.message.equals(b.message)) parts.add("m=" + dash(a.message.replace(' ', '_')));
            if (a.attempt != b.attempt) parts.add("a=" + a.attempt);
            if (a.held != b.held) parts.add("h=" + a.held);
            if (a.timedOut != b.timedOut) parts.add("t=" + a.timedOut);
            if (a.tokens != b.tokens) parts.add("k=" + a.tokens);
            if (!artsText(a).equals(artsText(b))) parts.add("f=" + dash(artIds(a)));
            if (!parts.isEmpty()) deltas.add(a.id + ">" + String.join("+", parts));
        }
        boolean runChanged = !n.run.equals(m.run);
        String text = (runChanged ? n.run : "-") + ";" + (deltas.isEmpty() ? "-" : String.join(",", deltas)) + ";" + (events.isEmpty() ? "-" : String.join(",", events)) + ";" + (effects.isEmpty() ? "-" : String.join(",", effects)) + ";" + (!deltas.isEmpty() || runChanged ? 1 : 0);
        m.run = n.run; m.tasks = n.tasks; m.pending = n.pending; m.budgets = n.budgets;
        return text;
    }

    static String settleCase(boolean rich) { return settleCase(rich, false); }
    static String settleCase(boolean rich, boolean keeper) {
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
            if (rich || keeper) {
                t.role = below(4) == 0 ? "" : "r" + below(3);
                t.tokens = below(3) == 0 ? 0 : below(500);
                t.held = below(3);
                t.timedOut = below(3);
                t.allowance = below(4) == 0 ? 100 + below(600) : -1;
                int na = below(3);
                for (int q = 0; q < na; q++) putArt(t.arts, new String[]{"a" + i + "" + below(3), "k" + below(3), below(6) == 0 ? "1" : "0"});
            }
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
                if (keeper && below(2) == 0) {
                    String[] cmds = {"plan:engine", "plan:own", "esc:yes", "esc:no", "timeout", "uncertain", "human", "human"};
                    String cm = cmds[below(cmds.length)];
                    inputs.add(below(30) == 0 ? "K:-:cancel" : "K:" + id + ":" + cm);
                    continue;
                }
                if (rich && below(2) == 0) {
                    int w = below(6);
                    if (w == 0) inputs.add("B:r" + below(3) + ":" + (below(4) == 0 ? "-" : String.valueOf(50 + below(900))));
                    else if (w == 1) inputs.add("X:" + id + ":" + (below(3) == 0 ? "-" : String.valueOf(below(300))));
                    else {
                        String[] sts = {"Planning", "AwaitingApproval", "Running", "Completed", "Completed", "Failed", "Unknown"};
                        String[] vs = {"Pass", "Pass", "Pass", "Pass", "Gate", "Contract", "Rejected"};
                        List<String> arts = new ArrayList<>();
                        int na = below(3);
                        for (int q = 0; q < na; q++) arts.add("a" + id.substring(Math.min(1, id.length())) + below(3) + "~k" + below(3));
                        inputs.add("O:" + id + ":" + sts[below(sts.length)] + ":" + vs[below(vs.length)] + ":" + (below(3) == 0 ? "-" : String.valueOf(below(400))) + ":" + (arts.isEmpty() ? "-" : String.join("+", arts)));
                    }
                    continue;
                }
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
        return (keeper ? "keeper " : rich ? "reconcile " : "settle ") + startRun + " " + start + " " + String.join("|", ins) + " = " + String.join("|", outs) + " ## " + snapshot(m.run, m.tasks);
    }

    public static void main(String[] args) {
        for (int c = 0; c < 400; c++) System.out.println(openCase());
        for (int c = 0; c < 1500; c++) System.out.println(settleCase(false));
        for (int c = 0; c < 2500; c++) System.out.println(settleCase(true));
        for (int c = 0; c < 3000; c++) System.out.println(settleCase(true, true));
    }
}
