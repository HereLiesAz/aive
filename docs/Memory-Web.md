# The Memory Web

The whole memory layer, drawn as a network in the 3D world and readable as linked notes, the way Obsidian reads a folder of markdown. It reads the shown run's bank (its own records and what it inherits); nothing in it is a second copy.

The Memory Web used to be a screen: a 2D mind map with pan, zoom, Fit and a filter, a Notes list, a form to write a memory, and an Obsidian export. The screen was deleted with the rest of the old Memory destination (consolidation C1). What survives is below; what does not is under "Not built".

## What the keeper sees

- **The network in the world.** The Memory place on the rail (offered while a hive is on screen) flies the camera to the memory network. It is drawn as a thin, faintly glowing yellow web between the run's notes, drawn from the strongest 1,200 notes and the 3,000 strongest associations (`SPATIAL_MAX_SPORES`, `SPATIAL_MAX_ASSOCIATIONS`); a memory with more is drawn from its heaviest part, and every note is still in the bank. The shape comes from a deterministic force layout of the real associations (`MemoryWebLayout`, via `projectSpatialMemory`); no link is invented from proximity. Small memory clerks collect a finished creature's spores or patrol the strands. The picture is an indication of the memory, not a readout of it.
- **A note, read.** Tapping a note rings it in the world and opens the note panel (`NotePanel`): floating in the HUD's glass at the right of a desktop window, a sheet over the rail elsewhere, at most 460dp tall, scrolling past that. It shows the note's family and kind, its title, its words, up to six lines of where it came from, then **Links** (what it points to, with the link's relation) and **Backlinks** (what points to it), each up to 24 rows. A row is a tap: it opens that note.

## What is in it

Everything the layer holds, none held back. The note panel names the family:

| Family | What it is |
| --- | --- |
| Source | Episodes and their sections: where memories came from |
| Context | Retained contexts |
| Keyword | Noun and verb tags |
| Phrase | Phrases |
| Summary | Summaries, the summary tree's outlines and the pair summaries on links |
| Category | Category and subject tags |
| Generalization | A memory condensed from others (what it was `CondensedFrom` is its links) |
| Contrast | Frames, variants (and the deliberations older banks hold) |
| Keeper | Memories the keeper wrote, and the episodes they came from |
| Habit | Habits and sequences the swarm's runs formed |
| Procedure | Procedures |

A note's size is its weight: salience, plus a little for each time it was recalled; for a habit, how often it was used. A link's width is its edge weight. A recall is not itself a link: it is saved with the session, and when that session is consolidated the memories it produced are linked to what it recalled (an access event), which makes the memory bigger; memories recalled together get linked too.

## Not built

- **Titles and pair summaries.** A note's title is the head of its words: the first non-blank line without its list or heading mark, cut at its first sentence end, never blank (the kind when there is nothing). A pair summary is titled from its summary, not from its `A:` label or the "same question" header. The title is also the note's file name in the Obsidian export, so it stays file-safe and unique. A pair summary is *shown* without repeating itself: when side B says nothing side A has not (two identical memories, or one inside the other) the sentences appear once; when only some repeat, B keeps its own. Only the shown text changes (`pair_display` in `web.rs`); the stored summary and both memories are untouched.
- **The 2D map and the Notes list**, with fit, filter, zoom buttons and a heaviest-first list of every memory. The 3D network and the note panel replace them; in the Memory place a search line finds notes by their words (a title before a body, the weightier first) and opens one like a tapped note.
- **Writing a memory.** `MemoryLayerController.bankKeeperMemory` banks the keeper's own text into the selected bank through the same queue and consolidation as an agent's deliberate note, so it becomes an ordinary memory (recalled, linked and condensed like any other; memories stay add-only). The world chat log banks what Settings › Log commits to it through it (`SpatialWorld`); Settings > Memory has a field and **Remember this** that bank text you write by hand through it (`SettingsMemoryWrite.kt`); it needs a swarm's bank to be selected, and says so when there is none.
- **Open in Obsidian.** `MemoryWebExport` (over the markdown Rust makes, `web_note_files`: `notes` and `markdown` in aive-memory `web`) writes the web as a folder of markdown notes: one `<title>.md` per memory with front matter (id, group, kind, size, sources), `[[links]]` and backlinks, into a new subfolder `Memory Web <UTC date and time>` of a folder chosen once (the artifact-folder service, kept under the key `memory-web`). It is a read-only copy: the bank stays the source of truth. It is tested (`MemoryWebExportTest`) and offered as **Export as notes** in Settings › Memory; it is not offered on the web, which has no folder service.

## Code

`memory/MemoryWeb.kt` (the model's types; Rust builds it: `web_graph` for sleep's bounded graph, `web_hive` for the hive's whole graph, bounded graph and notes in one call, `web_note_files` for the export, see `memory/NativeAssociation.kt`), `memory/MemoryWebLayout.kt` (the layout's result types; the deterministic force layout with grid-based repulsion is Rust's, `web_layout`), `SpatialHiveScene.kt` (`projectSpatialMemory`) and `SpatialHiveField.kt` (reads `MemoryLayerController.hiveWebForRun`, draws the Memory place and the note panel), `MemoryWebViewLogic.kt` (`NotePanel`, the family colours), `MemoryWebExport.kt`.
