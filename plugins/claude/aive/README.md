# The Aive for Claude Code

A Claude Code plugin: an MCP server (`aive`, the local bridge) and 11 skills. Generated; do not edit by hand.

## The bridge

These files expect the `aive-mcp` launcher on your PATH. Build it with `./gradlew :mcpBridge:installDist`; it is at `mcpBridge/build/install/aive-mcp/bin/aive-mcp`. Or edit the `command` to its full path. The Aive must be running with `AIVE_CONTROL_API=on` (or `aive serve`). On the same computer nothing else is needed: the bridge finds the app from `~/.aive/control/control.json`. Optional: `AIVE_CONTROL_URL` and `AIVE_CONTROL_TOKEN_FILE`. Never paste a token into any file here.

## Install

From a clone of this repository:

~~~bash
claude plugin marketplace add ./
claude plugin install aive@aive-hosts
~~~

Or try it without installing: `claude --plugin-dir plugins/claude/aive`. Check with `claude plugin validate plugins/claude/aive`.

## Skills

- `aive-colony-status`: Look at the colony
- `aive-author-hive`: Author a hive
- `aive-run-and-watch`: Run a hive and watch it
- `aive-approvals`: See what waits for the keeper
- `aive-ask-collective`: Ask the collective (one model)
- `aive-headless-engine`: Run The Aive without the desktop app
- `aive-work-as-a-role`: Work as a role for The Aive
- `aive-memory`: Search The Aive's memory; propose a note
- `aive-schedules`: Look at schedules; propose one
- `aive-store-packages`: Look at Store packages; ask the person to look
- `aive-repositories`: Look at linked repositories; propose a plan

## Not included (planned)

- **The two-way tie-in on the headless engine**: The requests need a person to answer them on a screen, and `aive serve` has none. The tools answer `unavailable` there until the keeper terminal can answer them (an owner decision).

Publishing this to a marketplace is the owner's decision and has not been done. Not run: no Claude Code session loaded it.
