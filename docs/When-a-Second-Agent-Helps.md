# When a second agent earns its cost

Written from a 2026 write-up on multi-agent coding (the GVS5H paper, memdoor's independent rebuild, an Amazon-internship study, Anthropic's Applied AI guidance of 22 October, and the setups that ship code daily). The numbers below are that write-up's, not measurements of The Aive.

**The rule.** A second agent helps only when it gives something one agent cannot have:

1. **A separate context window** for a side task that would flood the main one (search results, logs, files not reused).
2. **Independent tasks that run at the same time** (no shared files, no result one needs from the other).
3. **A different model** from the one whose work it checks. One conversation can replay the roles of one model; it cannot replay two.
4. **An independent review**: a checker that did not write the work and proves each objection with a test that fails before the fix and passes after.

A second agent that gives none of these is one agent's work at a higher price. Each one is Keep, Remove, or Test first.

## What a second agent costs

- Tokens: every agent sends its own requests; the GVS5H manager-and-worker loop used about 3x the output tokens.
- Time: memdoor's rebuild took a median 40 minutes and $0.39 a problem; the longest run took 4 hours.
- Fidelity: each handoff is a summary, and "passing information back and forth with each handoff degrad[es] fidelity."

## What the evidence says

- A team of Qwen3.8-27B models scored 92.4 against 66.8 for a single call on 100 hard LiveCodeBench problems. Against Claude Fable 5 alone (90.4) the gap carried p = 0.88: not significant, and Fable was never run inside the team setup. The verified result is the small model's gain over itself.
- With thinking off, memdoor's team solved 47 problems to one call's 35: 17 gained, 5 lost.
- A single conversation playing every role beat a same-model team on HumanEval (92.1 to 91.6) at lower cost ($0.020 to $0.026). At a matched thinking budget of 1,000 tokens, single agents beat sequential teams 0.418 to 0.379; teams won at 100 tokens.
- An automatically mixed pair of models scored below the better model running every role (87.0 to 90.8, and 80.0 to 83.6).
- The grader decides the result: a stock-grader bug moved the small team by 5.4 points and Fable 5 by none. Check the checker.

## Where The Aive already agrees

- The Echo rule ([The ecology is the swarm](Ecology-and-the-Swarm.md)) counts a model reviewing its own output, or agents of one model and one prompt checking each other, as one voice heard more than once. Only something different lowers it: another model, provider or prompt lineage.
- A step that must hand back a review or a verification is given a provider other than the ones that made the work it checks, when another is eligible (`workflow/CheckerIndependence.kt`). It is a preference: with only one eligible, the check still runs.
- Each Antagonist holds one takeover at most, and a case that persuades no one does not use it (`rust/crates/aive-core/src/antagonist.rs`). It may challenge as much as it likes, and put its case twice a swarm, or three times if you choose Aggressive.

## What a reviewer or gate must do

- Start in a fresh context: the change and the task, not the writer's conversation.
- Where more than one provider is connected, be a different model from the writer.
- Come with a check: an objection that is a runnable test (fails before, passes after) or a brute-force comparison may force a rewrite. An objection that is only an argument is advisory.
- Never overwrite a result that passed its checks with one that did not: keep the last output that passed, and say so when a later round replaces it.
- Be checked itself: a gate is code, and a gate that wrongly fails correct work looks like a model failure.

## Checking a second agent of your own

1. Pick one second agent, one at a time.
2. Name which of the four reasons it serves. If none, Remove it.
3. Run 10 real tasks twice with it and twice without. The second run matters: a break can show in one run of two.
4. List the tasks whose result changed; an average hides them.
5. Keep it if the changed tasks moved in its favour, Remove it if nothing changed, Test it first (10 more tasks) if the results split.

A third claim needs three runs: the model alone, the model in the team at the same token budget, and the model it claims to replace run inside the same setup.
