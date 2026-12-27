# Navigation map

The Aive is one screen, the 3D world. There are no screens, tabs, dialogs or pages to navigate between and no back stack. What can be reached is the world's HUD: a header (wordmark, a view button on the desktop window, the mailbox), a rail of places along the bottom edge on every layout (`HudPlace { Swarm, Train, Memory, Evolve }`, then Settings as its last item), and, over the world, the creature's card, one place panel at a time, and a stack of Asks. The machine-readable map is [`nav-graph.json`](nav-graph.json); `tools/navigation/check_navigation.py` (CI step "Verify navigation map") fails when an edge names a node that does not exist, a node cannot be reached from the start, or a capability names a Kotlin symbol that is no longer declared. A node that is planned and not built is listed under `meta.exempt` with its reason.

| Node | What it is | Reached by |
| --- | --- | --- |
| `app.start` | App launch: `App` draws the world and nothing around it | process start |
| `world.hive` | The hive: creatures, tissue, the memory network, the tardigrade clerks, the marks; the HUD's header, mailbox and camera controls | launch |
| `world.rail` | The rail of places: Swarm, Train, Memory, Evolve and Settings, each opening its own dialog; only those with something to do | drawn whenever there is somewhere else to go |
| `world.creature` | A creature's card: Overview, Steps, Role and Memory tabs; Run again from here and Assign work on Overview; Needs you under every tab | tapping a creature; bare ground lets it go |
| `world.memory` | The memory network and a spore's note, with links and backlinks | the Memory place; the Swarm place returns |
| `world.swarm` | Rows: Orchestrate, Merge, Past hives (open one, search past four), Still missing and re-plan, Repositories, Schedules, Artifacts | the Swarm place |
| `world.train` | One line for what the selected creature's role should get good at | the Train place, while an agent creature is selected |
| `world.evolve` | Evolve (Breed inside it): the ways into a model (Sources, Local agents, Tools, Remote agents, Store), with Decisions (rows for what waits to be adopted or used, the first creature, and the Queen's score); every section's first screen is rows, each a screen of its own | the Evolve place, drawn wherever the platform has places or settings to offer |
| `world.settings` | This device, Other devices, Chat bots, Traces, Entire, Setup file, Log (only what the platform offers; the other sections are in the Evolve, Memory and Swarm dialogs) | Settings on the rail |
| `world.prompts` | Feed the hive, the plan, the queen's suggestions, the Antagonist's takeover, rest, stop, lift the spend stop | drawn above the rail when there is something to decide |
| `world.asks` | MCP consent, MCP elicitation, the Android update and crash notices | a tool needs consent, or the platform has a notice |
| `world.log` | What the hive said: the keeper's prompts, the agents' words, what the app reports | the hive speaks |

The mailbox is not a node of its own: its badge counts what waits on the keeper (creatures, asks, the plan, the queen's cards), a tap on it opens the chat (if closed) filtered to what waits on the keeper, and a tap on the arrow at the chat's top left returns to the full chat. An agent's declarative question ([Agent-UI.md](Agent-UI.md)) makes its creature wait and is drawn as a card in the Asks stack (`AgentQuestionCards.kt`). The first-run offer is an Ask card (`tutorial-offer`), and the tutorial layer (`TourOverlayHost`, a ring round the real control and a card) is drawn over the world while a tutorial runs.

A feature that joins the world gets a node, and a capability naming the symbol that declares it, in the same change.

## Sections and pages

A dialog never stacks many controls in one scrolling list: it is a short index, one row per section (its title and a one-line status), and a row opens its own page holding only that section's controls, with a way back (`SectionMenu` in `SettingsPanel.kt`; the page's back button and a sweep to the right both return to the index). This is an overrulable default; the map below is where each existing control sits.

| Dialog | Sections (pages) |
|---|---|
| Swarm | Repositories, Schedules, Artifacts |
| Evolve | Sources, Local agents, Tools, Remote agents, Specialists, Store |
| Settings | This device (rows: Appearance; Models; Connections; Diagnostics and sharing), Other devices, Chat bots, Traces, Entire, Setup file, Log |
| Memory | Models (on-device models, Install and Remove); Engine for each stage; Recall and consolidation (rows: Writers name a pair; Idle creatures sort memory; Consolidation; How readily memory comes to mind); Habits (rows: Offers awaiting a decision, with Adopt, Dismiss and Undo; Formed habits; Replay; Formation; Procedures); Write and import (rows: Import chat history; Write a memory; Import one swarm memory; Bisociate; Themes your new notes may touch); Banks and history (rows: Which swarm to show; Widen a neighborhood, which asks first; Look at one memory, and the opened memory as a screen under it); Export and backup; Queue and work (rows: Consolidation; What the memory does on its own; What summarizing has cost; Memories delivered); Agents' notes (rows: what agents said, claims, objections, retention) |

**Memory is the one home for everything about memory.** Every control, setting, status and action about what the app remembers (the models that do it, the engine for each stage, recall and consolidation, habits and the offers made from them, writing and importing, banks and history, export and backup, the queue, what agents said and claimed) is a page of the Memory place and nowhere else. Elsewhere there is only a link: the creature card's Memory tab links each note to it; **Bisociate from here** on a memory note opens the Bisociate screen of its Write and import page (`WorldPlaceState.openMemory`, `Ref.MemorySection`, routed by `RefNavigator.memory`, the single source). A creature's card may show its own read-only memory status (its Memory tab lists the notes it read and wrote and links each to the note), and the log's Keep-it setting stays in Settings because it is about the chat, not memory. Evolve lists role proposals only; the habits it used to offer as steps moved to Memory › Habits › Offers awaiting a decision. This device holds the planner and small-task models, which plan and do small text tasks and are not memory.

A page is offered only where the platform has what it holds (the Memory pages other than Recall and consolidation and Agents' notes need the memory layer at hand). The index status is decided by pure functions in `SettingsSectionIndex.kt` (`modelsLine`, `enginesLine`, `heldLine`) and worded in `SettingsMemoryPages.kt`. There is no separate "Hosted model" page: choosing a hosted model is one of the engine choices on the Engine page.

## References

Any text that names something else in the app is a link to it: bold, a button, and it goes there. `Ref` (`References.kt`) says what is named (a creature, a memory note, a place), `RefNavigator` is the one router that decides where each kind goes, and `RefText` draws the words. A screen never routes a name itself. Wired so far: the mailbox's waiting creatures, the log's speaker, memory links and backlinks, the card's notes. Not yet linked, and some without a destination to go to: run ids, hive names, roles, store packages and publishers, tools, breadcrumb levels other than the Hive one (audit in the project files, `aive-links/audit.md`). The Hive crumb (`Ref.Hive`, `RefNavigator.home`) is the way back to the live run: it shuts the place panel, folds the chat tree back to the live node, leaves any earlier tick the run timeline is showing (`TimelineScrub.live`) and brings the camera to rest. While an earlier tick is shown, the trail says "viewing tick N of M" after the last crumb; there is no separate button for the way back.

The run timeline (`RunTimeline.kt`, `TimelineModel.kt`; Keepers-Room.md, "The timeline") is a thin rail down the right edge, under the breadcrumbs, oldest at the top. On a phone or tablet it ends at the top of the chat sheet and fades out behind it (`timelineBounds`: the prompts' height, `LocalHudBottomInset`, is the chat, the box and the rail of places); on a desktop window the chat is a column of its own, so it runs the whole edge from under the wordmark to above the toolbar. It is not drawn when less than 96dp is left.
