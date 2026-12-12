# Vocabulary

The words the app shows you are not always the words the code uses. This page maps one to the other, so the world, a
doc and a source file can be matched. Change a word on the screen here first; code identifiers, persisted keys and
protocol fields do not follow it.

| The app says | The code and technical docs say | Where you meet it |
| --- | --- | --- |
| **Nanny** | Hall Monitor (`HallMonitorRole`, `HallMonitorGovernanceService`, the `hall-monitor` role id) | The role that watches the swarm's efficiency and can pause the hive for your review. |
| **Swarm** | workflow (`WorkflowDefinition`, `WorkflowRun` for one execution; `workflow` in code, files and persisted keys) | The saved plan: the queen, her creatures and the strands between them. In the world it is the hive on show; the swarm library, **New swarm**, the Store's Swarms tab and Schedules are not in the world. |
| **Hive** | the goal (today `Project` and the objective; D17: the project becomes the hive and gains a goal) | What the keeper wants done: the breadcrumb's **Hive**, **Feed the hive**. A hive can have many runs, and a swarm can serve many hives. |
| **Swarm** (one execution) | `WorkflowRun` (one execution of a swarm for a hive) | **Work**, **Stop**, the Work panel's list of past swarms. D3 (ruled): the noun for one execution is "swarm"; "run" is not a noun in user text. |
| **Rest** / **Wake** | the keeper's pause of a swarm (`keeperPause`, `hive_pause_run`, `hive_resume_run`) | **Rest** beside Stop; the pill then reads **Rested · Wake**. D4 (ruled). The Nanny's freeze (Resume after her review), a paused consolidation and a spend stop are different things and keep their words. |
| **Orphan** | drifter (`A2aDrifters`, `DrifterTrouble`, `drifter-` role ids) | A remote A2A agent you can bring in and connect. No control for it in the world today. |
| **Antagonist** | `AntagonistReview`, `AntagonistTakeover`, `RoleTakeover` | The required agent beside the queen that reviews unasked and may plead to take over one role; its takeover ask is a card in Asks. |
| **Tardigrade** | memory clerk (`MemoryFlights.kt`, the local memory-clerk models) | The pale water bears that walk the memory network and collect a finished creature's spores. |
| **Work** | launch (`hive_feed_launch`, `onLaunchWorkflow`) | The one verb for starting a swarm (decision D4): the feed field's button, over a finished swarm it continues it. `hive_feed_queue` (**Add to queue**) is not drawn in the world today. |
| **Queen** | the built-in orchestrator role (id and stored name `orchestrator` / "Orchestrator", `domain/Roles.kt`) | Her creature in the world, its card and the log's captions. One mapping (`roleDisplayName`, `keeperName()` in `domain/RoleDisplayName.kt`) turns the stored name into Queen at display; saved data and logic keep the stored id. |
| **Integrity** | `needs.integrity` (`needs_integrity`) | A measure on the creature card's Capabilities, with **Echo**, **Reserve** and **Budget left**. Not HP, not Mood (D1). |
| **Your instructions** | `RoleDefinition.keeperInstructions` | The keeper's own standing instructions on the creature card's **Role** tab (the queen's included), added to its prompt for every step of runs that start afterwards. Distinct from the role's own text, which the Nanny may propose changes to, and from Memory, which is read-only. Code names keep "keeper". |
| **MCP servers** | MCP server (`mcp_*` keys) | Kept with its engineering name, not Tool (D7). Settings > Tools. |
| **Sources** | provider (`ProviderCatalog`, the A2A `provider` field stays technical) | Settings > Sources: where an agent's answers come from. |

Words with no surface in the world today (the screens that carried them were removed, consolidation C1): **Messages**, **Breeds**, **Nursery**, **Shop**, **Neighborhood** and **District**, **Practice run on a copy**, **Frozen**, and the hive states **Running / done / failed or stopped / not run yet**. Their code names (`ControlRoomDestination` is gone; `Project`, `HallMonitorTrial`, `globalPause`, `NeighbourhoodState`) keep working, and the rulings stand if the features return: a project is a neighborhood and anything above it the District (D2); a Nanny recommendation tried on a copy is a **Practice run on a copy**; a swarm the Nanny stopped for review is **Frozen**, and the keeper's Rest is a different thing.

Kept as they are: **Memory**, **Breed**.

## The settled ruling on swarm, hive, breeding and run (resolves D3, D4)

The owner's words: "swarm is both a noun and verb and to use it for more than one thing. Hive an overall swarm's goal,
where breeding are the goals within a swarm. Run is acceptable as a secondary word for the swarm verb form." And, on
breeding: "Where there are eggs hatching, that is breeding."

- **Swarm** is the workflow as a noun and the act of running it as a verb. It is one word for both, on purpose.
- **Hive** is the overall goal of a swarm. Never the workflow.
- **Breeding** is the goals within a swarm: the part where eggs are hatching into creatures. It is the hatching phase
  inside a swarm, not the swarm and not the hive.
- **Run** is allowed as a secondary word for the verb form only ("run the swarm"). It is not a noun for the workflow.
  D3 (Run or another word) is closed by this.
- **D3, the keeper's later ruling:** the noun for ONE execution is also **swarm** ("It's a verb and a noun"), not
  "run". User text says "Stopping the swarm failed", "SWARM 3", "Past swarms", "Swarms can start again". "Run" stays
  only as a verb (execute or operate: "runs on this computer", "models that run here", "Run a cycle now", "Run tests"),
  in shell commands and version numbers, and in GitHub's own terms. Code identifiers and persisted keys keep `run`.
- **D4:** the keeper's pause of a swarm is **Rest** and **Wake** ("Rest", "Rested · Wake"). Stop stays Stop. The
  Nanny's freeze keeps Resume (it is her review, not the keeper's rest), and the tour's Pause, a paused consolidation
  and a spend stop are not this and keep their words.

What the UI strings do today (audited, `values/*.xml`): no string says "breeding" (the hatching strings say hatched,
hatches, Nursery); no string uses "hive" for the workflow or "swarm" for the goal in a way that is plainly wrong. "Run"
was used as a noun for one execution of a swarm ("Stop run", "Past runs", "Run log"); the keeper's later ruling
(D3, above) replaced it with "swarm" everywhere in user text.

Settled earlier: the **keeper** is you; the **queen** is the planner that drafts a swarm for your approval. Settled
now: a **swarm** is the workflow (the saved definition and its plan), a **hive** is the goal the keeper wants achieved
(a swarm pursues it; a hive has many runs and a swarm can serve many hives), and a **run** is one execution of a swarm.
A GitHub Actions workflow keeps GitHub's word. Not yet done: the 47 "project" strings (a project is the hive, D17) and
the two places that still mix the words by design: the district (see above) and the A2A Agent Card's own descriptions,
which other programs read.

## Rules

- A **source** is where an agent's answers come from (OpenAI, a local CLI, a remote A2A agent). Other uses of the
  word stay unambiguous: an *execution source* is how a role runs (AI, GitHub Actions, JavaScript); a *repository*
  is never called a source; "source file" and "source run" mean the code and the run a trial was copied from.
- What waits on you is an **Ask**: a card in the world's stack, and a name in the mailbox's list. A message sent *to an
  agent* (Message agent, Send message) is a different thing and keeps its name.
- A **protocol term stays technical**: the A2A `provider` field, LLM provider ids, `ProviderCatalog` and the
  `provider:<id>` Agent Card skill tags are what other programs read. THREAT_MODEL, the architecture docs and
  PRIVACY's legal sense of "external provider" name the technical concept and keep the technical word.

`VocabularyInStringsTest` fails if a user-visible string resource uses one of the old words; its allowlist lists each
legitimate exception with the reason.
