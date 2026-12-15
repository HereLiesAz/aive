# The keeper's decisions

The Aive has one screen: the 3D world (`App.kt` draws `SpatialWorld`). There are no screens, tabs, dialogs or pages. The old shell (the Keeper's room, the swarm library, the flowchart, the store, the messages and memory screens, the launch form, the role editor) is gone, by the keeper's ruling (2026-11-30): "absolutely nothing about the old UI should survive". Everything the keeper decides or sets is asked in the world, in one of three forms (`tasks/consolidation-plan.md`):

1. **The log** (`WorldLog.kt`): what the hive said. Plain lines over the water, no card.
2. **Asks** (the card stack in `WorldPrompts.kt` and `WorldAsks.kt`): what waits on a decision, a card each. The **mailbox** (top right) counts what waits on an answer and opens a dialog of it and of every message said.
3. **Place panels** (`WorldPlaces.kt`): one at a time, from the rail along the bottom edge, whose last item is Settings. A place is drawn only while there is something to do in it.

The map of what can be reached is `docs/Navigation-Map.md`.

## The world

A live swarm is the hive (`SpatialHiveScreen.kt`, `SpatialHiveField.kt`): creatures, the tissue between them, the memory network over the north pole, and, far out and out of focus, a biosphere of decorative cells with motes drifting between them, and behind it a deep field of far cells in six hues and large soft bokeh discs, all heavily blurred. It is the colony prototype's look: teal water and fog, three coloured lights, axons with fibres and a web, and veins of light in the nucleus.

**The HUD** (`WorldHud.kt`) is a thin layer over the world, in the keeper's concept art's language: Azrienoch serifs, small capitals, hairline edges, panels in a frosted "HUD glass" (`HudCard`, `HudAction`, `HudField`, `HudSwitch`, `hudSerif`, `hudCaps`). Only what has something behind it is drawn; nothing is drawn dimmed.

- **Header.** The wordmark (and, on a wide window, the breadcrumb Hive › Colony › the selected creature), then at the right: the **view** button (the camera's controls, only when asked for; desktop window), and the **mailbox** (an envelope; its badge counts what waits on the keeper, its dialog lists the creatures and asks waiting and every message said, and a creature's name goes to that creature). Settings is not in the header: it is the last item on the bottom rail.
- **The rail of places.** Along the bottom edge on every layout: a line glyph over a word for each place, the one you are in underlined. The places are **Colony**, **Train**, **Memory**, **Evolve** and, at the right end, **Settings**. Each opens its own dialog over the world; only those with something to do are in the rail: Train while an agent creature is selected, Memory while a hive is on show or the platform has memory settings, Evolve always (it holds every way into a model). There is no Work place: what it held lives in the Colony's dialog. What the hive asks of the keeper stands above the rail.
- **The creature card.** Tapping a creature opens its card: at the right on a wide window, a sheet above the rail on a phone, tablet or the web, with a drag handle as in the mockup: shut it is a peek (the name, what it is, a chevron), and a drag up on the handle, or a tap, opens it to the whole card (it scrolls past 380dp), a drag down shuts it; a creature that waits on the keeper opens already, so what it asks is never hidden. Header (name, the task it holds), then tabs **Overview** / **Steps** / **Role** / **Memory**. Overview: State (the run's own status in words), Focus (its last progress message, only while it has one), Collaboration (how many are linked), and **Capabilities**, the real measures only: Integrity, Echo, Reserve and Budget left, each shown only when the run reported it (a measure nobody took is left out, never shown as zero), then the role's Authority, Needs, Tools and Prefers lines. There is no level and there are no invented scores. Steps appears once the step has something to say: attempt, tokens, artifacts. Memory appears only when the creature is linked to notes the memory network holds: the notes its finish released (**WROTE**) and the notes the packer delivered to its model as the provider reported them (**READ**), by the run's own records and nothing inferred; tapping one opens it in the note panel and takes the camera to it. Role appears for an agent role the keeper can edit: the keeper's standing instructions and the preferred Source (applies to runs that start after). Under the tabs: **Run again from here** on a completed or failed step in a finished run (`rerunFromTask`: a new run that keeps the other steps' results), and **Needs you** with Approve, Send the plan back, Retry or Stop when it waits on the keeper. While its step is running, the card also has **Assign work**: a field whose words go to the step's live session (a provider that takes no follow-up, such as a local CLI, refuses them and the app says so).
- **Before the first feeding** the HUD is the wordmark, the breadcrumb and a "Drag to orbit" hint, and the rail (which holds Settings, where the platform has any).

Both layouts name the creatures on the world and the memory (with its note count). There is no orientation globe.

**Controls.** Dragging orbits; right-drag, middle-drag or shift-drag pans. The **view** button opens the camera bar: fit, what a plain drag does (pan or orbit), zoom out and in, a zoom slider, **Balanced** or **Cinematic** (how much the world is built with: cinematic adds motes, tendrils and detail, for a device that can afford them) and the keeper's hand, **Mouse** or **Trackpad** (kept on this device; a wheel and two fingers both arrive as scrolls, so the app cannot tell them apart). Mouse: the wheel zooms. Trackpad: two-finger scroll orbits, shift pans, ctrl or a pinch zooms. On a touch screen: drag to orbit, pinch to zoom, two fingers to pan. With a keyboard: the arrow keys orbit, **+** and **-** zoom, **Tab** and **Shift+Tab** walk the creatures in turn, **Esc** lets go and hands the keyboard back. Tapping a creature rings it in yellow, brightens it (nothing else is dimmed) and opens its card; tapping bare ground lets it go. The Memory place swings the camera to the memory, Colony back to the creatures. The memory is a thin, faintly glowing yellow cloud of strands and drifting specks that makes a web in the shape of the real notes and the links between them; no spore is drawn, except those a clerk is carrying to collect, and a note you tap is ringed where it lies.

The hive's marks are drawn where they belong: a held output ringed in white, a fevered Echo wearing a dashed warm ring, a sick Echo's green glow on what it touches, and the Antagonist's case at the connecting tissue of the creature it attacks. The Antagonist is not in the world until the run records it at work: it appears at the connecting tissue it attacks, and has no tissue of its own, so nothing grows to it.

Where the device cannot draw the world (a headless desktop, a browser without WebGL2) a live hive says so in a plain message. There is no flat alternative.

## The chat and the mailbox

The chat is one scrollable transcript of everything the app has to say, oldest first, newest at the bottom (it follows the newest while you are at the bottom and stays where you scrolled to otherwise). It holds the keeper's own prompts (captioned YOU), what the agents say as they work, what they think (their reasoning, their steps, and the notes they pass one another: dim italic, captioned with the agent), what the app reports (a failed Source, the queen's words, and every entry the app's own journal records while the world is open: `tag: message`), and the cards that wait on an answer: the platform's asks, an MCP server's consent and question, an agent's question, the reviewed plan, the queen's takeover and suggestion cards, and **The queen is working**. It opens at most 60% of the room under the HUD's top tall; the handle on its top edge (drag it, or tap it to step up and, past the tallest, back down) settles it at 30%, 60% or 90% of that room, always leaving room beneath for the feed field, or Rest and Stop, and never reaching the wordmark and bell. When a window (Memory, a place, the queen's card) opens over it, the chat and the windows share the height above the controls: the larger is trimmed to one level (never below 120dp for the chat or 160dp for a window), so the chat shrinks to make room and takes the height back when the window closes. Thought is read from the session feeds (`SessionActivityFeeds`: this launch only, in memory); an agent's ordinary messages to the model stay out of them, as documented there. The log keeps up to a thousand lines. A failure is a line, with **Sources** beside it while Sources are the problem (it opens Evolve's dialog on them).

The **mailbox** is the envelope at the top right (in the live HUD and before anything runs). Its badge counts what waits on an answer (the same cards, and the creatures that wait on the keeper). Opening it lists those by name, and then every message said.

## What the keeper is asked (`WorldPrompts.kt`, `WorldAsks.kt`)

Drawn above the rail, only when there is something to decide, a card each:

- **Feed the hive.** When no swarm is running, a field and **Start** start a swarm from a typed objective; over a finished swarm the button says **Continue**. The plan card's button says **Approve**. Once one is sent, the field gives way to **The queen is working**, a card that says what she is doing (reading, looking for what could help, asking the planner) until the plan, or a failure, arrives. A first feeding can carry a repository: the **Repository** line under the field opens a chooser (search GitHub or GitLab where connected; **Choose a folder** where the platform has a folder picker), and the chosen one shows as `owner/name` with a way to drop it. Over a finished swarm the feed continues it (a finished swarm's next feed continues it).
- **The plan.** Before a swarm exists, the queen's plan and its review are shown with **Start** and **Decline**. The swarm does not exist until the keeper starts it.
- **The queen's suggestions.** **Go ahead** or **No thanks**; nothing changes until one is tapped.
- **The Antagonist's takeover.** When the Antagonist has argued that a role is incapable and asked to do its work for the rest of the swarm, the queen decides whether that is hers to grant or the keeper's. If it is the keeper's, it waits here: **Let it take over** or **No**. The gate cannot be delegated and is found again after a restart. One takeover per swarm, never carried to the next. The Antagonist then works within its own budget plus what is left of the role's.
- **Rest, Stop and the spend stop.** **Rest** keeps anything new from starting (the pill then reads **Rested · Wake**); **Stop** ends the swarm; **Lift the spend stop** appears when the run waits on a spend cap.
- **An MCP server asks.** To call a tool: **Allow for this swarm**, **Don't allow** or **Always allow**. For input: a form or a link, with **Send**, **Decline** and **Cancel**. The call holds until the card is answered, and the gates hold the question, so a layout change loses nothing.
- **The platform asks.** An Android update to install, a crash report that was sent (`PlatformAsk`).

An agent's own question (a choice, a confirmation, a short value) makes its creature wait on the keeper and is drawn as a card in this stack (`AgentQuestionCards.kt`, [Agent-UI.md](Agent-UI.md)); the keeper's answer goes back to the agent.
- **First run.** On a first run (nothing kept yet, not offered before) an Ask card, **New here?**, offers to teach the keeper. **Show me** feeds the swarm the goal "Show me how to use this app"; the tutorial layer the queen's hive writes then starts as for any goal that asks to be taught, and `TourOverlayHost` draws it over the world: a ring round the real control and a card beside it. **No, thanks** is remembered. The offer is made once.

## Place panels

- **Edit a hive copy**: Open the **Colony** dialog → **Orchestrate**, select a hive, then choose **Edit a copy**. Tap the creature that should wait, choose **Add prerequisite**, then tap the creature it should wait for. The preview shows which way work will flow. Inspect a strand on the creature or in its list to remove it. **Undo** is available until you save or cancel. Conditional triggers and human approvals are kept; changes that create a loop, disconnect a required input, or bypass approval are refused. **Save as new hive** adds a separate entry without starting it or changing an existing run.
- **Colony** (`WorkPanel`): the hives this keeper has run (the twelve newest), with how each stands; tap one to open it. A search line appears once there are more than four. In the Memory place a search line finds notes by their words and opens one. **Merge** (with two or more runs): pick runs, say what the merged hive should do, and it starts in the first run's project continuing from all of them. **Orchestrate**: the hives that come with the app (the coding suite, and the short film where the desktop can run it) and the ones the keeper saved, by name; pick one, say what it should do, and it starts (planned and reviewed first where it holds an Orchestrator, as any goal is). For the hive on show, **Still missing** lists what it still needs (what the queen or the Nanny found, and what you add), each with **Done** and **Drop**, and a line to name another.
- **Train** (`TrainPanel`): while an agent creature is selected, one line for what it should get good at, and a training swarm for its role starts.
- **Memory.** A note floats over the world in the HUD's glass (at the right of a desktop window, a sheet over the rail elsewhere, at most 460dp tall), with its links and backlinks as rows.
- **Evolve** (Breed is inside it: adopting a child is the breeding act): the dialog opens on the ways into a model, each its own screen (**Sources**, **Local agents**, **Tools**, **Remote agents**, **Store**), then what the colony hatched and proposed. A child that a finished run hatched waits unadopted (a disabled role with parents); each shows its name, who it came of (`Of Queen · Product Manager`), its description and what it holds (authority, tool limits), and one **Adopt**.

## Settings and the sections that moved out (`SettingsPanel.kt`)

Settings is not a catch-all. A dialog lists its sections as rows, and a row opens that section's own screen in place of the list (with a way back); nothing unfolds under a row. Each section is drawn only where the platform offers it, and each lives in the dialog of the place it belongs to:

- **Settings** (the gear at the right end of the rail): This device, Other devices, Chat bots, Traces, Entire, Setup file.
- **Evolve:** Sources, Local agents, Tools, Remote agents, Store. It opens on Sources when a launch failed with them, and on Store when a package file waits.
- **Memory:** Memory.
- **Colony:** Repositories, Schedules, Artifacts.
- **The queen's own options** (how much she says) are on her card: tap her, before a hive runs or as the live nucleus.

- **Sources:** the providers in three tabs, **Enabled** (linked and on), **Saved** (linked, switched off) and **Available** (not set up; **Add my own endpoint** is here): (connect a free Source, paste or replace a key, switch one off and on, disconnect it), **Add my own endpoint** (a model you run or reach at an address: Ollama, LM Studio, a server on your network, any OpenAI-compatible service; a name, an address, the model, and a key if it asks), and the global spend caps per run and per hour. A Source that needs no key still starts a swarm.
- **Tools:** MCP servers (add by registry search, address or command; check; always allow or ask each swarm; remove), the script sandbox and the research switches.
- **Repositories:** the token for repository services.
- **This device:** the local planner, local orchestration specialists, on-device small tasks, the agent server (A2A, with a token and a LAN allowlist), remote access, crash reports, and one line for each limit this platform has.
- **Other devices:** the compute pool: relay, pool, device name, tokens, sharing, enrolled nodes, leave pool.
- **The queen (on her card):** how much she says while a swarm runs: **Quiet** (what needs you, why a swarm stopped, what she and the Nanny noticed, her suggestions, one note at the end) or **Helpful** (also one living line on progress and a digest of what waits). Kept on this device; applies at her next note.
- **Schedules:** hives set to run by themselves: a list with on/off, **Run now** and **Remove**, and **Schedule a hive** (a hive, what it should work on, hourly / daily / weekly and the hour). New ones are off; turning one on re-reads the hive and says why if it may not be scheduled. The ticker runs while the app is open.
- **Remote agents:** let a remote A2A agent in by address (and token): its card is read first.
- **Chat bots:** Telegram and Discord on the desktop: token, Listen, the pairing code, Unpair, Forget token.
- **Memory:** **Remember** and **Pause consolidation**, then what is held and the controls over it (`SettingsMemory.kt`). **Choose what to forget** lists the newest sessions and notes, newest first, each with **Forget** and a yes. **Clear all memory** erases every swarm's bank, after a yes. **Export as notes** (an Obsidian-style folder) and **Export as one file** (JSON) write plain copies into a folder you choose. **Raw history** keeps everything by default; 30 days, 90 days or a year removes older raw text, after saying how many sessions lose theirs now and a yes. **Back up now** and **Restore from a file** seal and open a `.aive-memory` file under a passphrase you type; the file goes wherever you save it. Google Drive, Dropbox and servers of your own are not built yet. The controls show even while Remember is off. Below them (`MemoryModelsPanel.kt`): **On-device models** lists the embedder with Install and Remove (installing it turns on the neural embedding space), and the eight generative clerks as not released yet; **Engine for each stage** chooses plain code, an on-device model or a hosted model per stage and says why a stage fell back; **Consolidation settings** (tries, items and characters per packet, similarity to condense, memories condensed together) change by bounded steps; **How readily memory comes to mind** sets the default attention level for this launch; **Raw history for one neighborhood** overrides the setting above for one neighborhood. The web has no on-device models, so it offers none.
- **Artifacts:** a folder for the open project's artifacts, and saving them as they are made (where the platform has a folder picker).
- **Traces:** the OpenTelemetry collector (address, headers), **Send traces** and **Include what was said**; off until given an address.
- **Entire:** the `entire` command's version, sign in, **Record runs** (desktop).
- **Local agents:** **Use my subscriptions first** (work goes to the agents turned on here, then free Sources, before any key that bills every call) and **Allow Sources that bill every call**; then the vendors' command-line agents this computer can drive: Install, switch, Test, key variable, project settings.
- **Store:** the Azphalt packages (workflow, role, model and language model): search, read who signed a package and what it asks for, install, and remove a workflow or role package (its hives go, its roles stay) or a model (see [Workflow add-ons](architecture/ADDONS.md)). A language model says who runs it and what they do with prompts before it is added, and takes its key under Sources. Offered where the app has a store service; a package file the system hands over opens the panel on it.
- **Setup file:** export your sources, hives, roles and settings to one file sealed under a passphrase, or import one (a wrong passphrase changes nothing; a held pairing move waits for a tap).

## Memory and the tardigrades

Memory is a network of spores and hyphae. Small tardigrade clerks tend it: they walk slowly up and down the strands, and fetch the spores of a creature that has just finished. The renderer plays both animations itself from the clock (`MemoryFlights.kt`). With reduced motion nothing animates.

## Not built yet

- A breed's body in the 3D world: the stable's 2D bodies are drawn in the Evolve picker and on the card's Role tab, not on the creatures in the world.
- The offsets and triggers of a schedule, the engine choices of the memory layer (its retention choices are built, see Memory above), backing memory up to a cloud you pick, Entire's Clone, and a swarm card's share and import.

## HUD concept plates

The keeper's ten HUD mockups, kept in `references/hud/` in two sets of five. Both show the same world with the same quiet, serif-and-small-caps chrome; they are *in addition to* each other. Set A is the immersive family, set B the workspace family. By screen size: immersive on phones, tablets and the web; workspace in the desktop window. Both are built (`WorldHud.kt`), with one departure from the plates: the places run along a bottom rail on every layout, not along the top or down the left. The plates are a record of the concept, not of the current screen; what they show that is not built is listed at the end.

### Set A: immersive

![hud-concept-01](references/hud/hud-concept-01.webp)

**hud-concept-01** (landscape, 1672 × 941). Top left: the four-dot mark, `THE AIVE` in spaced capitals, then a breadcrumb `Hive › Colony › Weaver-3`. Top right: search, network, bell, gear. Left rail: a column of four round buttons hung from an arc (nodes, hourglass, layers, waves). The selected creature, **Weaver-3** (Integrator), is ringed by a thin circle with a leader line to its eye; a card to its right lists **Train…**, **Collaborate…**, **Evolve…**, **Memory…** with line icons. Other creatures are labelled by name and role on hairline leaders: Scout-7 (Explorer), Builder-4 (Systems), Archivist-2 (Memory). Bottom left: Orbit, Pan, Zoom with mouse glyphs, over a small orbit-ellipse gizmo; bottom right: a slider with stops **Breed / Train / Evolve**. The scene is a dense network of creatures joined by glowing pink-orange tissue, a lit queen cluster at upper centre.

![hud-concept-05](references/hud/hud-concept-05.webp)

**hud-concept-05** (landscape, 1672 × 941). The same chrome as 01 with a sparser scene and shallow focus: a huge blurred eye in the foreground left, Weaver-3 selected at centre with the same four-action card, Scout-7, Builder-4 and Archivist-2 labelled, the queen's glowing cells at centre.

![hud-concept-02](references/hud/hud-concept-02.webp)

**hud-concept-02** (portrait phone, 941 × 1672). Top: logo, a bell with an unread dot, search, network, gear; breadcrumb `Hive › Colony › Nucleus`. The **Nucleus** is labelled `Memory · Reasoning · Coordination`; Analyst-9 (Patterning), Weaver-3 (Integrator, ringed) and Archivist-2 (Memory) too. A vertical slider on the right edge and an orbit gizmo at lower left. Bottom: a tab bar of **Breed, Train, Evolve, Memory, Tasks** with line icons, and a home bar.

![hud-concept-03](references/hud/hud-concept-03.webp)

**hud-concept-03** (portrait tablet, 941 × 1672). Breadcrumb `Hive › Colony A › Nucleus` (the last item underlined). The left rail of four buttons hangs from an arc. A glowing queen at the top, Weaver-3 ringed at centre with a card to its right (Train…, Collaborate…, Evolve…, Memory…). Bottom left: Orbit, Pan, Zoom; bottom right: the Breed / Train / Evolve slider. A large soft creature fills the foreground left.

![hud-concept-04](references/hud/hud-concept-04.webp)

**hud-concept-04** (portrait phone, 941 × 1672). The rail is on the right. Weaver-3 (Integrator) is ringed at upper left; its card (Train…, Collaborate…, Evolve…, Memory…) sits at the bottom left beside a vertical hairline. Bottom bar: **Orbit, Pan, Zoom** as large touch glyphs; an orbit gizmo at lower right. The glowing queen sits mid-right.

### Set B: workspace

![hud-concept-b02](references/hud/hud-concept-b02.webp)

**hud-concept-b02** (desktop window, 1672 × 941). Title bar: `The Aive` in a large serif, a divider, then the places **COLONY** (underlined, current), MEMORY, WORK, EVOLVE in spaced capitals; at the right, search, a bell with an unread dot, gear, then window minimise, maximise and close. Left: a navigation rail with line icons and serif labels, **Explore** (current, on a soft highlight), Breed, Train, Orchestrate, Evolve. At the right a tall **glass card**, rounded, dark, hairline-edged: the creature's name (**Analyst**, `LV 6 · SPECIALIZED`) with a `…` menu; tabs OVERVIEW (underlined), TRAIN, MEMORY, TASKS; an italic serif description; rows State (a green dot, Active), Focus (a dropdown, Data Analysis), Collaboration (`4 linked ›`); a **Capabilities** list of four bars (Analysis 92%, Reasoning 87%, Synthesis 76%, Planning 68%); and an **Assign Work** button with a drop-down. The selected creature is ringed by a thin circle with two dots and a leader line to its label; others are labelled on leaders: Coordinator (LV 7 · LEARNING), **Colony Nucleus** (`CORE · 12.8 GB`), Memory Node (`SHARED · 3.2 GB`). Bottom left: an orbit sphere gizmo with a dot. Bottom centre: a floating glass toolbar, one pill with locate, pan, orbit (underlined, current), zoom out, zoom in and a zoom slider. Scene: dark teal water, many small bulb creatures on thin stalks, joined by translucent glass tubes that converge on a glowing orange-violet starburst nucleus, heavy blur and bokeh in the foreground.

![hud-concept-b03](references/hud/hud-concept-b03.webp)

**hud-concept-b03** (desktop window, 1672 × 941). The same chrome as b02, with the Analyst large and close at the right in an elongated pose, a wash of violet and blue hair streaming behind it, and the starburst nucleus left of centre, smaller than the Analyst. Labels: Analyst, Coordinator, Memory Node. A dark creature with a red eye fills the foreground left.

![hud-concept-b04](references/hud/hud-concept-b04.webp)

**hud-concept-b04** (desktop window, 1672 × 941). The same chrome. The Analyst is up and to the left, with long red and violet hair flowing up and back, a large red-ringed eye and a cluster of small glassy bulbs; its stalk sweeps down to the nucleus, which glows orange and pink at lower centre. Labels: Analyst, Strategist (LV 8 · PLANNING), Synthesizer (LV 6 · GENERATIVE), Coordinator, Memory Node.

![hud-concept-b05](references/hud/hud-concept-b05.webp)

**hud-concept-b05** (desktop window, 1672 × 941). The same chrome. The Analyst at centre, its big eye wet and orange-ringed, a fringe of red-violet hair; a long stalk curves down to the nucleus. A lumpy orange cluster with ring-shaped sockets at upper left; Coordinator and Memory Node labelled.

![hud-concept-b01](references/hud/hud-concept-b01.webp)

**hud-concept-b01** (phone, 863 × 1822). The workspace family on a phone. Top: `The Aive`, search, a bell with a dot, gear. The Analyst is ringed at upper centre with a leader line to its name (`LV 6 · SPECIALIZED`); Coordinator (`LV 7 · LEARNING`) and **Memory Node** (`SHARED · 3.2 GB`) on leaders. A "drag to orbit" hint with a hand glyph above a small orbit sphere at the right. A **bottom sheet** (a grabber, the creature's name and level, an italic description, a chevron). Bottom bar: **COLONY** (underlined), TRAIN, WORK, MEMORY, EVOLVE with line icons. The nucleus at the lower middle is a bright orange starburst from which translucent glass stalks run to every creature.

**What the plates show that is not built, and why.** The Capabilities bars (92%, 87%, 76%, 68%), the levels (`LV 6`) and the nucleus's size in GB are numbers nothing in the run records, so they are not drawn; the card's Capabilities are the real measures only. The card's Train…, Collaborate… and Evolve… entries, the Focus drop-down, the Breed / Train / Evolve slider and Tasks have no feature behind them as drawn (Train, Evolve and Orchestrate are places or dialogs reached from the rail, and **Assign work** is on the card while the step's session is live), so they are not drawn. Search, the graph button and the left rail of verbs are not drawn. Window controls (minimise, maximise, close) belong to the operating system's own title bar. The nucleus is a small luminous starburst where the links converge, not a large body: the queen's size follows it.
