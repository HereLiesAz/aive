# Consolidation plan: fewer surfaces, all of them in the world (2026-12-02)

> **Archive.** The plan that turned the app into one world with three forms. Built (0.91); kept as history. Names such as the Work panel and the gear were later replaced: Work became the Colony dialog, and Settings is the last item of the bottom rail. The current surfaces are in [Keepers-Room.md](../Keepers-Room.md).

The keeper: a number of screens can go, by putting them in the spatial UI as contextual dialogs, or by mixing their content with like content in other dialogs.

## What was there at the start (traced, not assumed; 2026-12-02 morning)

The old shell is already gone (commit 707c23e, 90 files). Settings, library, inbox, memory, store, roster and the Keeper's room are deleted from source. Production draws three things: the 3D world with its HUD, two MCP dialogs, and four Android dialogs.

Two kinds of leftovers matter:

- **Features with logic and no screen** (the problem the plan began with; every one now has a control in Settings, the Asks stack or a place). `App(...)` took about twenty parameters that nothing drew: Azphalt store, repository services and search, local-folder picker, distributed compute, crash reporting, remote access, a2a server, local planner, on-device small tasks, platform limits, code execution, setup secrets. Each platform still builds them.
- **Surfaces that are not in the world.** `McpConsentDialog` and `McpElicitationDialog` are Material `AlertDialog`s; the Android update and crash notices are `AlertDialog`s; the tour overlay (`TourOverlayHost`) is composed nowhere in production, though `App.kt` still starts a tutorial that draws nothing.

So consolidation is about where the returning features go, and about three dialog families that are not yet in the world.

## The rule

One host, three forms. Nothing is a screen.

1. **The log** (`WorldLog`): what was said. Lines only.
2. **Asks** (the card stack in `WorldPrompts`): what is waiting on a decision, a card each. The mailbox lists them.
3. **Place panels** (`WorldPlacePanel`): one panel at a time, opened from the rail of places along the bottom edge (Settings is its last item), drawn only when it has something to do.

A feature joins in the same change as its surface, and appears only where it applies (lessons.md: pertinent, always available).

## Target: five panels, one stack of asks

| Surface | Absorbs |
|---|---|
| **Colony: the creature card** | Inspector (done), the Overview, Memory (the role's lessons) and Steps (its tasks) sections, Condition bars, **Train** and **Assign work** as verbs on the card, role editing and the role's spend cap in its editing tab (they act on the selected creature). One card instead of Train panel + inspector + task views. |
| **Work panel** | Kept runs (done), plus per-run Continue, Re-run from a step, and Merge (the lineage picker and its two panels, today dead), plus **Orchestrate** (start a built-in or saved hive) and **Search** (a filter over runs, creatures and notes) as the panel's first line. Four proposed screens become one. |
| **Memory panel** | The note panel (live today) plus the bank choice and the habits that used to be three screens. Search finds notes. |
| **Evolve panel** | Lineage, improvement proposals and the hatched, unadopted children with their parents. **Breed** is folded in: adopting a child is the breeding act. One panel, not two places. |
| **Settings: behind the gear** | Sources (done) and, as sections of the same panel, in this order: **Tools** (MCP servers, the script sandbox, repository services and search, code execution), **This device** (local planner, on-device tasks, agent server, remote access, crash reporting, and the one-line platform limit where a build lacks a feature), **Other devices** (the compute pool, with its platform limit), then repository services folded into Tools or the place that uses them, and **Store** (a panel; Azphalt packages and add-ons). Platform limits are lines inside the section they limit, not a section of their own. A section is drawn only when the platform offers it. This takes the twenty parameters home. |
| **Asks** | Plan decision, queen takeover and suggestions (live), plus **MCP consent**, **MCP elicitation**, the spend-stop lift and the Android update and crash notices. Same card form, same stack. `AzphaltAlertDialog` goes. |

## Phases (each one a PR, each with its tests)

- **C1. Delete the dead (done 2026-12-02).** The orphans, none called in production: `CreatureEgg`, `BirthTransition`, `RunScars`, `RoamSite`, `RiggedCreatureSurface`, `AzphaltConfirm`, `FailureNotice`, `FailureText`, `PackedFailureText`, the dead `composeDrawsOverSpatialSurface` branches (it is true on every platform), `CreatureActionPills`, the unused `AzphaltTabs` family, the unused `ModalBottomSheet` imports, and the Gemini-bridge disclosure stubs. Smallest, safest, first. Lines out, no behaviour change.
- **C2. Asks absorb the dialogs (done 2026-12-02).** MCP consent and elicitation become cards in the stack; the Android update prompt and the crash notice become asks (`PlatformAsk`; the crash notice stays an ask because it is acknowledged and remembered). Then `AzphaltDialog.kt` has no callers and goes. Risk: the consent dialog blocks a tool call until answered, so the card must hold the run the same way and survive a layout change.
- **C3. Settings grows sections.** (Done; see Status. The sections ended up in the Evolve, Memory and Colony dialogs as well as Settings.) Tools first (it restores the missing MCP server management, the biggest functional hole), then Limits, This device, Store. Each section reuses the HUD controls (`HudSwitch`, `HudField`, `HudAction`); no new widgets.
- **C4. The card.** (Done: Overview / Steps / Role / Memory.) Tabs Overview / Train / Memory / Tasks as in the mockup, role editing, Capabilities (real measures only), Train and Assign as card verbs; the phone's bottom sheet. Train stays on the bar, and opens the card's verb, so the keeper's bar is unchanged.
- **C5. Work grows.** Continue, Re-run, Merge on a run row; Orchestrate and Search at the top. Search also filters the Memory panel.
- **C6. Evolve, with Breed inside it.** Needed a `WorkflowLibraryHost` wired in `App.kt`; it now is (done).
- **C7. The tour, hive-authored.** First run hands the swarm the objective to teach the keeper; its run is drawn in the world, the ring over real controls.
- **C8. The store, redesigned.** In the world; form to settle with the keeper.

C1 and C2 touch no feature and can start now. C3 to C6 each need the data they show to be real before they are drawn.

## Status (2026-12-02, end of day)

| Phase | State |
|---|---|
| C1 delete the dead | Done (#1146). |
| C2 Asks absorb the dialogs | Done (#1146). MCP consent, MCP elicitation, spend-stop lift, Android update and crash notices are cards. |
| C3 Settings sections | Done (#1147, #1148). Sources (with the global spend caps), Tools, Repositories, This device, Other devices. The Azphalt store moved to C8. |
| C4 the card | Done (#1147, #1148). Tabs Overview / Steps / Role, real measures only, phone sheet, role editing (instructions, preferred Source). Train stays a panel on the rail. The Memory tab (notes the creature wrote or was given) is in. The sheet has the mockup's drag handle (a peek; a drag or tap opens it). |
| C5 Work grows | Done. Search (runs; in the Memory place, notes), Merge, Orchestrate (the coding suite, the short film where the desktop can run it, and the keeper's saved hives, by name) and "Run again from here" on a finished step's card. Continue is implicit (a finished swarm's next feed continues it). |
| Bottom rail | Done (#1149). Places run along the bottom edge on every layout. The camera bar is behind a button; Mouse / Trackpad schemes (#1148). |
| C6 Evolve + Breed | Done. Evolve is on the rail while no starter is chosen (**Choose your first creature**), a hatched child or a proposal waits, and the card's Role tab gives an agent a creature (**Body**); **Adopt** enables a child, a proposal is adopted, dismissed, put back, or (a new template generation) put in use through `ImprovementAdoption`. |
| C7 hive-authored tutorial | Done. The first run offers, once, an Ask card ("New here?"); "Show me" feeds the swarm the goal of teaching the app, the tutorial layer the queen's hive writes starts as for any goal that asks to be taught, and `TourOverlayHost` is now composed in the world (it was composed nowhere), so the ring and card are drawn. |
| C8 the store | Done. A **Store** section of Settings (search workflow, role, model and language-model packages, read who signed one and what it asks, install; a package file the system hands over is prepared the same way; remove a workflow, role or model package, or a language model). |
| Repositories on a goal | Done. The **Repository** line under a first goal's field: search the connected services, or choose a folder. |

## Decisions (the keeper, 2026-12-02)

1. **The tour is not deleted and is not a fixed script.** The hive designs it, as the keeper's first run: the tutorial is a run the swarm authors for the keeper. So the ring-and-card overlay is the *presentation* of a hive-written tutorial, and the first-run launch (`App.kt`) must hand the swarm the objective "teach this keeper the app" and draw what it returns in the world. C7 becomes: first-run objective + a tutorial run drawn as Asks/log + the ring over real controls. The static `TourOverlayHost` is kept only as the ring/card renderer.
2. **Spend caps stay global (run and hourly) and live with the providers**, in Settings' Sources section: they are about what the Sources cost. (The keeper first said the creature's dialog; told the runtime has no per-role cap, only two global ones, the keeper chose to keep it global and put it with the providers, 2026-12-02.) The card's edit tab holds the role.
3. **Capabilities are real measures only**: bars for Echo and trophic reserve (0 to 100) where known, the role's authorities, needs and tool limits as plain lines; no level ("LV") and no invented scores.
3. **Evolve and Breed are one panel.**
4. **The Azphalt store is included and redesigned**, in the world, not as a screen. Its form is not decided (see below).

Not answered yet and therefore not planned: other devices/compute, company customization, chat bots, repository services.

## Not decided here

The graph icon, window controls: unchanged from `tasks/todo.md`.
