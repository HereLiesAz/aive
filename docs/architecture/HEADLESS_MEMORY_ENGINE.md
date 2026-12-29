# The headless memory engine (`aive memory`)

Status: **built, first slice** (2026-12-20). No git and no encryption yet; both come next on top of this contract.

**Scope (the owner, 2026-12-20).** The git-committed banks, the workflow and a standalone engine are for the LLM plugin. The app keeps its own in-process memory layer, unchanged, and the app and the plugin should be able to use each other's results: this engine writes and reads the same bank files the app writes. The owner's order of work: headless JVM first, built from the app's code; then a cost-benefit analysis of moving the memory layer to Rust, with the finding "it is acceptable that the memory layer is better in Kotlin" open. The measurements below are the input to that analysis ([`RUST_MEMORY_LAYER_DECISION.md`](RUST_MEMORY_LAYER_DECISION.md)).

## What it is

`aive memory bank | cues | drain` in the existing JVM CLI module (`cliApp`). It is the app's own `MemoryLayerController`, `MemoryBanks`, `MemoryLineage`, `LineageMemoryStore`, `MemoryConsolidationQueue`, `AgentMemoryLayer` and programmatic clerks, wired to a directory instead of the app's settings: no Compose display, no Android, no settings UI, no model download, no network. Nothing of the memory logic is copied or forked.

Why `cliApp` and not a sibling module: the command needs the same `shared` desktop classes the CLI already depends on, the `aive` launcher and the distribution already exist, and the process does not use `HeadlessEngine` (no workflow database, no engine lock, no control server). A separate module would need its own copy of that dependency set and a second launcher. A lean packaging is possible later (see "Distributable").

What it does **not** need from `MemoryLayerController`, because the controller already takes everything as constructor parameters: banks, a `MemoryLayerSettingsStore` (here over in-memory settings: programmatic clerks, memory on), a `MemoryEngineProvider` (the empty one: every stage is the programmatic clerk and the hashing embedder; `secondStage = false`, so no MiniLM), a scope, and a `MemoryLineage`. The only change to the app's classes is one additive method, `MemoryLayerController.bankFinishedSession(envelope, parents)`: it registers the run (and its project and parents) and enqueues the envelope with `MemoryConsolidationQueue.enqueueSession`, the call the live observer's last send ends in. The app does not call it; its behaviour and tests are unchanged.

## Commands

All take `--bank-dir <dir>` (required): the directory of bank files. `--json` prints one JSON object on stdout; otherwise one human line. The app's own diagnostics (`AiveMemory bank loaded ...`) are `println` in the shared code, so the command sends them to stderr: stdout is only the answer.

### `aive memory bank`

```
aive memory bank --bank-dir <dir> --run <id> [--parent <id> ...] [--project <id>] [--repository <id>]
                 [--input <file> ...] [--stage] [--session <id>] [--prompt <text>] [--closed-at <epoch-ms>] [--no-drain] [--json]
```

Banks a finished chat as **one episode** of the run, then consolidates until idle.

- **Shards.** Each `--input` file (or stdin, when there is none) is one shard: a contiguous slice of one session's chat; the next starts where the last ended. All shards are assembled in order and processed once, at the end, as a single episode, the way the live observer's final send does (`sendLocked`: earlier shards first, then the tail, one `enqueueSession`). The whole chat is banked unscrubbed and uncapped.
- **Staging across calls.** `--stage` stores this shard as the next numbered file in `<dir>/shards/<bank-stem>/<session-stem>/` and processes nothing. The next `bank` call for the same run and session without `--stage` includes every staged shard, in order, before its own input. Once banked, the staged files are moved to `<dir>/shards/<bank-stem>/<session-stem>/banked/` so no later call takes them in again; a shard file is never overwritten.
- **Run, project, repository, parents.** `--run` is the workflow run whose bank this is. Each `--parent` is added to the lineage (add-only; one parent continues a lineage, several marry them; a parent that would make the lineage cyclic is refused). `--project` is the run's project. `--repository` names the repository collective: the project is linked to it by an add-only record (a repository with no `--project` is used as the project), and `cues` walks run, project, repository.
- **Session.** `--session` is the episode's source id (default: the run id). A run banked once under a session id is not banked again under it (exit 5); nothing is overwritten or deleted.
- **Prompt.** The episode's user prompt is the first `UserPrompt` line of the first shard (it is not repeated in the parts, as in the app), or `--prompt` (then every `UserPrompt` line is an ordinary part). With neither, exit 3.
- **`--closed-at`** is the envelope's close time (epoch ms; default now). With the session id it fixes the episode id, so it is the hook for reproducible fixtures.
- **`--no-drain`** leaves the queue for `aive memory drain`.
- Output (`--json`): `command, run, session, shards, parts, chars, episodes, drained, unfinished, memories, bankFile, elapsedMs, parents`.

### `aive memory cues`

```
aive memory cues --bank-dir <dir> --run <id> [--parent <id> ...] [--project <id>] [--repository <id>] [--attention <0..1>] [--text-file <file>] [--json]
```

Reads text on stdin (or `--text-file`) and prints the cue cloud the app would add to that message: `⟦memory⟧ #tag #tag ...` and then key phrases as `- ` lines (`cueCloudText`). Nothing is printed when nothing surfaces. It goes through the app's own path: a cue session is bound with `MemoryLayerController.observer.onSessionStarted` and the cloud is what `annotateUserMessage` appends, so the cue words, keyword triggers, common-word filter, attention gate, phrases and lineage reading are the app's. The run's lineage is searched, and so is every other retained bank in the directory, read-only, with recall participation exactly as today (`sharedRecallBanks`: every physical bank not in the reader's lineage). `--attention` sets the dial (the app's baseline when absent). **No note about how to treat the text is added.**

It is read-only: a bank without a file reads as empty (no file is created), the run and parents given are recorded for this process only, and the index file is not written. The test compares the bytes of every bank and the index before and after.

`--json`: `run`, `cloud` (string or null), `tags`, `phrases`.

### `aive memory drain`

```
aive memory drain --bank-dir <dir> [--json]
```

Consolidates the queued work of every bank in the registry until the layer is idle, as the app does when it is closed ("deep REM": nothing running, all upkeep allowed), with the programmatic clerks. Output: `queuedBefore`, `queuedAfter`, and per bank `episodes`, `memories`, `unfinished`. Note that a drain on a bank with nothing queued is not a no-op: idle upkeep (recollection links and the like) can add memories (a bank of about 7,000 memories gained 18 on a second drain; see the measurements).

### Exit codes

| Code | Meaning |
| --- | --- |
| 0 | Done. |
| 1 | Any other failure (message on stderr). |
| 2 | Usage error: unknown command or option, missing `--bank-dir` or `--run`, bad value. |
| 3 | A chat line was refused (the message names the shard and line); nothing was written. |
| 4 | Another `aive memory` command is writing the directory (`.aive-memory.lock`). |
| 5 | The run already holds that session; nothing was changed. |
| 6 | `bank` or `drain` finished with work left in a queue (a clerk failed or parked an entry); run `drain` again. |

## The chat line schema

One JSON object per line, UTF-8; blank lines are skipped. It is `MemorySessionPart` (`MemoryModels.kt`):

```json
{"kind": "Message", "label": "Agent message", "text": "…", "recalled": ["node-id", "…"]}
```

- `kind` (required): a `MemorySourceKind`, case-insensitive: `UserPrompt, Objective, Deliberation, Role, PromptContext, Plan, Message, AgentNote, Artifact, Failure, Other`. The app's labels carry the rest: an agent's reasoning is `Message` with label `Agent thinking`; an agent's reply is `Message` with label `Agent message`; a recollection (what memory delivered, with the ids it recalled) is `Message` with label `Recollection`.
- `text` (required): the part's text, banked as given (leading and trailing white space is trimmed by the episode builder, as in the app, and a long text is cut into chunks, never cut off).
- `label` (optional): default is the kind's name.
- `recalled` (optional): ids of the memories this part is the recollection of (`MemorySessionPart.recalled`), so the engine can link the session to what it recalled.
- Any other field, a missing `kind` or `text`, or an unknown kind is exit 3.

The memory the layer supplied to the agent (the `⟦memory⟧` lines) is part of the chat and is banked with everything else, in whatever part it arrived.

## Bank layout

```
<bank-dir>/
  w-<hash>-<readable-id>.db     one SQLite bank per run: exactly the file the app writes below its banks/ folder
                                (memoryBankFileStem; the same SqlMemoryStore schema, opened with external references allowed)
  memory-index.json             the lineage log (runs, parents, projects, expansions) and the bank registry, as the app keeps them in Settings
  shards/<bank-stem>/<session-stem>/NNNNNN.jsonl   staged shards, waiting (banked/ holds the ones already banked)
  .aive-memory.lock             held while a writing command runs
```

A bank file written here opens in the app's own bank code and the other way round. What the plugin needs to share results is that file format plus `memory-index.json`, which is the app's lineage and registry records serialised as a plain key/value file (`FileSettings`; the keys and values are the ones the app stores in its Settings, written atomically). Two things in the existing code matter to any second implementation: the episode id embeds `String.hashCode()` of the session id (`episode-<closedAt>-<hex hash>`), and a bank file's name carries a stable hash of the run id, so ids are only recoverable from the index, not from the directory listing.

Nothing is deleted or overwritten: banks are append-only (the layer's rule), staged shards use create-new, and a repeated `bank` is refused.

## Measurements

Measured 2026-12-20 on the machine this was built on: 4 vCPU Intel Xeon @ 2.10 GHz, 16 GB RAM, Linux 6.18 (a Firecracker VM), OpenJDK 21.0.13 (Ubuntu), default JVM flags (heap ceiling 3.3 GB), other agents' builds idle, local disk. Peak resident memory is the process's `ru_maxrss` (`/usr/bin/time` is not installed here). "Cold" is a fresh JVM process each time with the OS file cache warm; the numbers are single runs on a shared machine, so read them to about ±20%.

The 200 KB chat is 547 parts (200,213 characters) of the repository's own prose docs (`Memory-layer.md`, `Memory-for-agents.md`, `CLI.md`, the owner design and the two decision papers), alternating `Message`/`Thinking` parts, one shard.

| What | Result |
| --- | --- |
| JVM start of the distribution, `aive memory --help` | 0.17 s |
| `cues`, tiny bank (one 230-character chat, 78 memories), 3 cold runs | 1.18, 1.25, 1.32 s wall; peak RSS 281 to 323 MB |
| `cues`, bank built from the 200 KB chat, 3 cold runs | 4.84, 3.29, 3.27 s wall; peak RSS 873 to 978 MB |
| `cues`, a run with no bank of its own over that bank | 3.6 to 3.7 s; 840 to 1,034 MB |
| `bank` + drain, tiny chat | 1.69 s wall (1.47 s inside), peak RSS 286 MB; 78 memories |
| `bank` + drain, 200 KB chat | **44.0 s** wall, peak RSS 681 MB; 6,988 memories |
| Size of that bank file | 141,840,384 bytes (**142 MB**, about 700 times the chat) |
| `drain` on an idle tiny / 200 KB bank | 0.77 s / 2.07 s (the 200 KB bank gained 18 memories: 6,988 to 7,006) |
| Distribution zip (`:cliApp:distZip`) | **537 MB** (518 MB installed, 130 files) |
| Of which | `onnxruntime_gpu` 380 MB; Skiko 42 MB; `shared-desktop` 35 MB; `sqlite-jdbc` 11 MB; Compose and JOGL a few MB each |
| JVM required | **Java 21** (the module's toolchain is 21; it ran on 21.0.13) |

What the numbers say, for the Rust analysis:

- The engine itself is **not** the start-up cost: the JVM and class loading are 0.17 s, and the tiny-bank `cues` is about 1.2 s. What the remainder is made of was not profiled here: it is opening the bank and the cue search over it (and whatever the clerks load for it). On a 142 MB bank it is 3.3 to 4.8 s and about 0.9 GB: the bank's size, not the JVM, is what a native binary would have to fix, and only by reading less (the owner's "reads by key").
- **A bank is about 700 times the chat it came from** (142 MB for 200 KB, 6,988 memories). Each memory is a node with edges, vectors and indexes. A bank committed to git per run at that ratio is the dominant cost of the git design, whatever the language.
- Banking a 200 KB chat took 44 s on one core of this machine; it runs once per session end, in a workflow, so this is the figure a CI job would pay (plus JVM start, which is negligible by comparison).
- The distribution is 537 MB only because `shared` pulls in everything the app uses (a 380 MB GPU ONNX runtime, Skiko, Compose). The engine does not use them: the same `cues` ran in the same 1.2 s on a classpath without `onnxruntime`, Skiko, JOGL and gluegen (86 MB of jars, measured by running `java -cp` over the installed jars minus those). A separate, lean packaging (a shadow jar or a jlink image of that classpath) would be a few tens of MB plus a JRE; it is not built here.
- Observed, not fixed: the order of equal-scoring tags in a cue cloud changed between runs of the same text on the same bank (for instance `#pelican #pelican-migration-survey` against the reverse), and a cloud can name the same tag text twice (`#consolidation #consolidation` on the large bank). A port that must "run both on the same fixtures" will need a total order for ties.

## Not done yet

- No git: no memory branch, commit hashes, rememory index or fetch. No encryption of the chat or the banks, no key handling.
- No notification to the cue side when a bank is committed; `cues` reads the directory as it is.
- A lean distribution (see above) and a native-image or Rust comparison are separate steps.
- The registry has to travel with the banks: a directory of `.db` files without `memory-index.json` is not discoverable, because the run ids are not recoverable from the file names.
- Cues use the hashing embedder only; the MiniLM second stage the app may add is not installed here, so vectors the app stored in a second embedding space are read by the app but not searched by this engine.

## Tests

`cliApp/src/test/kotlin/com/hereliesaz/geministrator/cli/HeadlessMemoryEngineTest.kt`, on a temporary directory with in-memory fixtures, no network and no device: a chat banked in three shards is one episode in order and the bank reopens; `cues` returns tags from it and carries no treatment note; a run with `--parent` sees the first run's memories and records the lineage; an unrelated run reads no other bank while one of the same project reads them read-only (every bank file and the index are byte-identical afterwards and it gets no file of its own); refused lines write nothing; a run banked twice is refused without a change; staged shards are included by the final `bank`; `drain` leaves nothing queued; the app's diagnostics do not reach stdout.
