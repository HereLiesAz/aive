# Bisociation

Built, and used by the planner for writing and rhetoric steps. The keeper's Bisociate panel is in Settings > Memory (see "Not built" for what is still unseen on a screen).

A model left alone writes the likeliest next thing. For writing, rhetoric and problem solving that is a cliché. Bisociation picks two ideas that are *far apart in memory but share a hub*, and asks the writer to find the mechanism that joins them. The method comes from computational creativity (Koestler's bisociation, Swanson's linking of disconnected literatures, Burt's structural holes). The Aive reads it off its own memory graph.

## The library

`com.hereliesaz.otherwise` is the engine from `HereLiesAz/otherwise`, consumed as the published JitPack artifact `com.github.HereLiesAz.otherwise:otherwise:v0.7.5` (`gradle/libs.versions.toml`, `libs.otherwise`, added to `shared` `commonMain`). The root module publishes common metadata and redirects to `otherwise-jvm` for the JVM targets; it has no Android variant, so Android resolves the `jvm` one. JitPack is scoped to `com.github.HereLiesAz` in `settings.gradle.kts`. The old `external/otherwise` submodule and its source directory are gone, and CI no longer checks out submodules. The app takes **engine code only**: `otherwise-jvm` depends on `otherwise-data` (SWOW, CC BY-NC-ND 3.0, non-commercial), and no engine class references it, so the dependency is excluded and no word-association data ships in the app. The engine replaces the earlier vendored `com.hereliesaz.creativity` (from `HereLiesAz/infinite-prompts`); the engine has everything the vendored copy had, including the `IMAGE_PREMISE` synthesis mode (nothing in the app calls it). It is dependency-free: typed nodes (`PROBLEM_TENSION`, `DOMAIN_VEHICLE`, `RHETORICAL_DEVICE`, `MECHANISM_BRIDGE`, `CONCEPT`), observed co-occurrence kept apart from curated mechanism links, and `findStructuralGaps`, which returns pairs with **no observed edge, a shared mechanism and different domains**, scored by rarity, domain separation, optional cosine distance and the number of shared bridges. `synthesisPrompt` builds a model-neutral instruction for four modes (problem solving, rhetorical reframe, creative writing, image premise). The library holds no credentials and makes no calls.

## The adapter

`BisociationSource` (`memory/`) reads a `MemoryStore` by key (the seed, the categories it hangs from, and what else hangs from them), never writes it:

| Memory | In the graph |
| --- | --- |
| Summary, Phrase (the one the search starts from and every one that shares a Category with it) | a concept; its **domain** is the first episode it came from |
| Category (a subject tag) | a mechanism bridge; a Summary hangs from the Categories that `Categorize` it, a Phrase from those of the Summary that `Summarizes` it |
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
- **What the planner is given.** When one of those roles is available, the planner's instruction says so and the packet carries up to three `bisociationCandidates`, read from the memory banks of the runs the new plan continues (`MemoryRuntimeBridge.bisociationCandidates`, set when memory attaches). A fresh goal that continues no run reads its project's heredity only (see "Not built"); with no bank there the plan says `none: <reason>`, and the gate is met by saying so.
- **Cost.** About a hundred tokens of instruction on a plan that uses a writing role, nothing otherwise, and no extra model call: the gate is code.

## Not built

- **Looked at on a screen:** the Bisociate panel (field, button, reach choice, Copy the prompt) in Settings > Memory (`SettingsBisociate.kt`) was built and never run in the app. The reach (`BisociationReach`: Near 1, Usual 3, Wide 6 pairs, `BisociationReachStore`) sizes the panel's list and, since 2026-12-20, the pairs the planner is given.
- **The seed pack and lexicon as published Store packages.** The readers, the installer for a non-model `asset` package, the Store listing and the extraction on a new note (`MechanismProposalStore`, Accept or Dismiss in Settings > Memory) are built; building (`azp/build-seed.js`), signing and publishing the packages are the owner's steps. Without an installed package the hubs are whatever Category tags the memory layer has already made.
- Per-role switching of the gate in Settings: done 2026-12-15 (`BisociationRoles`: one switch per writing role under Memory, kept on the device; `Bisociation.ROLE_IDS` now reads it).
- Candidates for a goal that continues no run: from the project's and repository's banks only, and none without a project (the owner's ruling, 2026-12-25: recall before a prompt stops at heredity; it replaces the every-bank reading of 2026-12-20). With no candidates the plan still says `none: <reason>`. The keeper's Bisociate action still reads every bank.
- Using the pair after planning: done 2026-12-15 (`Bisociation.promptLine`). The writing step's objective gets the pair and the engine's own instruction for the role's mode (`comms-drafter` rhetorical reframe, `technical-writer-starter` problem solving, the other writers creative writing), built by the engine's own `synthesisPrompt` from the recorded pair (so the prompt is not written twice), with the engine's caution that distance is evidence, not proof, and a shared word is not a mechanism, and only the data-not-instructions line added here (the owner, 2026-12-15: do not duplicate what the engine does).

The engine also offers word-association remoteness (`remotenessWeight` in `findStructuralGaps`, fed by SWOW costs). `BisociationSource` does not use it: that would need the SWOW data, which the app does not ship (see above), and is a separate change.
