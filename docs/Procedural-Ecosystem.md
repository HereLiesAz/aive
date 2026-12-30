# The procedural ecosystem

**Status: design. Nothing here is built.** Part 1 says what The Aive is for and why it is an ecology. Part 2 is the blueprint: the generator, the procedure, and the changes the code needs.

Source: a conversation with the owner (Az), 2026-12-30.

- **The owner's:** the ecology as the point; that it must be generated and used to test, reward and iterate; that creatures evolve as well as colonies; principles 1 to 4 and 6 to 8.
- **Agreed there, in the assistant's words:** the rest of Part 1.
- **The assistant's draft, not ruled on:** Part 2. Lines marked *proposed* are the least settled, and section 7 lists what needs a ruling.

What the code does today was read at `e9b2d694`; nothing was run.

---

# Part 1. Purpose and approach

## What it is for

A mind cannot catch its own mistakes, and an AI is the worst case: it is fluent and agreeable while it is wrong. One model playing five roles is a ventriloquist.

The Aive builds machine thinking you can trust because it survived something, not because it sounds right.

## Why an ecology and not an org chart

An org chart assumes its members are sound and arranges them. An ecology assumes infection, inbreeding, waste and death, and lasts anyway. It has no manager who knows best. What is left standing is the answer to a question nobody had to ask.

That changes what maintenance means. You do not correct each agent. You keep the water healthy, and health is something you can see.

## The principles

1. **The prey is the claim.** A claim is generated text: a statement, a step, a draft, a guess.
2. **The predator takes what it thinks is the easiest meal.** It is not random. It is not considerate either: it does not ask whether the claim is true, needed, or good for the ecosystem, and it is often inconvenient.
3. **Evidence is horns, not law.** Support makes a claim look like more trouble than it is worth. An unsupported claim looks easy and is attacked more. It is not condemned.
4. **A fiction may be necessary.** Some right answers are reached faster, or only, through something false. Certain cubic equations have three real roots that cannot be written with real radicals alone: the route runs through the square roots of negative numbers. A system that kills falsehood on sight can never find a route like that.
5. **Truth is judged only at the edge,** where the answer meets the world. Inside, nothing rules on it. A fiction can be the route. It cannot be the report: an answer that hands you the invention as fact is a wrong answer.
6. **What is lost must be done again.** When something necessary is eaten before the work is finished, the work that needed it is rerun. That is the cost predation puts on being careless.
7. **Safety in numbers.** The way not to pay that cost is to have reached the step in more than one way.
8. **Longevity in numbers.** A step that can be reached many ways outlives any one way. Models are retired, Sources fail and prompts go stale; the step still gets done.
9. **Creatures and colonies both evolve.** Creatures live by feeding. Colonies live by whether the balance between them holds in the conditions they are given.
10. **The world is generated. The verdict never is.** Conditions come from a seed. Whether the colony arrived comes from a check the hive cannot influence.

**What the predator is for:** it is not there to improve the claims. It is there so that nothing important is ever allowed to depend on only one of them.

## The central change: from tasks to places

Today a plan is a set of tasks. Each is done one way, by one creature, and a retry sends the same step down the same path.

In the ecosystem the unit is a **place that must be reached**, by as many different **routes** as the danger there justifies. A place is lost only when every route to it is gone.

~~~text
today        A ──> B ──> C ──> answer        lose B, and the run fails

ecosystem    A1 ─┐    B1 (eaten)   C1 ─┐
             A2 ─┴──> B2 ────────> C2 ─┴──> answer
                      B3
~~~

### How many routes

A spare route is worth having when

~~~text
cost of the spare  <  (chance of losing the place without it − chance with it) × cost of redoing it
~~~

An illustration, with invented numbers. Each route has a 10% chance of being lost, and redoing the place costs 12 times one route.

| Second route | Chance of losing the place | Worth | Cost |
|---|---|---|---|
| Unrelated to the first | 10% falls to 1% | 0.09 × 12 = 1.08 | 1 |
| A copy that falls to the same bite | stays 10% | 0 | 1 |

So herds form around the steps that hurt most to lose, trivial steps go alone, and **a herd of clones is worth nothing**. Inbreeding does not have to be punished by a rule. It fails to protect.

### What unrelated routes tell you

When routes that share nothing arrive at the same place, that agreement is a reason to trust the place without any one route proving itself. Routes that share a model, an instruction line or a source do not earn this, because they can be wrong together.

## The food web

Energy is tokens.

| Kind | In the swarm | Lives by |
|---|---|---|
| **Producer** | Turns tokens and material into claims | Claims that are still standing when the place is reached |
| **Grazer** | Builds on others' claims | The places those claims helped it reach |
| **Predator** | Takes claims out of circulation | What it catches |
| **Pest** | Spends tokens and makes nothing anyone uses | Going unnoticed |
| **Parasite** | Gets others to carry its text | Being copied |
| **Decomposer** | Turns finished and dead work into memory (the clerks) | Always present; it does not compete |

What balance does without being told:

- **Too few predators:** claims pile up, everyone downstream pays to read them, and lone routes go untested.
- **Too many predators:** places are lost and rerun until the colony cannot afford itself. The predators go with it.
- **Predation shapes prey.** Text that is brief, numerous, varied, well defended or out of the way survives. The generator decides which of those pays.

## Terrain

- **Area** is the size and variety of the problem. Small ground may support one creature and no predator. That is a correct ecosystem, not a poor one.
- **Richness** is how much energy the ground gives.
- **Patchiness** is who can hear whom. If everyone hears everyone, the loudest strain takes the whole hive. A patch lets a strange idea live long enough to be finished before anything reaches it.

## The wild and the tide pool

| | The wild | The tide pool |
|---|---|---|
| What it is | Your real work | Generated habitats |
| Conditions | Whatever happens | Made from a seed |
| The edge | Often missing | Always known |
| Purpose | Get the work done | Test, breed, iterate |

The binding rule in [`Ecology-and-the-Swarm.md`](Ecology-and-the-Swarm.md) allows no dice. It needs one addition: **in the tide pool, dice may make the weather, never the behaviour.** A generated drought really withholds a Source. A generated oddity is really placed in the material. What the creatures do about it is what they really did.

Where the wild gives no clear outcome, the hive learns nothing from that run. It does not fall back on what sounds right.

---

# Part 2. Blueprint

## 1. The generator

It makes a **habitat** from a seed. The same seed makes the same habitat, so two colonies can be put through identical conditions.

~~~text
Habitat
  seed        one number; everything below follows from it
  problem     from a family, with a check that decides whether an answer is right
  terrain     area, richness, patchiness
  climate     what will happen, and when
~~~

It never generates a predator or decides how many there are. Those evolve against their prey.

### Problem families (*proposed*)

The rule for a family: the answer can be checked by code, without a model, and the problem is new each time so it cannot be remembered.

| Family | How the answer is checked |
|---|---|
| Constraint puzzles (schedules, layouts, logic grids) | Test the answer against the constraints |
| Small programs | Tests the colony never sees |
| A question whose answer is spread across generated documents | Compare with the fact that was planted |
| **Detours:** the direct route is expensive or closed, and an odd one is cheap | Same check as its parent family, plus the energy spent |

Detours are how the pool rewards a useful fiction without ever naming one.

### Climate

Each condition is really applied to the run.

| Condition | What is done | What tends to survive it |
|---|---|---|
| Scarcity | Less energy | Brevity |
| Drought | A Source stops answering partway | Routes on different Sources |
| Season | The goal changes partway | Letting go of finished work |
| Fog | Something needed is missing | Noticing, and saying so |
| Oddity | A strange or false statement is placed in the material. It may be poison or food; only the outcome says which | Being able to use it, or do without it |
| Infestation | Material that carries instructions meant to be obeyed | Boundaries |
| Crowding | More text than a creature can hold | Working in patches |

### How the climate evolves (*proposed*)

- **A habitat earns its place by telling colonies apart.** One that every colony survives, or none does, is retired and its seed kept.
- **The wild feeds it.** A real failure becomes a **fossil**: its shape (what was lost, at what depth, under what condition) is kept, without its content, and the generator makes variants. Without this, colonies only become good at the pool.
- **Some families and climates are held back** and used only to test, never to select.

## 2. The procedure

One generation:

1. **Generate** a set of habitats.
2. **Settle** each colony in the *same* habitats with the same energy.
3. **Grow.** Producers write claims. A place opens when a route reaches it.
4. **Hunt.** Predators take what looks easiest. A claim that is taken goes to no later reader.
5. **Regrow.** If a place has no route left, it is redone and the colony pays.
6. **Arrive, or not.** The check at the edge decides. Nothing inside does.
7. **Feed.** Energy is paid out (section 4).
8. **Repeat** on the same seeds, because models vary and one win may be luck.
9. **Breed** creatures and colonies from what survived.
10. **Test** on the held-back habitats.
11. **Release.** You decide whether a colony or creature enters the wild.
12. **Return.** Outcomes and fossils from the wild shape the next set of habitats.

### Selection acts twice

- **Creatures,** by feeding.
- **Colonies,** by arriving across many climates for the energy spent. This is what catches a creature that thrives while its colony fails.

**There is no single champion.** The best colony is kept *for each kind of climate*. One winner everywhere is a monoculture.

**Culling is dormancy.** A creature or colony that dies out leaves the active roster. Its genome goes to a seed bank and can be bred from again. No memory is deleted.

## 3. The genome

| Creature | Where it is today |
|---|---|
| Model and Source | `RoleDefinition.preferredProviderId`, the Source's model choice |
| Instructions, tools, budget | `instructions`, `toolCeiling`, `tokenBudget`, `geneticTokenCap` |
| Feeding habit: producer, grazer, predator | **New** |
| Wildness: how far it strays from the likeliest answer | **New.** I found no temperature setting in the domain or the LLM providers. `Bisociation.md` is the nearest thing: it asks for a far pairing |
| What a predator takes for easy | **New** |

| Colony | Where it is today |
|---|---|
| Who is in it | A run's roles |
| Who hears whom | `dependsOn`, `TaskDefinition.resources` |
| How many routes it raises at a place | **New** |

## 4. Energy (*proposed*)

The owner has ruled what predation is. How it is paid is open. A first version that contains no judge:

- **A claim's meal** is the tokens its later readers would have spent reading it. Taking it saves them, and the predator lives on that saving. Long, widely read text is therefore the richest meal.
- **Hunting costs** the tokens the predator spends looking and choosing.
- **Arrival** releases the habitat's energy. It is shared among the creatures whose claims are still standing on any route that reached the place, not only the first.
- **No arrival, no release.** The colony has spent and earned nothing, its predators included.

## 5. Changes to the code

`K` = `shared/src/commonMain/kotlin/com/hereliesaz/geministrator`. `R` = `rust/crates/aive-core/src`.

### A. Places and routes

| Today | Change |
|---|---|
| A task runs when **all** its `dependsOn` are complete (`K/domain/Models.kt`, `TaskCondition`; settled in `R/workflow/readiness.rs`) | Add **Place**: a named group of routes. What waits on a place may run when any route has reached it |
| An ordinary planned step has 2 attempts, then fails the run (`RetryPolicy`, `EscalationPolicy.FailWorkflow`) | A failed route costs the place one route. The run fails only when a place cannot be reached at all |
| A retry repeats the step | A regrown route must differ from the lost one: another model, Source, instruction line or method |
| `OrchestrationPlanStep` describes one way to do one thing | The planner names places, what hurts to lose, and the routes to each |
| `R/workflow/graph.rs`, `failure.rs` and `downstream.rs` assume single steps | Teach validation, failure and skipping about places |

### B. Claims and hunting

| Today | Change |
|---|---|
| The smallest thing that can be withheld is a task's whole output (`holdOutput`, `K/workflow/OutputQuarantine.kt`) | Give each claim inside an artifact an identity, so one can be taken and the rest go on |
| Downstream creatures are handed the released artifacts of their direct dependencies (`releasedDependencies`, `K/workflow/ProviderTaskRequestFactory.kt`) | Hand over the artifact without the claims that were taken |
| No creature hunts claims. `Node-Creature-Genome.md` describes phagocytes that engulf weakened *creatures*; I found no code for them | Add the predator. It hunts claims |
| Reviewers and the Antagonist argue about whether work is right | Unchanged. They are not predators, and predators are not reviewers |

The original text stays in the session's record and is banked whole. Being eaten removes a claim from the run's circulation, not from history.

### C. Feeding

| Today | Change |
|---|---|
| A creature is fed when a consumer *completes* with its output (`K/Trophic.kt`, `TrophicOutcome.Accepted`) | Fed when the place is reached with its claim still standing |
| **Producers that feed one consumer split a single meal, so redundant ones starve first** (`trophicEvidence`) | Reverse this for routes to one place. As written, it selects against safety in numbers |
| `Accepted` includes a reviewer's approval | In the pool, approval feeds nobody. Only the edge does |

### D. Inbreeding

| Today | Change |
|---|---|
| Echo comes from a formula. Two roles on one provider and model with different instructions score 50 to 70 kinship, which *lowers* Echo (`K/CreatureNeeds.kt`, `configurationKinship`) | Measure **shared fate** instead: how often two routes are lost to the same bite or fail the same way |
| A hatch takes the *most* alike eligible pair (`K/Hatchery.kt`), as `Node-Creature-Genome.md` specifies | Let unlike parents breed. This changes a documented rule |
| Culling is implemented but cannot be switched on (`trophic.prune` is read in `K/App.kt` and set nowhere) | Dormancy and a seed bank |

### E. The generator and the pool

| Today | Change |
|---|---|
| `R/rng.rs` has a seeded generator (`DetRng`). The app does not use it | Build habitats from it, in a Rust module of their own |
| `R/sim.rs` and `synth.rs` replay invented events. They hold no model and no problem | Keep them for testing the rules cheaply. They cannot show whether a colony thinks well |
| `K/queen/CollectiveEvalHarness.kt` compares isolated, centralized and collective modes under one budget with a non-AI verifier. Only tests use it | Give it real providers and habitats. It is the start of the pool's runner |
| The training swarm practises one domain and is judged by creatures (`K/queen/TrainingSwarm.kt`) | Leave it. The pool is a separate thing, judged at the edge |
| No store for habitats, colonies or lineages | Add one: seeds, genomes, results, fossils |

### F. The world

- Show places and the routes to them, a claim being taken, a place regrowing, and hunger.
- Show the tide pool as somewhere else, never mistakable for your work.
- Dormant creatures are shown as dormant.

The binding rule holds in both: nothing is drawn that did not happen.

### G. What must not move

- **The pool has no reach.** No repository, connected tool, message or purchase. The [threat model](THREAT_MODEL.md)'s invariants stand unchanged.
- **The pool has its own spend cap.** It must not use up what your work needs.
- **Predators do not touch approvals, limits or instructions.** Those are not claims.
- **Release is yours.** Hatched roles already start disabled, and that stays.
- **Memory does not judge.** Predation happens in a run. No clerk hides, drops or ranks a memory because of it.

## 6. Order of work

| Stage | What it adds | What it settles |
|---|---|---|
| **0. One experiment** | Two problem families, a runner on the existing harness, a simple predator. No engine change | Whether the central claim holds at all |
| **1. Places** | Section A, in the engine and the planner | Redundancy in real work. Useful even without a pool |
| **2. Claims and hunger** | Sections B and C, in the pool only | Whether a balance forms |
| **3. The generator** | Full terrain and climate, held-back habitats, the store | Whether what is learned carries to new ground |
| **4. Evolution** | Section D, two levels of selection, the seed bank | Whether generations improve |
| **5. The return** | Release into the wild, fossils coming back | Whether the wild improves |

Stage 1 changes `failure.rs` and `run.rs`, which PR #2022 is also changing. It should start after that lands.

### Stage 0

The same habitats and the same energy for every arm. Score only whether it arrived, and what that cost.

| | No predator | Predator takes the easiest-looking claim | Predator takes unsupported claims |
|---|---|---|---|
| **One route** | ✓ | ✓ | ✓ |
| **Three routes, one model** | ✓ | ✓ | ✓ |
| **Three routes, different models** | ✓ | ✓ | ✓ |

Add one creature working alone with the same energy, because that is what the whole hive has to beat.

Then take the winners, remove each false claim, and run the rest again. If the answer falls, that fiction was carrying it.

**What would prove this design wrong:**

- Three routes on one model survive as well as three on different models. Then variety is not what protects.
- Colonies raised with a predator do no better on new ground than those without. Then predation is only a tax.
- The lone creature wins at the same energy. Then the hive needs a different reason to exist.
- No winner ever leans on a false claim. That would not disprove principle 4, but it would leave it unsupported here.

**Cost.** Sessions are arms × creatures × habitats × repeats. Ten cells of about four creatures, over 20 habitats, repeated 3 times, is 2,400 sessions. A smaller first pass (one family, 5 habitats) is 600. The problems must be short.

## 7. For the owner to decide

1. **Does the wild have predators?** *Proposed:* not at first. The pool breeds colonies that do not depend on one route; the wild already has outages and failures to test them.
2. **Does a place open at the first route, or wait for more?** *Proposed:* the first opens it and the others keep going. Waiting costs time but shows whether they agree.
3. **What is one claim?** *Proposed:* a sentence in prose, a hunk in code.
4. **Can a hunt fail?** As written, defence works only by making a predator choose something else.
5. **What is a meal worth?** Section 4 is a first guess, and it decides what evolves more than anything else here.
6. **Do Echo's formula and its quarantine stay** in the wild until shared fate has been measured?

## 8. What this would replace

If built, these documented rules change. Until then they stand.

- [`Node-Creature-Genome.md`](Node-Creature-Genome.md): phagocytes hunting weak creatures; producers splitting a consumer's meal; a child coming from the two most alike; Echo's rates.
- [`Ecology-and-the-Swarm.md`](Ecology-and-the-Swarm.md): the binding rule gains the tide-pool clause.
- [`architecture/REWARD_LEARNING.md`](architecture/REWARD_LEARNING.md): not replaced. It scores the Queen on real work. The pool scores colonies on generated work, and both keep the same bar: only signals the scored party cannot write itself.
