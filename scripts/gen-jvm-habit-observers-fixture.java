// Regenerates rust/crates/aive-memory/tests/data/jvm_habit_observers_fixture.txt: the five workflow observers of the Kotlin habits layer
// (shared/src/commonMain/.../workflow/ProcedureVerification.kt, ProcedureVerificationObserver.kt, HabitDecisionObserver.kt, HabitFlagObserver.kt,
// HabitReplayObserver.kt) with the pieces they read (ArtifactVerdicts, WorkflowDefinition.releasedDependencies, taintInputs, ArtifactRef.isUntrustedContext,
// TaskExecutor.isSystemExecutor, ProcedureTraceRedactor.operationOf/kindOf/environmentOf, HabitOffers.cuesOf, CautionRecognizer, HabitDecisions,
// HabitInvokeCommand.refsIn) transcribed into Java over the same collections (insertion-ordered task lists, `taskRuns[taskId]` lookups, the `reported` and
// `done` sets, the habit ledger as a recording fake). The regexes are the Kotlin patterns verbatim; Kotlin/JVM's `Regex` is java.util.regex. What it does not
// transcribe: the ledger's own bookkeeping (`HabitReplayLedger`, covered by the replay tests), ProcedureTraceRedactor.slotsOf (a GitHub Action with no
// inputs here, so no slots), and the sinks (the effects are the calls made on them). Run:
//   java scripts/gen-jvm-habit-observers-fixture.java > rust/crates/aive-memory/tests/data/jvm_habit_observers_fixture.txt
// Inputs come from SplitMix64, seed 41. A case is a scenario (lines P R D T U A for the project, run, definition, tasks, task runs and artifacts, with
// L for the ledger and K for the clerk) followed by X lines, the effects the observers made, in order, each as
//   X <observer> <round> <hex of the effect, fields separated by U+0001>
// Free text is UTF-8 hex; "-" is none. The observers run twice over the unchanged run (round 1, round 2) so what they remember is checked too.
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

public class gen_jvm_habit_observers_fixture {
    static long state = 41;
    static long next() {
        state += 0x9E3779B97F4A7C15L;
        long z = state;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
    static int below(int n) { return (int) Long.remainderUnsigned(next(), n); }
    static boolean chance(int percent) { return below(100) < percent; }
    static <T> T pick(T[] items) { return items[below(items.length)]; }

    static String hex(String s) {
        StringBuilder b = new StringBuilder();
        for (byte x : s.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff));
        return b.toString();
    }
    static String h(String s) { return s == null ? "-" : s.isEmpty() ? "~" : hex(s); }

    // ---- Kotlin string helpers ---------------------------------------------------------------------------------------
    static boolean kws(char c) { return Character.isWhitespace(c) || Character.isSpaceChar(c); }
    static String ktrim(String s) { int a = 0, b = s.length(); while (a < b && kws(s.charAt(a))) a++; while (b > a && kws(s.charAt(b - 1))) b--; return s.substring(a, b); }
    static boolean kblank(String s) { for (int i = 0; i < s.length(); i++) if (!kws(s.charAt(i))) return false; return true; }
    static String take(String s, int n) { return s.length() <= n ? s : s.substring(0, n); }
    static List<String> ksplit(Pattern p, String s) {
        List<String> out = new ArrayList<>(); Matcher m = p.matcher(s); int last = 0;
        while (m.find()) { out.add(s.substring(last, m.start())); last = m.end(); }
        out.add(s.substring(last)); return out;
    }

    // ---- ControlRedaction.scrub ----------------------------------------------------------------------------------------
    static final String[] PATTERNS = {
        "\\b(?:sk|pk|rk)-[A-Za-z0-9_\\-]{16,}", "\\bgh[pousr]_[A-Za-z0-9]{20,}", "\\bgithub_pat_[A-Za-z0-9_]{20,}", "\\bglpat-[A-Za-z0-9_\\-]{16,}",
        "\\bxai-[A-Za-z0-9]{20,}", "\\bhf_[A-Za-z0-9]{20,}", "\\bxox[abprs]-[A-Za-z0-9\\-]{10,}", "\\bAIza[0-9A-Za-z_\\-]{30,}", "\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b",
        "(?i)\\b(bearer|basic)(\\s+)[A-Za-z0-9._~+/=\\-]{8,}",
        "(?i)(?<![A-Za-z0-9_\\-])(\"?(?:x-)?(?:api[_-]?key|access[_-]?token|refresh[_-]?token|client[_-]?secret|secret|token|password|passwd|authorization)\"?\\s*[:=]\\s*\"?)(?!(?:bearer|basic)\\s)[^\\s\",}&]{4,}",
        "\\b[0-9]{6,12}:[A-Za-z0-9_\\-]{30,}", "\\b[A-Za-z0-9_\\-]{23,28}\\.[A-Za-z0-9_\\-]{6,7}\\.[A-Za-z0-9_\\-]{27,}",
        "\\beyJ[A-Za-z0-9_\\-]{8,}\\.[A-Za-z0-9_\\-]{8,}\\.[A-Za-z0-9_\\-]{8,}",
        "-----BEGIN [A-Z ]*PRIVATE KEY-----(?:[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----|[^\"'<>\\]}]*)",
    };
    static final Pattern[] COMPILED = new Pattern[PATTERNS.length];
    static { for (int i = 0; i < PATTERNS.length; i++) COMPILED[i] = Pattern.compile(PATTERNS[i]); }
    static String scrub(String text) {
        String out = text;
        for (Pattern p : COMPILED) {
            Matcher m = p.matcher(out); StringBuilder sb = new StringBuilder(); int last = 0;
            while (m.find()) {
                sb.append(out, last, m.start());
                String first = m.groupCount() >= 1 && m.group(1) != null ? m.group(1) : "";
                String rep;
                if (first.toLowerCase().equals("bearer") || first.toLowerCase().equals("basic")) rep = first + m.group(2) + "[redacted]";
                else if (!first.isEmpty()) rep = first + "[redacted]";
                else rep = "[redacted]";
                sb.append(rep); last = m.end();
            }
            sb.append(out.substring(last)); out = sb.toString();
        }
        return out;
    }

    // ---- CautionRecognizer / HabitDecisions / HabitInvokeCommand / HabitOffers.cuesOf ----------------------------------------
    static final Pattern STRONG = Pattern.compile("(?i)\\b(unexpected(ly)?|failed|fails|failing|failure|error|errors|warning|careful|caution|assum(e|es|ed|ing)|had to|needed to|have to|workaround|flaky|broken|missing|not working|(does(n't| not)|did(n't| not)) work|unfortunately|watch out|beware|timed out|timeout|retried|reran|re-ran|stale|only works)\\b");
    static final Pattern WEAK = Pattern.compile("(?i)\\b(but|however|turned out|although|except)\\b");
    static final Pattern CALM = Pattern.compile("(?i)\\b(no (errors?|failures?|problems?|issues?|warnings?)|without (any )?(errors?|issues?|problems?|warnings?)|all (green|passed|tests passed)|passed|succeeded|successful(ly)?)\\b");
    static final Pattern REFERENT = Pattern.compile("(?i)\\b(build|builds|run|runs|job|jobs|deploy|deployment|workflow|test|tests|step|steps|pipeline|check|checks|merge|release|action|script|command|result|results|output)\\b");
    static final Pattern SENTENCE_BREAK = Pattern.compile("(?<=[.!?])\\s+|\\n+");
    static final Pattern NONALNUM = Pattern.compile("[^A-Za-z0-9]+");
    static boolean about(String s, Set<String> cueWords) {
        if (REFERENT.matcher(s).find()) return true;
        for (String w : ksplit(NONALNUM, s.toLowerCase())) if (cueWords.contains(w)) return true;
        return false;
    }
    static List<String> sentences(String text) {
        List<String> out = new ArrayList<>();
        for (String s0 : ksplit(SENTENCE_BREAK, text)) { String s = ktrim(s0); if (s.length() >= 12 && s.length() <= 200) out.add(s); }
        return out;
    }
    static List<String> distinct(List<String> in) { List<String> out = new ArrayList<>(); for (String s : in) if (!out.contains(s)) out.add(s); return out; }
    static List<String> recognize(String text, Set<String> cueWords) {
        List<String> kept = new ArrayList<>();
        for (String s : sentences(text)) {
            String body = CALM.matcher(s).replaceAll(" ");
            if (about(s, cueWords) && (STRONG.matcher(body).find() || WEAK.matcher(body).find())) kept.add(scrub(s));
        }
        List<String> d = distinct(kept); return d.size() > 3 ? d.subList(0, 3) : d;
    }
    static List<String> candidates(String text, Set<String> cueWords) {
        Set<String> kept = new HashSet<>(recognize(text, cueWords)); List<String> found = new ArrayList<>();
        for (String s : sentences(text)) {
            if (!about(s, cueWords)) continue;
            if (kblank(CALM.matcher(s).replaceAll(" ")) || CALM.matcher(s).find()) continue;
            String r = scrub(s); if (!kept.contains(r)) found.add(r);
        }
        List<String> d = distinct(found); return d.size() > 6 ? d.subList(0, 6) : d;
    }
    static final Set<String> GENERIC = new HashSet<>(Arrays.asList("github", "action", "deployment", "repository", "service", "nested", "workflow", "yml", "yaml", "script", "test", "runner"));
    static Set<String> cuesOf(String operation) {
        Set<String> out = new LinkedHashSet<>();
        for (String w : ksplit(NONALNUM, operation.toLowerCase())) if (w.length() >= 2 && !GENERIC.contains(w) && !w.chars().allMatch(Character::isDigit)) out.add(w);
        return out;
    }
    static final Pattern DECISION_LINE = Pattern.compile("^\\W*habit[-_ ]?decision\\s*:\\s*(.+)$", Pattern.CASE_INSENSITIVE);
    static final Pattern OPERATION = Pattern.compile("[a-z][a-z-]*:[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}");
    static final Pattern ENVIRONMENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}/[A-Za-z0-9][A-Za-z0-9._-]{0,99}");
    // [operation, outcome, text, alternative|null, alternativeOperation|null]
    static List<String[]> decisions(String text) {
        List<String[]> out = new ArrayList<>();
        for (String raw : text.split("\r\n|\n|\r", -1)) {
            Matcher m = DECISION_LINE.matcher(ktrim(raw));
            if (!m.find()) continue;
            String[] f = m.group(1).split("\\|", -1); for (int i = 0; i < f.length; i++) f[i] = ktrim(f[i]);
            if (f.length < 3 || !OPERATION.matcher(f[0]).matches()) continue;
            String o = f[1].toLowerCase(); String outcome;
            if (o.equals("stands") || o.equals("stand")) outcome = "Stands"; else if (o.equals("supersedes") || o.equals("supersede") || o.equals("superseded")) outcome = "Superseded"; else if (o.equals("overrides") || o.equals("override") || o.equals("overridden")) outcome = "Overrides"; else continue;
            String reason = take(f[2], 400);
            if (kblank(reason)) continue;
            if (!outcome.equals("Overrides")) { if (f.length == 3) out.add(new String[]{f[0], outcome, reason, null, null}); if (out.size() >= 3) break; continue; }
            if (f.length < 4) continue;
            String instead = take(f[3], 400);
            if (kblank(instead)) continue;
            String named = f.length > 4 && !kblank(f[4]) ? f[4] : null;
            if (f.length > 5) continue;
            if (named != null && !Pattern.compile("[a-z][a-z-]*:[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}").matcher(named).matches()) continue;
            out.add(new String[]{f[0], outcome, reason, instead, named});
            if (out.size() >= 3) break;
        }
        return out;
    }
    static final Pattern HABIT_REF = Pattern.compile("^[ \\t]*/habit[ \\t]+(proc:[A-Za-z0-9._:/-]+@[0-9]+)[ \\t]*\\r?$", Pattern.MULTILINE);
    static List<String> refsIn(String text) {
        List<String> out = new ArrayList<>(); Matcher m = HABIT_REF.matcher(text);
        while (m.find()) { String r = m.group(1); if (!out.contains(r)) out.add(r); }
        return out.size() > 3 ? out.subList(0, 3) : out;
    }

    // ---- the objects the observers read ----------------------------------------------------------------------------------
    static class Artifact { String kind, label, text; Map<String, String> meta = new LinkedHashMap<>(); }
    static class Task { String id, name, objective, executor, roleId; List<String> criteria = new ArrayList<>(), deps = new ArrayList<>(); boolean hold, reqVer, effectful; }
    static class TaskRun { String id, taskId, status, executor, assignedRole, provider; int attempt; boolean failedLast; Long inTok, outTok; List<Artifact> artifacts = new ArrayList<>(); }
    static String projectId, owner, repoName;
    static String runId; static long updatedAt; static boolean objUntrusted; static List<String> roles = new ArrayList<>();
    static boolean redactObjective; static List<String> excludedKinds = new ArrayList<>();
    static List<Task> tasks = new ArrayList<>();
    static List<TaskRun> runs = new ArrayList<>();
    static Map<String, Boolean> textHabits = new LinkedHashMap<>(); // ref -> active
    static Set<String> proposable = new HashSet<>();
    static Set<String> ledgerSeen = new LinkedHashSet<>();
    static boolean enabled, haveClerk;

    static TaskRun runOf(String taskId) { for (TaskRun r : runs) if (r.taskId.equals(taskId)) return r; return null; }
    static Task taskOf(String id) { for (Task t : tasks) if (t.id.equals(id)) return t; return null; }
    static String exec(TaskRun r, Task t) { return r.executor != null ? r.executor : t.executor; }

    static boolean provenanceUntrusted(Artifact a) {
        String p = a.meta.get("aive.provenance");
        return !("KeeperWritten".equals(p) || "AgentArtifact".equals(p) || "RepositoryContent".equals(p));
    }
    static boolean untrustedContext(Artifact a) { return provenanceUntrusted(a) || "true".equals(a.meta.get("aive.provenance.untrustedInput")); }
    static List<String> released(Task t) {
        Set<String> held = new HashSet<>(); for (Task x : tasks) if (x.hold) held.add(x.id);
        List<String> out = new ArrayList<>(); for (String d : t.deps) if (!held.contains(d)) out.add(d); return out;
    }
    static boolean taintUntrusted(Task t) {
        if (objUntrusted) return true;
        for (String d : released(t)) { TaskRun r = runOf(d); if (r != null) for (Artifact a : r.artifacts) if (untrustedContext(a)) return true; }
        return false;
    }
    static boolean isSystem(String ex) { return !(ex.equals("agent") || ex.equals("human")); }
    static boolean isAgent(String ex) { return ex != null && ex.equals("agent"); }

    // ProcedureTraceRedactor on the executor tokens: agent, human, gha:<wf>, script:<lang>, test, deploy:<env>, repo:<op>, svc:<service>[:<op>], nested:<id>, dist:<inner>.
    static String semantic(String ex) { return ex.startsWith("dist:") ? ex.substring(5) : ex; }
    static String kindOf(String ex) {
        if (ex.startsWith("dist:")) return "Distributed";
        if (ex.startsWith("script:")) return "Script-" + ex.substring(7);
        if (ex.equals("test")) return "TestRunner";
        if (ex.startsWith("gha:")) return "GitHubAction";
        if (ex.startsWith("deploy:")) return "Deployment";
        if (ex.startsWith("repo:")) return "RepositoryOperation";
        if (ex.startsWith("svc:")) return "ExternalService";
        if (ex.startsWith("nested:")) return "NestedWorkflow";
        if (ex.equals("agent")) return "RoleAgent";
        return "HumanApproval";
    }
    static String operationOf(String ex) {
        String s = semantic(ex), c;
        if (s.startsWith("gha:")) c = "github-action:" + s.substring(4);
        else if (s.startsWith("deploy:")) c = "deployment:" + s.substring(7);
        else if (s.startsWith("repo:")) c = "repository:" + s.substring(5);
        else if (s.startsWith("svc:")) c = "service:" + s.substring(4);
        else if (s.startsWith("nested:")) c = "nested-workflow:" + s.substring(7);
        else return null;
        return OPERATION.matcher(c).matches() && scrub(c).equals(c) ? c : null;
    }
    static String environment() { if (owner == null) return null; String t = owner + "/" + repoName; return ENVIRONMENT.matcher(t).matches() ? t : null; }

    // ArtifactVerdicts
    static String parseVerdict(String word) {
        switch (ktrim(word).toLowerCase()) {
            case "approve": case "approved": case "pass": case "passed": return "Approve";
            case "revise": case "revision": return "Revise";
            case "reject": case "rejected": case "fail": case "failed": return "Reject";
            default: return null;
        }
    }
    static final Pattern VERDICT_LINE = Pattern.compile("^\\W*verdict\\W*[:=]\\W*([A-Za-z]+)", Pattern.CASE_INSENSITIVE);
    static String verdictOf(Artifact a) {
        if (!a.kind.equals("Verification") && !a.kind.equals("Review")) return null;
        String m = a.meta.get("verdict"); if (m != null) { String v = parseVerdict(m); if (v != null) return v; }
        if (a.text == null) return null;
        String first = null; for (String l : a.text.split("\r\n|\n|\r", -1)) if (!kblank(l)) { first = l; break; }
        if (first == null) return null;
        Matcher mm = VERDICT_LINE.matcher(first); return mm.find() ? parseVerdict(mm.group(1)) : null;
    }
    static String verificationOf(String taskId) {
        boolean approved = false;
        for (Task rv : tasks) {
            if (!rv.deps.contains(taskId) || !rv.reqVer) continue;
            TaskRun rr = runOf(rv.id); if (rr == null) continue;
            List<String> vs = new ArrayList<>(); for (Artifact a : rr.artifacts) { String v = verdictOf(a); if (v != null) vs.add(v); }
            for (String v : vs) if (!v.equals("Approve")) return "Rejected";
            if (rr.status.equals("Completed") && vs.contains("Approve")) approved = true;
        }
        return approved ? "Verified" : "Unknown";
    }

    // ---- effects --------------------------------------------------------------------------------------------------------------
    static final String SEP = "\u0001";
    static String j(String... f) { return String.join(SEP, f); }
    static String n(String s) { return s == null ? "\u0002none" : s; }
    static List<String> effects;
    static void out(String observer, int round, String line) { effects.add("X\t" + observer + "\t" + round + "\t" + hex(line)); }

    static String trace(String phase, String run, String project, String taskRun, String taskDef, int attempt, String kind, String outcome, long at, String op, String verification, String env, String flag, String delib) {
        return j("T", phase, run, project, taskRun, taskDef, "" + attempt, kind, outcome, "" + at, n(op), verification, n(env), n(flag), n(delib));
    }

    static String windowOf(TaskRun r) {
        List<String> parts = new ArrayList<>(); for (Artifact a : r.artifacts) if (a.text != null) parts.add(a.text);
        return take(String.join("\n", parts), 4000);
    }
    static String author(TaskRun r, Task t) { return r.assignedRole != null ? r.assignedRole : t.roleId != null ? t.roleId : "agent"; }

    static Set<String> verificationReported = new HashSet<>(), decisionReported = new HashSet<>(), flagReported = new HashSet<>(), replayDone = new HashSet<>();
    static Map<String, String> replayed = new LinkedHashMap<>();
    static List<String[]> queued = new ArrayList<>();

    static void observeVerification(int round) {
        for (Task task : tasks) {
            TaskRun tr = runOf(task.id); if (tr == null) continue;
            String ex = exec(tr, task); if (ex == null) continue;
            if (!isSystem(ex) || !tr.status.equals("Completed")) continue;
            String v = verificationOf(task.id); if (v.equals("Unknown")) continue;
            String key = runId + ":" + tr.id + ":" + tr.attempt + ":" + v;
            if (!verificationReported.add(key)) continue;
            out("verification", round, trace("Verification", runId, projectId, tr.id, task.id, tr.attempt, kindOf(ex), "Completed", updatedAt, operationOf(ex), v, environment(), null, null));
        }
    }

    static void observeDecision(int round) {
        for (Task task : tasks) {
            TaskRun tr = runOf(task.id); if (tr == null) continue;
            if (!tr.status.equals("Completed")) continue;
            if (!isAgent(exec(tr, task))) continue;
            String text = windowOf(tr); if (kblank(text)) continue;
            List<String[]> ds = decisions(text); if (ds.isEmpty()) continue;
            if (taintUntrusted(task)) continue;
            boolean any = false; for (Artifact a : tr.artifacts) if (untrustedContext(a)) any = true;
            if (any) continue;
            String author = author(tr, task);
            for (String[] d : ds) {
                String key = runId + ":" + tr.id + ":" + tr.attempt + ":" + d[0];
                if (!decisionReported.add(key)) continue;
                out("decision", round, trace("Deliberation", runId, projectId, tr.id, task.id, tr.attempt, "Deliberation", "Running", updatedAt, d[0], "Unknown", null, null, j(d[1], author, d[2], n(d[3]), n(d[4]))));
            }
        }
    }

    static boolean clerk(String sentence) {
        int hc = sentence.hashCode(); int r = Math.floorMod(hc, 7);
        if (r == 1) throw new RuntimeException("clerk failed");
        return r % 2 == 0;
    }

    static void flagRecord(int round, Task agent, TaskRun agentRun, String executor, String window, String source) {
        String operation = operationOf(executor); if (operation == null) return;
        Set<String> cues = cuesOf(operation);
        List<String> cautions = recognize(window, cues);
        if (cautions.isEmpty() && haveClerk) {
            List<String> kept = new ArrayList<>();
            for (String s : candidates(window, cues)) { boolean yes; try { yes = clerk(s); } catch (RuntimeException e) { yes = false; } if (yes) kept.add(s); }
            cautions = kept.size() > 3 ? kept.subList(0, 3) : kept;
        }
        if (cautions.isEmpty()) return;
        String key = source + ":" + runId + ":" + agentRun.id + ":" + agentRun.attempt + ":" + operation;
        if (!flagReported.add(key)) return;
        boolean tainted = taintUntrusted(agent);
        String flag = j(source, author(agentRun, agent), take(String.join(" ", cautions), 400), "" + tainted);
        out("flag", round, trace("Flag", runId, projectId, agentRun.id, agent.id, agentRun.attempt, kindOf(executor), "Running", updatedAt, operation, "Unknown", environment(), flag, null));
    }
    static String finishedSystem(String id) {
        TaskRun sr = runOf(id); if (sr == null || !sr.status.equals("Completed")) return null;
        Task st = taskOf(id); if (st == null) return null;
        String ex = exec(sr, st); if (ex == null || !isSystem(ex)) return null; return ex;
    }
    static boolean finishedAgent(Task t, TaskRun r) { return r.status.equals("Completed") && isAgent(exec(r, t)); }
    static void observeFlag(int round) {
        for (Task handler : tasks) {
            TaskRun hr = runOf(handler.id); if (hr == null) continue;
            if (!finishedAgent(handler, hr)) continue;
            String window = take(windowOf(hr), 4000); if (kblank(window)) continue;
            for (String sourceId : released(handler)) {
                String ex = finishedSystem(sourceId); if (ex == null) continue;
                flagRecord(round, handler, hr, ex, window, "Handled");
            }
        }
        for (Task task : tasks) {
            String ex = finishedSystem(task.id); if (ex == null) continue;
            for (String userId : released(task)) {
                Task user = taskOf(userId); if (user == null) continue;
                TaskRun ur = runOf(userId); if (ur == null) continue;
                if (!finishedAgent(user, ur)) continue;
                String window = windowOf(ur); if (kblank(window)) continue;
                flagRecord(round, user, ur, ex, window, "Used");
            }
        }
    }

    static boolean once(String key) { if (!replayDone.add(key)) return false; if (replayDone.size() > 4096) replayDone.clear(); return true; }
    static String note(String task, String role, String ref, boolean approved, boolean untrusted) {
        String reason = approved ? "The agent chose approved habit " + ref + "; it runs only through the normal checks and approvals." : untrusted ? "Ignored " + ref + ": the task had read untrusted content." : "Ignored " + ref + ": it is not an approved habit.";
        return j("N", runId, task, "" + approved, approved ? "habit-invoked" : "habit-ref-ignored", role, ref, reason, "" + updatedAt);
    }
    static String after(String s, String d) { int i = s.indexOf(d); return i < 0 ? s : s.substring(i + d.length()); }
    static void observeReplay(int round) {
        if (!enabled) return;
        for (Task task : tasks) {
            TaskRun tr = runOf(task.id); if (tr == null) continue;
            String verification = verificationOf(task.id);
            String ex = exec(tr, task);
            if (task.name.startsWith("Approve: ") && "human".equals(ex)) {
                String step = task.name.substring("Approve: ".length());
                boolean isStep = step.startsWith("Habit: ") || step.startsWith("Habit step ");
                String operation = ktrim(after(step, ": "));
                if (isStep && tr.status.equals("Completed") && once("g:" + tr.id + ":" + tr.attempt)) out("replay", round, j("L", "approve", operation));
                if (isStep && (tr.status.equals("Failed") || tr.status.equals("Cancelled") || tr.status.equals("Escalated")) && once("d:" + tr.id + ":" + tr.attempt)) {
                    if (OPERATION.matcher(operation).matches())
                        out("replay", round, trace("Verification", runId, projectId, tr.id, task.id, tr.attempt, "HumanApproval", "Completed", updatedAt, operation, "Rejected", null, null, null));
                }
                continue;
            }
            if (task.name.startsWith("Habit: ") || task.name.startsWith("Habit step ")) continue;
            if (!isAgent(ex)) continue;
            String roleId = tr.assignedRole != null ? tr.assignedRole : task.roleId; if (roleId == null) continue;
            boolean byProvider = "habit-replay".equals(tr.provider);
            if (byProvider) {
                for (Artifact a : tr.artifacts) { String id = a.meta.get("habit.replay.id"); if (id != null) { replayed.put(tr.id, id); break; } }
                String habitId = replayed.get(tr.id);
                boolean bad = tr.status.equals("Failed") || tr.status.equals("Retrying") || tr.status.equals("Escalated");
                if (habitId != null && (verification.equals("Rejected") || bad || tr.failedLast) && once("q:" + tr.id))
                    out("replay", round, j("L", "decline", habitId, "A replayed result was turned back or failed a check.", "" + updatedAt));
            }
            if (!tr.status.equals("Completed")) continue;
            boolean anyUntrustedArt = false; for (Artifact a : tr.artifacts) if (untrustedContext(a)) anyUntrustedArt = true;
            boolean untrusted = taintUntrusted(task) || anyUntrustedArt;
            List<String> texts = new ArrayList<>(); for (Artifact a : tr.artifacts) if (a.text != null) texts.add(a.text);
            String text = String.join("\n", texts);
            for (String ref : refsIn(text)) {
                if (!once("i:" + tr.id + ":" + tr.attempt + ":" + ref)) continue;
                Boolean th = textHabits.get(ref);
                boolean approved = !untrusted && ((th != null && th) || (th == null && proposable.contains(ref)));
                if (approved && !byProvider) out("replay", round, j("L", "miss", ref));
                out("replay", round, note(task.id, roleId, ref, approved, untrusted));
                if (approved && th != null) {
                    out("replay", round, j("N", runId, task.id, "false", "habit-not-eligible", roleId, ref, "Habit " + ref + " was not applied: the task that chose it had already finished with its own answer, and a replay can only answer a task before it starts. The answer stands.", "" + updatedAt));
                } else if (approved) {
                    if (queued.size() < 16) queued.add(new String[]{runId, task.id, roleId, ref});
                }
            }
            if (byProvider) continue;
            if (!verification.equals("Verified") || untrusted) continue;
            if (!once("s:" + tr.id + ":" + tr.attempt)) continue;
            String seen = tr.id + ":" + tr.attempt;
            if (ledgerSeen.contains(seen)) continue;
            ledgerSeen.add(seen); out("replay", round, j("L", "seen", seen));
            String src = source(task, tr, roleId);
            if (src != null) out("replay", round, src);
        }
        for (String[] c : queued) out("choice", round, j("C", c[0], c[1], c[2], c[3]));
        queued.clear();
    }
    static String source(Task task, TaskRun tr, String roleId) {
        if (!roles.contains(roleId)) return null;
        if (task.effectful) return null;
        if (redactObjective) return null;
        if (tr.artifacts.size() != 1) return null;
        Artifact art = tr.artifacts.get(0);
        if (art.text == null || kblank(art.text)) return null;
        String output = take(art.text, 8000);
        List<String> ctx = new ArrayList<>(); long ctxChars = 0;
        for (String d : released(task)) {
            TaskRun dr = runOf(d); if (dr == null) continue;
            for (Artifact a : dr.artifacts) {
                if (excludedKinds.contains(a.kind)) continue;
                if (a.text == null) continue;
                String t = take(a.text, 2000); ctx.add(a.label + "\u0003" + t); ctxChars += t.length() + a.label.length();
            }
        }
        long criteriaChars = 0; for (String c : task.criteria) criteriaChars += c.length();
        long promptChars = task.objective.length() + criteriaChars + ctxChars;
        long inTok = tr.inTok != null && tr.inTok > 0 ? tr.inTok : promptChars / 4;
        long outTok = tr.outTok != null && tr.outTok > 0 ? tr.outTok : output.length() / 4;
        return j("S", runId, tr.id, "" + tr.attempt, roleId, task.objective, String.join("\u0002", task.criteria), String.join("\u0002", ctx), art.kind, output, "" + inTok, "" + outTok, "" + updatedAt);
    }

    // ---- scenario generation -------------------------------------------------------------------------------------------------
    static final String[] EXECS = {"agent", "agent", "agent", "agent", "human", "gha:ci.yml", "gha:ci.yml", "gha:release.yml", "script:Bash", "test", "deploy:prod", "deploy:has space", "repo:merge", "svc:mcp-action", "svc:mcp-action:sha256:ab", "nested:wf-9", "dist:gha:ci.yml", "dist:agent"};
    static final String[] STATUSES = {"Completed", "Completed", "Completed", "Completed", "Completed", "Completed", "Completed", "Completed", "Completed", "Completed", "Failed", "Retrying", "Escalated", "Cancelled", "Running", "Blocked", "Created", "Verifying"};
    static final String[] NAMES = {"Write notes", "Run CI", "Approve: Habit: github-action:ci.yml", "Approve: Habit step 2: deployment:prod", "Approve: Habit: not an operation", "Approve: something else", "Habit: github-action:ci.yml", "Habit step 1: deployment:prod", "Review", "Deploy"};
    static final String[] OBJECTIVES = {"Summarise the run.", "Write the release notes for 1.2.3.", "Draft the changelog entry", "Explain why the build failed", "Naïve café — 日本語 text"};
    static final String[] CRITERIA = {"Under 100 words", "Must include \"changelog\"", "Plain text only"};
    static final String[] LABELS = {"Notes", "CI log", "Release plan", "Verdict"};
    static final String[] KINDS = {"Document", "Document", "Document", "Verification", "Review", "Requirement", "Code", "Log"};
    static final String[] PROV = {"KeeperWritten", "KeeperWritten", "KeeperWritten", "AgentArtifact", "AgentArtifact", "RepositoryContent", "RepositoryContent", "KeeperWritten", "AgentArtifact", "KeeperWritten", "ExternalContent", "Unknown", "nonsense", null};
    static final String[] ROLES = {"r1", "r2", "r3", "writer"};
    static final String[] PIECES = {
        "VERDICT: approve", "Verdict = Reject", "verdict: revise", "  VERDICT : passed", "VERDICT: maybe", "no verdict here", "\u00e9 VERDICT: approve",
        "HABIT-DECISION: github-action:ci.yml | stands | The runner image changed.",
        "* habit decision: github-action:ci.yml | overrides | It deploys wrong. | Use v2. | github-action:ci-v2.yml",
        "HABIT-DECISION: deployment:prod | supersedes | Replaced by the blue-green deploy.",
        "HABIT-DECISION: deployment:prod | overrides | no alternative", "HABIT-DECISION: not an op | stands | x", "HABIT-DECISION: service:mcp-action | stands | ok | extra",
        "The build failed unexpectedly after a retry.", "All tests passed with no errors.", "I had to retry the deploy step because it timed out.", "The release workflow is flaky today, watch out.",
        "ci was fine but the run took far too long however it finished.", "The merge produced a stale result and we had to redo it.", "Everything worked without issues.",
        "/habit proc:aaa@1", "/habit proc:bbb@2", "/habit proc:ccc@1", "/habit proc:ddd@3", "/habit proc:aaa@1", "  /habit proc:eee@4  ", "/habit nope",
        "Plain prose that says nothing special at all.", "The api_key: sk-abcdefghijklmnopqrstuvwxyz0123 leaked in the build output and the build failed.",
    };
    static String text() {
        int k = 1 + below(4); List<String> ps = new ArrayList<>();
        for (int i = 0; i < k; i++) ps.add(pick(PIECES));
        if (chance(10)) { StringBuilder b = new StringBuilder(); int len = 3850 + below(110); while (b.length() < len) b.append("x"); ps.add(0, b.toString().substring(0, len)); }
        return String.join(chance(5) ? "\r\n" : "\n", ps);
    }
    static Artifact artifact(String kind) {
        Artifact a = new Artifact(); a.kind = kind; a.label = pick(LABELS); a.text = chance(8) ? null : chance(5) ? "   " : text();
        String p = pick(PROV); if (p != null) a.meta.put("aive.provenance", p);
        if (chance(6)) a.meta.put("aive.provenance.untrustedInput", chance(60) ? "true" : "false");
        if (chance(10)) a.meta.put("verdict", pick(new String[]{"approve", "REJECT", "Revise", "nonsense", " passed "}));
        if (chance(12)) a.meta.put("habit.replay.id", "hab-" + (1 + below(2)));
        return a;
    }
    static void scenario() {
        projectId = "p" + below(3); if (chance(75)) { owner = pick(new String[]{"acme", "ow ner", "o"}); repoName = pick(new String[]{"app", "web.site", "na me"}); } else { owner = null; repoName = null; }
        runId = "run" + below(100); updatedAt = 1_000_000L + below(1000); objUntrusted = chance(6);
        roles = new ArrayList<>(); for (String r : ROLES) if (chance(60) || r.equals("r1")) roles.add(r);
        redactObjective = chance(10); excludedKinds = new ArrayList<>(); if (chance(30)) excludedKinds.add("Log");
        tasks = new ArrayList<>(); runs = new ArrayList<>();
        int nt = 2 + below(6);
        for (int i = 0; i < nt; i++) {
            Task t = new Task(); t.id = "t" + i; t.name = chance(55) ? pick(NAMES) : "Task " + i; t.objective = pick(OBJECTIVES);
            for (int c = below(3); c > 0; c--) t.criteria.add(pick(CRITERIA));
            for (int d = 0; d < i; d++) if (chance(35)) t.deps.add("t" + d);
            t.hold = chance(5); t.reqVer = chance(35); t.executor = chance(8) ? null : pick(EXECS); t.roleId = chance(60) ? pick(ROLES) : null; t.effectful = chance(12);
            if (t.name.startsWith("Approve: ") && chance(80)) t.executor = "human";
            tasks.add(t);
        }
        boolean pipeline = chance(65);
        if (pipeline) { // the usual shape: prepare, execute, handle the results, review the execution
            while (tasks.size() < 5) { Task x = new Task(); x.id = "t" + tasks.size(); x.name = "Task " + tasks.size(); x.objective = pick(OBJECTIVES); x.executor = "agent"; tasks.add(x); }
            String[] system = {"gha:ci.yml", "gha:release.yml", "deploy:prod", "repo:merge", "svc:mcp-action", "dist:gha:ci.yml", "nested:wf-9", "test", "script:Bash"};
            for (Task x : tasks) x.hold = false;
            tasks.get(0).executor = "agent"; tasks.get(0).deps.clear();
            tasks.get(1).executor = pick(system); tasks.get(1).deps = new ArrayList<>(Arrays.asList("t0"));
            tasks.get(2).executor = "agent"; tasks.get(2).deps = new ArrayList<>(Arrays.asList("t1"));
            tasks.get(3).executor = "agent"; tasks.get(3).deps = new ArrayList<>(Arrays.asList("t1", "t2", "t0")); tasks.get(3).reqVer = true;
            if (chance(30)) tasks.get(4).deps = new ArrayList<>(Arrays.asList("t0", "t2"));
        }
        for (Task t : tasks) {
            if (chance(8)) continue;
            TaskRun r = new TaskRun(); r.id = "tr-" + t.id; r.taskId = t.id; r.status = pick(STATUSES); r.attempt = 1 + below(3);
            r.executor = chance(10) ? pick(EXECS) : null; r.assignedRole = chance(25) ? pick(ROLES) : null;
            r.provider = chance(25) ? "habit-replay" : chance(10) ? "other" : null; r.failedLast = chance(10);
            r.inTok = chance(40) ? Long.valueOf(below(500) - 50) : null; r.outTok = chance(40) ? Long.valueOf(below(500) - 50) : null;
            int na = below(4); if (chance(30)) na = 1;
            for (int a = 0; a < na; a++) r.artifacts.add(artifact(t.reqVer || chance(15) ? pick(new String[]{"Verification", "Review", "Document"}) : pick(KINDS)));
            if (t.reqVer && !r.artifacts.isEmpty() && chance(85)) { Artifact v = r.artifacts.get(0); v.kind = chance(75) ? "Verification" : "Review"; v.text = pick(new String[]{"VERDICT: approve", "VERDICT: approve\nLooks right.", "Verdict = Reject\nEVIDENCE: x", "verdict: revise", "VERDICT: maybe", "Looks fine to me."}); if (chance(70)) v.meta.remove("verdict"); }
            runs.add(r);
        }
        if (pipeline) for (TaskRun r : runs) if (chance(65) && !r.taskId.equals("t3") && !r.taskId.equals("t1")) {
            Artifact only = artifact("Document"); only.text = text(); only.meta.put("aive.provenance", pick(new String[]{"KeeperWritten", "AgentArtifact", "RepositoryContent"})); only.meta.remove("aive.provenance.untrustedInput");
            r.artifacts = new ArrayList<>(Arrays.asList(only)); if (chance(70)) { r.status = "Completed"; r.provider = chance(80) ? null : "habit-replay"; }
        }
        if (pipeline && chance(75)) roles = new ArrayList<>(Arrays.asList(ROLES));
        // runs stay in task order, except sometimes shuffled (Kotlin looks a task run up by key, so order is only the iteration of definition.tasks)
        textHabits = new LinkedHashMap<>(); textHabits.put("proc:aaa@1", true); textHabits.put("proc:bbb@2", false);
        proposable = new HashSet<>(); if (chance(70)) proposable.add("proc:ccc@1"); if (chance(30)) proposable.add("proc:eee@4");
        ledgerSeen = new LinkedHashSet<>(); if (chance(20) && !runs.isEmpty()) ledgerSeen.add(runs.get(0).id + ":" + runs.get(0).attempt);
        enabled = chance(90); haveClerk = chance(50);
    }

    static void print() {
        System.out.println("CASE");
        System.out.println(String.join("\t", "P", projectId, owner == null ? "-" : owner, repoName == null ? "-" : repoName));
        System.out.println(String.join("\t", "R", runId, "" + updatedAt, objUntrusted ? "1" : "0", roles.isEmpty() ? "-" : String.join(",", roles)));
        System.out.println(String.join("\t", "D", redactObjective ? "1" : "0", excludedKinds.isEmpty() ? "-" : String.join(",", excludedKinds)));
        for (Task t : tasks) {
            List<String> crit = new ArrayList<>(); for (String c : t.criteria) crit.add(hex(c));
            System.out.println(String.join("\t", "T", t.id, h(t.name), t.deps.isEmpty() ? "-" : String.join(",", t.deps), t.hold ? "1" : "0", t.reqVer ? "1" : "0", t.executor == null ? "-" : h(t.executor), t.roleId == null ? "-" : t.roleId, t.effectful ? "1" : "0", h(t.objective), crit.isEmpty() ? "-" : String.join(",", crit)));
        }
        for (TaskRun r : runs) {
            System.out.println(String.join("\t", "U", r.id, r.taskId, r.status, "" + r.attempt, r.executor == null ? "-" : h(r.executor), r.assignedRole == null ? "-" : r.assignedRole, r.provider == null ? "-" : r.provider, r.failedLast ? "1" : "0", r.inTok == null ? "-" : "" + r.inTok, r.outTok == null ? "-" : "" + r.outTok));
            for (Artifact a : r.artifacts) {
                List<String> meta = new ArrayList<>(); for (Map.Entry<String, String> e : a.meta.entrySet()) meta.add(hex(e.getKey()) + "=" + hex(e.getValue()));
                System.out.println(String.join("\t", "A", a.kind, h(a.label), h(a.text), meta.isEmpty() ? "-" : String.join(",", meta)));
            }
        }
        List<String> th = new ArrayList<>(); for (Map.Entry<String, Boolean> e : textHabits.entrySet()) th.add(e.getKey() + "=" + (e.getValue() ? "A" : "R"));
        System.out.println(String.join("\t", "L", enabled ? "1" : "0", String.join(",", th), proposable.isEmpty() ? "-" : String.join(",", new TreeSet<>(proposable)), ledgerSeen.isEmpty() ? "-" : String.join(",", ledgerSeen)));
        System.out.println("K\t" + (haveClerk ? "1" : "0"));
    }

    public static void main(String[] args) {
        int cases = 300;
        for (int c = 0; c < cases; c++) {
            scenario(); print();
            effects = new ArrayList<>();
            verificationReported.clear(); decisionReported.clear(); flagReported.clear(); replayDone.clear(); replayed.clear(); queued.clear();
            Set<String> seenAtStart = new LinkedHashSet<>(ledgerSeen);
            for (int round = 1; round <= 2; round++) { observeVerification(round); observeDecision(round); observeFlag(round); observeReplay(round); }
            for (String e : effects) System.out.println(e);
        }
    }
}
