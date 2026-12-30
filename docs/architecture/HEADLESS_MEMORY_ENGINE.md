# The headless memory engine (`aive memory`)

`aive memory bank | cues | drain`, in the JVM CLI (`cliApp`). It is the app's own memory layer over a directory instead of the app's settings: the same `MemoryLayerController`, banks, lineage, queue and Rust store, with no display, no Android, no model download and no network. No memory logic is copied. It uses the programmatic clerks and the built-in embedder (`secondStage = false`).

It exists for the LLM plugin. The app keeps its own in-process layer. Both write the same bank file format, but nothing carries a bank from one to the other. These three commands use no git and no encryption. `aive memory git` and `aive memory hook` are built on this engine and add both: [`MEMORY_GIT_BANKS.md`](MEMORY_GIT_BANKS.md).

It calls one method the app's own paths do not: `MemoryLayerController.bankFinishedSession(envelope, parents, repositoryId)`, which registers the run and enqueues a finished chat.

## Commands

All take `--bank-dir <dir>` (required). `--json` prints one JSON object on stdout; otherwise one human line. The app's own diagnostics go to stderr.

### `aive memory bank`

~~~
aive memory bank --bank-dir <dir> --run <id> [--parent <id> ...] [--project <id>] [--repository <id>]
                 [--input <file> ...] [--stage] [--session <id>] [--prompt <text>] [--closed-at <epoch-ms>] [--no-drain] [--json]
~~~

Banks a finished chat as **one episode** of the run, then consolidates until idle. The whole chat is banked, unscrubbed and uncapped.

- **Shards.** Each `--input` file (or stdin, when there is none) is one shard: a contiguous slice of one session's chat. All shards are assembled in order and processed once.
- **Staging across calls.** `--stage` stores this shard as the next numbered file in `<dir>/shards/<bank-stem>/<session-stem>/` and processes nothing. The next `bank` call for the same run and session without `--stage` takes every staged shard, in order, before its own input, then moves them to `banked/` below that folder. A shard file is never overwritten.
- **Run, project, repository, parents.** `--run` is the workflow run whose bank this is. Each `--parent` is added to the lineage (one continues it, several marry them; one that would make it cyclic is refused). `--project` is the run's project. `--repository` links that project to a repository collective; with no `--project` the repository is used as the project.
- **Session.** `--session` is the episode's source id (default: the run id). A run banked once under a session id is not banked again under it (exit 5).
- **Prompt.** The episode's user prompt is the first `UserPrompt` line, or `--prompt` (then every `UserPrompt` line is an ordinary part, except a first one that says the same text: the prompt is held once). With neither, exit 3.
- **`--closed-at`** is the close time (default now). With the session id it fixes the episode id, which makes fixtures reproducible.
- **`--no-drain`** leaves the queue for `aive memory drain`.
- `--json`: `command, run, session, shards, parts, chars, episodes, drained, unfinished, memories, bankFile, elapsedMs, parents`.

### `aive memory cues`

~~~
aive memory cues --bank-dir <dir> --run <id> [--parent <id> ...] [--project <id>] [--repository <id>] [--attention <0..1>] [--text-file <file>] [--json]
~~~

Reads text on stdin (or `--text-file`) and prints the cue cloud the app would add to that message: `⟦memory⟧ #tag #tag ...`, then key phrases as `- ` lines. Nothing is printed when nothing surfaces. It takes the app's own path (`annotateUserMessage`). The run's heredity is searched and nothing else: its lineage, then, read-only, the banks of the runs that continue it and of its project and repository. `--attention` sets the dial. No note about how to treat the text is added.

It is read-only: it opens a scratch copy of each bank, taken only when the file did not change while it was copied, and writes no bank and no index. A run with no bank reads as empty.

`--json`: `run`, `cloud` (string or null), `tags`, `phrases`.

### `aive memory drain`

~~~
aive memory drain --bank-dir <dir> [--json]
~~~

Consolidates the queued work of every bank in the registry until idle, as the app does in deep REM ([`SLEEP.md`](SLEEP.md)). Output: `queuedBefore`, `queuedAfter`, and per bank `episodes`, `memories`, `unfinished`.

### Exit codes

| Code | Meaning |
| --- | --- |
| 0 | Done. |
| 1 | Any other failure (message on stderr). |
| 2 | Usage error: unknown command or option, missing `--bank-dir` or `--run`, bad value. |
| 3 | A chat line was refused (the message names the shard and line); nothing was written. |
| 4 | Another `aive memory` command is writing the directory (`.aive-memory.lock`). |
| 5 | The run already holds that session; nothing was changed. |
| 6 | `bank` or `drain` finished with work left in a queue; run `drain` again. |

## The chat line schema

One JSON object per line, UTF-8; blank lines are skipped. It is `MemorySessionPart` (`MemoryModels.kt`):

~~~json
{"kind": "Message", "label": "Agent message", "text": "…", "recalled": ["node-id", "…"]}
~~~

- `kind` (required): any `MemorySourceKind`, case-insensitive: `UserPrompt, Objective, Deliberation, Role, PromptContext, Plan, Message, AgentNote, Artifact, Action, Failure, Other`. The label carries the rest: an agent's reasoning is `Message` with label `Agent thinking`, its reply `Message` with label `Agent message`, and what memory delivered `Message` with label `Recollection`.
- `text` (required): banked as given. White space at its ends is trimmed, and a long text is cut into chunks, never cut off.
- `label` (optional): default is the kind's name.
- `recalled` (optional): ids of the memories this part is the recollection of.
- Any other field, a missing `kind` or `text`, or an unknown kind is exit 3.

What memory supplied to the agent (the `⟦memory⟧` lines) is part of the chat and is banked with it.

## Bank layout

~~~
<bank-dir>/
  w-<hash>-<readable-id>.db     one SQLite bank per run: exactly the file the app writes
  memory-index.json             the lineage log (runs, parents, projects, expansions) and the bank registry
  shards/<bank-stem>/<session-stem>/NNNNNN.jsonl   staged shards, waiting (banked/ holds the ones already banked)
  .aive-memory.lock             held while a writing command runs
~~~

A bank file written here is in the format the app opens, and the other way round. `memory-index.json` has the keys and values the app keeps in its Settings, and **it must travel with the banks**: a file's name carries a hash of the run id, so run ids are recoverable only from the index. An episode id embeds `String.hashCode()` of the session id (`episode-<closedAt>-<hex hash>`), which any second implementation must match.

Nothing is deleted or overwritten: banks are append-only, staged shards use create-new, and a repeated `bank` is refused.

What a bank costs in RAM and on disk is in [`BOUNDED_MEMORY.md`](BOUNDED_MEMORY.md).

## Not built

- A lean distribution. The CLI ships everything `shared` depends on, including the ONNX runtime and Compose, which this engine does not use.
- The second embedding stage: vectors the app stored in the MiniLM space are not searched here.

Tests: `cliApp/src/test/kotlin/com/hereliesaz/geministrator/cli/HeadlessMemoryEngineTest.kt`.
