# Breed names: proposal (not shipped)

Today a breed is named `Genus NNN` (`breeds.py:49`), and 52 breeds share 14 genera, so removing the number alone would leave up to ten identical names (Favilla x10, Sanguina x8). Proposed: 52 unique names; the genus stays as a smaller family label (`genus` field unchanged). Ids are unchanged, so purchases and saved hives are unaffected.

| Breed id | Proposed name |
| --- | --- |
| `architect` | Vaulted Hush |
| `feedback-listener` | Ear to the Wall |
| `monitoring-sentinel` | Unblinking |
| `compliance-officer` | Small Print |
| `migration-engineer` | Long Haul |
| `ml-engineer` | Ghost in the Gradient |
| `system-maintainer` | Night Mechanic |
| `knowledge-keeper-sheet-2-variant` | Dusk Archivist |
| `resource-manager-sheet-3-variant` | Lean Ledger |
| `data-miner-sheet-1-variant-1` | Deep Seam |
| `translator-sheet-1-variant` | Borrowed Tongue |
| `scheduler-sheet-2-variant` | Hourglass |
| `documenter` | Quiet Scribe |
| `decision-helper` | Coin Without a Face |
| `scheduler-sheet-3-variant` | Late Bell |
| `strategy-scout` | Far Lantern |
| `database-administrator` | Cellar Keeper |
| `site-reliability-engineer` | Stubborn Light |
| `support-agent` | Open Door |
| `guardian` | Frostwarden |
| `network-engineer` | Web of Wire |
| `creative-synthesizer` | Prism Eater |
| `communicator` | Velvet Static |
| `simulator` | Dream of Dying Suns |
| `ux-designer` | Soft Hand |
| `pattern-seer` | Third Eye Open |
| `integrator` | Stitch in the Dark |
| `security-analyst` | Lockpick's Regret |
| `deployment-pilot` | Last Ferry |
| `idea-catalyst-2` | Spark in a Jar |
| `threat-modeler` | Worst Case |
| `business-analyst` | Ledger Moth |
| `optimizer-sheet-2-variant` | Trim |
| `flow-director` | Current Reader |
| `optimizer-sheet-3-variant` | Razor Tide |
| `sustainability-advocate` | Slow Green |
| `legal-counsel` | Fine Print Saint |
| `pattern-seeker-sheet-1-variant` | Tide Reader |
| `connector-sheet-1-variant` | Bridge Under Rain |
| `quality-guardian` | Gatekeeper's Frown |
| `documentation-specialist` | Footnote Hermit |
| `systems-analyst` | Clockwork Oracle |
| `test-automation-engineer` | Tireless Skeptic |
| `data-scientist` | Salt and Signal |
| `knowledge-keeper-sheet-1-variant` | Candle Archivist |
| `data-miner-sheet-3-variant` | Black Vein |
| `test-explorer` | Edge Walker |
| `feedback-collector` | Whisper Net |
| `process-mapper` | Thread Cartographer |
| `build-engineer` | Anvil |
| `observability-engineer` | All-Seeing Lamp |
| `content-strategist` | Crown of Quills |

Applying them means: `tools/creature-genome/breeds.py` takes names from a checked-in `breed_names.json` instead of `genus + number`; `breeds.json` is regenerated; any test that asserts a `Genus NNN` name is updated. The lottery tier lists in `breeds.json` also carry names and are regenerated from the same table.
