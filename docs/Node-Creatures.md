# What a node creature is

A node creature is the visible body of one **task**, performed by an **agent** in a **role**. It looks like a neuron because a workflow is a nervous system: units that each integrate what they receive, decide, fire, and pass something on. Behaviour comes from both sides: what the agent is actually doing (the domain) and what a neuron would do in that situation (the anatomy). The anatomy is the grammar, the agent is the meaning. When the two disagree, the agent wins and the anatomy finds another way to say it.

The creatures are drawn in the 3D world (`SpatialHiveMesh.kt`), the only UI: nine bodies for the agents, the queen's starburst, the memory clerks and the Antagonist, all neurological and fungal, in the family the keeper's references define ([Creature and world art](Creature-Art-Spec.md)). What a body inherits is in [Genome and heredity](Node-Creature-Genome.md). This page says what each part of a creature stands for.

No motion is decoration (Conveyance §9): if a creature moves in a way that means something, a run recorded it ([the binding rule](Ecology-and-the-Swarm.md#the-binding-rule)). The world draws no text: a creature is named in its card and in the chat, and the semantics always carry its name.

## Anatomy is function

What each part means. The meanings are the design's; what is drawn from a run today is under [What the world draws](#what-the-world-draws).

| Neuron | Creature | Agent / workflow |
|---|---|---|
| **Soma** (cell body) | the glossy round body | the agent: its role, its model, its working context |
| **Nucleus** | the dark core seen through the soma | the role's instructions (temperament) |
| **Dendrites** | branching tendrils, bead tips | inputs: one branch per dependency, plus branches for repository, files and memory it reads. A bead lights when that input has arrived |
| **Dendritic integration / threshold** | the body brightening as beads light | readiness: the task fires only when every required input has arrived and its condition holds (`dependsOn`, `TaskCondition`) |
| **Axon** | the tail | the output path. It grows while the agent produces; its length is how much work is in flight |
| **Axon terminal / bouton** | the tail bulb | the output being built. When a block forms, the bulb is the **egg** |
| **Synapse** | a tether between one creature's bulb and another's dendrite | a dependency. Excitatory synapse = runs on success; inhibitory = runs on failure (`TaskCondition`) |
| **Neurotransmitter / vesicle** | a pearl travelling down a tether | an artifact handed downstream (`ArtifactRef`) |
| **Action potential** | a pulse running soma → tail tip | one agent step: a model turn, a tool call, a commit |
| **Firing rate** | pulse frequency | how actively the agent is working right now |
| **Refractory period** | a dim pause after a pulse | rate limits, provider back-off, retry delay |
| **Myelin** | a sheen along a well-used tail | prompt reuse/cache (`PromptReusePolicy`): signals travel faster |
| **Synaptic plasticity** | tethers thicken with use across runs | memory: paths the swarm has used successfully before are stronger |
| **Metabolism** | body fullness, glow | budget: tokens and cost spent; a starving creature thins |
| **Reflex arc** | the programmatic neuron: no nucleus, dendrites in, an axon out | programmatic steps (`Script`, `TestRunner`, `Deployment`, `RepositoryOperation`, `NestedWorkflow`, `GitHubAction`, `ExternalService`): no agent mind, just stimulus to response, each its own node in the flow |
| **Glia (microglia)** | the reviewing roles | immune cells: they inspect work and challenge it |
| **Pacemaker** | the Orchestrator | sets the rhythm; its pulse is the run's heartbeat |

## What the world draws

| Status | What the agent is doing | What is drawn |
|---|---|---|
| `Created`, and `Blocked` on its dependencies | nothing yet; unborn | An **egg** (`SpatialForm.Egg`), once something that feeds it has begun; before that, nothing. A task held for a spent budget or cap was already born and keeps its body. |
| `Ready`, `Planning`, `Running`, `Verifying`, `Retrying` | about to work, or working | The creature. While it works it beats at 0.5 to 3 Hz with its reported progress, and what it delivers leaves as pulses along the strand. |
| `AwaitingApproval`, `Escalated` | needs a person | A warm glow stands behind it. The mailbox counts it, and its actions are on its card under **Alert** or in the cards above the rail. |
| `Completed` | done | One burst of light once its context is parsed into memory; its spores go to the network. The body stays. |
| `Failed` | ended badly | The body stays where it fell and stops beating. An agent's body has no mark of its own for failure; its card says so in words. |

Its Echo and a held output add marks ([Light in the spatial hive](Ecology-and-the-Swarm.md#light-in-the-spatial-hive)). Postures for each state (reaching toward a missing input, a tail that grows with output, sagging on failure, curling up when cancelled, a scar for an earlier attempt), beads that light as inputs arrive, and strands that thicken with use are designed and not drawn.

## Programmatic work: the neuron

Work done programmatically rather than by an agent wears one body, `SpatialForm.ProgrammaticNeuron`: a faceted soma, dendrites and a myelinated axon. That covers:

- the deterministic executors: Python, JavaScript, Test Runner, Deployment, Repository Operation, Nested Workflow;
- remote steps: GitHub Actions and external services, each its own node;
- roles that run a script or an action instead of an agent (`RoleExecutionSource` other than `Agent`);
- memory stages running without a model.

The neuron only connects. It is wired to what feeds it and what it feeds, so every step of the workflow is visible. Its work counts toward a run like any other, but it has no genes and is never a parent.

## Birth, breeding, mutation, death

- **Birth.** A phase is born from the egg the previous phase gestated.
  - **An egg is gestated by whoever feeds it** (`CreatureBirth.kt`): a producer's downstream egg has one gestator, a producer and its reviewer give the egg of what they feed two, and every parallel feeder of one join gestates that join's egg together. It hatches exactly when the engine releases its task (`WorkflowRunFactory.refreshReadiness`), never before.
  - **It grows as they work**, from their statuses (Completed 1; Verifying 0.8; Running 0.5; Planning, Retrying, waiting on approval or Escalated 0.25; else 0; the mean over gestators), and the egg, a membrane sphere, swells with it.
  - **A failed gestator withers it** (grey, cracked: `SpatialForm.WitheredEgg`), as does a run that ends before it hatched. A branch not taken is skipped, never withered. A hive that has never run shows every creature. A hatched creature simply appears.
- **Roaming.** One creature does a role's work, walking between its tasks, instead of a new creature for each (`CreatureRoam.kt`). A default, not a rule:
  - Tasks of one role that are **ordered** (one depends, directly or through others, on the other) share a creature, because the engine already runs them one after another. A task joins the first creature of its role whose every task is an ancestor of it; otherwise it starts a new one.
  - Tasks of one role that can run **at the same time** (parallel siblings, Mixture-of-Agents proposers, a deliberate second review) each keep their own creature. Programmatic work never shares.
  - The creature's body is drawn at the task it is working on, else the next one released, else the last it was born into. Its other tasks are drawn as small **places** it works (`SpatialForm.Site`). When the run moves it on while the hive is on screen, the body walks from the place it left (`rememberRides`, about a second); a hive opened part-way through, and reduced motion, show it where the run records it. Nothing is stored and nothing is random.
  - A hive that has not started keeps one creature per task. Selection and the engine are per task and unchanged.
- **Planning.** When a launch's plan will be reviewed (`orchestration/PlanReview.kt`), each stage is recorded as it happens (`PlanningStage`; nothing is guessed): the planner drafts, the reviewer reads and may send the plan back, then the keeper has the final say on the plan card. `PlanningScene.kt` builds a small hive that `SpatialWorld` draws while the plan is made, in place of the live one: the planner at work, the reviewer an egg that hatches when the plan is complete, the first step's egg behind them. Without a reviewer (no linked LLM, or no role that may review) there are no planning stages.
- **Breeding.** A cleared run hatches a disabled child role ([Birth](Node-Creature-Genome.md#birth)). Merge, in the Swarm window, starts a new run that continues from two or more finished ones; no mating is drawn.
- **Death.** A failed run leaves its creatures in place, so you can see where it fell.

## What every creature offers (its Acts)

The creature is the Offer for everything about its task (Conveyance §4: one element carries the action through its life). Tapping a creature selects it and opens its card (a panel at the right of a wide window, a sheet above the rail elsewhere). The card is where its acts live; no separate buttons float elsewhere.

| Act | Consequence | Where it lives |
|---|---|---|
| Open / care | Read its state, focus, collaboration and measures | tap the creature; the card's Overview |
| Approve, Reject, Try again, Stop it | Open or shut its valve; create a new attempt; end it | the card, under **Alert** (the plan and the queen's questions are cards above the rail) |
| Run again from here | Start a new run that continues a finished one from this step, keeping the others' results | the card of a finished run |
| Fork from here | Run the hive again from the moment before this step began, with other limits | the card of a step that has begun; it opens the timeline's fork form |
| Connect, Bud, Release | Make a copy of the hive in which this creature waits for another, has a twin, or is gone | the card's Overview, under Its place in the hive |
| Set its standing instructions, preferred Source, how its work is done, what it can read and write, and its budget | Alter the role, for runs that start after | the card's Role tab |
| Train | Start a training swarm for its role | the Train place on the rail |
| Assign work | Send words to the session of a step that is live | the card's Overview |

A running hive is never reshaped. Under **Its place in the hive** the card has Connect, Bud, Release and, for a step that is a hive, Open the hive inside: each opens the hive editor on a copy with that creature chosen ([Places](Keepers-Room.md#places)). The editor also plays a hive's order through without calling a provider (**Rehearse**, `Rehearsal.kt`). `WorkflowTerrariumAuthoring.kt` still holds functions no control calls: adding an unwired creature and holding a creature's output.

The card's Capabilities are real measures only (Integrity, Echo, Reserve, Budget left, each drawn only when the run measured it), then the role's Authority, Needs, Tools and Prefers lines. The Steps tab shows attempts, tokens and artifacts.

## The creatures that are not neurons

- **The Antagonist** is a dark, glossy, ribbed worm with a ring of pale fangs for a maw (`rust/crates/aive-core/src/mesh/antagonist.rs`). It is a required agent that stays the Antagonist, does not breed, mutate or die, and can take over one incapable role per swarm (see the Genome page). Its body is not in the world until a run records its case or a takeover; a takeover that is the keeper's to grant waits as a card above the rail.
- **Tardigrades** are the memory's clerks: plump, six-legged, hot pink and teal, with neon-yellow hair. They do not do the swarm's work. One is either collecting the spores a finished creature released or walking up and down the mycelium, the memory's upkeep.
