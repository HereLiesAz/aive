# What a node creature is

A node creature is the visible body of one **task**, performed by an **agent** in a **role**. It looks like a neuron because a workflow is a nervous system: units that each integrate what they receive, decide, fire, and pass something on. Behaviour comes from both sides: what the agent is actually doing (the domain) and what a neuron would do in that situation (the anatomy). The anatomy is the grammar, the agent is the meaning. When the two disagree, the agent wins and the anatomy finds another way to say it.

The creatures are drawn in the 3D world (`SpatialHiveMesh.kt`), the only UI. Each body is generated from its genome (see [the genome page](Node-Creature-Genome.md) and [the art spec](Creature-Art-Spec.md)). This page says what each part of a creature stands for. Where a behaviour is described here but not drawn today, it says so.

Everything below is grounded in the domain model (`TaskDefinition`, `TaskRun`, `TaskRunStatus`, `RoleDefinition`, `TaskExecutor`, `ArtifactRef`) so each behaviour reports something real. No motion is decoration (Conveyance §9): if a creature moves, the movement says something about its agent.

## Anatomy is function

| Neuron | Creature | Agent / workflow |
|---|---|---|
| **Soma** (cell body) | the glossy round body | the agent: its role, its model, its working context |
| **Nucleus** | the dark core seen through the soma | the role's instructions (temperament); a forked role shows a second nucleus forming |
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
| **Reflex arc** | the neuron: no nucleus, dendrites in, an axon out | programmatic steps (`Script`, `TestRunner`, `Deployment`, `RepositoryOperation`, `NestedWorkflow`, `GitHubAction`, `ExternalService`): no agent mind, just stimulus to response, each its own node in the flow |
| **Sensory organ** | a tendril reaching out of the water | the user's own input (`HumanApproval`), worn by the creature it gates |
| **Glia (microglia)** | the adversarial roles | immune cells: they inspect, attack and prune damaged work. That's why adversaries go after other creatures and their eggs |
| **Pacemaker** | the Orchestrator | sets the rhythm; its pulse is the run's heartbeat |

## Life cycle: why each state looks the way it does

Each `TaskRunStatus` is a physiological state, so a person can read the run without labels and the labels only confirm (Conveyance: corpses must be distinguishable from the living).

| Status | What the agent is doing | What the creature does, and why |
|---|---|---|
| `Created` | nothing yet; unborn | Not yet hatched: an **egg** (`SpatialForm.Egg`), its body alone, no eyes, tails or tendrils. Only the next generation is drawn, so a creature whose feeders have not begun is not shown at all. A `Blocked` task waiting on its dependencies is the same egg; one held for a spent budget or cap was already born. |
| `Blocked` | waiting on an input or a resolvable condition | Dendrites reach toward the missing input; that branch's bead stays dark. Reaching **is** the escort to the gate: the dark branch points at what it's waiting for. |
| `Ready` | all inputs in, threshold reached | Every bead lit, body brightening: about to fire. |
| `Planning` | drafting its approach | Slow, deep pulses in the soma with no output yet; the nucleus works. |
| `AwaitingApproval` | plan done, needs a person | A warm glow stands behind it. The mailbox lists it, and its decision waits in the Asks stack or among its card's "Needs you" actions. |
| `Running` | working | Pulses run down the tail; the tail grows; the bulb swells. |
| `Verifying` | checking its own output | Pulses run backwards, bulb to soma. Adversaries arrive. |
| `Retrying` | trying again after a failure | Refractory dim, then a fresh spike; a scar shows the earlier attempt (`attempt`). |
| `Escalated` | stuck; needs a decision | The same warm glow; its card offers Retry and Stop. |
| `Completed` | done | Releases its pearl down the tethers, detaches its tail from any egg, and settles, calm and dimmer. The work goes on downstream. |
| `Failed` | ended badly | Sags, dims and trembles; its pearl never forms. Clearly a corpse, never mistaken for waiting. The tide can still bring it back. |
| `Cancelled` | stopped on purpose | Curls up and sinks to the sediment, intact: stopped, not broken. |

## Programmatic work: the neuron

Work done programmatically rather than by an agent wears one body: **the neuron**, a faceted soma, dendrites and a myelinated axon. In the world it is `SpatialForm.ProgrammaticNeuron`; its 2D painting and rig (`files/rigs/neuron.rig.json`, sliced from `docs/swarm-terrarium/characters/000_neuron/neuron.png` by `tools/puppet-rig/slice/rig_painting.py`) are the art library's, not drawn by the app. That covers:

- the deterministic executors: Python, JavaScript, Test Runner, Deployment, Repository Operation, Nested Workflow;
- remote steps: GitHub Actions and external services, each its own node rather than a passing visitor;
- roles that run a script or an action instead of an agent (`RoleExecutionSource` other than `Agent`);
- memory stages running without a model (the memory swarm).

The neuron only connects. It takes its place in the swarm, wired to what feeds it and what it feeds, so the swarm doubles as a standing flowchart of the workflow, every step visible. Its work counts toward a run like any other, but it has no genes: it is never a parent of a hatch, never sways a generation's mutation, and is never in the stable or the Store. A programmatic role has no creature to choose. (Adding a step by hand, once **Add creature** in Build, has no surface in the world today.)

## Birth, breeding, mutation, death

- **Birth.** A phase is born from the egg the previous phase gestated. When the Orchestrator plans new tasks during a run, they hatch from its bulb, which is why the Orchestrator's tail is the longest.
  - **An egg is gestated by whoever feeds it** (`CreatureBirth.kt`): a producer's downstream egg has one gestator, a producer and its reviewer give the egg of what they feed two, and every parallel feeder of one join gestates that join's egg together. It hatches exactly when the engine releases its task (`WorkflowRunFactory.refreshReadiness`), never before.
  - **It grows as they work**, from their statuses (Completed 1, Verifying 0.8, Running 0.5, Planning or Retrying 0.25, else 0; the mean over gestators), and the egg swells with it. (The pips under it, one per gestator, and the shell taking on each gestator's colour belonged to the removed 2D egg; the 3D egg is a membrane sphere that grows.)
  - **A failed gestator withers it** (grey, cracked: `SpatialForm.WitheredEgg`), as does a run that ends before it hatched. A branch not taken is skipped, never withered. A hive that has never run shows every creature. (The ring that spread where the shell was, on hatching, was removed with `BirthTransition`; a hatched creature now simply appears.)
- **Roaming.** One creature does a role's work, walking between its tasks, instead of a new creature for each (`CreatureRoam.kt`). A default, not a rule:
  - Tasks of one role that are **ordered** (one depends, directly or through others, on the other) share a creature, because the engine already runs them one after another. A task joins the first creature of its role whose every task is an ancestor of it; otherwise it starts a new one.
  - Tasks of one role that can run **at the same time** (parallel siblings, Mixture-of-Agents proposers, a deliberate second review) each keep their own creature. Programmatic work never shares.
  - The creature's body is drawn at the task it is working on, else the next one released, else the last it was born into. Its other tasks are drawn as small **places** it works (`SpatialForm.Site`). When the run moves it on while the hive is on screen, the body walks from the place it left (`rememberRides`, about a second); a hive opened part-way through, and reduced motion, show it where the run records it. Nothing is stored and nothing is random.
  - A hive that has not started keeps one creature per task. Selection and the engine are per task and unchanged.
- **Planning.** When a launch's plan will be reviewed (`orchestration/PlanReview.kt`), each stage is recorded as it happens (`PlanningStage`; nothing is guessed): the planner drafts, the reviewer reads and may send the plan back, then the keeper has the final say. The keeper's say is the plan card in the Asks stack (start, decline, resize). The design drew this as a small hive that exists only while the plan is made: the planner gestating the reviewer's egg, then planner and reviewer together gestating the first step's egg, which hatches when the keeper starts the run. `PlanningScene.kt` builds that scene and `SpatialWorld` draws it while the plan is made (it replaces the live hive until planning ends): the planner at work, the reviewer an egg that hatches when the plan is complete, the first step's egg behind them. Without a reviewer (no linked LLM, or no role that may review) there are no planning stages.
- **Breeding.** Merge in the Work panel starts a new run that continues from two or more finished runs (the keeper says what the merged hive should do). The mating of two hives' creatures at shared synapses is not drawn. Breeding of roles is the stable's: a cleared run hatches a disabled child (see the genome page).
- **Budding, forking.** Not built as verbs: a duplicate creature of the same role, or a fork of a role with a second nucleus forming, had their controls in the removed Build and role editor. The card's Role tab edits a role's standing instructions and preferred Source in place.
- **Death.** Run failure leaves the corpse in place, so you can see where it fell. Releasing a creature (removal) had its verb in the removed Build; it has none today.
- **Generations.** Each finished run stays in the Work panel's list of kept runs. Plasticity (paths used before are stronger) is the design; the world draws no such thickening today.

## What every creature offers (its Acts)

The creature is the Offer for everything about its task (Conveyance §4: one element carries the action through its life). Tapping a creature selects it and opens its card (a panel at the right of a wide window, a sheet above the rail elsewhere). The card is where its acts live; no separate buttons float elsewhere.

| Act | Consequence | Where it lives |
|---|---|---|
| Open / care | Read its state, focus, collaboration and measures | tap the creature; the card's Overview |
| Approve, Reject plan, Retry, Stop | Open or shut its valve; create a new attempt; end it | the card's "Needs you" actions (the plan and the queen's questions are in the Asks stack) |
| Run again from here | Start a new run that continues a finished one from this step, keeping the others' results | the card of a finished run |
| Set its standing instructions and preferred Source | Alter the role, for runs that start after | the card's Role tab |
| Train | Start a training swarm for its role | the Train place on the rail |
| Message the agent, connect and disconnect, bud, fork, release | | Not built in the world today (they lived in the removed Build and care panel) |

The card's Capabilities are real measures only (Integrity, Echo, Reserve, Budget left, each drawn only when the run measured it), then the role's Authority, Needs, Tools and Prefers lines. The Steps tab shows attempts, tokens and artifacts.

## The creatures that are not neurons

- **The Antagonist** is a dark, glossy, ribbed worm with a ring of pale fangs for a maw (`antagonist()` in `SpatialHiveMesh.kt`). It is a required agent that stays the Antagonist, does not breed, mutate or die, and can take over one incapable role per swarm (see the Genome page). Its body is not in the world until a run records its case or a takeover; the takeover waits for the keeper as a card in the Asks stack.
- **Tardigrades** are the memory's clerks: pale, four-segment water bears. They do not do the swarm's work. One is either collecting the spores a finished creature released or walking up and down the mycelium, the memory's upkeep.

## Consequence for the mockups

The creatures are generated in 3D from their genomes, in the family the keeper's references define ([Creature and world art](Creature-Art-Spec.md)); the painted characters and 2D rigs in `docs/swarm-terrarium/` are the art library and lineage source, not what the world draws. What a creature's parts do: dendrite beads light per input, tails grow with output, bulbs become eggs, pulses show work, and the status table above sets its posture. The world draws no text: a creature is named in its card and in the log, and the semantics always carry its name. The anatomy explains the behaviour; it doesn't replace the information.
