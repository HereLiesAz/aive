# Reward learning

What is built is under "What exists"; what is missing is under "Gaps". Source: the owner's statements of 2026-12-21 and rulings of 2026-12-25 and 2026-12-30.

The aim: the app and the Queen correct and improve themselves from what happens. It does not add abilities the models lack.

## Owner's rules

- Both the Queen and the app learn.
- The Queen is responsible for the plan **and** for the workers she chose. Both are areas where she scores.
- One end point scores a whole run. That is its first score, not its last ([below](#ruled-2026-12-30-scoring-is-retroactive)).
- Along the way she is scored on everything she does; any score that can be given before the end is given then.
- Every score, early or final, is broken down for her: how and where it was earned.
- The Antagonist's pleas are her existing way to redeem herself.
- What is measured should feed self-correction, in particular memories delivered larger than tags. Users may opt in to share it.

## Rules that bound it

- Only signals the agent cannot write itself: tests, CI, keeper actions, habit replays and revocations, spend.
- Reward steers choices (role, model, procedure, habit). The memory layer still does not judge: nothing is ranked down, gated or hidden.

## The app's side

The app joins each task's choices to its outcome and picks by results: mostly what has worked, sometimes an alternative ([What exists](#what-exists)). A small local model trained on that work replaces another only when it wins on held-out tasks.

One person's runs give few outcomes, so learning is slow; shared reports help only if they carry outcomes.

## Ruled 2026-12-25

- The user can give a verdict on a finished run; it feeds the keeper-verdict score. Since 2026-12-30 any ended run takes one, and it can be changed.
- The point values are self-improvable: they start from the values first merged, and the app then sets the values that best motivate self-improvement.
- Against gaming: a change of values is judged by run outcomes (finished, retries, the user's verdict), never by score totals; values are bounded and their signs fixed; every ledger line keeps the points it was given; the scored party (the Queen and her agents) can neither set values nor give verdicts.

## Ruled 2026-12-30: scoring is retroactive

The owner: "even when a hive is scored well for the result it created, if that result is later discovered to fall short of what was needed from it, the app doesn't continue down the road behaving as if it scored well. The difference between real life results and the results of a game is that the game ends."

- The end of a run gives its first score, not its last.
- A correction has to reach what was built on the score, not only the total.
- Partly built. A swarm that continues another and fails a test or CI step, or a commit later read as taken back, marks the earlier swarm **doubted** (Past hives and the queen's planning packet say which): no points change, and a verdict you give afterwards settles it. A step you run again has its earlier pass taken back; you can judge any ended swarm and change your mind; and the app's choices follow both. A verdict also reaches the value tuning, creature Resonance, hatchlings, the training export and what the queen is told. The rest of the design, and what stands in the way, is in [`../Procedural-Ecosystem.md`](../Procedural-Ecosystem.md), "Retroactive scoring".

## Ruled 2026-12-30: the queen reviews every ended swarm

The owner: "Score the swarm harshly, smaller penalties for well performing creatures. For both poorly and well performed swarms, no creature may have the same score as any other. And a hive cannot be finished without the queen completing the review, whether the hive was completed or stopped, without ALL creatures receiving a -10 penalty. The queen must review her reviews as part of her hive setup and planning stage."

- **When.** A swarm that completes, fails or is stopped owes her a review, once the Antagonist is done with it. So does a swarm it ran inside itself.
- **What she gives.** Good or poor, and every creature in order from best to worst with a line on each. A creature is a role that had a step; never the queen, and never the Antagonist, which is no neuron creature and a separate entity from the queen (the owner, 2026-12-30). She reads what it found and any step it took over, and gives it no place. She gives an order, not numbers, so no two marks can be equal. An answer that does not place each creature once is asked for once more.
- **Marks** (`workflow/improvement/SwarmReview.kt`; the numbers are provisional). Good swarm: the worst takes +1 and each place above it one more. Poor swarm: the best takes -5 and each place below it 5 more.
- **The keeper's verdict is added, not mixed in.** The owner: "Keeper scoring is added to scores. It does not replace. It does not automatically mix. It SHOULD tell the queen something else that she didn't know before." It never changes her judgment or her marks, and her review is not told it. It keeps its own effects (below), and it reaches her in her planning packet beside what she gave; a later verdict on an older swarm brings that swarm back to her.
- **No model.** A queen with no Source reviews by rules: fewest lost steps (failed or escalated) first, then the larger share completed, then the fewest retries, then the role id; a swarm that did not finish is poor. (Default; not ruled.)
- **Unreviewed.** With a model, a spend cap or an answer with no full order: every creature takes -10.
- **Closing the app is no ending.** The owner: "If the app closes, the swarm should be paused." / "That's not a swarm ending." A review the closing cut off, or a swarm that ended before her model was attached, is reviewed at the next opening, and nothing is marked until then. No creature is retired while a review is under way, and `aive run` stays for it. A swarm taken up again owes a new review. Swarms from before these rulings owe none.
- **What a mark does.** It is added up per role on the creature card, and moves the role's Resonance by 100 a point of 10,000, so -10 is what a barren run costs.
- **Automatic scores.** Each step is scored as it happens, by rule (the values below). A creature card shows their total per creature as **Step score**, beside the queen's marks and added to neither them nor Resonance.
- **Planning.** Her last 8 reviews go into her planning packet (`swarmReviews`), each as it now stands, unreviewed ones included.

## Ruled 2026-12-30: an agent queen's authority, and who scores

The owner: "Because the queen is sometimes programmatic, it's good to give her programmatic options. A queen whose role is filled by an agent should have complete autonomy and ability to change basically absolutely anything about the ecological system and the swarm. That is, anything but the rules I've set (she can change values used by them) and the scoring system-- which SHOULD have her score, the keeper's score, perhaps a scoring guest performed by an agent who receives no score for themself except for what the keeper may give them-- and a programmatic, automatic, always given immediately set of scores."

- **A programmatic queen** is given programmatic options.
- **An agent queen** may change anything about the ecology and the swarm, except the rules the owner has set and the scoring. She may change the values those rules use.
- **Ruled 2027-01-01:** she may not wipe anything without permission, Echo least of all. Nothing asks the owner for it, so she has no change that wipes.
- **Scores:** hers, the keeper's, perhaps a guest scorer's (an agent scored by nobody but the keeper), and programmatic ones, given automatically and at once.
- **Read as the owner's rules** (not ruled; say otherwise if wrong): approvals, permissions, tool ceilings and spending caps. She cannot grant herself or a creature any of them.

### The guest scorer as built

Built 2027-01-01, when the owner answered "Do you want a guest scorer?" with "Yes, build it". It is off until turned on (Swarm, Guest scorer), since each scoring is another request to a model.

- **Who.** An agent asked through your linked Sources, in the order the queen's calls take when no Source is pinned on her role (one with your key and a known price first, a keyless one last), with no role, no instructions and no memory tags: only the situation and the question. It has no step in the swarm, is not in the queen's ranking, and has no score of its own.
- **When.** After her review of an ended swarm, and of a swarm run inside it. It is shown the swarm as she is shown it, and neither her review nor your verdict.
- **What it gives.** What she gives: good or poor, and every creature in order with a line on each, so no two have the same mark. An answer that does not place each creature once is asked for once more.
- **How it combines.** It does not. Its marks are added to neither hers, Resonance, the step scores nor your verdict. A creature card shows their total as **Guest score**; Past hives shows each swarm's; her planning packet carries it after your verdict, apart from her own.
- **Its only score** is yours: **Good scoring** or **Poor scoring** on a swarm it scored (Swarm, Past hives), changed the same way. It carries no points and changes nothing; it is kept with that scoring and she is told it. A swarm taken up again and scored anew is judged anew.
- **No penalty.** One that cannot be asked (no Source, the hourly spend cap, no full order, the app closed) leaves nothing and is not asked again. It never scores swarms that ended while it was off.
- **Where.** The rules are in `aive-queen/src/review.rs`; `ApplicationRuntimeReview.kt` asks it; `GuestScorerStore` keeps the switch. The headless engine of `aive run` has no switch and never asks it. An agent queen cannot turn it on or off or judge it.

**Defaults, not ruled:** that its marks use her numbers; that they move no Resonance; that she reads them; that your verdict on it has no points; which Source it uses; and no retry or penalty.

### Her authority as built

A queen is an agent queen when a model can speak for her and her creature (the orchestrator) is filled by an agent. She is asked when more steps of a swarm have ended than at her last turn, one turn at a time, within what may be spent. Training, habit and dispute test swarms are not hers to change. The rules are in `aive-queen/src/authority.rs`; `ApplicationRuntimeAuthority.kt` applies what they accept. Her prompt states the situation and what she may change, and gives her no character.

| She may | How it takes hold |
|---|---|
| Rewrite a step not started, give it to another creature, make it wait for more, add a step | At once, in this swarm. A step change meets the revision gate |
| Rest the swarm, end her own rest, stop it | At once |
| Set how many steps of this swarm run at once (1 to 24) | At once. The swarm keeps it; the saved hive does not change |
| Rewrite a creature's instructions, rename or describe it, move it to another Source, put it to sleep, wake it, make one from another (it begins with that creature's Echo) | From the next swarm |
| Set the values below | For swarms made after the change, so records already written are not reread. Memory values: at once |

Values she may set, each with bounds. Each starts at the number the rule was written with, so nothing changes until she sets one (names and bounds: `authority.rs`; the app's defaults: `EcologyValues.kt`).

| Area | Values |
|---|---|
| Resonance | `resonance.start`, `read`, `approval`, `barren`, `resonant`, `faint` |
| Integrity | `integrity.retry`, `failure`, `synapse` |
| Birth | `mutation.chance`; `birth.hatchParents`, `pollenParents`, `pollenBlock` |
| Life signals | `life.overdrivenProducers`, `lowBudgetPercent`, `feverRequests`, `feverSlowness`, `feverMinRecords`, `feverFailedTasks` |
| Disputes | `dispute.rounds` (until she sets it, the rounds you adopted), `minimumRounds` |
| Retry | `retry.baseMillis`, `maxMillis`: the wait after a Source's own failure |
| What you are told | `warn.stallMinutes`, `budgetPercent`, `costPacePercent`, `costPaceStepsLeftPercent`, `failedAttempts`, `blockedSteps`; `suggest.cooldownMinutes`, `dismissedDays` |
| Who is asked for help | `peer.weightRelevance`, `weightHistory`, `weightCapacity`, `exploreBudget`, `provenBudget`, `historyHalf`, `maxPending`, `wakes`, `wakeCooldownSeconds`, `wakeWindowMinutes` |
| Choice by record | `choice.explorePercent`, `minResults` |
| Planning | `plan.steps` (a number the goal states still holds under it), `goalClauses` (never under 8), `reviewRounds`, `revisionRounds` (her tries at changing a running swarm's plan), `researchFacts` |
| Training | `training.rounds`, `tasks`: a trainer may still only set fewer, and the spend cap is not among them |
| Memory | `memory.likenessPercent`, `packetItems`, `packetChars`, `attempts`, `attentionPercent`, `habitRuns`, `habitSharePercent`, `habitWindow`; only where memory is attached |

The memory values are your memory settings themselves: what she sets shows where you set it, holds for every swarm at once, and the later of yours and hers stands.

A value read for a swarm is the one that stood when that swarm was made. Choices made outside any swarm's record (who is asked for help, which Source is picked by record, which creature has more Resonance) take the value as it stands.

**Denied, in code.** A change with an operation or a field outside the set is refused whole.

- **Scoring:** the score ledger, score values, verdicts, marks, reviews, confidence, `resonance.mark`, and what a poor verdict costs Resonance.
- **Anything that wipes:** a creature's Echo or Resonance (she reads both); every value that says how Echo is counted or what it does (`echo.*`, `kinship.*`, `inbreeding.*`, `birth.inheritShare`, `mutation.echo*`, `integrity.septic`). Sending a step round again is hers: every attempt is kept and counted, so it wipes nothing.
- **Approvals:** she cannot decide, remove or skip one, reword an approved step, or copy a creature that approves. A step she adds that changes something waits at your approval.
- **Permissions and tools:** a step goes only to a creature that can do and use no more than its present one. A creature she makes holds what its parent holds.
- **Spending:** budgets, allowances and caps.
- **Your rules:** the Antagonist, waking a swarm you paused, and putting the orchestrator to sleep.
- **Outside content:** in a swarm that read it, she writes no words (instructions, objectives, names), which would otherwise be kept as yours.

Every change, made or refused, is kept with her reason and what it wrote over, shown in Messages for that swarm, and written to the log (Settings > Log).

**A programmatic queen** can be given the changes of a fixed shape that would be accepted as things stand (`authority.options`) and have the chosen ones applied (`applyQueenOptions`). No rule for choosing among them was given, so nothing chooses yet.

**Defaults, not ruled:** the turn's timing; the Antagonist out of her reach; the Resonance value of an approval by a creature counted as ecology; values taking hold for later swarms (memory values at once, as your settings do); the bounds of each value; creature changes taking hold from the next swarm; a creature she makes not being hatched, so it does not fall silent.

**Not yet hers:**

- The Antagonist's counts and takeover rules: refused. How often there is one and how many attempts each has are your choices (Swarm, Antagonist; [Genome](../Node-Creature-Genome.md#the-antagonist)); the owner may open them to her later.
- Which engine does a memory stage (a choice of model), and whether creatures sort memory (it spends).
- The two timeouts after which a step comes to you: that is when you are asked.
- The app's own retry after its own errors, the limit on one dispute model call, and the peer mailbox's queue sizes (all mail, per sender, invitees): the app's working, not the ecology's.

## The values and how they are tuned (`ScoreValues.kt`)

| Value | Sign | Starts at |
|---|---|---|
| Plan started as written / edited / declined | + / + / − | 3 / 1 / 2 |
| Step passed its test or CI | + | 2 |
| Each retry (off the step and off the run) | − | 1 |
| Step failed | − | 2 |
| Plea held / failed | + / − | 2 / 2 |
| Suggestion taken / declined | + / − | 1 / 1 |
| Run finished / failed | + / − | 5 / 5 |
| The keeper's verdict | ± | 4 |

Only the size of a value moves, between 1 and 10. An unchecked finish, a provider's fault, a stopped run, an unreviewed plan and cost stay worth nothing.

*The tuning rule (the assistant's choice of mechanism; the owner may change it):*
- A run's quality, from outcomes only: verdict (good 4, none 2, poor 0), plus 2 if it finished, plus 2 if it finished without retries (1 after one retry). A stopped run and a declined plan are not judged.
- Over 8 ended runs planned under one set of values, the qualities are summed. First the accepted values are measured; then one value is moved by one (in a fixed rotation: each value up, then down) and the next 8 are measured.
- Strictly better: the move is kept and tried once more. Otherwise the accepted values return, are measured again, and the next move follows.
- A verdict changed later judges the moves again, on the same swarms. A move kept or dropped wrongly is put right at the next plan, and the sizes are measured afresh.
- A change takes hold when a plan is recorded. Every change is appended to the score store (`ScoreValueEpoch`), and each line records its points and the version of values; a run is scored with one version throughout.
- Limits: a window of 8 runs is noisy, and runs differ in difficulty, so a move can be kept or dropped by chance. Outcomes are what the swarm produces, so a Queen who planned only easy steps would raise them; the verdict is the one signal she cannot influence by shaping the work.

## What exists

- **The score ledger** (`workflow/improvement/`: `QueenScoreLedger.kt`, `SettingsQueenScoreStore.kt`, `QueenScoring.kt`). One append-only store on the device; a line has points, the version of values they were given under, time, the choice it came from and a key, so nothing is scored twice. A line later proved wrong gets a correction line naming it.
- **What is scored, from signals an agent cannot write itself:**

| When | Signal |
|---|---|
| Plan | The keeper's decision: started as written, started after asking for the other size, or declined |
| Each step | The engine's journal: a test or CI step passing (also confirming the finished work it ran after), a retry or a reassignment to another role (counted alike), a failure, a rerun by the keeper. A failure the provider caused is recorded at 0, and a run it ended is not judged (no run-end points, no plea) |
| Antagonist's plea | A takeover *she* allowed, once the run finishes or fails |
| Suggestions | Go ahead or No thanks |
| End of run | Finished, failed or stopped, with the cost in the line |

- **The point values** are in `ScoreValues` and tuned by the app (above).
- **The keeper's verdict:** once a swarm has finished or failed, the chat shows **Good result** / **Poor result** over the feed until one is tapped. Swarm › **Past hives** shows the verdict that stands on every ended swarm, stopped ones included, and changes it. The latest stands; each change is a further line naming the one before, and the same answer adds nothing. A verdict cannot be withdrawn. It is worth points to the Queen only on a swarm she planned (`ApplicationRuntime.giveRunVerdict`, reached only from those two controls; no tool or protocol calls it). It asks for nothing: no badge.
- **A poor verdict reaches what was built on the swarm**, and is lifted if you change it back: each creature with evidence in it loses a barren run's Resonance instead of gaining any, on top of the queen's mark; its steps are neither counted nor exported as training examples; a creature hatched from it says so where you adopt it and on its card, and works on; the queen's breakdown says it was believed good. A creature the lower Resonance has already sent dormant wakes once it is above 0 again.
- **The breakdown** goes into her planning packet (`scoreBreakdown`), one entry per run with its total and lines, the last 8 runs. The Evolve panel shows the overall total.
- **The app's side:** each success and each failure is kept as a choice record (role, provider, model, retries, cost). A success a test or CI confirmed counts at once. One only the agent reports counts for nothing until you judge its swarm, and then as you judged it. A step the keeper left to the app goes mostly to the Source that has done best in that role, and about one time in seven to another, one not tried yet if there is one (`ChoiceOutcomeLedger.selectCandidate`, called by `AgentProviderRegistry.select`). A retry counts as a failed attempt. What a Source is expected to do is worked out from the whole record at every choice (`standingOutcomes`): a success taken back by a retry or by the keeper running the step again, stops counting at once. While the keeper's latest verdict calls a swarm poor, its successes count as failures. A pin and the keeper's own order of Sources come first. The command-line engine keeps no record, so it takes Sources by turn.
- **The same record picks more than the Source.** One rule (`ChoiceOutcomeLedger.choose`) and one record, read by the part being chosen (`ChoicePart`); no model is called for it, and with nothing recorded the usual one stands:

| Chosen | Between | Where |
|---|---|---|
| Role | The active roles with the authority a step needs, for steps the app itself adds: writing tests, picking an environment, checking. Where the record says nothing, the one with more Resonance from being taken up than all the others (`evolution.mostResonant`) | `AgentProviderRegistry.chosenRoles` |
| Model | Where you left a Source's model as it comes: its usual model, and those of the same Source whose listed prices are no higher | `AgentProviderRegistry.chooseModel`, `AgentProvider.choosableModels` |
| Procedure | The formed sequences that match the objective and whose steps may all be repeated | `HabitStepReplay.plan` |
| Habit | The formed habits that share the most words with the objective | `HabitStepReplay.plan` |

  A habit's step is done by the engine, so its own end is its result; a procedure succeeds when its last step does and fails when any does. Either is taken back when a step of it is run again. A text habit that can answer a step outright still always does: the other choice there is a model call.
- The memory layer does not judge by the ledger: it is read only to pick which procedure or habit is proposed; none is hidden or ranked down.
- Per-delivery memory records (origin, size, uptake, session outcome): `memory/MemoryDeliveryLedger.kt`, shown in the Memory place.
- Opt-in sharing of those counts, proposal counts and typed notes: Settings > This device, [`../PRIVACY.md`](../PRIVACY.md).
- The router's cost-per-success ranking (`costPerReliability`).
- **Training on accepted and rejected work, up to the training itself.** With **Keep training examples** on (off by default), each agent's step that a test, a CI step or a reviewer accepted or turned back is kept with that verdict, and a later verdict replaces an earlier one (`workflow/refinement/LadderDataset.kt`, [`../PRIVACY.md`](../PRIVACY.md#training-examples-off-by-default)). `tools/refinement_training` builds the corpus, trains a small model on it, judges it on held-out steps and writes a Store package for one that passed. Nothing has been trained.

## Gaps

- No model has been trained on accepted and rejected work: that needs some hundreds of kept examples, at least 40 of them turned back.
- A step you run again does not mark a kept training example as turned back; only tests and reviewers do. A poor verdict leaves a swarm's examples out, without turning them into rejected ones.
- The role that reviews a plan is not picked by the record: a review comes before any step, so nothing recorded is about it. A role the Queen or you named for a step is never swapped.
- A step the app restarts half way (the app was closed) goes on with the Source's usual model; the record names the model that finished it.
- A verdict cannot be changed once it is given, and nothing that happens to a result after its run reaches its score except your running a step again.
- A process that can drive the app's own screen or edit its stored settings could give a verdict or change values; nothing defends against that.
- A refused plea, habit replays and revocations are not scored.
- A step escalated to the keeper (not reassigned) and then retried on their say is not counted as a failed attempt.
- A run replaced while not on screen gets its end scored when she next plans.

## Recall reach

Recall before a prompt stops at heredity ([`Memory-layer.md`](../Memory-layer.md), "Workflow banks and lineage").

*Proposed, not built:* look across unrelated banks during sleep, making links only; follow such a link later only from a lineage memory.
