// Regenerates rust/crates/aive-core/tests/data/jvm_runloop_fixture.txt: the observable behaviour of the run loop
// (docs/RUST-ENGINE-RUNLOOP.md), as a Java transcription of the Kotlin rules in shared/.../workflow (WorkflowEngine,
// WorkflowRunFactory.refreshReadiness, TaskRunTransitions, deriveWorkflowStatus). Run:
//   java scripts/gen-jvm-runloop-fixture.java > rust/crates/aive-core/tests/data/jvm_runloop_fixture.txt
// Inputs come from SplitMix64, seed 71. A case is one line:
//   <mode> <run status> <tasks> <steps> = <step results> ## <snapshot>
// <tasks> is `id:status:attempt:code:message:cond:deps:flags:role:tokens:held:allowance:artifacts:timedOut:exec(R|H|O):budgetRole:provider:providerRun:retryNotBefore:estimate:externalRun:timeLimit(O|A|M<n>):clock:progressAt:autoMillis:autoHard:awaits` joined (clock `attempt/started/auto/autoHard/waited/waitingSince|-1/lastSeen/progressAt/softAt|-1/activeEnd|-1`; flags also E effectful, N integration unavailable; exec also S system executor) (artifacts `id~key~notPassed` joined by `+`) by `;` (code and message `-` for none, `_` for spaces; cond `A`, `F=id` or `O=id`;
// deps `a+b` or `-`; flags `-` or letters H human approval, C release check, U undecided failure), in run order.
// <steps> is the inputs of each step joined by `,`, the steps joined by `|`:
//   T<now> tick; U:<id> / D:<id> undecided failure marked / decided; R:<id> release; V:<id>:<code>:<keep|cancel> veto;
//   O:<id>:<session status>:<Pass|Gate|Contract|Rejected>:<usage|->:<id~key joined by +|-> a session report; B:<role>:<budget|-> a role budget; X:<id>:<usage|-> what a stopped session spent;
//   K:<id>:plan:<engine|own>, K:<id>:esc:<yes|no>, K:<id>:timeout, K:<id>:uncertain, K:<id>:human, K:-:cancel keeper commands (approve plan gate, resolve
//   an escalation, escalate a timeout or an uncertain outcome, complete a human approval, cancel); an illegal change is `ERR:<from>><to>`, a finished run `ERR:finished`.
//   Z:<paused 0|1>:<spendStopped 0|1> flags; P:<id>:<provider>:<estimate>:<plan|run> a Prepare answered; Q:<id>:<tokens|->:<plan|own> a draft finished; Y:<id>:<tokens|-> a draft failed;
//   L:<id>:<provider>:<providerRun> a session started; F:<id> a start refused. A run field may carry `@max=<n>@lim=<provider~n+...>@paused@spend` after its status.
//   A:<id>:<0|1> an integration became available or not; E:<id>:<status>:<run|-> an integration answered a dispatch or a poll.
//   C:<id>:<progressAt|->:<autoMillis>:<autoHard>:<awaits 0|1> a creature's clock facts; G:<runCap|->:<hourCap|->:<runKnown>:<runUnpriced 0|1>:<hourKnown>:<hourUnpriced 0|1> the spend caps and spend (micro-dollars).
//   K:-:pause:-, K:-:resume:-, K:-:lift:<id~status~code~message~retry01 joined by +|->, K:-:rewind:<id~status~code~message~role~stopped joined by +|-> the keeper's pause and resume, the lifting of
//   a spend stop and a rewind (a lifecycle case may start with `@paused` and `@spend` after the run status); an unknown task is `ERR:unknown:<id>`.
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
        char exec = 'O';
        String ext = "";
        String limit = "O";
        long[] clock = null; // attempt, started, auto, autoHard, waited, waitingSince(-1), lastSeen, progressAt, softAt(-1), activeEnd(-1)
        long progress = -1, autoMillis, autoHard;
        boolean awaits;
        boolean unavailable, effectful;
        String budgetRole = "", provider = "", providerRun = "";
        long rnb = -1, estimate;
        List<String[]> arts = new ArrayList<>(); // {id, key, notPassed}
        List<String> deps = new ArrayList<>();
        Task copy() {
            Task t = new Task();
            t.timedOut = timedOut; t.limit = limit; t.clock = clock == null ? null : clock.clone(); t.progress = progress; t.autoMillis = autoMillis; t.autoHard = autoHard; t.awaits = awaits; t.ext = ext; t.unavailable = unavailable; t.effectful = effectful; t.exec = exec; t.budgetRole = budgetRole; t.provider = provider; t.providerRun = providerRun; t.rnb = rnb; t.estimate = estimate; t.role = role; t.tokens = tokens; t.allowance = allowance; t.held = held;
            for (String[] a : arts) t.arts.add(a.clone());
            t.id = id; t.status = status; t.code = code; t.message = message; t.cond = cond; t.target = target;
            t.attempt = attempt; t.undecided = undecided; t.human = human; t.check = check; t.deps = new ArrayList<>(deps);
            return t;
        }
    }

    static String dash(String s) { return s.isEmpty() ? "-" : s; }

    static String clockCsv(Task t) { StringBuilder b = new StringBuilder(); for (int i = 0; i < t.clock.length; i++) { if (i > 0) b.append('/'); b.append(t.clock[i]); } return b.toString(); }
    static String clockText(Task t) {
        if (t.clock == null) return "-";
        long[] c = t.clock; StringBuilder b = new StringBuilder();
        for (int i = 0; i < c.length; i++) { if (i > 0) b.append('/'); b.append((i == 5 || i == 8 || i == 9) && c[i] < 0 ? "-" : String.valueOf(c[i])); }
        return b.toString();
    }
    static String artIds(Task t) { List<String> ids = new ArrayList<>(); for (String[] a : t.arts) ids.add(a[0]); return String.join("+", ids); }
    static String artsText(Task t) { List<String> p = new ArrayList<>(); for (String[] a : t.arts) p.add(a[0] + "~" + a[1] + "~" + a[2]); return p.isEmpty() ? "-" : String.join("+", p); }

    static String snapshot(String run, List<Task> tasks) {
        List<Task> sorted = new ArrayList<>(tasks);
        sorted.sort(Comparator.comparing(t -> t.id));
        StringBuilder b = new StringBuilder("run=" + run);
        for (Task t : sorted) {
            b.append(' ').append(t.id).append(':').append(t.status).append(':').append(t.attempt).append(':').append(dash(t.code))
             .append(':').append(dash(t.message.replace(' ', '_'))).append(':').append(t.undecided ? 1 : 0)
             .append(':').append(t.tokens).append(':').append(t.held).append(':').append(t.timedOut).append(':').append(dash(t.provider)).append(':').append(dash(t.providerRun)).append(':').append(t.rnb < 0 ? "-" : String.valueOf(t.rnb)).append(':').append(t.estimate).append(':').append(dash(t.ext)).append(':').append(clockText(t)).append(':').append(dash(artIds(t)));
        }
        return b.toString();
    }

    static String tasksText(List<Task> tasks) {
        List<String> parts = new ArrayList<>();
        for (Task t : tasks) {
            String cond = t.cond.equals("A") ? "A" : t.cond + "=" + t.target;
            String flags = (t.human ? "H" : "") + (t.check ? "C" : "") + (t.undecided ? "U" : "") + (t.effectful ? "E" : "") + (t.unavailable ? "N" : "");
            parts.add(t.id + ":" + t.status + ":" + t.attempt + ":" + dash(t.code) + ":" + dash(t.message.replace(' ', '_')) + ":" + cond + ":" + (t.deps.isEmpty() ? "-" : String.join("+", t.deps)) + ":" + (flags.isEmpty() ? "-" : flags) + ":" + dash(t.role) + ":" + t.tokens + ":" + t.held + ":" + (t.allowance < 0 ? "-" : t.allowance) + ":" + artsText(t) + ":" + t.timedOut + ":" + t.exec + ":" + dash(t.budgetRole) + ":" + dash(t.provider) + ":" + dash(t.providerRun) + ":" + (t.rnb < 0 ? "-" : t.rnb) + ":" + t.estimate + ":" + dash(t.ext) + ":" + t.limit + ":" + (t.clock == null ? "-" : clockCsv(t)) + ":" + (t.progress < 0 ? "-" : t.progress) + ":" + t.autoMillis + ":" + t.autoHard + ":" + (t.awaits ? 1 : 0));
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
        long maxConc = 4294967295L; Map<String, Long> limits = new TreeMap<>(); boolean paused, spend, tripped; long now; long runCap = -1, hourCap = -1, runKnown, hourKnown; boolean runUnpriced, hourUnpriced;
        Set<String> dispatching = new TreeSet<>(), polling = new TreeSet<>(); Set<String> asking = new TreeSet<>(); Set<String> vetoed = new TreeSet<>(), refused = new TreeSet<>(); Map<String, String[]> starting = new TreeMap<>(); Map<String, String> drafting = new TreeMap<>();
        M copy() { M m = new M(); m.run = run; m.maxConc = maxConc; m.limits = new TreeMap<>(limits); m.paused = paused; m.spend = spend; m.tripped = tripped; m.runCap = runCap; m.hourCap = hourCap; m.runKnown = runKnown; m.hourKnown = hourKnown; m.runUnpriced = runUnpriced; m.hourUnpriced = hourUnpriced; m.now = now; m.asking = new TreeSet<>(asking); m.dispatching = new TreeSet<>(dispatching); m.polling = new TreeSet<>(polling); for (Map.Entry<String, String[]> e : starting.entrySet()) m.starting.put(e.getKey(), e.getValue().clone()); m.drafting = new TreeMap<>(drafting); for (Task t : tasks) m.tasks.add(t.copy()); m.pending = new TreeSet<>(pending); m.budgets = new TreeMap<>(budgets); m.vetoed = new TreeSet<>(vetoed); m.refused = new TreeSet<>(refused); return m; }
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


    static boolean activeStatus(String s) { return STOPPABLE.contains(s); }
    static long freeSlots(M n) {
        long active = 0; for (Task t : n.tasks) if (activeStatus(t.status)) active++;
        long outstanding = n.asking.size() + n.starting.size() + n.drafting.size();
        return Math.max(0, n.maxConc - (active + outstanding));
    }
    static long inFlight(M n, String role, String except) {
        long sum = 0;
        for (Task t : n.tasks) if (t.budgetRole.equals(role) && !t.id.equals(except) && ((activeStatus(t.status) && t.tokens == 0) || n.starting.containsKey(t.id) || n.drafting.containsKey(t.id))) sum += t.estimate;
        return sum;
    }
    static long providerActive(M n, String provider, String except) {
        long c = 0;
        for (Task t : n.tasks) if (activeStatus(t.status) && t.provider.equals(provider) && !t.id.equals(except)) c++;
        for (Map.Entry<String, String[]> e : n.starting.entrySet()) if (e.getValue()[0].equals(provider) && !e.getKey().equals(except)) c++;
        for (Map.Entry<String, String> e : n.drafting.entrySet()) if (e.getValue().equals(provider) && !e.getKey().equals(except)) c++;
        return c;
    }
    static String moveTo(Task t, String to) { return ALLOWED.get(t.status).contains(to) ? null : "ERR:" + t.status + ">" + to; }

    /** Answers to the dispatch effects and the flags; returns an error text or null. */
    static String dispatchInput(M n, String[] f, List<String> events, List<String> asked, Set<String> fresh) {
        char k = f[0].charAt(0);
        if (k == 'Z') { n.paused = f[1].equals("1"); n.spend = f[2].equals("1"); if (!n.spend) n.tripped = false; return null; }
        Task t = n.find(f[1]);
        if (t == null) return "ERR:unknown:" + f[1];
        switch (k) {
            case 'P': {
                if (!n.asking.remove(f[1])) return "ERR:notpending:" + f[1];
                long est = Long.parseLong(f[3]);
                t.estimate = est;
                String role = t.budgetRole;
                if (!role.isEmpty() && n.budgets.containsKey(role)) {
                    long reserved = inFlight(n, role, t.id);
                    if (reserved > 0 && roleTokens(n, role) + reserved + est > n.budgets.get(role)) { n.refused.add(t.id); return null; }
                }
                long limit = n.limits.getOrDefault(f[2], 4294967295L);
                if (providerActive(n, f[2], t.id) >= limit) { n.refused.add(t.id); return null; }
                if (f[4].equals("plan")) { n.drafting.put(t.id, f[2]); asked.add("DraftPlan@" + t.id + "#" + t.attempt); }
                else { n.starting.put(t.id, new String[]{f[2], "0"}); asked.add("StartSession@" + t.id + "#" + t.attempt); }
                return null;
            }
            case 'Q': {
                String provider = n.drafting.remove(f[1]);
                if (provider == null) return "ERR:notpending:" + f[1];
                if (!f[2].equals("-")) t.tokens += Long.parseLong(f[2]);
                if (f[3].equals("plan")) {
                    String err = moveTo(t, "AwaitingApproval"); if (err != null) return err;
                    t.status = "AwaitingApproval"; t.provider = provider; t.providerRun = ""; t.code = "";
                    events.add("HumanDecisionRequired@" + t.id);
                } else {
                    long limit = n.limits.getOrDefault(provider, 4294967295L);
                    if (freeSlots(n) > 0 && providerActive(n, provider, t.id) < limit) { n.starting.put(t.id, new String[]{provider, "1"}); asked.add("StartSession@" + t.id + "#" + t.attempt); }
                    else n.refused.add(t.id);
                }
                return null;
            }
            case 'Y': {
                if (n.drafting.remove(f[1]) == null) return "ERR:notpending:" + f[1];
                if (!f[2].equals("-")) t.tokens += Long.parseLong(f[2]);
                String err = moveTo(t, "Failed"); if (err != null) return err;
                t.status = "Failed"; fresh.add(t.id);
                return null;
            }
            case 'L': {
                String[] st = n.starting.remove(f[1]);
                if (st == null) return "ERR:notpending:" + f[1];
                boolean planning = st[1].equals("1");
                String to = planning ? "Planning" : "Running";
                String err = moveTo(t, to); if (err != null) return err;
                t.status = to; t.provider = f[2]; t.providerRun = f[3]; t.role = t.budgetRole; t.code = ""; t.message = "";
                if (!n.run.equals("AwaitingHuman")) n.run = "Running";
                events.add("AgentAssigned@" + t.id); events.add("ExecutorAssigned@" + t.id); events.add("TaskStarted@" + t.id);
                return null;
            }
            default: { // F
                if (n.starting.remove(f[1]) == null) return "ERR:notpending:" + f[1];
                String err = moveTo(t, "Failed"); if (err != null) return err;
                t.status = "Failed"; fresh.add(t.id);
                return null;
            }
        }
    }

    static void dispatch(M n, List<String> events, List<String> effects) {
        long slots = freeSlots(n);
        for (Task t : n.tasks) {
            if (slots == 0) break;
            boolean due = t.status.equals("Ready") || (t.status.equals("Retrying") && (t.rnb < 0 ? 0 : t.rnb) <= n.now);
            if (!due || n.asking.contains(t.id) || n.refused.contains(t.id) || n.starting.containsKey(t.id) || n.drafting.containsKey(t.id)) continue;
            if (t.exec == 'H') {
                if (moveTo(t, "AwaitingApproval") == null) { t.status = "AwaitingApproval"; t.code = ""; events.add("HumanDecisionRequired@" + t.id); }
            } else if (t.exec == 'R') {
                String role = t.budgetRole;
                boolean spent = !role.isEmpty() && n.budgets.containsKey(role) && roleTokens(n, role) >= n.budgets.get(role);
                if (spent) {
                    if (moveTo(t, "Blocked") == null) { t.status = "Blocked"; t.role = role; t.code = "ROLE_BUDGET_SPENT"; t.message = ""; }
                } else { n.asking.add(t.id); effects.add("Prepare@" + t.id + "#" + t.attempt); slots--; }
            }
        }
    }


    static final String UNAVAIL = "EXECUTOR_INTEGRATION_UNAVAILABLE";

    static String executorInput(M n, String[] f, List<String> events, Set<String> fresh) {
        Task t = n.find(f[1]);
        if (t == null) return "ERR:unknown:" + f[1];
        if (f[0].equals("A")) { t.unavailable = f[2].equals("0"); return null; }
        if (!n.dispatching.remove(f[1]) && !n.polling.remove(f[1])) return "ERR:notpending:" + f[1];
        String prev = t.status;
        if (!f[2].equals(prev)) { String err = moveTo(t, f[2]); if (err != null) return err; t.status = f[2]; }
        if (!f[3].equals("-")) t.ext = f[3];
        if (f[2].equals("Completed") && !prev.equals("Completed")) events.add("TaskCompleted@" + t.id);
        if (f[2].equals("Failed") && !prev.equals("Failed")) fresh.add(t.id);
        return null;
    }

    static void systemExecutors(M n, List<String> events, List<String> effects) {
        for (Task t : n.tasks) {
            if (t.exec != 'S') continue;
            if (t.status.equals("Blocked") && t.code.equals(UNAVAIL) && !t.unavailable) {
                String to = t.ext.isEmpty() ? "Ready" : "Running";
                if (moveTo(t, to) == null) { t.status = to; t.code = ""; t.message = ""; }
            }
            boolean blockable = Set.of("Ready", "Retrying", "Running", "Verifying").contains(t.status);
            if (blockable && t.unavailable) {
                boolean dispatched = t.status.equals("Running") || t.status.equals("Verifying");
                if (dispatched && t.ext.isEmpty() && t.effectful) {
                    if (moveTo(t, "Escalated") == null) {
                        t.status = "Escalated"; events.add("HumanDecisionRequired@" + t.id); events.add("TaskEscalated@" + t.id);
                        t.code = "OUTCOME_UNCERTAIN"; t.message = ""; effects.add("EnsureGate@" + t.id + "#" + t.attempt); n.run = "AwaitingHuman";
                    }
                } else if (moveTo(t, "Blocked") == null) { t.status = "Blocked"; t.code = UNAVAIL; t.message = ""; }
                continue;
            }
            if (t.unavailable) continue;
            if (t.ext.isEmpty() && (t.status.equals("Ready") || t.status.equals("Retrying")) && !n.dispatching.contains(t.id)) {
                n.dispatching.add(t.id); effects.add("DispatchExecutor@" + t.id + "#" + t.attempt);
            } else if ((t.status.equals("Running") || t.status.equals("Verifying")) && !n.polling.contains(t.id)) {
                n.polling.add(t.id); effects.add("PollExecutor@" + t.id + "#" + t.attempt);
            }
        }
    }


    static long activeMs(long[] c, long now) { long open = c[5] >= 0 ? Math.max(0, now - c[5]) : 0; return Math.max(0, now - c[1] - c[4] - open); }
    static long[] stepClock(long[] clock, long now, boolean counting, long progress) {
        long[] n = clock.clone();
        long at = Math.max(now, clock[6]);
        long gap = at - clock[6];
        if (gap > 120000 && clock[5] < 0) { n[4] += gap; n[6] = at; }
        if (!counting && n[5] < 0) { n[5] = at; n[6] = at; }
        else if (counting && n[5] >= 0) { n[4] += Math.max(0, at - n[5]); n[5] = -1; n[6] = at; }
        if (progress >= 0 && progress > n[7]) { if (at - n[6] >= 60000) { n[7] = Math.min(progress, at); n[6] = at; } }
        if (at - n[6] >= 60000) n[6] = at;
        return n;
    }
    static long hardFor(long a) { return a <= 0 ? 0 : Math.max(a * 2, a + 300000); }

    static void deadlines(M n, List<String> effects, Set<String> fresh) {
        for (Task t : n.tasks) {
            if (!STOPPABLE.contains(t.status)) continue;
            long[] old = (t.clock != null && t.clock[0] == t.attempt) ? t.clock : new long[]{t.attempt, n.now, t.autoMillis, t.autoHard, 0, -1, n.now, n.now, -1, -1};
            boolean counting = !t.awaits && !n.paused && !n.spend;
            long[] clock = stepClock(old, n.now, counting, t.progress);
            long allowed, hard;
            if (t.limit.equals("A")) { allowed = clock[2]; hard = clock[3]; }
            else if (t.limit.equals("O")) { allowed = 0; hard = 0; }
            else { allowed = Long.parseLong(t.limit.substring(1)) * 60000; hard = hardFor(allowed); }
            String verdict = "ok";
            if (!(allowed <= 0 || !counting)) {
                long active = activeMs(clock, n.now);
                if (active >= hard) verdict = "hard";
                else if (active < allowed) verdict = "ok";
                else {
                    long window = Math.max(120000, Math.min(600000, allowed / 10));
                    if (t.progress >= 0 && n.now - Math.max(t.progress, clock[7]) >= window) verdict = "hard";
                    else verdict = clock[8] < 0 ? "soft" : "ok";
                }
            }
            if (verdict.equals("soft")) { clock[8] = n.now; effects.add("NoteSoftDeadline@" + t.id + "#" + t.attempt); }
            else if (verdict.equals("hard")) {
                clock[9] = activeMs(clock, n.now);
                t.status = "Failed"; t.timedOut++; fresh.add(t.id); effects.add("CancelSession@" + t.id + "#" + t.attempt);
            }
            t.clock = clock;
        }
    }

    static void spendBreaker(M n, List<String> effects) {
        if (n.tripped || n.spend) return;
        String kind = null;
        if (n.runCap >= 0 && n.runKnown >= n.runCap) kind = "SpendStopRunCost";
        else if (n.runCap >= 0 && n.runUnpriced) kind = "SpendStopRunCostUnknown";
        else if (n.hourCap >= 0 && (n.hourUnpriced || n.hourKnown >= n.hourCap)) kind = "SpendStopHourly";
        if (kind != null) { n.tripped = true; effects.add(kind + "@#0"); }
    }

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
        if (cmd.equals("pause") || cmd.equals("resume")) {
            if (!isFinished(n.run)) n.paused = cmd.equals("pause");
            return null;
        }
        if (cmd.equals("lift")) {
            if (isFinished(n.run) || !n.spend) return null;
            if (!f[3].equals("-")) for (String part : f[3].split("\\+")) {
                String[] r = part.split("~");
                Task rt = n.find(r[0]);
                if (rt == null) return "ERR:unknown:" + r[0];
                if (r[4].equals("1")) {
                    rt.status = "Retrying"; rt.attempt++; rt.held++; rt.provider = ""; rt.providerRun = ""; rt.ext = ""; rt.code = ""; rt.message = "";
                } else {
                    rt.status = r[1]; rt.code = r[2].equals("-") ? "" : r[2]; rt.message = r[3].equals("-") ? "" : r[3].replace('_', ' ');
                }
            }
            boolean allDone = !n.tasks.isEmpty(), waiting = false;
            for (Task x : n.tasks) { if (!x.status.equals("Completed")) allDone = false; if (x.status.equals("AwaitingApproval") || x.status.equals("Escalated")) waiting = true; }
            n.run = allDone ? "Completed" : waiting ? "AwaitingHuman" : "Running";
            n.spend = false; n.tripped = false;
            return null;
        }
        if (cmd.equals("rewind")) {
            if (isFinished(n.run)) return "ERR:finished";
            if (!f[3].equals("-")) for (String part : f[3].split("\\+")) {
                String[] r = part.split("~");
                Task rt = n.find(r[0]);
                if (rt == null) return "ERR:unknown:" + r[0];
                rt.status = r[1]; rt.attempt++; rt.tokens += Long.parseLong(r[5]); rt.held = 0; rt.timedOut = 0; rt.arts.clear();
                rt.code = r[2].equals("-") ? "" : r[2]; rt.message = r[3].equals("-") ? "" : r[3].replace('_', ' '); rt.role = r[4].equals("-") ? "" : r[4];
                rt.provider = ""; rt.providerRun = ""; rt.ext = ""; rt.rnb = -1; rt.estimate = 0; rt.clock = null; rt.progress = -1; rt.autoMillis = 0; rt.autoHard = 0; rt.awaits = false; rt.undecided = false;
                n.pending.remove(rt.id); n.vetoed.remove(rt.id); n.refused.remove(rt.id); n.dispatching.remove(rt.id); n.polling.remove(rt.id); n.asking.remove(rt.id); n.starting.remove(rt.id); n.drafting.remove(rt.id);
            }
            n.run = "Running";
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
        List<String> answered = new ArrayList<>();
        boolean live = !(m.run.equals("Completed") || m.run.equals("Failed") || m.run.equals("Cancelled"));
        for (String in : inputs) {
            String[] f = in.split(":");
            char k = f[0].charAt(0);
            if (k == 'T') { n.now = Long.parseLong(f[0].substring(1)); n.vetoed.clear(); n.refused.clear(); continue; }
            if (k == 'C') {
                Task ct = n.find(f[1]);
                if (ct == null) return "ERR:unknown:" + f[1];
                ct.progress = f[2].equals("-") ? -1 : Long.parseLong(f[2]); ct.autoMillis = Long.parseLong(f[3]); ct.autoHard = Long.parseLong(f[4]); ct.awaits = f[5].equals("1");
                continue;
            }
            if (k == 'G') {
                n.runCap = f[1].equals("-") ? -1 : Long.parseLong(f[1]); n.hourCap = f[2].equals("-") ? -1 : Long.parseLong(f[2]);
                n.runKnown = Long.parseLong(f[3]); n.runUnpriced = f[4].equals("1"); n.hourKnown = Long.parseLong(f[5]); n.hourUnpriced = f[6].equals("1");
                continue;
            }
            if (k == 'A' || k == 'E') {
                String err = executorInput(n, f, events, fresh);
                if (err != null) return err;
                continue;
            }
            if (k == 'Z' || k == 'P' || k == 'Q' || k == 'Y' || k == 'L' || k == 'F') {
                List<String> got = new ArrayList<>();
                String err = dispatchInput(n, f, events, got, fresh);
                if (err != null) return err;
                answered.addAll(got);
                continue;
            }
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
                    if (f[3].equals("cancel")) t.status = "Cancelled"; else n.vetoed.add(t.id);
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
        List<String> effects = new ArrayList<>(answered);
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
        if (live) { deadlines(n, effects, fresh); spendBreaker(n, effects); }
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
                        if (!n.vetoed.contains(t.id) && n.pending.add(t.id)) effects.add((a.equals("metgranted") ? "CheckReleaseGranted" : "CheckRelease") + "@" + t.id + "#" + t.attempt);
                    } else { t.status = "Ready"; t.code = ""; t.message = ""; moved = true; }
                } else { t.status = "Cancelled"; t.code = "CONDITION_NOT_MET"; t.message = ""; moved = true; }
            }
        }
        if (live) systemExecutors(n, events, effects);
        if (live && !n.paused && !n.spend) dispatch(n, events, effects);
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
            if (a.timedOut != b.timedOut) parts.add("t=" + a.timedOut);
            if (a.held != b.held) parts.add("h=" + a.held);
            if (!clockText(a).equals(clockText(b))) parts.add("w=" + clockText(a));
            if (a.tokens != b.tokens) parts.add("k=" + a.tokens);
            if (!a.ext.equals(b.ext)) parts.add("e=" + dash(a.ext));
            if (!a.provider.equals(b.provider)) parts.add("p=" + dash(a.provider));
            if (!a.providerRun.equals(b.providerRun)) parts.add("r=" + dash(a.providerRun));
            if (!artsText(a).equals(artsText(b))) parts.add("f=" + dash(artIds(a)));
            if (!parts.isEmpty()) deltas.add(a.id + ">" + String.join("+", parts));
        }
        boolean runChanged = !n.run.equals(m.run);
        String text = (runChanged ? n.run : "-") + ";" + (deltas.isEmpty() ? "-" : String.join(",", deltas)) + ";" + (events.isEmpty() ? "-" : String.join(",", events)) + ";" + (effects.isEmpty() ? "-" : String.join(",", effects)) + ";" + (!deltas.isEmpty() || runChanged ? 1 : 0);
        m.run = n.run; m.tasks = n.tasks; m.pending = n.pending; m.vetoed = n.vetoed; m.refused = n.refused; m.budgets = n.budgets; m.paused = n.paused; m.spend = n.spend; m.tripped = n.tripped; m.runCap = n.runCap; m.hourCap = n.hourCap; m.runKnown = n.runKnown; m.hourKnown = n.hourKnown; m.runUnpriced = n.runUnpriced; m.hourUnpriced = n.hourUnpriced; m.now = n.now; m.dispatching = n.dispatching; m.polling = n.polling; m.asking = n.asking; m.starting = n.starting; m.drafting = n.drafting;
        return text;
    }


    static String dispatchCase() {
        int n = 2 + below(6);
        M m = new M();
        for (int i = 0; i < n; i++) {
            Task t = new Task();
            t.id = "t" + i;
            t.attempt = 1 + below(3);
            String[] sts = {"Ready", "Ready", "Ready", "Running", "Planning", "Retrying", "Blocked", "Completed", "Failed"};
            t.status = sts[below(sts.length)];
            int e = below(10);
            t.exec = e < 6 ? 'R' : e < 8 ? 'H' : 'O';
            t.budgetRole = below(5) == 0 ? "" : "r" + below(3);
            t.role = t.budgetRole;
            t.tokens = below(3) == 0 ? below(400) : 0;
            t.estimate = below(3) == 0 ? 0 : 20 + below(200);
            if (activeStatus(t.status)) t.provider = "p" + below(3);
            if (t.status.equals("Retrying")) t.rnb = below(2) == 0 ? -1 : 500 + below(4000);
            if (t.status.equals("Blocked") && below(2) == 0) t.code = "ROLE_BUDGET_SPENT";
            if (i > 0 && below(5) == 0) t.deps.add("t" + below(i));
            m.tasks.add(t);
        }
        m.run = new String[]{"Running", "Running", "Created", "AwaitingHuman"}[below(4)];
        m.maxConc = 1 + below(4);
        int nl = below(3);
        for (int q = 0; q < nl; q++) m.limits.put("p" + below(3), (long) below(3));
        m.paused = below(10) == 0; m.spend = below(12) == 0;
        Map<String, Long> bud = new TreeMap<>();
        for (int r = 0; r < 3; r++) if (below(2) == 0) bud.put("r" + r, (long) (100 + below(900)));
        StringBuilder head = new StringBuilder(m.run + "@max=" + m.maxConc);
        if (!m.limits.isEmpty()) { List<String> l = new ArrayList<>(); for (Map.Entry<String, Long> e : m.limits.entrySet()) l.add(e.getKey() + "~" + e.getValue()); head.append("@lim=").append(String.join("+", l)); }
        if (m.paused) head.append("@paused");
        if (m.spend) head.append("@spend");
        String startRun = head.toString();
        String start = tasksText(m.tasks);
        List<String> ins = new ArrayList<>(), outs = new ArrayList<>();
        // The role budgets are given as inputs of the first step, as the machine takes them.
        int steps = 2 + below(5);
        for (int st = 0; st < steps; st++) {
            List<String> inputs = new ArrayList<>();
            inputs.add("T" + (1000 * (st + 1)));
            if (st == 0) for (Map.Entry<String, Long> b : bud.entrySet()) inputs.add("B:" + b.getKey() + ":" + b.getValue());
            int cnt = below(4);
            for (int c = 0; c < cnt; c++) {
                int w = below(10);
                List<String> pick;
                if (w < 3 && !m.asking.isEmpty()) { pick = new ArrayList<>(m.asking); String id = below(15) == 0 ? "t0" : pick.get(below(pick.size())); inputs.add("P:" + id + ":p" + below(3) + ":" + (20 + below(300)) + ":" + (below(4) == 0 ? "plan" : "run")); }
                else if (w < 5 && !m.starting.isEmpty()) { pick = new ArrayList<>(m.starting.keySet()); String id = pick.get(below(pick.size())); if (below(4) == 0) inputs.add("F:" + id); else inputs.add("L:" + id + ":p" + below(3) + ":run" + below(100)); }
                else if (w < 7 && !m.drafting.isEmpty()) { pick = new ArrayList<>(m.drafting.keySet()); String id = pick.get(below(pick.size())); if (below(4) == 0) inputs.add("Y:" + id + ":" + (below(2) == 0 ? "-" : String.valueOf(below(50)))); else inputs.add("Q:" + id + ":" + (below(2) == 0 ? "-" : String.valueOf(below(80))) + ":" + (below(2) == 0 ? "own" : "plan")); }
                else if (w == 7) inputs.add("Z:" + below(2) + ":" + (below(4) == 0 ? 1 : 0));
                else if (w == 8) inputs.add("S:t" + below(n) + ":" + new String[]{"Completed", "Running", "Failed"}[below(3)]);
                else if (below(8) == 0) inputs.add("L:t" + below(n) + ":p0:rx");
            }
            ins.add(String.join(",", inputs));
            outs.add(step(m, inputs));
        }
        return "dispatch " + startRun + " " + start + " " + String.join("|", ins) + " = " + String.join("|", outs) + " ## " + snapshot(m.run, m.tasks);
    }


    static String systemCase() {
        int n = 2 + below(6);
        M m = new M();
        for (int i = 0; i < n; i++) {
            Task t = new Task();
            t.id = "t" + i;
            t.attempt = 1 + below(3);
            String[] sts = {"Ready", "Ready", "Running", "Running", "Verifying", "Retrying", "Blocked", "Completed", "Blocked"};
            t.status = sts[below(sts.length)];
            t.exec = below(5) == 0 ? 'O' : 'S';
            t.effectful = below(3) == 0;
            t.unavailable = below(4) == 0;
            if (t.status.equals("Running") || t.status.equals("Verifying")) t.ext = below(2) == 0 ? "ext" + i : "";
            if (t.status.equals("Blocked") && below(2) == 0) { t.code = UNAVAIL; if (below(2) == 0) t.ext = "ext" + i; }
            m.tasks.add(t);
        }
        m.run = new String[]{"Running", "Created", "AwaitingHuman"}[below(3)];
        String start = tasksText(m.tasks), startRun = m.run;
        List<String> ins = new ArrayList<>(), outs = new ArrayList<>();
        int steps = 2 + below(5);
        for (int st = 0; st < steps; st++) {
            List<String> inputs = new ArrayList<>();
            inputs.add("T" + (1000 * (st + 1)));
            int cnt = below(4);
            for (int c = 0; c < cnt; c++) {
                int w = below(8);
                List<String> pend = new ArrayList<>(m.dispatching); pend.addAll(m.polling);
                if (w < 4 && !pend.isEmpty()) {
                    String id = pend.get(below(pend.size()));
                    String[] sts = {"Running", "Completed", "Failed", "Verifying", "Ready"};
                    inputs.add("E:" + id + ":" + sts[below(sts.length)] + ":" + (below(2) == 0 ? "-" : "x" + below(9)));
                } else if (w < 7) inputs.add("A:t" + below(n) + ":" + below(2));
                else if (below(6) == 0) inputs.add("E:t" + below(n) + ":Running:-");
            }
            ins.add(String.join(",", inputs));
            outs.add(step(m, inputs));
        }
        return "system " + startRun + " " + start + " " + String.join("|", ins) + " = " + String.join("|", outs) + " ## " + snapshot(m.run, m.tasks);
    }


    static String clockCase() {
        int n = 1 + below(5);
        M m = new M();
        for (int i = 0; i < n; i++) {
            Task t = new Task();
            t.id = "t" + i;
            t.attempt = 1 + below(2);
            t.status = new String[]{"Running", "Running", "Planning", "Verifying", "Ready", "Completed"}[below(6)];
            int lim = below(4);
            t.limit = lim == 0 ? "O" : lim == 1 ? "A" : "M" + (1 + below(20));
            t.autoMillis = below(3) == 0 ? 0 : 60000L * (1 + below(15));
            t.autoHard = t.autoMillis == 0 ? 0 : hardFor(t.autoMillis);
            if (below(2) == 0 && activeStatus(t.status)) {
                long start = 100000L + below(500000);
                t.clock = new long[]{below(8) == 0 ? t.attempt + 1 : t.attempt, start, t.autoMillis, t.autoHard, below(3) == 0 ? below(120000) : 0, below(6) == 0 ? start + below(100000) : -1, start + below(200000), start + below(100000), below(5) == 0 ? start + 300000 : -1, -1};
            }
            t.awaits = below(6) == 0;
            m.tasks.add(t);
        }
        m.run = "Running";
        m.paused = below(8) == 0;
        m.spend = below(10) == 0;
        String startRun = "Running" + (m.paused ? "@paused" : "") + (m.spend ? "@spend" : "");
        if (!m.paused && !m.spend) startRun = "Running@max=9";
        String start = tasksText(m.tasks);
        List<String> ins = new ArrayList<>(), outs = new ArrayList<>();
        long now = 200000L + below(300000);
        int steps = 2 + below(6);
        for (int st = 0; st < steps; st++) {
            now += below(4) == 0 ? 1000L * (60 + below(1500)) : 1000L * below(120);
            List<String> inputs = new ArrayList<>();
            inputs.add("T" + now);
            int cnt = below(4);
            for (int c = 0; c < cnt; c++) {
                int w = below(5);
                if (w < 3) inputs.add("C:t" + below(n) + ":" + (below(2) == 0 ? "-" : String.valueOf(Math.max(0, now - below(900000)))) + ":" + 60000L * (1 + below(15)) + ":" + hardFor(60000L * (1 + below(15))) + ":" + (below(5) == 0 ? 1 : 0));
                else if (w == 3) inputs.add("G:" + (below(3) == 0 ? "-" : String.valueOf(1000000 * (1 + below(5)))) + ":" + (below(3) == 0 ? "-" : String.valueOf(1000000 * (1 + below(5)))) + ":" + below(6000000) + ":" + (below(6) == 0 ? 1 : 0) + ":" + below(6000000) + ":" + (below(6) == 0 ? 1 : 0));
                else inputs.add("Z:" + (below(5) == 0 ? 1 : 0) + ":" + (below(4) == 0 ? 1 : 0));
            }
            ins.add(String.join(",", inputs));
            outs.add(step(m, inputs));
        }
        return "clock " + startRun + " " + start + " " + String.join("|", ins) + " = " + String.join("|", outs) + " ## " + snapshot(m.run, m.tasks);
    }

    static boolean LIFE = false;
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
        if (LIFE) { m.paused = below(4) == 0; m.spend = below(2) == 0; }
        String startRun = m.run + (m.paused ? "@paused" : "") + (m.spend ? "@spend" : "");
        List<String> ins = new ArrayList<>(), outs = new ArrayList<>();
        int steps = 1 + below(5);
        for (int s = 0; s < steps; s++) {
            List<String> inputs = new ArrayList<>();
            inputs.add("T" + (1000 * (s + 1)));
            int cnt = below(4);
            for (int c = 0; c < cnt; c++) {
                String id = below(25) == 0 ? "zz" : "t" + below(n);
                if (LIFE && below(2) == 0) {
                    int w = below(6);
                    if (w == 0) inputs.add("K:-:pause:-");
                    else if (w == 1) inputs.add("K:-:resume:-");
                    else {
                        List<String> parts = new ArrayList<>();
                        int np = below(4);
                        for (int q = 0; q < np; q++) {
                            String pid = below(20) == 0 ? "zz" : "t" + below(n);
                            if (w < 4) parts.add(pid + "~" + STATUSES[below(STATUSES.length)] + "~" + (below(2) == 0 ? "-" : "SPEND_CAP_STOP") + "~" + (below(2) == 0 ? "-" : "parked_" + q) + "~" + below(2));
                            else parts.add(pid + "~" + (below(2) == 0 ? "Ready" : "Blocked") + "~" + (below(2) == 0 ? "-" : "WAITING_FOR_DEPENDENCIES") + "~" + (below(2) == 0 ? "-" : "Waiting_for_task_dependencies.") + "~" + (below(3) == 0 ? "-" : "r" + below(3)) + "~" + (below(2) == 0 ? 0 : below(300)));
                        }
                        inputs.add("K:-:" + (w < 4 ? "lift" : "rewind") + ":" + (parts.isEmpty() ? "-" : String.join("+", parts)));
                    }
                    continue;
                }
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
        return (LIFE ? "lifecycle " : keeper ? "keeper " : rich ? "reconcile " : "settle ") + startRun + " " + start + " " + String.join("|", ins) + " = " + String.join("|", outs) + " ## " + snapshot(m.run, m.tasks);
    }

    public static void main(String[] args) {
        for (int c = 0; c < 400; c++) System.out.println(openCase());
        for (int c = 0; c < 1500; c++) System.out.println(settleCase(false));
        for (int c = 0; c < 2500; c++) System.out.println(settleCase(true));
        for (int c = 0; c < 3000; c++) System.out.println(settleCase(true, true));
        for (int c = 0; c < 3000; c++) System.out.println(dispatchCase());
        for (int c = 0; c < 3000; c++) System.out.println(systemCase());
        for (int c = 0; c < 3000; c++) System.out.println(clockCase());
        LIFE = true;
        for (int c = 0; c < 3000; c++) System.out.println(settleCase(true, true));
    }
}
