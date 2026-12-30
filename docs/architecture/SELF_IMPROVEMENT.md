# Self-improvement, and the Hall Monitor

The swarm improves itself through one loop, and the loop is part of what it improves. This note says what the loop is, how the Hall Monitor is used in it, and the rules written into the fabric so that improving the loop itself is **possible, expected, and never blockable by the loop**.

Where the keeper meets it:

- **While a swarm runs,** the queen offers suggestions from a closed menu (`QueenAction`, `queen/QueenSuggestions.kt`) as Ask cards to accept or dismiss. Her sightings and the Nanny's unused findings are kept in the same store (`SettingsImprovementStore`), and the next planning reads them.
- **Evolve** lists the waiting and adopted proposals (`ImprovementAdoption`), with **Adopt**, **Dismiss** and **Undo**. A refusal is said in a few words.
- **Memory › Habits** lists the habit offers (`HabitOffersPanel`), with the same three choices.
- **Schedules** (in the Swarm place) has **Add the coding suite's schedules**. It installs the coding suite, the loop's hive included, with its weekly schedule off. A cycle starts when the keeper starts the hive or turns the schedule on, and `CycleIngest` reads the finished run.

## 1. The Hall Monitor

The Hall Monitor (`HallMonitorRole`) is a model-backed role with no authority. It writes a `HallMonitorReport`: findings with evidence, counter-evidence, falsification criteria, at least two remedies, a no-change option, and test designs for the orchestration and memory layers. The Antagonist reviews it cold. The loop below gives it its data and uses it as its observer. In any other run its report can freeze the run (§7).

## 2. The loop

`suite-self-improvement` ("Self-improvement cycle") is an ordinary hive in the coding suite. It **only reads and reports**: no approval step, no repository operation, no code-changing step. So it can run on a schedule (weekly, off until the keeper turns it on) and can never wait on a person or block another run: every step fails the run (`FailWorkflow`) instead of asking for a decision, so a step that cannot finish ends the cycle as failed and never leaves it waiting, which would hold every other scheduled start and remote launch. Its steps:

| Step | Role | What it does |
|---|---|---|
| `observe` | Hall Monitor | Reads the run's evidence (§3) and writes the `HallMonitorReport`. |
| `challenge-report` | Antagonist | Reviews the report cold; unsupported claims are struck. |
| `examine-loop` | Architect | Examines **the loop itself** (its steps, its evidence, the Hall Monitor's instructions), independent of the report, so the Hall Monitor never grades its own overlay. |
| `challenge-loop` | Adversarial Reviewer | Attacks that examination, above all for any change that would make the loop harder to change. |
| `propose` | Product Manager | Turns what survived into proposals (§4). Must include at least one proposal about the loop, or `META-NO-CHANGE` with its evidence. |
| `refine` | Adversarial Reviewer | Last attack on the proposals; only survivors are listed. |

The evidence is put in the run's objective at start (`launchSavedWorkflow`, for every start of the loop's hive; `SwarmEvidence`, deterministic, computed from the run history on the device; the objective of such a run is marked external content, and the earlier proposals it quotes are model text, each quoted as a one-line `⟦agent-written: …⟧` fence the loop reads as data): per role, workflow and provider, the runs, steps, completions, failures, escalations, retries, tokens, cost, and the change since the last window, plus what memory delivered to models in the window (`MemoryDeliveryLedger`'s per-delivery records added up by origin, size, uptake and session outcome, counts only, with the window before's total; unavailable records are said to be unavailable, not zero; nothing here reaches recall, so the memory layer ranks, gates and hides nothing by it), plus what was adopted since the last cycle and what it did to the numbers (a role's fail rate over the window before the adoption against the time since, and "no steps" rather than 0% where one side has none), plus what the last cycle concluded about the loop if it said it needed no change (a finding to re-examine, quoted as data), plus a section **"The loop, as it is now"**: the loop's own steps and the Hall Monitor's instructions, so the loop always sees itself.

## 3. One ledger for every mechanism that proposes

Three things notice what could be better, and they share one ledger (`ImprovementStore`) shown in Evolve, with habit offers under Memory › Habits. Each keeps making its own proposals; each is mirrored in (`ProposalMirrors`), labelled with its `ImprovementSource`, and a decision holds in both:

| Source | Notices | Proposes | Adoption |
|---|---|---|---|
| **The loop** | A model reading the swarm's evidence, and the loop itself | Any kind (role instruction, hive step, template revision, schedule, evidence, loop definition) | Role instruction, hive-step objective and [template revision](../Step-Templates.md) applied by the app; other kinds noted |
| **Run history** | Deterministic heuristics: the same failure twice, a fix after failures, the keeper's repeated corrections | Lines added to a role's instructions (`RoleInstructionProposalLedger`) | The mechanism's own `approve`, which refuses a role that changed since the draft |
| **Habits** | An operation done often enough to be a habit, and not one that mostly failed | A step for a hive (`HabitInvocation`), once per operation however many workflows can see it | **Adopt** asks which of the keeper's own hives takes the step and adds it there (`ImprovementAdoption.adoptHabit`), behind an approval step when the habit asks for one (`HabitApproval`). **Undo** takes both out again, unless something now depends on the step |

A decision made through the role-instruction ledger is followed here, and one made here is made there, so the two never disagree. The loop **reads the other two as evidence**: the evidence lists, per mechanism, what is waiting, adopted, dismissed and reverted, and what you dismissed recently, so it does not propose again what you already turned down. Adopted run-history proposals get the same before-and-after fail rate as the loop's own. The substrate (evidence, ledger, mirrors, applier) is code and deliberately thin; every judgment is data the loop may propose to change.

## 3a. Proposals, and who decides

The last step's text holds proposal lines (`IMPROVEMENT | kind | target | summary | new text | expected effect, measurable | how to undo`): exactly seven fields separated by space, pipe, space, and a pipe that belongs to a field's own text is written `\|`. A line with the wrong number of fields is counted as malformed, never read with its fields shifted. The app parses them into a ledger (`ImprovementStore`), nothing else. **A proposal changes nothing.** It reaches a role, a hive or a schedule only when the keeper approves that exact change (invariants 4 and 8: no agent, no scheduled run and no remote interface adopts a proposal). Agent text is untrusted (invariant 3 and the role-instruction rule): it is bounded, quoted, shown with its evidence, and applied as text only.

Adoption records the text before and after. **Undo** restores it. Every improvement is reversible, which is what makes allowing all of them safe. So that stays true: a decision is a compare-and-set on the proposal's status (a second tap, or a proposal no longer open to that decision or no longer in the ledger, changes nothing and says so; a dismissed or reverted one can still be adopted), the roles and hives it changes are read when the decision runs, a proposal is recorded as adopted only after its change was saved, and the ledger never forgets an adopted proposal (it forgets dismissed, then set-aside ones, oldest first, when it is full). A step proposal's card shows the objective it replaces beside the new text. What adoption adds to a role's instructions is bounded (the lessons section and the adopted-improvement lines each have a cap), so a prompt cannot grow without limit. A cycle that finished while the app was closed is read from the run history at startup, once.

## 4. The amendment clause

The loop's own definition, its evidence, its role instructions and its schedule are improvable through exactly the same path as everything else. The fabric keeps that true in six ways, each with a test (`SelfImprovementClauseTest`):

1. **Self-inclusion.** Every cycle examines the loop (`examine-loop`) and its evidence includes the loop as it is. `LoopIntegrity.violations` names what a hive that claims to be the loop lacks, from its structure and not from words in a step: the examination (a step of a role other than the Hall Monitor, not waiting on its report), its challenge by a different role, proposals that follow from both, a last step that follows from every step and is followed by none, no step that can be skipped (a condition) or withhold its output, every step an agent step that fails the run rather than asking a person or handing the step to another role, no approval, repository, script, deployment, action, test, external-service, nested-workflow or distributed step, no implementing, test-authoring or release authority, no role (checked where the roles are known) that can write, run commands or open a pull request, and the two proposal line forms the app reads in the steps that write them. What a model does with its instructions cannot be checked here; that the loop examined itself is checked where its result is read (point 2). It is enforced where the system acts on the loop: **adopting** a proposal that would leave the loop breaking it is refused, with the reasons, and the card warns beforehand; and a **start that is not the keeper's own** (scheduled or remote; `launchSavedWorkflow`) of a hive that no longer keeps it is refused with the reasons, which a schedule keeps in its note. The keeper's own edits are not refused (point 3).
2. **Obligation, not just permission.** A cycle must end with at least one proposal about the loop, or `META-NO-CHANGE` with evidence. A `META-NO-CHANGE` counts as examining the loop only if its reason is a sentence's worth of text (60 characters) that cites a number from the evidence; the check is shallow on purpose, and a model can still write a plausible one. It is also a finding the next cycle must re-examine: the next cycle's evidence quotes it, as data, and says when it was too thin to count. `LoopObligation` works out when the last cycle skipped itself, or the loop has not examined itself for three weeks, and Evolve’s Decisions screen says so.
3. **No lock exists.** There is no "protected", "frozen" or "core" flag on a hive, role or schedule, and none may be added for the loop. The loop's hive is an authored copy, never a package or built-in (`installCodingSuite` saves it as authored; the test checks it is editable like any hive, and a keeper's save is never refused even if it breaks the loop's rules, though a schedule will then not start it until it keeps them again; deleting it is the keeper's too).
4. **Same path, same standard.** A proposal about the loop is judged exactly like any other: the ledger and the applier take no account of the target when working out what to change (`ImprovementApplier.plan` has no branch for it; the test applies a proposal against each of the loop's own parts). The one addition is the floor of point 1, which any proposal about any hive is measured against only when that hive is the loop: a change that keeps the loop's rules is adopted like any other, so the loop stays improvable. The loop's own steps can challenge a proposal about the loop but cannot veto it; only the keeper decides.
5. **Never blocked by the loop.** The loop has no approval step and no gate, and none of its steps escalates to a person, so it cannot hold itself or anything else up; a failed cycle is only a failed cycle.
6. **Reversible.** Adoption stores before and after; **Undo** restores the before.

What the clause does not do: it does not force the keeper to adopt anything, and it does not stop a keeper deleting or rewriting the loop. It stops the **system** from exempting itself, locking itself, or quietly dropping itself from review.

## 5. Why it should be hard to improve on

- It is skeptical by construction: the Hall Monitor's evidence contract (counter-evidence, falsification criteria, a no-change option) and two adversarial passes, one aimed at the loop.
- It is measured: each proposal states how its effect will be measured, and the next cycle's evidence reports the before and after numbers of what was adopted.
- It is small: six steps, read-only, one ledger.
- Where it can still be improved is the point: the measures, the evidence, the steps and the instructions are all text the loop may propose to change.

## 6. Open decisions (wrong if…)

- **Evidence is counts, not quality.** It sees failure, retry, escalation, cost and token numbers, not whether the work was good. Wrong if cheap, failing-free work is bad work; the Antagonist and the keeper judge that, and a quality measure is a proposal the loop should make.
- **The weekly window.** Seven days of runs on one device may be too few to see a trend. Wrong on a quiet device.
- **Applying is limited.** The app applies role-instruction, hive-step-objective and template changes (and a schedule's cadence is changed by hand). Other kinds are recorded as noted, for the keeper to do.
- **Role changes are global.** A role is one catalog shared by every hive (`PROCEDURAL_MEMORY.md` §10): an adopted instruction change applies everywhere.
- **The no-change check is shallow.** A reason of a sentence that cites a number counts as an examination of the loop. Wrong if models learn to write such sentences by habit; the next cycle quotes it back as a finding and the keeper reads it.
- **A model can still write a bad proposal that sounds good.** The gates are two attacks and the keeper. Wrong if the keeper approves without reading; the card shows the exact text and the undo.

## 7. Using the Hall Monitor beyond the loop

- **Watching (the loop).** The Hall Monitor is the loop's observer, weekly and read-only.
- **Stopping a run that is going wrong now.** When a run holds a Hall Monitor report that passed the Antagonist's review, the runtime freezes that run by itself (`governHallMonitorLocked`, over `HallMonitorGovernanceService`) and starts the Orchestrator's review. The keeper answers on a card, **It holds** or **Set it aside** (`NannyFreezeAsk.kt`), and the run goes on once both reviews are decided. Nothing she recommends is applied. Trying a remedy in an isolated run (`HallMonitorSolutionTrialService`) has no button; a launch objective that names the finding and the remedy starts it (`HallMonitorSolutionTrialRouting.kt`).
- **Improving the Hall Monitor.** Its own instructions are a role like any other: the role-instruction proposals of its own failures reach the role-instruction ledger, and the loop may propose changes to them (it is in the loop's own evidence).
