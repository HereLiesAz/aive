# The Memory Web

**As built**, but for the last section. The whole memory layer, drawn as a network in the 3D world and readable as linked notes, the way Obsidian reads a folder of markdown. It reads the shown run's bank (its own records and what it inherits); nothing in it is a second copy.

## What the keeper sees

- **The network in the world.** The Memory place on the rail (offered while a hive is on screen) flies the camera to the memory network. It is drawn as a thin, faintly glowing yellow web between the run's notes, drawn from the strongest 1,200 notes and the 3,000 strongest associations (`SPATIAL_MAX_SPORES`, `SPATIAL_MAX_ASSOCIATIONS`); a memory with more is drawn from its heaviest part and the part being looked at, its label says how many notes there are and how many of them are drawn, and every note is still in the bank. Up to the 6,000 largest have a place in the network (`SPATIAL_MEMORY_NODE_LIMIT`): one of these found by search is flown to and drawn even when it was not among the strongest. One beyond them is found and read all the same, without a place to fly to. The shape comes from a deterministic force layout of the real associations (`MemoryWebLayout`, via `projectSpatialMemory`); no link is invented from proximity. Small memory clerks collect a finished creature's spores or patrol the strands. The picture is an indication of the memory, not a readout of it.
- **A note, read.** Tapping a note rings it in the world and opens the note panel (`NotePanel`), which scrolls. It shows the note's family and kind, its title, its words, where it came from, its earlier wordings if it was reworded, then **Links** (what it points to, with the link's relation) and **Backlinks** (what points to it), 24 rows at a time. A row is a tap: it opens that note.
- **Finding a note.** A search line in the Memory place finds notes by their words (a title before a body, the weightier first) and opens one like a tapped note.

## What is in it

The bank's notes; the world draws the strongest and the export writes every one. The note panel names the family:

| Family | What it is |
| --- | --- |
| Source | Episodes and their sections: where memories came from |
| Context | Retained contexts |
| Keyword | Tags |
| Phrase | Phrases |
| Summary | Summaries and the summary tree's outlines |
| Category | Category and subject tags |
| Generalization | A memory consolidated from others (what it was `ConsolidatedFrom` is its links) |
| Contrast | Frames, variants (and the deliberations in banks from older releases) |
| Keeper | Memories the keeper wrote, and the episodes they came from |
| Habit | Habits and sequences the swarm's runs formed |
| Procedure | Procedures |

A note's size is its weight: salience, plus a little for each time it was recalled; for a habit, how often it was used. A link's width is its edge weight. A recall is not a link: it is saved with the session, and makes the memory bigger.

## Bridge cards

In the Memory place a temporary card floats across each gap in the network (at most three at once): two dense clusters (each at least four notes with a link or more per note, found by deterministic label propagation over links of 0.2 or more) with no link between them of 0.3 or more, or a stalled handoff (three round trips, no progress) between the notes two specialists touched. The card holds only that gap's controls: the key terms only one side has (a quick compare, by the clusters' heaviest notes), a choice of who owns the handoff (a stalled handoff's two specialists, else the run's), **Synthesize bridge** and **Dismiss**. Synthesize adds one link of 0.5 between the two heaviest notes (`MemoryLayerController.synthesizeBridge`; relation `AssociatedWith`, metadata `origin=bridge-card` and the chosen `owner`); it is the one kind of link between memories that is made by hand, and nothing is deleted, merged or deduplicated. The link is above the threshold, so the gap closes and the card dissolves; a dismissed card stays gone for as long as its gap does. Detection is Rust's and pure (`aive_memory::bridge`, exported as `web_bridges`, one call per change of the web or of a handoff, with the graph the hive already holds, never per node); the thresholds are `BridgeParams::default()`, defaults the keeper may overrule. Code: `BridgeCards.kt` (the layer and the card), `BridgeCardLogic.kt`, `memory/MemoryBridges.kt`.

Journal: every emitted card (kind `bridge.card.shown`: the gap with both sides' notes, terms, hubs and owners, the owners offered, the link weight and the world anchor, at the anchor's x and y) and every widget change (kinds `bridge.widget.owner`, `.synthesize`, `.dismiss`, `.dissolved`, payload the card id and what the widget became) is written to the shown run's journal as a UI-event record (`UiEventJournal`, `ApplicationRuntime.recordUiEvent`, reached through `LocalUiEventRecorder`), so the run can be replayed as the keeper saw it. A record the journal refuses is logged, never shown as a failure.

**A stalled handoff** is read from the notes the run's specialists sent each other (`BridgeHandoffs.kt`, from the `CognitiveEventLedger`). A note one way and a note back is one round trip. The count starts again when a task of either specialist is completed, or when one gives the other a verdict or a resolution. A side's notes are the memories its tasks were given and those made from its work. A pair whose sides share a note, or have a strong link already, gets no card. The ledger keeps the newest 200 events, so a very old exchange is not counted.

## Pin on touch

While a pointer or finger is down on a bridge card, focus is anywhere in it, or a note is ringed (the focus ring), the notes around it do not move: a new layout (a streamed card, the web growing) is applied to everything else, and the held notes keep where they stood on screen. The hold covers the card's two clusters with a margin, or, for a ringed note, the notes within 15% of the layout's radius of it. When the touch ends the held notes ease from where they stood to where the layout puts them over 400 ms (a smoothstep), and the one layout that was held back is applied after that. The arithmetic is Rust's and pure (`aive_memory::pin`: `hold`, `resolve`, `Pin::release`, `Pin::settled`; exported as `pin_hold` and `pin_resolve`, one call per layout, never per node); `SpatialPin.kt` keeps the state (`LayoutPin`) and `SpatialHiveField` applies it between the layout and the projection. Limits: the world surface reports a touch on a note only as a tap (it selects the note, which rings it, and that is what holds), and the ease is sampled when a layout is applied, not every frame, so a release with no layout waiting just lets go.

## Titles, writing and export

- **The list and the map.** The Memory place › Banks and history has **Every note** (the shown swarm's notes, the heaviest first) and **Map of the notes** (the heaviest 1,200 and the 3,000 strongest links between them, laid flat by the same layout the world uses: drag, pinch, tap). Both open the same note as the network and hold no copy (`MemoryWebPages.kt`).
- **Titles.** A note's title is the head of its words: the first non-blank line without its list or heading mark, cut at its first sentence end, never blank (the kind when there is nothing). It is also the note's file name in the Obsidian export, so it stays file-safe and unique.
- **Writing a memory.** `MemoryLayerController.bankKeeperMemory` banks the keeper's own text into the selected bank through the same queue and consolidation as a session, ahead of the backlog, so it becomes an ordinary memory (recalled and consolidated like any other; memories stay add-only). The world chat log banks what Settings › Log commits to it through it (`SpatialWorld`); Settings > Memory has a field and **Remember this** that bank text you write by hand through it (`SettingsMemoryWrite.kt`); it needs a swarm's bank to be selected, and says so when there is none.
- **Export to Obsidian.** `MemoryWebExport` (over the markdown Rust makes, `web_note_files`: `notes` and `markdown` in aive-memory `web`) writes the web as a folder of markdown notes: one `<title>.md` per memory with front matter (id, group, kind, size, sources), `[[links]]` and backlinks, into a new subfolder `Memory Web <UTC date and time>` of a folder chosen once (the artifact-folder service, kept under the key `memory-web`). It is a read-only copy: the bank stays the source of truth. It is offered as **Export as notes** in Settings › Memory; it is not offered on the web, which has no folder service.

## Code

`memory/MemoryWeb.kt` (the model's types; Rust builds it: `web_graph` for sleep's bounded graph, `web_hive` for the graph the world draws and what a run's tasks made, `web_note`, `web_search` and `web_titles` for a note when it is opened, looked for or named, `web_note_files` for the export), `memory/MemoryWebLayout.kt` (the layout's result types; the deterministic force layout with grid-based repulsion is Rust's, `web_layout`), `SpatialHiveScene.kt` (`projectSpatialMemory`) and `SpatialHiveField.kt` (reads `MemoryLayerController.hiveWebForRun`, draws the Memory place and the note panel), `MemoryWebViewLogic.kt` (`NotePanel`, the family colours), `MemoryWebExport.kt`.
