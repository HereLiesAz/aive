# Consolidation plan: fewer surfaces, all of them in the world (2026-12-02)

The keeper: a number of screens can go, by putting them in the spatial UI as contextual dialogs, or by mixing their content with like content in other dialogs.

## What is there now (traced, not assumed)

The old shell is already gone (commit 707c23e, 90 files). Settings, library, inbox, memory, store, roster and the Keeper's room are deleted from source. Production draws three things: the 3D world with its HUD, two MCP dialogs, and four Android dialogs.

Two kinds of leftovers matter:

- **Features with logic and no screen.** `App(...)` still takes about twenty parameters that nothing draws: Azphalt store, repository services and search, local-folder picker, distributed compute, crash reporting, remote access, a2a server, local planner, on-device small tasks, platform limits, code execution, setup secrets. Each platform still builds them. Nothing in the UI can add, edit or remove an MCP server.
- **Surfaces that are not in the world.** `McpConsentDialog` and `McpElicitationDialog` are Material `AlertDialog`s; the Android update and crash notices are `AlertDialog`s; the tour overlay (`TourOverlayHost`) is composed nowhere in production, though `App.kt` still starts a tutorial that draws nothing.

So consolidation is about where the returning features go, and about three dialog families that are not yet in the world.

## The rule

One host, three forms. Nothing is a screen.

1. **The log** (`WorldLog`): what was said. Lines only.
2. **Asks** (the card stack in `WorldPrompts`): what is waiting on a decision, a card each. The bell lists them.
3. **Place panels** (`WorldPlacePanel`): one panel at a time, opened from the bottom bar or the gear, drawn only when it has something to do.

A feature joins in the same change as its surface, and appears only where it applies (lessons.md: pertinent, always available).

## Target: five panels, one stack of asks

| Surface | Absorbs |
|---|---|
| **Colony: the creature card** | Inspector (done), the Overview, Memory (the role's lessons) and Steps (its tasks) sections, Condition bars, **Train** and **Assign work** as verbs on the card (they act on the selected creature). One card instead of Train panel + inspector + task views. |
| **Work panel** | Kept runs (done), plus per-run Continue, Re-run from a step, and Merge (the lineage picker and its two panels, today dead), plus **Orchestrate** (start a built-in or saved hive) and **Search** (a filter over runs, creatures and notes) as the panel's first line. Four proposed screens become one. |
| **Memory panel** | The note panel (live today) plus the bank choice and the habits that used to be three screens. Search finds notes. |
| **Evolve panel** | Lineage, improvement proposals and the hatched, unadopted children with their parents. **Breed** is folded in: adopting a child is the breeding act. One panel, not two places. |
| **Settings: behind the gear** | Sources (done) and, as sections of the same panel, in this order: **Tools** (MCP servers, the script sandbox, repository services and search, code execution), **Limits** (spend caps, platform limits), **This device** (local planner, on-device tasks, distributed compute, remote access, a2a server, crash reporting), **Store** (Azphalt packages and add-ons). A section is drawn only when the platform offers it. This takes the twenty parameters home. |
| **Asks** | Plan decision, queen takeover and suggestions (live), plus **MCP consent**, **MCP elicitation**, the spend-stop lift and the Android update and crash notices. Same card form, same stack. `AzphaltAlertDialog` goes. |

## Phases (each one a PR, each with its tests)

- **C1. Delete the dead.** The orphans, none called in production: `CreatureEgg`, `BirthTransition`, `RunScars`, `RoamSite`, `RiggedCreatureSurface`, `AzphaltConfirm`, `FailureNotice`, `FailureText`, `PackedFailureText`, the dead `composeDrawsOverSpatialSurface` branches (it is true on every platform), `CreatureActionPills`, the unused `AzphaltTabs` family, the unused `ModalBottomSheet` imports, and the Gemini-bridge disclosure stubs. Smallest, safest, first. Lines out, no behaviour change.
- **C2. Asks absorb the dialogs.** MCP consent and elicitation become cards in the stack; the Android update prompt and crash notice become an ask (update) and a log line (crash). Then `AzphaltDialog.kt` has no callers and goes. Risk: the consent dialog blocks a tool call until answered, so the card must hold the run the same way and survive a layout change.
- **C3. Settings grows sections.** Tools first (it restores the missing MCP server management, the biggest functional hole), then Limits, This device, Store. Each section reuses the HUD controls (`HudSwitch`, `HudField`, `HudAction`); no new widgets.
- **C4. The card.** Memory and Steps sections, Condition bars, Train and Assign as card verbs; the phone's bottom sheet. Train stays on the bar, and opens the card's verb, so the keeper's bar is unchanged.
- **C5. Work grows.** Continue, Re-run, Merge on a run row; Orchestrate and Search at the top. Search also filters the Memory panel.
- **C6. Evolve, with Breed inside it.** Needs a `WorkflowLibraryHost` wired in `App.kt` (it is built nowhere in production).
- **C7. The tour.** Decision below.

C1 and C2 touch no feature and can start now. C3 to C6 each need the data they show to be real before they are drawn.

## Decisions I need from the keeper

1. **The tour.** It starts and draws nothing. Bring it back (its ring and card in the world, over the Asks stack), or delete the tour and the tutorial it launches?
2. **Which deleted features return.** Settings, MCP servers and spend caps are assumed. Still open: add-ons and the Azphalt store, other devices and compute delegation, company customization, chat bots, repository services. Each is a section in Settings or nothing; say which to drop.
3. **Where agent editing lives.** The hive and role editor were deleted with the shell. Authoring is now one line (the feed) plus the swarm drafted from it. Is that the intended end state, or does editing a role return, and as a card section?
4. **Evolve and Breed as one panel** (proposed), or two.

## Not decided here

The graph icon, window controls: unchanged from `tasks/todo.md`.
