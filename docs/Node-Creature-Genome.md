# Node creatures: genome and heredity

How agents inherit, vary and fade in the app: what a child config takes from its parents, what is measured from runs, and what the Antagonist is exempt from. The rule over all of it is in [The ecology is the swarm](Ecology-and-the-Swarm.md#the-binding-rule): nothing happens to a creature unless something happened in a run.

A child is always a disabled role until the keeper adopts it (Evolve › Decisions). No event here gives a role an authority, a wider tool ceiling or a provider permission its parents lacked. Unknown evidence is never read as zero: it leaves a value unreported or refuses the birth.

The breeds, their 2D bodies and the breed shop are still in the app and are due to be removed (see [Breeds](#breeds)).

## The body

The 3D world draws an agent from its role (`spatialAgentGenome`, `SpatialOrganismMorphology.kt`). Three seeds, for body, tendrils and tail, choose among the nine bodies in [Creature and world art](Creature-Art-Spec.md). Two roles configured alike look alike, whatever they are called. The seed is visual only: it is not a measure of kinship and not an identifier.

- **Heredity.** A child's anatomy is saved with the role when it is born. The first parent gives the body, the second the tendrils, a third the tail; with two parents a draw keyed to the child's ID chooses the tail's donor; a clone takes all three from its one parent. An older child's anatomy is worked out from its recorded parents while they are in the roster.
- **Generation.** A founder is generation 0. A child is one above its highest parent.
- **Colour.** Pigment comes from what the role is declared to do: verifying and reviewing are cool blue (inhibitory), planning, implementing and test writing are warm (excitatory), messaging and research are teal (modulatory). A second function is an accent; an unknown one is neutral. It shows configuration, not success.

## The genome

`OperationalGenome.kt`. Five traits are observed from what a role actually did in the retained settled runs. A trait with no evidence is null. Replaying a run changes nothing.

| Locus | Trait | Observed from | Bands |
|---|---|---|---|
| Core | Model tier | Cost per token, over the sessions that were fully priced | Dark, Dusk, Bright: thirds of the roster, cheapest first |
| Spectrum | Tolerance | Distinct source and model pairs a task of the role completed on | Narrow (1), Moderate (2), Wide (3 or more) |
| Pattern | Resilience | Share of tasks that needed a retry and still completed | Fragile (under a third), Steady, Tough (two thirds or more) |
| Skin | Signal efficiency | Output tokens per second the source delivered | Slow, Even, Fast: thirds of the roster |
| Arbor | Synaptic capacity | The effective token allowance: unlimited 4; finite allowances in thirds across the roster (2, 3, 4); one finite allowance alone holds 3 | 2, 3, 4 |

Thirds rank against the roster, so no absolute threshold is invented; fewer than two distinct values rank nothing. The bands, and capacity from the allowance, are provisional.

**Capacity is a cost, never a refusal.** A creature's synapses are its distinct partner tasks, upstream and downstream. Each beyond its capacity costs 2 integrity (`creatureNeeds`). The card does not show the traits; the queen, the Nanny and the Antagonist read them (below).

## Wiring

Every dependency in a workflow is a synapse: one creature's task reads another's output. In the retired 2D rigs, the parts named `tendril…` are the limbs creatures join by.

## Kinship

`configurationKinship` (`CreatureNeeds.kt`) compares two roles as they were in the run: same provider 20, same reported model 30, identical instructions 30, identical declared contract (capabilities, authorities, tool ceiling, surfaces) 20. **95 or more is a near-clone.** Role names, IDs and breeds do not count. Without a provider and a reported model for both, kinship is unknown. The weights are provisional. What counts as a reported model is in [the ecology page](Ecology-and-the-Swarm.md#reported-model-kinship-evidence).

## Echo: feedback from the self

Echo (0 to 100) is how much of what a creature hears is itself. It builds from a creature's own output and a near-clone's, and falls only through challenge from something different: comfort does not lower it, being contradicted does. The rate for each delivered artifact is in [Cumulative delivery-based Echo](Ecology-and-the-Swarm.md#cumulative-delivery-based-echo).

| Echo | State | Effect |
|---|---|---|
| under 30 | Grounded | none |
| 30 to 60 | Self-absorbed | the mutation rate of its offspring rises, up to 4 times at 60 |
| 60 to 85 | Fevered | returned criticism no longer lowers its Echo; only reading very different work does |
| 85 and up | Insane (septic) | its output is quarantined, and reading it is contagious |

`EchoEffects.kt` adds what is not a plain read, each from the run's own records:

- **Memory it wrote itself: +0.6.** A task whose successful request carried a memory node written by its own role alone. One step per task, however many such nodes. A node by another role, or by an unknown author, is not scored: authors' provider and model are not recorded, so a near-clone cannot be told from a stranger.
- **Criticism that came back: −15 × (0.9 − kinship).** A review that said Revise or Reject, only if the producer's current session received the reviewer's artifact. A near-clone reviewer changes nothing.
- **Septic contagion: +3 Echo,** on top of the read, to a reader of a producer at 85 or more, and 2 integrity.

The remedy is offspring and strangers, not rest: a role's configuration does not change by itself after birth, so a line of clones escapes only through children different enough to count as another voice, or through work from another model, provider or lineage.

## Birth

`Hatchery.kt`. A run that completes hatches one child (`hatch-<run id>`) from the agents that did its work. Programmatic steps are never parents. Contributors are read from the run's own role snapshot.

- **One contributor** gives a clone, "<name> · clone", with whatever mutation the draws below give it.
- **Several** give the most closely related viable pair (below), "<a> × <b>". Their instructions are joined, their capabilities and surfaces united, and their tool ceilings intersected.
- **Each other contributor** may add one functional locus, drawn from the run and the contributor so a retry hatches the same child: instructions, required capabilities, surfaces or preferred source. A contributor whose completed work needs an authority the child lacks is passed over, and only one that changed the child is recorded as a parent. A child has at most 8 parents. If the child with its extra parents cannot do its parents' work, the birth is retried as the pair alone.
- **A run that fails** hatches nothing.

### Kinship-based functional fertility and Echo inheritance

**Ruled 2026-12-30, not built:** the rule below, and the code that follows it, are backwards. Parents with *more* than a 60% genetic match have offspring with potentially, and increasingly likely, detrimental mutations; unlike parents are not refused. See [`Procedural-Ecosystem.md`](Procedural-Ecosystem.md), "Inbreeding".

A pair is viable at a kinship of 75 or more. From 60 to 74 it needs a bridge (a third contributor with 75 or more to both) or at least four comparable contributors. Below 60 it needs at least three comparable contributors from three genera. A genus is the one in the catalog for the breed the role wears at the time of the hatch, never one inferred from a name or a colour.

Every completed session of a parent must name the same provider and model, or that parent cannot be compared. Two finite tool ceilings with nothing in common, or one surface alias bound two ways, make no child: an empty ceiling means unrestricted, so an empty intersection would widen authority.

A clone inherits its parent's Echo. Near-clone parents pass on the sum of theirs, capped at 100. Any other pair passes on a quarter of the mean of all the completed contributors. A missing balance or kinship leaves the child's Echo unreported. The balances are those at the birth run's settlement, and reopening a run cannot apply them twice.

### Functional instruction-locus mutation

One draw, keyed to the run ID, can add one bounded work-method preference to the child's instructions (compare explanations against evidence, test a material assumption first, favour reversible choices). The chance is 2%, rising from Echo 30 to 8% at Echo 60 and capped there, by the highest known Echo among the parents. It changes how the child works, never what it may do. Whether a mutation helps is not measured.

### Tool and model-source mutation

Two more independent draws, at the same rate:

- **Tool.** Remove one member of a tool ceiling that has at least two. Never the last one, since an empty ceiling is unrestricted.
- **Source.** A clone can be pinned to another provider its parent completed work on, with a different model that the provider still offers. There is no model override within one provider.

### Birth-time functional compatibility and budget inheritance

A clone inherits its parent's effective token cap. A pair's child gets the midpoint of the two caps, rounded down; one finite cap is inherited as it is; two unlimited parents give no cap. The keeper's own figure for a role always wins, and clearing it restores the inherited one.

Before a child is saved, `hatchCanExecute` checks it against its parents' completed tasks: required authority, capabilities, provider constraints, repository and tool filtering, with a connected ordinary Source for each. Nothing is dispatched and no quota is reserved. It is a preflight, not proof of any future task, and it fails closed.

## The reviewer pollinates

`ReviewerPollen.kt`. A reviewer (never the Antagonist) carries the genes of the work it reviews. Its nth attributable review in a workflow is born to the reviewer and every distinct producer it has reviewed so far, across that workflow's settled runs: at most eight parents, the reviewer and the seven most recent producers.

- **A visit** is a single-source review with a stated verdict, whatever the verdict, whose session received the producer's artifact.
- **One child in five is a reviewer.** In each block of five, a stable hash picks the one that follows the reviewer (name, authorities, keeper instructions); the other four follow a producer. The other parents add instructions, capabilities and surfaces, and tool ceilings intersect.
- **The child** is named "<lead> · pollen n", is born disabled, takes the median of its parents' caps and never gains an authority its lead lacks. Its Echo inheritance is unreported.
- **Provisional:** the block of five, the cap of eight, and one child per review. If the roster fills with children nobody adopts, the first lever is one child per run. Fertility, mutation and the birth-time provider check do not apply to these children.

## Survival

`Trophic.kt`. A creature is fed when its output is used. A role's trophic reserve (0 to 100) is fed from 50, hungry from 20, starving above 0 and starved at 0; the rates are in [Trophic support](Ecology-and-the-Swarm.md#trophic-support-delivery-consumption-acceptance). A hatched role at 0 can be retired after a run settles: disabled, never deleted. That is off, behind the durable key `trophic.prune`, which has no control.

## Competition

Trophic factor is limited. A consumer releases one read's worth (4), or one approval's (8) if it is a reviewer, however many producers fed it. It is shared among the producers whose output it accepted, rounded down to a whole hundredth. Redundant producers thin each other out, and a sole producer is paid in full.

## Breeds

Old design, due to be removed. Until then:

- The keeper picks one starter breed, which every agent without another creature wears. Every other creature is owned one at a time (`Stable`, `Breeds.kt`). A breed is cosmetic and changes nothing a role may do. Its 2D body is drawn in the Evolve picker and on the card's Role tab, not in the world.
- Cleared runs count toward the stable's next generation, which needs Fibonacci(*n*) of them, swung earlier or later by the parents' mutation score. The hatch takes body, tendrils and tail from up to three parents, chosen by fit and by how seldom the pair has been bred (`BreedParents.kt`). One lottery draw a hatch: 1 in 1000, 1 in 100, 1 in 20. Programmatic work counts as a cleared run and is never a parent.
- Evolve says what hatched until it is marked **Seen**. Mutation, pairing, pace and odds are never shown.
- Android can buy a breed through Google Play (`PlayBreedPurchases`), and a purchase is claimed at launch. The Store section sells none.

The stable's count is separate from a role's hereditary generation.

## What the queen, the Nanny and the Antagonist can read

`RoleReport.kt`. A role's report says what it is made of and the numbers it has earned from settled runs: Echo, trophic reserve and its state, and the traits above. A number nobody reported is left out, never shown as zero. The queen reads it in her planner packet and in the plan reviewer's role list. The Nanny and the Antagonist get one block for every creature in the hive when their request is made. Nothing explains a number to them or acts on it.

## The Antagonist

A required agent, alongside the queen, and the hive's cure for feedback loops. It is always in the active roster, even when a saved roster leaves it out or marks it disabled; the keeper's edits to its instructions stand. It is known by its role ID as well as its name, so renaming it changes nothing here.

**What it does not do.** It does not mutate, give birth, starve or die. It is never a parent or a pollinator, is never retired, and builds no Echo.

**What it does.** It looks for all weak spots, so it sees every creature in the hive and the numbers it has earned. A criticism it returns lowers a producer's Echo by the same rule as any reviewer's.

**Unasked reviews.** While a run is live and new work has ended since its last look (three times at most), and once more when the run ends, it makes a review nobody asked for. It reads the run and every role's session as scrubbed, read-only text, thinking included, which is sent to its configured model. The run keeps its findings and the role it asked to act for, if any (`WorkflowRun.antagonistReviews`). There is no grade: it begins from the principle that no role is capable until its work shows it.

**The case.** It argues incompetence: that an agent cannot be trusted with its job and that the Antagonist could do it better. The run records the case (`WorkflowRun.antagonistAttack`): Auditing while it writes, Assessing while the queen hears both sides. If the queen or the keeper is not persuaded, the record is cleared.

**The plea.** It is put to the queen as a conversation ([Collective cognition](architecture/COLLECTIVE_COGNITION.md)). Nobody scores it. Only the queen's own report of being persuaded grants the takeover. At most three pleas a run; one that persuades nobody spends nothing.

**Who decides.** The queen grants it herself only when she was persuaded and says it is hers to decide. If she says it is the keeper's, or her answer cannot be read, it becomes an approval gate the keeper alone can answer, on a card with **Let it take over** and **No**. That gate is never delegated and is found again after a restart.

**The takeover.** One per run; a rerun starts without it. Only work that has not begun passes, and it passes to the Antagonist itself: the task run carries the Antagonist's ID, with the role's authorities, capabilities, surfaces, tool ceiling and provider and no more. Its budget is its own plus what the role had left when the takeover was granted. Work already begun never moves, so nothing runs twice, and a retry of work the Antagonist began stays with it. What it then does, earns or breaks is its own, never the role's.

How each stage is drawn is in [Light in the spatial hive](Ecology-and-the-Swarm.md#light-in-the-spatial-hive).

## Not built

Damage and repair of tissue after a takeover; the effects of a trait beyond capacity; tolerance as a cost; displacing the weakest synapse; a stain that lingers until memory consolidates; recovery by consolidation; Echo from memory other roles wrote; the reviewer's own body and the carrying of pollen; reuse of the Antagonist's prompt by another role.
