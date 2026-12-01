# The keeper's decisions

The Aive has one screen: the 3D world (`App.kt` draws `SpatialWorld` and nothing around it). There is no rail, no header, no pill toolbar, no settings room, no flowchart and no second view of the hive. The old shell is gone, by the keeper's ruling (2026-11-30): "absolutely nothing about the old UI should survive". What the keeper decides is asked in the world, beside what it is about.

## The world

A live swarm is the hive (`SpatialHiveScreen.kt`, `SpatialHiveField.kt`): creatures, the tissue between them, the memory network over the north pole, and, far out and out of focus, a biosphere of decorative cells with motes drifting between them. It is the colony prototype's look: teal water and fog, three coloured lights, axons with fibres and a web, and veins of light in the nucleus.

**The HUD.** A thin layer over the world, from the concept art, in two layouts. The desktop window gets the **workspace**: the wordmark and the places (Colony, Memory) along the top, a rail of verbs on the left, an inspector on the right for the selected creature (its state, what it is doing, how many are linked to it, and Approve, Send the plan back, Retry or Stop when it waits on you), and a toolbar at the bottom (fit the colony, pan, orbit, zoom out, zoom in, a zoom slider, and Balanced or Cinematic). A phone, a tablet and the web get the **immersive** layout: the wordmark, a breadcrumb (Hive › Colony › the selected creature), a run of round buttons down the left, the creature's own card beside it, a bar of places along the bottom on a phone, and hints for orbit, pan and zoom. Both name the creatures on the world and the memory (with its note count), and draw a small view of where you are looking from. Only what has something behind it works: Search, the bell, Settings, Work, Evolve, Breed, Train, Orchestrate and Tasks are drawn dimmed and do nothing yet. On the web, where the HUD cannot be drawn over the world, the earlier row of buttons above it is shown instead.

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

The screens that carried these are removed with the shell, and come back, if they do, inside the world: connecting a Source or a repository, the spend limits and the queen's level, the swarm library and schedules, breeds and the store, the memory settings, the run's Story and log, the setup file, the Nanny's inbox and editing a swarm by hand. A Source that needs no key (the free ones) still starts a swarm; one that needs a key cannot be connected from the app until that is rebuilt in the world.

HUD concept mockups: [references/hud/](references/README.md).
