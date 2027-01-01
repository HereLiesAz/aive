# Node creatures: genome and heredity

How agents inherit, vary and fade in the app: what a child config takes from its parents, what is measured from runs, and what the Antagonist is exempt from. The rule over all of it is in [The ecology is the swarm](Ecology-and-the-Swarm.md#the-binding-rule): nothing happens to a creature unless something happened in a run.

A child is always a disabled role until the keeper adopts it (Evolve › Decisions). Who descends from whom is shown there too, under **Family lines**. No event here gives a role an authority, a wider tool ceiling or a provider permission its parents lacked. Unknown evidence is never read as zero: it leaves a value unreported or refuses the birth.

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

Every dependency in a workflow is a synapse: one creature's task reads another's output.

## Kinship

`configurationKinship` (`CreatureNeeds.kt`) compares two roles as they were in the run: same provider 20, same reported model 30, identical instructions 30, identical declared contract (capabilities, authorities, tool ceiling, surfaces) 20. **95 or more is a near-clone.** Role names and IDs do not count. Without a provider and a reported model for both, kinship is unknown. The weights are provisional. What counts as a reported model is in [the ecology page](Ecology-and-the-Swarm.md#reported-model-kinship-evidence).

## Echo: feedback from the self

The numbers in this document for Echo, kinship, integrity and birth are the ones the rules start with; an agent queen may set others ([her values](architecture/REWARD_LEARNING.md#her-authority-as-built)).

Echo (0 to 100) is how much of what a creature hears is itself. It builds from a creature's own output and a near-clone's, and falls only through challenge from something different: comfort does not lower it, being contradicted does. It is a score where points are bad, and none is ever lost: trying a step again adds to it. The rate for each delivered artifact is in [Cumulative delivery-based Echo](Ecology-and-the-Swarm.md#cumulative-delivery-based-echo).

The higher a child's own Echo at birth, the likelier it is to mutate, up to Echo 60 ([mutation](#tool-and-model-source-mutation)). On top of that:

| Echo | State | Effect |
|---|---|---|
| under 30 | Grounded | none |
| 30 to 60 | Self-absorbed | nothing more |
| 60 to 85 | Fevered | returned criticism no longer lowers its Echo; only reading very different work does |
| 85 and up | Insane (septic) | reading its output is contagious; nothing is held |

`EchoEffects.kt` adds what is not a plain read, each from the run's own records:

- **Memory it wrote itself: +0.6.** A task whose successful request carried a memory node written by its own role alone. One step per task, however many such nodes. A node by another role, or by an unknown author, is not scored: authors' provider and model are not recorded, so a near-clone cannot be told from a stranger.
- **Criticism that came back: −15 × (0.9 − kinship).** A review that said Revise or Reject, only if the producer's current session received the reviewer's artifact. A near-clone reviewer changes nothing.
- **Septic contagion: +3 Echo,** on top of the read, to a reader of a producer at 85 or more, and 2 integrity.

The remedy is offspring and strangers, not rest: a role's configuration does not change by itself after birth, so a line of clones escapes only through children different enough to count as another voice, or through work from another model, provider or lineage.

## Birth

`Hatchery.kt`. A run that completes hatches one child (`hatch-<run id>`) from the agents that did its work. Programmatic steps are never parents. Contributors are read from the run's own role snapshot.

- **One contributor** gives a clone, "<name> · clone", with whatever mutation the draws below give it.
- **Several** give the pair that did the most work, "<a> × <b>". The child carries the first parent's instructions and keeper instructions: instructions are not genes, so nothing joins them. Their capabilities and surfaces are united, and their tool ceilings intersected. Where the ceilings have nothing in common the child takes the first parent's, because an empty ceiling means unrestricted. Where one surface alias is bound two ways, the first parent's binding stands.
- **Each other contributor** may add one functional locus, drawn from the run and the contributor so a retry hatches the same child: required capabilities, surfaces or preferred source. A contributor whose completed work needs an authority the child lacks is passed over, and only one that changed the child is recorded as a parent. A child has at most 8 parents.
- **A run that fails** hatches nothing.
- **Nothing refuses a birth** (the owner, 2026-12-30). A child that cannot do its parents' work is still born, and fails at it. No connected Source is asked first.

### Which pair, and Echo inheritance

**Unlike parents are never refused, and likeness does not choose the pair** (the owner, 2026-12-30). Contributors are taken in order of completed tasks, then ID, and the first two are the pair. Taking them by work done is not part of the ruling, which says only that being unlike is no reason to refuse.

**Inbreeding** (the owner, 2026-12-30): parents with *more* than a 60% genetic match have offspring with potentially, and increasingly likely, detrimental mutations. The generator applies an amount of mutation, and echo adds to it; that is how the inbred come to carry more. A pair above 60% gives its child 1.5 Echo for each point of match over 60 (`inbreedingEcho`), so 15 at 70% and 60 for identical parents, on top of what it inherits below. The rate is provisional. The match is the share of genes in common (`evolution.match`): of all the genes either parent has, the percentage both have. A creature's genes are the Source and the model its sessions reported, each authority it holds, each tool in its ceiling (or one gene for having no ceiling), and the memory banks it was born remembering: its ancestors' among the run's roles. A creature's own bank counts only against one born remembering it. Instructions, capabilities, surfaces and token caps are not genes. Where a Source or a model is unreported, the match is unknown and adds nothing. So a clone matches its parent in full, as do two configurations alike that were born of nothing. Which pairs are near-clones, and so sum their parents' Echo, is still configuration kinship. See [`Procedural-Ecosystem.md`](Procedural-Ecosystem.md), "Inbreeding".

Every completed session of a parent must name the same provider and model, or that parent cannot be compared. The pair still has its child, with its kinship unreported.

A clone inherits its parent's Echo. Near-clone parents pass on the sum of theirs, capped at 100. Any other pair passes on a quarter of the mean of all the completed contributors. Either kind of pair adds what its likeness gives, and the whole is capped at 100. A missing balance, kinship or match leaves the child's Echo unreported. The balances are those at the birth run's settlement, and reopening a run cannot apply them twice.

### Tool and model-source mutation

Two independent draws, keyed to the run ID. The chance of each is the generator's amount, the same 2% for every hive (`dish::MUTATION`, a default: no number was ruled), plus what the child's own Echo at birth adds: 1% for each 10 points, up to 6% at Echo 60 (`evolution.mutationChance`). Where a parent's Echo is unknown, only what the pair's match gives is counted. A mutation changes a gene, never the child's instructions and never what it is permitted to do. These are the only two, so a child with no tool ceiling to narrow and no second model to take cannot mutate, whatever is drawn. Whether one helps is not measured.

- **Tool.** Remove one member of a tool ceiling that has at least two. Never the last one, since an empty ceiling is unrestricted.
- **Source.** A clone can be pinned to another provider its parent completed work on, with a different model that the provider still offers. There is no model override within one provider.

### Budget inheritance

A clone inherits its parent's effective token cap. A pair's child gets the midpoint of the two caps, rounded down; one finite cap is inherited as it is; two unlimited parents give no cap. The keeper's own figure for a role always wins, and clearing it restores the inherited one.

## The reviewer pollinates

`ReviewerPollen.kt`. A reviewer (never the Antagonist) carries the genes of the work it reviews. Its nth attributable review in a workflow is born to the reviewer and every distinct producer it has reviewed so far, across that workflow's settled runs: at most eight parents, the reviewer and the seven most recent producers.

- **A visit** is a single-source review with a stated verdict, whatever the verdict, whose session received the producer's artifact.
- **One child in five is a reviewer.** In each block of five, a stable hash picks the one that follows the reviewer (name, authorities, instructions); the other four follow a producer. The other parents add capabilities and surfaces, and tool ceilings intersect, on the same terms as a birth.
- **The child** is named "<lead> · pollen n", is born disabled, takes the median of its parents' caps and never gains an authority its lead lacks. Its Echo inheritance is unreported.
- **Provisional:** the block of five, the cap of eight, and one child per review. If the roster fills with children nobody adopts, the first lever is one child per run. Fertility and mutation do not apply to these children.

## Survival

`Resonance.kt`. A creature gains Resonance when its output is used. A role's Resonance (0 to 100) is resonant from 50, faint from 20, fading above 0 and silent at 0; the rates are in [Resonance](Ecology-and-the-Swarm.md#resonance-delivery-consumption-acceptance). A hatched role at 0 can go dormant after a run settles: disabled, never deleted, its memory and lineage kept. That is off until the keeper turns it on in Evolve › **Decisions** › **Silent roles** (durable key `resonance.prune`). A dormant role wakes, whatever the switch says, when its Resonance, worked out again from the record, is above 0: what silenced it was taken back, such as a poor verdict you changed. Switching it on yourself ends the dormancy too, and a role you switched off is never woken.

## Competition

What a consumer gives is limited. It releases one read's worth (4), or one approval's (8) if it is a reviewer, however many producers fed it. It is shared among the producers whose output it accepted, rounded down to a whole hundredth. Redundant producers thin each other out, and a sole producer is paid in full. The lines of one place ([places](Procedural-Ecosystem.md#c-places-and-lines)) count as one producer: each is paid its share in full.

## What the queen, the Nanny and the Antagonist can read

`RoleReport.kt`. A role's report says what it is made of and the numbers it has earned from settled runs: Echo, Resonance and its state, and the traits above. A number nobody reported is left out, never shown as zero. The queen reads it in her planner packet and in the plan reviewer's role list. The Nanny and the Antagonist get one block for every creature in the hive when their request is made. Nothing explains a number to them or acts on it.

## The Antagonist

**How many.** A swarm has one Antagonist for every five creatures, or part of five, and at least one (ruled 2026-12-30). Unless you set other numbers, each puts its case for a takeover at most twice and holds at most one takeover; what is said back and forth within one hearing is part of that one case. No two take, or argue against, the same role. They share the one role (its instructions and its model) and look in turn, each told what the others already have. The rules are `aive_core::antagonist`.

**The three numbers are yours to set** (Swarm, Antagonist), and an agent queen is refused them. The defaults and bounds are in `aive_core::antagonist`:

| Number | Unless set | May be |
|---|---|---|
| Creatures to each Antagonist | 5 | 1 to 50 |
| Takeovers each | 1 | 1 to 3 |
| Attempts each (cases put) | 2 | 1 to 3 |

Three is the most because an Antagonist puts one case a look, and a swarm has at most three looks while it is live. A takeover takes a case, so it never holds more takeovers than it has attempts. An Antagonist brings its own token budget once, however many roles it takes. The numbers are kept on the device, are not in the setup file, and apply at a swarm's next cycle, swarms already under way included; a takeover already made stays. The Antagonist's instructions do not change with them: they still say one takeover and two attempts, and the numbers set are the ones held to.

A required agent, alongside the queen. It is always in the active roster, even when a saved roster leaves it out or marks it disabled; the keeper's edits to its instructions stand. It is known by its role ID as well as its name, so renaming it changes nothing here.

**What it does not do.** It does not mutate, give birth, fall silent or die. It is never a parent or a pollinator, is never retired, and builds no Echo.

**What it does.** It looks for all weak spots, so it sees every creature in the hive and the numbers it has earned. A criticism it returns lowers a producer's Echo by the same rule as any reviewer's.

**Unasked reviews.** While a run is live and new work has ended since its last look (three times at most), and once more when the run ends, each makes a review nobody asked for. It reads the run and every role's session as scrubbed, read-only text, thinking included, which is sent to its configured model. The run keeps its findings and the role it asked to act for, if any (`WorkflowRun.antagonistReviews`). There is no grade: it begins from the principle that no role is capable until its work shows it.

**The case.** It argues incompetence: that an agent cannot be trusted with its job and that the Antagonist could do it better. The run records the case (`WorkflowRun.antagonistAttacks`): Auditing while it writes, Assessing while the queen hears both sides. If the queen or the keeper is not persuaded, the record is cleared.

**The plea.** It is put to the queen as a conversation ([Collective cognition](architecture/COLLECTIVE_COGNITION.md)). Nobody scores it. Only the queen's own report of being persuaded grants the takeover. Each Antagonist puts at most two cases to her, or the number you set (`WorkflowRun.antagonistCases`); one that persuades nobody does not use a takeover.

**Who decides.** The queen grants it herself only when she was persuaded and says it is hers to decide. If she says it is the keeper's, or her answer cannot be read, it becomes an approval gate the keeper alone can answer, on a card with **Let it take over** and **No**. Each case she sends up is a card of its own, and an Antagonist puts no second case while its first is still being decided. That gate is never delegated and is found again after a restart.

**The takeover.** One for each Antagonist, or the number you set; a rerun starts without them. Only work that has not begun passes, and it passes to the Antagonist itself: the task run carries the Antagonist's ID, with the role's authorities, capabilities, surfaces, tool ceiling and provider and no more. A takeover brings the Antagonists their own budget (once for each Antagonist) plus what the role had left when it was granted, and they spend from one total. Work already begun never moves, so nothing runs twice, and a retry of work the Antagonist began stays with it. What it then does, earns or breaks is its own, never the role's.

How each stage is drawn is in [Light in the spatial hive](Ecology-and-the-Swarm.md#light-in-the-spatial-hive).
