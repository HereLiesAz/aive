# Todo

The plan of the work in hand. Everything else that is open is in [the roadmap](../docs/roadmap.md), the one list. When a plan is done, its open lines go there and it is deleted from here; the changelog keeps what shipped.

## The roadmap, worked down (2026-12-30)

On `main`:

- [ ] See #2033 pass, the Rust check included (#2032 compiled; its stale tests are fixed there)
- [ ] Pass the live Android check (dispatched 2026-12-30, run 52738157452)

One branch each, reviewed and merged to `main` as it finishes; the tests run there:

- [x] Memory in Rust: bank size, the vector graph, measurements
- [x] Memory in Kotlin: passive memory in direct chats and the rest of section 2
- [x] World controls, part one (section 3)
- [x] World controls, part two (section 3)
- [x] Providers, the command line, role kits (section 4)
- [x] Security (section 5)
- [x] What the swarm learns (section 6)
- [x] Local models, desktop updates, platforms (sections 3 and 7)
- [x] More of the app in Rust (section 8)
- [x] Encrypted memory banks in git, for the Claude Code plugin (the other plugins stay on the roadmap)
- [x] Play bundle's manifest read; library reporting switched off
- [x] llama.cpp fetched by the desktop app
- [x] Several swarms live at once
- [x] What the swarm learns, part two: role, model, procedure and habit; the evaluation tasks; training a small model
- [x] Memory banks in git for the other plugins; the embedder's reference files
- [x] Relay host on the desktop, A2A server on Android, starting over the relay while the app is closed
- [x] Role kits for the rest: plugins on a phone, commands, hooks and servers
- [x] The ecology ledger: fever and crowded prompts
- [x] Rust tests that have not run on `main` since the memory rebuild, read against the code
- [ ] Every live swarm on the phone's surfaces, in Messages and in `follow`; swarms that go on when Android closes the screen
- [ ] Desktop swarms with the window closed
- [ ] The files a plugin bundles
- [ ] Roadmap, changelog and to-do page brought up to date
