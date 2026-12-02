# The keeper's decisions

The Aive has one screen: the 3D world (`App.kt` draws `SpatialWorld` and nothing around it). There is no rail, no header, no pill toolbar, no settings room, no flowchart and no second view of the hive. The old shell is gone, by the keeper's ruling (2026-11-30): "absolutely nothing about the old UI should survive". What the keeper decides is asked in the world, beside what it is about.

## The world

A live swarm is the hive (`SpatialHiveScreen.kt`, `SpatialHiveField.kt`): creatures, the tissue between them, the memory network over the north pole, and, far out and out of focus, a biosphere of decorative cells with motes drifting between them. It is the colony prototype's look: teal water and fog, three coloured lights, axons with fibres and a web, and veins of light in the nucleus.

**The HUD.** A thin layer over the world, from the concept art, in two layouts. The desktop window gets the **workspace**: the wordmark and the places (Colony, Memory) along the top, an inspector on the right for the selected creature (its state, what it is doing, how many are linked to it, and Approve, Send the plan back, Retry or Stop when it waits on you), and a toolbar at the bottom (fit the colony, pan, orbit, zoom out, zoom in, a zoom slider, and Balanced or Cinematic). A phone, a tablet and the web get the **immersive** layout: the wordmark, a breadcrumb (Hive › Colony › the selected creature), a run of round buttons down the left (Colony, Memory), the creature's own card beside it, a bar of places along the bottom on a phone, and hints for orbit, pan and zoom. Both name the creatures on the world and the memory (with its note count). Only what is pertinent is drawn: the bell appears while a creature waits on you, the gear where Sources can be kept, and nothing is drawn dimmed. There is no orientation globe. Before the first feeding the HUD is the name, the breadcrumb, the gear and a "Drag to orbit" hint. On the web, where the HUD cannot be drawn over the world, the earlier row of buttons above it is shown instead.

**Controls.** Drag to orbit, the wheel to zoom, shift-drag (or right-drag) to pan; the toolbar's pan and orbit buttons choose what a plain drag does. On a touch screen, drag to orbit, pinch to zoom, two fingers to pan. With a keyboard: the arrow keys orbit, **+** and **-** zoom, **Tab** and **Shift+Tab** walk the creatures in turn, **Esc** lets go and hands the keyboard back. **Colony** and **Memory** swing the camera between the creatures and the memory. **Balanced** and **Cinematic** choose how much the world is built with: cinematic adds motes, tendrils and detail, for a device that can afford them. Tapping a creature rings it in yellow, brightens it (nothing else is dimmed) and opens its card; tapping bare ground lets it go. The memory is a thin, faintly glowing yellow cloud of strands and drifting specks that makes a web in the shape of the real notes and the links between them; no spore is drawn, except those a clerk is carrying to collect, and a note you tap is ringed where it lies. The tour rings the creature it is teaching about.

The hive's marks are drawn where they belong: a held output ringed in white, a fevered Echo wearing a dashed warm ring, a sick Echo's green glow on what it touches, and the Antagonist's case at the connecting tissue of the creature it attacks. The Antagonist is not in the world until the run records it at work: it appears at the connecting tissue it attacks, and has no tissue of its own, so nothing grows to it.

Where the device cannot draw the world (a headless desktop, a browser without WebGL2) a live hive says so in a plain message. There is no flat alternative.

## What the keeper is asked (`WorldPrompts.kt`)

Drawn under the world, only when there is something to decide:

- **Feed the hive.** When no swarm is running, a field and **Work** start a swarm from a typed objective. Over a finished swarm it continues it.
- **The plan.** Before a swarm exists, the queen's plan and its review are shown with **Start** and **Decline**. The swarm does not exist until the keeper starts it.
- **The queen's suggestions.** **Go ahead** or **No thanks**; nothing changes until one is tapped.
- **The Antagonist's takeover.** When the Antagonist has argued that a role is incapable and asked to do its work for the rest of the swarm, the queen decides whether that is hers to grant or the keeper's. If it is the keeper's, it waits here: **Let it take over** or **No**. The gate cannot be delegated and is found again after a restart. One takeover per swarm, never carried to the next. The Antagonist then works within its own budget plus what is left of the role's.
- **Rest and Stop.** **Rest** keeps anything new from starting (the pill then reads **Rested · Wake**); **Stop** ends the swarm.
- **A tool asks for consent.** An agent that needs a tool the keeper has not allowed asks in a dialog (`McpConsentDialog.kt`, `McpElicitationDialog.kt`).

A creature waiting on the keeper (a plan or task to approve, an escalation) shows **Approve**, **Send the plan back**, **Retry** or **Stop** beside it.

## Memory and the tardigrades

Memory is a network of spores and hyphae. Small tardigrade clerks tend it: they walk slowly up and down the strands, and fetch the spores of a creature that has just finished. The renderer plays both animations itself from the clock (`MemoryFlights.kt`). With reduced motion nothing animates.

## What is not here yet

The screens that carried these are removed with the shell, and come back, if they do, inside the world: connecting a repository, the spend limits and the queen's level, the swarm library and schedules, breeds and the store, the memory settings, the run's Story and log, the setup file, the Nanny's inbox and editing a swarm by hand. Sources are back: the **Sources** pill beside Work opens a panel in the world (`SourcesPanel.kt`) to connect a free Source, paste or replace a key, switch a Source off and on, or disconnect it, and a failed launch's notice offers it as **Fix Sources**. A Source that needs no key (the free ones) still starts a swarm.

## HUD concept plates

The keeper's ten HUD mockups, kept in `references/hud/` in two sets of five. Both show the same world with the same quiet, serif-and-small-caps chrome; they are *in addition to* each other. Set A is the immersive family, set B the workspace family. By screen size: immersive on phones, tablets and the web; workspace in the desktop window. Both are built (`WorldHud.kt`); what the plates show that is not built, and why, is noted under each.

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

**What the plates show that is not built, and why.** The Capabilities bars (92%, 87%, 76%, 68%) and the nucleus's size in GB are numbers nothing in the run records, so they are not drawn. Assign Work, the Focus drop-down, and the Breed/Train/Orchestrate/Evolve entries have no feature behind them yet, so they are not drawn. Window controls (minimise, maximise, close) belong to the operating system's own title bar. The nucleus is a small luminous starburst where the links converge, not a large body: the queen's size follows it.
