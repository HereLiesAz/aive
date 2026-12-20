// Regenerates rust/crates/aive-core/tests/data/jvm_graph_fixture.txt: Kotlin's `WorkflowGraphValidator.validate`
// (shared/.../workflow/WorkflowGraphValidator.kt) transcribed into Java over the same collections (LinkedHashSet, last-wins
// associateBy, the recursive visit with its visited set), calling transcriptions of the policy rules it asks
// (`stepApprovalEvidence`, `InProcessPolicyDecisionPoint` for CallTool and RunRepositoryOperation) rather than the reduced
// facts the Rust port takes, so the fixture checks that reduction too. Run:
//   java scripts/gen-jvm-graph-fixture.java > rust/crates/aive-core/tests/data/jvm_graph_fixture.txt
// Inputs come from SplitMix64, seed 11. A case is "C <tasks>", one "T" line per task, then its "E" lines:
//   T <id> <deps,|-> <always|any|fail> <target|-> <hasExecutorOrRole> <humanApproval> <effectful> <planGate> <other|repo|chat> <port=from,|->
//   E <kind> <task> <other|->        (Cycle: E Cycle <id,id,...>)
// repo means a mutating repository operation (a read-only one is "other": it needs nothing); a literal input's source is "_".
import java.util.*;

public class gen_jvm_graph_fixture {
    static long state = 11;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static int below(int n) { return (int) Long.remainderUnsigned(next(), n); }

    static class Task {
        String id; LinkedHashSet<String> dependsOn = new LinkedHashSet<>(); String cond = "always"; String target = null;
        boolean hasExecOrRole, humanApproval, effectful, planGate; String placed = "other";
        LinkedHashMap<String, String> inputs = new LinkedHashMap<>();
    }

    // ApprovalEvidence: 0 None, 1 Declared, 2 Granted.
    static int stepApprovalEvidence(Task t, boolean hasAncestor, boolean granted) {
        if (t.planGate) return 2;
        if (hasAncestor && granted) return 2;
        if (hasAncestor) return 1;
        return 0;
    }
    // PolicyDecision: 0 Allow, 1 RequireApproval, 2 Deny.
    static int callTool(boolean stepEffect, boolean mutating, int approval) {
        if (stepEffect && mutating && approval == 0) return 1;
        return 0; // provenance is Local
    }
    static int repositoryOperation(boolean isMutation, int approval) {
        if (!isMutation) return 0;
        return approval == 2 ? 0 : approval == 1 ? 1 : 2;
    }

    static List<String> validate(List<Task> tasks) {
        List<String> errors = new ArrayList<>();
        LinkedHashMap<String, Integer> grouped = new LinkedHashMap<>();
        for (Task t : tasks) grouped.merge(t.id, 1, Integer::sum);
        for (Map.Entry<String, Integer> e : grouped.entrySet()) if (e.getValue() > 1) errors.add("E DuplicateTaskId " + e.getKey() + " -");
        Set<String> known = grouped.keySet();
        Map<String, Task> byId = new HashMap<>();
        for (Task t : tasks) byId.put(t.id, t);

        for (Task task : tasks) {
            if (!task.hasExecOrRole) errors.add("E MissingExecutor " + task.id + " -");
            for (String dep : task.dependsOn) {
                if (dep.equals(task.id)) errors.add("E SelfDependency " + task.id + " -");
                else if (!known.contains(dep)) errors.add("E MissingDependency " + task.id + " " + dep);
            }
            if (task.target != null && !known.contains(task.target)) errors.add("E MissingConditionTarget " + task.id + " " + task.target);
            for (Map.Entry<String, String> in : task.inputs.entrySet()) {
                String from = in.getValue().equals("_") ? null : in.getValue();
                if (from != null && !task.dependsOn.contains(from)) errors.add("E UnboundContractInput " + task.id + " " + in.getKey());
            }
            if (task.effectful) {
                int d = callTool(true, true, stepApprovalEvidence(task, hasAncestor(task.id, byId), false));
                if (d == 2 || d == 1) errors.add("E MissingStepApproval " + task.id + " -");
            }
            if (task.placed.equals("chat") && !hasAncestor(task.id, byId)) errors.add("E MissingStepApproval " + task.id + " -");
            if (task.placed.equals("repo")) {
                boolean mutation = true;
                int approval = mutation && hasAncestor(task.id, byId) ? 1 : 0;
                if (repositoryOperation(mutation, approval) == 2) errors.add("E MissingRepositoryMutationApproval " + task.id + " -");
            }
        }
        for (String e : errors) if (e.startsWith("E DuplicateTaskId")) return errors;
        LinkedHashSet<String> cycle = detectCycle(tasks);
        if (!cycle.isEmpty()) errors.add("E Cycle " + String.join(",", cycle) + " -");
        return errors;
    }

    static boolean hasAncestor(String id, Map<String, Task> byId) {
        Set<String> visited = new HashSet<>();
        return visit(id, byId, visited);
    }
    static boolean visit(String id, Map<String, Task> byId, Set<String> visited) {
        if (!visited.add(id)) return false;
        Task task = byId.get(id);
        if (task == null) return false;
        for (String dep : task.dependsOn) {
            Task d = byId.get(dep);
            if (d == null) continue;
            if ((d.humanApproval && d.cond.equals("always")) || visit(dep, byId, visited)) return true;
        }
        return false;
    }

    static LinkedHashSet<String> detectCycle(List<Task> tasks) {
        LinkedHashMap<String, List<String>> deps = new LinkedHashMap<>();
        for (Task t : tasks) {
            List<String> all = new ArrayList<>(t.dependsOn);
            if (t.target != null) all.add(t.target);
            deps.put(t.id, new ArrayList<>(new LinkedHashSet<>(all)));
        }
        Set<String> visiting = new HashSet<>(); Set<String> visited = new HashSet<>();
        LinkedHashSet<String> nodes = new LinkedHashSet<>();
        for (String k : deps.keySet()) visitCycle(k, new ArrayList<>(), deps, visiting, visited, nodes);
        return nodes;
    }
    static void visitCycle(String id, List<String> path, Map<String, List<String>> deps, Set<String> visiting, Set<String> visited, Set<String> nodes) {
        if (visited.contains(id)) return;
        if (visiting.contains(id)) {
            int start = path.indexOf(id);
            if (start >= 0) nodes.addAll(path.subList(start, path.size()));
            nodes.add(id);
            return;
        }
        visiting.add(id); path.add(id);
        for (String d : deps.getOrDefault(id, List.of())) if (deps.containsKey(d)) visitCycle(d, path, deps, visiting, visited, nodes);
        path.remove(path.size() - 1); visiting.remove(id); visited.add(id);
    }

    static String flag(boolean b) { return b ? "1" : "0"; }
    static String csv(Collection<String> c) { return c.isEmpty() ? "-" : String.join(",", c); }

    public static void main(String[] args) {
        for (int c = 0; c < 600; c++) {
            int n = c < 40 ? c % 6 : 1 + below(12);
            List<Task> tasks = new ArrayList<>();
            int ids = n + 3; // a few ids that name no task
            boolean tame = c % 2 == 1; // half the cases are well-formed apart from the approval rules, so the accepting path is covered
            for (int i = 0; i < n; i++) {
                Task t = new Task();
                t.id = (!tame && below(25) == 0 && i > 0) ? "t" + below(i) : "t" + i; // now and then a repeated id
                int deps = below(4);
                for (int d = 0; d < deps; d++) {
                    // mostly earlier tasks (a DAG), sometimes any id: forward, itself, or one that does not exist
                    if (tame && i == 0) break;
                    t.dependsOn.add("t" + (!tame && below(6) == 0 ? below(ids + 2) : (i == 0 ? 0 : below(i))));
                }
                int k = below(10);
                int tgt = tame ? (i == 0 ? -1 : below(i)) : below(ids);
                if (tgt >= 0 && k < 2) { t.cond = "any"; t.target = "t" + tgt; }
                else if (tgt >= 0 && k < 4) { t.cond = "fail"; t.target = "t" + tgt; }
                t.hasExecOrRole = tame || below(12) != 0;
                t.humanApproval = below(5) == 0;
                t.effectful = below(6) == 0;
                t.planGate = below(4) == 0;
                int p = below(8);
                t.placed = p == 0 ? "repo" : p == 1 ? "chat" : "other";
                int ni = below(3);
                for (int j = 0; j < ni; j++) {
                    String from = below(3) == 0 || (tame && t.dependsOn.isEmpty()) ? "_" : "t" + below(ids);
                    if (tame && !from.equals("_")) from = t.dependsOn.iterator().next();
                    t.inputs.put("p" + j, from);
                }
                tasks.add(t);
            }
            System.out.println("C " + n);
            for (Task t : tasks) {
                List<String> ins = new ArrayList<>();
                for (Map.Entry<String, String> e : t.inputs.entrySet()) ins.add(e.getKey() + "=" + e.getValue());
                System.out.println("T " + t.id + " " + csv(t.dependsOn) + " " + t.cond + " " + (t.target == null ? "-" : t.target) + " "
                    + flag(t.hasExecOrRole) + " " + flag(t.humanApproval) + " " + flag(t.effectful) + " " + flag(t.planGate) + " " + t.placed + " " + csv(ins));
            }
            for (String e : validate(tasks)) System.out.println(e);
        }
    }
}
