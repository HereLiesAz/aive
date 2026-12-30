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

`CollectiveEvalTasks.kt` makes them from a seed, in six kinds in turn: the cheapest assignment of workers to jobs, the best choice of items under a weight, how many orders meet some conditions, what a short program prints, the shortest route, and a count of numbers with two properties. The code works out each right answer by trying every possibility. An answer is right when it is that number; anything else, a missing answer or a failed request included, is wrong. No model and no person judges.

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
