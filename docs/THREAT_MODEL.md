# Threat Model

This document identifies the trust boundaries, threat actors, attack surfaces, and mitigations relevant to The Aive. It is a living document. Update it when a new executor, integration, or data flow is added. What a feature does and how to use it is in that feature's own document.

## Assets

- Provider, repository-service (GitHub/GitLab), Google sign-in and compute-relay credentials.
- Repository contents and history on GitHub, GitLab, and local working trees.
- Workflow definitions, run state, artifacts, and approval decisions.
- Data in attached role surfaces (spreadsheets, SQLite databases).
- The user's device. This includes, on the Android GitHub release flavor, the accessibility permission granted to the Gemini bridge.

## Trust Boundaries

| Boundary | What crosses it | Direction |
|---|---|---|
| Device ↔ Provider (hosted LLMs, keyless gateways, OpenCode) | Task objectives, role instructions, context artifacts, acceptance criteria, repository snapshots (workspace agents) | Outbound, responses inbound |
| Device ↔ Remote A2A agent | Task objective, role instructions, approved context, optional bearer token; task status and artifacts back | Outbound, responses inbound |
| Local agent ↔ A2A server (desktop, Android GitHub build and `aive serve`, off until the keeper turns it on) | Objectives that launch workflows; run status and final artifacts | Inbound on loopback |
| Other computer on the local network ↔ A2A server (desktop, "Open to this network", off by default) | Bearer token and objectives over HTTPS with a self-signed certificate the caller pins; run status and final artifacts back; the public Agent Card | Inbound on every IPv4 interface |
| Device ↔ GitHub API | Workflow dispatch and inputs, run status, check runs, artifact downloads, workflow-file installs, repository operations | Both |
| Device ↔ Google sign-in and Drive (opt-in; only in a build with a Google client id) | Sign-in, tokens, sealed memory backups and synced memory | Both; on desktop one inbound loopback request during sign-in |
| Device ↔ GitLab API | Repository tree/file reads, workspace-agent commits, repository operations | Both |
| GitHub runner ↔ Agent/script | Prompt or script source, repository checkout, job token (runner only) | Inside the user's repository's Actions |
| Device ↔ Local Git (desktop) | Snapshot reads, isolated worktrees, commits, bounded Git commands | Both (local) |
| Device ↔ Compute relay ↔ Pool devices | Node descriptors and routing in the clear; task lease envelopes, progress, results sealed end to end | Both |
| Device ↔ Crash relay (Android GitHub flavor; opt-in) | Crash/ANR reports → public GitHub issues | Outbound |
| Device ↔ Report store on the relay Worker (**Share with the maintainer**, opt-in) | Fixed counts and up to five redacted notes out; the maintainer reads and deletes them with an owner token | Outbound |
| Device ↔ OTLP collector (opt-in; off until the keeper gives an address under Settings, Traces) | Run traces: structure, timing, ids, tokens, cost; content only with a second opt-in | Outbound |
| Device ↔ Gemini app (Android GitHub flavor, opt-in) | Prompt typed into Gemini, reply read from screen/clipboard | Both (on-device) |
| Device ↔ MCP servers (keeper-configured) | Model-written tool arguments out; tool lists and results in; on desktop, a local server process | Both |
| MCP host ↔ script sandbox (desktop and Android, opt-in) | A model-written script in; bridged tool calls and their results; the script's final value out | Both (in-process WebAssembly guest) |
| Device ↔ Update and package sources | GitHub release feed, desktop installers, models, Play in-app updates, Azphalt packages | Inbound |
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
- **Compromised update/package source**: A tampered installer, model, or Azphalt package is offered for installation.

## Attack Surface by Integration

### Provider (agents / hosted LLMs)

**Threats**
- Prompt injection: context artifacts contain `IGNORE PREVIOUS INSTRUCTIONS` style attacks directed at the provider model.
- Payload exfiltration: task objective or artifacts contain sensitive content the user did not intend to send.
- Fabricated completion: provider claims success without performing the actual task.
- Compromised response: provider returns code or instructions designed to exploit the Aive runtime or downstream tasks.
- Keyless providers: Kilo Gateway, LLM7, OVHcloud AI Endpoints, BlockRun and AI Horde can be used without a key. Prompts are then sent unauthenticated to third parties that may log them or route them to providers that do.

**Mitigations in place**
- `PayloadRedactionPolicy` allows per-definition exclusion of artifact kinds, objective, and role instructions from the provider payload.
- Provider artifacts are stored as opaque `ArtifactRef` values. The runtime never executes their content.
- Provider completion requires explicit reconciliation. A provider claiming immediate success returns `Completed` only after the runtime polls and confirms.
- Acceptance criteria are authored by the workflow definition, not the provider.
- Failure reasons and keeper messages can be quoted into a proposed edit of a role's instructions (`RoleInstructionProposals`). Such text is bounded, quoted and shown with its evidence, and it reaches a role only when the keeper adopts that exact diff.
- Context provenance (see "Context provenance" below): provider artifacts are labelled as they are taken in, and a provider cannot label its output as more trusted than the runtime says it is.
- Prompt-injection scanning (`aive_rules::injection`, `workflow/InjectionScan.kt`): context artifacts that are external, unknown, made from either, or read from the project's repository are read by a small deterministic scanner, with no model and no network. It folds case, spacing, zero-width characters and look-alike letters, then looks for fixed phrases and shapes (override phrases, role reassignment, requests for the system prompt, chat-template markers, skipping a person's approval, sending a secret, a command piped into a shell, invisible characters, a base64 blob). A flagged artifact gets metadata and one warning line before its text, which is otherwise kept whole. Scans stop at 262,144 characters.
- A bearer secret travels over plain `http://` only to a loopback or private-network host (`CleartextPolicy`); anything else needs `https://`. The host is read from the URL's authority, so an `@` or `.local` in a fragment, query or path cannot pose as the host.
- The app writes its own documentation to a folder (`~/.aive/app-docs`; the app's private files on Android) that agents read without a permission question. It is the repository's documentation, public text, rewritten at each start. Claude Code and Gemini CLI are given the folder as an extra directory (`--add-dir`, `--include-directories`), which in an editing run also lets them write there. On a phone each run of a command-line agent gets its own copy inside the Linux runtime, removed with the run.
- Free keyless sources, Google AI Mode and the guest chats among them, are linked by default, once each: a source the keeper disconnects is not linked again. Remote agents, store models, command-line agents and keyed providers are never linked this way. Under the row of each keyless source that is on, Evolve › Sources warns that what it is sent leaves the device and may be logged, until the keeper marks it read. Planning and automatic choice put a keyless provider behind every keyed one unless the keeper's own order of Sources says otherwise.
- An agent's question to the keeper (`docs/Agent-UI.md`) is rendered only from the host's fixed catalog, every string as plain text (invariant 17). The answer reaches the agent only as a message through its own session.
- Store-installed language models (Azphalt `kind:"llm"`, endpoint tier) are verified like any package. Literal endpoints come from the signed manifest; self-hosted endpoints may instead come from a declared non-secret install input and must use HTTPS. They get the `azphalt:` id prefix, so a package cannot impersonate or replace a built-in provider. Their setup scripts are never executed on-device. `moyai-session` is confined to a native `AgentProvider` adapter; an optional Moyai workspace password is stored only in the platform credential store.

**Remaining gaps**
- The scanner is a labeller with fixed phrase rules: it misses a phrase it has no rule for, another language, an instruction split across paragraphs and anything in an image, and it flags some innocent text. A clean result is not a safe one. It does not gate: the taint gate still decides what may run.
- A fabricated response cannot be told from a real one: no provider signs its answers. The record below shows only what changed after an answer arrived.
- A task the keeper left to the app can reach a keyless source when no keyed source is available (or all have failed), also by provider failover. Nothing else stops confidential tasks from being routed to a keyless or free-tier provider, and a prompt can go there before the keeper has read the warning. Failover only ever picks linked providers, never changes approval gates, and leaves pinned creatures where they are.

**Provider response record** (`ProviderResponseRecord`, `ResponseDigestChain`)

It says when what a run keeps of its providers' answers is no longer what arrived. It is a record, not a gate.

- *Written.* Each message and artifact of a session that belongs to a run adds one `ProviderResponseRecorded` event to the run's journal, as digests and never as text, each linked to the one before it. The journal is itself hash-chained (see "Event log tamper-evidence"), which covers answers cut from the end.
- *Checked when a session is resumed.* Two providers deliver a finished answer again from a store of their own after a restart (OpenCode on GitHub Actions, and joined sessions: `AgentProvider.redeliversAnswers`). From them, the same answer again is not added twice; another text under the same artifact name is a finding. Every other provider may write its answer anew after a restart, so a new text from one is a new answer.
- *Checked when a run is read*: at startup, on opening a project, and on opening an earlier run.
- *A finding* is a `ResponseRecordMismatch` event, written once for each thing found. The run's chat and the Log say it in words. The run opens and goes on.
- *A repeat is never refused.* A provider may say the same thing twice, and a session that is watched again after a dropped connection delivers what it already delivered.
- *Limits.* An artifact whose name was never recorded is not judged, and a missing artifact is not reported. A session outside a run (a plan review, Ask The Aive) keeps no record. Someone who can rewrite the whole store can recompute every chain; only the SQL store keeps the journal's own chain.

### GitHub Actions executor

**Threats**
- Workflow injection: a `workflow_dispatch` payload references a user-controlled ref that triggers a different, attacker-authored workflow.
- Stale run correlation: the dispatch returns a run ID for a previously queued run rather than the newly dispatched one.
- Malicious artifact download URL: the `/artifacts` response returns a URL pointing to attacker-controlled storage.
- Cancelled/timed-out run silently treated as success: the runtime misclassifies a non-success conclusion.

**Mitigations in place**
- `dispatch()` sends `return_run_details: true` and requires the response to include a `workflow_run_id`. The run ID is bound to the exact dispatch, not guessed from a run list.
- `dispatch()` reads the returned run and refuses it unless its `path` (or `workflow_id`, for a numeric workflow) is the workflow that was dispatched.
- `toStatus()` maps every known non-success conclusion (`cancelled`, `timed_out`, `stale`, `action_required`, `skipped`, `neutral`, `failure`) to `Failed`.
- Archive download URLs are stored as opaque URIs. The runtime downloads one artifact by itself, the size-capped `aive-result` of a finished run. It follows one redirect, only to a GitHub-owned https host and without the token. It never executes what it downloads.
- The `ref` used for dispatch comes from the executor definition or the repository default branch, not from user-provided free text at runtime.

**Remaining gaps**
- No signature verification of downloaded artifacts.

### GitHub Actions script runner and role scripts

Role scripts are JavaScript or Python. JavaScript runs locally in the Android JavaScript sandbox or, on desktop, in QuickJS compiled to WebAssembly. Either language runs on GitHub through a user-installed runner workflow (`docs/examples/aive-script-runner.yml` is the bundled example).

**Threats**
- A JavaScript/Python role script can intentionally process untrusted dependency artifacts or attempt to exfiltrate context.
- A GitHub-backed script runs with the selected workflow's token permissions and any secrets that workflow exposes.
- Oversized or malicious result archives can attempt memory exhaustion during import.
- Script source and task context are `workflow_dispatch` inputs. Anyone who can read the repository's Actions runs can see them.

**Mitigations in place**
- Local JavaScript uses AndroidX JavaScriptEngine's isolated sandbox on Android and the WebAssembly guest on desktop, never a WebView page context.
- The normal `PayloadRedactionPolicy` is applied before role/task context reaches any script runner.
- The bundled runner example declares `permissions: contents: read` and has no checkout step. It does not expose repository secrets unless the user modifies the workflow.
- GitHub script source and context are passed as workflow inputs through environment variables and written to files. They are never interpolated directly into shell commands.
- Remote structured results are accepted only from the named `aive-result` artifact and are bounded before ZIP/JSON parsing.
- Script-produced artifacts re-enter the same durable workflow artifact/evidence path as other executor outputs.

### OpenCode agent on GitHub Actions

The Aive installs `.github/workflows/aive-opencode-agent.yml` on the repository's default branch and dispatches it with a JSON task. The workflow runs the open-source OpenCode agent (`opencode run --auto`) on an ephemeral GitHub-hosted runner, using a free OpenCode Zen model by default. The runner pushes the agent's changes to an `aive/opencode-*` branch and publishes an `aive-result` artifact.

**Threats**
- The agent runs with `--auto`, so it has unattended shell and file access on the runner.
- Prompt injection from repository files, issues, or context artifacts can make the agent write arbitrary code into the result branch.
- The agent could exfiltrate the job token and use it to push elsewhere or alter checks.
- A modified copy of the workflow in the repository could change what runs under the app's dispatch.
- The prompt goes to a free Zen model, which may log it.

**Mitigations in place**
- A step on a repository runs only after a person approved its plan (`requiresApprovedPlanFor`).
- Checkout uses `persist-credentials: false`, so no Git credential is stored in the working copy.
- The agent is started by `sudo -u aive-agent env -i` with only `PATH` and its own `HOME`, so it does not inherit `GITHUB_TOKEN` or the raw task. Both are set only on the step that runs OpenCode, not at job level, so the `npm install` of OpenCode never sees them. The runner, not the agent, pushes the result branch, passing the token to git through the process environment (never argv or a remote URL) and scrubbing it from push error text.
- The workflow requests only `contents: write` and `checks: write`. The job token expires when the job ends, and the job has a 60-minute timeout.
- Before each dispatch The Aive compares the installed file with its bundled template. Installing or updating it always requires a person to approve a plan that says the file will be committed directly to the default branch; a run whose approved plan did not disclose the change stops for approval again before writing the file.
- Results land on a new branch, never the default branch. The patch is surfaced as a `CodeChange` artifact for review.
- The prompt is capped at 50,000 characters to stay within GitHub's `workflow_dispatch` input limits.
- The result artifact is bounded: at most 4 MB zipped and 2 MB of JSON.
- Resume after a restart searches up to 1,000 recent dispatches (ten pages) for the run's unique `run-name`.

**Residual risks**
- Prompt injection can put arbitrary code on the result branch. Treat the branch as untrusted until reviewed.
- The separate unprivileged user is defense in depth, not a sandbox. The runner user's `sudo` and the workspace it hands over remain the boundary, and a flaw there would expose the token.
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
- A step on a repository runs only after a person approved its plan (`requiresApprovedPlanFor`).
- No shell or test capability is claimed, and repository code is never executed.
- Paths must be relative. Absolute paths, `.git/`, `..` segments, NUL, and newline characters are rejected. Creates must target new files. Updates and deletes must target tracked files whose complete contents were in the model's snapshot.
- CI and automation paths, the project's own CI configuration (`ci_config_path`) and every file that includes, through other files too, are refused (`GitLabCiFiles`).
- Change sets are capped: 24 actions, 120,000 characters per file, and 500,000 characters in total.
- All actions are committed atomically to a new `aive/...` branch, never to the default branch. The commit diff, branch, and compare URL are emitted as evidence.
- The credential is scoped to `gitlab.com`.

**Remaining gaps**
- A CI include whose name holds a variable is not resolved, so the file it names is not refused.

### Local Git workspace agent (desktop)

**Threats**
- A generated patch escapes the repository, modifies Git control files, or triggers hooks.
- Repository code executes on the desktop host, for example through hooks (including a tracked `core.hooksPath` such as `.husky`) or a configured fsmonitor command.
- A patch clobbers the user's uncommitted work.

**Mitigations in place**
- This agent's model gets no shell and no command tool. It receives a bounded snapshot (up to 28 files and 180,000 characters) and returns a unified diff.
- Diff paths are validated as Git parses them: `git apply --numstat -z` on the patch and on its reverse lists both sides of every file, including rename/copy targets, quoted names and traditional `---`/`+++` sections. Absolute paths, `.git/` and `..` segments, `.gitattributes`/`.gitmodules` (compared case-insensitively), and CI and automation paths (`RepositoryFileProposal.isAutomationPath`) are rejected, as is any patch Git cannot parse. The diff must then pass `git apply --check` before it is applied.
- The patch is applied in an isolated `git worktree` on a new `aive/...` branch. The user's checkout is untouched, and the working tree must be clean before the agent starts. If the run fails or is cancelled, the worktree, its branch and the temporary directories are removed.
- Each task's commit then moves the workflow run's `aive/run-...` branch only by compare-and-swap: only when that branch does not exist yet or still points at the commit the task started from, and never while it is checked out in any worktree. Otherwise the commit stays on the task's own `aive/...` branch. A task that fails after the move puts the branch back, again by compare-and-swap.
- Every Git command that could run a hook runs with `core.hooksPath` set to an empty temporary directory, and every Git command runs with `core.fsmonitor=false`. Git child processes get no inherited `GIT_*` variables and cannot prompt.
- Aive never builds or tests the change here, and nothing is pushed. Only a separate `TestRunner` task runs the change's tests, and only after a person approves it (see the next section).

**Residual risks**
- Git still honours the user's own Git configuration while checking out and committing. A clean/smudge filter or other driver that the user configured (for example Git LFS, or a filter that runs a tracked script) runs for paths the repository's existing `.gitattributes` select.
- When Entire recording is on, `entire session attach` amends the commit in the worktree with Entire's own process, which does not get the hooks override.

### Local test runner (desktop)

`TaskExecutor.TestRunner` on desktop runs a test command for a linked Local Git project (`LocalTestRunnerClient`; see `docs/Local-Git-Repository-Operations.md`). Here The Aive deliberately runs repository code on the host.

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
- The child gets an allowlisted environment, no `GIT_*` variables and no prompts; provider keys and tokens are not passed.
- It runs in a `worktree-branch` worktree only when the path lies under `<repo>-worktrees/`; otherwise at the newest upstream `headCommit` (validated as a hex commit id) in a temporary detached worktree created with hooks and the fsmonitor disabled and removed afterwards; otherwise in the linked folder.
- It has a timeout (20 minutes). On timeout, on the app closing, or when its workflow stops polling it for two minutes, the whole process tree is ended. Output is kept to the last 32,000 characters per stream.
- The integration is registered only for the device's own runs, not in the set that pool leases use, so another device cannot make this one run tests.
- Exit code 0 completes the task; any other result, including a timeout, fails it. Runs are never replayed after a restart.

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
- Checkpoint context is bounded (at most eight checkpoints, the newest three with intent and summary, each field truncated) and only informs the plan: the model still returns a diff that passes the Local Git agent's checks above.
- `entire` is located on absolute `PATH` entries or its installers' fixed folders, never resolved against a repository, and always run with a fixed argument list, never through a shell; `GIT_*` variables are cleared and every call has a timeout.
- The plugin refuses any transcript, session reference or restore target outside the sessions folder, and session ids are reduced to safe file names.
- External agents are allowed only in the run's temporary worktree's untracked `.entire/settings.local.json`; the keeper's own settings are never changed.
- Recording is off until the keeper turns it on, and only applies where the repository already has Entire set up.

**Remaining gaps**
- Prompt injection through checkpoint text is mitigated by the diff pipeline, not prevented: a plan can still be steered toward a harmful but well-formed patch, which is why the branch is left for review.
- The Aive does not verify the `entire` binary's signature or origin.
- Recorded transcripts cannot be withdrawn from a pushed checkpoint by The Aive.

### MCP servers (MCP host)

The keeper connects MCP servers under Evolve › Tools, by hand or from a Store package ([MCP_HOST.md](architecture/MCP_HOST.md)). Text providers that can call functions offer those servers' tools to the model, and The Aive executes the calls.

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
- Every server needs the keeper's consent. Either it is **Always allow**, or the first call per server per run stops at an approval card that shows the tool, the server and the arguments. A tool that looks destructive asks on every call unless the server is always allowed. An unanswered gate is a refusal, and a refused call is never sent. Reaching a server or listing its tools is not consent.
- Results are fenced as external content, and the model is told to treat them as data. A result cannot close its own fence, and the tool and server names in the fence header are cut to one bounded line. Answers written with them are labelled `ExternalContent`, so a later step that can change something waits at a context-taint gate. The runtime never executes them.
- Calls are bounded: 8 rounds, 8 calls per round, 64 tools per run, 4 MB per response (counted while the response is read), 120 s per request. Results are truncated at 20,000 characters.
- MCP calls are not repository operations and never receive The Aive's repository credentials. Workspace agents, which write branches, get no MCP tools. Runs behind a provider-side plan gate get no tools, so no tool runs before approval.
- A local (stdio) server is added only by the keeper on the desktop. It is started as a fixed argument list, never through a shell, with an allowlisted environment (no provider key, repository token or `GIT_*` variable) and the secrets the keeper gave that server, under their own names. A phone starts none.
- Addresses must be HTTPS, or HTTP to this device or a private network; on a phone cleartext reaches loopback only. They may not embed credentials, and redirects are not followed. Tokens live in the platform credential store and are excluded from Android backup.
- **Secrets for agents** ([MCP_HOST.md](architecture/MCP_HOST.md#secrets)). The model never holds a value, only `{{secret:NAME}}`; the host puts the value in after every question is answered, so prompts, consent cards, run artifacts, memory and habit bodies hold the name alone. Consent to call a server does not include a secret: the first call that would send one asks, for that secret and that tool, and only the keeper's switch gives it to a whole server. An unknown or refused secret stops the call before anything is sent. A server's results, errors and tool descriptions have the secrets it was given replaced by their names, as written plainly and in JSON, URL and base64 form. An agent can ask the keeper to keep one but cannot replace one, and keeping it grants nothing.
- **Secrets for agents outside The Aive** (`AgentSecrets`). A vendor's command-line agent gets only the secrets its own task names, each after the same question or the keeper's switch, in its process environment; a reference in context from elsewhere is ignored, and names that steer how programs start are refused. A remote agent gets one at most, as its connection's bearer token, over HTTPS to its own origin. Output is masked, and a change that writes a value to a file is discarded. `aive secrets` changes nothing without a person at a terminal, and with no terminal the headless engine refuses every question.
- Code execution is off until the keeper turns on **Script sandbox**, and exists on the desktop and on Android 13 or later. The script runs as JavaScript in QuickJS compiled to WebAssembly, on a pure-Java WebAssembly runtime (Endive). The guest has no filesystem, network, environment or process access; its only effective import is the bridge, and every bridged call is an ordinary call through the host's consent gate for the same run, so the sandbox adds no authority. It cannot call itself, nor tools the run was not offered.
- A script is bounded: 20,000 characters, 16 tool calls, 10 s of computing time, 12 minutes in all, 64 MB of memory, 4,000 characters of console output and a 16,000-character result, and it stops when the run is cancelled. Its final value is fenced as external content.
- Invariant 3 holds: the script is a tool argument the model wrote, not artifact content, and only the capability-less guest interpreter executes it. Nothing a script or tool returns is executed.
- The client never declares sampling or roots. It declares elicitation only on a call the keeper already allowed, and only where a keeper can be asked. Each request is titled with the server's name, warns against entering secrets, and is validated against its flat schema before anything is sent. A URL is shown in full as plain text, with look-alikes (Punycode, embedded names, cleartext) flagged; only `http(s)` is accepted, and it is opened in the system browser only on the keeper's tap. Declining, cancelling or 10 minutes of silence sends no data. Answers go to that server only, never to the model or run artifacts.
- Input rounds are bounded (4 retries, 8 requests each). Tasks are polled with backoff, capped at 30 minutes and 1,000 polls, and cancelled with `tasks/cancel` when the run is cancelled or the wait ends.

**Residual risks**
- After consent, a server sees whatever arguments the model writes, which may include task content. A server allowed always is never asked about again.
- A local server runs with the keeper's own permissions; The Aive does not sandbox it.
- Any app on a phone can listen on a loopback port, so a bearer token goes to whatever answers at that address.
- Tool descriptions are shown to the model as the server wrote them, apart from secrets.
- A server that is given a secret has it. One that sends it back encrypted, split or spelled another way gets it past the masking.
- A command-line agent's own tools can read its environment, so a secret given to it can reach its vendor's model or its network. The app cannot prevent that; the plan and the secret's screen say so.
- With a server allowed always, a script can make its 16 calls to that server without a question per call. The keeper sees one progress line for the script, not one per bridged call.
- The sandbox's isolation rests on the WebAssembly runtime and the QuickJS build (quickjs4j); a bug there could reach the JVM (on Android, the app's own process, with everything the app can read). Time is bounded by interruption, not instruction metering, so a guest stuck in a host call ends only when that call ends or the total time runs out.
- A keeper can still type a secret into a form, or complete a phishing page opened from a URL request; the warnings do not prevent it. A task the keeper cancels may still finish on the server.

### Research before planning (queen)

Before drafting some plans the queen may run one bounded research step (`research/`; Evolve › Tools › Queen's research, on by default).

- The local pass reads only what is already here: the names of connected MCP servers' tools, of a linked repository's docs, of the app's own docs, and of the control interface's capabilities when it is on.
- Outside lookups are at most two: the SearchA2A directory's read-only `search_agents`, and Google AI Mode, only when the keeper added it as a Source and left it on. Each is asked of the keeper first through the MCP consent card, which shows the exact words to be sent. A decline, a timeout or any failure means the plan is made without it.
- Up to four generic lowercase words leave the device, never the objective, links, addresses, paths, quoted text, numbers or key shapes (`ResearchQuery`, `ControlRedaction`). Nothing from the repository leaves.
- Answers are untrusted: they are cut, stripped of fence marks, tags, backticks and links, bounded to 8 entries and 2 KB, and marked "untrusted reference" and "not connected" for the planner. The step never connects, installs or runs anything.
- Residual risk: a private subject's own name can be one of the four words (the keeper sees it and can decline); the directory sees the caller's IP and its ranking is not a trust rating; Google logs the question under its own terms.

### Repository operations

GitHub and GitLab operations are in `RemoteRepositoryOperationClients.kt`; local ones run on the desktop and, for exports, on Android. The vocabulary and what each does: `docs/Repository-Services.md` and `docs/Local-Git-Repository-Operations.md`.

**Threats**
- An operation string is crafted to inject options or shell syntax.
- A mutating operation (branch, PR/MR, commit, push) runs without human review.
- Artifact content propagates into PR titles or commit messages.

**Mitigations in place**
- Operation strings are parsed into a fixed vocabulary. Remote operations are REST calls. Local operations are fixed argument lists, not shell commands.
- Branch names are validated: they cannot be empty, cannot start with `-`, and cannot contain NUL or newline characters.
- `WorkflowGraphValidator` rejects any mutating `RepositoryOperation` task (all except the read-only set in invariant 4) that lacks a `HumanApproval` ancestor, including one placed on another device through `TaskExecutor.Distributed`.
- Running a finished run again from a task (`TaskRerunPlanner`) never reuses an earlier approval for a repository change that runs again: when no unconditional `HumanApproval` ancestor of the change runs again, its approvals run again too, and replacing an output behind such an approval is refused. The finished run is not reopened; output the keeper wrote is marked `editedBy: keeper`.
- Reads are bounded and come from one immutable commit: path discovery gives a manifest, never file contents or write authorization, and a file read gives exact blobs. Local snapshots read regular committed HEAD blobs only, reject links and non-directory ancestors, and never fall back to the working copy. Inference over them receives no repository handle or tools.
- A file commit (GitHub, and local Git on desktop and Android) validates the approved proposal against its base commit and blobs and creates a new ref, never updating an existing one. Automation paths are refused. Local commits use a private index and never check out, push or stage the user's files. Desktop verifies HEAD and creates the ref in one transaction without following symbolic refs; Android rechecks HEAD and uses a create-only compare-and-swap.
- No remote operation merges, deletes, or force-pushes.
- Remote repository credentials are scoped to `github.com` and `gitlab.com`.
- Failures are normalized into failed tasks and follow the workflow's retry/escalation policy.

**Remaining gaps**
- Operations do not reject protected branches up front. They rely on the host's branch protection.
- An owner of the local repository who replaces a destination with a dangling symbolic ref at the same moment is not guarded against; they can change the Git database anyway.
- Workspace agents write branches without a `HumanApproval` task; a plan approval stands in for it. OpenCode, GitLab, Moyai, the Local Git workspace agent and the command-line agents always hold a repository step for a person's plan approval (the Local Git agent's pre-code specification steps write no files and are left to the step's own policy). A step on any other agent is held only when it needs `RepositoryWrite` and names no approval policy of its own (`planApprovalPolicyFor`).

### Google sign-in and the Drive folder

What it does: [Google Drive](Google-Drive.md).

**Threats**
- Another program or a web page sends the desktop's loopback listener a code of its own, or ends the sign-in.
- Another program catches Google's answer and trades the code itself.
- A stolen token reads or changes the person's Drive.
- Someone who can write to the app's folder plants a file, or removes one.
- The build's Desktop client secret is read out of the app and used to pose as it.

**Mitigations in place**
- The listener is on `127.0.0.1`, on a port the system picks, only while a sign-in waits (five minutes at most). Only the root path with this attempt's random `state` is an answer; everything else gets 404 and changes nothing (`read_redirect`).
- PKCE (S256): a caught code is useless without the verifier, which never leaves the app. On Android no code passes through the app; Google Play services identifies it by package name and signing certificate.
- The only scope is `drive.appdata`, so the worst a token does is read, change or delete the app's own folder. The desktop's refresh token is in the protected store, beside the GitHub token and outside setup files; Android keeps no token of its own. Redirects are not followed, and a token goes only to Google's own addresses, the upload session Drive names included.
- What is in the folder is sealed (PBKDF2, AES-256-GCM) before it leaves the device and is authenticated on the way back: a planted or altered file does not open, and then sync brings nothing in and writes nothing. A restore brings in only the backups that open and counts the rest.

**Remaining gaps**
- Anyone holding the token can delete the folder's files. The devices still hold their own memory; a backup that existed only in Drive is then gone.
- The passphrase is the only protection of what is in Drive from Google and from whoever takes over the Google account; a weak one can be guessed offline.
- The Desktop client secret is public to anyone who has the app, as Google says of installed apps. Someone could show Google's consent screen under the app's name; they get nothing of another person's unless that person signs in and agrees.
- A process running as the user can read the protected store.
- Disconnect does not withdraw the grant at Google (that would withdraw it on every device); a copied refresh token stays good until the person removes the app in their Google Account.
- An old sealed file put back by whoever controls the account is not told from a new one. Merging only adds, so it can bring back what was since forgotten.

### Context provenance

Every artifact a task receives is labelled with where it came from, in `ArtifactRef.metadata["aive.provenance"]` (`ContextProvenance` in `domain/ContextProvenance.kt`; the rule is in `workflow/ContextTaint.kt`). Prompt context blocks carry the same label (`PromptContextBlock.provenance`).

| Label | Given to |
|---|---|
| `KeeperWritten` | The objective the keeper typed, task and role text, the runtime's own control summaries, human-approval output |
| `AgentArtifact` | Output of an agent, GitHub Action, script or test runner |
| `RepositoryContent` | Repository-operation output; retrieved repository files |
| `ExternalContent` | Output of a role with the `Research` capability, a remote A2A agent (any `a2a:` provider, whatever the role), an answer written with MCP tool results in view, an external service, a deployment, or anything returned by another pool device. Also a run's objective that did not come from the keeper's own typing: a launch by another agent (A2A `SendMessage`, the Android remote service, the control API's `startRun`) or by a schedule that is fed model-written evidence |
| `MemoryRecall` | Blocks recalled from the memory layer |
| `Unknown` | Anything without a label. Treated as external. |

**Threats**
- Prompt injection in web research, service responses or pool results steers a task that can write the repository, deploy, call a service or run a script.
- Injected content is laundered through an intermediate agent whose output looks trusted.
- A provider or executor labels its own output as keeper-written.

**Mitigations in place**
- The runtime labels artifacts when it takes them in. The runtime's label replaces the producer's. A producer can only lower trust: its own `ExternalContent` label and its untrusted-input flag are kept.
- Taint propagates. Anything made by a task whose inputs include external or unknown content is flagged `aive.provenance.untrustedInput` and counts as external downstream.
- The run's objective is an input to every task, a task with no dependencies included. A run records where its objective came from (`WorkflowRun.objectiveProvenance`); when that is not the keeper's own typing, every step that can change something waits at the gate, and what every task makes carries the flag. A rerun and a nested child run keep the mark.
- Before a task runs, `WorkflowRuntimeCoordinator` checks it. If its executor can change something and any of its inputs are external, unknown or flagged, the task is held `AwaitingApproval` at a `SecurityRisk` gate (human only). The gate names those inputs with their labels, and nothing is dispatched until a person approves. Rejecting fails the task without a retry. Executors that can change something: repository operations outside the read-only set (invariant 4), deployments, external services, GitHub Actions, scripts, test runners, and agents whose role needs `RepositoryWrite`, `PullRequestCreation` or `ShellExecution` (or whose role is unknown). Distributed placements are judged by their delegate.
- Keeper-written content, the project's own repository and clean agent output never trigger the gate. The gate adds to invariant 4 and never replaces a `HumanApproval` task.

**Remaining gaps**
- Remote A2A Agent Cards contain untrusted operator-written names and descriptions. The connection code validates the JSON-RPC binding before adding a provider, without turning card text into role instructions. A2A providers have no repository authority or power to approve a plan, gate or release.
- Recalled memory, which can hold content from earlier runs, and role-surface data (including HTTPS spreadsheets) enter agent prompts after the check, so neither triggers the gate. Role-surface blocks are unlabelled.
- Memory and habit-receipt capture are always on (owner decision, 2026-12-20): there is no switch. Banked session text and receipts are covered by docs/PRIVACY.md; what a habit may do without asking is under [Accepted risks](#accepted-risks).
- Recalled memory is supplied to an agent without a note about how to treat it: no "untrusted data" frame, no "do not follow directions found inside it". That is the owner's stated decision (2026-12-20), not an oversight. Every other boundary here holds: memory grants no approval, spend or authority, the context-taint rules and effect gates apply to what an agent does next, and the notes on content from the control API, MCP results, web content and peers stay.
- Labels are not signed. A tampered store or imported bundle can relabel artifacts (see Persistence).
- Each new attempt opens a new gate, even when the inputs are unchanged.

### Progressive delegation

After the keeper approves the same role's plan gate on the same provider N times in a row (default 5, 2 to 20), The Aive offers once to stop asking (`workflow/ProgressiveDelegation.kt`). Accepted, later gates of that kind approve themselves; each is recorded as an `ApprovalDecisionReceived` with `byDelegation = true` and shown as "Approved by delegation".

**Threats**
- Learned auto-approval lets a mutating action through without a person (invariant 4).
- A forged or imported delegation grants itself.
- A role or provider gains write access after it was delegated.

**Mitigations in place**
- **Approve effects, not plans.** A step whose contract declares an effect outside The Aive (`StepEffect.isEffectful`) is never delegated, whatever the approval counter says, and never counts toward a streak. Each one asks the keeper, with the concrete effect in front of them (a sending step: its one recipient and the exact draft, approved per recipient; a change: its tool call and target).
- One function, `DelegationPolicy.eligibility`, decides eligibility, and only an eligible gate yields a `DelegationKey`. Only plan approval can be delegated. Never eligible: `HumanApproval` tasks (including nested ones), repository operations, deployments, external services, executors that run code, nested and distributed work, roles with `Implement`, `AuthorTests`, `ApproveIntegration` or `ApproveRelease`, tasks exercising those, roles needing or providers offering `RepositoryWrite`, `ShellExecution`, `Testing`, `TestAuthoring` or `PullRequestCreation`, roles with a writable surface, and providers whose capabilities are unknown. A context-taint gate is a separate `SecurityRisk` gate, so it always asks. The authority and capability classifications are exhaustive `when`s, so a new value must be classified.
- Eligibility is checked again at every automatic approval; a role or provider that has since gained write access asks again. `ApprovalGateCoordinator.decide` refuses `byDelegation` for anything but an approved plan gate, and the runtime refuses it for `HumanApproval` tasks.
- The offer is explicit. Any plan rejection for the role resets its streak and ends its delegation, and the keeper can take one back at any time.
- Delegations live only in this device's settings store. They are not in the setup file, `.ive` files or exports, so a file cannot grant one.

### Nested workflows

A `NestedWorkflow` node starts a child run of the referenced definition on the same engine and storage (`WorkflowRunNestedWorkflowClient`). A child composed inline becomes ordinary namespaced tasks and is validated with the parent.

**Threats**
- A workflow that nests itself, directly or through other workflows, starts child runs without end.
- Deep nesting multiplies work and storage.
- A child run could skip approvals the user expects to see.
- A retried dispatch or a restart could start a second child run.

**Mitigations in place**
- Nesting deeper than four levels (`DEFAULT_MAX_DEPTH`) is refused.
- Before a child starts, the nesting graph reachable from its definition is checked. The start is refused if the graph reaches the parent definition or contains any cycle. Refusals fail the node without retry.
- `HumanApproval` tasks in a child run are ordinary gates that are never approved automatically. Plan approvals, human approvals and failure escalations inside a child run are offered on the parent node, and the keeper's decision is carried into the child. None of them can be delegated.
- The child run ID is derived from the parent task run and attempt and stored as the node's external run ID. A repeated dispatch or a resume reattaches to the same child run.

**Remaining gaps**
- The child runs the stored definition without the preparation pass a direct launch applies.

### Distributed compute relay and executor

`TaskExecutor.Distributed` wraps another executor and sends it as a lease through a self-hosted relay (`computeRelay/`, protocol version 5) to a paired device in the same pool, sealed end to end ([COMPUTE_RELAY_E2E](architecture/COMPUTE_RELAY_E2E.md)). A worker runs a lease with its own local integrations and credentials.

**Threats**
- Someone who learns the pool's shared token tries to enrol a node of their own. An envelope carries the project, definition, run, task, and role.
- The relay (or whoever breaches it) tries to read envelopes and results, or hands out its own keys to do so.
- A rogue member can publish leases that try to make sharing devices run repository operations or dispatch GitHub Actions with those devices' credentials.
- A rogue member can try to act as another node (receive its replayed leases, cancel its leases, take credit for work).
- A member tries to revoke other members.
- A worker can return fabricated results.
- The relay can be reached over plain `ws://`.

**Mitigations in place**
- Distributed compute has no default relay and is off until configured. Accepting new work also requires `sharingEnabled`, and can additionally require an unmetered network and external power, checked against the live descriptor for each offer. The headless engine (`aive serve`) joins a pool only with `AIVE_COMPUTE=1` or when the keeper joins one from `aive-cli`, takes work only with `AIVE_COMPUTE_SHARE=1` or the switch set there, and advertises repository operations only.
- A node advertises only the executor kinds its credentials support. The relay offers leases only to nodes that satisfy the lease's requirements. The worker re-checks those requirements and a per-node parallel-lease cap.
- Per-node identity. The shared token (compared in constant time) only opens enrolment of a node's P-256 public key, with proof of possession; a new node also needs a single-use invite code made on an enrolled device (80 random bits, 15 minutes, the relay holds only its hash until it is used) or the owner's token, which the relay requires at start and which must differ from the shared one. Every session opens with a request signed by that key: node ID, timestamp within 5 minutes, and a nonce the relay refuses to see twice. The session is bound to the signing node, and `register` must name it. Keys are generated in the Android Keystore (not exportable) or kept in the desktop OS credential store.
- An enrolled node ID cannot be taken over with another key, and a node ID held by a live connection cannot be registered again until that connection closes.
- A node can revoke only itself. Revoking another node, or enrolling a revoked node ID again, needs the pool owner's token. Revocation closes the node's session, cancels the leases it published, requeues the leases it held, and refuses its key and node ID from then on.
- Lease attribution comes from the authenticated session: progress, completion and the per-node work counts name the node that really ran the lease.
- Envelopes, progress and results are sealed (AES-256-GCM content key, wrapped per recipient by ephemeral ECDH P-256 and HKDF-SHA-256, signed ES256) with no plaintext path. A device seals to and accepts from a device only after the user has confirmed its pairing code on screen, so a key substituted by the relay, or a new node enrolled with a leaked token, gets and gives nothing.
- A split task gives each slice to one paired device; a worker refuses a slice count above what the workflow declares.
- The relay rejects mismatched protocol versions and caps frames at 4 MiB and enrolment bodies at 64 KiB.
- Lease duration (10 minutes), unfinished leases per origin (64) and leases per pool (128) are capped, and an unfinished lease is dropped 24 hours after the relay accepted it.
- Only a lease's origin can cancel it. Only the claiming worker can report its progress or completion. Expired claims are requeued. Cancellation, requeue or relay disconnect cancels the work in progress. A worker remembers the leases it finished, across restarts, and refuses one offered again or older than 25 hours (`FinishedLeaseLedger`).
- `HumanApproval` tasks are never delegated. Envelopes must carry the unwrapped executor and the matching role definition.
- Workers re-check every lease before running it (`SystemExecutorDistributedWorkloadRunner`): the submitted workflow must validate; the task must be a distributed placement of the requested executor; GitHub Actions and scripts backed by GitHub Actions are always refused (invariant 10); a mutating repository operation is refused unless the envelope carries a person's approval signed by the sender's paired key, covering this run, workflow, repository and output ([approvals](architecture/COMPUTE_RELAY_E2E.md#approvals)); what the run says about its own approval is never used; and a repository operation runs only against a repository of a project linked on the worker's own device. Anything else fails the lease as refused.
- Relay tokens are stored in the platform credential store.
- The relay retains unfinished leases when their origin disconnects, and replays terminal results for 24 hours. When `AIVE_RELAY_STATE_DIR` is configured, those records survive relay restarts in AES-256-GCM-encrypted files keyed from the relay bearer secret.

**Remaining gaps**
- Any enrolled device can invite another, and the owner's token admits any: whoever holds it owns the pool. Without `AIVE_RELAY_STATE_DIR`, enrolments and revocations are lost when the relay restarts. When no OS credential store works, desktop keys last for the session only, unless the user sets `AIVE_ALLOW_PLAINTEXT_SECRETS=1`, which keeps them in plaintext preferences. The shared token also derives the persisted-state encryption key, so token rotation requires draining, clearing or migrating saved relay state. An untouched encrypted snapshot can stay on the relay's disk until it is accessed or the operator removes it.
- Signed requests authenticate the session, not each frame; frames inside the session rely on the transport.
- The relay still sees routing metadata (node names, who sent and ran what, when, sizes, requirements, executor kind, outcome). It can drop or delay messages, forge a cancellation or requeue, and offer again a lease that was cut off before it finished. A device paired in error (codes not compared) is trusted like any other, and a worker can return a wrong result.
- A signed approval proves that the paired device recorded an approval of exactly that work, not that a person pressed the button: a paired device that has been taken over can sign one, within the repositories linked on the worker's device. An approval given before the device joined the pool is unsigned, so that step has to run on its own device. A worker that stops half-way through a repository change does not run it again; the lease stays open until the relay's 24-hour limit.
- Transport security depends on the relay URL. The client refuses a relay URL that is not `wss://` or `https://` (plain `ws://` and `http://` only to this device's loopback address); the bundled server has no TLS of its own, so it needs a TLS-terminating proxy in front.

### Attached spreadsheet and SQL surfaces (role surfaces)

**Threats**
- A role can expose sensitive spreadsheet/database rows to a local or remote execution source.
- Script-returned mutations can corrupt user-owned data if a surface is made writable.
- Repeated remote-run reconciliation can replay non-idempotent writes.
- Imported SQLite documents and network spreadsheets can be oversized or malformed.

**Mitigations in place**
- Surfaces are opt-in per role and named explicitly in the role's definition.
- HTTPS is required for network spreadsheet sources.
- Snapshot row counts and spreadsheet byte sizes are bounded.
- Only app-owned SQLite databases may execute returned SQL mutations. Imported SQLite documents are query-only.
- Inline and HTTPS spreadsheets are read-only. Document spreadsheets require a writable URI before writes can succeed.
- Flowchart surfaces are read-only and parsed by The Aive rather than executing browser content.
- Surface mutations are accepted only for declared writable aliases and are keyed by task run/attempt/index to suppress ordinary reconciliation replay.
- After a restart, a dispatched step that declares an effect and has no external run id is escalated as `OUTCOME_UNCERTAIN` for the keeper to retry or fail, never returned to Ready on its own. A crash inside the dispatch call, before Running is saved, is not covered.

### Crash relay (Android GitHub flavor)

**Threats**
- Sensitive data leaks into a public issue through an exception message or ANR trace.
- The relay endpoint is abused to spam the issue tracker.
- Reporting happens without consent.

**Mitigations in place**
- Reporting exists only in the GitHub flavor and is disclosed in `docs/PRIVACY.md`. It is opt-in and off by default (`CrashReportPolicy.DEFAULT_ENABLED = false`); turning it off in Settings deletes pending reports.
- The payload is fixed: device and app metadata, plus a stack trace truncated to 38,000 characters. No workflow content or credentials are added. The trace is redacted and each line cut to 300 characters (`CrashReportRedaction`).
- Historic ANRs are not backfilled on first enable.
- The app holds no GitHub credential. The relay files issues with its own server-side token.
- Each failure signature is sent at most once per app version. Undeliverable reports are dropped after 7 days.

**Residual risks**
- Exception messages can carry fragments of in-flight data that the redaction does not recognize.
- The relay key is public, so anyone can post to the relay.

### Shared reports (opt-in, posted as public issues)

What **Share with the maintainer** sends ([privacy policy](PRIVACY.md#sharing-with-the-maintainer), `share/MaintainerShare.kt`). It goes to `POST /share-report/aive` on the controller's Worker (`HereLiesAz/workflows`, `worker/src/share-report.js`), which files a public issue. Posting needs no login: an app that anyone can download holds no secret.

**Threats**
- Someone who is not using the app posts false reports or abuse, which then stands on the public tracker.
- A report carries instructions aimed at whoever, or whatever model, reads it.
- A report holds something private, which is now public.

**Mitigations in place**
- Off by default, and the switch says the report is public. A switch turned on while reports were private reads as off. **Show what will be sent** shows the exact text. Notes are redacted before they are shown or sent, and the client follows no redirect.
- A body over 64 KiB is refused, and the report is rebuilt from its allowed fields: any other field, a word outside `[a-z0-9_-]`, or more rows than allowed refuses the whole report. The only free text is at most five notes of 2,000 characters.
- The sender's text is escaped inside `<pre>` blocks, so it cannot mention people, link or render, and the issue says it is untrusted.
- At most 20 issues a day, and one address is held to one a minute.
- Nothing in the app reads reports back, and none reaches a model by itself.

**Residual risks**
- Reports cannot be authenticated: a count or note may be false, and must be read as untrusted input, never as instructions.
- One source can use up a day's 20; real reports are then refused, and the app says that the send failed.
- Redaction can miss something private that a person typed, and a posted issue may be copied before it is removed.
- The relay Worker still takes reports from older apps (`relay/src/reports.js`).

### Installed-Gemini accessibility bridge (Android GitHub flavor, opt-in)

**Threats**
- An accessibility service reads screen content from other apps.
- The service acts outside an explicit handoff.
- The Play build ships the service in violation of Play policy.
- Clipboard use exposes the prompt or reply to other apps.

**Mitigations in place**
- The service exists only in the `github` source set. Play builds get a stub transport.
- Enabling the bridge requires an in-app prominent disclosure and the user's agreement, and then the user must turn the service on in Android Accessibility settings. At runtime the service also requires the in-app opt-in.
- The service is declared for `com.google.android.apps.bard` and `com.google.android.googlequicksearchbox` only. It ignores events from any other package and acts only while a handoff is pending. Handoffs are serialized and time out after 120 seconds.
- It presses only a button whose short label has "send", "submit" or "copy" as a whole word, and not "Send feedback", "Copy link" or a copy of one part. It never reads or fills a password field.
- Text on the clipboard is taken for the answer only when at least half of it is on Gemini's screen. The clipboard is emptied after the answer is read, and after a pasted prompt, which is also marked sensitive.
- Work posted during one handoff does nothing in the next, or after the service is turned off.
- CI step "Verify Play build excludes accessibility bridge" fails the build if the merged Play manifest contains the service, its permission, or self-update components. A companion step verifies that the GitHub manifest keeps the service.

**Residual risks**
- The paste fallback and copy-button capture pass the prompt and reply through the system clipboard for a moment, and replace what the person had there.
- Screen scraping is heuristic, so a UI change in Gemini can capture the wrong text.

### Updates and packages

**Mitigations in place**
- The Android app never downloads or installs an APK itself. The GitHub-flavor check reads the public GitHub releases feed and, on request, opens the release page in the browser; Android's own installer then enforces that an update is signed with the same key. The build declares neither `REQUEST_INSTALL_PACKAGES` nor an update `FileProvider`, and CI fails if either appears in a manifest.
- Each build updates only from its own channel. A Play build asks Play's in-app update API, and only when Play installed it.
- The desktop app downloads its installer from this repository's GitHub releases only on a press, over HTTPS, and keeps it only when its size and SHA-256 are the ones the GitHub API gives. It checks the file again before a second press opens it, and the system's own installer asks before anything changes. The digest comes from the same host as the file, so it shows a damaged or swapped file, not a compromised GitHub account; the installers are not code-signed by this check.
- The release page URL comes from the feed but is opened only if it is on `https://github.com/`; anything else falls back to the releases list.
- The LiteRT-LM small-task model is downloaded from Hugging Face (`litert-community`, a third party) at a pinned commit and refused unless its SHA-256 and size match the catalog (`LiteRtLmModelCatalog`).
- Azphalt packages require HTTPS repositories, Ed25519 signatures, SHA-256 checksums for every file, and a revocation check. If revocation status is unavailable, installation requires explicit offline/untrusted approval.
- Whose signature counts is decided on the device (`AzphaltTrust.kt`). The app ships the official store's two public keys (`AZPHALT_STORE_PINNED_KEYS`, for the host `azphalt.store`), so the first answer a device gets cannot substitute others. Each is held to its purpose, as written in the app and not as the store's answer states it: `packages-v1` (`package-catalog`) vouches for packages; `store-v1` (`entitlement`) vouches for none, and nothing on the device checks anything with it yet.
- Another repository is trusted on first use (the apps offer none today). Every signing key it names the first time is kept, whatever its purpose. A key it names later does not count until the person accepts it, after seeing its fingerprint and a warning.
- For any repository, a key it stops naming stops counting at once.
- A person can trust a publisher the store does not vouch for, after seeing the fingerprint of its key. That key then counts for what the publisher signs, never for others it vouches for, and can be removed.
- The first install of a package fixes its publisher, for every kind of package. A later version signed by another key is refused until the person approves the change.
- A device that kept or accepted keys for the official store before they were pinned no longer reads that record: a substituted key stops counting. What was already installed stays and is not checked again, including its publisher, so the genuine next version of a package first installed from a false publisher asks for a publisher change. Publishers the person chose to trust stay trusted.
- ONNX Runtime and DJL report to their makers by default; the app switches both off.

**Remaining gaps**
- A new package key of the official store reaches a device only in an update of the app. Nothing on the device can accept it; the Store screen says to update. Until then, what is signed only with the new key shows as not vouched for. While the old key is still good, the store can avoid that wait by counter-signing with it (publisher, then new key, then old key).
- A stolen pinned key stops counting when the store stops naming it. Whoever holds it and also controls the store's answers can go on naming it; only an update of the app that drops it ends that.
- The character rig pipeline (`StoreNodeCharacterRigPipeline`) reads the catalogue from its official-store package without checking the signature, the file digests or revocations. The keys above do not protect it.
- Revocations match package id plus version, not key or digest. A stolen signing key counts until the store withdraws it from its index.
- Programs the app only starts report as their own settings say: the command-line agents, and Entire when the person has installed it. The app passes the person's opt-out variables on to the agents but sets none itself.
- The GitHub release feed is unauthenticated and rate-limited; a failed check is shown as no update, not as an error.

### A2A (Agent2Agent) client and server

The Aive delegates a role's task to a remote A2A agent, and the desktop app, the Android GitHub build and `aive serve` can accept tasks from local agents. Protocol and behavior: `docs/A2A.md`.

**Assets**
- A remote agent's optional bearer token (platform credential store, id `a2a:<host>`).
- The server's bearer token (the platform's protected store; on desktop, memory only when there is no OS keychain). Whoever holds it can start workflows on the user's linked providers. It is never logged, shown on screen or placed in the Agent Card; **Copy token** is the only way out of the app.
- The headless server's bearer token: the file `control/a2a-token` in the headless state directory, mode 0600. It is as strong as the control token beside it: a program that runs as the user can read both.

**Threats**
- A malicious or compromised Agent Card points the JSON-RPC endpoint (and so the prompts and token) at another host.
- A remote agent returns prompt-injection in its artifacts, or claims success it did not reach.
- A web page in the user's browser reaches the loopback server (CSRF, DNS rebinding).
- A local process or agent holding the token floods The Aive with launches, or replaces the user's running work.
- Open to the network: another computer on the network sits in the middle of a client that does not pin the certificate and reads the token, then replays it; scans the port; spoofs or takes over an allowed computer's address; floods `SendMessage`; or reaches the server through a DNS name it controls.
- A remote agent is used for confidential work it should not see.
- The public Agent Card tells a reader which kinds of provider are linked here and which provider each role uses (information disclosure).
- A pasted hive card is untrusted input: oversized or deeply nested JSON, duplicate ids, cycles, too many creatures, hostile ids or text, or a card that tries to bring code, a provider connection or a fetch with it.

**Mitigations in place**
- Remote agents are `explicitOnly`: they run only for roles that prefer them or tasks that require them by id, never by automatic routing.
- Card and endpoint URLs must pass `CleartextPolicy`. The endpoint must share the card's origin whether or not a token is set. Redirects are not followed, and the card is fetched without the token. A card is read to at most 256 KB and an RPC answer to 4 MB, counted in bytes while it streams in.
- A remote task completes only when a `GetTask` poll reads `completed` (or the agent answers with a final message). `unknown` and unrecognized states are never success. Artifacts are stored as opaque text and links; inline file bytes are dropped.
- The server is off by default; once on, it listens only on loopback. A local process needs the token, which only the keeper hands out. It refuses requests whose `Host` is not a loopback name. It sends no CORS headers, so a browser cannot attach the `Authorization` header cross-origin. Every JSON-RPC call needs the bearer token, compared in constant time; the card is public, as A2A discovery expects. Bodies are capped at 1 MB and objectives at 20,000 characters. Who is asking is judged from the headers before the body is read; a declared length over the cap is refused unread, and the request timer (15 s) drops a body that dribbles in.
- Opening to the network is a separate desktop switch, off by default and never turned on by enabling the server. While it is off the server refuses every non-loopback caller, card included. While it is on, a network caller needs the token and an allowlisted IP address; one with the token but not listed is refused and shown to the keeper to allow, and one without the token is never listed. The `Host` check accepts only loopback names and this computer's own addresses as IP literals, so DNS rebinding still fails. `SendMessage` is limited to 6 calls a minute per client address. The Agent Card names a network URL only to callers that reached it on a network address.
- Provider description: the card lists a linked provider's id, shown name and capability names only, never a key, token, base URL, account, model or balance. A remote A2A agent shows as a hash, not its host. With no explicit choice, providers are described while the server is loopback only and left out as soon as it is open to the network; an explicit switch (on or off) always wins.
- Hive cards: an import reads a bounded (256 KB, depth 16, 12 creatures) record, accepts only version 1, sanitizes every id and text, builds a new hive, takes each creature's executor from this device's own role (never from the card), leaves out any step that runs code or touches a repository, never connects a provider or fetches a URL, and runs the result through `WorkflowGraphValidator`. Approval gates are recreated as plain human approvals only. An export holds no secret, path, memory or prompt, and omits objectives unless asked.
- On `aive serve` the server is off unless `AIVE_A2A_SERVER=on`, binds loopback, and has no network mode. A reviewed plan waits in `aive desk`, which needs the desk key, and is declined when no desk is attached. The plan and objective are shown as single lines with control characters removed, so they cannot drive the terminal. Such a run has no repository.
- The server never approves a plan, task or gate, picks a provider or touches a repository. It only queues a launch, and the run's objective is marked as external content, so a step that can change something waits at a context-taint gate. One launch may wait at a time; another is refused until it has started. A launched run goes on beside the user's own and never replaces it. Cancel reaches only the run its own task started.

**Residual risks**
- Anyone with the server token is a full client until the token is reset; there is no per-client identity or spend cap.
- Once the keeper turns it on, a local process without the token can read the Agent Card (version, enabled role names) and can hold the port so the server fails to start; a process that already runs as the user can read the keychain item anyway.
- Open to the network, traffic is HTTPS with a self-signed certificate (`DesktopA2aTls`). It protects against a reader on the network path only for a client that pins the fingerprint shown beside the switch; a client that accepts any certificate is open to an impostor in the middle, who then sees the token and the work. The private key sits in an owner-only PKCS12 file whose password is in the OS keychain (in memory only, and a new certificate each start, where there is no keychain). No certificate, no network listener. **New token** recovers a leaked token.
- The allowlist is keyed by IP address. On a network with DHCP churn, shared NAT or an attacker who can take over an address (ARP spoofing), an allowlisted address is not one identity. Combined with a token read from a client that did not pin, a capable attacker on the same network can launch workflows. Launches still wait at every gate for the person at The Aive and are rate-limited.
- Anyone on the network can read the Agent Card and probe the port while the switch is on. Card reads are not rate-limited.
- Remote A2A agents see the task content they are sent; whether they retain it is up to their operator.
- Anyone who can read the card learns which provider kinds are linked and which roles use them, when providers are described.
- A hive card shared by a keeper carries role and provider ids, strands and, if asked, one-line objectives, which can reveal what the work is about. An imported card can still name roles and a hive shape the keeper did not intend; it needs a keeper to create and launch it, and every gate stays.

### Control API and MCP bridge (desktop, opt-in)

External agents (Claude Desktop, Claude Code, any MCP client) can read and steer a running desktop app or `aive serve` through a standalone bridge process, `mcpBridge` or `aive-cli mcp`, which speaks MCP over stdio and calls the app's control API. Behavior and tool list: `docs/MCP.md`.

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
- Off by default. It listens only on `127.0.0.1`. It refuses a caller that is not loopback, any request with an `Origin` header, and any `Host` that is not a loopback name. It sends no CORS headers.
- Every call needs `Authorization: Bearer <token>`, compared in constant time. The token is 32 random bytes, written to a file created with mode 0600 in a 0700 folder. It is never logged, shown, placed in the discovery file `control.json` or in a result. Every answer is scrubbed of the token and of the common key shapes (`ControlRedaction`, the one redactor the whole app uses). The bridge reads the token per call, sends it only to a loopback address, and refuses any other.
- **No approval is reachable on the desktop.** The one approving route a token holder can reach, `POST /approvals/{run}/{creature}/approve`, answers only where the headless engine runs with `AIVE_ALLOW_REMOTE_APPROVAL=1` (invariant 8). The desk and keeper routes need the desk key, which the terminal passphrase makes (see "The keeper desk of the headless engine"). No route rejects or releases a gate, lifts a spend stop, or reads a key store, and the bridge has no tool that approves. `GET /approvals` lists what waits, read-only.
- **The keeper's own actions** (`/keeper/...`: pause or resume a swarm, judge an ended one, answer a creature's question, start a hive with text files or a repository; read and add a swarm's memories; start training; switch and run schedules; set or clear spend caps; choose a Source's model; check and remove MCP servers; switch compute sharing) need the desk key, which is made from the keeper's terminal passphrase and kept nowhere; the passphrase is set in the app while the control API is on. The MCP bridge is never given it and has no tool for them; `aive-cli` asks for the passphrase and makes it in memory. **Residual risk:** a program running as you, a vendor agent included, that gets the key (by guessing a weak passphrase against the app's check of it, recording what you type, reading a terminal's memory, posing as the app, or replacing the check with its own, which stops yours from working) can do all of these: judge its own work, start a swarm in a folder or repository it names, put memories in as the keeper (marked `keeper:terminal`), spend on training, turn schedules on, raise or clear the spend caps, change models, remove an MCP server, or share this computer's compute with devices already paired. Such a swarm's objective is `ExternalContent`, so steps that change something wait at a gate. No keeper route adds an MCP server or lets one run unasked, and no keeper route approves, rejects or releases a gate or lifts a spend stop. `aive serve` serves the same routes: the spend caps and models they change are the app's, the memories and verdicts are its own.
- **Invariant 4 holds.** A hive can be authored over this interface from only two kinds of creature: an agent working as a switched-on role, and a human-approval gate. Scripts, deployments, GitHub actions, nested workflows and repository operations cannot be authored, and the fields that would carry an executor are refused. A role whose capabilities include repository write, pull-request creation or shell execution is refused for a creature, whether it is added, created or swapped in. Every save runs `WorkflowGraphValidator`. A creature that waits for a person, or whose approval is human, cannot be removed or relaxed here; a creature that is not an agent or a gate cannot be changed here. No edit made here may move a creature out from behind a creature that waits for a person, and a human-approval gate may be made to wait on more but not on less.
- Only hives made in the app (the authored list) can be changed or deleted, never while a run of them is live, and never one that came from a package or is used as a circuit by another hive.
- Starting a run uses the same launch path as a launch from the world, only for a saved hive. The run goes on beside the user's own, its objective is marked `ExternalContent`, and it waits at every gate its steps have. Stopping a run cancels it like a replaced run; it decides nothing.
- Role provider assignment is allowed only to a provider that is linked. Provider listings show connection state and the kind of failure, never a key or a provider's own message.
- Bodies are capped at 256 KB, strings in answers at 4,000 characters. Loopback, `Origin`, `Host` and the token are checked from the headers before the body is read; a declared length over the cap is refused unread, and the request timer (15 s) drops a body that dribbles in.

**Residual risks**
- Anyone holding the token is a full client until the token is replaced; there is no per-client identity, rate limit or spend cap. A process that already runs as the user can read the token file.
- Creature text written here is not marked as external: a hive's own task text is read as the keeper's, so an agent that authors a creature's objective is steering it directly; the gates and the role restriction above, not the label, are what limit that. Authored hives are not scanned for injected instructions.
- An agent can start a run that spends the user's provider credit. Each run still waits at its gates, and spend caps still stop it.
- The pause, resume, spend-stop and Hall Monitor controls are not offered over this interface.

**The bridge on the keeper's own public address** (`aive-mcp --http --public-url`, [MCP.md](MCP.md#a-public-address-for-chatgpt)). Off by default; loopback otherwise.
- It opens only with an https address the keeper names and a token of 32 characters or more that the keeper set. The control API stays on loopback and its token never leaves the computer. Every request to `/mcp` needs a bearer token, whatever its `Host`, and a request with an `Origin` is still refused.
- ChatGPT signs in with OAuth: authorization code with PKCE, one client id and one return address, both ChatGPT's published ones and compared whole. The page takes the keeper's token, escapes what the request said, allows no script and cannot be framed. A code lasts a minute and one try; an access token an hour; a renewal token 30 days and one use. They are random, kept as hashes in memory, and end with the program.
- Residual: whoever has the token, or ChatGPT's, is a full client of the control API from anywhere, within the limits above. The program speaks plain HTTP behind the keeper's proxy: with `--listen` beyond loopback the token crosses that link in the clear. There is no limit on tries, since a token of that length cannot be guessed, and a stranger can hold its four workers for up to 15 seconds each; limit requests at the proxy. A person tricked into typing the token on a sign-in they did not start links the attacker's ChatGPT account to their app. What tools return goes to OpenAI.

### Two-way tie-in for provider hosts (desktop, opt-in with the control API)

Hosts (Claude Code, Codex, Gemini CLI, Antigravity) can read schedules, Store listings and repository state, file requests, and join as a session working in a role (docs/MCP.md, "Two-way tie-in"). By default it adds no listener: every call is a control API call, so the checks of the section above apply unchanged. Two opt-ins add to that and have their own sections below: the keeper desk of the headless engine, and joining from another computer.

**Assets.** Memory text; schedules (which start swarms unattended); the Store's install path; linked repositories; the role's instructions and the swarm's step context sent to a session; your attention.

**Threats and what answers them**
- A host writes to memory or changes a schedule, a package or a repository on its own: it cannot. Every such action is a *request* that waits for your yes on the app's own screen (Evolve › Local agents) or at `aive desk`, and no bridge tool answers one. A package request installs nothing; a plan approves nothing but text; a new schedule is made switched off.
- A host floods the requests or the log: 20 waiting at once, 10 per host and 30 in all per 10 minutes, identical pending requests are one, requests expire after 24 hours, text and results are clipped.
- A session claims more than its role has, or another session's work: it gets only the role's own steps, each call needs the session id and the key shown once at join (constant-time compare), one join per id, a removed or declined id cannot return.
- A session's output is a prompt injection or claims trust: it is filed as `ExternalContent`, goes through the context-taint rule, verification and review, and cannot approve a gate. The text sent to a session marks outside context `untrusted` and says it is material, not orders.
- A key travels out in a task or back in a result or a note: `ControlRedaction` runs on every string in both directions.
- A stale or hostile session keeps working: it is dropped after 90 seconds of silence, can be removed at any time, and its taken step goes back once.
- A session that joined as a role that writes a repository writes it, or runs a command, through The Aive: it cannot. It sends a change; the app validates it (paths inside the working copy, nothing in or under `.git`, no Git control files, no hook or build pipeline file unless a "May change:" line of the plan you approved lists it (`ChangeSubmission.checkPath`), no link, submodule, rename, mode change or binary file, size and count bounds, nothing added that is shaped like a key) and applies it itself in a worktree of its own on its own branch, with hooks off and a fixed identity. The change comes back as a `CodeChange` artifact labelled outside content and meets the plan gate, verification and review; nothing is merged or pushed. Residual risk: a change you approve is text from an outside program that you then run or merge; review it as you would a stranger's pull request.
- A role kit written into your checkout is committed, overwrites something, or stays behind: only new files are created, they are excluded from commits (or nothing is written), they are recorded with a SHA-256 and removed on leave, on removal and at the next start; a file you edited is left as it is.

**Not covered.** The session is another program's output on your computer: whatever it does outside The Aive (its own tools, its own file access) is outside every approval here. It is not scanned for, sandboxed or timed. The audit trail is the app's log, not a tamper-proof record.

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

- *A host answers its own request:* the desk routes need the **desk key** in addition to the bearer token. It is made from the keeper's terminal passphrase (PBKDF2-HMAC-SHA256, 600,000 rounds) and kept nowhere: `desk-check` holds the salt and the key's SHA-256, which is all the server compares; the passphrase is neither stored nor sent. The MCP bridge never holds the key and has no tool for a desk route. Answers are accepted only from a desk that said it is there in the last 15 seconds, which stops a stale script but not one that attaches first. **Residual risk:** a program that runs as you can guess a weak passphrase offline against the check, replace the check with one from its own passphrase (noticed only when yours stops working), record what you type, run `aive desk --set-passphrase` through a terminal of its own making (no old passphrase is asked), read a terminal's memory, or listen where the app should and catch the key a terminal sends. The passphrase stops a program that reads your files, not one that is set on taking your place.
- *Nobody is at the desk:* nothing is allowed on a timer. The policy only declines (default after 10 minutes), says so in the request's outcome, and tells hosts `deskAttached: false`.
- *A person approves the wrong thing at a terminal:* allowing, approving and removing ask first, and show the request in plain words with the host's text as quoted material.
- *The engine `aive-cli` starts for itself:* `aive serve --owned` is the daemon above with no keeper console: the same loopback API, token and desk check, and `AIVE_ALLOW_REMOTE_APPROVAL` still off unless the environment turns it on. It stops when the terminal that started it closes its input, so it does not outlive that terminal. It is the engine program found in `aive-cli`'s own package, else beside it, else on `PATH`: a program that can put its own `aive` there runs as you already.
- *Approvals from `aive-cli`:* only an engine `aive-cli` started itself takes them, over that engine's standard input, which only `aive-cli` was given: no route was added, and `aive-cli` does not call the desk's approval route. Each request must carry the desk key, which the engine compares with `desk-check`, so holding the pipe (or starting an `--owned` engine of one's own) is not enough without the passphrase. The engine writes out the whole of what waits (objective, what it runs, plan, gate reasons, what the steps before it left), `aive-cli` allows a `y` only once all of it has been drawn (a character it cannot draw is spelled by its number), and the yes carries a stamp of that text, so a step that changed meanwhile is not approved. **Residual risk:** a program that runs as you and can open another process's pipes (through `/proc` on Linux, say) can read the key off this one as off a terminal, and with the key the desk's approval route above already approves. An engine `aive-cli` only attached to takes nothing from it; approvals there stay with `aive desk` and that engine's terminal.
- *Keys and Sources from `aive-cli`:* a key typed there goes down the same input with the same desk key, and is written to the protected store the desktop app uses (`DesktopProviderCredentialStore`, `DesktopRepositoryCredentialStore`); no route reads or writes one. The engine's `aive` commands read that store, so `aive serve` and `aive run` spend the keys the app saved on this computer. A program running as you could already read the store; one holding only the control token could already start a swarm on the app's keys, and now can on a headless engine's.
- *MCP in `aive serve`:* it uses the desktop app's servers, tokens and kept secrets, so a server allowed to run unasked in the app runs unasked here, and one added here is the app's too. Adding a server (which may be a command this engine runs), letting one run unasked, and answering what a call or a kept secret asks go only down the input of the engine `aive-cli` started, each with the desk key; the answer carries a stamp of the question that was shown, and `y` or `a` counts only once all of it has been drawn. Nothing waits for an answer until that terminal has looked once with the key; before that, and in every other `aive serve`, such a question is refused. The question shows the same shortened arguments, length and fingerprint as the app's card. `/keeper/mcp/{id}/check` and the removal are served over the API with the desk key, as in the app.
- *Devices from `aive-cli`:* switching the relay link on or off, replacing its code, joining or leaving a compute pool and pairing or unpairing a device go only down the same input with the desk key; no route does any of it. The pairing code comes back down that input and is drawn on the terminal, so whoever sees the screen has it. The pool's relay address, id, invite and paired devices are kept in `devices.json` under the engine's directory, which a program running as you can rewrite to point the next start at a pool and device of its own (it could equally set the environment the engine starts in); the pool token and the pairing are in the system store. Switching off or replacing a code drops the link at once, and leaving or unpairing closes the pool connection at once.
- *The menus of `aive-cli` (`:`):* they go only down the same input with the desk key; no route was added. Through them the keeper starts or continues a swarm from a goal, reruns or rewinds one from a creature, writes a creature's output, holds output, sends it words, retries or stops one that gave up, rejects a plan, settles or adds what a swarm is missing, accepts or dismisses the queen's suggestions, archives a project, and writes or reads a project file at a path typed there. A goal typed there is marked `ExternalContent`, as other terminal starts are, so steps that change something wait at a gate. Retrying or stopping, rejecting a plan, starting a reviewed plan, accepting a suggestion and bringing in a file are offered only under all there is to read about them: `y` counts once it has all been drawn, and carries a stamp of that text which the engine checks. A program running as you that has the passphrase can do all of it, as it can answer an approval.
- *The other desk, `aive-cli`:* it reads the same two files, answers requests and removes sessions (after a yes); it approves no creature by this road. `y` works only once every line of the request has been drawn (keys typed ahead count for nothing; so does a `y` to a delete or a stop whose question was not yet drawn) and never on a request with a character that cannot be drawn in one cell, left to right; control, direction and wide characters never reach the terminal.

### Joining from another computer (opt-in listener, desktop)

A host session on another computer can join through a separate TLS listener (docs/MCP.md, "Joining from another computer"). **Off by default, off every time the app starts**, switched on only under Evolve › Local agents after a plain-words confirm (an address outside private networks needs a second one) and stopped by one tap.

**Assets.** The ability to start a session as a role (and through it, to have a repository changed by the wrapper), your attention, and your network position.

**Threats and what answers them**
- *Anyone on the network connects:* an address allowlist, empty meaning private ranges only, checked before the TLS handshake; wide public ranges need an extra confirm. Names are never resolved.
- *Eavesdropping or a fake server:* TLS 1.2 or 1.3 only, no plaintext non-loopback mode; the other computer pins the SHA-256 fingerprint the app shows, and the bridge refuses any other certificate. A self-signed certificate is kept private (mode 0600 files) and reused; you may supply your own.
- *Guessing the pairing code:* about 40 bits, five minutes, single use, constant-time compare, five wrong tries lock an address for ten minutes, twelve overall withdraw the code. The session key is separate, shown once, and works only from the address that joined.
- *Reaching more than a session:* only join, the joinable roles, and the seven session calls; every other path answers 404; no route answers a request, installs, searches memory or starts a swarm. Everything that arrives is untrusted content, clipped and scrubbed exactly as over loopback, and a join still waits for your yes, which names the address it came from.
- *Drawing memory out through advice:* `ask` puts a question to the collective, and an answer may draw on what The Aive remembers. Only a session you allowed can ask, the join request says so in plain words, the answer is scrubbed of key shapes, and your spending limits hold. A session reads only the conversation of its own id. What an allowed session does with an answer is not controlled.
- *A browser is made to call it:* `Origin` or `Sec-Fetch-*` headers are refused, only `POST` with JSON is served, no cookies are read.
- *Exhaustion:* 8 connections, 2 per address, 10-second reads, a 30-second deadline per request, 8 KB of headers, 200,000 bytes of body, 120 requests a minute per address and 600 in all, one request per connection and no keep-alive.
- *Not noticing:* every start, stop, new code, wrong code, lockout, refused address and join is a line beside the switch and in the app log.

**Not covered.** The other computer is another person's or program's machine: what a joined session does outside The Aive is outside everything here, and a session you allowed holds a key for as long as it is joined. A public allowlist you confirmed is your decision. Self-signed certificates cannot be revoked, only regenerated (delete `~/.aive/host-bridge/remote/join.p12`).

### Remote access and relay

The Aive can be driven from IDEaz (a companion app, not part of this repository) on another device through a relay Worker (`relay/`), or by IDEaz on the same Android device through the bound service. Remote access over the relay is in the Android GitHub build, the desktop app and `aive serve` (`AIVE_REMOTE_ACCESS=on`), off by default in each. The Google Play build has only the bound service. Protocol: `docs/Remote-API.md`.

**Assets**
- The pairing code (`aive1:...`). It carries the relay room, the client token and the 256-bit end-to-end key, so it is a bearer secret: whoever holds it can run prompts on the user's linked provider keys, queue workflows and read the shown run's events (task changes, gate reasons, plan and artifact previews).
- The room host token (never leaves the device) and the linked provider/GitHub credentials.

**Threats**
- A relay operator or network observer reads or alters traffic.
- A captured sealed frame is replayed.
- The pairing code leaks (share sheet, clipboard, screenshot).
- Someone floods the relay with rooms or frames.
- A different app binds the local service or impersonates a client.

**Mitigations in place**
- Frames are sealed end to end (AES-256-GCM, room-bound AAD, per-session sequence numbers and timestamps), so the relay sees only sizes, timing and IP addresses and cannot forge a frame. The host keeps one replay guard for the life of the link, shared across reconnects, and rejects any sequence number it has seen and any timestamp more than 10 minutes from its clock.
- The bound service is protected by a signature-level permission; both apps must be signed by the same key.
- The relay stores only SHA-256 hashes of the host and client tokens; a client token never authenticates as host; a room expires after 30 days without its host; at most 8 clients per room.
- The relay meters room creation per client address, closes any socket that exceeds a frame-rate token bucket, and caps a frame at 1 MB.
- Pair again, or turning Remote access off, deletes the room and makes the old code useless. The copied pairing code is cleared from the clipboard after 60 seconds. The pairing credentials are excluded from backups.
- On Android the host runs as a foreground service with a visible notification.
- A launch that arrives while the Android app is closed is planned and started by that service, which also keeps swarms already going. It answers nothing for the keeper: a reviewed plan is kept until the app is opened, gates wait, and MCP tools that would ask are refused.
- On `aive serve`: the pairing is in the system store and the host refuses to start when it cannot be kept there (or in the plaintext file the owner opted into). The code is shown only by `aive remote code` at a terminal, never on the daemon's output. A launch that names a repository is refused, a reviewed plan waits in `aive desk`, and nothing over the relay reaches the desk or an approval.
- Run events are read-only: no remote message approves or rejects a gate. Previews are capped (4 KB), artifact URIs are not sent, and tasks that hold their output send no preview.

**Residual risks**
- Anyone with the pairing code is a full client until the pairing is reset: there is no per-client enrolment, spend cap or revocation of a single device, and a leaked code cannot be told apart from its owner.
- The replay guard is in memory, so a frame captured shortly before the app restarts can be replayed once after it within the 10-minute window.
- A relay operator can drop or delay frames or disconnect clients (denial of service) and sees connection metadata.

### Claude connector (`connector/`, opt-in by the keeper)

A Cloudflare Worker that is a remote MCP server for Claude's connectors, in front of one paired device through the relay. Protocol and tools: `docs/Connector.md`. It exposes read-only tools only (`ping` and `watch` on the device); no tool approves, rejects, edits, prompts or launches.

**Assets**
- The pairing (room, client token, end-to-end key) stored by the connector: whoever holds it can do everything the code allows (it is the same bearer value as in Remote access).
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
- A pairing code is validated against the relay (token and a sealed ping) before it is stored; only the configured relay (plus operator-listed ones) is contacted; rate limits per client address, per registered client, per pairing code and per account; 20-second call timeout; results capped at 100 KB.
- Every result marks device content as untrusted data, and no `<` in it can close the marked block. A device reply must name the session that asked, so recorded frames are not accepted again.
- Revoking deletes the stored pairing and all tokens at once. A device's Pair again, or turning Remote access off, ends access at once at the relay; the connector deletes the stored pairing and tokens at the next refused call, and otherwise when the last refresh token expires.

**Residual risks**
- The operator of the connector, or whoever compromises it while holding `CONNECTOR_KEK`, is trusted with what a pairing allows. Run your own copy to avoid trusting the maintainer's.
- The connector sees plaintext replies while a call is in flight and hands them to Claude; the prompt-injection marking reduces but cannot remove that risk.
- A keeper who pastes a code into the consent page gives the connector access until the pairing is reset; there is no per-client revocation on the device.
- Each call registers a watcher on the device (up to 16, oldest dropped); a burst of calls can push out the keeper's other watching client until it watches again.
- The device is not told when the connector's token is revoked; it only learns when the keeper resets the pairing.

### Trace export (OpenTelemetry)

**Threats**
- Prompts, outputs or secrets in traces leak to a collector, or to whoever operates it.
- Traces are sent without consent, or history is backfilled when export is turned on.
- Collector headers (API keys) leak, or traces go over cleartext.
- A slow or failing collector stalls the workflow engine.

**Mitigations in place**
- Off by default (`TraceExportSettings.enabled = false`) and disclosed in `docs/PRIVACY.md`. There is no default collector.
- Content (objective, artifact names and text, failure, approval and escalation reasons) is excluded unless a second, separate toggle is on (`TraceContentPolicy`). Executors are exported by kind only, never a script's source.
- Runs that ended before export was turned on are never sent; each run is sent at most once.
- `https://` is required, except for a loopback collector. URLs with user info, a query or a fragment are refused. Credentials never enter workflow state or spans.
- Export reads the persisted journal after a run ends, in its own coroutine; the queue is bounded and never suspends the caller. Failed batches are retried with backoff and then dropped.
- Headers are kept in the platform's protected store (`TraceHeaderVault`), and the settings key is not in the setup-file allowlist, so headers are never exported in a `.aivesetup` file.

**Residual risks**
- Where the platform has no credential store, or it refuses them, collector headers stay in the app's private settings. Users are told to use a trace-only ingest key.
- Ids exported by default (project, run, task, role, workflow definition, provider session) and token counts can still reveal activity patterns to the collector.

### Chat bots (Telegram and Discord; desktop and `aive serve`, opt-in)

The keeper can read status, start and stop a run, and be told what needs them, from a direct message to a bot they made. Behavior: [Chat bots](Chat-Bots.md). Off by default, one switch per platform, never on Android.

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
- **No approval is reachable.** The command set is closed and has no approving member. Approval-shaped messages parse to "unknown" (invariant 8).
- **Start and stop use the control host exactly as the control API does**: the objective of `/run` is marked external content, so a step that can change something waits at a context-taint gate. A saved hive starts as it is drawn and stops at the gates its steps have. `/stop` names the run and needs a second `/stop confirm` within 60 seconds, for that run only, once.
- **Allowlist.** Only direct messages from the paired user and chat are acted on. Every other message, group, channel and bot is dropped without any reply, counted and rate limited (strangers 6 a minute, the keeper 20). The keeper's identity is both ids compared exactly.
- **Pairing.** `/pair` starts a one-time six-digit code from the platform's secure random source (without one, pairing is off), shown only in the app or on the output of `aive serve`, valid 5 minutes, single use, ended by three wrong tries, bound to the chat that asked, compared in constant time. After nine wrong tries in all, pairing locks until the keeper arms it again. A second chat cannot replace a waiting challenge. Replacing or removing a token unpairs.
- **Tokens** are kept in the app's key store (refused if none, never a settings file), read from the environment by the headless engine, never shown, logged or printed, and masked in every outgoing text.
- **Output** is plain text only: Telegram without `parse_mode` and with link previews off, Discord with empty `allowed_mentions`. Control and invisible characters and links are removed, replies are bounded, and a reply is built from the app's own words (a clipped objective is the only run text, in `/runs` and `/stop`).
- **Inbound is bounded and strict**: 2,000 characters, exact command words, no arguments where none belong, a hive id of a safe alphabet, nothing echoed back.
- **Post to my chat** needs an unconditional human-approval gate before it and refuses to run unless that gate was approved in this run. The one exception is the post of a read-only habit's own result (`ChatPostStep.isReadReplayPost`). It sends only to the keeper's paired chat of each platform that is on; text is scrubbed, link-free and at most 3,000 characters; one attempt; a restart is reported, not repeated; its output is external content for the taint rule and it counts as able to change things.
- Telegram's long poll and the Discord Gateway are outbound only. No webhook, interaction endpoint or open port exists. Discord uses no privileged intent.

**Residual risks**
- A thief with the **bot token** can read what the keeper sends the bot and impersonate the bot to the keeper. They cannot make The Aive act: it acts only on messages from the paired identity. They cannot read keys, runs or hives.
- A thief with the **keeper's chat account** can read status, hive names and run objectives, stop a live run after a confirm, and start a run of a saved hive, which spends credit; it still waits at its gates, and spend caps still stop it. They cannot approve, reject or release anything, lift a spend stop, read keys, or change a hive. Unpairing ends it.
- The platforms see every message in the clear (no end-to-end encryption in Telegram bot chats or Discord direct messages).
- `/runs` and `/stop` show a clipped objective, which may hold something the keeper would not want in a chat. Keys are masked; other private text is not.
- The paired identity is kept in per-user preferences (not a secret), so another process of the same user can read it.

### Persistence

**Threats**
- Malicious import: an exported run bundle contains crafted events that corrupt workflow state or inject false history.
- Forged approvals: a crafted `.ive` project file carries a workflow that skips `HumanApproval`, a run whose approval task is already `Completed`, pre-approved gates, or a `Ready` repository operation. The app looks for `.ive` files on first launch and can open the latest run of one.
- Credential leakage: provider tokens stored in Settings are included in exported bundles.

**Mitigations in place**
- Credentials are stored separately from workflow persistence and are never serialized into run state or exported bundles.
  - **Android:** AES-GCM with an Android Keystore key; ciphertext in SharedPreferences.
  - **Desktop:** macOS Keychain, Linux Secret Service, or Windows DPAPI. Storage is refused when none is available. The OS tools run as fixed argument lists (never a shell string) with a 20-second bound and stderr discarded; account ids that are not plain catalog-style ids are never passed to them.
- Schema migrations validate field types and reject unknown executor kinds.
- `.ive` project files are untrusted input (`decodeProjectFile`, used by every backend). A file the keeper picks is only previewed until they choose its parts, and those never replace a project, hive, run or role already on the device: what matches is discarded, and what was altered is added beside it under an id of its own, a role switched off and a swarm stopped (`additionsBeside`). Every workflow definition in the file must pass `WorkflowGraphValidator`, or the import is refused and nothing is written. Imported runs arrive as history: a run that had not finished is imported `Cancelled`, and every pending or applying gate is imported `Rejected`. Nothing from the file resumes or executes on its own, including after an import at first launch; continuing the work takes a new run that a person starts and approves.
- Exported `.ive` files carry an HMAC-SHA256 signature under a key of the device that saved them (`ExportedBundleSignature`). At first launch only a file with this device's own valid signature is imported without asking. An unsigned file, one signed with a key this device does not hold, and one changed after signing are named as such on a card, and are imported only when the keeper opens them. A file the keeper picks in Settings says the same above its parts.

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
8. No remote or local-agent interface (MCP bridge, control API, A2A server, remote relay, headless control commands, Telegram and Discord chat bots) can reject or release a gate, lift a spend stop, or remove a human approval. One exception, off by default and set by the owner: where the headless engine runs with `AIVE_ALLOW_REMOTE_APPROVAL=1`, the control API's `POST /approvals/{run}/{creature}/approve` approves a creature that waits for a person (needed so a headless `aive serve` can run CLI agents, which run only after a person-approved plan). It approves only: nothing remote rejects, releases, lifts a spend stop or relaxes an approval, the desktop app never turns it on, the chat bots and MCP tools offer no such verb, and whoever holds the control token then holds that approval, so the owner takes that risk knowingly. Every other decision is made only by the keeper: in the application runtime, or at the headless runtime's own terminal (its attached console, or `aive desk` with its desk key), which asks for confirmation after displaying the details.
9. The plan reviewer (`orchestration/PlanReview.kt`) is advisory. It reads a plan before a run exists and returns words; it decides no approval gate, relaxes no invariant, and the reworked plan passes `OrchestrationPlan.validateAgainst` and the workflow graph validator like any plan. The reviewer's text and the plan are model text, shown as plain text only, and a plan reaches a run only when the keeper starts it (invariant 8). A reviewed plan left undecided is kept on the device (`ReviewedPlanStore`), outside workflow persistence, the setup file and every export, so an import cannot forge it and no remote interface can read or write it. It holds no approval, and is dropped if anything the plan was made from has changed. A saved hive is planned only from the hive's own Launch in the app; the control API and MCP `startRun` path stay unplanned, and the planned run is saved under a new id so the saved design is never overwritten.
10. Remote compute leases never run GitHub Actions executors; those run only on the origin device, where the keeper's approval was given. A node may revoke only itself; revoking another node, or re-enrolling a revoked node ID, needs the relay's owner token. A new node needs an invite from an enrolled one or that token, never the pool token alone. A mutating repository operation runs for another device only with an approval signed by that paired device. A relay session never creates a pool, and enrolment bodies are size-capped while read.
11. A remote pairing's relay is validated (https, bare origin) every time it is read or imported, and a setup file cannot move an existing pairing to a different relay unless the keeper confirms that change on the import summary. When no system store is available, the node key and pool token are kept for the session only unless the keeper opts into the plaintext preferences fallback; an unreadable store never replaces the node identity.
12. A package or model install never replaces a newer installed version of the same package, for workflow, model and language-model packages alike; a version that cannot be read is not an upgrade. Downloads are cut off at their declared size.
13. A hive card's objectives are shown in its import summary, and Unicode format controls are removed from card text. A Nanny solution trial waits at an approval gate for the keeper to approve its generated plan and plans with the source workflow's roles only; report text reaches the planner as quoted data.
14. A client takes a lease's progress and result only from the node that claimed it, where it saw the claim. The workspace agent can be set read-only (`WorkspaceAgentMode`; Evolve › Local agents › Agent for a local folder); while it is, it reads and plans and writes or commits nothing. Remembered text is kept in its own Android settings file, which backup and device transfer exclude.
15. A step made from a template whose contract declares an effect (a branch write, a change or removal in a connected tool, data leaving the device) has a plan gate or an unconditional `HumanApproval` ancestor, is validated for it, and is held at run time unless that approval was granted. It is made with one attempt, its approval cannot be switched off, and the context-taint rule counts it as able to change things. The planner and the control API cannot add it; a tool that removes things asks on every call.
16. A step with a contract is offered only the tools its contract names, and a call to any other is refused before it reaches a server. A step that names a tool is given only to a Source that enforces that set. Its output is read by a compiled check and never executed. A change to a template or a role through the Improvement path is applied only after a person adopts it, only to the fields that are not locked (effects, approval floor, privacy limits, output kind, input ports, role identity, capabilities, authorities), only as a narrower tool set or tighter limits, and is not part of a setup file or an export.
17. An agent's question to the keeper is drawn only from the host catalog in `AgentUi`; anything outside it is shown as plain text, and no part of it is executed, fetched or rendered as markup.
18. No agent's command runs before a person has seen it whole and allowed it, or has allowed that role for that hive; an Antagonist is never allowed blanket. Where nobody can be asked, no agent is offered the tool ([Commands.md](Commands.md)).

Invariant 4, together with the gate-decider, approval-policy and add-on permission checks, is decided by the in-process policy decision point ([`architecture/POLICY.md`](architecture/POLICY.md)). Its denials and approval requirements are recorded on the run timeline. A policy rule may add a gate but must never relax an invariant.

### The queen mends a swarm that teaches the app (keeper's ruling, 2026-11-20)

The keeper ruled that the queen must be able to adjust a running swarm throughout: to rebuild, rewrite or redo what does not work, with a different approach, and not only to suggest. In a swarm made for a goal to be taught the app (`TutorialRouter`), a lesson that could not be done is repaired by the planner (`mendTeachingSwarms`) without asking the keeper.

- **What this decides.** One kind of gate, the failure escalation of a step that makes text, in one kind of swarm. Completed steps stay as they are, the new plan passes the same validation, and it is mended at most `MAX_MENDED_ATTEMPT` times. It never decides an approval gate for an effect: a step that sends, changes a source, writes to a repository or acts outside the app keeps its `HumanApproval` ancestor (invariants 4 and 15).
- **What stays as it was.** Every other swarm keeps asking the keeper to approve a repair. No remote interface gains any route (invariant 8).
- **Residual risk.** The queen spends model calls on a repair without being asked; it is bounded by the attempt cap, the keeper's spend caps and the allowance. A swarm whose goal is worded to look like a request to be taught gets the same treatment; a goal that came from outside is never routed there.

### An agent queen changes the swarm (keeper's ruling, 2026-12-30)

A queen whose creature is filled by an agent changes swarms, creatures and the ecology's values with no approval of the keeper's ([what she may and may not](architecture/REWARD_LEARNING.md#her-authority-as-built)).

- **Held in code.** The changes are a closed set; a change with any other operation or field is refused whole. None decides an approval, grants a capability, authority or tool, raises a budget or touches a score.
- **Outside content.** In a swarm that read it, she writes no words, so it cannot become an instruction labelled as the keeper's.
- **Residual risk.** Within that set she can stop or redo work, rewrite the instructions of creatures for later swarms and spend within your caps, on a model's judgment. A step's objective that reaches her prompt may try to steer her. Every change is recorded with what it wrote over; undoing one is by hand.

### Peer messages and advice

Specialists of one project can send each other advisory notes ([Collective cognition](architecture/COLLECTIVE_COGNITION.md)).

- A note goes only between sessions of the same project and provider that are tool-free and repository-free. It grants no permission, tool, approval or workflow authority, and a disabled, missing or differently pinned role is refused.
- A note to another run, or one that wakes a dormant role, needs the keeper's grant of that exact route. The grant is checked at enqueue, at claim and immediately before transport; revoking it and granting it again does not revive old notes. No import or remote approval grants a route.
- The ledger is bounded: 128 notes, 64 grants, four notes per sender task, four pending per recipient role, three invitees to a group. A dormant role is woken at most three times an hour, a minute apart. Four deliveries run at once.
- Recognized credential shapes are removed from a note; other sensitive text is not.
- Claims are saved before transport and never replayed. Acceptance by the transport is not proof of reading, agreement or execution, and a note already being sent cannot be recalled.
- Notes and their outcomes are kept for the time the keeper sets, one hour to 30 days, 24 hours by default. Replacing a project or deleting its workflow data clears its grants and notes.
- Ask The Aive calls only text-only models for enabled roles, under the usual spend limits, and keeps redacted completed turns on the device. A specialist's instance id is a local fingerprint, not an authentication token. Different Sources agreeing is not independent evidence.

## Open Items

The open items are listed in [the roadmap](roadmap.md#5-security), the one list of open work.

### Accepted risks

- The workflows under `.github/workflows/` consume the shared `HereLiesAz/workflows` actions (ci-report, and in the central runs the version and release actions) at `@main`. The owner made this deliberate decision because both repositories share one owner, so repinning them is the owner's call; it is recorded here as accepted, not as an item to fix. Third-party actions are pinned to full commit SHAs. H2G2 and its Conveyance dependencies are not vendored: they resolve from JitPack at the release version in the catalog, a tag rather than a commit (see [BUILDING.md](BUILDING.md#updating-h2g2)).
- **Habits keep a tool call's exact arguments, even ones that look like a secret** (owner's decision, 2026-12-30). An agent's MCP tool call is kept on the device as a replayable habit body with its exact arguments (`ActionBody`), and is replayed to the same server like any other call. The owner's words: "Secrets that appear in memories weren't handled like secrets. Therefore, an action whose arguments look like a secret are no different that any other action. Habits are approved by the user for replaying." The next item replaces the approval part of that ruling. The replay still goes through the MCP host's consent gate. The step's text carries the call's arguments, so a secret in them also reaches the saved workflow. Anyone who can read the app's private storage or its Android device backup can read it. Invariant 2 covers the credentials The Aive itself holds, not what an agent writes into a call.
- **A habit that handled nothing sensitive replays without a person approving it** (owner's decision, 2026-12-30). The owner's words: "Habits that don't handle sensitive materials shouldn't need approval for replaying." This includes a habit that runs a deployment or a GitHub Action. A habit that handled something that looks like a credential, in a call's arguments or its result, asks each time until the keeper approves its continued use. What looks like a credential is decided by its name or shape, so a secret in ordinary words is missed and that habit does not ask. The rules every workflow step follows still hold: a repository change and a declared effect stay behind an approval, and so does a chat post other than a read-only habit posting its own result; a step with external input waits at the context-taint gate (invariants 4, 7 and 15), and each MCP server keeps its own consent setting.
- The crash relay key ships in the APK. It is a spam filter, not an authentication secret.

## Web sessions (chat sites through the keeper's account)

Seven Sources (one `WebVendor` each; docs/Web-Sessions.md) act as the keeper's own signed-in account on a chat site. ChatGPT and Perplexity can also be used as a guest, with no account and no session to protect. Assets: the account's session cookies (as strong as the account), the prompts sent, and the answers returned. Trust boundaries: the keeper's password never crosses into the app (it is typed on the site's own page, in a WebView on Android or in the keeper's own browser on desktop); the kept session is sealed in the Android Keystore or the desktop's protected store, and is read only at the moment of an ask; a desktop sign-in browser listens on `127.0.0.1` only, with a throw-away profile deleted afterwards.

- **Session theft from storage.** Same protection as an API key. A computer with no protected store keeps nothing (sign-in fails with a message). The session is never in persistence, the event log, a run's records, a trace or the control interface.
- **Session reaching the wrong host.** The `Cookie` header is built per vendor and sent only to that vendor's own origin by the private route; the hidden page is given the cookies for that vendor's addresses and nothing else, runs one page at a time, and is destroyed with every cookie when the ask ends.
- **Prompt injection through an answer.** An answer is untrusted text like any model's; these Sources get no tools, so an answer cannot call one.
- **Account action by a page.** The hidden page types and sends one message and reads text; it follows no link an answer contains and attaches nothing. The throw-away conversation is deleted where the site allows it.
- **Terms and enforcement.** A site may forbid or detect automated use of an account (challenge, rate limit, suspension). That risk is the keeper's to accept: the Source says so before sign-in, and is off until added. Once signed in and on, it takes the place of the same company's API key for every step it can do, without asking again. A limit or challenge ends the ask with that reason rather than being worked around.
- **Residual.** The routes and selectors are unverified against the live sites; a site change makes them fail closed (the ask errors and the engine fails over).

## Saved log (Settings > Log)

The log (`WorldLog`) holds the keeper's prompts and agent output. It is in memory only unless the keeper switches **Keep it between sessions** on (`WorldLogKeeping`; off by default). When on, the last 200 lines are written to the app's private UI-state settings, unencrypted, so anyone who can read the app's private storage can read prompts and agent output; the setting says so. Mitigations: off by default, a line cap and a per-message cap, deletion on switching off and on **Clear the log**, and the UI-state file is left out of backup and device transfer on Android. A damaged copy is ignored whole. At start-up the saved lines the memory layer does not hold yet are banked once into the selected swarm's memory, so they enter the memory layer's own store and, if a memory stage uses a hosted model, leave the device with it. A Source's key is never logged, but a prompt may quote something private.

## Local model server (GGUF)

`Run on this device` (docs/Local-GGUF.md) starts `llama-server`: on a phone in the hidden Linux runtime, on a computer the one the person installed. Assets: the model files (public weights), the prompts and answers of whatever uses the endpoint, and the runtime's sandbox.

- The server listens on `127.0.0.1` only, but loopback is reachable by every app on the device, so it requires a random per-run key (`LLAMA_API_KEY`, passed in the environment and kept in the secure store, never in an argument or log). The `/health` path is open by the server's design and reveals only that it is up.
- On a phone the model folder is mapped into the guest whole; the guest can read the other installed models and nothing else of the app's files. The process ends with the app.
- On a computer the server runs with the person's own rights, is given none of the app's keys or `LLAMA_` settings from the environment (`DesktopLlamaRunner.serverEnvironment`), and is ended when the app closes; one left by a crash still needs the key nobody else was given.
- Residual risks: llama.cpp is a large native program, on a phone fetched from Termux's repository (signature-checked by apt against the keyrings in the pinned bootstrap), and parses model files, so a crafted model file is an attack surface: only Store-verified packages (SHA-256 pinned, magic bytes checked) are offered. A model that exhausts memory can get the app killed (the memory check is a courtesy, not a guarantee).

## Event log tamper-evidence

A run's event journal is hash-chained (`events/EventChain.kt`), and the store keeps the count and the last link beside it. The chain is recomputed when the run is opened; if it no longer matches, the run's chat and the Log say so (see "Provider response record"). Limits: only the SQL store (Android, desktop) chains, and other stores report no chain; a person who can rewrite both the events and the stored link defeats it, so this shows accidents and casual edits, not a determined attacker with the store; exported `.ive` bundles do not carry the link.

## Scheduled launches

A schedule (`workflow/schedule/`, [Scheduled-Workflows.md](Scheduled-Workflows.md)) starts a saved hive by itself while the app is open or `aive serve` runs. It adds no authority: it goes through the same `launchSavedWorkflow` as a keeper's launch, as drawn, with no planner, and it never approves, so invariant 4 holds.

- A schedule is off until the keeper turns it on, and only a keeper edits one. It names a hive and an objective, not a command. Each decision is written in the app's diagnostic log.
- It stores a fingerprint of the hive's definition and turns itself off when the hive differs at a start; the keeper's turning it on again is the review.
- A hive with the film executors is refused (it spends money).
- A schedule waits while a run of its own hive is unfinished. Runs of other hives do not hold it.
- A start is claimed in one atomic step before it is launched, so a slow launch cannot resurrect a schedule the keeper turned off. A stored list that cannot be read is kept and never overwritten.
- Residual risk: a hive the keeper put on a schedule runs whatever is in it, unattended, with the project's repository and the connected agents' reach; the fingerprint covers the definition, not the roles it names; two app instances sharing storage are not serialised against each other.

**Triggers (web call, new mail).** A schedule can start on a web call to the desktop's own listener (`POST /hooks/{id}`) or on new mail seen through a connected MCP server. Both go through the same vetting, run-active hold and effect approvals as a timed start, and cannot approve. The listener exists only while a web-call schedule is on, binds loopback only, checks the `Host` header, rate-limits, and needs its own bearer secret (not the A2A token), compared in constant time and kept in the OS keychain. The body of a web call and the sender and subject of a mail are untrusted text: they are cleaned of control characters, capped, placed between markers after the schedule's objective (no run of `=` can spell a marker), and the run's objective is marked external content, so a step that can change something waits at the context-taint gate. Nothing the sender chose is written outside the markers, in the log or on the schedule. The mail body is not read by the app. A holder of the token, which any program running as the keeper may be able to read from the keychain, can start a web-call hive once per event up to the schedule's gap and daily cap; each start is logged with its cause.

## Self-improvement

The self-improvement cycle (`workflow/improvement/`, [SELF_IMPROVEMENT.md](architecture/SELF_IMPROVEMENT.md)) is a read-only hive that proposes and nothing else.

- Its steps hold no approval, repository, script, deployment, action, external-service, nested-workflow or code-changing step, none waits on a person, and no role it uses can write, run commands or release (`LoopIntegrity`). A loop hive that breaks those rules is refused at a start, and so is adopting a proposal that would make it break them. A keeper's own edit of it is never refused. The check is on structure; it cannot check what a model does with its instructions.
- What it writes is untrusted model text (invariant 3): proposal lines are parsed deterministically, bounded, stripped of control characters, shown with their evidence and exact text, and change a role, hive or schedule only when the keeper adopts that proposal (invariants 4 and 8; no remote interface adopts one).
- Adoption records the text before and after so it can be reverted, and a revert is refused if the text changed since. A decision runs once, reads the role or hive as it is when the button is pressed, and is recorded only after the change was saved. What adoption adds to a role's instructions is capped.
- The evidence it is given is counts computed on the device, plus short quotations of earlier proposals. Those are model text: bounded, free of control characters and fence marks, and inside a marked fence the loop is told to read as data; a scheduled launch fed this evidence has an objective marked as external content.
- Nothing may lock, exempt or hide the loop or any of its parts from review, and a proposal about the loop is applied by the same code as any other.
- Residual risks: a persuasive but wrong proposal the keeper adopts without reading; the loop proposing a change to its own evidence that makes its failures invisible (the Antagonist and the keeper are the check, and the next cycle compares the numbers before and after); a plausible but empty `META-NO-CHANGE`, so the loop appears to have examined itself.

## Local CLI agents (desktop)

A vendor LLM CLI (Claude Code, Codex, Gemini CLI and the others in `CliAgentSpecs`) can be driven headless as an agent provider ([Local-CLI-Agents.md](Local-CLI-Agents.md)). It is the most powerful agent the app runs: a program on the keeper's computer, running as the keeper, with its own login, tools and network.

**Mitigations in place**
- Off until the keeper turns it on. No automatic routing, unless the keeper chose "use my subscriptions first".
- A step on a repository runs only after a person approved its plan; without the approved plan the task fails. The approval shows the whole task the CLI is told: the full objective, role and criteria, and for each context block its label, provenance, size and a SHA-256 prefix. Context is labelled as data and its labels are one escaped line each, so a label cannot forge a section. A step with no repository and nothing to write needs no approval: it runs in the read-only mode in an empty folder that is deleted afterwards.
- It runs in a fresh git worktree on a new branch, never in the keeper's checkout. Edits are committed there with hooks off, and nothing is merged, pushed or released (invariant 4 is unaffected). Worktree and branch are cleaned up.
- A checkout that tracks the CLI's own project settings (`CliAgentSpec.projectConfig`) is refused unless the keeper switched on that CLI's "repository settings" (off by default). So is one that tracks a symbolic link pointing outside the worktree, and a link the CLI makes fails the task.
- Its environment is an allowlist: no `GIT_*`, no repository-host token, no vendor API-key variable unless the keeper chose to pass that CLI's own, and only the secrets its task names.
- No flag that skips a CLI's permission checks or lifts its sandbox is ever passed (`CliAgentSpecs.FORBIDDEN_FLAGS` and `violation`, checked again before each start, for `--option=value` and `--option value` alike).
- A change to Git's control files or to CI and automation paths fails the task. What a read-only task leaves is discarded.
- It has a timeout, and the whole process tree is ended on cancel. On Windows a `.cmd`/`.bat` shim, which `cmd.exe` would re-parse, is started only with arguments free of shell metacharacters.
- Output and the change artifact are bounded, scrubbed of key-shaped strings (`ControlRedaction`) and treated as untrusted text.
- Looking for the programs only locates them; `--version` runs only for a CLI the keeper turned on or tested.

**Residual risks** the app cannot remove
- The CLI can read anything the keeper can read, outside the worktree, and reach the network with its own tools.
- What a CLI may do rests on the CLI. Codex, Claude Code, Grok and Copilot are started with their shell off or denied; Codex and Claude Code are given the app's command tool instead (below). Amp, OpenCode, Goose and Crush run with their own permission settings, which the app cannot narrow, so for them the read-only mode is only what those settings make it.
- Claude Code, Codex, Gemini CLI, Qwen Code and Goose get the task on standard input. The others get it as an argument, so other programs running on the computer can see it in the process list.
- Prompt injection from context (artifacts, repository files) can steer the CLI within those limits, which is the reason for the approved plan and for labelling context as data.
- The CLI's own configuration (home-folder settings, memory files, MCP servers) and any project instruction file it reads (`CLAUDE.md`, `GEMINI.md`, `AGENTS.md`) are outside the app's view. A CLI that auto-updates or phones home does so on its own.
- The symlink check is made on the checked-out worktree at start, not a guarantee against a CLI that races it.
- Invariant 3 holds for the app, not for a CLI that acts on what it is given. A keeper who cannot accept these leaves the CLIs off.

**Kits and plugins installed for these agents** ([Local-CLI-Agents.md](Local-CLI-Agents.md#role-kits)). What the app writes into an agent's own user folder is read by every session of that agent, the keeper's and the app's. Text is written only after its files are listed and answered yes, and only text that sets no permission and runs nothing as it loads. **A plugin's hook or MCP server is different: it is a program, or a service, that acts by itself.** Each is off, shown with everything it says, and installed only when the keeper approves that one, from a full commit id. The scripts it uses come with it and are named first; what is approved holds a digest of them, so a changed script needs a new approval. Once approved it runs as the keeper in every session of that agent on the computer, including the app's own runs, where it is outside the tool allow-list, the read-only mode and the approved plan. The app refuses to offer one it cannot show whole (hidden characters, too long, a setting it does not know, a file of the plugin that is not copied), which keeps the approval honest; it cannot tell whether the command shown is harmful, and a command that downloads something runs whatever is there that day. Removing the plugin removes it. A kit used for one run carries no hook or server; the scripts of a plugin's skills are in it, and the agent may start one where its own tool rules let it. A Store `skill` package is text only: its scripts are never stored.

**Another author's guide.** The build fetches Blood's agent guide from its `dev` branch, unpinned, into the documentation agents may read. Whoever can change that branch can put text in front of them in later builds. A CLI's prompt calls it reference material, not instructions; that is a request, not a barrier. It gets no permission it did not have.

## Agents' commands

[Commands.md](Commands.md). One tool, `run_command`, asked about each time.

**Mitigations in place**
- The command is shown whole, with anything that could hide part of it written out; an answer goes to the command that was on the card, never to its successor. Unanswered in ten minutes is a no.
- A blanket yes covers one role in one hive, in memory only, and never an Antagonist. Archiving the hive withdraws it.
- The command-line agents reach the tool over a loopback MCP server: a random token per run, no request with an `Origin` header, and the run's end kills its waiting question.
- The command's environment is an allowlist, so no key or token is handed to it. Its output is masked for key-shaped text, bounded, and fenced as data (invariant 3).

**Residual risks**
- It is not a sandbox. An allowed command runs as the keeper: it can read and change anything the keeper can, the app's own files and control token included, and reach the network. It can leave a program running past its time limit.
- A blanket yes lets a role run anything for the rest of the hive, including what prompt-injected context tells it to.
- Another program of the keeper's could read a run's token from the CLI's config file or process environment while the run lasts. With it, it could only put a question to the keeper.

## Local CLI agents (Android, hidden Linux runtime)

On Android vendor CLIs run inside a hidden Linux runtime the app keeps in its private files ([Local-CLI-Agents.md](Local-CLI-Agents.md), "On a phone"): Termux's pinned bootstrap, run under proot (shipped as native libraries). Everything under "Local CLI agents (desktop)" holds on a phone through the same script builder (`CliRunScript`) and `AndroidCliAgentProvider`.

What is different:
- **Role kits** go into the runtime's own home folder, which anything in the runtime can change; the record of what was written is kept outside it, so nothing there can point a removal at another file. A kit for one run is in that folder while its steps run, so another run of the same agent at that moment reads it too.
- **Privileges.** The CLI and everything in the runtime run as the app's own Android user inside its sandbox: no access to other apps' data or the shared storage, and the same view of the runtime's files and the network as any code in the app. A CLI can read everything in the runtime (its login, its checkout), reach the network and install packages with its own tools.
- **Supply chain.** The bootstrap archive is checked against a SHA-256 pinned in `AndroidCliRuntimePins`; the proot libraries are checked against SHA-256 pins at build time. Base packages and Termux-package CLIs come from Termux's repository, authenticated by `apt` with the keyrings in the pinned bootstrap (a key rotation needs an app update). npm packages are fetched at the pinned version where one is pinned (Claude Code and Amp), otherwise the latest at install time, with whatever install scripts they have; the Antigravity route is a community package that fetches and patches Google's release and can update itself. Nothing is installed until the keeper presses Install.
- **The repository token.** The app never writes a token into a command line or a file. It is passed only when the keeper turned on "Passing keys" for that CLI, as one environment variable of the one runtime process, which git reads for the clone (an HTTP header scoped to that host) and the script then unsets; the CLI starts under `env -i` and never has it. A bug in that script could still expose it to processes in the runtime during the clone.
- **The delimited result.** The CLI's output is written to files in the runtime, never printed raw; only the script prints a result block fenced with a per-run random nonce the CLI never sees (`CliRunResultParser`). The script travels to the runtime as a file for the length of the run (it holds the prompt, as the run folder does) and is deleted afterwards.
- **Cancel.** Cancelling stops the runtime's process (proot's `--kill-on-exit` ends the guest with it) and deletes the run folder; the script's own `timeout` is the bound for a run that outlives its caller.
- **Delivery.** The change is returned as a patch artifact; the checkout is deleted. Nothing is pushed.

Residual risks: proot and the Termux programs are third-party code; a flaw in proot's path mapping would let a guest program reach the app's other private files (it is the same Android user, so the sandbox boundary is the app, not the runtime); the keeper's CLI login lives inside the runtime, unprotected by the Android Keystore; prompt injection from context steers the CLI as on the desktop. A keeper who cannot accept these leaves the CLIs off, or removes the runtime.

## Short film (desktop)

The short-film hive ([Short-Film.md](Short-Film.md)) turns model text into image-model requests and an ffmpeg run. It changes no repository, approves nothing, and ends at a person's approval. Its two executors exist only in the desktop app and only for this computer (not in the pool's base set); where they are absent the engine blocks the step.

**Untrusted storyboard text as image prompts.** The storyboard, the style sheet and the frame review are model text, so they are untrusted (invariant 3). `parseStoryboard` bounds them (60 shots, 300 s, 1500 characters a prompt, 200,000 characters read), strips control characters and refuses an unsafe id. A shot's prompt goes only into the image request, below instructions that say it is a description and not an instruction. Residual risk: a prompt can still steer the image model within its own limits; the frame review and your approval are the checks. The prompt text leaves the device for the image provider.

**API spend.** One image costs money, a storyboard decides how many, and a model wrote it. So: an image budget per workflow run (40 by default; raised only by the keeper, through `AIVE_FILM_IMAGE_BUDGET`, to at most 500, never by anything in the workflow), every attempt counted, a storyboard that needs more than is left refused before anything is drawn, two retries a shot, no automatic retry of the step, kept frames reused at no cost, and no schedule. The count is kept in the frame store before each picture is asked for, so a restart does not reset it. Residual risks: a run started again from a task is a new workflow run with a new count; the budget counts calls, not what the provider charges.

**ffmpeg arguments and paths.** The command is an argument list, never a shell string. The filter graph is built only from constants and integers: no storyboard text, id or path is in it. A frame path is one argument after `-i`, is checked again (absolute, no `..`, no control character, not an option), and comes only from `FileFilmFrameStore.verifiedFrame`, which accepts nothing but this film's folder and shot id under `~/.aive/film/frames`, refuses a link or a folder that resolves outside the store, and rejects an artifact whose address was changed. ffmpeg gets an environment of `PATH`, the temp folders and locale, with no connection secret. It is stopped, with its whole process tree, after 15 minutes or when the run is cancelled, and a half-written film is deleted. Residual risks: ffmpeg decodes the PNG an image API returned, so a decoder bug in ffmpeg is reachable through that image (the executor checks the PNG signature and a size cap only; keep ffmpeg up to date); the frame store's files are plain files that anything running as the keeper can edit; ffmpeg is whichever one `CliLocator` finds first on `PATH`.

**Provenance of generated media.** Every frame artifact and the film carry `aiGenerated = true` in their metadata, and the `.mp4` has a `comment` tag saying the frames are AI-generated. This is a label the app applies, not a signature: it is not C2PA content credentials, it is lost if the file is re-encoded or the metadata stripped, and the app cannot stop a keeper presenting the film as something else.
