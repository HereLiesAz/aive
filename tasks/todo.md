# Todo

The plan of the work in hand. Everything else that is open is in [the roadmap](../docs/roadmap.md), the one list. When a plan is done, its open lines go there and it is deleted from here; the changelog keeps what shipped.

## The roadmap, worked down (2026-12-30)

On `main`:

- [ ] See #2028 compile and pass, the Rust check included (its eight failures are fixed in #2029; the Rust check failed again there, its log is awaited)
- [ ] Pass the live Android check (its packaging fault is fixed in #2029; dispatch it again after that merges)

One branch each, reviewed and merged to `main` as it finishes; the tests run there:

- [x] Memory in Rust: bank size, the vector graph, measurements
- [x] Memory in Kotlin: passive memory in direct chats and the rest of section 2
- [x] World controls, part one (section 3)
- [x] World controls, part two (section 3)
- [ ] Providers, the command line, role kits (section 4)
- [x] Security (section 5)
- [x] What the swarm learns (section 6)
- [ ] Local models, desktop updates, platforms (sections 3 and 7)
- [x] More of the app in Rust (section 8)
- [x] Encrypted memory banks in git, for the Claude Code plugin (the other plugins stay on the roadmap)
- [x] Play bundle's manifest read; library reporting switched off
- [ ] Several swarms live at once, after the others are in
- [ ] Roadmap, changelog and to-do page brought up to date
