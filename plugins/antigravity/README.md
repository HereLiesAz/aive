# The Aive for Antigravity (agy CLI, app, IDE)

Generated; do not edit by hand.

## The bridge

These files expect the `aive-mcp` launcher on your PATH. Build it with `./gradlew :mcpBridge:installDist`; it is at `mcpBridge/build/install/aive-mcp/bin/aive-mcp`. Or edit the `command` to its full path. The Aive must be running with `AIVE_CONTROL_API=on` (or `aive serve`). On the same computer nothing else is needed: the bridge finds the app from `~/.aive/control/control.json`. Optional: `AIVE_CONTROL_URL` and `AIVE_CONTROL_TOKEN_FILE`. Never paste a token into any file here.

## Install

1. MCP: merge `mcp_config.json` into `~/.gemini/config/mcp_config.json` (all projects) or `<workspace>/.agents/mcp_config.json` (one workspace). Or run `agy mcp add`. Open `/mcp` to check.
2. Skills: copy the folders in `skills/` into `~/.gemini/config/skills/` (global) or `<workspace>/.agents/skills/`. Check with `/skills list`.

Antigravity does not document variable substitution in `mcp_config.json`, so none is used; the file holds no token. Antigravity's plugin manifest format was not documented where it could be read, so **no plugin package is generated**; skills and MCP are. Workflows: format not found, nothing generated. Not run: no Antigravity session loaded these.

## Not included (planned)

- **Role kits for vendor CLIs**: Written by the app itself (RoleKit, docs/Local-CLI-Agents.md); there is no MCP tool or CLI command to drive it from a host.
- **Query and edit memory**: The MCP bridge has no memory tool (docs/MCP.md lists none).
- **Schedule workflows; Store packages; repository work**: No MCP tool or control API route exists for these; hives made over MCP cannot hold repository operations.
