# The Aive memory for ChatGPT

Generated; do not edit by hand.

**No connector is generated.** ChatGPT (web and app) reaches only remote MCP servers over public HTTPS. `aive-memory` is a local stdio server with local banks and no listener, by design: memory never leaves the computer. It does not reuse the opt-in remote-join listener of The Aive app, and it is not exposed through it.

What works: **Codex** (the ChatGPT desktop app's Codex and the CLI) uses `plugins/codex/memory`, with hooks. A hosted memory server would need its own authenticated HTTPS design and is not planned here.
