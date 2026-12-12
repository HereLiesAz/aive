# Swarm OS: The Aive as a living swarm

Status: design record, partly built and partly overtaken. This supersedes the earlier Bowl OS and Fish Bowl Builder drafts (deleted), keeping every decision they made (tethers, the tide, semantic zoom, gestation eggs, mean adversaries, accessibility) and dropping the water. The genre is the **fishbowl game**: The Sims and SimCity crossed with a virtual pet. You keep a world you can't fully control, read it from its creatures' needs, and change it through a few direct acts. Nothing about it is water, fish or glass.

The product that exists is one 3D world with a HUD over it (`Keepers-Room.md`, `Navigation-Map.md`). This page is the vision it grew from; the table says what became real.

| Part of this page | State |
|---|---|
| The field as the only view; creatures, synapses, the memory as tissue | Built: the 3D hive (`SpatialHive*.kt`) |
| Needs read from the run, nothing invented | Built, as the creature card's Capabilities: Integrity, Echo, Reserve and Budget left, each only when reported (`CreatureNeeds.kt`, `CreatureCard.kt`). "Output used" is not on the card |
| A creature that needs you rises to the surface | Built as the mailbox and the card's **Needs you** (Approve, Send the plan back, Retry, Stop), and Asks for the queen and the Antagonist |
| Mean adversaries; the Antagonist | Built in the hive's marks and the Antagonist's form |
| Breeding: cleared runs hatch configs | Hatching is built; hatched children are born disabled and nothing in the UI adopts them (planned, with Evolve) |
| Build mode: tethers, the tide, clusters, Duplicate, Add creature, Rehearse | Not in the world; the authoring functions remain (`WorkflowTerrariumAuthoring.kt`) |
| Semantic zoom and the tabs it replaces; combs and sediment for runs; the lineage view | Not built. Runs are the Work panel's list; the camera zooms and nothing else changes with distance |
| Care tools (Review, Raise budget, Consolidate, Move, Detach) and Hold output as controls | Not built as controls |
| The Store and Connections as drifters; capillaries for Settings | Not built as drifters; Settings is the last item of the rail, and the Azphalt store is its Store section |

The rules of that world are `Node-Creature-Genome.md`. The binding rule is `Ecology-and-the-Swarm.md`: nothing happens to a creature unless something happened in a run. Swarm OS is that world made into the app.

> **Direction update:** [Collective cognition](architecture/COLLECTIVE_COGNITION.md) defines the persistent collective beyond individual workflows. In the target UI, specialist identity survives runs, conversations are a primary interaction, and cognitive communication links are distinct from execution dependencies. The ecology binding rule still applies: only actual recorded activity changes meaningful state.

## First principles

1. **The view is the swarm.** One top-down field of neural tissue: every agent you keep is a creature in it, every dependency a synapse, every run an egg, every provider a capillary. There's no screen of the app that isn't a distance from this field.
2. **Touching a body never edits the work.** Bodies arrange; connections mean. Dragging a creature moves it (and, near another capillary, moves it to that provider: the one body gesture with a consequence, and the tide records it). Tethers, eggs and knots are the only things that change a workflow.
3. **Needs, not dashboards.** Like a Sim, each creature shows how it's doing in its body first and in four needs second: **Echo**, **Integrity**, **Budget**, **Output used**. Every number in the app is one of those, or a run's progress.
4. **The person keeps; the swarm works.** You never order a creature to act. You build the circumstances (workflows, wiring, budget, drifters) and the work happens inside them.

## Two modes, like a life sim

| | **Live** | **Build** |
|---|---|---|
| What runs | real runs, now | nothing; the field holds still |
| What touch does | inspect, care, answer | draw tethers, cut them, knot them, place eggs, add and release creatures |
| What the creatures do | the run's events, as life | rest, arranged as the draft workflow |
| Heroic act | **Launch** (an objective and a workflow) | **Save** (only when the draft is healthy) |

**Rehearse** sits between them: build-mode wiring, played as a run with no providers called. Creatures act out the order, gates and gestations so you can see the shape before it costs anything.

## Distances (semantic zoom)

The Aive is a hive. **The hive** is both a single workflow and all of them at once: zoomed in, one hive; all the way out, the whole hive. A run in flight is a **swarm**, fed by the creatures working on it; when it clears it **emerges** as a new agent, and a finished run is a **comb** you can open to replay. New agents from the Store are **drifters** (bees that join a hive not their own). Creatures folded together are a **cluster**.

There are no tabs. How close you are decides what you see.

| Distance | You see | Replaces |
|---|---|---|
| **The hive** (all the way out) | every workflow at once, live; the district of saved hives | Overview, Workflows library |
| **A hive** | one workflow: its creatures, synapses, the eggs in flight | the mind map, the Bowl tab, Runs |
| **A creature** | its needs panel slides over: job, species, kin, provider, what it's working on | task and role editing |
| **Inside a creature** | its mind: instructions, tools, provider settings, what it's thinking now | Swarm role editor, technical inspector |

Pinch moves between distances; double-tap dives one level, two-finger tap surfaces. Rim buttons do the same for anyone who can't pinch.

## Everything has a place in the tissue

- **One creature does a role's ordered tasks** (`Node-Creatures.md`, Roaming): it walks between their places as the run moves on; tasks that can run side by side keep a creature each. Setup shows it; Build and the Swarm view keep one creature per task.
- **Unborn creatures are eggs too** (`Node-Creatures.md`, Birth): only the next generation is drawn, each gestated by the creatures that feed it, hatching when the engine releases its task. **Runs are eggs.** A launched run grows one egg fed by the tail of every creature working on it, and it swells as tasks finish. It hatches a new agent when the run clears; it withers when the run fails. Finished runs leave a **comb** where the egg was: tap it to replay the run, ghosted, in place. *(Replaces Runs.)*
- **The inbox is a creature at the surface.** A creature that needs you (a gate, an approval, an escalation) rises toward the viewer and pulses. From any distance its hive shows the pulse. Tap to answer, in place. *(Replaces Inbox.)*
- **Artifacts are what a creature leaves along its synapses**: tap a synapse to see what crossed it. Contaminated work shows as the stain it already is. *(Replaces Artifacts.)*
- **The lineage is the family tree** of everyone who lived: kin, rarity, how hard each line is to breed. *(Replaces the Swarm roster.)*
- **The Store installs packages; Connections links services.** Azphalt role, workflow and model packages are reviewed and installed in the Azphalt Store. Independent remote A2A agents are providers, connected by Agent Card URL (no control for that in the world today). Once connected, a role can prefer one as its Source (the card's Role tab). These were originally combined at the hive's edge to show incoming drifters and Store offers together, but the second marketplace duplicated both the Store and Connections and obscured the distinction. The edge sheet was retired; it is not another route to install or recruit.
- **Memory is the tissue's tone.** Its clarity is how much the swarm remembers; its tint is whose voice fills it. Consolidation is sleep. *(Replaces Memory.)*
- **The machinery is the vasculature.** Providers are capillaries, budget is perfusion, compute is the heartbeat. Swipe up from a capillary to reach its settings. Each capillary carries its provider's name along its course, and a screen reader hears it with the creatures it feeds ("Claude, feeding Architect, Engineer"). *(Replaces Settings, Repositories, Compute.)*

## Care: the keeper's tools

Each tool is a real control (see the ledger). One sits in the creature's needs panel; the rest act on the field.

| Tool | Does | Where |
|---|---|---|
| **Review** | you look at its work; Echo falls | needs panel, Heroic act when Echo is high |
| **Raise budget** | perfusion for a while | capillary |
| **Consolidate** | memory consolidation now | the tissue, long-press |
| **Move** | another provider | drag the body |
| **Detach** | cut its dependencies | needs panel |
| **Hold output** | quarantine its artifacts | needs panel |

The 3D world is the only screen. The same acts sit on the creature itself: tap it and what it waits on appears beside it, and the Antagonist's takeover waits under the world for your answer.

## Building, carried over from Bowl OS

- **Tethers.** Draw from a creature's tail tip to another to make a dependency; slice across one to cut it; pinch two apart until it stretch-snaps; press and hold for its knot (always, on success, on failure) or a gate. Collisions only bump.
- **The tide.** Every build edit is undoable by dragging the tide back (or Undo/Redo on the rim). It covers edits, never run history.
- **Clusters.** Lasso creatures into a cluster; it folds into one creature from farther out, and is a nested workflow inside.
- **Duplicate** by pulling a second creature out of one: same config, its own task. That's a clone, and the needs panel says so.
- **Add creature**, beside Duplicate: a role from the swarm (switched-on roles only), or a step with no agent that wears the neuron (run tests, repository status, fetch repository). It joins unwired, nothing feeds it and nothing waits on it, and the add is on the tide like any other edit (`addTerrariumCreature`, `WorkflowTerrariumAuthoring.kt`). Steps that need setting up first (a script's source, an action's workflow, a deployment's environment) and repository changes are not offered: alone and unwired, a repository change would have no approval ahead of it (THREAT_MODEL.md, invariant 4). Releasing a creature is not built yet.
- **Gestation and adversaries,** as decided:
  - **Gestation.** A creature that holds work back (a gate, an approval, a dependency many tasks wait on, a blocked or slow task) swells as the work behind it accumulates, and when it clears it gives birth to the next phase: the downstream creatures emerge from it. The projection records a `birthParentId` per creature (`WorkflowTerrariumProjection.kt`).
  - **Eggs and tails.** The tail bulb is the egg. Every creature whose work contributes to a block has its tail connected to the same egg, so a shared bottleneck reads as one egg fed by several tails. A contributor that finishes detaches its tail; one that fails leaves its tail limp on the egg.
  - **Adversaries are mean.** Adversarial roles (Adversarial Reviewer, Antagonist, Crash Test Dummy, Code Reviewer, Hall Monitor, and any role the classifier files as adversarial) go after the creature they review, and the egg it gestates, for as long as the check lasts. A failed check wounds the target and damages the egg; a passed check makes the attacker back off.
  - **Roles fork and duplicates are allowed.** Tuning a creature whose role other swarms use copies the role into a local one; several creatures of one species can share a swarm.

## Accessibility

Every gesture has a plain equivalent. Each needs panel has a **Connections** list (fed by, feeds, knot) with add, change and remove (outside Build, the creature's Work already lists fed by and feeds, read only, with reported artifact delivery to each fed creature (unknown when unreported)); the tide has Undo and Redo; every creature, synapse, egg and comb is a labelled semantics node; every distance is reachable from the rim.

## Build order

1. **The field.** The Overview mind map becomes the tissue: top-down, capillaries for providers, synapses for dependencies, eggs for runs in flight, driven only by run events (the ledger).
2. **Needs panel** (slide-over) with the four needs and the per-creature tools.
3. **Build mode:** tethers, the tide, Connections list. Collisions stop editing.
4. **Semantic zoom:** the whole hive, one hive, creature, mind. Tabs retire one by one.
5. **Inbox at the surface, combs for runs, lineage, the Store as drifters.**
6. **Breeding:** cleared runs hatch configs; the planner's clones; import; Echo and sepsis live.

Each step ships on its own.
