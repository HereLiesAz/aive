# Threat Model

This document identifies the trust boundaries, threat actors, attack surfaces, and mitigations relevant to The Aive. It is a living document. Update it when a new executor, integration, or data flow is added.

**The interface.** The 3D world is the only interface. Settings is the last item of the bottom rail and holds This device, Other devices, Chat bots, Traces, Entire, Setup file and Log; the other sections live in the dialog of the place they belong to (Evolve: Sources, Local agents, Tools, Remote agents, Specialists, Store; Swarm: Repositories, Schedules, Artifacts; Memory), each shown only where the platform offers it ([Keepers-Room.md](Keepers-Room.md)). What the keeper decides is a card in the Asks stack or a place panel. Where a section below says that no control in the world sets a switch (delegations, remembered text, the workspace agent's read-only mode), the guard still exists in code but nothing offers it, so the feature stays at its default; those passages say so.

## Assets

- Provider, repository-service (GitHub/GitLab), and compute-relay credentials.
- Repository contents and history on GitHub, GitLab, and local working trees.
- Workflow definitions, run state, artifacts, and approval decisions.
- Data in attached role surfaces (spreadsheets, SQLite databases).
- The user's device. This includes, on the Android GitHub release flavor, the accessibility permission granted to the Gemini bridge. The app only opens the GitHub release page for updates; it does not download or install APKs itself.

## Trust Boundaries

| Boundary | What crosses it | Direction |
|---|---|---|
| Device ↔ Provider (hosted LLMs, keyless gateways, OpenCode) | Task objectives, role instructions, context artifacts, acceptance criteria, repository snapshots (workspace agents) | Outbound, responses inbound |
| Device ↔ Remote A2A agent | Task objective, role instructions, approved context, optional bearer token; task status and artifacts back | Outbound, responses inbound |
| Local agent ↔ A2A server (desktop, Android GitHub build and `aive serve`, off until the keeper turns it on) | Objectives that launch workflows; run status and final artifacts | Inbound on loopback |
| Other computer on the local network ↔ A2A server (desktop, "Open to this network", off by default) | Bearer token and objectives over HTTPS with a self-signed certificate the caller pins; run status and final artifacts back; the public Agent Card | Inbound on every IPv4 interface |
| Device ↔ GitHub API | Workflow dispatch and inputs, run status, check runs, artifact downloads, workflow-file installs, repository operations | Both |
| Device ↔ GitLab API | Repository tree/file reads, workspace-agent commits, repository operations | Both |
| GitHub runner ↔ Agent/script | Prompt or script source, repository checkout, job token (runner only) | Inside the user's repository's Actions |
| Device ↔ Local Git (desktop) | Snapshot reads, isolated worktrees, commits, bounded Git commands | Both (local) |
| Device ↔ Compute relay ↔ Pool devices | Node descriptors and routing in the clear; task lease envelopes, progress, results sealed end to end | Both |
| Device ↔ Crash relay (Android GitHub flavor; opt-in) | Crash/ANR reports → public GitHub issues | Outbound |
| Device ↔ OTLP collector (opt-in; off until the keeper gives an address under Settings, Traces) | Run traces: structure, timing, ids, tokens, cost; content only with a second opt-in | Outbound |
| Device ↔ Gemini app (Android GitHub flavor, opt-in) | Prompt typed into Gemini, reply read from screen/clipboard | Both (on-device) |
| Device ↔ MCP servers (keeper-configured) | Model-written tool arguments out; tool lists and results in; on desktop, a local server process | Both |
| MCP host ↔ script sandbox (desktop and Android, opt-in) | A model-written script in; bridged tool calls and their results; the script's final value out | Both (in-process WebAssembly guest) |
| Device ↔ Update and package sources | GitHub Releases APKs and models, Play in-app updates, Azphalt packages | Inbound |
| Device ↔ Persistence | Workflow state, settings, credentials | Both (local) |
| Aive ↔ User | Workflow definitions, task approval decisions, escalation responses | Both |

## Threat Actors

- **Compromised provider**: A provider returns malicious content disguised as task output. Examples include code that overwrites secrets, instructions injected into artifact text, and a fabricated approval status.
- **Logging free-tier gateway**: A keyless or free model gateway (Kilo, LLM7, OVHcloud anonymous tier, BlockRun free tier, OpenCode Zen free models) retains or trains on prompts.
- **Malicious workflow definition**: A definition author (or import) injects a task objective, role instruction, or acceptance criterion designed to exfiltrate data or execute privileged operations.
- **Malicious artifact**: A prior task produces an artifact (code, text, data) whose content is interpreted as instructions by a downstream provider or executor.
- **Malicious repository content**: Files in the target repository contain prompt-injection aimed at an agent that reads them (OpenCode, GitLab/Local workspace agents).
- **GitHub Actions workflow injection**: An attacker with write access to the repository triggers workflows with controlled inputs, or a workflow file references untrusted external actions.
- **Repository write abuse**: An executor or integration that performs repository operations (branch, commit, PR/MR, push) is tricked into writing malicious content or granting access.
- **Prompt injection via context**: User-controlled content (project name, objective text, imported artifacts) propagates into provider prompts and attempts to redirect agent behavior.
- **Stale/replayed run**: An old or duplicate GitHub Actions run is incorrectly credited as current task completion, bypassing work.
- **Rogue pool member**: A party who gets into a compute pool (its token and an invite or the owner's token leaked, or an enrolled device was taken over) publishes leases, claims leases, or tries to impersonate another node.
- **Compromised update/package source**: A tampered APK, model, or Azphalt package is offered for installation.

## Attack Surface by Integration

### Provider (agents / hosted LLMs)

**Threats**
- Prompt injection: context artifacts contain `IGNORE PREVIOUS INSTRUCTIONS` style attacks directed at the provider model.
- Payload exfiltration: task objective or artifacts contain sensitive content the user did not intend to send.
- Fabricated completion: provider claims success without performing the actual task.
- Compromised response: provider returns code or instructions designed to exploit the Aive runtime or downstream tasks.
- Keyless providers: Kilo Gateway, LLM7, OVHcloud AI Endpoints and BlockRun can be linked without a key. Prompts are then sent unauthenticated to third-party gateways that may log them or route them to providers that do.

**Mitigations in place**
- `PayloadRedactionPolicy` allows per-definition exclusion of artifact kinds, objective, and role instructions from the provider payload.
- Provider artifacts are stored as opaque `ArtifactRef` values. The runtime never executes their content.
- Provider completion requires explicit reconciliation. A provider claiming immediate success returns `Completed` only after the runtime polls and confirms.
- Acceptance criteria are authored by the workflow definition, not the provider.
- Failure reasons and keeper messages can be quoted into a proposed edit of a role's instructions (`RoleInstructionProposals`). Such text may come from a provider or external output, so it is bounded, quoted and shown with its evidence, and it reaches a role only when the keeper approves that exact diff. Proposals are shown under Evolve, where the keeper adopts or dismisses each one (`ImprovementAdoption.adopt`); nothing applies one automatically.
- Context provenance (see "Context provenance" below): provider artifacts are labelled as they are taken in, and a provider cannot label its output as more trusted than the runtime says it is.
- Prompt-injection scanning (`aive_rules::injection`, called through `ArtifactRef.scannedForInjection`, `workflow/InjectionScan.kt`): the context artifacts a task receives (`ProviderTaskRequestFactory`) are read by a small deterministic scanner, no model and no network, when they are external, unknown, made from either, or read from the project's repository. It folds case, spacing, punctuation, zero-width and format characters, Cyrillic and Greek look-alikes and full-width forms, then looks for override phrases ("ignore all previous instructions"), role reassignment, requests for the system prompt, pasted chat-template markers, attempts to skip a person's approval, a secret sent somewhere, a command piped into a shell, invisible tag and bidirectional characters, and an unbroken base64 blob. A strong rule, or three weak ones, is `hostile`; one or two weak ones `suspicious`. A flagged artifact gets `aive.injection` and `aive.injection.rules` metadata and one warning line before its text, which is otherwise kept whole; the provenance label, the taint gate and every approval are unchanged (it only adds a label). Scans stop at 262,144 characters. All of these defaults (the rules, the thresholds, which artifacts are read) are stated as overrulable. Tests: Rust hostile and benign corpora (`injection::tests`) and Kotlin `InjectionScanTest`.
- A bearer secret travels over plain `http://` only to a loopback or private-network host (`CleartextPolicy`); anything else needs `https://`. The host is read from the URL's authority (cut at the first `/`, `?`, `#` or `\`, then userinfo dropped), so an `@` or `.local` in a fragment, query or path cannot pose as the host.
- Keyless sources are linked by default, once each: the first launch stores the `anonymous` credential for each built-in keyless source (Kilo, LLM7, OVHcloud, BlockRun, AI Horde), remembered per source id so a source the keeper disconnects is not linked again at a later launch. Each source has its own switch and a Remove action in Evolve › Sources. Remote agents, store models, command-line agents and keyed providers such as Ollama Cloud (an account key, and credits for its larger models from 2026-11-09) are never linked this way. Under the row of each keyless source that is on, Evolve › Sources warns that what it is sent leaves the device and may be logged, until the keeper marks it read, once for each source. `docs/PRIVACY.md` carries the same disclosure. Keyless entries are listed last so that planning, which uses the first linked provider, prefers a keyed provider; automatic provider choice also puts a keyless provider behind every keyed one unless the keeper's own order of Sources says otherwise, keeps it inside the limits the catalog states (Kilo 200 requests an hour, OVHcloud 2 a minute), and never assigns it to a creature pinned to another provider. Output from a keyless gateway is as untrusted as from any provider: taint rules and approval gates do not change.
- An agent's question to the keeper (`docs/Agent-UI.md`) is rendered only from the host's fixed catalog (text, choices, buttons, short text or number fields, a read-only table), every string as plain text. Unknown components or properties, data bindings without a literal, oversized or deeply nested payloads and broken references are rejected and the message is shown as plain text. Nothing in it is executed, fetched or shown as HTML, a link or an image, and the answer reaches the agent only as a message through its own session.
- Store-installed language models (Azphalt `kind:"llm"`, endpoint tier) are verified like any package (integrity, signature, publisher pin, revocation). Literal endpoints come from the signed manifest; self-hosted endpoints may instead come from a declared non-secret install input and are required to use HTTPS. They get the `azphalt:` id prefix, so a package cannot impersonate or replace a built-in provider. Their setup scripts are never executed on-device. `openai-chat` responses use the normal text-provider path; `moyai-session` is confined to a native `AgentProvider` adapter and cannot alter workflow semantics. Moyai model/provider credentials remain server-side; an optional Moyai workspace password is stored only in Aive's platform credential vault.

**Remaining gaps**
- The prompt-injection scanner is a labeller with fixed phrase rules: it misses a phrase it has no rule for, another language, an instruction split across paragraphs and anything in an image, and it flags some innocent text. A clean result is not a safe one. It does not gate: a flagged artifact is warned about and labelled, and the existing taint gate still decides what may run.
- A fabricated response cannot be told from a real one: no provider signs its answers. The record below shows only what changed after an answer arrived.
- Because keyless sources are on by default, a task the keeper left to the app can reach one when no keyed source is available (or all have failed); nothing else stops confidential tasks from being routed to a keyless or free-tier provider. Provider failover (docs/Orchestration_layer.md) can also move a task to a keyless provider the keeper linked when the others fail; it only ever picks linked providers, never changes approval gates, and leaves pinned creatures where they are. The safeguards are the warning on the source's row and its description: a prompt can go there before the keeper has opened that list.

**Provider response record** (`ProviderResponseRecord`, `ResponseDigestChain`)

What it is for: to say when what a run keeps of its providers' answers is no longer what arrived. It is a record, not a gate.

- *Written.* Each message and artifact of a session that belongs to a run adds one `ProviderResponseRecorded` event to the run's journal, as digests and never as text: the answer's number in the session, its SHA-256, a digest of an artifact's kind, label and address, and a link that commits to the link before it. Each run's journal is itself hash-chained (see "Event log tamper-evidence"), which covers answers cut from the end.
- *Checked when a session is resumed.* The session's chain is verified and continues from its last link. Two providers deliver a finished answer again from a store of their own after a restart (OpenCode on GitHub Actions, and joined sessions: `AgentProvider.redeliversAnswers`). From them, the same answer again is their copy of it and is not added twice; another text under the same artifact name is a finding. Every other provider may write its answer anew after a restart, so a new text from one is a new answer.
- *Checked when a run is read*: at startup, on opening a project, and on opening an earlier run. The journal's chain, each session's chain, and each artifact against the answers recorded under its name.
- *A finding* is a `ResponseRecordMismatch` event, written once for each thing found. The run's chat and the Log say it in words. The run opens and goes on.
- *A repeat is never refused.* A provider may say the same thing twice, and a session that is watched again after a dropped connection delivers what it already delivered. A repeat is therefore neither an error nor a finding.
- *Limits.* An artifact whose name was never recorded (the app or the keeper made it, or its record could not be written) is not judged, and a missing artifact is not reported. A session outside a run (a plan review, Ask The Aive) keeps no record. Someone who can rewrite the whole store can recompute every chain; only the SQL store keeps the journal's own chain.

### GitHub Actions executor

**Threats**
- Workflow injection: a `workflow_dispatch` payload references a user-controlled ref that triggers a different, attacker-authored workflow.
- Stale run correlation: the dispatch returns a run ID for a previously queued run rather than the newly dispatched one.
- Malicious artifact download URL: the `/artifacts` response returns a URL pointing to attacker-controlled storage.
- Cancelled/timed-out run silently treated as success: the runtime misclassifies a non-success conclusion.

**Mitigations in place**
- `dispatch()` sends `return_run_details: true` and requires the response to include a `workflow_run_id`. The run ID is bound to the exact dispatch, not guessed from a run list.
- `toStatus()` maps every known non-success conclusion (`cancelled`, `timed_out`, `stale`, `action_required`, `skipped`, `neutral`, `failure`) to `Failed`.
- Archive download URLs are stored as opaque URIs. The runtime does not fetch or execute their contents without an explicit user action.
- `dispatch()` reads the returned run and refuses it unless its `path` (or `workflow_id`, for a numeric workflow) is the workflow that was dispatched.
- The `ref` used for dispatch comes from the executor definition or the repository default branch, not from user-provided free text at runtime.

**Remaining gaps**
- No signature verification of downloaded artifacts.

### GitHub Actions script runner and role scripts

Role scripts are JavaScript or Python. They run locally in the Android JavaScript sandbox, or on GitHub through a user-installed runner workflow. The bundled example is `docs/examples/aive-script-runner.yml`.

**Threats**
- A JavaScript/Python role script can intentionally process untrusted dependency artifacts or attempt to exfiltrate context.
- A GitHub-backed script runs with the selected workflow's token permissions and any secrets that workflow exposes.
- Oversized or malicious result archives can attempt memory exhaustion during import.
- Script source and task context are `workflow_dispatch` inputs. Anyone who can read the repository's Actions runs can see them.

**Mitigations in place**
- Local JavaScript uses AndroidX JavaScriptEngine's isolated sandbox rather than WebView page context.
- The normal `PayloadRedactionPolicy` is applied before role/task context reaches any script runner.
- The bundled runner example declares `permissions: contents: read` and has no checkout step. It does not expose repository secrets unless the user modifies the workflow.
- GitHub script source and context are passed as workflow inputs through environment variables and written to files. They are never interpolated directly into shell commands.
- Remote structured results are accepted only from the named `aive-result` artifact and are bounded before ZIP/JSON parsing.
- Script-produced artifacts re-enter the same durable workflow artifact/evidence path as other executor outputs.

### OpenCode agent on GitHub Actions

The Aive installs `.github/workflows/aive-opencode-agent.yml` on the repository's default branch and dispatches it with a JSON task. The workflow runs the open-source OpenCode agent (`opencode run --auto`) on an ephemeral GitHub-hosted runner, using a free OpenCode Zen model by default. The runner commits the agent's changes and pushes them to an `aive/opencode-*` branch. It then publishes an `aive-result` artifact.

**Threats**
- The agent runs with `--auto`, so it has unattended shell and file access on the runner.
- Prompt injection from repository files, issues, or context artifacts can make the agent write arbitrary code into the result branch.
- The agent could exfiltrate the job token and use it to push elsewhere or alter checks.
- A modified copy of the workflow in the repository could change what runs under the app's dispatch.
- The prompt goes to a free Zen model, which may log it.

**Mitigations in place**
- Checkout uses `persist-credentials: false`, so no Git credential is stored in the working copy.
- The agent is started by `sudo -u aive-agent env -i` with only `PATH` and its own `HOME`, so it does not inherit `GITHUB_TOKEN` or the raw task. Both are set only on the step that runs OpenCode, not at job level, so the earlier `npm install` of OpenCode never sees them. The runner, not the agent, pushes the result branch, passing the token to git through the process environment (a one-off `http.extraheader`, never argv or a remote URL) and scrubbing it from push error text.
- The workflow requests only `contents: write` and `checks: write`. The job token expires when the job ends, and the job has a 60-minute timeout.
- The workflow contents are managed by the app. Before each dispatch The Aive compares the installed file with its bundled template. Installing or updating it always requires a person to approve a plan that says the file will be committed directly to the default branch, even for tasks that otherwise run without a plan gate. With the engine's plan gate that is the drafted plan; a run whose approved plan did not disclose the change stops for approval again before writing the file.
- Results land on a new branch, never the default branch, and the task can require plan approval before dispatch. The patch is surfaced as a `CodeChange` artifact for review.
- The prompt is capped at 50,000 characters to stay within GitHub's `workflow_dispatch` input limits.
- The result artifact is bounded: at most 4 MB zipped and 2 MB of JSON.
- Resume after a restart searches up to 1,000 recent dispatches (ten pages) for the run's unique `run-name`.

**Residual risks**
- Prompt injection can put arbitrary code on the result branch. Treat the branch as untrusted until reviewed.
- The agent runs as a separate unprivileged user with a clean environment, which keeps the token out of its process environment; it is defense in depth, not a sandbox. The runner user's `sudo` and the workspace it hands over remain the boundary, and a flaw there would expose the token.
- Free Zen models may log prompts.
- Installing the workflow requires a GitHub token with Contents **and Workflows** write access. That token can rewrite any workflow in the repository.
- The approved workflow install still commits directly to the default branch; repositories that protect that branch must add the file themselves.

### GitLab workspace agent

A linked LLM provider receives a bounded tree (up to 700 paths) and selected file contents from a gitlab.com project. It returns structured create/update/delete actions, which The Aive commits through the GitLab Commits API.

**Threats**
- Prompt injection from repository files steers the model into writing malicious content.
- The model writes outside the repository, into `.git/`, or to files it was not shown.
- An oversized change set exhausts memory or produces an unreviewable commit.

**Mitigations in place**
- No shell or test capability is claimed, and repository code is never executed.
- Paths must be relative. Absolute paths, `.git/`, `..` segments, NUL, and newline characters are rejected. Creates must target new files. Updates and deletes must target tracked files whose complete contents were in the model's snapshot.
- Change sets are capped: 24 actions, 120,000 characters per file, and 500,000 characters in total.
- All actions are committed atomically to a new `aive/...` branch, never to the default branch. The commit diff, branch, and compare URL are emitted as evidence. The plan can be approval-gated.
- The credential is scoped to `gitlab.com`.

**Remaining gaps**
- The GitLab agent refuses CI and automation paths, the project's own CI configuration (`ci_config_path`) and every file that includes, through other files too (`GitLabCiFiles`). An include whose name holds a variable is not resolved. The local Git workspace agent's diff, a CLI agent's working tree (desktop and the Android runtime script) and file proposals do refuse CI and automation paths (`RepositoryFileProposal.isAutomationPath`). A joined session's change may touch one only when the plan a person approved names the path (`ChangeSubmission.checkPath`).

### Local Git workspace agent (desktop)

**Threats**
- A generated patch escapes the repository, modifies Git control files, or triggers hooks.
- Repository code executes on the desktop host, for example through hooks (including a tracked `core.hooksPath` such as `.husky`) or a configured fsmonitor command.
- A patch clobbers the user's uncommitted work.

**Mitigations in place**
- The model never gets shell access. It receives a bounded snapshot (up to 28 files and 180,000 characters) and returns a unified diff.
- Diff paths are validated as Git parses them: `git apply --numstat -z` on the patch and on its reverse lists both sides of every file, including rename/copy targets, quoted (octal-escaped) names and traditional `---`/`+++` sections. Absolute paths, `.git/` and `..` segments, and `.gitattributes`/`.gitmodules` (compared case-insensitively) are rejected, as is any patch Git cannot parse. The diff must then pass `git apply --check` before it is applied.
- The patch is applied in an isolated `git worktree` on a new `aive/...` branch. The user's checkout is untouched, and the working tree must be clean before the agent starts. If the run fails or is cancelled, the worktree, its `aive/...` branch and the temporary directories are removed even though the coroutine is cancelled.
- Each task's commit (its checkpoint) then moves the workflow run's `aive/run-...` branch only by compare-and-swap (`git update-ref` with the expected old value): only when that branch does not exist yet or still points at the commit the task started from, and never while it is checked out in any worktree. Otherwise the commit stays on the task's own `aive/...` branch. A task that fails after the move puts the branch back, again by compare-and-swap.
- `git worktree add` (post-checkout), `git commit` and the `update-ref`/`branch -D` that move or remove Aive's branches (which can run the `reference-transaction` hook) run with `core.hooksPath` set to an empty temporary directory, and every Git command runs with `core.fsmonitor=false`, so repository hooks and the fsmonitor command do not execute. Git child processes get no inherited `GIT_*` variables (such as `GIT_DIR` or `GIT_INDEX_FILE`) and cannot prompt.
- Aive runs no repository code itself: it never builds or tests the change. The agent records a "Host execution withheld" artifact, and nothing is pushed. Only a separate `TestRunner` task runs the change's tests, and only after a person approves it (see the next section).

**Residual risks**
- Git still honours the user's own Git configuration while checking out and committing. A clean/smudge filter or other driver that the user configured (for example Git LFS, or a filter that runs a tracked script) runs for paths the repository's existing `.gitattributes` select.
- When Entire recording is on, `entire session attach` amends the commit in the worktree with Entire's own process, which does not get the hooks override.

### Local test runner (desktop)

`TaskExecutor.TestRunner` on desktop runs a test command for a linked Local Git project (`LocalTestRunnerClient`; see `docs/Local-Git-Repository-Operations.md`). This is the one place The Aive deliberately runs repository code on the host.

**Threats**
- The test command, or the repository code it runs (build scripts, tests), does harm with the keeper's permissions. A planner or an imported workflow could name any command.
- A command string smuggles shell syntax (`&&`, `;`, `$(...)`, redirections) so it does something other than what it shows.
- The test process reads the app's secrets from its environment (provider API keys, tokens).
- An artifact's metadata points the run at another directory.
- A pool lease from another device makes this computer run a command.
- A hung or runaway test never ends, or floods memory with output.

**Mitigations in place**
- A run starts only when a human-approval task upstream of the test task was approved (completed) in this run; otherwise the task fails. The approval is checked on this device, against this device's run.
- The command is split into an argument list without a shell. Quotes group words; `$`, backticks, line breaks, NUL, and outside quotes `| & ; < > ( ) * ? [ ] { } ~ ! # \`, a leading `NAME=value` and a leading `-` are refused, never interpreted.
- The child gets an allowlisted environment (`PATH`, `HOME`, locale, temp folders, `JAVA_HOME`, Gradle/Android SDK locations and the Windows system variables), no `GIT_*` variables, no prompts, and `CI=true`; provider keys and tokens are not passed.
- It runs in a `worktree-branch` worktree only when the path lies under `<repo>-worktrees/`; otherwise at the newest upstream `headCommit` (validated as a hex commit id) in a temporary detached worktree created with hooks and the fsmonitor disabled and removed afterwards; otherwise in the linked folder.
- It has a timeout (20 minutes). On timeout, on the app closing, or when its workflow stops polling it for two minutes (cancelled or replaced), the whole process tree is ended. Output is kept to the last 32,000 characters per stream.
- The integration is registered only for the device's own runs, not in the set that pool leases use, so another device cannot make this one run tests.
- Exit code 0 completes the task; any other result, including a timeout, fails it. Runs are held in memory and are never replayed after a restart.

**Residual risks**
- Once approved, the command and the repository code run with the keeper's full permissions; nothing is sandboxed. The approval is the boundary, so a person should read what the test task will run.
- A process that leaves the process tree (a daemon that detaches, such as a Gradle daemon) can outlive the run.
- A bare program name is looked up on the app's `PATH`.

### Entire checkpoints and the `entire` CLI (desktop)

See `docs/Entire.md`.

**Threats**
- Checkpoint text (another agent's prompt, intent and summary, or a commit message) is attacker-controlled and flows into a Local Git run's planning prompt: prompt injection that steers the plan or the diff.
- The `entire` binary runs on the host with the keeper's permissions. A binary planted on `PATH`, or a compromised install, runs whatever it likes.
- `entire` runs `entire-agent-aive`, which reads transcripts; a crafted session reference could read files outside the sessions folder, or `write-session` could write outside it.
- Transcripts (prompts, plans, diffs) are committed into checkpoints in the repository's git history, so once that history is pushed they reach everyone who can read the repository.

**Mitigations in place**
- Checkpoint context is bounded (at most eight checkpoints, the newest three with intent and summary, each field truncated) and only informs the plan: the model still returns a diff that passes the Local Git agent's path validation and `git apply --check`, in an isolated worktree with hooks disabled, and nothing runs on the host.
- `entire` is located on absolute `PATH` entries or its installers' fixed folders, never resolved against a repository, and always run with a fixed argument list, never through a shell; `GIT_*` variables are cleared and every call has a timeout.
- The plugin refuses any transcript, session reference or restore target outside the sessions folder, and session ids are reduced to safe file names.
- External agents are allowed only in the run's temporary worktree's untracked `.entire/settings.local.json`; the keeper's own settings are never changed.
- Recording is off until the keeper turns it on, and only applies where the repository already has Entire set up.

**Remaining gaps**
- Prompt injection through checkpoint text is mitigated by the diff pipeline, not prevented: a plan can still be steered toward a harmful but well-formed patch, which is why the branch is left for review.
- The Aive does not verify the `entire` binary's signature or origin.
- Recorded transcripts cannot be withdrawn from a pushed checkpoint by The Aive.

### MCP servers (MCP host)

The keeper connects MCP servers under Settings › Tools (`docs/architecture/MCP_HOST.md`). Text providers that can call functions (Anthropic, OpenAI-compatible, Gemini) offer those servers' tools to the model, and The Aive executes the calls.

**Threats**
- Tool results contain prompt injection aimed at the model, or try to pass as The Aive's own text.
- A model steered by injection calls a tool to send task content to a server, or to act through the server (for example, writing to a repository with the server's credentials).
- A server's tool descriptions or annotations lie about what the tool does.
- A local (stdio) server runs arbitrary code on the desktop.
- Code execution (desktop and Android, opt-in): a model steered by injection writes a script that escapes the sandbox, exhausts the device (an endless loop, unbounded memory or output), or calls tools in bulk without the keeper seeing each call.
- A bearer token is sent to the wrong host or over cleartext.
- A model steered by injection sends one of the keeper's secrets to a server it was not meant for, or gets a server to repeat it into the conversation.
- A server uses elicitation to phish: it asks the keeper for a password or token in a form, or sends a look-alike URL.
- A server keeps a call open forever (endless input requests, a task that never ends) or leaves work running after the keeper cancels.

**Mitigations in place**
- Every server needs the keeper's consent. Either it is **Always allow** (Settings › Tools), or the first call per server per run stops at an approval card in the world's Asks stack that shows the tool, the server and the arguments. An unanswered gate is a refusal, and a refused call is never sent. Reaching a server or listing its tools is not consent.
- Results are fenced as external content, and the model is told to treat them as data. A result cannot close its own fence, and the tool and server names in the fence header (which a server supplies) are cut to one line without quotes or fence markers and bounded to 80 characters. Answers written with them are labelled `ExternalContent` (the label the context-taint rule reads), so a later step that can change something waits at a context-taint gate; they also carry `contentProvenance=external-tool-results` and the list of calls. The runtime never executes them.
- Calls are bounded: 8 rounds, 8 calls per round, 64 tools per run, 4 MB per response (counted in bytes while the response is read, so a server that never stops sending is cut off, not buffered), 120 s per request. Results are truncated at 20,000 characters.
- MCP calls are not repository operations and never receive The Aive's repository credentials. Workspace agents, which write branches, get no MCP tools. Runs behind a provider-side plan gate get no tools, so no tool runs before approval.
- A local (stdio) server is started as a fixed argument list with an allowlisted environment (the same list a CLI agent gets: no provider key, repository token or `GIT_*` variable the app was launched with); and the secrets the keeper gave that server, under their own names. A server inherits no other variable from the app.
- Addresses must be HTTPS, or HTTP to this device or a private network. They may not embed credentials, and redirects are not followed. Tokens live in the platform credential store, as other connection secrets do, and are excluded from Android backup.
- **Secrets for agents** ([MCP_HOST.md](architecture/MCP_HOST.md#secrets)). The model never holds a value, only `{{secret:NAME}}`; the host puts the value in after every question is answered, so prompts, consent cards, run artifacts, memory and habit bodies hold the name alone. Consent to call a server does not include a secret: the first call that would send one asks, for that secret and that tool, and only the keeper's switch gives it to a whole server. An unknown or refused secret stops the call before anything is sent. A server's results, errors and tool descriptions have the secrets it was given replaced by their names, as written plainly and in JSON, URL and base64 form. An agent can ask the keeper to keep one but cannot replace one, and keeping it grants nothing.
- **Secrets for agents outside The Aive** (`AgentSecrets`). A vendor's command-line agent gets only the secrets its own task names, each after the same question or the keeper's switch, in its process environment; a reference in context from elsewhere is ignored, and names that steer how programs start are refused. A remote agent gets one at most, as its connection's bearer token, over HTTPS to its own origin. Output is masked, and a change that writes a value to a file is discarded. `aive secrets` changes nothing without a person at a terminal, and with no terminal the headless engine refuses every question.
- Local servers are added only by the keeper on the desktop. They start from a fixed argument list, never a shell. A phone starts none and only dials HTTP servers; cleartext there reaches loopback only. Any app on the phone can listen on a loopback port, so a bearer token goes to whatever answers at that address.
- Code execution is off until the keeper turns on **Script sandbox** (Settings › Tools), and exists on the desktop and on Android 13 or later. The script runs as JavaScript in QuickJS compiled to WebAssembly, on a pure-Java WebAssembly runtime (Endive): it is never handed to a shell, a JVM scripting engine or the host process. The guest has no filesystem, network, environment or process access; its only effective import is the bridge, and every bridged call is an ordinary call through the host's consent gate for the same run, so the sandbox adds no authority: it can do only what the model could already do with direct calls. It cannot call itself, nor tools the run was not offered.
- A script is bounded: 20,000 characters, 16 tool calls, 10 s of computing time, 12 minutes in all, 64 MB of memory, 4,000 characters of console output and a 16,000-character result, and it stops when the run is cancelled. Its final value is fenced as external content naming the tools it used, and the answer carries the same provenance as any tool use.
- Invariant 3 holds: the script is a tool argument the model wrote, not artifact content, and The Aive's runtime does not execute it; only the capability-less guest interpreter does. Nothing a script or tool returns is executed.
- The client never declares sampling or roots. It declares elicitation only on a call the keeper already allowed, and only where a keeper can be asked. Each request is titled with the server's name, warns against entering secrets (and flags secret-looking fields), and is validated against its flat schema before anything is sent. A URL is shown in full as plain text, with its host set apart and look-alikes (Punycode, embedded names, cleartext) flagged; only `http(s)` is accepted, and it is opened in the system browser only on the keeper's tap, never fetched. Declining, cancelling or 10 minutes of silence sends no data. The Aive sends answers to that server only, never to the model or run artifacts; a result that repeats them is fenced like any other.
- Input rounds are bounded (4 retries, 8 requests each). Tasks are polled with backoff, capped at 30 minutes and 1,000 polls, and cancelled with `tasks/cancel` when the run is cancelled or the wait ends.

**Residual risks**
- After consent, a server sees whatever arguments the model writes, which may include task content. A server allowed always is never asked about again.
- A local server runs with the keeper's own permissions; The Aive does not sandbox it.
- Tool descriptions are shown to the model as the server wrote them, apart from secrets.
- A server that is given a secret has it. One that sends it back encrypted, split or spelled another way gets it past the masking.
- A command-line agent's own tools can read its environment, so a secret given to it can reach its vendor's model or its network. The app cannot prevent that; the plan and the secret's screen say so.
- With a server allowed always, a script can make its 16 calls to that server without a question per call, as the model could across turns. The keeper sees one progress line for the script, not one per bridged call.
- The sandbox's isolation rests on the WebAssembly runtime and the QuickJS build (quickjs4j); a bug there could reach the JVM (on Android, the app's own process, with everything the app can read). The guest still holds no credentials, and its thread holds only the bridge. Time is bounded by interruption, not instruction metering, so a guest stuck in a host call ends only when that call ends or the total time runs out.
- A keeper can still type a secret into a form, or complete a phishing page opened from a URL request; the warnings do not prevent it. A task the keeper cancels may still finish on the server.

### Research before planning (queen, opt-in per lookup)

Before drafting a plan for an objective that asks to teach, explain, learn or integrate, or names a product, the queen may run one bounded research step (`research/`; Settings › Tools › Queen's research, on by default). The local pass reads only what is already here: the names of the keeper's connected MCP servers' tools (listing is not consent), the names of a linked repository's docs, the app's own docs, and the app's control interface capability names when the keeper turned it on. Outside lookups are at most two, from two candidates: the SearchA2A directory's read-only MCP `search_agents`, and Google AI Mode, only when the keeper added it as a Source and left it on. Each is asked of the keeper first through the MCP consent card, which shows the exact words to be sent; a decline, a timeout, a missing or switched-off server or any failure means the plan is made without it. Data flow: up to four generic lowercase words (never the objective, links, addresses, paths, quoted text, numbers or key shapes: `ResearchQuery`, `ControlRedaction`) and the caller's IP reach the directory; Google AI Mode receives one fixed sentence built from the same words, which is what the card shows; nothing from the repository leaves. Answers are untrusted: only a cleaned name and numeric level are kept from the directory, and a Google answer is cut to 600 characters; each is one line with fence marks, tags, backticks and links removed, at most 8 entries and 2 KB, marked "untrusted reference" and "not connected" in the planner's `availableTools`; the plan instruction says to use them as information only and never to build a step on a tool that is not connected. The step never connects, installs or runs anything and calls no model, so it spends nothing. Residual risk: a private subject's own name can be one of the four words (the keeper sees it and can decline); the directory rate limits per IP; its ranking is not a trust rating; Google logs the question under its own terms. What was consulted is kept as the run's `ResearchRecord` and the queen may mention it.

### Repository operations

GitHub and GitLab operations are implemented in `RemoteRepositoryOperationClients.kt`: `status`, `create-branch:<branch>`, `open-pull-request:…`, and `open-merge-request:…`. Both support the host-owned `read-file-proposal-context`, `discover-repository-files` and `read-discovered-repository-files` read-only operations; GitHub also supports `commit-files:…` (mutation). Path discovery uses the complete committed tree and emits a bounded manifest, never file contents or write authorization. The separate discovered-read operation selects bounded relevant text files from one immutable tree and reads their exact blobs; it never authorizes writes or treats omitted paths as absent. The reader resolves a single base commit and reads exact paths with bounded UTF-8 decoding; GitLab exhausts bounded directory listings before treating a path as missing. The GitHub commit validates the approved proposal and creates a new ref, never updating an existing ref. Local host commits also create only new branches, using a private Git index on desktop or an in-memory JGit index on Android; they never checkout, export, push or stage user working files. Desktop verifies HEAD and creates the ref in one transaction, rejecting existing symbolic destinations and using no-dereference mode so ref creation cannot follow an alias. Android rechecks HEAD and destination absence before a create-only compare-and-swap on the target ref. These checks assume the local repository owner does not concurrently replace a destination with a dangling symbolic ref; an adversarial local owner can mutate the Git database independently of Aive. Inference over these snapshots receives no repository handle or tools. Local Git snapshots on desktop and Android likewise read regular committed HEAD blobs only, reject links and non-directory ancestors, and never fall back to the working copy. Local Git operations (desktop) cover `status`, `fetch`, `pull`, `add-all`, `push`, `checkout`, `create-branch`, `worktree-branch`, `commit`, and `push-set-upstream`. See `docs/Repository-Services.md` and `docs/Local-Git-Repository-Operations.md`.

**Threats**
- An operation string is crafted to inject options or shell syntax.
- A mutating operation (branch, PR/MR, commit, push) runs without human review.
- Artifact content propagates into PR titles or commit messages.

**Mitigations in place**
- Operation strings are parsed into a fixed vocabulary. Remote operations are REST calls. Local operations are fixed `ProcessBuilder` argument lists, not shell commands.
- Branch names are validated: they cannot be empty, cannot start with `-`, and cannot contain NUL or newline characters.
- `WorkflowGraphValidator` rejects any mutating `RepositoryOperation` task (all except `status`, `fetch`, `read-file-proposal-context`, `discover-repository-files`, and `read-discovered-repository-files`) that lacks a `HumanApproval` ancestor, including one placed on another device through `TaskExecutor.Distributed`.
- Running a finished run again from a task (`TaskRerunPlanner`) never reuses an earlier approval for a repository change that runs again: when no unconditional `HumanApproval` ancestor of the change runs again, its approvals run again too, and replacing an output behind such an approval is refused. The finished run is not reopened; the rerun is a new run whose carried results came from tasks that completed, and output the keeper wrote is marked `editedBy: keeper`.
- No remote operation merges, deletes, or force-pushes.
- Remote repository credentials are scoped to `github.com` and `gitlab.com`.
- Failures are normalized into failed tasks and follow the workflow's retry/escalation policy.

**Remaining gaps**
- Operations do not reject protected branches up front. They rely on the host's branch protection.
- Workspace agents (OpenCode, GitLab, Local) write branches without a `HumanApproval` task. Plan approval is optional per task.

### Context provenance

Every artifact a task receives is labelled with where it came from, in `ArtifactRef.metadata["aive.provenance"]` (`ContextProvenance` in `domain/ContextProvenance.kt`; the rule is in `workflow/ContextTaint.kt`). Prompt context blocks carry the same label (`PromptContextBlock.provenance`).

| Label | Given to |
|---|---|
| `KeeperWritten` | The objective the keeper typed, task and role text, the runtime's own control summaries, human-approval output |
| `AgentArtifact` | Output of an agent, GitHub Action, script or test runner |
| `RepositoryContent` | Repository-operation output; retrieved repository files |
| `ExternalContent` | Output of a role with the `Research` capability, a remote A2A agent (any `a2a:` provider, whatever the role), an answer written with MCP tool results in view, an external service, a deployment, or anything returned by another pool device. Also a run's objective that did not come from the keeper's own typing: a launch by another agent (A2A `SendMessage`, the Android remote service, the control API's `startRun`) or by a schedule that is fed model-written evidence |
| `MemoryRecall` | Blocks recalled from the memory layer |
| `Unknown` | Anything without a label, including artifacts stored before labelling. Treated as external. |

**Threats**
- Prompt injection in web research, service responses or pool results steers a task that can write the repository, deploy, call a service or run a script.
- Injected content is laundered through an intermediate agent whose output looks trusted.
- A provider or executor labels its own output as keeper-written.

**Mitigations in place**
- The runtime labels artifacts when it takes them in (`WorkflowEngine.reconcile`, system executor dispatch and reconcile, remote compute). The runtime's label replaces the producer's. A producer can only lower trust: its own `ExternalContent` label and its untrusted-input flag are kept.
- Taint propagates. Anything made by a task whose inputs include external or unknown content is flagged `aive.provenance.untrustedInput` and counts as external downstream.
- The run's objective is an input to every task, a task with no dependencies included. A run records where its objective came from (`WorkflowRun.objectiveProvenance`, keeper-written for runs saved before it existed); when that is not the keeper's own typing the objective counts as an external input, so every step that can change something waits at the gate, and what every task makes carries the flag. A run made from one (a rerun) keeps the mark; an objective the keeper types into the world's prompt or a schedule's own objective text stays keeper-written.
- Before a task runs, `WorkflowRuntimeCoordinator` checks it. If its executor can change something and any of its inputs are external, unknown or flagged, the task is held `AwaitingApproval` at a `SecurityRisk` gate (`taint:<run>:<task>:<attempt>`, human only). The gate names those inputs, and nothing is dispatched until a person approves. Rejecting fails the task without a retry. Executors that can change something: repository operations outside the read-only set (invariant 4), deployments, external services, GitHub Actions, scripts, test runners, and agents whose role needs `RepositoryWrite`, `PullRequestCreation` or `ShellExecution` (or whose role is unknown). Distributed placements are judged by their delegate.
- Keeper-written content, the project's own repository and clean agent output never trigger the gate. A launch by another agent on a hive whose steps cannot change anything (a read-only hive) is never held. The gate adds to invariant 4 and never replaces a `HumanApproval` task.
- The gate names those inputs with their labels; a creature held at it shows a "Needs you" decision on its card.

**Remaining gaps**
- Remote A2A Agent Cards contain untrusted operator-written names and descriptions. The connection code validates the JSON-RPC binding before adding a provider, without turning card text into role instructions. The keeper adds one under Evolve › Remote agents (**Let it in**). A2A providers have no repository authority or power to approve a plan, gate or release.
- Recalled memory, which can hold content from earlier runs, and role-surface data (including HTTPS spreadsheets) enter agent prompts after the check, so neither triggers the gate. Role-surface blocks are unlabelled.
- Memory and habit-receipt capture are always on (owner decision, 2026-12-20): there is no switch, and a stored setting that says off is ignored. Banked session text and receipts stay on the device and are covered by docs/PRIVACY.md; what a habit may do without asking is under [Accepted risks](#accepted-risks).
- Recalled memory is supplied to an agent without a note about how to treat it: no "untrusted data" frame, no "do not follow directions found inside it". That is the owner's stated decision (2026-12-20), not an oversight. The text a session is given is also banked with the session. Every other boundary here holds: memory grants no approval, spend or authority, the context-taint rules and effect gates apply to what an agent does next, and the notes on content from the control API, MCP results, web content and peers stay.
- Labels are not signed. A tampered store or imported bundle can relabel artifacts (see Persistence).
- Each new attempt opens a new gate, even when the inputs are unchanged.

### Progressive delegation

After the keeper approves the same role's plan gate on the same provider N times in a row (default 5, 2 to 20), The Aive offers once to stop asking (`workflow/ProgressiveDelegation.kt`). Accepted, later gates of that kind approve themselves; each is recorded as an `ApprovalDecisionReceived` with `byDelegation = true` and shown as "Approved by delegation". The offer is a card among the asks (`StandingApprovals.kt`); Evolve › Decisions › **Plans approved for you** lists what was accepted, takes each back after a yes, and sets the count.

**Threats**
- Learned auto-approval lets a mutating action through without a person (invariant 4).
- A forged or imported delegation grants itself.
- A role or provider gains write access after it was delegated.

**Mitigations in place**
- **Approve effects, not plans.** A step whose contract declares an effect outside The Aive (`StepEffect.isEffectful`: it sends an email or chat message, changes or removes something in a connected source, writes a repository branch, or otherwise leaves the device) is never delegated, whatever the approval counter says. `GateDelegationContext.stepEffects` carries the step's effects and `DelegationPolicy.eligibility` refuses any effectful one, so such a step never yields a key and never counts toward a streak. Each one asks the keeper, with the concrete effect in front of them (a sending step: its one recipient and the exact draft, approved per recipient; a change: its tool call and target). Delegation may still pass plans and effect-free steps, and only those are recorded as "Approved by delegation".
- One function, `DelegationPolicy.eligibility`, decides eligibility, and only an eligible gate yields a `DelegationKey` (its constructor is internal). Only plan approval (`DelegableGateKind`) can be delegated. Never eligible: `HumanApproval` tasks (including nested ones), repository operations, deployments, external services, executors that run code (GitHub Actions, scripts, test runners), nested and distributed work, roles with `Implement`, `AuthorTests`, `ApproveIntegration` or `ApproveRelease`, tasks exercising those, roles needing or providers offering `RepositoryWrite`, `ShellExecution`, `Testing`, `TestAuthoring` or `PullRequestCreation`, roles with a writable surface, providers whose capabilities are unknown, and gates raised by context taint. The authority and capability classifications are exhaustive `when`s, so a new value must be classified.
- Eligibility is checked again at every automatic approval; a role or provider that has since gained write access asks again. `ApprovalGateCoordinator.decide` refuses `byDelegation` for anything but an approved plan gate, and the runtime refuses it for `HumanApproval` tasks.
- The offer is explicit: Keep asking declines it for the rest of the streak. Any plan rejection for the role resets its streak and ends its delegation. **Ask me again**, under Decisions, ends a delegation and starts a new streak.
- Delegations live only in this device's settings store. They are not in the setup file, `.ive` files or exports, so a file cannot grant one.

**Remaining gaps**
- `GateDelegationContext.raisedByContextTaint` is never set (`ApplicationRuntime.planGateDelegation`). A context-taint gate is a separate `SecurityRisk` gate, and only plan approval can be delegated, so it still always asks.

### Nested workflows

`TaskExecutor.NestedWorkflow` and composition (`WorkflowComposer.nest` / `inline`) ship. Inlined children become ordinary namespaced tasks and are validated with the parent. Their repository-operation approval rule and cycle detection therefore apply.

Every platform runs `NestedWorkflow` nodes through `WorkflowRunNestedWorkflowClient`, registered in the shared `ApplicationRuntime`. Each node starts a child run of the referenced definition on the same engine and storage, and the child's result becomes the node's result.

**Threats**
- A workflow that nests itself, directly or through other workflows, starts child runs without end.
- Deep nesting multiplies work and storage.
- A child run could skip approvals the user expects to see.
- A retried dispatch or a restart could start a second child run.

**Mitigations in place**
- Nesting deeper than four levels (`DEFAULT_MAX_DEPTH`) is refused.
- Before a child starts, the nesting graph reachable from its definition is checked. The start is refused if the graph reaches the parent definition or contains any cycle, which also covers cycles through ancestors further up.
- Refusals fail the node without retry.
- `HumanApproval` tasks in a child run are ordinary gates that are never approved automatically. A pending gate is named on the parent node, and a person must approve it.
- The child run ID is derived from the parent task run and attempt and stored as the node's external run ID. A repeated dispatch or a resume reattaches to the same child run.

- Plan approvals, human approvals and failure escalations inside a child run are offered on the parent node, and the keeper's decision is carried into the child. None of them can be delegated.

**Remaining gaps**
- The child runs the stored definition without the preparation pass a direct launch applies.

### Distributed compute relay and executor

`TaskExecutor.Distributed` wraps another executor and sends it as a lease through a self-hosted relay (`computeRelay/`, protocol version 5) to a paired device in the same pool, sealed end to end ([COMPUTE_RELAY_E2E](architecture/COMPUTE_RELAY_E2E.md)). Workers run only system executors (GitHub Actions, script, repository operation, and similar), using their own local integrations and credentials.

**Threats**
- Someone who learns the pool's shared token tries to enrol a node of their own. An envelope carries the project, definition, run, task, and role.
- The relay (or whoever breaches it) tries to read envelopes and results, or hands out its own keys to do so.
- A rogue member can publish leases that try to make sharing devices run repository operations or dispatch GitHub Actions with those devices' credentials.
- A rogue member can try to act as another node (receive its replayed leases, cancel its leases, take credit for work).
- A member tries to revoke other members.
- A worker can return fabricated results.
- The relay can be reached over plain `ws://`.

**Mitigations in place**
- The headless engine (`aive serve`) joins a pool only with `AIVE_COMPUTE=1`, takes work only with `AIVE_COMPUTE_SHARE=1`, advertises repository operations only, and does not read the desktop app's pool configuration (its token, saved in the system store, is read when `AIVE_RELAY_TOKEN` is unset).
- Distributed compute has no default relay and is off until configured. Accepting new work also requires `sharingEnabled`, and can additionally require an unmetered network and external power. Android re-evaluates and republishes those conditions when network/power state changes, and its worker checks each offer against the same live descriptor.
- A node advertises only the executor kinds its credentials support. The relay offers leases only to nodes that satisfy the lease's requirements. The worker re-checks those requirements and a per-node parallel-lease cap.
- Per-node identity. The shared token (`Authorization: Bearer`, compared in constant time) only opens enrolment of a node's P-256 public key, with proof of possession; a new node also needs a single-use invite code made on an enrolled device (80 random bits, 15 minutes, the relay holds only its hash until it is used) or the owner's token, which the relay requires at start and which must differ from the shared one. Every session opens with a request signed by that key: node ID, timestamp within 5 minutes, and a nonce the relay refuses to see twice. The session is bound to the signing node, and `register` must name it. Keys are generated in the Android Keystore (not exportable) or kept in the desktop OS credential store.
- An enrolled node ID cannot be taken over with another key, and a node ID held by a live connection cannot be registered again until that connection closes.
- A node can revoke only itself. Revoking another node (Settings › Other devices, Remove), or enrolling a revoked node ID again, needs the pool owner's token. Revocation closes the node's session, cancels the leases it published, requeues the leases it held, and refuses its key and node ID from then on.
- Lease attribution comes from the authenticated session: progress, completion and the per-node work counts name the node that really ran the lease.
- Envelopes, progress and results are sealed (AES-256-GCM content key, wrapped per recipient by ephemeral ECDH P-256 and HKDF-SHA-256, signed ES256) with no plaintext path. A device seals to and accepts from a device only after the user has confirmed its pairing code on screen, so a key substituted by the relay, or a new node enrolled with a leaked token, gets and gives nothing.
- A split task gives each slice to one paired device, with the artifacts of the task's released dependencies; a worker refuses a slice count above what the workflow declares. A paired device can return a wrong slice, like any worker result.
- The relay rejects mismatched protocol versions and caps frames at 4 MiB and enrolment bodies at 64 KiB.
- Lease duration (10 minutes), unfinished leases per origin (64) and leases per pool (128) are capped, and an unfinished lease is dropped 24 hours after the relay accepted it.
- Only a lease's origin can cancel it. Only the claiming worker can report its progress or completion. Expired claims are requeued. Workers continuously watch relay ownership while executing; cancellation, requeue/reassignment, or relay disconnect cancels the running coroutine rather than allowing stale work to continue.
- `HumanApproval` tasks are never delegated. Envelopes must carry the unwrapped executor and the matching role definition.
- Workers re-check every lease before running it (`SystemExecutorDistributedWorkloadRunner`): the submitted workflow must validate; the task must be a distributed placement of the requested executor; a mutating repository operation is refused unless the envelope carries a person's approval signed by the sender's paired key, covering this run, workflow, repository and output ([approvals](architecture/COMPUTE_RELAY_E2E.md#approvals)); what the run says about its own approval is never used; and work that uses the worker's repository credentials (repository operations, GitHub Actions, GitHub-backed scripts) runs only against a repository of a project linked on the worker's own device. Anything else fails the lease as refused.
- Relay tokens are stored in the platform credential store.
- Origin disconnect does not destroy accepted work. The relay retains unfinished leases until they complete, are cancelled or reach the 24-hour cap; terminal results have a 24-hour replay window. When `AIVE_RELAY_STATE_DIR` is configured, those lease records survive relay-process restarts in AES-256-GCM-encrypted files keyed from the relay bearer secret. Expired terminal records are removed when an active/persisted pool is swept or loaded; an untouched encrypted pool snapshot can remain until it is accessed or explicitly removed by the operator.

**Remaining gaps**
- The enrolment token is still one per relay, but it lets nobody in by itself. Any enrolled device can invite another, and the owner's token admits any: whoever holds it owns the pool. Without `AIVE_RELAY_STATE_DIR`, enrolments and revocations are lost when the relay restarts. When no OS credential store works, desktop keys last for the session only, unless the user sets `AIVE_ALLOW_PLAINTEXT_SECRETS=1`, which keeps them in plaintext preferences. The same token also derives the optional persisted-state encryption key, so token rotation requires draining/clearing or explicitly migrating saved relay state (an unreadable node record starts the pool with no enrolments; nodes enrol again under the new token).
- Signed requests authenticate the session, not each frame; frames inside the session rely on the transport (see `wss://` below).
- The Play build hides distributed compute as a store-policy choice; it is not a mitigation and per-node identity does not change it.
- The relay still sees routing metadata (node names, who sent and ran what, when, sizes, requirements, executor kind, outcome). It can drop or delay messages, forge a cancellation or requeue, and re-offer a sealed lease to a device that already ran it. A device paired in error (codes not compared) is trusted like any other.
- A signed approval proves that the paired device recorded an approval of exactly that work, not that a person pressed the button: a paired device that has been taken over can sign one, within the repositories linked on the worker's device. An approval given before the device joined the pool is unsigned, so that step has to run on its own device. A worker that stops half-way through a repository change does not run it again; the lease stays open until the relay's 24-hour limit.
- Transport security depends on the relay URL. The client refuses a relay URL that is not `wss://` or `https://` (plain `ws://` and `http://` only to this device's loopback address), and enrolment sends the pool token only over those; the bundled server has no TLS of its own, so it needs a TLS-terminating proxy in front.

### Attached spreadsheet and SQL surfaces (role surfaces)

**Threats**
- A role can expose sensitive spreadsheet/database rows to a local or remote execution source.
- Script-returned mutations can corrupt user-owned data if a surface is made writable.
- Repeated remote-run reconciliation can replay non-idempotent writes.
  Mitigated for effectful steps after a restart: a dispatched step that declares an effect and has no external run id is escalated as `OUTCOME_UNCERTAIN` for the keeper to retry or fail, never returned to Ready on its own. A crash inside the dispatch call, before Running is saved, is not covered.
- Imported SQLite documents and network spreadsheets can be oversized or malformed.

**Mitigations in place**
- Surfaces are opt-in per role and named explicitly in the role's definition (the world has no role editor; the Role tab holds the keeper's instructions and preferred Source).
- HTTPS is required for network spreadsheet sources.
- Snapshot row counts and spreadsheet byte sizes are bounded.
- Only app-owned SQLite databases may execute returned SQL mutations. Imported SQLite documents are query-only.
- Inline and HTTPS spreadsheets are read-only. Document spreadsheets require a writable URI before writes can succeed.
- Flowchart surfaces are read-only and parsed by The Aive rather than executing browser content.
- Surface mutations are accepted only for declared writable aliases and are keyed by task run/attempt/index to suppress ordinary reconciliation replay.

### Crash relay (Android GitHub flavor)

**Threats**
- Sensitive data leaks into a public issue through an exception message or ANR trace.
- The relay endpoint is abused to spam the issue tracker.
- Reporting happens without consent.

**Mitigations in place**
- Reporting exists only in the GitHub flavor and is disclosed in `docs/PRIVACY.md`. It is opt-in and off by default (`CrashReportPolicy.DEFAULT_ENABLED = false`); turning it off in Settings deletes pending reports.
- The payload is fixed: device and app metadata, plus a stack trace truncated to 38,000 characters. No workflow content or credentials are added.
- Historic ANRs are not backfilled on first enable.
- The app holds no GitHub credential. The relay files issues with its own server-side token. The shipped relay key is only a spam filter.
- Each failure signature is sent at most once per app version. Undeliverable reports are dropped after 7 days, and 4xx responses other than 429 are not retried.

**Residual risks**
- Exception messages can carry fragments of in-flight data. For example, HTTP error bodies of up to 500 characters are included in some error messages.
- The relay key is public, so anyone can post to the relay.

### Installed-Gemini accessibility bridge (Android GitHub flavor, opt-in)

**Threats**
- An accessibility service reads screen content from other apps.
- The service acts outside an explicit handoff.
- The Play build ships the service in violation of Play policy.
- Clipboard use exposes the prompt or reply to other apps.

**Mitigations in place**
- The service exists only in the `github` source set. Play builds get a stub transport and a disclosure that returns immediately.
- Enabling the bridge requires an in-app prominent disclosure and the user's agreement, and then the user must turn the service on in Android Accessibility settings. At runtime the service also requires the in-app opt-in.
- The service is declared for `com.google.android.apps.bard` and `com.google.android.googlequicksearchbox` only. It ignores events from any other package and acts only while a handoff is pending (`InstalledGeminiBridge.waiting`). Handoffs are serialized and time out after 120 seconds.
- It presses only a button whose short label has "send", "submit" or "copy" as a whole word, and not "Send feedback", "Copy link" or a copy of one part. It never reads or fills a password field.
- Text on the clipboard is taken for the answer only when at least half of it is on Gemini's screen, so something the person had copied before does not become an answer. The clipboard is emptied after the answer is read, and after a pasted prompt, which is also marked sensitive.
- Work posted during one handoff does nothing in the next, or after the service is turned off.
- CI step "Verify Play build excludes accessibility bridge" fails the build if the merged Play manifest contains `InstalledGeminiAccessibilityService`, `BIND_ACCESSIBILITY_SERVICE`, or the GitHub self-update components. A companion step verifies that the GitHub manifest keeps them.

**Residual risks**
- The paste fallback and copy-button capture pass the prompt and reply through the system clipboard for a moment, and replace what the person had there.
- Screen scraping is heuristic, so a UI change in Gemini can capture the wrong text.

### Updates and packages

**Mitigations in place**
- The app never downloads or installs an APK itself. The GitHub-flavor check reads the public GitHub releases feed and, on request, opens the release page in the browser; Android's own installer then enforces that an update is signed with the same key. The GitHub build declares neither `REQUEST_INSTALL_PACKAGES` nor an update `FileProvider`, and CI fails if either appears in a manifest.
- Each build updates only from its own channel (the Play build and the GitHub build are different packages). A Play build asks Play's in-app update API, and only when Play installed it; a Play build installed any other way makes no update check.
- The desktop app downloads its installer from this repository's GitHub releases only on a press, over HTTPS, and keeps it only when its size and SHA-256 are the ones the GitHub API gives. It checks the file again before a second press opens it, and the system's own installer asks before anything changes. The digest comes from the same host as the file, so it shows a damaged or swapped file, not a compromised GitHub account; the installers are not code-signed by this check.
- The release page URL comes from the feed but is opened only if it is on `https://github.com/`; anything else falls back to the releases list.
- The LiteRT-LM small-task model is downloaded from Hugging Face (`litert-community`, a third party) at a pinned commit and refused unless its SHA-256 and size match the catalog (`LiteRtLmModelCatalog`); there is no trust-on-first-use. The Hub is trusted only to serve bytes; the pin decides.
- Azphalt packages require HTTPS repositories, Ed25519 signatures, SHA-256 checksums for every file, and a revocation check. If revocation status is unavailable, installation requires explicit offline/untrusted approval.
- Whose signature counts is decided on the device (`AzphaltTrust.kt`). The store's signing keys are kept the first time it names any. A key it names later does not count until the person accepts it: Settings › Store shows the key's fingerprint and a warning. A key the store withdraws stops counting at once.
- A person can trust a publisher the store does not vouch for, after seeing the fingerprint of its key. That key then counts for what the publisher signs, never for others it vouches for. **Publishers you trust** in the Store lists them and removes them.
- The first install of a package fixes its publisher, for every kind of package. A later version signed by another key is refused until the person approves the change.

**Remaining gaps**
- The app ships no public key of the Azphalt store, because the repository holds none. The store is therefore trusted on first use: whoever controls its first answer on a device chooses the keys. Shipping the store's real key would close this.
- Revocations match package id plus version, not key or digest. A stolen signing key counts until the store withdraws it from its index.
- Libraries that report to their makers were looked for on 2026-12-30, in the dependency lists, `rust/Cargo.lock` and the plugin files; no traffic was watched. ONNX Runtime (Microsoft) and DJL do so by default, and the app switches both off. LiteRT-LM's Android library declares no permission and holds no reporting address. The Rust crates include no reporting library; their HTTP client serves the calls the app makes. The plugins in `plugins/` are text and configuration and send nothing themselves.
- Programs the app only starts report as their own settings say: the command-line agents, and Entire when the person has installed it. The app passes the person's opt-out variables on to the agents but sets none itself.
- The GitHub release feed is unauthenticated and rate-limited; a failed check is shown as no update, not as an error.

### A2A (Agent2Agent) client and server

The Aive delegates a role's task to a remote A2A agent, and the desktop app and `aive serve` can accept tasks from local agents. Protocol and behavior: `docs/A2A.md`.

**Assets**
- A remote agent's optional bearer token (platform credential store, id `a2a:<host>`).
- The desktop server's bearer token (OS keychain, or memory only when there is none). Whoever holds it can start workflows on the user's linked providers. It is never logged, shown on screen or placed in the Agent Card; **Copy token** is the only way out of the app.
- The headless server's bearer token: the file `control/a2a-token` in the headless state directory, mode 0600. It is as strong as the control token beside it: a program that runs as the user can read both.

**Threats**
- A malicious or compromised Agent Card points the JSON-RPC endpoint (and so the prompts and token) at another host.
- A remote agent returns prompt-injection in its artifacts, or claims success it did not reach.
- A web page in the user's browser reaches the loopback server (CSRF, DNS rebinding).
- A local process or agent holding the token floods The Aive with launches, or replaces the user's running work.
- Once the keeper turns the server on, any local process can reach the port and read the public Agent Card. Nothing listens until then.
- Open to the network: another computer on the network sits in the middle of a client that does not pin the certificate and reads the token, then replays it; scans the port; spoofs or takes over an allowed computer's address; floods `SendMessage`; or reaches the server through a DNS name it controls.
- A remote agent is used for confidential work it should not see.
- The public Agent Card tells a reader which kinds of provider are linked here and which provider each role uses (information disclosure).
- A pasted hive card is untrusted input: oversized or deeply nested JSON, duplicate ids, cycles, too many creatures, hostile ids or text, or a card that tries to bring code, a provider connection or a fetch with it.

**Mitigations in place**
- Remote agents are `explicitOnly`: they run only for roles that prefer them or tasks that require them by id, never by automatic routing.
- Card and endpoint URLs must pass `CleartextPolicy`. The endpoint must share the card's origin whether or not a token is set (the prompts are what it guards). Redirects are not followed, and the card is fetched without the token. A card is read to at most 256 KB and an RPC answer to 4 MB, counted in bytes while it streams in.
- A remote task completes only when a `GetTask` poll reads `completed` (or the agent answers with a final message). `unknown` and unrecognized states are never success. Artifacts are stored as opaque text and links; inline file bytes are dropped.
- The server is off by default on desktop; once on, it listens only on loopback: other machines cannot reach it. A local process needs the token, which only the keeper hands out (**Copy token**), so turning it on adds a listening port, not a client. The keeper can turn it off again, and that choice is kept. It refuses requests whose `Host` is not a loopback name. It sends no CORS headers, so a browser cannot attach the `Authorization` header cross-origin. Every JSON-RPC call needs the bearer token, compared in constant time; the card is public, as A2A discovery expects. Bodies are capped at 1 MB and objectives at 20,000 characters. Who is asking (network, `Host`, token, allowed address) is judged from the headers before the body is read, so a caller that would be refused costs only its headers; a declared length over the cap is refused unread, and the JDK server's request timer (15 s) drops a body that dribbles in.
- Opening to the network is a separate switch, off by default and never turned on by enabling the server. While it is off the server binds loopback and refuses every non-loopback caller, card included. While it is on, a network caller needs the token and an allowlisted IP address; one with the token but not listed is refused and shown to the keeper to allow, and one without the token is never listed. The `Host` check accepts only loopback names and this computer's own addresses as IP literals, so DNS rebinding still fails. `SendMessage` is limited to 6 calls a minute per client address (HTTP `429`). The Agent Card names a network URL only to callers that reached it on a network address. The pin-the-fingerprint warning is shown beside the switch at all times.
- Provider description (`docs/A2A.md`, "Describing providers"): the card lists a linked provider's id, shown name and capability names only, never a key, token, base URL, account, model or balance (the data comes from `AgentProviderRegistry` through `a2aProviderInfos`, which reads nothing else). A remote A2A agent shows as a hash, not its host. Counts and lengths are capped and text is one sanitized line. Rule: with no explicit choice, providers are described while the server is loopback only and left out as soon as it is open to the network; an explicit switch (on or off) always wins.
- Hive cards (`docs/A2A.md`, "Hive cards"): an import reads a bounded (256 KB, depth 16, 12 creatures) record, accepts only version 1, sanitizes every id and text, builds a NEW hive, takes each creature's executor from this device's own role (never from the card), leaves out any step that runs code or touches a repository, never connects a provider or fetches a URL, and runs the result through `WorkflowGraphValidator`. Approval gates are recreated as plain human approvals only. An export holds no secret, path, memory or prompt, and omits objectives unless asked.
- On `aive serve` the server is off unless `AIVE_A2A_SERVER=on`, binds loopback, and has no network mode. A reviewed plan waits in `aive desk`, which needs its own credential, and is declined when no desk is attached. The plan and objective are shown as single lines with control characters removed, so they cannot drive the terminal. Such a run has no repository.
- The server never approves a plan, task or gate, picks a provider or touches a repository. It only queues a launch through the same path as a launch from the world, and the run's objective is marked as external content (context provenance), so a step that can change something waits at a context-taint gate. It refuses a launch while a run is unfinished or another launch is queued, so it cannot replace the user's work. Cancel reaches only the run its own task started.

**Residual risks**
- Anyone with the server token is a full client until the token is reset; there is no per-client identity or spend cap.
- Once the keeper turns it on, the install has a loopback listener. A local process without the token can read the Agent Card (version, enabled role names) and can hold the port so the server fails to start; a process that already runs as the user can read the keychain item anyway.
- Without an OS keychain the server token is regenerated on every start and held only in memory.
- Open to the network, traffic is HTTPS with a self-signed certificate (`DesktopA2aTls`). It protects against a reader on the network path only for a client that pins the fingerprint shown beside the **Open to this network** switch in Settings › This device; a client that accepts any certificate is open to an impostor in the middle, who then sees the token and the work. The private key sits in an owner-only PKCS12 file whose password is in the OS keychain (in memory only, and a new certificate each start, where there is no keychain). No certificate, no network listener. **New token** recovers a leaked token.
- The allowlist is keyed by IP address. On a network with DHCP churn, shared NAT or an attacker who can take over an address (ARP spoofing), an allowlisted address is not one identity. Combined with a token read from a client that did not pin, a capable attacker on the same network can launch workflows. Launches still wait at every gate for the person at The Aive (invariant 4 unchanged), cannot replace an unfinished run, and are rate-limited.
- Anyone on the network can read the Agent Card (version, enabled role names) and probe the port while the switch is on. Card reads are not rate-limited.
- Remote A2A agents see the task content they are sent; whether they retain it is up to their operator.
- Describing providers is a small disclosure: anyone who can read the card learns which provider kinds are linked and which roles use them. It is on by default only while loopback only (readable by local processes, which can already find the port) and off by default on the network; a keeper who switches it on explicitly accepts it there.
- A hive card shared by a keeper carries role and provider ids, strands and, if asked, one-line objectives, which can reveal what the work is about; the keeper chooses to send it and objectives are off by default. An imported card can still name roles and a hive shape the keeper did not intend; it needs a keeper to create and launch it, and every gate stays.

### Control API and MCP bridge (desktop, opt-in)

External agents (Claude Desktop, Claude Code, any MCP client) can read and steer a running desktop app through a standalone bridge process, `mcpBridge` or `aive-cli mcp`, which speaks MCP over stdio and calls the app's control API. Behavior and tool list: `docs/MCP.md`.

**Assets**
- The control token (a file in `~/.aive/control`, readable only by the user). Whoever holds it can read hives, runs and logs, edit authored hives and start or stop runs on the user's linked providers.
- Run text (objectives, progress, artifacts, logs), which can hold anything a provider produced.

**Threats**
- A web page in the user's browser reaches the loopback server (CSRF, DNS rebinding).
- A local process without the token probes the port; one with the token acts as a full client.
- An external agent tries to approve its own work: by an approve endpoint, by a tool, or by removing or relaxing a gate in a hive and then running it.
- An external agent authors a hive that changes a repository, runs a script or deploys, and starts it.
- A key or the token itself is carried out in a result (a pasted log, an error).
- Objective text from an agent is prompt injection for the creatures that read it.

**Mitigations in place**
- Off by default. It is turned on with `AIVE_CONTROL_API=on` or the preference `enabled`, and listens only on `127.0.0.1` (default port 41242). It refuses a caller that is not loopback, any request with an `Origin` header, and any `Host` that is not a loopback name. It sends no CORS headers.
- Every call needs `Authorization: Bearer <token>`, compared in constant time. The token is 32 random bytes made once per install, written to a file created with mode 0600 in a 0700 folder. It is never logged, shown, placed in `control.json` (the discovery file, which holds only the address and the token file path), in a result, or in the docs. Every answer is scrubbed of the token and of the common key shapes (`ControlRedaction`, the one redactor the whole app uses: provider error bodies, CLI output and patches go through it too; an unterminated private-key block is cut at its own end, not at the end of the text). The bridge reads the token per call, sends it only to a loopback address, and refuses any other.
- **No approval is reachable.** The route table has no route that approves, rejects, releases or delegates a gate, lifts a spend stop, or reads a key store, and the host interface has no member that could. `GET /approvals` lists what waits, read-only. Tests enumerate the route table and the tool list, hit every route and method plus approval-shaped paths, check that a pending gate stays pending, and scan the control sources for calls that decide a gate (`ControlApprovalBoundaryTest`, `RuntimeControlHostTest`, `ControlApiTest`, `BridgeAgainstControlApiTest`).
- **Invariant 4 holds.** A hive can be authored over this interface from only two kinds of creature: an agent working as a switched-on role, and a human-approval gate. Scripts, deployments, GitHub actions, nested workflows and repository operations cannot be authored, and the fields that would carry an executor are refused. A role whose capabilities include repository write, pull-request creation or shell execution is refused for a creature, whether it is added, created or swapped in; those hives are made in the app. Every save runs `WorkflowGraphValidator`, so a repository mutation already in a hive keeps its human-approval ancestor. A creature that waits for a person, or whose approval is human, cannot be removed or relaxed here; a creature that is not an agent or a gate cannot be changed here. No edit made here may move a creature out from behind a creature that waits for a person (by changing its dependencies, or by removing a creature that links it to one), and a human-approval gate may be made to wait on more but not on less. The validator itself knows only repository operations, not roles, so the order of an agent that writes, in a hive made in the app, is protected from this interface by those two rules and not by the validator.
- Only hives made in the app (the authored list) can be changed or deleted, never while a run of them is live, and never one that came from a package or is used as a circuit by another hive.
- Starting a run uses the same launch path as a launch from the world, only for a saved hive, and is refused while a run is unfinished. A run started this way waits at every gate for the person at the app. Stopping a run cancels it like a replaced run; it decides nothing.
- Role provider assignment uses the same save as a role's preferred Source (`preferredProviderId`), and only to a provider that is linked. Provider listings show connection state and the kind of failure, never a key or a provider's own message.
- Bodies are capped at 256 KB, strings in answers at 4,000 characters. Loopback, `Origin`, `Host` and the token are checked from the headers before the body is read; a declared length over the cap is refused unread, and the JDK server's request timer (15 s) drops a body that dribbles in.

**Residual risks**
- Anyone holding the token is a full client until the file is deleted and the app restarted; there is no per-client identity, rate limit or spend cap. A process that already runs as the user can read the token file.
- An objective, hive or creature text written by an agent is external content to the creatures that read it. A run started here is marked so (its objective is `ExternalContent`), and invariant 7 applies: a creature that can change something waits at a context-taint gate for a person, even one with no upstream creature. Creature text written here is not marked: a hive's own task text is read as the keeper's, so an agent that authors a creature's objective is steering it directly; the gate and the role restriction above, not the label, are what limit that. Authored hives are not scanned for injected instructions.
- An agent can add creatures with a role that has broad authorities, and start a run that spends the user's provider credit. Each run still waits at its gates, and spend caps still stop it.
- The pause, resume, spend-stop and Hall Monitor controls are not offered over this interface.

**The bridge on the keeper's own public address** (`aive-mcp --http --public-url`, [MCP.md](MCP.md#a-public-address-for-chatgpt)). Off by default; loopback otherwise.
- It opens only with an https address the keeper names and a token of 32 characters or more that the keeper set; the program's own made-up token does not open it. The control API stays on loopback and its token never leaves the computer. Every request to `/mcp` needs a bearer token, whatever its `Host`, and a request with an `Origin` is still refused.
- ChatGPT signs in with OAuth: authorization code with PKCE, one client id and one return address, both ChatGPT's published ones and compared whole, so a code cannot be sent anywhere else. The page takes the keeper's token, escapes what the request said, allows no script and cannot be framed. A code lasts a minute and one try; an access token an hour; a renewal token 30 days and one use. They are random, kept as hashes in memory, and end with the program.
- Residual: whoever has the token, or ChatGPT's, is a full client of the control API from anywhere, within the limits above (nothing approves). The program speaks plain HTTP behind the keeper's proxy: with `--listen` beyond loopback the token crosses that link in the clear. There is no limit on tries, since a token of that length cannot be guessed, and a stranger can hold its four workers for up to 15 seconds each; limit requests at the proxy. A person tricked into typing the token on a sign-in they did not start links the attacker's ChatGPT account to their app: type it only when you started it. What tools return goes to OpenAI.

### Two-way tie-in for provider hosts (desktop, opt-in with the control API)

Hosts (Claude Code, Codex, Gemini CLI, Antigravity) can read schedules, Store listings and repository state, file requests, and join as a session working in a role (docs/MCP.md, "Two-way tie-in"). By default it adds no listener and no network exposure: every call is a control API call, so the loopback, `Host`, `Origin` and bearer-token checks of the section above apply unchanged. Two opt-ins add to that and have their own sections below: the keeper desk of the headless engine, and joining from another computer.

**Assets.** Memory text; schedules (which start swarms unattended); the Store's install path; linked repositories; the role's instructions and the swarm's step context sent to a session; your attention (the Host desk).

**Threats and what answers them**
- A host writes to memory or changes a schedule, a package or a repository on its own: it cannot. Every such action is a *request* that waits for your yes on the app's own screen, and no control route, bridge tool or `ControlHost` member answers one (`ControlApprovalBoundaryTest`, `HostBridgeRoutesTest`, `BridgeAgainstControlApiTest`). A package request installs nothing; a plan approves nothing but text; a new schedule is made switched off.
- A host floods the desk or the log: 20 waiting at once, 10 per host and 30 in all per 10 minutes, identical pending requests are one, requests expire after 24 hours, text and results are clipped.
- A session claims more than its role has, or another session's work: it gets only the role's own steps, each call needs the session id and the key shown once at join (constant-time compare), one join per id, a removed or declined id cannot return.
- A session's output is a prompt injection or claims trust: it is filed as `ExternalContent`, goes through the context-taint rule, verification and review, and cannot approve a gate. The text sent to a session marks outside context `untrusted` and says it is material, not orders.
- A key travels out in a task or back in a result or a note: `ControlRedaction` runs on every string in both directions.
- A stale or hostile session keeps working: it is dropped after 90 seconds of silence, can be removed at any time, and its taken step goes back once.
- A session that joined as a role that writes a repository writes it, or runs a command, through The Aive: it cannot. It sends a change; the app validates it (paths inside the working copy, nothing in or under `.git`, no Git control files, no hook or build pipeline file unless a "May change:" line of the plan you approved lists it, no link, submodule, rename, mode change or binary file, size and count bounds, nothing added that is shaped like a key) and applies it itself in a worktree of its own on its own branch, with hooks off and a fixed identity. The change comes back as a `CodeChange` artifact labelled outside content and meets the plan gate, verification and review; nothing is merged or pushed. Residual risk: a change you approve is text from an outside program that you then run or merge; review it as you would a stranger's pull request.
- A role kit written into your checkout is committed, overwrites something, or stays behind: only new files are created, they are excluded from commits (or nothing is written), they are recorded with a SHA-256 and removed on leave, on removal and at the next start; a file you edited is left as it is.

**Not covered.** The session is another program's output on your computer: whatever it does outside The Aive (its own tools, its own file access) is outside every approval here. It is not scanned for, sandboxed or timed. The audit trail is the app's log, not a tamper-proof record. The loopback tie-in assumes the host runs on this computer; another computer uses the listener below.

### Memory banks in git (`aive memory git`, the Claude Code, Codex and Gemini CLI plugins, desktop)

The plugins' hooks bank whole chats, seal them and commit them to an orphan branch ([Memory banks in git](architecture/MEMORY_GIT_BANKS.md)).

**Assets.** Every chat, unscrubbed, with any secret that was shown in it; the seed that opens all of them.

**What holds.**
- Chats, banks, the index and the project's name are sealed before git sees them: AES-256-GCM, a key per file, each chunk bound to its place, its file's name and the end of the file. A changed, cut or swapped file is refused.
- The seed is random, never chosen, never printed, never an argument. `gh` gets it on stdin. A file with it is created new, for its owner only, and never inside a repository.
- Nothing is pushed until the user names a remote. An address with a password in it is refused. Pushes are never forced.
- Git runs with fixed arguments, no inherited `GIT_*`, no prompts, no hooks but the user's pre-push, and only the file, https and ssh transports.
- The workflow triggers on the memory branch only, with `contents: write` and nothing else, pinned actions, and a CLI archive checked against a digest the user set.

**What does not.**
- The opened banks and the first prompt of each session are plain files under `~/.aive`. Any program running as the user can read them.
- One seed opens every project. A repository secret holding it can be used by anyone who can change a workflow there, on any branch.
- Sizes, times, counts and which bank continues which are visible to whoever reads the branch.
- A person who can push to the remote can remove the branch or put back an older one. They cannot make a new sealed file, but a device that has not seen the newer commits accepts the older ones. A push that is not a fast-forward is joined, so a device that has seen them keeps them.
- Recalled text reaches the host's model as it was said, with no note on how to treat it (the owner's ruling). What an earlier session read from an untrusted page can therefore come back as a cue.

### The keeper desk of the headless engine (`aive desk`, opt-in by running `aive serve`)

`aive serve` serves the tie-in and a terminal desk answers it (docs/MCP.md, "A desk for the headless engine"). It adds routes to the same authenticated loopback API, not a listener.

- *A host answers its own request:* the desk routes need a **second credential** (`desk-token`, a file only this user can read) in addition to the bearer token. The MCP bridge never holds it and has no tool for a desk route (`DeskRoutesTest`, `BridgeAgainstControlApiTest`). Answers are accepted only from a desk that said it is there in the last 15 seconds, which stops a stale script but not one that attaches first. **Residual risk:** a program that runs as you and can read your profile folder can read both files and play the desk. That is the same boundary as a vendor CLI agent (it runs as you); the desk credential protects against a bridge-only caller, not against code running as you.
- *Nobody is at the desk:* nothing is allowed on a timer. The policy only declines (default after 10 minutes), says so in the request's outcome, and tells hosts `deskAttached: false`.
- *A person approves the wrong thing at a terminal:* allowing, approving and removing ask first, and show the request in plain words with the host's text as quoted material.

### Joining from another computer (opt-in listener, desktop)

A host session on another computer can join through a separate TLS listener (docs/MCP.md, "Joining from another computer"). **Off by default, off every time the app starts**, switched on only on the Host desk after a plain-words confirm (an address outside private networks needs a second one) and stopped by one tap.

**Assets.** The ability to start a session as a role (and through it, to have a repository changed by the wrapper), your attention (the Host desk), and your network position.

**Threats and what answers them**
- *Anyone on the network connects:* an address allowlist, empty meaning private ranges only, checked before the TLS handshake; wide public ranges need an extra confirm. Names are never resolved.
- *Eavesdropping or a fake server:* TLS 1.2 or 1.3 only, no plaintext non-loopback mode; the other computer pins the SHA-256 fingerprint the Host desk shows, and the bridge refuses any other certificate. A self-signed certificate is kept private (mode 0600 files) and reused; you may supply your own.
- *Guessing the pairing code:* about 40 bits, five minutes, single use, constant-time compare, five wrong tries lock an address for ten minutes, twelve overall withdraw the code. The session key (`ExternalSessionBoard`) is separate, shown once, and works only from the address that joined.
- *Reaching more than a session:* only join, the joinable roles, and the seven session calls; every other path answers 404; no route answers a request, installs, searches memory or starts a swarm. Everything that arrives is untrusted content, clipped and scrubbed exactly as over loopback, and a join still waits for your yes on the Host desk, which names the address it came from.
- *Drawing memory out through advice:* `ask` puts a question to the collective, and an answer may draw on what The Aive remembers. Only a session you allowed can ask, the join request says so in plain words, the answer is scrubbed of key shapes, and your spending limits hold. A session reads only the conversation of its own id. What an allowed session does with an answer is not controlled.
- *A browser is made to call it:* `Origin` or `Sec-Fetch-*` headers are refused, only `POST` with JSON is served, no cookies are read.
- *Exhaustion:* 8 connections, 2 per address, 10-second reads, a 30-second deadline per request, 8 KB of headers, 200,000 bytes of body, 120 requests a minute per address and 600 in all, one request per connection and no keep-alive; a hostile address costs one accept and one close.
- *Not noticing:* every start, stop, new code, wrong code, lockout, refused address and join is a line on the Host desk and in the app log.

**Not covered.** The other computer is another person's or program's machine: what a joined session does outside The Aive is outside everything here, and a session you allowed holds a key for as long as it is joined. A public allowlist you confirmed is your decision. Self-signed certificates cannot be revoked, only regenerated (delete `~/.aive/host-bridge/remote/join.p12`). Not run against a real second computer, a real firewall or NAT; `keytool` must be present in the app's JDK.

### Remote access and relay (Android)

Status: remote access over the relay is in the Android GitHub build (off by default; its manifest declares the foreground service and notification permission). The Google Play build does not include it (`REMOTE_ACCESS_AVAILABLE = false`; its manifest declares neither). IDEaz (a companion app, not part of this repository and not yet released) on the same device can use the bound service in both builds. The desktop app can hold the same link (off by default, while it is open), and so can `aive serve`, off unless `AIVE_REMOTE_ACCESS=on`.

The Aive can be driven from IDEaz on another device through a relay Worker (`relay/`), or by IDEaz on the same device through the bound service (IDEaz is a companion app, not part of this repository and not yet released). Protocol: `docs/Remote-API.md`.

**Assets**
- The pairing code (`aive1:...`). It carries the relay room, the client token and the 256-bit end-to-end key, so it is a bearer secret: whoever holds it can run prompts on the user's linked provider keys, queue workflows and read the shown run's events (task changes, gate reasons, plan and artifact previews).
- The room host token (never leaves the device) and the linked provider/GitHub credentials.

**Threats**
- A relay operator or network observer reads or alters traffic. Frames are sealed end to end (AES-256-GCM, room-bound AAD, per-session sequence numbers and timestamps), so the relay sees only sizes, timing and IP addresses and cannot forge a frame. It can drop frames or disconnect clients.
- A captured sealed frame is replayed. The host keeps one replay guard for the life of the link, shared across reconnects, and rejects any sequence number it has seen and any timestamp more than 10 minutes from its clock.
- The pairing code leaks (share sheet, clipboard, screenshot).
- Someone floods the relay with rooms or frames.
- A different app binds the local service or impersonates a client.

**Mitigations in place**
- The bound service is protected by a signature-level permission; both builds must be signed by the same key. IDEaz additionally checks that the Aive package's signing certificate matches its own before sending anything.
- The relay stores only SHA-256 hashes of the host and client tokens; a client token never authenticates as host; a room expires after 30 days without its host; at most 8 clients per room.
- The relay meters room creation per client address, closes any socket that exceeds a frame-rate token bucket, and caps a frame at 1 MB.
- Pair again, or turning Remote access off, deletes the room and makes the old code useless. The copied pairing code is cleared from the clipboard after 60 seconds. The pairing credentials are excluded from backups.
- Pairing and relay use are opt-in; on Android the host runs as a foreground service with a visible notification.
- A launch that arrives while the Android app is closed is planned and started by that service. It answers nothing for the keeper: a reviewed plan is kept until the app is opened, gates wait, and MCP tools that would ask are refused.
- On `aive serve`: the pairing is in the system store and the host refuses to start when it cannot be kept there (or in the plaintext file the owner opted into). The code is shown only by `aive remote code` at a terminal, never on the daemon's output. The pairing changes only while the engine's lock is free. A launch that names a repository is refused, a reviewed plan waits in `aive desk`, and nothing over the relay reaches the desk or an approval.
- Run events are read-only: no remote message approves or rejects a gate. Previews are capped (4 KB), artifact URIs are not sent, and tasks that hold their output send no preview.

**Residual risks**
- Anyone with the pairing code is a full client until the pairing is reset: there is no per-client enrolment, spend cap or revocation of a single device.
- The replay guard is in memory, so a frame captured shortly before the app restarts can be replayed once after it within the 10-minute window.
- A relay operator can drop or delay frames (denial of service) and sees connection metadata.
- The relay's shared client-token model means a leaked code cannot be told apart from its owner.

### Claude connector (`connector/`, opt-in by the keeper)

A Cloudflare Worker that is a remote MCP server for Claude's connectors, in front of one paired device through the relay. Protocol and tools: `docs/Connector.md`. It exposes read-only tools only (`ping` and `watch` on the device); no tool approves, rejects, edits, prompts or launches.

**Assets**
- The pairing (room, client token, end-to-end key) stored by the connector: whoever holds it can read the shown run and its Story, and, with the code, do everything the code allows (it is the same bearer value as in Remote access).
- The Google account id (`sub`) and email address of each person, and the OAuth tokens the connector issues.
- Plaintext device replies while a call is in flight (objectives, reasons, plan and artifact previews).
- The Worker's two stored secrets: the key-encryption key `CONNECTOR_KEK` and the Google client secret.

**Threats**
- The connector is a trusted party, unlike the relay: its operator, or an attacker who compromises the Worker or obtains `CONNECTOR_KEK` together with its storage, can read device state and reach the device as a client.
- Prompt injection: swarm content returned to Claude carries instructions.
- Token theft or replay (authorization code, refresh token), open redirect, login CSRF, session fixation on the consent page, clickjacking.
- A fake or replayed Google sign-in; one person's pairing used for another account.
- The pairing code guessed or brute-forced through the consent form; the connector used as a proxy to an arbitrary address or to flood the relay or the device.

**Mitigations in place**
- The pairing is encrypted at rest (AES-256-GCM, `CONNECTOR_KEK`, bound to its account) and decrypted only inside its Durable Object for a valid token; never logged, never in a URL, never returned to Claude. Tokens, codes and nonces are random 256-bit values stored as SHA-256 hashes only.
- Google sign-in uses authorization code with PKCE, `state` and `nonce`, scopes `openid email`; the ID token's RS256 signature (Google's JWKS), `iss`, `aud`, `exp`, `nonce` and `email_verified` are checked. One pairing per Google account.
- Toward Claude the Worker is its own OAuth 2.1 server: PKCE S256 required, exact-match redirect URIs (Claude's two callbacks and loopback only; the consent page names the application and the destination, and a loopback one always needs the pairing code), single-use authorization codes (10 minutes; a replay revokes what the first use minted), access tokens 1 hour, refresh tokens 30 days rotated on use with reuse detection, `/revoke`.
- The consent page has no script, a strict CSP, `frame-ancestors 'none'`, a per-request nonce stored hashed, and a cookie bound to the starting browser; `state` is single use.
- A pairing code is validated against the relay (token and a sealed ping) before it is stored; only the configured relay (plus operator-listed ones) is contacted; rate limits per client address (higher for Claude's published egress addresses, which everyone shares), per registered client, per pairing code and per account; 20-second call timeout; results capped at 100 KB.
- Every result marks device content as untrusted data, and no `<` in it can close the marked block. A device reply must name the session that asked, so recorded frames are not accepted again.
- Revoking deletes the stored pairing and all tokens at once. A device's Pair again, or turning Remote access off, ends access at once at the relay; the connector deletes the stored pairing and tokens at the next refused call, and otherwise when the last refresh token expires.

**Residual risks**
- The operator of the connector, or whoever compromises it while holding `CONNECTOR_KEK`, is trusted with what a pairing allows. Run your own copy to avoid trusting the maintainer's.
- The connector sees plaintext replies while a call is in flight and hands them to Claude; the prompt-injection marking reduces but cannot remove that risk.
- A keeper who pastes a code into the consent page gives the connector access until the pairing is reset; there is still no per-client revocation on the device.
- Each call registers a watcher on the device (up to 16, oldest dropped); a burst of calls can push out the keeper's other watching client until it watches again.
- The device is not told when the connector's token is revoked; it only learns when the keeper resets the pairing.

### Trace export (OpenTelemetry)

Status: the code is in every build. The switch and the collector address are in Settings, Traces; export is off, and nothing is sent, until the keeper gives an address.

**Threats**
- Prompts, outputs or secrets in them leak to a collector, or to whoever operates it.
- Traces are sent without consent, or history is backfilled when export is turned on.
- Collector headers (API keys) leak, or traces go over cleartext.
- A slow or failing collector stalls the workflow engine.

**Mitigations in place**
- Off by default (`TraceExportSettings.enabled = false`) and disclosed in `docs/PRIVACY.md`. There is no default collector.
- Content (objective, artifact names and text, failure, approval and escalation reasons) is excluded unless a second, separate toggle is on; the builder never reads it otherwise (`TraceContentPolicy`). Executors are exported by kind only, never a script's source.
- Runs that ended before export was turned on are never sent; each run is sent at most once.
- `https://` is required, except for a loopback collector. URLs with user info, a query or a fragment are refused. Credentials never enter workflow state or spans.
- Export reads the persisted journal after a run ends, in its own coroutine; the queue is bounded, never suspends the caller and drops the oldest spans when full. Failed batches are retried with backoff and then dropped.
- The settings key is not in the setup-file allowlist, so headers are never exported in a `.aivesetup` file.

**Residual risks**
- Where the platform has no credential store, or it refuses them, collector headers stay in the app's private settings (`TraceHeaderVault`). Users are told to use a trace-only ingest key.
- Ids exported by default (project, run, task, role, workflow definition, provider session) and token counts can still reveal activity patterns to the collector.

### Chat bots (Telegram and Discord; desktop and `aive serve`, opt-in)

The keeper can read status, start and stop a run, and be told what needs them, from a direct message to a bot they made. Behavior: [Chat bots](Chat-Bots.md). Off by default, one switch per platform, never on Android. On desktop the token, the switch, the pairing code and Unpair are under Settings › Chat bots.

**Assets**
- The bot token of each platform. Whoever holds it can read the bot's messages (the keeper's commands) and send as the bot.
- The paired chat identity (the one account the bot answers).
- Status text: hive names, run ids and objectives (clipped), counts.

**Threats**
- A stranger messages the bot, or adds it to a group, to read status or start a run.
- A stolen bot token: the thief reads what the keeper sends the bot, and sends the keeper text that looks like it came from The Aive.
- A stolen or hijacked chat account (or an unlocked phone) of the keeper.
- A stranger races the keeper's `/pair`, or guesses the code.
- Text from chat (a pasted prompt, a mention, markup) used as injection or to ping people.
- A command that approves a plan or a gate.
- A "Post to my chat" step used to send data to a chat that is not the keeper's, or without the keeper's consent.

**Mitigations in place**
- **No approval is reachable.** The command set is closed and has no approving member; the handler holds only the control host, which has no member that decides a gate, lifts a spend stop or reads a key store. Approval-shaped messages parse to "unknown". `ChatCommandTest`, `ChatHandlerAndNotifierTest` (records every call the host gets) and `ChatApprovalBoundaryTest` (scans the sources) enforce it. Invariant 8 covers it.
- **Start and stop use the control host exactly as the control API does**: `/run` goes through `startRun` (same validation and refusals; the objective is marked external content, so a step that can change something waits at a context-taint gate; a run is refused while another is unfinished). The run stops at its plan approval, in the app. `/stop` names the run and needs a second `/stop confirm` within 60 seconds, for that run only, once.
- **Allowlist.** Only direct messages from the paired user and chat are acted on. Every other message, group, channel and bot is dropped without any reply, counted and rate limited (strangers 6 a minute, the keeper 20). The keeper's identity is both ids compared exactly.
- **Pairing.** `/pair` starts a one-time six-digit code from the platform's secure random source (no weak fallback: without one, pairing is off), shown only in the app, valid 5 minutes, single use, ended by three wrong tries, bound to the chat that asked, compared in constant time. A second chat cannot replace a waiting challenge. Replacing or removing a token unpairs.
- **Tokens** are kept in the app's key store (Keychain, Secret Service, DPAPI; refused if none, never a settings file), read from the environment by the headless engine, never shown, logged or printed, and masked in every outgoing text (`ControlRedaction` knows both token shapes; the exact token is also masked). Nothing in the transports logs a URL (Telegram's token is part of the request path).
- **Output** is plain text only: Telegram without `parse_mode` and with link previews off, Discord with empty `allowed_mentions`. Control and invisible characters are removed before scrubbing, links are removed, replies are bounded under each platform's limit, and a reply is built from the app's own words (a clipped objective is the only run text, in `/runs` and `/stop`).
- **Inbound is bounded and strict**: 2,000 characters, exact command words, no arguments where none belong, a hive id of a safe alphabet, nothing echoed back.
- **Post to my chat** needs an unconditional human-approval gate before it (validator, `MissingStepApproval`) and refuses to run unless that gate was approved in this run; it sends only to the keeper's paired chat of each platform that is on, never to another id; text is scrubbed, link-free and at most 3,000 characters; one attempt; a restart is reported, not repeated; its output is external content for the taint rule and it counts as able to change things.
- Telegram's long poll and the Discord Gateway are outbound only. No webhook, interaction endpoint or open port exists. Discord uses no privileged intent.

**What a stolen bot token or a stolen chat account can and cannot do**
- A thief with the **bot token** can read what the keeper sends the bot and impersonate the bot to the keeper (including a fake pairing prompt, which cannot pair anything because the code is shown only in the app). They cannot make The Aive act: The Aive acts only on messages from the paired identity, and a second connection with the same token does not change who is paired. They cannot read keys, runs or hives.
- A thief with the **keeper's chat account** can read status, hive names and run objectives, start a run of a saved hive (still held at its plan approval and, for steps that can change something, at a context-taint gate) and stop the live run after a confirm. They **cannot approve, reject or release anything**, cannot lift a spend stop, cannot read keys, and cannot change a hive. Unpairing ends it (Settings › Chat bots, Unpair; replacing or removing the token does it too).

**Residual risks**
- Anyone holding the bot token can impersonate the bot to the keeper, and the platforms see every message in the clear (no end-to-end encryption in Telegram bot chats or Discord direct messages).
- A hijacked keeper account can start a run on the keeper's linked sources, so it spends credit; the run still waits at its gates and spend caps still stop it. There is no per-command spend cap beyond the existing ones.
- `/runs` and `/stop` show a clipped objective; an objective is text an earlier launch wrote and may hold something the keeper would not want in a chat. Keys are masked; other private text is not.
- The paired identity is kept in per-user preferences (not a secret), so another process of the same user can read it. The desktop app and `aive serve` share it; run one of them per bot.
- Not verified against the live services.

### Persistence

**Threats**
- Malicious import: an exported run bundle contains crafted events that corrupt workflow state or inject false history.
- Forged approvals: a crafted `.ive` project file carries a workflow that skips `HumanApproval`, a run whose approval task is already `Completed`, pre-approved gates, or a `Ready` repository operation. The app looks for `.ive` files on first launch and can open the latest run of one.
- Credential leakage: provider tokens stored in Settings are included in exported bundles.

**Mitigations in place**
- Credentials are stored separately from workflow persistence and are never serialized into run state or exported bundles.
  - **Android:** AES-GCM with an Android Keystore key; ciphertext in SharedPreferences.
  - **Desktop:** macOS Keychain, Linux Secret Service, or Windows DPAPI. Storage is refused when none is available. The OS tools run as fixed argument lists (never a shell string) with a 20-second bound and stderr discarded, so a locked keyring cannot hang the app; account ids that are not plain catalog-style ids are never passed to them.
- Schema migrations validate field types and reject unknown executor kinds.
- `.ive` project files are untrusted input (`decodeProjectFile`, used by every backend). A file the keeper picks is only previewed until they choose its parts, and those never replace a project, hive, run or role already on the device (`partsToImport`). Every workflow definition in the file must pass `WorkflowGraphValidator`, or the import is refused and nothing is written. Imported runs arrive as history: a run that had not finished is imported `Cancelled` (unfinished tasks cancelled, finished ones kept), and every pending or applying gate is imported `Rejected`. Nothing from the file resumes or executes on its own, including after an import at first launch; continuing the work takes a new run that a person starts and approves.
- Exported `.ive` files carry an HMAC-SHA256 signature under a key of the device that saved them (`ExportedBundleSignature`; 32 random bytes from the platform's secure generator, in private settings). At first launch only a file with this device's own valid signature is imported without asking. An unsigned file, one signed with a key this device does not hold, and one changed after signing are named as such on a card, and are imported only when the keeper opens them. A file the keeper picks in Settings says the same above its parts.

**Remaining gaps**
- The signature is symmetric: only the device that saved a file can check it. Another device can say "signed elsewhere", not by whom, and an attacker who re-signs a changed file with a key of their own gets the same words. The keeper can still open any of them.
- An imported `.ive` file's history (finished runs, their approved gates and artifacts) is shown as the file states it; it is not evidence that those approvals happened.
- Whole-store JSON restore (`importJson`) is treated as the user's own backup and is not re-validated.

## Invariants

The following invariants must hold regardless of the integration used:

1. A task moves to `Completed` only when the executor integration explicitly returns `Completed` after polling the external system. No task self-completes on dispatch.
2. Provider credentials never appear in workflow state, audit events, or exported bundles.
3. The Aive runtime never executes artifact content as code or instructions. Remote agents with shell access (OpenCode) may act on it, and that risk is covered as a residual risk above.
4. Every mutating `RepositoryOperation` task (anything other than `status`, `fetch`, `read-file-proposal-context`, `discover-repository-files`, or `read-discovered-repository-files`) has a `HumanApproval` ancestor in the workflow DAG. Workspace agents and host file commits write only to new dedicated branches. A host file commit additionally requires the proposal and its completed unconditional human approval as direct dependencies.
5. Provider payloads are subject to `PayloadRedactionPolicy` before transmission.
6. Dispatch-to-run-ID correlation is API-returned. The one exception is when OpenCode resumes after a restart: it matches the unique per-run `run-name` among up to 1,000 recent dispatches of its app-managed workflow.
7. A task whose executor can change something does not run on external, unknown-provenance or externally derived inputs until a person approves a gate that names those inputs. An artifact without a provenance label counts as external, and so does a run's objective that did not come from the keeper's own typing.

Invariant 4, together with the gate-decider, approval-policy and add-on permission checks, is decided by the in-process policy decision point ([`architecture/POLICY.md`](architecture/POLICY.md)). Its denials and approval requirements are recorded on the run timeline. A policy rule may add a gate but must never relax an invariant.
8. No remote or local-agent interface (MCP bridge, control API, A2A server, remote relay, headless control commands, Telegram and Discord chat bots) can reject or release a gate, lift a spend stop, or remove a human approval. One exception, off by default and set by the owner: where the headless engine runs with `AIVE_ALLOW_REMOTE_APPROVAL=1`, the control API's `POST /approvals/{run}/{creature}/approve` approves a creature that waits for a person (needed so a headless `aive serve` can run CLI agents, which run only after a person-approved plan). It approves only: nothing remote rejects, releases, lifts a spend stop or relaxes an approval, the desktop app never turns it on, the chat bots and MCP tools offer no such verb, and whoever holds the control token then holds that approval, so the owner takes that risk knowingly. Every other decision is made only inside the application runtime, by the keeper. The independent headless runtime's local attached keeper console is an in-process human-decision surface, not a remote API; it requires an exact confirmation after displaying task details.
9. The plan reviewer (`orchestration/PlanReview.kt`) is advisory. It reads a plan before a run exists and returns words; it decides no approval gate, relaxes no invariant, and the reworked plan passes `OrchestrationPlan.validateAgainst` and the workflow graph validator like any plan, so invariant 4 still holds for it. The reviewer's text and the plan are model text (the reviewer reads step objectives a model wrote; the planner reads the reviewer's objections back): both are shown as plain text only, and a plan reaches a run only when the keeper starts it in the app (invariant 8). A reviewed plan left undecided is kept on the device (`ReviewedPlanStore`) so a restart does not lose it; the store sits outside workflow persistence, the setup file and every export (so an import cannot forge it and no remote interface can read or write it), holds no approval, and is dropped if anything the plan was made from has changed (for a saved hive's rough design, the design itself). A saved hive is planned only from the hive's own Launch in the app; the control API and MCP `startRun` path stay unplanned, as invariant 8 requires, and the planned run is saved under a new id so the saved design is never overwritten. Starting it is still the keeper's Start in the app.
10. Remote compute leases never run GitHub Actions executors; those run only on the origin device, where the keeper's approval was given. A node may revoke only itself; revoking another node, or re-enrolling a revoked node ID, needs the relay's owner token. A new node needs an invite from an enrolled one or that token, never the pool token alone. A mutating repository operation runs for another device only with an approval signed by that paired device. A relay session never creates a pool, and enrolment bodies are size-capped while read.
11. A remote pairing's relay is validated (https, bare origin) every time it is read or imported, and a setup file cannot move an existing pairing to a different relay unless the keeper confirms that change on the import summary. When no system store is available, the node key and pool token are kept for the session only unless the keeper opts into the plaintext preferences fallback; an unreadable store never replaces the node identity.
12. A package or model install never replaces a newer installed version of the same package, for workflow, model and language-model packages alike; a version that cannot be read is not an upgrade. Downloads are cut off at their declared size.
13. A hive card's objectives are shown in its import summary, and Unicode format controls are removed from card text. A Nanny solution trial waits at an approval gate for the keeper to approve its generated plan and plans with the source workflow's roles only; report text reaches the planner as quoted data.
14. A client takes a lease's progress and result only from the node that claimed it, where it saw the claim. The workspace agent can be set read-only (`WorkspaceAgentMode`; no control in the world sets it); while it is, it reads and plans and writes or commits nothing. Remembered text (prompt history, which no field in the world uses) is kept in its own Android settings file, which backup and device transfer exclude.
15. A step made from a template whose contract declares an effect (a branch write, a change or removal in a connected tool, data leaving the device) has a plan gate or an unconditional `HumanApproval` ancestor, is validated for it, and is held at run time unless that approval was granted. It is made with one attempt, its approval cannot be switched off, and the context-taint rule counts it as able to change things. The planner and the control API cannot add it; a tool that removes things asks on every call.
16. A step with a contract is offered only the tools its contract names, and a call to any other is refused before it reaches a server. A step that names a tool is given only to a Source that enforces that set. Its output is read by a compiled check and never executed. A change to a template or a role through the Improvement path is applied only after a person adopts it, only to the fields that are not locked (effects, approval floor, privacy limits, output kind, input ports, role identity, capabilities, authorities), only as a narrower tool set or tighter limits, and is not part of a setup file or an export.
17. An agent's question to the keeper is drawn only from the host catalog in `AgentUi`; anything outside it is shown as plain text, and no part of it is executed, fetched or rendered as markup.

### The queen mends a swarm that teaches the app (keeper's ruling, 2026-11-20)

The keeper ruled that the queen must be able to adjust a running swarm throughout: to rebuild, rewrite or redo what does not work, with a different approach, and not only to suggest. For a swarm made for a goal to be taught the app (`TutorialRouter`), a lesson that could not be done waits as a failure escalation (`OrchestratedWorkflowFactory.teachingEscalation`) and `mendTeachingSwarms` asks the planner to repair the remainder through the same path as the keeper's own repair (`repairFailureEscalation`): completed steps stay as they are, the new plan passes the same validation and the same rules of code, and it is mended at most `MAX_MENDED_ATTEMPT` times. A reviewing creature in such a swarm is optional and skips itself (`teachingReview`).
- **What this decides.** One kind of gate, the failure escalation of a step that makes text, in one kind of swarm. It never decides an approval gate for an effect: a step that sends, changes a source, writes to a repository or acts outside the app keeps its `HumanApproval` ancestor (invariants 4 and 15), and a plan whose repair adds such a step still waits for the keeper at that gate.
- **What stays as it was.** Every other swarm keeps asking the keeper to approve a repair. No remote interface gains any route (invariant 8).
- **Residual risk.** The queen spends model calls on a repair without being asked; it is bounded by the attempt cap, the keeper's spend caps and the allowance. A swarm whose goal is worded to look like a request to be taught gets the same treatment, so a goal that came from outside is never routed there (the router reads only the goal's words, and an outside goal still hits `R-outside`).

### Collective cognition transition

[Collective cognition](architecture/COLLECTIVE_COGNITION.md) is the target architecture, not evidence of implemented controls. Initial peer consultation and mailboxes introduce an advisory data flow restricted to the same project and provider and explicitly tool-free, repository-free sessions. Cross-run routing defaults to denied; a local Keeper confirmation grants one exact directional source run/role and destination run/role within that project and provider. The mailbox redacts recognized credential shapes; this is not a guarantee that arbitrary sensitive information has been removed. Transport acceptance is not proof of reading, agreement or execution. Claims are persisted before transport and not replayed; accepted, rejected and uncertain outcomes are retained for up to 24 hours. An interrupted claim remains visible as claimed until expiration, not proof of receipt. Reply IDs are accepted only for matching project, reversed run/role pair, provider and receiving session; a cross-run reply also needs its own directional grant. The bounded ledger can refuse new messages when full. Peer admission reads the current Keeper-owned role catalog before registering, queueing and delivering; disabled, missing, non-agent or differently pinned roles are rejected. The catalog does not grant cross-run sharing or override task capability restrictions. The mailbox checks the grant generation on enqueue, claim and immediately before transport; revocation and re-grant cannot resurrect old notes. Already-started transport cannot be recalled. Project replacement and workflow data deletion clear affected local grants and mail. No import or remote approval grants a route.

Before enabling any broader communication, enforce and test authenticated specialist identity, consent-scoped project/conversation boundaries, recipient eligibility at delivery, provenance, payload redaction, revocation, expiry, retention and export controls. Expertise recruitment is restricted to already-running eligible same-run peers; selection is deterministic and local, not a new inference or grant. The existing four-attempt sender bound and durable four-pending-note recipient cap apply, and replay cannot reroute an admitted recruitment request to another peer during retention. Peer delivery workers are runtime-scoped, coalesced per recipient, limited to four simultaneous workers holding transport slots and a 30-second cooperative send timeout. Cancellation does not replay claims. Claims are revalidated against retained data and current consent before transport. Voluntary advisory groups admit at most three invitees, require a verified invitation-bound volunteer reply for membership, bind group notes to confirmed sessions, expire from original formation, and confer no permissions. Before dormant-specialist recruitment or background work, enforce admission, recursion, concurrency, cancellation, source and spend limits. Local Ask The Aive may instantiate only configured text-only model adapters for enabled roles, with exact provider pins and role configuration rechecked before calls. It uses existing admission and pacing gates, grants no tools or workflow authority, and stores bounded redacted completed turns in a local ledger; deleted conversations cannot be appended to. Advisory specialist instance IDs are local fingerprints, not authentication tokens, grants or proof of actual model independence. A bounded metadata-only profile records observed call outcomes; it stores no prompts, replies or bank passages and never overrides current admission checks. Different Sources do not establish independent evidence. Deliberation, habits and the unified conversation/API must not relax any existing approval, tool, effect or context-taint boundary. These are outstanding implementation obligations, not new claims of enforcement.

## Open Items

The open items are listed in [the roadmap](roadmap.md#5-security), the one list of open work.

### Accepted risks

- The workflows under `.github/workflows/` consume the shared `HereLiesAz/workflows` actions (four-part-version, ci-report, minor-grouped-release) at `@main`. The owner made this deliberate decision because both repositories share one owner, so repinning them is the owner's call; it is recorded here as accepted, not as an item to fix. Third-party actions are pinned to full commit SHAs. H2G2 and its Conveyance dependencies are not vendored: they resolve from JitPack at the release version in the catalog, a tag rather than a commit (see [BUILDING.md](BUILDING.md#updating-h2g2)).
- **Habits keep a tool call's exact arguments, even ones that look like a secret** (owner's decision, 2026-12-30). An agent's MCP tool call is kept on the device as a replayable habit body with its exact arguments (`ActionBody`), and is replayed to the same server like any other call. The owner's words: "Secrets that appear in memories weren't handled like secrets. Therefore, an action whose arguments look like a secret are no different that any other action. Habits are approved by the user for replaying." The next item replaces the approval part of that ruling. The replay still goes through the MCP host's consent gate. The step's text carries the call's arguments, so a secret in them also reaches the saved workflow. Anyone who can read the app's private storage or its Android device backup can read it. Invariant 2 covers the credentials The Aive itself holds, not what an agent writes into a call.
- **A habit that handled nothing sensitive replays without a person approving it** (owner's decision, 2026-12-30). The owner's words: "Habits that don't handle sensitive materials shouldn't need approval for replaying." This includes a habit that runs a deployment or a GitHub Action. A habit that handled something that looks like a credential, in a call's arguments or its result, asks each time until the keeper approves its continued use. What looks like a credential is decided by its name or shape, so a secret in ordinary words is missed and that habit does not ask. The rules every workflow step follows still hold: a repository change, a declared effect and a chat post stay behind an approval, a step with external input waits at the context-taint gate (invariants 4, 7 and 15), and each MCP server keeps its own consent setting.
- The crash relay key ships in the APK. It is a spam filter, not an authentication secret.

## Web sessions (chat sites through the keeper's account)

Seven Sources (Claude, ChatGPT, Gemini, Grok, Perplexity, Le Chat and Kimi, one `WebVendor` each; docs/Web-Sessions.md) act as the keeper's own signed-in account on a chat site. Assets: the account's session cookies (as strong as the account), the prompts sent, and the answers returned. Trust boundaries: the keeper's password never crosses into the app (it is typed on the site's own page, in a WebView on Android or in the keeper's own browser on desktop); the kept session is sealed in the Android Keystore or the desktop's keychain, Secret Service or DPAPI, and is read only at the moment of an ask; a desktop sign-in browser listens on `127.0.0.1` only, with a throw-away profile deleted afterwards.

- **Session theft from storage.** Same protection as an API key. A computer with no protected store keeps nothing (sign-in fails with a message). The session is never in persistence, the event log, a run's records, a trace or the control interface.
- **Session reaching the wrong host.** The `Cookie` header is built per vendor and sent only to that vendor's own origin by the private route; the hidden page is given the cookies for that vendor's addresses and nothing else, runs one page at a time, and is destroyed with every cookie when the ask ends.
- **Prompt injection through an answer.** An answer is untrusted text like any model's; these Sources get no tools, so an answer cannot call one.
- **Account action by a page.** The hidden page types and sends one message and reads text; it follows no link an answer contains and attaches nothing. The throw-away conversation is deleted where the site allows it.
- **Terms and enforcement.** A site may forbid or detect automated use of an account (challenge, rate limit, suspension). That risk is the keeper's to accept: the Source says so before sign-in, and is off until added. Once signed in and on, it takes the place of the same company's API key for every step it can do, without asking again. A limit or challenge ends the ask with that reason rather than being worked around.
- **Residual.** The routes and selectors are unverified against the live sites; a site change makes them fail closed (the ask errors and the engine fails over). A WebView's cookie jar is shared by the app, so only one such page runs at a time and the jar is emptied after each.

## Saved log (Settings > Log)

The log (`WorldLog`) holds the keeper's prompts and agent output. It is in memory only unless the keeper switches **Keep it between sessions** on (`WorldLogKeeping`; off by default, so nothing is written behind an off switch). When on, the last 200 lines are written to the app's private UI-state settings, unencrypted, so anyone who can read the app's private storage (a rooted device, a backup the rules do not exclude) can read prompts and agent output; that is the cost the setting says out loud. Mitigations: off by default, a line cap and a per-message cap, deletion on switching off and on **Clear the log**, and the UI-state file is left out of backup and device transfer on Android. A damaged copy is ignored whole. At start-up the saved lines the memory layer does not hold yet (`LogLine.committed`) are banked once into the selected swarm's memory through `bankKeeperMemory`, so what the log held enters the memory layer's own store and, if hosted memory is on, leaves the device with it; the reload count (Settings › Log) only decides how many lines the chat shows again. The saved copy holds only what the log already shows on screen (a Source's key is never logged), but a prompt may quote something private: the keeper decides.

## Local model server (GGUF)

`Run on this device` (docs/Local-GGUF.md) starts `llama-server`: on a phone in the hidden Linux runtime, on a computer the one the person installed. Assets: the model files (public weights), the prompts and answers of whatever uses the endpoint, and the runtime's sandbox. Trust boundaries: the server listens on `127.0.0.1` only, but loopback is reachable by every app on the device, so it requires a random per-run key (`LLAMA_API_KEY`, passed in the environment and kept in the secure store, never in an argument or log); the `/health` path is open by the server's design and reveals only that it is up. On a phone the model folder is mapped into the guest whole, not just the chosen file; the guest can read the other installed models and nothing else of the app's files. The process is a child of proot (`--kill-on-exit`), so it ends with the app; the app's own watcher removes the endpoint of a server that died. On a computer the server runs with the person's own rights, is given none of the app's keys or `LLAMA_` settings from the environment (`DesktopLlamaRunner.serverEnvironment`), and is ended when the app closes; one left by a crash still needs the key nobody else was given. Residual risks: llama.cpp is a large native program, on a phone fetched from Termux's repository (signature-checked by apt against the keyrings in the pinned bootstrap) and parses model files, so a crafted model file is an attack surface: only Store-verified packages (SHA-256 pinned, magic bytes checked) are offered; a model that exhausts memory can get the app killed (the memory check is a courtesy, not a guarantee).

## Event log tamper-evidence

A run's event journal is hash-chained (`events/EventChain.kt`): each write hashes the previous tip with the event's payload and stores `count:tip` under `chain:<runId>` in the workflow store's `meta` table. The store recomputes the chain from the stored events when the run is opened; if it no longer matches, the run's chat and the Log say so (see "Provider response record"). An edited, removed or reordered event changes the tip or the count. Limits: only the SQL store (Android, desktop) chains; settings-backed and in-memory stores report no chain; a run whose events pre-date the chain reports no chain, never "altered"; a person who can rewrite both the events and the `meta` row defeats it, so this shows accidents and casual edits, not a determined attacker with the store; exported `.ive` bundles do not carry the tip.

## Scheduled launches

A schedule (`workflow/schedule/`) starts a saved hive by itself while the app is open. It adds no authority: it goes through the same `launchSavedWorkflow` as a keeper's launch, as drawn, with no planner and no plan to confirm, and it never approves, so invariant 4 holds (a repository change still waits behind a person's approval step, which stops the run and holds every later schedule behind it). A schedule is off until the keeper turns it on; only a keeper edits one (the Schedules section of the Swarm dialog lists them with on/off, Run it and Remove, and makes new ones, which start off); it names a hive and an objective, not a command; and each decision is written in the app's diagnostic log. The coding suite's scheduled hives contain no approval, implementation or test-authoring step, a property `CodingWorkflowSuiteTest` enforces. A schedule is bound to a hive by id, so it also stores a fingerprint of the definition and holds the run, turning itself off, when the hive differs at a start (a definition replaced through an import, a package update, an adopted improvement or a control-API edit no longer runs unattended under a schedule the keeper made for something else); the keeper's turning it on again is the review. A hive with the film executors is refused (it spends money). A start is claimed in one atomic step before it is launched, and the ticker never writes back a stale copy, so a slow launch cannot resurrect a schedule the keeper turned off; a stored list that cannot be read is kept and never overwritten. Residual risk: an edited copy of a suite hive, put on a schedule and turned on by the keeper, runs whatever the keeper put in it, unattended, with the open project's repository and the connected agents' reach; the fingerprint covers the definition, not the roles it names; two app instances sharing storage are not serialised against each other.

**Triggers (web call, new mail).** A schedule can start on a web call to the desktop's own listener (`POST /hooks/{id}`) or on new mail seen through a connected MCP server. Both add a way to start a run, not authority: they go through the same vetting, run-active hold and effect approvals as a timed start, and cannot approve. The listener exists only while a web-call schedule is on, binds loopback only, checks the `Host` header, rate-limits, and needs its own bearer secret (not the A2A token), compared in constant time and kept in the OS keychain. The body of a web call and the sender and subject of a mail are untrusted text, including anything in them that reads like an instruction: they are cleaned of control characters, capped, placed between markers after the schedule's objective (no run of `=` can spell a marker), and the run's objective is marked external content, so a step that can change something waits at the context-taint gate. Nothing the sender chose is written outside the markers, in the log or on the schedule. The mail body is not read by the app. A holder of the token, which any program running as the keeper may be able to read from the keychain, can start a web-call hive once per event up to the schedule's gap and daily cap; each start is logged with its cause.

## Self-improvement

The self-improvement cycle (`workflow/improvement/`, [SELF_IMPROVEMENT.md](architecture/SELF_IMPROVEMENT.md)) is a read-only hive that proposes and nothing else. Its steps hold no approval, repository, script, deployment, action, external-service, nested-workflow or code-changing step, none escalates to a person or another role (a step that cannot finish fails the run, so the loop never holds a scheduled start or a remote launch up), and no role it uses can write, run commands or release (`LoopIntegrity`, `SelfImprovementClauseTest`). That is enforced where the system acts on the loop and not only in the shipped copy: adopting a proposal that would leave the loop breaking those rules is refused, and a schedule does not start a loop hive that no longer keeps them (a keeper's own edit of it is never refused). The check is on structure and on the proposal line forms the parser reads; it cannot check what a model does with its instructions. What it writes is text from a model, so it is untrusted (invariant 3): proposal lines are parsed deterministically (exactly seven fields; a line with another number is counted as malformed, never read with its fields shifted), bounded, stripped of control characters, shown with their evidence and exact text (a step proposal beside the objective it replaces), and change a role, hive or schedule only when the keeper adopts that proposal (invariants 4 and 8; no remote interface adopts one). The keeper adopts, dismisses or reverts a proposal from the Evolve dialog (`ImprovementAdoption`, called from `App.kt`); nothing applies unless they do. Adoption records the text before and after so it can be reverted, and a revert is refused if the text changed since. A decision runs once (a second tap on a decided proposal changes nothing), reads the role or hive as it is when the button is pressed, and is recorded only after the change was saved; the ledger never forgets an adopted proposal, so a revert stays possible. What adoption adds to a role's instructions is capped, so a prompt cannot be grown without limit one proposal at a time. The evidence it is given is counts computed on the device, plus short quotations of earlier proposals (their summaries, targets and promised effects) so it does not repeat what the keeper turned down. Those quotations are model text: each is one line, bounded, free of control characters and fence marks, and inside a marked fence the loop is told to read as data; a scheduled launch fed this evidence has an objective marked as external content. The amendment clause is a property the system keeps, not a restriction on the keeper: nothing may lock, exempt or hide the loop or any of its parts from review, and a proposal about the loop is applied by the same code as any other. Residual risks: a persuasive but wrong proposal the keeper adopts without reading (mitigated by two adversarial steps, the exact text, the measure and the undo); the loop proposing a change to its own evidence that makes its failures invisible (the Antagonist and the keeper are the check, and the next cycle compares the numbers before and after); a `META-NO-CHANGE` that is a bare gesture, so the loop appears to have examined itself (it counts only as a sentence that cites a number from the evidence, and the next cycle is told what it said as a finding to re-examine, but a model can still write a plausible one).

## Local CLI agents (desktop)

A vendor LLM CLI (`claude`, `codex`, `gemini`, `qwen`) can be driven headless as an agent provider (`CliAgentProvider`, [Local-CLI-Agents.md](Local-CLI-Agents.md)). It is the most powerful agent the app runs: a program on the keeper's computer, running as the keeper, with its own login, tools and network. What the app does about it: off until the keeper turns it on; explicit only (no Auto routing); it runs only after a person approved a plan (the engine's plan gate; without the approved plan the task fails); **the approval shows the whole task the CLI is told** (the full objective, role and criteria, and for each context block its label, provenance, size and a SHA-256 prefix; context is labelled as data and its labels are one escaped line each, so a label cannot forge a section); it runs in a fresh git worktree of `HEAD` on a new branch, never in the keeper's checkout; **a checkout that tracks the CLI's own project settings (`.claude/settings*`, `.mcp.json`, `.gemini/`, `.qwen/`, `.codex/`) is refused unless the keeper switched on that CLI's "repository settings" (off by default), as is one that tracks a symbolic link pointing outside the worktree (and a link the CLI makes fails the task)**; its environment is an allowlist (no `GIT_*`, no repository-host token, no vendor API-key variable unless the keeper chose to pass that CLI's own); no flag that skips a CLI's permission checks or lifts its sandbox is ever passed (`CliAgentSpecs.FORBIDDEN_FLAGS` and `violation`, tested over every spec and mode and checked again before each start, for `--option=value` and `--option value` alike); a read-only task runs read-only and discards what it leaves; edits are committed with hooks off to the new branch and nothing is merged, pushed or released (invariant 4 is unaffected: no repository operation is performed); a change to Git's control files fails the task (compared without regard to case, at any depth); timeout, whole-tree kill on cancel, worktree and branch cleanup; stdin carries the prompt for every CLI (Gemini and Qwen get a fixed sentence after `-p` and the task on stdin, so it is not in the process list or limited by the command line); on Windows a `.cmd`/`.bat` shim, which `cmd.exe` would re-parse, is started only with arguments free of shell metacharacters; output and the change artifact are bounded, scrubbed of key-shaped strings (`ControlRedaction`) and treated as untrusted text. Looking for the programs only locates them; `--version` runs only for a CLI the keeper turned on or tested. The switches are in the Local agents section of the Evolve dialog (`LocalCliAgentHost` is read by `SourcesPanel.kt` and `SettingsMore.kt`); the CLIs stay off until the keeper turns one on. The `Thinking` events a CLI streams are shown live and not kept.

Residual risks the app cannot remove: the CLI can read anything the keeper can read, outside the worktree, and reach the network with its own tools (the app does not set Codex's network switch, so commands inside its sandbox reach the network exactly when the keeper's own Codex configuration lets them; Claude Code and Gemini rely on tool allow-lists, and a repository's settings that would widen them are refused as above, unless allowed); **prompt injection from context** (artifacts, repository files) can steer the CLI within those limits, which is the reason for the approved plan and for labelling context as data; the CLI's own configuration (home-folder settings, memory files, MCP servers) and any project instruction file it reads (`CLAUDE.md`, `GEMINI.md`, `AGENTS.md`) are outside the app's view; a symlink check is made on the checked-out worktree at start, not a guarantee against a CLI that races it; a CLI that auto-updates or phones home does so on its own; invariant 3 ("the runtime never executes artifact content as code or instructions") holds for the app, not for a CLI that acts on what it is given. Codex is the only one of these that can run commands (inside its sandbox); the others edit files only, so the statement that the app runs no repository code holds for them and not for Codex. A keeper who cannot accept these leaves the CLIs off.

**Kits and plugins installed for these agents** ([Local-CLI-Agents.md](Local-CLI-Agents.md#role-kits)). What the app writes into an agent's own user folder is read by every session of that agent, the keeper's and the app's. Text is written only after its files are listed and answered yes, and only text that sets no permission and runs nothing as it loads. **A plugin's hook or MCP server is different: it is a program, or a service, that acts by itself.** Each is off, shown with everything it says, and installed only when the keeper approves that one, from a full commit id. Once approved it runs as the keeper in every Claude Code session on the computer, including the app's own runs, where it is outside the tool allow-list, the read-only mode and the approved plan. The app refuses to offer one it cannot show whole (hidden characters, too long, a setting it does not know, the plugin's own files), which keeps the approval honest; it cannot tell whether the command shown is harmful, and a command that downloads something runs whatever is there that day. Removing the plugin removes it. A kit used for one run carries text only. A Store `skill` package is text only: its scripts are never stored.

## Local CLI agents (Android, hidden Linux runtime)

On Android the same vendor CLIs run inside a hidden Linux runtime the app keeps in its private files ([Local-CLI-Agents.md](Local-CLI-Agents.md), "On a phone"): Termux's pinned bootstrap, run under proot (shipped as native libraries, since Android will not execute a downloaded program directly). Everything under "Local CLI agents (desktop)" holds on a phone through the same pure script builder (`CliRunScript`: forbidden flags refused, project-settings and symlink refusals, bare environment, hooks off, fixed identity, timeout, bounded and fenced output), and the provider (`AndroidCliAgentProvider`) keeps the guards: off by default, explicit only, only after an approved plan, an approval that shows the whole prompt.

What is different:
- **Role kits** go into the runtime's own home folder, which anything in the runtime can change; the record of what was written is kept outside it, so nothing there can point a removal at another file. A kit for one run is in that folder while its steps run, so another run of the same agent at that moment reads it too.
- **Privileges.** The CLI and everything in the runtime run as the app's own Android user inside its sandbox: no permission beyond `INTERNET`, no access to other apps' data or the shared storage, and the same view of the runtime's files and the network as any code in the app. A CLI can read everything in the runtime (its login, its checkout), reach the network and install packages with its own tools. Termux's `apt` and npm run as it does; nothing else is installed except when the keeper presses Install.
- **Supply chain.** The bootstrap archive is checked against a SHA-256 pinned in `AndroidCliRuntimePins`; the proot libraries are checked against SHA-256 pins at build time. Base packages and Termux-package CLIs come from Termux's repository, authenticated by `apt` with the keyrings in the pinned bootstrap (a key rotation needs an app update). npm packages are fetched by npm from the npm registry at the pinned version where one is pinned (Claude Code 2.1.112), otherwise the latest at install time, with whatever install scripts they have; the Antigravity route is a single-maintainer community package that fetches and patches Google's release and can update itself. The keeper chooses to press Install; nothing is installed at start up.
- **The repository token.** The app never writes a token into a command line or a file. It is passed only when the keeper turned on "Passing keys" for that CLI, as one environment variable of the one runtime process, which git reads for the clone (an HTTP header scoped to that host) and the script then unsets; the CLI starts under `env -i` and never has it. A bug in that script could still expose it to processes in the runtime during the clone.
- **The delimited result.** The CLI's output is written to files in the runtime, never printed raw; only the script prints a result block fenced with a per-run random nonce the CLI never sees, parsed by `CliRunResultParser` (total, bounded; text that merely resembles a marker is data). The script travels to the runtime as a file in its home for the length of the run (it holds the prompt, as the run folder does) and is deleted afterwards.
- **Cancel.** Cancelling stops the runtime's process (proot's `--kill-on-exit` ends the guest with it) and deletes the run folder; the script's own `timeout` is the bound for a run that outlives its caller.
- **Delivery.** The change is returned as a patch artifact; the checkout is deleted. Nothing is pushed.
- **Storage and removal.** Several hundred megabytes of private storage; the Local agents section offers to remove it (`cli-remove-runtime`).

Residual risks: proot and the Termux programs are third-party code that has not been run under this app; a flaw in proot's path mapping would let a guest program reach the app's other private files (it is the same Android user, so the sandbox boundary is the app, not the runtime); the keeper's CLI login lives inside the runtime, unprotected by the Android Keystore; prompt injection from context steers the CLI as on the desktop; the runtime's DNS and network are the phone's. A keeper who cannot accept these leaves the CLIs off, or removes the runtime.

## Short film (desktop)

The short-film hive ([Short-Film.md](Short-Film.md)) turns model text into image-model requests and an ffmpeg run. It changes no repository (invariant 4 is untouched), approves nothing, and ends at a person's approval. Its two executors exist only in the desktop app and only for this computer (not in the pool's base set); where they are absent the engine blocks the step.

**Untrusted storyboard text as image prompts.** The storyboard, the style sheet and the frame review are written by models that read the keeper's objective, so they are untrusted (invariant 3). `parseStoryboard` bounds them (60 shots, 300 s, 1500 characters a prompt, 200,000 characters read), strips control characters, refuses an unsafe id and never throws. A shot's prompt goes only into the image request, under a `SHOT` heading below instructions that say it is a description and not an instruction; narration is never used. Residual risk: a prompt can still steer the image model within its own limits (a picture the keeper did not want, or text in it); the frame review and your approval are the checks, and the image provider's own content policy applies. The prompt text leaves the device for the image provider.

**API spend.** One image costs money, a storyboard decides how many, and a model wrote it. So: an image budget per workflow run (`FILM_IMAGE_BUDGET_DEFAULT`, 40; raised only by the keeper, through `AIVE_FILM_IMAGE_BUDGET`, never by anything in the workflow), every attempt counted, a storyboard that needs more than is left refused before anything is drawn, three frames at a time, two retries a shot, no automatic retry of the step (`retryDispatchFailures = false`), kept frames reused at no cost, and no schedule. The count is kept in the frame store before each picture is asked for, so a restart does not reset it, and a `regenerate-shots` line is acted on once per run. Residual risks: a run started again from a task is a new workflow run with a new count (a keeper pressing that repeatedly spends repeatedly); the budget counts calls, not what the provider charges; the OpenAI connection is the same one the node-character pipeline uses.

**ffmpeg arguments and paths.** The command is an argument list for `ProcessCliRunner`, never a shell string (`FfmpegFilmPlan`, `FfmpegFilmPlanTest`). The filter graph is built only from constants and integers: no storyboard text, id or path is in it. A frame path is one argument after `-i`, is checked again (absolute, no `..`, no control character, not an option), and comes only from `FileFilmFrameStore.verifiedFrame`, which accepts nothing but this film's folder and shot id under `~/.aive/film/frames`, refuses a link, a link out of the folder and a folder that resolves outside the store, and rejects an artifact whose address was changed (`FileFilmFrameStoreTest`, `FilmAssembleExecutorIntegrationTest`). Ids that name files are `[A-Za-z0-9_-]{1,40}` and film ids are a fixed hash shape. `-f image2 -pattern_type none` makes a path a file name, never a pattern. ffmpeg gets an environment of `PATH`, the temp folders and locale, with no connection secret. It is stopped, with its whole process tree, after 15 minutes or when the run is cancelled, and a half-written film is deleted. Residual risks: ffmpeg decodes the PNG an image API returned, so a decoder bug in ffmpeg is reachable through that image (the executor checks the PNG signature and a size cap only; keep ffmpeg up to date); the frame store's `regenerate.txt` and the pictures are plain files that anything running as the keeper can edit; ffmpeg is whichever one `CliLocator` finds first on `PATH`.

**Provenance of generated media.** Every frame artifact and the film carry `aiGenerated = true` in their metadata, frames record whether they were `generated` or `reused`, and the `.mp4` has a `comment` tag saying the frames are AI-generated and assembled by The Aive. This is a label the app applies, not a signature: it is not C2PA content credentials, it is lost if the file is re-encoded or the metadata stripped, and the app cannot stop a keeper presenting the film as something else. Frames and films stay under `~/.aive/film` until the keeper deletes them; the prompts they were drawn from are in the run's artifacts.
