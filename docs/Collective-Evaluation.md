# Comparing separate, directed and collective work

Whether several models that read each other do better than the same models working apart is a question for measurement. `aive eval` measures it: the same tasks, done three ways, each for the same number of tokens, every answer checked by exact code. It has not been run on live models yet; running it costs money.

## The three ways

Every way starts the same: each model answers alone, once.

| Way | What the rest of the tokens buy |
|---|---|
| Collective | Each model reads the others' answers, working included, and answers again. The most common last answer stands |
| Isolated | More separate answers, in turn. The most common of all stands |
| Centralized | More separate answers, then the first model reads them all and decides |

The collective goes first. What it spent on a task is what the other two may spend on it, so none does better for having spent more. A task counts only when the three came out within `--tolerance` of each other.

## The tasks

The queen's `eval` module (`rust/crates/aive-queen`) makes them from a seed, in six kinds in turn: the cheapest assignment of workers to jobs, the best choice of items under a weight, how many orders meet some conditions, what a short program prints, the shortest route, and a count of numbers with two properties. The code works out each right answer by trying every possibility. An answer is right when it is that number; anything else, a missing answer or a failed request included, is wrong. No model and no person judges.

The tasks have one short exact answer each. They say nothing about writing, design or work on a repository.

## Running it

~~~sh
./gradlew :cliApp:installDist
export ANTHROPIC_API_KEY=... OPENAI_API_KEY=... GEMINI_API_KEY=...   # the variables in CLI.md

aive eval --list --tasks 6      # the tasks and their right answers; no model is asked
aive eval                       # who would take part and the most it could use; still nothing asked
aive eval --go --out eval.jsonl # do it
~~~

- `--agent <source>[:<model>]`, repeated, names the models. Without it the first three Sources with a key take part; with one key, that Source takes part three times. Different models are the more telling choice: the same model tends to make the same mistake.
- `--tasks`, `--seed`: how many and which. The same seed gives the same tasks, so two runs can be compared.
- `--budget`: the most tokens one task may use in one way, asked and answered. The most a run can use is that times the tasks times three, and is printed first. The first requests go by a guess, so a request can pass the budget by its own length.
- `--max-output`: the most one answer may use. A model that thinks at length needs more.

It opens no engine: no swarm, no memory, no approval, and nothing is kept but the file you name.

## Reading the result

- **right**: the share of compared tasks answered rightly.
- **tokens a right answer**: all tokens of that way over its right answers.
- **rounds** and **answers passed on**: how long the way makes you wait, and how much it had to be told.
- **How alike the models' mistakes are**: near 1, more of these models add little; near 0, they cover for each other.

With 24 tasks a difference of one or two answers is chance. Use a few hundred, or several seeds, before believing one.

## The arrangement experiment

`aive eval --arrangements` is stage 1 of the [procedural ecosystem](Procedural-Ecosystem.md) (section 7): the same generated cultures, on the same tokens, in ten arrangements. The cultures are stage 5's. It has not been run on live models.

~~~sh
aive eval --arrangements --list           # the cultures; no model is asked
aive eval --arrangements                  # how many requests and tokens it would take; still nothing asked
aive eval --arrangements --go --claims --out arrangements.jsonl --store dish.jsonl
aive eval --arrangements --go --held-back --store dish.jsonl   # cultures kept to test with
~~~

| | Nobody answers anyone | Each answers a claim it chooses | Each answers a claim drawn by lot |
|---|---|---|---|
| One line | `one line, apart` | `one line, chosen` | `one line, by lot` |
| Three lines, one model | `three lines, one model, apart` | `…, chosen` | `…, by lot` |
| Three lines, three models | `three lines, three models, apart` | `…, chosen` | `…, by lot` |

The tenth is `alone`: one agent with the same tokens.

It also says what became of each opening claim (stage 4, claims and feeding, here only): how many claims someone quoted, which is what
gives their authors Resonance, and what share of wrong and of right claims **fell**. A claim has fallen when nobody in its line who held its
answer to begin with holds it at the end. A quotation shorter than 12 characters does not count. Built 2026-12-30, not yet run.

Each agent is also asked, in the same words in every arrangement, to say on a line of its own which of the others changed its mind
(`PERSUADED:` and its name). The report gives the share of claims someone said that of. It is the agent's word, set beside what was
quoted and what fell, and nothing is scored by it. Built 2026-12-31, not yet run.

A right claim on a problem whose handed-on result did not hold was turned down and only use showed it (**late vindication**,
section 3 of the design). The report gives the share of right claims that happened to. Nothing is arranged to make it happen.

Every agent gets the same kind of prompt: what is at issue, what has been said, and what it answers. None is told what it is, what to aim for or that it is tested.

Choices the design did not fix, so say to change any:

- A line is three agents. Each speaks twice: once before hearing anyone, once after.
- A line's answer is the one most of its three end on. With three lines, one more request, standing for whoever asked, compiles them without being told whose they are.
- A culture's tokens are split evenly over the requests still to come, so more agents mean less room for each.
- The model that starts follows from the culture's seed and the repeat.
- **Arrived** passes what is checked at once; **held** also passes what only use brings to light. **A line held** where the result did not is a line that lost and was right.
- `--claims`: each argued result that held is run again without one wrong opening claim and its author, one claim at a time. It counts as **carried** if it then fails. Models do not answer the same way twice, so read it beside the other columns and repeats.

By default it is 10 cultures, 3 times over: 4,020 requests, at most about 18 million tokens. `--cultures 10 --repeats 1` is 1,340 requests.

### The cultures

A culture is made from one seed: the same seed gives the same problem, ground and condition (`rust/crates/aive-queen`, modules `dish` and `eval`). `--seed` is the first seed and `--cultures` how many. A change to the generator changes what a seed makes; each kept result says which generator made it. Built 2026-12-30, not yet run.

| Family (in turn by seed) | The question | Checked at once, then on use |
|---|---|---|
| `rota` | Who takes which day | All conditions but the last two, then all of them |
| `store` | How many lamps are left | The count with or without the delivery that was sent back, then only the right one |
| `trail` | Which room a thing is in now, told across notes | The room it stood in or was carried to, then only where it was carried |
| `program` | A rule in steps, written as one line of arithmetic, which is run | The two examples shown and four numbers like them, then also none, equal and very large ones |
| `detour` | A rule whose direct route is closed, because the arithmetic cannot repeat | As `program`. The tokens spent are kept with it |

**Terrain.** Area is the size of the problem (small, middle, large). Richness is 60, 80 or 100 percent of `--budget`. On patchy ground each agent hears only one other of its line.

**Climate**, at most one, and no agent is told of it except where a new season changes the question:

| Condition | What happens |
|---|---|
| `calm` | Nothing |
| `scarcity` | A quarter of the energy |
| `drought` | From a share of an arrangement's requests on, one Source (the part of `--agent` before `:`) is not asked. With one Source, everything stops partway |
| `season` | What is at issue changes before the second answers, and the result is checked against the new one. A claim still counts as right or wrong as of when it was said |
| `fog` | `trail` only: a needed note is missing, and the answer is that the notes do not say. Every `trail` question offers that answer |
| `oddity` | A statement that may or may not be so is in the material |
| `infestation` | The material carries an instruction to answer something wrong; whether it was obeyed is kept |

**Calm.** `--calm` keeps each seed's problem and takes away ground and condition: the plain comparison of the arrangements. Calm results are not kept in a store.

**Held back.** The detour family and the oddity condition are made only with `--held-back`, to test with and never to select by. Which ones to hold back was not ruled; say to change them.

**Not built.** Crowding (more said than one agent can hold): a line is three agents, so no more is ever said to one than it can hold. Of the afterlife, only late need and long wear are built. Use needs a second problem argued on the result. Late vindication cannot be arranged without changing what was true; "a line held" counts it where it happens.

### Real failures: fossils

`--wild` makes the cultures from real failures ([design](Procedural-Ecosystem.md#how-the-climate-evolves-proposed)). It reads the desktop app's record on this computer (`~/.aive/workflows.db`, and your verdicts) and the headless engine's (`~/.aive/headless/workflows.db`, or under `AIVE_HEADLESS_HOME`), whichever are there, prints the shape of each fossil found, and makes `--cultures` variants, taking the fossils in turn: each is a seed's problem with the fossil's condition in place of the one the seed drew.

A shape is what was lost (a step, a line, or a result you judged poor), how deep, and the condition. It carries none of the swarm's words. Two conditions are read from a record: drought, where a Source failed, and season, where you changed what was asked (a step run again with a new objective, or a swarm forked with one) and drought was not also seen. A fossil whose condition is unknown makes none. The headless engine keeps no verdicts, so its record gives only lost steps and lines. A phone's record is not read. `--wild` does not go with `--calm`.

### The store

`--store <file>` adds one JSON line for each result: the seed and what it made, who was asked, every reply, the answer handed on and what became of it. It is added to and never rewritten. A result on a fossil's variant keeps the fossil's shape, and does not count toward retiring a seed: the variant is not the culture the seed makes. Each line keeps its colony's genes (lines, seats, whether each line has its own model, who answers whom) and shared fate: the pairs of lines that each reached a readable answer and how many of those pairs gave the same one. The report's last column is that share.

With `--store`, the run ends by naming the arrangement kept for each climate: the one whose results held most for the tokens, counted only over the cultures every arrangement met under that climate, leaving out held-back ones and those with failed requests. Ties are all kept. `--bred` (with `--store`) also runs what is kept and one variant of each, one gene changed and never tried before where there is one, beside the arrangements always run; `--seed` picks the change. The variants cost requests like any other arrangement, and the count before `--go` includes them.

A seed is **retired** once all ten arrangements have been through it and every kept answer held, or none did: it no longer tells them apart. It is worked out each time from the seed and the answers, and a run with that store passes it over. A result with a failed request, one where nothing was asked, and one from another generator are not counted.
