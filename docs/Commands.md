# Commands

An agent runs a command one way: it asks the app, you answer, and only then does it run.

## The question

You see the command whole, who asks, and the folder it would run in. Characters that could hide part of it (control characters, direction marks, invisible spaces) are written out as `\u{..}`.

| Answer | What it covers |
|---|---|
| Deny | Nothing. The agent is told not to ask for it again. |
| Run it | This one command. |
| All from that role, this hive | This command and every later one from that role in that hive. Never offered for an Antagonist. |

The question names the hive, the role, the folder and the command, and an answer counts only for the question it was given to. A question left ten minutes is refused. A role's blanket yes lives in memory: quitting the app takes it back, and so does archiving the hive.

## Who can ask

- A model that takes tool calls (API Sources that stream tool turns).
- Claude Code and Codex, over an MCP server on this device's loopback address with a token for that one run (`CommandMcpServer`). Codex's own shell is off (`--disable shell_tool`), so reading a file is a command too. Claude Code has no shell of its own here and reads files with its own tools.
- The other command-line agents are not given the tool yet, and have no shell.

Nobody asks before a plan is approved. A step that lists the tools it may use gets no commands unless the list names `run_command`.

## Where commands run

| Device | Shell |
|---|---|
| Linux, macOS | `bash -c`, as you |
| Windows | PowerShell, as you |
| Android | `bash` in the hidden Termux runtime, where it is installed |
| `aive run`, `aive resume` | asked at the terminal |
| `aive serve` started by `aive-cli` | asked on its **Waiting** screen |
| `aive serve` alone, swarms after the app closes | nobody to ask: the tool is not offered |

A command gets five minutes and the last 30,000 characters of its output. Your environment variables are not passed on. What it printed is masked for key-shaped text and handed to the agent fenced as data.

A Claude Code or Codex run has thirty minutes in all, time spent waiting for your answer included.

A Claude Code or Codex run works in its own checkout, and its commands run there. A model's commands run in a scratch folder kept per hive.

## Blood

`blood` is not installed by the app. On a computer, install it yourself. On a phone, Termux's user repository packages it; an agent asks for:

~~~sh
apt-get update && apt-get install -y tur-repo && apt-get update && apt-get install -y blood
~~~

## It is not a sandbox

An allowed command can read and change whatever you can, including the app's own files, and can reach the network. Read it before you say yes, and say "all from that role" only to a role you would hand your keyboard.

## Code

The rules (who may be allowed blanket, what is refused, what is shown) are `rust/crates/aive-core/src/command_permit.rs`. The asking and running are `CommandBridge`; the shells are `DesktopCommandShell` and `AndroidCommandShell`; the CLI wiring is `CliCommandWiring`.

Not run on any device.
