# The Aive for ChatGPT and OpenAI

Generated; do not edit by hand.

## What works today

- **Codex** (CLI, and the ChatGPT desktop app's Codex): fully local. Use `plugins/codex`.

## What does not work, and why

- **ChatGPT (web or app) reaches the `aive-mcp` bridge only at a public address of your own.** It connects only to remote MCP servers over public HTTPS. With a token you set and a public host you run, `aive-mcp --http --public-url` answers it, with a sign-in page of its own (`docs/MCP.md`, "A public address, for ChatGPT"). The Aive hosts nothing for you, so no connector file is generated. Not run against ChatGPT.
- **A custom GPT's Actions** need an OpenAPI schema and a public HTTPS URL. `aive-collective.openapi.json` describes the two OpenAI-style routes (`/v1/models`, `/v1/chat/completions`) and nothing else. **It cannot be used as shipped**: the control API refuses any `Host` header that is not `127.0.0.1`, `localhost` or `[::1]`, and any request with an `Origin` header, so a plain tunnel is refused. Not run against ChatGPT.

## If the keeper chooses to try anyway

This is the keeper's own decision and risk. Putting the control API on a public URL exposes a bearer-token API that can read your hives and runs and start runs (not approve). Before doing so: use a tunnel that rewrites `Host` to `127.0.0.1`, restrict who can reach it, treat the token as a password, rotate it after testing (delete `~/.aive/control/control-token` and restart), and only route the two `/v1` paths, never `/control/v1`. Prefer the MCP address above.
