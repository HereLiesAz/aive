# Navigation map

The Aive is one screen, the 3D world. There is nothing to navigate between: no rail, no places, no back stack. The machine-readable map is [`nav-graph.json`](nav-graph.json); `tools/navigation/check_navigation.py` fails when an edge names a node that does not exist, a node cannot be reached from the start, or a capability names a Kotlin symbol that is no longer declared.

| Node | What it is | Reached by |
| --- | --- | --- |
| `app.start` | App launch: `App` draws the world and nothing around it | process start |
| `world.hive` | The hive: creatures, tissue, the memory network, the tardigrade clerks, the marks | launch |
| `world.creature` | A creature, with what it waits on beside it | tapping it; bare ground lets it go |
| `world.memory` | The memory network and a spore's note | the Memory button; the Colony button returns |
| `world.prompts` | What the keeper is asked: feed the hive, the plan, the queen's suggestions, the Antagonist's takeover, rest and stop | drawn under the world |
| `world.consent` | An agent asks to use a tool | when a tool needs the keeper's consent |

The old shell's 110 nodes (the rail's places, the Keeper's room, the swarm library, the flowchart, the store) are gone with it. A feature that returns inside the world joins this map with a node and a capability naming the symbol that declares it.
