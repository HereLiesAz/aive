# The Aive for ChatGPT and OpenAI

Generated; do not edit by hand.

## What works today

- **Codex** (CLI, and the ChatGPT desktop app's Codex): fully local. Use `plugins/codex`.

## What does not work, and why

- **ChatGPT (web or app) cannot reach the `aive-mcp` bridge.** ChatGPT connects only to remote MCP servers over public HTTPS (Streamable HTTP or SSE). It cannot launch a local stdio server. The bridge is stdio only (`docs/MCP.md`, "Not done yet"), and The Aive has **no public hosting**: its control API listens on `127.0.0.1` only. So no ChatGPT MCP connector file is generated. This was checked against OpenAI's developer-mode and connector pages, whose menu names change between plans and dates.
- **A custom GPT's Actions** need an OpenAPI schema and a public HTTPS URL. `aive-collective.openapi.json` describes the two OpenAI-style routes (`/v1/models`, `/v1/chat/completions`) and nothing else. **It cannot be used as shipped**: the control API refuses any `Host` header that is not `127.0.0.1`, `localhost` or `[::1]`, and any request with an `Origin` header, so a plain tunnel is refused. Not run against ChatGPT.

## If the keeper chooses to try anyway

This is the keeper's own decision and risk. Putting the control API on a public URL exposes a bearer-token API that can read your hives and runs and start runs (not approve). Before doing so: use a tunnel that rewrites `Host` to `127.0.0.1`, restrict who can reach it, treat the token as a password, rotate it after testing (delete `~/.aive/control/control-token` and restart), and only route the two `/v1` paths, never `/control/v1`. Prefer to do nothing until a hosted, authenticated MCP transport exists.

## Not included (planned)

- **Role kits for vendor CLIs**: Written by the app itself (RoleKit, docs/Local-CLI-Agents.md); there is no MCP tool or CLI command to drive it from a host.
- **Query and edit memory**: The MCP bridge has no memory tool (docs/MCP.md lists none).
- **Schedule workflows; Store packages; repository work**: No MCP tool or control API route exists for these; hives made over MCP cannot hold repository operations.
