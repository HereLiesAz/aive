// Regenerates rust/crates/aive-core/tests/data/jvm_failure_fixture.txt: Kotlin's `WorkflowEngine.handleFailure` with
// `FailurePolicyEvaluator.decide`, `downstreamOf`, `retryBackoffMillis` and `TaskRunTransitions` (shared/.../workflow)
// transcribed into Java, reduced to what the failure decides: the decision, the journal entries in order, and what changed.
// Run:
//   java scripts/gen-jvm-failure-fixture.java > rust/crates/aive-core/tests/data/jvm_failure_fixture.txt
// Inputs come from SplitMix64, seed 61. A case is one line:
//   <reason> <retryOn,.. | -> <max> <F|H|R:role> <optional> <allowRetry> <allowReassign> <attempt> <failedProviders> <held> <now> <runId> <tasks> = <result>
// where <tasks> is `id:status:always:dep+dep|-` joined by commas, the first being the failing task, and the result is
// `ERR from>to` or `decision;entries;taskStatus;attempt;retryNotBefore|-;keepContext;runStatus|-;cancelled,..|-`.
import java.util.*;

public class gen_jvm_failure_fixture {
    static long state = 61;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static int below(int n) { return (int) Long.remainderUnsigned(next(), n); }

    static final String[] REASON = {"ProviderFailure", "PlanRejected", "VerificationFailed", "TestsFailed", "IntegrationConflict"};
    static final String[] TASK = {"Created", "Blocked", "Ready", "Planning", "AwaitingApproval", "Running", "Verifying", "Retrying", "Completed", "Failed", "Escalated", "Cancelled"};

    // TaskRunTransitions.allowed, as Kotlin lists it.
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

    static long backoff(int attempt, String seed) {
        int doublings = Math.max(0, Math.min(10, attempt - 1));
        long raw = Math.min(5_000L << doublings, 60_000L);
        int hash = (seed.hashCode() * 31 + attempt) & 0x7fffffff;
        int jitter = (hash % 401) - 200;
        return raw + raw * jitter / 1000;
    }

    record Task(String id, String status, boolean always, List<String> deps) {}

    static Set<String> downstream(List<Task> tasks, String failed) {
        Set<String> found = new LinkedHashSet<>();
        Set<String> frontier = new LinkedHashSet<>(List.of(failed));
        while (!frontier.isEmpty()) {
            Set<String> nxt = new LinkedHashSet<>();
            for (Task t : tasks) {
                if (!found.contains(t.id()) && t.deps().stream().anyMatch(frontier::contains)) nxt.add(t.id());
            }
            found.addAll(nxt);
            frontier = nxt;
        }
        return found;
    }

    public static void main(String[] args) {
        for (int c = 0; c < 3000; c++) {
            String reason = REASON[below(REASON.length)];
            Set<String> retryOn = new LinkedHashSet<>();
            for (String r : REASON) if (below(2) == 0) retryOn.add(r);
            int max = 1 + below(4);
            int escKind = below(3);
            String esc = escKind == 0 ? "F" : escKind == 1 ? "H" : "R:role" + below(3);
            boolean optional = below(4) == 0;
            boolean allowRetry = below(5) != 0;
            boolean allowReassign = below(5) != 0;
            int attempt = 1 + below(5);
            int failed = below(3);
            int held = below(3);
            long now = below(1_000_000);
            String runId = "run-" + below(1000);
            int n = 1 + below(6);
            List<Task> tasks = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String status = i == 0 ? (below(4) == 0 ? TASK[below(TASK.length)] : (below(2) == 0 ? "Running" : "Verifying")) : TASK[below(TASK.length)];
                List<String> deps = new ArrayList<>();
                for (int d = 0; d < n; d++) if (d != i && below(4) == 0) deps.add("t" + d);
                tasks.add(new Task("t" + i, status, below(5) != 0, deps));
            }
            Task fail = tasks.get(0);

            // FailurePolicyEvaluator.decide with the engine's rules on top.
            Set<String> effectiveRetryOn = allowRetry ? retryOn : Set.of();
            int used = Math.max(1, attempt - failed - held);
            String decision;
            String role = null;
            boolean retryAllowed = effectiveRetryOn.contains(reason) && used < max;
            if (retryAllowed) decision = "Retry";
            else if (esc.equals("F")) decision = "Fail";
            else if (esc.equals("H")) decision = "Human";
            else if (used <= max) { decision = "Reassign"; role = esc.substring(2); }
            else decision = "Fail";
            if (optional && !decision.equals("Retry")) decision = "Fail";
            else if (!allowReassign && decision.equals("Reassign")) decision = "Human";
            if (!decision.equals("Reassign")) role = null;

            List<String> entries = new ArrayList<>();
            String taskStatus = fail.status();
            int newAttempt = attempt;
            String notBefore = "-";
            boolean keep = false;
            String runStatus = "-";
            List<String> cancelled = new ArrayList<>();
            String err = null;
            switch (decision) {
                case "Retry" -> {
                    if (!ALLOWED.get(fail.status()).contains("Retrying")) { err = fail.status() + ">Retrying"; break; }
                    long wait = reason.equals("ProviderFailure") ? backoff(attempt, runId) : 0L;
                    entries.add("R" + (attempt + 1) + "@" + wait);
                    taskStatus = "Retrying";
                    newAttempt = attempt + 1;
                    keep = reason.equals("VerificationFailed") && c % 3 != 0; // includeFailureContext below
                    if (wait > 0) notBefore = String.valueOf(now + wait);
                    runStatus = "Running";
                }
                case "Human" -> {
                    if (!ALLOWED.get(fail.status()).contains("Escalated")) { err = fail.status() + ">Escalated"; break; }
                    entries.add("H");
                    entries.add("E");
                    taskStatus = "Escalated";
                    runStatus = "AwaitingHuman";
                }
                case "Reassign" -> {
                    if (!ALLOWED.get(fail.status()).contains("Retrying")) { err = fail.status() + ">Retrying"; break; }
                    entries.add("E:" + role);
                    taskStatus = "Retrying";
                    newAttempt = attempt + 1;
                    runStatus = "Running";
                }
                default -> {
                    if (!fail.status().equals("Failed") && !ALLOWED.get(fail.status()).contains("Failed")) { err = fail.status() + ">Failed"; break; }
                    entries.add("F");
                    taskStatus = "Failed";
                    if (!optional) {
                        entries.add("W");
                        runStatus = "Failed";
                        Set<String> waiting = downstream(tasks, fail.id());
                        for (Task other : tasks) {
                            if (other.id().equals(fail.id())) continue;
                            boolean neverStarted = other.status().equals("Blocked") || other.status().equals("Created") || other.status().equals("Ready");
                            if (waiting.contains(other.id()) && neverStarted && other.always()) {
                                entries.add("C:" + other.id());
                                cancelled.add(other.id());
                            }
                        }
                    }
                }
            }
            // `includeFailureContext` is one more input of the case: it is the last field of the retry list.
            StringBuilder in = new StringBuilder();
            in.append(reason).append(' ').append(retryOn.isEmpty() ? "-" : String.join(",", retryOn)).append(' ').append(max)
                .append(c % 3 != 0 ? "+ctx" : "").append(' ').append(esc).append(' ').append(optional ? 1 : 0).append(' ')
                .append(allowRetry ? 1 : 0).append(' ').append(allowReassign ? 1 : 0).append(' ').append(attempt).append(' ')
                .append(failed).append(' ').append(held).append(' ').append(now).append(' ').append(runId).append(' ');
            List<String> ts = new ArrayList<>();
            for (Task t : tasks) ts.add(t.id() + ":" + t.status() + ":" + (t.always() ? 1 : 0) + ":" + (t.deps().isEmpty() ? "-" : String.join("+", t.deps())));
            in.append(String.join(",", ts));
            String out = err != null ? "ERR " + err
                : decision + (role != null ? ":" + role : "") + ";" + String.join(",", entries) + ";" + taskStatus + ";" + newAttempt + ";" + notBefore
                    + ";" + (keep ? 1 : 0) + ";" + runStatus + ";" + (cancelled.isEmpty() ? "-" : String.join(",", cancelled));
            System.out.println(in + " = " + out);
        }
    }
}
