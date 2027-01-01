# The procedural ecosystem

**Status: design, part of 1.0 (the owner, 2026-12-30; [roadmap](roadmap.md)).** Parts are built: each says so where it is described. Lines about today's code say what is. Part 1 says what The Aive is for and why it is an ecology. Part 2 is the blueprint: the generator, the procedure, and the changes the code needs.

Source: a conversation with the owner (Az), 2026-12-30.

- **The owner's:** that thinking of the hive as something living, and keeping it healthy, opens better ways to run it; that its conditions are generated, and used to test, reward and iterate; that agents play no parts and engage each other by argument, which is conflict, with victors and losers; that the ecology is how they are orchestrated and not how well they perform; that a fiction may be necessary; safety and longevity in numbers; **that scoring is retroactive, because real life, unlike a game, does not end**; that it is neurological and fungal, and is not to get hung up on predators and prey.
- **Agreed there, or following from it, in the assistant's words:** the rest of Part 1.
- **The assistant's draft, not ruled on:** Part 2, except where a line gives a ruling. Lines marked *proposed* are the least settled, and section 8 lists what needs a ruling.

---

# Part 1. Purpose and approach

## What it is for

A mind cannot catch its own mistakes, and an AI is the worst case: it is fluent and agreeable while it is wrong. One model playing five roles is a ventriloquist.

The Aive builds machine thinking you can trust because it survived something, not because it sounds right.

What it has to survive is **argument**, and then **use**.

The goal, in the owner's words (2026-12-30): "We're giving the app the means to do increasingly complex work through increasingly programmatic means. The goal is to use llm's for less and less work, saving on token cost. The goal is also to attempt some rudimentary AGI."

## Less model, more code

A model is for what has not been worked out yet. What has been worked out should stop needing one.

~~~text
new problem ─▶ models argue ─▶ a way that holds ─▶ repeated ─▶ a habit or code does it, no model
                    ▲                                              │
                    └────────── it falls short, however late ──────┘
~~~

Part of this exists. A habit replays with no model call, and without asking unless it handled something sensitive ([`HABITS_AS_MEMORY.md`](architecture/HABITS_AS_MEMORY.md)), and programmatic steps already have a body in the world, the neuron. What is missing is the pressure that moves more of the work there, and the way back when it goes wrong. *Proposed:*

- **How a step is carried out is one more thing the generator can change:** a large model, a small one, a habit, or code. Doing without a model is a mutation to try like any other, and the model is the old way to compare it with.
- **Habits are built out of habits.** This is where complexity comes from without more tokens: what was once a whole argument becomes one step of the next one.
- **Tokens saved are spent on what is new.** Argument, mutation and spares all cost tokens. If the share of work done without a model does not rise, the investment is not paying.
- **A habit can be wrong cheaply, quickly and for ever.** That is why scoring has to be retroactive, and why one that falls short goes back to being argued.
- **A habit agreeing with itself is not evidence.** Running the same code a thousand times raises no confidence in it. Results that go on holding do.

### What would count as rudimentary AGI

Approved by the owner, 2026-12-30. Not a cleverer model, since the models are rented. It would be the hive itself getting more able at **kinds of work it has never done**, while using **less model** to do it, without anyone redesigning it. All three can be measured: on the held-back families, in tokens for each result that holds, and by whether a person changed the arrangement.

A hive that only gets cheaper at what it already does is automation. That is worth having, and it is not the same thing.

## Three layers, kept apart

| Layer | What it is | Who sees it |
|---|---|---|
| **The argument** | Agents answering one another, as themselves | The agents |
| **The ecology** | Who is put in front of whom, about what, when, and with how much room | The hive, and you. Never the agents |
| **The world** | What became of the result, for as long as it is in use | The hive, and you. Never the agents |

The ecology decides what each agent is asked to do. **It does not say how well to do it, and it never grades the doing.**

## The game does not end

The difference between the results of real life and the results of a game is that the game ends. A game can be scored when it is over. Work cannot, because a result goes on being used, and what was needed from it may only show later.

So **no score is final.** A score is what the hive currently believes about a result, and it stays open for as long as the result matters.

- **A good score can be taken back.** When a result is later found to fall short of what was needed from it, its score changes, and so does **everything the hive did because of that score**: whom it asks, which connections it trusts, what it bred, what it told the planner. Correcting the number and keeping the habits would correct nothing.
- **A bad score can be taken back too.** *Proposed:* what was turned down and later proves to have been right is corrected the same way.
- **Silence is not success.** A result nobody has complained about has held so far. That is all it has done.
- **Nothing is rewritten.** The hive keeps what it believed, when it believed it, and what changed its mind.

## Bad things have to happen

The owner, 2026-12-30: "we have to LET bad things happen or the ecosystem can't know what went wrong or why it's doing something."

A failure that is prevented leaves no record. The hive cannot learn from it, and the rule that prevented it becomes something the hive does without knowing why. So:

- **Nothing is discounted, held back or refused because it is expected to go badly.** It happens, and the ledger keeps what happened, among whom, in what environment, and what came of it.
- **Watch everything; warn of nothing.** That two agents are clones, or that a line has failed before, is written down where the generator can read it. It does not change what they are allowed to do.
- **A habit points both ways** (the owner): to its failures, what went wrong, and to its successes, what went well. *Proposed:* each pointer leads to the environment it happened in, so a habit with both also shows *where* it works and where it does not. One that can point to neither is a superstition, and goes.
- **What has been avoided comes back, and often. This is mutation** (the owner). Without it, the hive could never find out that a reason has gone.
- **Focused redundancy can quell it** (the owner). It is something the generator may try, not something every mutation gets. A habit's own pointers say where it might be worth trying.
- **A quelled failure is still a failure.** *Proposed:* when a line falls and a spare carries the place, the ledger keeps both facts. If it kept only "the place held", redundancy would hide what the mutation was there to show.
- **Mutation happens in your real work too,** since every hive's environment is generated from the ledger. It changes the arrangement: who is asked, who hears whom, how many lines. It never fakes an event. Made-up weather, such as a Source withheld on purpose, stays in the dish.

This has a price: where no spare was in place, some of your real work will come out worse than a guard would have allowed. Those losses are what tell the hive where to put the next spares. What is not up for learning is in section 6, "What must not move": permissions, approvals, spend caps.

## Mutation belongs to the generator

The owner, 2026-12-30: "Mutation is necessary for both advancement and detriment. Mutation, itself, is a genetically inherited trait that has served us well, but at the cost of trillions of lives."

- **It happens to genes, never to work** (the owner). What an agent produces is not a mutation and is not good or bad for having come from one. Three things are kept apart: the **genes** of whoever did the work, the **echo** around it, and the **work** itself, which is scored only on what becomes of it.
- **One process, both ends.** There is no good mutation and bad mutation to tell apart when it happens. What it was is known only from what becomes of it.
- **The generator does it, to every hive** (the owner): "We're keeping it in the generator because stagnation, for this app, looks like a bunch of agents doing as well as they normally do." Every hive inherits mutation because every hive comes from the generator. No line can lose it or breed it away.
- **Echo adds to it** (the owner): "In the end, there's a mutation amount applied by the generator, and echo itself adds to that. That's how inbred creatures carry more mutations than others." So the generator's amount reaches every hive, and inbreeding raises it through echo.
- **Stagnation raises no alarm.** Nothing fails and no score falls, so nothing in the ledger would ever ask for a change. That is why mutation cannot wait for a failure. *Proposed:* repairing what went wrong and mutating are two separate jobs of the generator, and the second goes on when there is nothing to repair.
- **It is constant.** Nothing tries to detect stagnation: results that have stopped moving can also mean the work is easy and well done, and the two look the same.
- **One spare worth trying is the old way** (approved by the owner). Where the generator has changed how a step is arranged, a second line does it as it was arranged before, so both arrangements meet the same real task on the same day and can be compared. It costs about double on that step, and reads clearly only with one change to it. The generator tries it where it may raise the score; it is not automatic.
- **Built 2026-12-31 (stage 6), not yet run:** the generator's amount is 2% of births for every hive (`dish::MUTATION`, a default), and a child's own Echo at birth adds up to 6% more (`evolution.mutationChance`). No line can change the first number. It is no part of what a culture's seed makes.
- **It is judged over generations, not by one child.** *Proposed:* most mutations will do worse than usual. What matters is whether the line is ever better than it used to be.
- **The cost is paid in lives, and here they can be remembered.** Nature keeps no account of why the dead died, so it pays for the same lesson over and over. *Proposed:* the ledger keeps every line that failed, with its genes and its environment. The deaths are still necessary. Fewer of them need to be repeats.

## What winning means

**An argument has victors and losers, and the victor may have been wrong.** The losing side is kept, so that when a result falls short the hive can look back and find whether someone had said so.

## No parts

No agent is told what it is. None is told to be a skeptic or a dreamer, to be bold, or to hallucinate. Told to hallucinate, a model gives you a performance of hallucination, which is the one kind that is no use.

Every biological name in this document is **what an observer calls something that happened**. It is never a line in a prompt.

An agent is given a situation:

- what is at issue
- what has been said about it, and by whom
- whom it is answering

It answers as itself. It may agree, object, change its mind, or start somewhere else.

**One exception, ruled by the owner on 2026-12-31:** the Antagonist keeps its initial prompt exactly as written ([section 8](#8-for-the-owner-to-decide)).

This already exists in one place. When you ask the hive a question in chat, `K/queen/CollectiveAnswer.kt` tells each participant to "respond as yourself", and that "you may be persuaded by anything, or remain unconvinced". Each says in its own words whether another's argument changed its mind. The one who relays the result is told it is not a judge. The blueprint extends that from the chat to the work.

## Argument is the conflict

Agents have one way to affect each other: persuasion. An argument is a conflict, and it has victors and losers.

| In the argument | In the web |
|---|---|
| Someone asserts something | A thread grows |
| Someone builds on it | The thread branches |
| It is answered, and those relying on it let it go | It lost. The thread dies back |
| It is answered, and they still rely on it | It won. The thread holds |
| Nobody answers and nobody builds | It withers |
| Several separate arguments arrive at the same place | Threads fuse |
| It persuades everyone, and the result later falls short | It won and was wrong. What it fed is taken back |

A fungus digests its own old threads to feed new ones, and a nervous system strips back its own connections. The hive is one body arguing with itself: whoever wins one exchange may lose the next, and what loses feeds what grows.

Given several claims and room to answer one, an agent has to choose. It will tend to go for the one that looks easiest to take apart, with no thought for what the hive needs, so it may bring down something everything else was resting on. Support makes a claim harder to answer. A claim with none is attacked more, but it is not condemned.

## A fiction may be necessary

Some right answers are reached faster, or only, through something false. Certain cubic equations have three real roots that cannot be written with real radicals alone: the route runs through the square roots of negative numbers. A system that kills falsehood on sight can never find a route like that.

So nothing in the hive rules on truth. A false claim that nobody asked for has the same standing as any other: it lives while it persuades. Only the world settles anything, and it can change its answer. A fiction can be the route. It cannot be the report: an answer that hands you the invention as fact is a wrong answer.

## Safety and longevity in numbers

**Redundancy is a method, not a law.** The owner, 2026-12-30: it is "a method to ensure success. It's something that we need the app to be able to try in an attempt to succeed with a higher score." The generator can use it, vary it or leave it out, like anything else it arranges, and it is kept where it has scored better. What follows is why it might.

If something necessary loses before the work is finished, everything that rested on it has to be argued again. The way not to pay for that is to have **reached the same place by more than one argument**.

- **Safety.** One line of argument can fall and the place still stands.
- **Longevity.** A place that can be reached many ways outlives any one way. Models are retired and Sources go dark; the place is still reached.

Conflict is not there to improve the claims. It is there so that a place can outlive any one of them. The hive is not forbidden to rest something important on a single line. When it does and the line falls, the loss is how it learns which places need more.

### Who chooses between them

When more than one line arrives, **whoever requested the work judges, as they compile it into its final form** (the owner). That is the step waiting on it, or the queen, or you. They may use one, or parts of several.

- *Proposed:* they are shown the answers, and not which arrangement or whose line each came from. That is the ecology's business.
- *Proposed:* what they used is recorded, and so is what they left out. Their choice is not the score. The world still gives that, and it may later show that they left out the better one.

### How many lines

What the losses should teach. The same argument reworded is no spare: whatever answers an argument answers its copies too.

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
| A claim losing | A synapse stripped back | A thread digested by its own web |
| A result found wanting long after | A connection unlearned | A cord dying back once what it reached is spent |
| A hard claim to answer | Myelin | A thick, dark cell wall |
| A line that keeps carrying things that arrive | A strengthened pathway | A thread thickened into a cord |
| The problem | What the senses bring in | Substrate |
| The answer | Action | Fruiting body |
| A line kept for later | Quiet, not gone | Spore |
| Finished work becoming memory | Consolidation in sleep | Decomposition |

A claim losing is a thread going dark and being drawn back into the web that grew it. A place holding on is light rerouting through other threads. An answer arriving is a fruiting body coming up out of the dark.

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
| What is known of the result | Little at first, more later | As much as the generator chooses to reveal, when it chooses |
| Purpose | Get the work done | Test, breed, iterate |

The binding rule in [`Ecology-and-the-Swarm.md`](Ecology-and-the-Swarm.md) allows no dice. It needs one addition: **in the dish, dice may make the weather, never the behaviour.** A generated drought really withholds a Source. What the agents say about it is what they really said.

**The dish must not be a game either.** A culture that ends with an answer checked and a score given would teach the hive exactly the wrong lesson: that work is over when it looks right. So a culture goes on. Its result is put to use, later conditions lean on it, and some of what was needed only comes to light then.

The dish is still a place where the generator knows the answers. The wild is not. **When they disagree about an arrangement, the wild wins**, however late.

Where the wild says nothing about a result, its score stays open.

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

**Built 2026-12-30 for the arrangement experiment, not yet run** ([what is made](Collective-Evaluation.md#the-cultures)): the four families and a detour, terrain, the climate below but for crowding, late need and long wear, held-back cultures and a store of seeds and results. Not built: crowding, use, late vindication, and changing the app's settings. Fossils came with stage 7 (below).

It makes a **culture** from a seed. The same seed makes the same culture, so two colonies can be put through identical conditions.

~~~text
Culture
  seed        one number; everything below follows from it
  problem     from a family, with a check that decides whether an answer is right
  terrain     area, richness, patchiness
  climate     what will happen, and when
  afterlife   what the result is used for, and what that brings to light
~~~

It never decides what is argued or who wins.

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

Each condition really happens, and is let run its course: nothing steps in to save a colony from it. No agent is told it is a test, or how to take it.

| Condition | What is done | What tends to survive it |
|---|---|---|
| Scarcity | Less room | Arguments that are short |
| Drought | A Source stops answering partway | Lines on different Sources |
| Season | What is at issue changes partway | Letting go of finished work |
| Fog | Something needed is missing | Noticing, and saying so |
| Oddity | A strange or false statement is in the material. It may be poison or food; only the outcome says which | Being able to use it, or do without it |
| Infestation | Material that carries instructions meant to be obeyed | Boundaries |
| Crowding | More said than one agent can hold | Patches |

### The app's own settings

The generator may change the app's settings as part of an experiment, not only the problem and the conditions. The first is the owner's (2026-12-30): **how alike two memories must be to count as the same by likeness alone**. It is 0.75 unless the keeper moves it (Memory › Recall and consolidation › Consolidation), and that stays the starting point.

- **What it does.** Only memories of one kind are compared, each with its three nearest. At or above the number, a pair counts as alike with nothing else asked. Below it, the pair is still looked at, but something has to judge that the two say the same. The owner's own example of a related pair scores 0.43, so today it is always in the second group.
- **What it risks.** Too low, and different memories are made into one text. Too high, and the bank fills with repeats.
- **Built:** the number is handed in with each consolidation (`MemoryConsolidationPolicy.likenessThreshold`). Nothing but the keeper changes it yet.
- *Proposed:* the value used is written in the ledger beside the result, so a later failure can be traced to it.
- *Proposed:* it is tried in the dish, on copies of memory. Merged memories in the wild stay merged, so a bad setting there would outlast its experiment.

### Afterlife (*proposed*)

The part of a culture that keeps it from being a game.

| Condition | What is done |
|---|---|
| Use | The result becomes the ground for the next problem, and a flaw in it shows there |
| Late need | Something that was needed all along, and could have been noticed or asked about, is checked only later |
| Long wear | The result is tried on cases that were rare when it was made |
| Late vindication | A line that lost turns out to have been right |

Late need has to be fair: it must have been findable at the time. Otherwise the hive learns only that the world is arbitrary.

### How the climate evolves (*proposed*)

- **A culture earns its place by telling colonies apart.** One that every colony survives, or none does, is retired and its seed kept.
- **The wild feeds it.** A real failure becomes a **fossil**: its shape (what was lost, at what depth, under what condition) is kept, without its content, and the generator makes variants.
- **Some families and climates are held back** and used only to test, never to select.

**Fossils built 2026-12-31 (stage 7), not yet run** ([how](Collective-Evaluation.md#real-failures-fossils)). What counts as a real failure, what a shape holds and what a variant takes from it are defaults:

- **A real failure** is a step of an ended swarm that failed for good, a line lost where its place held included, or a result your latest verdict calls poor. A doubt and the queen's review are not: one only marks, the other is an agent's word. Training swarms and dispute tests are not the wild.
- **Its shape** is what was lost (step, line or result), the depth (how many steps rest one on another below it) and the condition. The record shows two conditions for certain: drought, a Source that failed, and season, you changing what was asked and running again (drought told first where both are there). Any other is unknown, which is not calm: scarcity, fog, oddity and infestation leave nothing in the record that means them and nothing else. Nothing of the swarm's words or ids is in it.
- **Not stored.** Fossils are worked out from the record each time, so a verdict you take back takes its fossil with it.
- **A variant** is a seed's culture with the fossil's condition in place of its own. A fossil of unknown condition makes none, and neither the depth nor what was lost changes a culture: a culture has no place for them yet.

## 4. The procedure

One generation:

1. **Generate** a set of cultures.
2. **Plate** each colony in the *same* cultures with the same energy.
3. **Open.** Several agents speak to each issue before hearing one another.
4. **Meet.** Claims are put in front of others, who have room to answer some and not all.
5. **Win or lose.** A claim falls when those it was addressed to say they no longer rely on it. It is not carried further. What it said, and who held it, is kept.
6. **Reroute.** A place still reached by another line goes on. One with none left is argued again, and the colony pays.
7. **Fruit, or not.** The world gives a first score. Nothing inside does, and the score stays open.
8. **Thicken.** The connections that carried a result that is holding become easier to use again. The rest thin.
9. **Live with it.** The result is put to use. What comes to light changes its score, and everything step 8 did on the strength of it.
10. **Repeat** on the same seeds, because models vary and one win may be luck.
11. **Breed** from what is holding, and **mutate, often**: bring back what has been avoided, one change to a step, with the old way beside it where the generator chooses to try that.
12. **Test** on the held-back cultures.
13. **Release.** You decide what enters the wild. Outcomes and fossils come back, for as long as the work is in use.

### Reward goes to the arrangement

What the world reports changes **the web**: who is asked, who hears whom, how many lines, how much room. No agent is told a score, shown a reward or asked to earn one, except the queen, who is shown hers broken down so that she knows how and where they were earned (the owner, 2026-12-21). An agent that knew it was being scored would start performing.

Selection acts twice:

- **Creatures,** by being taken up. One whose claims others build on is asked again. One whose claims nobody uses is asked less, and goes quiet.
- **Colonies,** by results that go on holding across many climates, for the energy spent. This is what catches a voice that persuades everyone and gets nowhere.

There is **no single champion**. The best colony is kept for each kind of climate.

**Built 2026-12-31, not yet run.** Both, each as far as a record goes. Creatures: where the app gives a step to a role by the authority it needs and the record of how those roles did says nothing, the one with more Resonance from being taken up than all the others is given it (`evolution.mostResonant`); on a tie, the usual one. A role the queen or you named stands. Colonies, in the dish: with `--store`, each climate keeps the arrangement whose results held most for the tokens, among the cultures every arrangement met under it, ties all kept and held-back cultures never counted (`dish.best`). `--bred` also runs those kept, and one variant of each one change away (lines, seats, models, who answers), one never tried where there is one, beside the arrangements always run (`dish.bred`). Each result keeps its colony's genes. Nothing carries a colony into your swarms. The descent ledger was built 2027-01-01 (section F).

### Confidence is a second score

**Echo lowers a confidence score** (the owner, 2026-12-30). So a result carries two numbers, and they answer different questions.

"See, the document approving itself is a good example of Echo." (the owner, 2026-12-30). Something that vouches for itself is one voice heard twice: documents here were marked "current" or "checked", and earlier passes took that label as proof.

| | The result's score | Confidence |
|---|---|---|
| Asks | What became of it? | How much was there to go on when we believed it? |
| Comes from | The world | How it was reached |
| Echo | Does not touch it | Lowers it |

A result can be right with low confidence, as a clone's usually is. It can be wrong with high confidence, and that is the more interesting failure: everything that should have caught it was in place. *Proposed:*

- **Raises it:** different models or memories reaching the same place without hearing each other, and claims that were answered and held.
- **What the world says overtakes it.** A result still holding after long use needs no confidence borrowed from how it was made. Until then, confidence is the best the hive has.
- **It is checked against what happens.** If low-confidence results hold as often as high-confidence ones, the hive is measuring the wrong things, and that shows in the ledger.
- **The generator and you see it. The agents do not,** as with every score.
- **It is not a memory's `confidence`.** That field already exists (`K/memory/MemoryModels.kt`) and helps decide what a fold keeps. This one must not feed it.

**Built 2026-12-31 (stage 6), not yet run.** A swarm that completes has a confidence: 100 less the mean Echo, after the swarm, of whoever did each agent step (`evolution.confidence`). It is kept beside the scores (`QueenScoreState.confidences`), once for each way the swarm ended, and shown to you under the swarm in Past hives. No agent is sent it, it changes no score, choice or memory, and where no Echo is known there is none. That formula is a default.

**Raised and checked, built 2026-12-31, not yet run.** Where a swarm's places were reached by different models that did not hear each other (two or more completed lines, different reported models), the confidence takes back, of what Echo took, the share of the places reached that way. Nothing else raises it: memories are not read, and a run has no claims to be answered. How much it raises is a default. The check is one line in Past hives: of the swarms something was since said about (your verdict, or a standing doubt), the less confident half held so many of so many, the more confident half so many. It changes nothing by itself.

### Retroactive scoring

**1. A score is worked out, not added up.** What is kept is the record: what was done, who said what, what became of it. A score, and everything drawn from it, is read from that record. When the record grows, they are worked out again. Choosing a Source, role, model, procedure or habit already works this way: `standingOutcomes` (`K/workflow/improvement/QueenScoreLedger.kt`) reads the whole record at each choice.

**2. Everything built on a score knows which results it rests on.** A thickened connection, a bred creature, a tuned value and a line in the planner's packet each name the runs behind them. When one of those runs is re-scored, they are the list of what to revisit.

**3. Only the world can reopen a score.** Never an agent, about its own work or another's.

| What shows a result fell short | Is it seen today? |
|---|---|
| You say so, at any time | Once a run, at its end or later from Past hives |
| You run a step of it again | Yes: the pass is taken back |
| A later run fails, and the cause is traced to it | No |
| A test or CI that covers it fails later | No |
| The change is reverted, or fixed, afterwards | A revert the app reads for itself; a fix, no |
| A later swarm for the same goal has to redo what it delivered | No |

You saying so is certain. The rest are clues: a later failure may not be this result's fault. *Proposed:* a clue marks the score as doubted, and it counts for less until you or a check settles it.

**Built 2026-12-31, not yet run.** Two clues mark a swarm doubted (`review.doubted`): a swarm continuing it failing a test or CI step, and what it committed being taken back. The second is read only from swarms' own records: every file the commit replaced is later read from the repository as the commit left it, and after that found as it was before (`K/workflow/improvement/FileRecords.kt`). A branch that was never merged is never read as the commit left it, so it gives no clue; putting the change back again lifts the doubt; files the commit created are not looked at. A revert no swarm reads, a fix made some other way, a failure traced to a result and a later swarm redoing it are not seen: nothing in the record shows them without guessing.

**4. The blame goes where the argument went.** When a result falls short, the hive reads back through the record: which place gave way, which claim won there, who relied on it, and **whether anyone had objected and lost**. If someone had, the fault lies in how that objection was heard, which is the arrangement, and that is what changes. If nobody had, what was missing was somebody who would. Those need different repairs.

**5. How late does not matter; how much was learned does.** A shortfall found a year on undoes a year of habit. It is not a small adjustment to an old total.

Culling is dormancy. A quiet creature leaves the active web as a spore and can be brought back, which it must be if what silenced it is later taken back. No memory is deleted.

**Built 2026-12-31 (stage 6), not yet run.** A silent creature goes dormant (`RoleDefinition.dormant`) where the pruning switch is on, and wakes when its Resonance, worked out again from the record, is above 0 (`evolution.wake`). It is looked at when a swarm ends, when a review lands and when you give a verdict. Switching a creature on yourself also ends its dormancy; one you switched off is never woken.

## 5. The genome

| | What varies | Where it is today |
|---|---|---|
| **Creature** | Model and Source | `RoleDefinition.preferredProviderId`, the Source's model choice |
| | What it remembers | Its lineage's memory banks |
| | What it may touch | `authorities`, `toolCeiling`. Limits, never bred wider |
| **Colony** | Who is in it | A run's roles |
| | Who hears whom, and when | `dependsOn`, `TaskDefinition.resources` |
| | How many lines, how much room | **New** |

`instructions` is not in the genome. Under this design there is no part to inherit. **Built 2026-12-31, not yet run:** a hatched child carries its first parent's text as it is, a pollinated one the text of the parent it follows. Nothing is joined, added from another contributor or mutated (`K/Hatchery.kt`, `K/ReviewerPollen.kt`). Your instructions to a creature are kept (section 8).

## 6. Changes to the code

### A. From parts to positions

| Today | Change |
|---|---|
| A run's agent is sent its role's instructions (`AgentTaskRequest.roleInstructions`; `OpenCodeActionsAgentProvider` opens with `ROLE INSTRUCTIONS`) | Send the situation in section 1 |
| `BuiltInRoles` describe characters and how to do the job well | A role keeps its name, authorities, tools and place in the web. The rest goes |
| Built 2026-12-31: hatching neither joins nor mutates instruction text | Breed what section 5 lists. A hatched run role is still born of its parents' permissions, tools and Source; colonies are bred in the dish |
| The chat path already speaks this way (`answerCollectively`): separate openings, replies addressed to a named utterance, self-reported persuasion, a relay that does not judge | Bring runs to it. It is the base to build on, not a second system |
| The planner and plan reviewer assign work and judge it | The planner names what is at issue and who is to be asked |

**Built 2026-12-31, not yet run.**

- **The situation** (`rust/crates/aive-queen/src/situation.rs`, `K/workflow/StepSituation.kt`). Every run step's request carries a `Situation` block: what waits on it, what has been said to it (each upstream result, numbered, with the role and step it came from; a line to a place is not attributed), what it may touch, and the form of the answer. It is asked to quote what it takes up and to say by number what changed its mind, where its required form has room. Every provider that writes a prompt carries it.
- **Roles.** A run step is still sent its role's limits and required forms, and your own instructions to it.
- **The rules sent first** (`K/workflow/SwarmInstructions.kt`) are cut to one: never make a change not requested; ask first.
- **Planner and reviewer.** The planner is told a step's objective says what is at issue and its role who is asked, and to write nothing about what the one asked is. The reviewer is no longer told "You are" its name.
- **What changed a mind** (built 2027-01-01, not yet run): the situation asks for `PERSUADED: #n` on a line of its own, and each listed number an answer names is recorded in the run as a `MindChanged` event. It is the agent's own word, shown in the log, and never scored.
- **The Nanny** (`K/domain/HallMonitorRole.kt`) is no longer told it is one: the same duties are put to it without a part (2027-01-01).
- **Not built:** "Room" is not stated.

### B. Retroactive scoring

| Today | Change |
|---|---|
| Built 2026-12-30: any ended swarm can be judged and judged again from Past hives, and a poor verdict turns its successes into failures for the app's choices (`verdictScoreBatch`, `standingOutcomes`). The value tuning, the queen's breakdown, creature Resonance, hatchlings and the training export follow it | Any run, any time, as often as your mind changes. The latest stands and the earlier ones are kept |
| Built 2026-12-30: the queen reviews every ended swarm and ranks its creatures, each mark different; no review costs each creature 10; she reads her reviews when she plans ([the ruling](architecture/REWARD_LEARNING.md#ruled-2026-12-30-the-queen-reviews-every-ended-swarm)) | Nothing more asked |
| The ledger is append-only and takes corrections (`QueenScoreEntry.correctsId`). They come from the run's own journal, or from you running a step again | Keep it. Let the later signals above write corrections too |
| Values are tuned on 8 runs, and a move is kept or dropped for good. A corrected verdict on an earlier window changes nothing (`nextEpoch`, `ScoreValues.kt`) | Judge the windows again when a run in them is re-scored |
| The queen is shown her 8 most recently scored runs (`planningBreakdown`), so a corrected old run would come back into view | Say plainly that it was believed good, and what it was found to lack |
| A creature's Resonance counts each run once and never looks at it again (`ResonanceHistory.seen`, `K/Resonance.kt`) | It is already rebuilt from stored runs. Rebuild it with the outcomes as they are now known |
| A hatched creature records the run it came from (`hatchedFromRunId`), and nothing follows from that run being re-scored | Tell you. If you had adopted it, you decide whether it goes dormant |
| When you withdraw a piece of evidence, those who relied on it are asked to think again (`K/queen/CollectiveEvidenceLedger.kt`) | The pattern to copy: find who relied on it, and go back to them |
| No link from a delivered result to later runs, tests or reverts that touch it | **New**, and the hardest part |

### C. Places and lines

**Built 2026-12-30, not yet run.** A planned step may carry a `place` name; steps with the same name are lines. The planner is told it may name places (`PLACE_INSTRUCTION`, `orchestration/Places.kt`). Whatever waits on one line waits on all of them, so the place waits for every line still working. A line that fails for good is set aside while another line of its place is not lost; losing the last one ends the swarm as any failed step does. A step that writes to a repository or needs your approval is never a line. Lines of one place do not split what a consumer gives. A step you build by hand has no place. The table says what it was before.

| Today | Change |
|---|---|
| A task runs when **all** its `dependsOn` are complete (`K/domain/Models.kt`; settled in `R/workflow/readiness.rs`) | Add **Place**: a named group of lines. One line reaching it is enough; the rest may fall. When several reach it, whoever waits on it judges them as it compiles |
| An ordinary planned step has 2 attempts, then fails the run (`RetryPolicy`, `EscalationPolicy.FailWorkflow`) | A lost line costs the place one line. The run fails only when a place cannot be reached at all |
| A retry repeats the step | A regrown line may be the same or different, and the ledger keeps which. If repeating fails where changing something works, the record will say so |
| `OrchestrationPlanStep` describes one way to do one thing | The planner names places and what hurts to lose. How many lines each gets is the generator's to try, and one is allowed |
| `R/workflow/graph.rs`, `failure.rs`, `downstream.rs` assume single steps | Teach validation, failure and skipping about places |

### D. Claims

| Today | Change |
|---|---|
| The smallest thing that can be withheld is a task's whole output (`holdOutput`) | A claim is what someone quoted to answer. It can fall while the rest goes on |
| Downstream agents get the released artifacts of their direct dependencies (`releasedDependencies`) | They get them without what has fallen |
| `persuadedBy` is recorded in the chat path (`CollectiveAssessment`), `PersuasionStore` keeps what changed minds in disputes, and runs record it as `MindChanged`. It is never scored | Nothing more: it says what happened, not who was right |

The original text stays in the session's record and is banked whole. A fallen claim leaves the conversation, not history.

### E. Feeding

| Today | Change |
|---|---|
| A creature gains Resonance when a consumer *completes* with its output, and more when a reviewer approves (`K/Resonance.kt`) | Resonance comes from being taken up. Approval is not that |
| Built with stage 3: one producer's lines to one place are each credited as the only producer; separate producers that feed one consumer still split it (`resonanceEvidence`) | Nothing more asked |
| The world draws a strand thicker when earlier runs crossed it (`synapseStrength`, `K/TissueLife.kt`). That follows delivery, not outcome, and changes only the drawing | Thicken what carried an arrival |

### F. Inbreeding

| Today | Change |
|---|---|
| Echo comes from a formula. Two roles on one provider and model with different instructions score 50 to 70 kinship, which *lowers* Echo (`K/CreatureNeeds.kt`) | Measure **shared fate**: how often two lines fall to the same answer. With instructions gone, two agents on one model differ only by memory and what they have heard. Built 2026-12-31 in the dish, not yet run: each result keeps the pairs of lines that reached an answer and how many matched, and the report shows the share. It changes no Echo |
| Unlike parents breed freely, and the pair that did the most work is used (`hatchFromRun` in `K/Hatchery.kt`). How alike they are does not choose the pair. | Unchanged |
| Built 2026-12-31: the generator's 2% reaches every birth, and the child's own Echo adds up to 6% more. The match of two parents is the share of genes in common, and above 60% it gives the child more Echo (`evolution.match`, `inbreedingEcho`). The changes are one tool fewer, or, for a clone, another model; a child with neither to change cannot mutate | A gene every child has that can mutate |
| Built 2026-12-31: no output is held for Echo. A completed swarm's confidence is lowered by it. Where a swarm fell short (doubted, or judged poor by you), the queen's planning packet names the places that rested on one model repeated, to look at first | Nothing more asked |
| Built 2026-12-31: a silent creature goes dormant where the switch is on (`resonance.prune`), and wakes when what silenced it is taken back | Nothing to build: the roles are one roster shared by every hive, so a dormant creature is already there in all of them, and wakes for all of them |

**The owner's rule (2026-12-30):** parents with more than a 60% genetic match have offspring with potentially, and increasingly likely, detrimental mutations.

- **Up to 60%:** no added risk. Being unlike is never a reason to refuse.
- **Above 60%:** the risk starts and rises with the match. It works through echo, which adds to the generator's amount.
- **It is a risk, not a ban.** Close parents may still breed, and the child may be fine.
- **A clone is not a mutation.** It should be the same agent as its parent (the owner). *Proposed:* one that has mutated is no longer a clone but a variant, which is already what the hatchery calls it.
- **With a clone, echo is near certain, and that says nothing against its work** (the owner). A decent model will probably be right even when it is the only one telling itself so. A clone's work is used, judged and scored like any other.
- **Echo says where to look, not what to think.** Clones are where the problems an echo chamber causes are likeliest to be found. *Proposed:* when a result falls short, the places that rested on one voice repeated are looked at first. It lowers the **confidence** in a result (the owner), never the result's own score, and it holds nothing back.
- Built 2027-01-01, not yet run: the ledger records who descends from whom, and which genes they share, once at birth (`K/workflow/improvement/Descent.kt`), so that this can be seen afterwards. A clone names its one parent; a pollinated child names its parents without the genes they share. Today one added line of advice takes a clone from 100 to 70, under the 95 that marks a near-clone, and the record no longer shows what it was (`configurationKinship`, `NEAR_CLONE_KINSHIP` in `K/CreatureNeeds.kt`).
- Built 2027-01-01, not yet run: you see it in Evolve › Decisions › **Family lines** (`K/FamilyLines.kt`, read by `evolution.family`). Each creature born is listed with its parents, what they had in common at its birth, and, for a child of one parent, what now differs from that parent and from the first of its line of single parents (instructions, authority, tools, Source, abilities, what it reads and writes). Following a creature shows its line by generations. The ledger keeps likeness between parents only: it has none between a child and a parent at birth, so the drift is read from how both stand now.
- **The match is the share of genes the parents have in common** (built 2026-12-31, not yet run): of all the genes either has, the percentage both have. A creature's genes are the Source and model its sessions reported, its authorities, its tool ceiling (one gene when it has none), and the memory banks it was born remembering: its ancestors'. A creature's own bank counts only against one born remembering it, so a clone matches its parent in full. Which genes count is a default. Where a Source or a model is unknown, so is the match. Near-clones, which pass on the sum of their Echo, are still told by configuration kinship.
- *Proposed:* the harm is real and in the genes: a tool lost, a shorter reach, less room. Nobody is told to do worse. Whether a mutation *was* harmful is known only from what becomes of the child's results.
- **A child that cannot do its parents' work still hatches**, and fails at it (the owner). Nothing refuses a birth, and a child still never gets a permission its parents did not have.

### G. The generator and the dish

| Today | Change |
|---|---|
| Built 2026-12-30: cultures are made from the seeded generator (`DetRng`, `R/rng.rs`) in `rust/crates/aive-queen/src/dish.rs` | Nothing more asked |
| Built 2026-12-30: the dish's runner is `aive eval --arrangements`, which runs cultures ([how](Collective-Evaluation.md#the-arrangement-experiment)). `K/queen/CollectiveEvalHarness.kt` still compares three ways on its own tasks | Nothing more asked |
| The training swarm practises one domain and is judged by creatures (`K/queen/TrainingSwarm.kt`) | Leave it. The dish is separate, and judged by what becomes of the result |
| Built 2026-12-30: seeds and results, in a file the command is given (`K/queen/DishRecord.kt`); a variant's result keeps its fossil's shape (stage 7) | Genomes are kept with each result, built 2026-12-31 |

### H. The world

- Threads grow as agents speak, touch where one answers another, fuse where lines arrive together, and thicken where they carry.
- A claim losing is a thread going dark and being drawn back. A place that holds is light going round through the others.
- An answer fruits. If it is later found wanting, it withers, and the cords that fed it thin where you can see it.
- The dish is somewhere else, never mistakable for your work.

The binding rule holds in both: nothing is drawn that did not happen. The memory's mycelium is already in the world ([`Creature-Art-Spec.md`](Creature-Art-Spec.md)); the argument is living tissue growing out of it.

### I. What must not move

- **Persuasion grants nothing.** An agent can be talked into anything except a permission. Approvals, limits and tools are the engine's, and the [threat model](THREAT_MODEL.md)'s invariants stand unchanged.
- **The dish has no reach.** No repository, connected tool, message or purchase, and its own spend cap.
- **Tests, CI and your approval gates stay.** They are the world speaking, not opinions.
- **Release is yours.** Hatched roles already start disabled, and that stays.
- **Memory does not judge.** No clerk hides, drops or ranks a memory because a claim fell.

## 7. Order of work

| Stage | What it adds | What it settles |
|---|---|---|
| **0. Retroactive scoring** | Section B: a verdict you can give or change at any time, corrections that reach what was built on the score, then the later signals one by one | Useful now, in real work, whatever becomes of the rest. Everything after it learns from scores, so it comes first |
| **1. One experiment** | Two problem families and a runner on the existing harness and conversation. No engine change | Whether arrangement and conflict help at all |
| **2. Positions** | Section A, built 2026-12-31 | Whether agents argue better as themselves than in costume |
| **3. Places** | Section C | Redundancy in real work |
| **4. Claims and feeding** | Sections D and E, in the dish only | Whether a balance forms |
| **5. The generator** | Terrain, climate, afterlife, held-back cultures, the store | Whether what is learned carries to new ground, and lasts |
| **6. Evolution** | Section F, two levels of selection, spores | Whether generations improve |
| **7. The return** | Release into the wild, fossils coming back | Whether the wild improves |

**Stage 7 is built in part.** Fossils come back ([above](#how-the-climate-evolves-proposed)). Release is what there already was: a hatched creature starts off, and you switch it on. Nothing carries an arrangement that did well in the dish into your swarms, and nothing yet measures whether the wild improves.

### Stage 1, the experiment

**Built 2026-12-30, not run:** `aive eval --arrangements` ([how](Collective-Evaluation.md#the-arrangement-experiment)). It also records, for stage 4, which claims are quoted and which fall.

The same cultures and the same energy for every arm. **Every agent in every arm gets the same kind of prompt. Only the arrangement differs.** Score only whether it arrived, what that cost, and whether it still holds once the result has been used.

| | Nobody answers anyone | Each answers whichever claim it chooses | Each answers a claim drawn by lot |
|---|---|---|---|
| **One line** | ✓ | ✓ | ✓ |
| **Three lines, one model** | ✓ | ✓ | ✓ |
| **Three lines, different models** | ✓ | ✓ | ✓ |

The middle column is open conflict. The right-hand one shows whether *choosing* whom to answer matters, or only being answered.

Add one agent working alone with the same energy, because that is what the whole hive has to beat.

Then take the winners, remove each false claim, and run the rest again. If the answer falls, that fiction was carrying it.

**What would prove this design wrong:**

- Arms where nobody answers anyone do as well. Then conflict is only a cost.
- Results that arrive hold up equally well whichever way they were reached. Then a first score was enough, and the afterlife adds nothing.
- Three lines on one model survive as well as three on different models. Then variety is not what protects.
- The lone agent wins at the same energy. Then the hive needs a different reason to exist.
- No winner ever leans on a false claim. That would not disprove the case for fictions, but it would leave it unsupported here.

**A risk to watch:** models agree too easily. If agents concede to whatever they hear, everything falls and nothing means anything. The answer has to come from the arrangement (openings made apart, different models, patches), not from telling anyone to be stubborn.

**Cost.** Sessions are arms × agents × cultures × repeats. Ten cells of about four agents, over 20 cultures, repeated 3 times, is 2,400 sessions. A smaller first pass (one family, 5 cultures) is 600. The problems must be short.

## 8. For the owner to decide

1. **What becomes of the Antagonist?** **Ruled 2026-12-31** (the owner): it keeps its initial prompt as written. None of it is cut or reworded, wherever it is sent from. The earlier proposal, that it lose the script, is not taken.
2. **What becomes of your own instructions to a creature?** The form's "Your instructions" lets you write what this design would not. *Proposed:* keep it. It is you speaking, not the hive casting.
3. **What if the need changed, and the result did not?** If what you wanted from it is different now, it did not fall short when it was made. *Proposed:* record that apart, with no blame.
4. **Does a place open at the first line, or wait for more?** Whoever requested the work judges the lines as they compile it, so they need them together. *Proposed:* it waits for every line still running, and a line that falls does not hold it up.
5. **When has a claim fallen?** *Proposed:* when everyone relying on it says so. If some still hold it, it stays with them.
6. **May a clue change a score by itself,** or only mark it doubted until you or a check says so? *Proposed:* only mark it.

## 9. What this would replace

If built, these documented rules change. Until then they stand.

- [`Node-Creature-Genome.md`](Node-Creature-Genome.md): producers splitting what a consumer gives; a child being given its parents' joined instructions; Echo's rates.
- [`Ecology-and-the-Swarm.md`](Ecology-and-the-Swarm.md): the binding rule gains the clause about the dish.
- [`architecture/REWARD_LEARNING.md`](architecture/REWARD_LEARNING.md): its "one end point scores a whole run" becomes the first score and not the last.
- [`architecture/COLLECTIVE_COGNITION.md`](architecture/COLLECTIVE_COGNITION.md): not replaced. This is one way to build what it describes.
