# The ecology is the swarm

Every creature is an agent and every rule is something agents really do, so keeping the hive healthy is the same act as running a good swarm. This page holds the binding rule, what each life event is read from, and how the measures are worked out. What a creature inherits is in [Genome and heredity](Node-Creature-Genome.md); what its parts stand for is in [What a node creature is](Node-Creatures.md).

## The binding rule

**Nothing happens in the creatures' world unless something happened in the swarm, and nothing happens in the swarm without the creatures showing it.** The life layer is not a simulation beside the work. It is the work's telemetry given a body. No dice: no random strokes, no random hatch rolls, no drift for its own sake. Ambient animation (breathing, idle sway) is allowed only because it changes nothing and means nothing; every change of state, position, health, wiring, birth or death has a recorded cause in a run. A shared creature's walk between its tasks is an animation between two recorded states, played only when the run records the move.

The rule also governs [Collective cognition](architecture/COLLECTIVE_COGNITION.md), whose communication, attention and recruitment events can happen outside a run. Do not draw one until its event source exists. A cognitive link is not a workflow dependency.

## The ledger

What a life event is read from today:

| Life event | Read from |
|---|---|
| Synapse | A dependency between two tasks |
| Pulse along a synapse | An artifact recorded as delivered to the consumer's session |
| Beat | The task's own reported progress |
| Kinship | Provider, reported model, instructions and declared contract of two roles |
| Echo | Deliveries, memory reads and returned reviews, by who produced them |
| Integrity | Attempts, failure, septic inputs and synapses over capacity in this run |
| Resonance | Whether consumers accepted the output |
| Budget left | Tokens spent against the role's cap |
| Held output | `TaskDefinition.holdOutput` |
| Egg, and its growth | An unreleased task, and the status of the tasks that feed it |
| Withered egg | A feeder failed, or the run ended first |
| Hatching of a config | A completed run ([Birth](Node-Creature-Genome.md#birth)) |
| Mutation | The variation written into the child's configuration |
| Roaming | The run moving on to the next task of the same role |
| The Antagonist's attack and takeover | The run's record of its case and its grant |
| Spores and the clerks | Memory nodes made from a finished task's episodes |
| Capillary: a vein through the creatures a Source feeds | The provider each task was assigned to |
| Blood moving along a vein | One of that provider's tasks is being worked on |
| A dim, still vein | The run has finished, or all of that provider's tasks have |
| Violet light from one creature to another | A delivered note, for twelve seconds after it |
| Violet glow on the receiver | The note asked for a skill and the app chose this creature for it |
| Red glow on the queen and two creatures | A dispute between them is being settled |

A note between creatures is not a dependency, so nothing is delivered along it: the light shows the moment it was sent, and a thin strand of its own stays between the two for the run. A refused or unconfirmed note is not drawn. A dormant specialist that answers has no body, so its answer is only in the creature's card and in the notes between agents.

These are read by `TissueLife.kt`, and drawn as [marks and strands](#light-in-the-spatial-hive):

| Life event | Read from |
|---|---|
| Stroke: a creature cut off from its provider | A provider failure recorded on the task: it waits before asking again, or it was moved to another provider and has not finished |
| Crowding | A task ready to start while the hive's limit on tasks at once is full |
| Excitotoxicity | Two or more failed attempts on a task still being tried. A failover or a spend hold is not a failed attempt |
| Runaway excitation | Four or more agents' work reached one task, and none of them is a reviewer |
| Synapse strengthening and pruning | The hive's settled earlier runs: in how many the output crossed a dependency, and in how many it was passed over. A run with no delivery report adds nothing |
| Necrosis, and its clearing | A failed task; and a completed task whose condition was that failure |
| Low glucose | A role with 20 percent or less of its token budget left; for the whole hive, a run stopped by a spend cap |
| Wake and sleep of the whole hive | The memory layer's [sleep state](architecture/SLEEP.md): anything but awake is asleep |
| Fever | Every provider's time is recorded with its usage; where the provider gives none, the app times the work itself, without the wait for a person. A provider is feverish when its last two requests in this run each took three times its usual or more (the median of the settled earlier runs, with at least five on record), or when two tasks of this run had to leave it. It is drawn on the unfinished tasks still using it |
| Crowding of input | How many things of each kind were left out of a request, or cut, to fit: earlier work, files, notes, memories, passages found. Never the content. Memories and passages are ranked offers that always exceed their room, so they are counted on the card and are not this event |
| Consultation | A peer note recorded as sent or acknowledged in this run, with the sender's task. The receiver is the task that heard it |

No record is unknown, not healthy: a provider with too few times on record is never called slow, and a session that reports nothing left out may not have been able to say. None of this is told to an agent, and it changes no routing, spending or approval.

The veins' look is in [the art spec](Creature-Art-Spec.md#the-veins-capillaries). Only the veins of Sources and their pulses say anything: the faint vessels behind them are scenery.

Of the keeper's own acts, the world has approving, rejecting and talking, the spend caps (Evolve › Sources), connecting a Source, and holding and releasing a creature's output (its card, while the swarm runs). Detaching a creature from a running swarm has no control.

## The central truth: Echo is real

Echo is one voice heard more than once: a model reviewing its own output, agents with the same model and the same prompt checking each other, a pipeline whose every step is one model's voice repeated. Errors aren't caught; they're **agreed with**.

Echo lowers confidence in a result. It says nothing against the work itself, which may well be right (the owner, 2026-12-30), so no output is held, discounted or refused for it. A completed swarm's result carries a confidence beside its scores ([the blueprint](Procedural-Ecosystem.md), "Confidence is a second score"): 100 less the mean Echo, after the swarm, of whoever did each agent step. It is shown in Past hives, recorded in the score ledger, and sent to no agent.

| Ecology | Swarm |
|---|---|
| Feedback from the self | An agent consuming its own output, or output from agents with the same model, provider and prompt |
| Near-clones (95 kinship or more) | Agents whose configuration is nearly identical |
| Challenge from the different | Review and input from a different model, provider, prompt lineage or tool set |
| Fevered: ignores challenge | It dismisses review findings |
| Insane, septic | Its output has gone unchallenged, and things are built on it |

Echo is computed from recorded provenance, not invented. When a creature goes septic the app is saying something true: this output has not been challenged by anyone different.

## Every illness is a real failure

What to look for in a swarm, whether or not the world draws it:

| Ecology | Swarm |
|---|---|
| Seizure | A retry storm: many agents retrying at once |
| Excitotoxic cascade | A runaway loop: agents triggering agents with nothing to stop them |
| E/I balance (about one cell in five inhibitory) | About one reviewer for every four producers. Too few and errors run free; too many and nothing ships. |
| Ischaemic core | A workflow too large for its providers: the agents in the middle wait |
| Necrotic inflammation | A failed task left in place, breaking everything that depends on it |
| Tumour | A planner spawning tasks without end |
| Parasitism | An agent that spends budget and produces nothing anyone uses |
| Atrophy | Dependencies that never fire |
| Echo chamber, sepsis | One voice repeated, and unchallenged hallucination |
| Degeneration | A provider or model fault shared by every agent built on it; mixed swarms survive it, monocultures don't |

So the keeper's work is diversity and challenge: several models, providers and instruction lineages; every important output checked by something different before anything is built on it; enough reviewers and not too many; workflows sized to their providers. The cheapest diversity is to listen to the person, the next cheapest is to let the world check the work (a test, a build, a linter), and the strongest is a second model.

## Held output

No output is held for its creature's Echo (the owner, 2026-12-30). A hold is yours: `TaskDefinition.holdOutput`, which the queen never lifts. **Hold its output** and **Release its output** on the creature's card set and clear it for the live run (`ApplicationRuntime.setOutputHold`); the saved hive is not changed. Steps that start while it is held run without it; one that has started keeps what it was given. That it is yours alone to lift is an assumption, not an owner ruling.

A step that must hand back a review or a verification prefers a provider other than the ones that made the work (`workflow/CheckerIndependence.kt`). Nothing picks a reviewer by kinship.

The rules of life never override the person's explicit choices; they show the consequences.

## Evidence

`creatureNeeds` (`CreatureNeeds.kt`) is the record the card's Capabilities read: Integrity, Echo, Resonance and Budget left. Its other fields (output delivered, near-clone, review counts, memory nodes carried, traits, synapses) are computed and not shown on the card. **Integrity** is 100, less 15 for each attempt after the first, 40 for a failure, 2 for each septic input and 2 for each synapse over capacity.

None of these readings changes routing, approval, spend or execution, with one exception: dormancy by Resonance where its switch is on.

### Reported-model kinship evidence

A batch of usage reports counts only when every report in it names the same nonblank model. Both tasks need such reports, matching the exact workflow, task, assigned provider and provider session. Mixed models, replayed habits, missing reports and stale attempts are not comparable. It is what the provider said, not an independent attestation. The weights are under [Kinship](Node-Creature-Genome.md#kinship).

### Artifact delivery evidence

A successful text generation that reports usage records the IDs of the nonblank upstream artifacts rendered into its request, without content. The run matches them to the exact workflow, task, provider and current session. A cancelled or failed generation reports no delivery; unsupported providers, replayed work and reads that are not instrumented stay unknown; artifacts that are only an address, or blank, are not credited. Delivery proves the text was in the request, not that the model relied on it.

### Attributable review outcomes

A review is attributed only when the reviewing agent has one declared upstream producer, its current session received that producer's artifacts and no unidentified ones, and it completed or was failed by a blocking verdict. The verdict (approve, revise, reject) must be explicit. Multi-source, conflicting, missing and stale reviews stay unknown. A Hall Monitor verdict also needs the exact report ID. A count says what the reviewer stated, not that the work was good.

### Memory-read provenance

`MemoryProvenance.kt`. The memory layer says which stored nodes each prompt block carries, the gateway keeps the ones in blocks the packer selected, and when the provider reports a successful generation they go into the journal as addresses, never content. This needs a provider that writes every context block whole (`rendersPromptContextWhole`): the hosted text provider does, the on-device one does not, and for any other the reading is not reported.

Not counted: the cue cloud, habits, recalls an agent asked for mid-session, partner hits shown inside a unit, and resumed sessions.

### Cumulative delivery-based Echo

The rates and thresholds in this document are the ones the rules start with; an agent queen may set others ([her values](architecture/REWARD_LEARNING.md#her-authority-as-built)).

An agent's Echo is rebuilt from its settled runs and their journals, so reopening a run never adds to it. **Every attempt counts** (the owner, 2027-01-01): a step tried again, by a retry or a redo, adds to what the earlier attempts did and takes nothing from it. The swarm keeps each replaced attempt (`WorkflowRun.earlierAttempts`, added by every save). Each delivered path from a producer to a consumer's session counts once:

| The consumer read | Echo |
|---|---|
| its own output | +0.6 |
| a near-clone's (95 or more) | +0.4 |
| something between | no change |
| a stranger's (kinship under 85) | −4 × (0.9 − kinship) |

Steps apply in order of report time within a run, and of settlement across runs, clamped to 0 to 100 after each. The run on screen starts from the runs settled before it was created. A missing snapshot or model leaves the value unknown. Memory, returned criticism and septic contagion are in [Echo](Node-Creature-Genome.md#echo-feedback-from-the-self); what a child inherits is in [fertility and Echo inheritance](Node-Creature-Genome.md#which-pair-and-echo-inheritance).

### Resonance: delivery, consumption, acceptance

`Resonance.kt`. Delivery is what Echo counts; it is not what gives Resonance. **Every attempt counts** (the owner, 2027-01-01): each attempt's output is judged, one output used by one step counts once however often that step was tried, and a verdict given is not taken back by a later attempt. A producer-to-consumer path in a settled run is judged by what the consumer did with it:

| Outcome | Evidence | Effect on the producer's role |
|---|---|---|
| Unknown | No delivery report for the consumer's session, or the consumer has not finished | none |
| Ignored | Consumer finished, its session reported its inputs, the artifact was not among them | barren evidence |
| Delivered | Reached the consumer, which then failed | none |
| Consumed | A reviewer completed with it but stated no attributable verdict | none |
| Accepted | A non-reviewer completed with it (+4), or a reviewer stated Approve (+8, instead of the +4) | gains Resonance |
| Rejected | A reviewer stated Revise or Reject | barren evidence |

A task with no planned dependents is exempt: its output goes to the keeper. A role is **barren** in a run only when every one of its downstream paths is known and none was accepted. Resonance starts at 50, gains the rates above (shared as in [Competition](Node-Creature-Genome.md#competition)), and loses 10 per barren run (provisional). A role with no downstream evidence is unreported. The queen's marks on an ended swarm also move it, one point to the unit ([reward learning](architecture/REWARD_LEARNING.md#ruled-2026-12-30-the-queen-reviews-every-ended-swarm)); a swarm either of you judged poor gives nobody any, and your poor verdict also costs a barren run.

**Dormancy** disables a role whose Resonance is 0 and never deletes it or any memory. Only a hatched, enabled agent role is eligible; one that a saved hive names is skipped, and nothing goes dormant while a run is live. It is off by default; the switch is Evolve › **Decisions** › **Silent roles**. A dormant role wakes when its Resonance, worked out again from the record, is above 0 (`evolution.wake`, `ApplicationRuntime.wakeDormantRoles`). A role that falls silent while its output is plainly used would show the rates are wrong.

## Light in the spatial hive

`SpatialSignals.kt` reads the signals and `SpatialLights.kt` draws them; the rules are Rust's (`aive_core::signals`, `lights`, `live`). Presentation time only shapes how a recorded event looks, it never makes one. At most 48 lights a frame, the strongest first.

| Light | Read from | Rule |
|---|---|---|
| A used memory's spore flips from **warm** to **blue** | Memory-read provenance | 0.15 s to flip, a 1 s hold, then an ease back; 2.5 s in all. Only the datum that was used flips, not its neighbours or its hyphae |
| **Pulses** travel from producer to consumer | A recorded artifact delivery | On the sender's beats for 4 s after the delivery; 1.2 s to travel |
| The creature **beats** at the same rate | Its task's reported progress | 0.5 Hz rising to 3 Hz; 0.5 with no progress report; none when not working |
| A **burst**, and its spores released | The task's completion, and the memory layer | Waits until all the task's episodes are out of the consolidation queue, beating at the top rate meanwhile. A task with no banked episode bursts at its finish with no spores. 1.8 s |

3 Hz is the cap because it is the most a flashing light should do. Reduced motion draws no beat and no pulse.

**Marks.** A held output is ringed in white; a creature whose work failed is barred by two crossed dull red rings; a fevered Echo wears a dashed warm ring; an insane Echo spreads a green glow to whatever is near it; a creature waiting on the keeper has a warm glow behind it. A strand that waits for failure, or for any outcome, is dashed (red, or yellow). Half a cold blue ring is a creature cut off from its provider; short spikes, one that keeps failing and firing again; two close yellow rings, one driven by four or more unreviewed producers; two grey bars above and below, one with no place to run; five pale arcs, a budget running out (on the queen, a spend cap that stopped the run); one thin grey ring, a failure its recovery step has dealt with; one uneven ring of dull ember, one whose provider is slow or failing (it is not the dashed ring of a fevered Echo, which is the creature's own); a tuft of grey threads below that stop short of the body, one whose request was cut to fit. The card says both in words. The queen of a sleeping hive lies in a low indigo ring. A strand is up to twice as thick when its hive's earlier runs crossed it, and half as thick when three or more all passed it over; nothing is removed. A thin violet strand joins an agent to the one it consulted, and no pulse travels along it. Echo's two quiet states draw nothing. None of it judges a creature's work, and the world draws no text.

**The clerks.** Memory's tardigrades (`MemoryFlights.kt`) are a pure function of the recorded bursts, the network and the clock. When a task bursts, up to 12 of its spores fly to their places in the web, 4 s each, and a clerk goes to the creature and back in 8 s. The rest walk the strands, 45 s from end to end: about one clerk for every ten spores, one to four, none where there is no network. They depict what the memory layer did and record nothing. Reduced motion keeps them still.

**The Antagonists' bodies**, one for each, are in the world only while the run records them at work. While it writes its audit it lies over a connecting tissue of the creature it attacks, and that tissue is inflamed. While the queen hears both sides it lies burrowed in the tissue, which is swollen and dark. Once a takeover is recorded it lies against the creature whose work it acts for. Searching and approaching are not drawn, because the runtime records neither; animation cannot authorize reassignment.
