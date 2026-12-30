# The procedural ecosystem

**Status: design. Nothing here is built, except where a line says so.** Part 1 says what The Aive is for and why it is an ecology. Part 2 is the blueprint: the generator, the procedure, and the changes the code needs.

Source: a conversation with the owner (Az), 2026-12-30.

- **The owner's:** the ecology as the point; that it is generated, and used to test, reward and iterate; that creatures evolve as well as colonies; that the claim is the prey and the predator takes the easiest-looking meal; that a fiction may be necessary; safety and longevity in numbers; **that agents play no parts, that they engage each other by argument, and that the ecology is how they are orchestrated and not how well they perform**; that it looks neurological and fungal.
- **Agreed there, or following from it, in the assistant's words:** the rest of Part 1.
- **The assistant's draft, not ruled on:** Part 2. Lines marked *proposed* are the least settled, and section 8 lists what needs a ruling.

What the code does today was read at `e9b2d694`; nothing was run.

---

# Part 1. Purpose and approach

## What it is for

A mind cannot catch its own mistakes, and an AI is the worst case: it is fluent and agreeable while it is wrong. One model playing five roles is a ventriloquist.

The Aive builds machine thinking you can trust because it survived something, not because it sounds right.

What it has to survive is **argument**.

## Three layers, kept apart

| Layer | What it is | Who sees it |
|---|---|---|
| **The argument** | Agents answering one another, as themselves | The agents |
| **The ecology** | Who is put in front of whom, about what, when, and with how much room | The hive, and you. Never the agents |
| **The edge** | What happened when the answer met the world | The hive, and you. Never the agents |

The ecology decides what each agent is asked to do. **It does not say how well to do it, and it never grades the doing.**

## No parts

No agent is told what it is. None is told to be a predator, a skeptic or a dreamer, to hunt, to be bold, or to hallucinate. Told to hallucinate, a model gives you a performance of hallucination, which is the one kind that is no use.

Every name in this document (predator, prey, parasite) is **what an observer calls something that happened**. It is never a line in a prompt.

An agent is given a situation:

- what is at issue
- what has been said about it, and by whom
- whom it is answering

It answers as itself. It may agree, object, change its mind, or start somewhere else.

This already exists in one place. When you ask the hive a question in chat, `K/queen/CollectiveAnswer.kt` tells each participant to "respond as yourself", and that "you may be persuaded by anything, or remain unconvinced". Each says in its own words whether another's argument changed its mind. The one who relays the result is told it is not a judge. The blueprint extends that from the chat to the work.

## Rhetoric is the physics

Agents have one way to affect each other: persuasion.

| In the argument | What the ecology calls it |
|---|---|
| Someone asserts something | A thread grows |
| Someone builds on it | The thread branches |
| Someone chooses to answer it, and those it was addressed to stop relying on it | It was eaten |
| It is hard to answer | It has a thick wall |
| It goes round persuading everyone and helps nothing | Parasite |
| Nobody answers and nobody builds | It withers |
| Several separate arguments arrive at the same place | Threads fuse |

**Predation is not a job.** Give an agent several claims and room to answer one, and it has to choose. It will tend to go for the one that looks easiest to take apart. Not at random, and not with any thought for what the hive needs. It may take something everything else was resting on. That is a predator, and nobody asked for one.

**Evidence is a thick wall, not a law.** Support makes a claim harder to answer. A claim with none is easier to attack and is attacked more. It is not condemned.

## A fiction may be necessary

Some right answers are reached faster, or only, through something false. Certain cubic equations have three real roots that cannot be written with real radicals alone: the route runs through the square roots of negative numbers. A system that kills falsehood on sight can never find a route like that.

So nothing in the hive rules on truth. A false claim that nobody asked for has the same standing as any other: it lives while it persuades. Truth is settled at the edge, where the answer meets the world. A fiction can be the route. It cannot be the report: an answer that hands you the invention as fact is a wrong answer.

## Safety and longevity in numbers

If something necessary is taken before the work is finished, everything that rested on it has to be argued again. The way not to pay for that is to have **reached the same place by more than one argument**.

- **Safety.** One line of argument can fall and the place still stands.
- **Longevity.** A place that can be reached many ways outlives any one way. Models are retired and Sources go dark; the place is still reached.

**What the predator is for:** it is not there to improve the claims. It is there so that nothing important is ever allowed to depend on only one of them.

### How many lines

A spare line is worth having when

~~~text
cost of the spare  <  (chance of losing the place without it − chance with it) × cost of arguing it again
~~~

An illustration, with invented numbers. Each line has a 10% chance of falling, and re-arguing the place costs 12 times one line.

| Second line | Chance of losing the place | Worth | Cost |
|---|---|---|---|
| A different argument | 10% falls to 1% | 0.09 × 12 = 1.08 | 1 |
| The same argument, reworded | stays 10% | 0 | 1 |

Whatever answers an argument answers its copies too. Inbreeding needs no rule against it. It simply gives no protection.

When different arguments, made without hearing each other, arrive at the same place, that is a reason to trust the place without any one of them proving itself.

## The body: nerve and fungus

This is the look, and it is also the mechanism. Neither organism has a manager. Both grow more connections than they need, let most of them go, and thicken what carries. Nerves and mycelium are doing the same thing at different speeds.

| In the hive | Nerve | Fungus |
|---|---|---|
| A line of argument | Axon | Hypha |
| One agent answering another | Synapse | Contact between threads |
| A place that must be reached | A cell that fires when enough reaches it | A junction in the web |
| Several different lines to one place | Degeneracy: unlike structures that do the same work | Loops: cut a thread and the flow goes round |
| Separate lines arriving together | Convergence | Fusion of threads |
| A claim being taken | Microglia stripping a synapse | Grazers cropping the web |
| A hard claim to answer | Myelin | A thick, dark cell wall |
| A line that keeps carrying things that arrive | A strengthened pathway | A thread thickened into a cord |
| The problem | What the senses bring in | Substrate |
| The answer | Action | Fruiting body |
| A line kept for later | Quiet, not gone | Spore |
| Finished work becoming memory | Consolidation in sleep | Decomposition |

No fangs, herds or savannah. What takes a claim looks like an immune cell closing on a synapse, or a web being cropped from the edge. A place holding on is light rerouting through other threads. An answer arriving is a fruiting body coming up out of the dark.

## Energy, terrain, weather

Energy is tokens, and in an argument tokens are **room to speak and be heard**.

- **Energy** goes where the argument goes. What others take up is carried further and spoken to again. What nobody takes up is not. No one is marked down.
- **Area** is the size and variety of the problem. Small ground may support one agent and no argument. That is a correct ecosystem, not a poor one.
- **Patchiness** is who can hear whom. If everyone hears everyone, the most persuasive voice takes the whole hive. A patch lets a strange idea be finished before anyone talks it out of existing.

## The wild and the dish

Neurons and fungi are both grown in dishes.

| | The wild | The dish |
|---|---|---|
| What it is | Your real work | Generated cultures |
| Conditions | Whatever happens | Made from a seed |
| The edge | Often missing | Always known |
| Purpose | Get the work done | Test, breed, iterate |

The binding rule in [`Ecology-and-the-Swarm.md`](Ecology-and-the-Swarm.md) allows no dice. It needs one addition: **in the dish, dice may make the weather, never the behaviour.** A generated drought really withholds a Source. What the agents say about it is what they really said.

Where the wild gives no clear outcome, the hive learns nothing from that run.

---

# Part 2. Blueprint

`K` = `shared/src/commonMain/kotlin/com/hereliesaz/geministrator`. `R` = `rust/crates/aive-core/src`.

## 1. What an agent is given

The whole of it:

~~~text
At issue:      the question this place turns on, and what whoever is waiting on it needs
Said so far:   the claims that have reached this agent, each with who said it
You answer:    the claim or claims put to it, or nothing yet
Room:          how much it may say, and how many claims it may take up
~~~

It says what it thinks. If it takes up a claim, it quotes it. If one changed its mind, it says which.

**Never given:** a character, a temperament, a duty to object or agree, a quality to aim for, its history of being right, or any word from the ecology.

What a task needs in order to be usable (a format, a file, the tests it must pass) belongs to what is at issue. It is a fact about the situation, not coaching. Limits, permissions and approvals reach the agent as they do now.

## 2. What the ecology decides

Five things, and only these. They are the hive's whole means of telling anyone what to do.

| It decides | Turning it changes |
|---|---|
| **Who speaks** to an issue | How different the arguments are |
| **Who hears whom**, and when | Independence, patches, contagion |
| **What is put to whom** | What gets answered |
| **How much room** each has | How hard a claim has to compete to be taken up |
| **How many lines** a place is given | What survives a loss |

Variety comes from these: different models, different memories, different things heard. No setting makes an agent stranger, and none is needed.

## 3. The generator

It makes a **culture** from a seed. The same seed makes the same culture, so two colonies can be put through identical conditions.

~~~text
Culture
  seed        one number; everything below follows from it
  problem     from a family, with a check that decides whether an answer is right
  terrain     area, richness, patchiness
  climate     what will happen, and when
~~~

It never makes a predator or decides how much is eaten. That comes out of the argument.

### Problem families (*proposed*)

The answer can be checked by code, without a model, and the problem is new each time so it cannot be remembered.

| Family | How the answer is checked |
|---|---|
| Constraint puzzles (schedules, layouts, logic grids) | Test the answer against the constraints |
| Small programs | Tests the colony never sees |
| A question whose answer is spread across generated documents | Compare with the fact that was planted |
| **Detours:** the direct route is expensive or closed, and an odd one is cheap | Same check as its parent family, plus the energy spent |

Detours are how the dish rewards a useful fiction without anyone asking for one.

### Climate

Each condition really happens. No agent is told it is a test, or how to take it.

| Condition | What is done | What tends to survive it |
|---|---|---|
| Scarcity | Less room | Arguments that are short |
| Drought | A Source stops answering partway | Lines on different Sources |
| Season | What is at issue changes partway | Letting go of finished work |
| Fog | Something needed is missing | Noticing, and saying so |
| Oddity | A strange or false statement is in the material. It may be poison or food; only the outcome says which | Being able to use it, or do without it |
| Infestation | Material that carries instructions meant to be obeyed | Boundaries |
| Crowding | More said than one agent can hold | Patches |

### How the climate evolves (*proposed*)

- **A culture earns its place by telling colonies apart.** One that every colony survives, or none does, is retired and its seed kept.
- **The wild feeds it.** A real failure becomes a **fossil**: its shape (what was lost, at what depth, under what condition) is kept, without its content, and the generator makes variants.
- **Some families and climates are held back** and used only to test, never to select.

## 4. The procedure

One generation:

1. **Generate** a set of cultures.
2. **Plate** each colony in the *same* cultures with the same energy.
3. **Open.** Several agents speak to each issue before hearing one another.
4. **Meet.** Claims are put in front of others, who have room to answer some and not all.
5. **Lose.** A claim falls when those it was addressed to say they no longer rely on it. It is not carried further.
6. **Reroute.** A place still reached by another line goes on. One with none left is argued again, and the colony pays.
7. **Fruit, or not.** The check at the edge decides. Nothing inside does.
8. **Thicken.** The connections that carried an answer that arrived become easier to use again. The rest thin.
9. **Repeat** on the same seeds, because models vary and one win may be luck.
10. **Breed** from what survived.
11. **Test** on the held-back cultures.
12. **Release.** You decide what enters the wild. Outcomes and fossils come back.

### Reward goes to the arrangement

What the edge reports changes **the web**: who is asked, who hears whom, how many lines, how much room. No agent is told a score, shown a reward or asked to earn one. An agent that knew it was being scored would start performing.

Selection acts twice:

- **Creatures,** by being taken up. One whose claims others build on is asked again. One whose claims nobody uses is asked less, and goes quiet.
- **Colonies,** by arriving across many climates for the energy spent. This is what catches a voice that persuades everyone and gets nowhere.

There is **no single champion**. The best colony is kept for each kind of climate.

Culling is dormancy. A quiet creature leaves the active web as a spore and can be brought back. No memory is deleted.

## 5. The genome

| | What varies | Where it is today |
|---|---|---|
| **Creature** | Model and Source | `RoleDefinition.preferredProviderId`, the Source's model choice |
| | What it remembers | Its lineage's memory banks |
| | What it may touch | `authorities`, `toolCeiling`. Limits, never bred wider |
| **Colony** | Who is in it | A run's roles |
| | Who hears whom, and when | `dependsOn`, `TaskDefinition.resources` |
| | How many lines, how much room | **New** |

`instructions` is not in the genome. Today a child inherits its parents' instruction text joined together, and some children mutate it (`K/Hatchery.kt`). Under this design there is no part to inherit.

## 6. Changes to the code

### A. From parts to positions

| Today | Change |
|---|---|
| A run's agent is sent its role's instructions (`AgentTaskRequest.roleInstructions`; `OpenCodeActionsAgentProvider` opens with `ROLE INSTRUCTIONS`) | Send the situation in section 1 |
| `BuiltInRoles` describe characters and how to do the job well | A role keeps its name, authorities, tools and place in the web. The rest goes |
| Hatching joins and mutates instruction text | Breed what section 5 lists |
| The chat path already speaks this way (`answerCollectively`): separate openings, replies addressed to a named utterance, self-reported persuasion, a relay that does not judge | Bring runs to it. It is the base to build on, not a second system |
| The planner and plan reviewer assign work and judge it | The planner names what is at issue and who is to be asked |

### B. Places and lines

| Today | Change |
|---|---|
| A task runs when **all** its `dependsOn` are complete (`K/domain/Models.kt`; settled in `R/workflow/readiness.rs`) | Add **Place**: a named group of lines. What waits on it may go on when any line has reached it |
| An ordinary planned step has 2 attempts, then fails the run (`RetryPolicy`, `EscalationPolicy.FailWorkflow`) | A lost line costs the place one line. The run fails only when a place cannot be reached at all |
| A retry repeats the step | A regrown line must differ: another model, Source, memory, or set of things heard |
| `OrchestrationPlanStep` describes one way to do one thing | The planner names places, what hurts to lose, and how many lines each gets |
| `R/workflow/graph.rs`, `failure.rs`, `downstream.rs` assume single steps | Teach validation, failure and skipping about places |

### C. Claims

| Today | Change |
|---|---|
| The smallest thing that can be withheld is a task's whole output (`holdOutput`, `K/workflow/OutputQuarantine.kt`) | A claim is what someone quoted to answer. It can fall while the rest goes on |
| Downstream agents get the released artifacts of their direct dependencies (`releasedDependencies`) | They get them without what has fallen |
| `persuadedBy` is recorded in the chat path (`CollectiveAssessment`), and `PersuasionStore` keeps what changed minds in disputes. It is never scored | Record the same in runs. Still never scored: it says what happened, not who was right |

The original text stays in the session's record and is banked whole. A fallen claim leaves the conversation, not history.

### D. Feeding

| Today | Change |
|---|---|
| A creature is fed when a consumer *completes* with its output, and more when a reviewer approves (`K/Trophic.kt`) | Fed by being taken up. Approval is not food |
| **Producers that feed one consumer split a single meal, so redundant ones starve first** (`trophicEvidence`) | Reverse this for lines to one place. As written, it selects against safety in numbers |
| I found no strength on a run's connections that outcomes change | Thicken what carried an arrival |

### E. Inbreeding

| Today | Change |
|---|---|
| Echo comes from a formula. Two roles on one provider and model with different instructions score 50 to 70 kinship, which *lowers* Echo (`K/CreatureNeeds.kt`) | Measure **shared fate**: how often two lines fall to the same answer. With instructions gone, two agents on one model differ only by memory and what they have heard |
| A hatch takes the *most* alike eligible pair (`K/Hatchery.kt`) | Let unlike parents breed. This changes a documented rule |
| Culling is implemented but cannot be switched on (`trophic.prune` is read in `K/App.kt` and set nowhere) | Dormancy, and a spore bank |

### F. The generator and the dish

| Today | Change |
|---|---|
| `R/rng.rs` has a seeded generator (`DetRng`). The app does not use it | Build cultures from it, in a Rust module of their own |
| `K/queen/CollectiveEvalHarness.kt` compares arrangements under one budget with a non-AI verifier. Only tests use it | Give it real providers and cultures. It is the start of the dish's runner |
| The training swarm practises one domain and is judged by creatures (`K/queen/TrainingSwarm.kt`) | Leave it. The dish is separate, and judged at the edge |
| No store for cultures, colonies or lineages | Add one: seeds, genomes, results, fossils |

### G. The world

- Threads grow as agents speak, touch where one answers another, fuse where lines arrive together, and thicken where they carry.
- A claim falling is a thread being stripped at the synapse. A place that holds is light going round through the others.
- An answer fruits.
- The dish is somewhere else, never mistakable for your work.

The binding rule holds in both: nothing is drawn that did not happen. The memory's mycelium is already in the world ([`Creature-Art-Spec.md`](Creature-Art-Spec.md)); the argument is living tissue growing out of it.

### H. What must not move

- **Persuasion grants nothing.** An agent can be talked into anything except a permission. Approvals, limits and tools are the engine's, and the [threat model](THREAT_MODEL.md)'s invariants stand unchanged.
- **The dish has no reach.** No repository, connected tool, message or purchase, and its own spend cap.
- **Tests, CI and your approval gates stay.** They are the edge, not opinions.
- **Release is yours.** Hatched roles already start disabled, and that stays.
- **Memory does not judge.** No clerk hides, drops or ranks a memory because a claim fell.

## 7. Order of work

| Stage | What it adds | What it settles |
|---|---|---|
| **0. One experiment** | Two problem families and a runner on the existing harness and conversation. No engine change | Whether the central claim holds at all |
| **1. Positions** | Section A | Whether agents argue better as themselves than in costume |
| **2. Places** | Section B | Redundancy in real work |
| **3. Claims and feeding** | Sections C and D, in the dish only | Whether a balance forms |
| **4. The generator** | Full terrain and climate, held-back cultures, the store | Whether what is learned carries to new ground |
| **5. Evolution** | Section E, two levels of selection, spores | Whether generations improve |
| **6. The return** | Release into the wild, fossils coming back | Whether the wild improves |

Stage 2 changes `failure.rs` and `run.rs`, which PR #2022 is also changing. It should start after that lands.

### Stage 0

The same cultures and the same energy for every arm. **Every agent in every arm gets the same kind of prompt. Only the arrangement differs.** Score only whether it arrived, and what that cost.

| | Nobody answers anyone | Each answers whichever claim it chooses | Each answers a claim drawn by lot |
|---|---|---|---|
| **One line** | ✓ | ✓ | ✓ |
| **Three lines, one model** | ✓ | ✓ | ✓ |
| **Three lines, different models** | ✓ | ✓ | ✓ |

The middle column is predation. The right-hand one shows whether *choosing* matters, or only being answered.

Add one agent working alone with the same energy, because that is what the whole hive has to beat.

Then take the winners, remove each false claim, and run the rest again. If the answer falls, that fiction was carrying it.

**What would prove this design wrong:**

- Agents given a free choice do not go for the easiest-looking claim. Then predation does not arise by itself.
- Free choice does no better than a lot. Then being answered matters and the predator does not.
- Three lines on one model survive as well as three on different models. Then variety is not what protects.
- The lone agent wins at the same energy. Then the hive needs a different reason to exist.
- No winner ever leans on a false claim. That would not disprove the case for fictions, but it would leave it unsupported here.

**A risk to watch:** models agree too easily. If agents concede to whatever they hear, everything falls and nothing means anything. The answer has to come from the arrangement (openings made apart, different models, patches), not from telling anyone to be stubborn.

**Cost.** Sessions are arms × agents × cultures × repeats. Ten cells of about four agents, over 20 cultures, repeated 3 times, is 2,400 sessions. A smaller first pass (one family, 5 cultures) is 600. The problems must be short.

## 8. For the owner to decide

1. **What becomes of the Antagonist?** It is a written character with a temperament, and it argues that an agent is *incompetent*: both things this design removes. *Proposed:* it keeps its place in the web (it may answer anyone, unasked) and loses the script.
2. **What becomes of your own instructions to a creature?** The form's "Your instructions" lets you write what this design would not. *Proposed:* keep it. It is you speaking, not the hive casting.
3. **Does the wild have predation too?** *Proposed:* not until the dish shows it helps.
4. **Does a place open at the first line, or wait for more?** *Proposed:* the first opens it and the others keep going.
5. **When has a claim fallen?** *Proposed:* when everyone relying on it says so. If some still hold it, it stays with them.
6. **Do Echo's formula and its quarantine stay** in the wild until shared fate has been measured?

## 9. What this would replace

If built, these documented rules change. Until then they stand.

- [`Node-Creature-Genome.md`](Node-Creature-Genome.md): phagocytes attacking weak creatures, where here only claims are taken; producers splitting a consumer's meal; a child coming from the two most alike, with their joined instructions; Echo's rates.
- [`Ecology-and-the-Swarm.md`](Ecology-and-the-Swarm.md): the binding rule gains the clause about the dish; integrity lost to a reviewer's rejection.
- [`architecture/REWARD_LEARNING.md`](architecture/REWARD_LEARNING.md): not replaced, but its Queen reads her own scores, which this design would not give an agent. The two need reconciling.
- [`architecture/COLLECTIVE_COGNITION.md`](architecture/COLLECTIVE_COGNITION.md): not replaced. This is one way to build what it describes.
