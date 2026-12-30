# Vocabulary

The words the app shows you are not always the words the code uses. This page maps one to the other, so the world, a
doc and a source file can be matched. Change a word on the screen here first; code identifiers, persisted keys and
protocol fields do not follow it.

| The app says | The code and technical docs say | Where you meet it |
| --- | --- | --- |
| **Nanny** | Hall Monitor (`HallMonitorRole`, `HallMonitorGovernanceService`, the `hall-monitor` role id) | The role that watches the swarm's efficiency and can pause the hive for your review. |
| **Swarm** | workflow (`WorkflowDefinition` for the saved plan, `WorkflowRun` for one execution; `workflow` in code, files and persisted keys) | The queen, her creatures and the strands between them, saved or working. |
| **Hive** | the goal (`Project` and the objective) | What you want done: the breadcrumb's **Hive**, the feed. A hive can have many swarms, and a swarm can serve many hives. |
| **Start** / **Continue** | launch (`hive_feed_launch`, `hive_feed_continue`, `onLaunchWorkflow`) | The feed's button: **Start** for a new swarm, **Continue** over a finished one. |
| **Approve** / **Do not start** | `plan_decision_start`, `plan_decision_decline` | The plan card. |
| **Rest** / **Wake** | your pause of a swarm (`keeperPause`, `hive_pause_run`, `hive_resume_run`) | **Rest** beside Stop; the button then reads **Rested · Wake**. The Nanny's freeze (it ends once you have answered her report and the queen has read it) and a spend stop are different things and keep their words. |
| **Alert** | what waits on the keeper (`creatureNeedsYou`, `WorldMailbox.waiting`) | The mailbox's filter, a creature's card and a swarm that awaits you. |
| **Antagonist** | `AntagonistWatch`, `AntagonistTakeover`, `RoleTakeover` | The required agent beside the queen that challenges unasked and may plead to take over one role; its takeover ask is a card in the chat. |
| **Tardigrade** | memory clerk (`MemoryFlights.kt`, the local memory-clerk models) | The water bears that walk the memory network and collect a finished creature's spores. |
| **Queen** | the built-in orchestrator role (id and stored name `orchestrator` / "Orchestrator", `domain/Roles.kt`) | Her creature in the world, its card and the log's captions. One mapping (`roleDisplayName`, `keeperName()` in `domain/RoleDisplayName.kt`) turns the stored name into Queen at display; saved data and logic keep the stored id. |
| **Integrity**, **Echo**, **Reserve**, **Budget left** | `CreatureNeeds` (`needs.integrity` and the rest) | The four measures on a creature's card. Never HP, never Mood. |
| **Your instructions** | `RoleDefinition.keeperInstructions` | Your own standing instructions on the creature card's **Role** tab (the queen's included), added to its prompt for every step of swarms that start afterwards. Distinct from the role's own text, which the Nanny may propose changes to, and from Memory, which is read-only. |
| **MCP servers** | MCP server (`mcp_*` keys) | Kept with its engineering name. Evolve > Tools. |
| **Sources** | provider (`ProviderCatalog`; the A2A `provider` field stays technical) | Evolve > Sources: where an agent's answers come from. |
| **Neighborhood** | `Project` | The app's word for a project (owner, 2026-12-20). A neighborhood can be widened to include another. |
| **Context** | a chat after processing (nearest code word `MemoryNodeKind.Context`) | The owner's word (2026-12-20): a chat once it has been processed: graphed, weighted, vectorized, and sliced into gists, phrases and keywords. |
| **Memories** | the bank's content (`MemoryNode`, `MemoryStore`, the memory bank) | The owner's word (2026-12-20): what the bank holds. It grows by blending context into it (a weighted fold) and it also blurs. Distinct from the **Memory** place on screen, which shows the whole memory layer. |
| **Rememories** | tags, summaries and larger collections made from the results (nearest code words `NounTag`, `VerbTag`, `Summary`, `Category`, `PairSummary`, recollections) | The owner's word (2026-12-20): the tags, summaries and larger (re)collections made from the results, graphed and vectorized so they can be linked; both the triggers that bring something back and what is brought back. |

**The memory words and the code's node kinds.** **Context**, **Memories** and **Rememories** do not map one to one onto
`MemoryNodeKind` (`Context`, `NounTag`, `VerbTag`, `Phrase`, `Summary`, `Category`, and the variant-register kinds). The
slices of a chat (gists, phrases, keywords) are `Context`, `Phrase` and tag nodes that belong to the owner's *context*;
the tags, summaries and categories made from them belong to *rememories*; *memories* is the bank as a whole and has no
single node kind.

These words are ruled but nothing in the world draws them: an unconnected remote A2A agent is an **Orphan** (`A2aDrifters`,
`DrifterTrouble`); anything above a neighborhood is the **District**; a Nanny recommendation tried on a copy is a
**Practice run on a copy**; a swarm the Nanny stopped for review is **Frozen** (`globalPause`). They stand if the feature
gets a surface.

## Swarm, hive, breeding and run

The owner's words: "swarm is both a noun and verb and to use it for more than one thing. Hive an overall swarm's goal,
where breeding are the goals within a swarm. Run is acceptable as a secondary word for the swarm verb form." And, on
breeding: "Where there are eggs hatching, that is breeding."

- **Swarm** is the workflow as a noun and the act of running it as a verb. It is one word for both, on purpose.
- The noun for ONE execution is also **swarm** ("It's a verb and a noun"), not "run". User text says "Stopping the swarm
  failed", "Past swarms", "Swarms can start again".
- **Run** stays only as a verb (execute or operate: "runs on this computer", "Run tests"), in shell commands and version
  numbers, and in GitHub's own terms. Code identifiers and persisted keys keep `run`.
- **Hive** is the overall goal of a swarm. Never the workflow.
- **Breeding** is the goals within a swarm: the part where eggs are hatching into creatures. It is the hatching phase
  inside a swarm, not the swarm and not the hive.

A GitHub Actions workflow keeps GitHub's word.

## You, not "keeper"

The person using the app is **you** (the owner's ruling, 2026-12-12). "Keeper" sounds like a role an agent takes. In
anything the person sees the app speaks in the second person ("Asks you", the chat log's speaker is **You**). In text
agents read it says **the user** ("The user answered your question", "Current user question"). Code names stay, because
saved data and wire formats use them: `keeperPause`, `keeperInstructions`, `keeperName()`, the `aive.keeper.v1` catalog
id, `WebGroup.Keeper` and its colour key, stored ids and session ids (`keeper:`, `:keeper`), setting keys
(`keeper.section`), the memory labels "Keeper question" (read back by `MemoryLayerController`) and "Keeper message", the
standing-instruction markers, and file names such as `Keepers-Room.md`. These docs say "the keeper" for the same person.

## Rules

- A **source** is where an agent's answers come from (OpenAI, a local CLI, a remote A2A agent). Other uses of the
  word stay unambiguous: an *execution source* is how a role runs (AI, GitHub Actions, JavaScript); a *repository*
  is never called a source; "source file" and "source run" mean the code and the run a trial was copied from.
- What waits on you is an **Ask**: a card in the chat, and a count on the mailbox. A message sent *to an
  agent* (Message agent, Send message) is a different thing and keeps its name.
- A **protocol term stays technical**: the A2A `provider` field, LLM provider ids, `ProviderCatalog` and the
  `provider:<id>` Agent Card skill tags are what other programs read. THREAT_MODEL, the architecture docs and
  PRIVACY's legal sense of "external provider" name the technical concept and keep the technical word.

`VocabularyInStringsTest` fails if a user-visible string resource uses a retired word; its allowlist gives the reason for
each exception.
