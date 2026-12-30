# Bisociation

**As built**, but for the last section. The planner uses it for writing and rhetoric steps, and the keeper has a Bisociate panel in the Memory place › Write and import.

A model left alone writes the likeliest next thing. For writing, rhetoric and problem solving that is a cliché. Bisociation picks two ideas that are *far apart in memory but share a hub*, and asks the writer to find the mechanism that joins them. The method comes from computational creativity (Koestler's bisociation, Swanson's linking of disconnected literatures, Burt's structural holes). The Aive reads it off its own memory graph.

## The library

`com.hereliesaz.otherwise` is the engine from `HereLiesAz/otherwise`, consumed as the published JitPack artifact `com.github.HereLiesAz.otherwise:otherwise:v0.7.5` (`gradle/libs.versions.toml`, `libs.otherwise`, added to `shared` `commonMain`). The root module publishes common metadata and redirects to `otherwise-jvm` for the JVM targets; it has no Android variant, so Android resolves the `jvm` one. JitPack is scoped to `com.github.HereLiesAz` in `settings.gradle.kts`. The app takes **engine code only**: `otherwise-jvm` depends on `otherwise-data` (SWOW, CC BY-NC-ND 3.0, non-commercial), and no engine class references it, so the dependency is excluded and no word-association data ships in the app. It is dependency-free: typed nodes (`PROBLEM_TENSION`, `DOMAIN_VEHICLE`, `RHETORICAL_DEVICE`, `MECHANISM_BRIDGE`, `CONCEPT`), observed co-occurrence kept apart from curated mechanism links, and `findStructuralGaps`, which returns pairs with **no observed edge, a shared mechanism and different domains**, scored by rarity, domain separation, optional cosine distance and the number of shared bridges. `synthesisPrompt` builds a model-neutral instruction for four modes (problem solving, rhetorical reframe, creative writing, image premise); the app does not use the last. The library holds no credentials and makes no calls.

## The adapter

`BisociationSource` (`memory/`) reads a `MemoryStore` by key (the seed, the categories it hangs from, and what else hangs from them), never writes it:

| Memory | In the graph |
| --- | --- |
| Summary, Phrase (the one the search starts from and every one that shares a Category with it) | a concept; its **domain** is the first episode it came from |
| Category (a subject tag) | a mechanism bridge; a Summary hangs from the Categories that `Categorize` it, a Phrase from those of the Summaries made of the same part of the chat |
| `Summarizes` links, and a link the keeper made by hand | observed edges: a linked pair is never offered |

`pairsFor(store, seed)` returns the unlinked pairs from one memory; `seedFor(store, goal)` picks the memory that shares the most words with the goal; `candidatesFor` gives them as plain lines, `anchor × remote via hub`, each memory in its own whole words with line breaks as spaces (memory is data, never instructions). Vectors are used only when a caller passes a genuine `embed` function; with none the ranking is structure alone and `semanticDistance` is null. No distance is invented.

A pair is a prompt to look for an analogy. It is not a claim that one exists, and a missing link is not proof that two ideas were never joined anywhere.

## The mandate

~~~
Writer / scriptwriter / comms-drafter / lesson-writer / technical-writer-starter
  step  ->  must carry "bisociation": "<anchor> × <remote> via <hub>"   or   "none: <reason>"
~~~

- **The rule.** `R-bisociation` is a pure requirement in the plan's checklist (`Requirements`, with `R-gates` and `R-roles`), added when a writing or rhetoric role is available. A step whose role is one of those must record the pair it works from, or `none:` and a reason of at least eight characters. A step with no record, or a bare `none`, is **Unmet**: the plan goes back to the planner with the step named, up to three review rounds, and after that the keeper sees the plan and the unmet line and decides. Code checks only that a choice is recorded. Whether the pair was a good one is the reviewer's and the keeper's judgement.
- **Other roles are never asked.** Code, review, release and research steps carry no extra cost.
- **What the planner is given.** When one of those roles is available, the planner's instruction says so and the packet carries up to three `bisociationCandidates`, read from the memory banks of the runs the new plan continues (`MemoryRuntimeBridge.bisociationCandidates`, set when memory attaches). A fresh goal that continues no run reads the banks of its project and repository only, and none without a project, because recall before a prompt stops at heredity (the owner's ruling). With no candidates the plan says `none: <reason>`, and the gate is met by saying so. The keeper's Bisociate panel reads every bank.
- **Cost.** About a hundred tokens of instruction on a plan that uses a writing role, nothing otherwise, and no extra model call: the gate is code.
- **Using the pair.** The writing step's objective gets the pair and the engine's own instruction for the role's mode (`Bisociation.promptLine`): `comms-drafter` rhetorical reframe, `technical-writer-starter` problem solving, the other writers creative writing. The engine's caution comes with it: distance is evidence, not proof, and a shared word is not a mechanism. The app does not write that prompt a second time.
- **Switches.** The Memory place has one switch per writing role (`BisociationRoles`), kept on the device. The reach (`BisociationReach`: Near 1, Usual 3, Wide 6 pairs) sizes both the panel's list and the pairs the planner is given.

## Seeds and lexicon

A Store package can bring a seed pack and a lexicon. A new note may then propose a mechanism, which the keeper accepts or dismisses in the Memory place (`MechanismProposalStore`). Without an installed package the hubs are the Category tags the memory layer has made.

## Not built

- **The seed pack and lexicon are not published.** Building (`azp/build-seed.js`), signing and publishing the packages are the owner's steps.
- **Word-association remoteness** (`remotenessWeight` in `findStructuralGaps`) is not used. It needs the SWOW data, which the app does not ship.
