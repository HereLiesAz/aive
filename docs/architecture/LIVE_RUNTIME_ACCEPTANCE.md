# Live runtime acceptance

This branch exists to exercise Aive's provider-neutral live runtime acceptance gate through the
centralized workflow system.

The acceptance test must use a configured real provider through the normal provider contract and
prove the complete durable lifecycle:

1. create a project and materialize a workflow definition;
2. define the workflow objective;
3. have the real provider draft the task's plan, with no provider run started;
4. hold that plan at the explicit human approval gate without inventing numeric progress;
5. export the project as an `.ive` bundle;
6. reconstruct the runtime from a fresh durable store and import that project;
7. restore the held plan unchanged, without drafting a new one or starting a run;
8. approve the plan, start the provider run with it, and reach provider completion;
9. exercise a deterministic failure and human escalation decision;
10. retry the failed step only after approval;
11. collect durable verification and review artifacts;
12. pass the explicit terminal approval gate;
13. reach a completed workflow state; and
14. reconstruct the runtime again and prove the terminal result remains completed.

The workflow is intentionally provider-neutral. It may use OpenAI, Anthropic, Gemini, or xAI when
the corresponding credential is configured, or a keyless provider (`kilo`, `llm7`, `ovhcloud`) when
the `provider` dispatch input names one. Pull-request runs from `acceptance/live-runtime-verification`
take no input and use `kilo`. When a manual run names no provider and no hosted-provider credential
is available, the central acceptance workflow bootstraps a real local Ollama server and exercises Aive's existing
OpenAI-compatible provider transport against SmolLM2.

`AIVE_LIVE_PROVIDER` may also name any hosted OpenAI-compatible provider (for example `groq` or
`kilo`). Its key comes from `AIVE_LIVE_HOSTED_CREDENTIAL` and its model from
`AIVE_LIVE_HOSTED_MODEL`; the keyless providers (`kilo`, `llm7`, `ovhcloud`) need neither. Run it
locally with:

~~~
AIVE_LIVE_RUNTIME_VERIFICATION=1 AIVE_LIVE_PROVIDER=kilo \
  ./gradlew :providers:llm:desktopTest --tests '*ProviderNeutralLiveRuntimeVerificationTest'
~~~

The test lives in `providers/llm/src/commonTest` and runs on every target (desktop, Android and Wasm; the JS browser target no longer exists, so the recorded 2026-09-29 JS runs below are history). Each target reads the
same settings from a different place: desktop from the process environment, an Android device from
instrumentation arguments, and Wasm browsers from the Karma client configuration that
`providers/llm/karma.config.d/live-runtime-verification.js` fills from the Gradle environment. With
`AIVE_LIVE_RUNTIME_VERIFICATION` unset the test skips on every target, and a live run never reuses an
up-to-date or cached Gradle test result.

Browsers enforce CORS. The Kilo Gateway (`https://api.kilo.ai/api/gateway`) sends no
`Access-Control-Allow-Origin` header, so it cannot be called from a browser; the keyless providers
that work there are `llm7` and `ovhcloud`, which both send `access-control-allow-origin: *`. Both are
rate-limited anonymous tiers. LLM7's catalog default is its `default` alias (a named model,
`GLM-5.3-Flash`, answered HTTP 400 "currently unavailable" on 2026-09-29);
`AIVE_LIVE_HOSTED_MODEL` still overrides it. Web builds resolve the published H2G2 Maven variants. Run:

~~~
AIVE_LIVE_RUNTIME_VERIFICATION=1 AIVE_LIVE_PROVIDER=llm7 AIVE_LIVE_HOSTED_MODEL=default \
  ./gradlew \
  :providers:llm:wasmJsBrowserTest \
  --tests 'com.hereliesaz.geministrator.providers.llm.ProviderNeutralLiveRuntimeVerificationTest'
~~~

Use the fully qualified class name: in the browser test runner the `*ProviderNeutral...Test` pattern
matches no test, and the task then succeeds without running anything. Karma needs a Chrome binary
(`CHROME_BIN`; when running as root, a wrapper that adds `--no-sandbox`). When `HTTPS_PROXY` is set,
the Karma config starts the headless browser with `--proxy-server` pointing at it, and the browser
must trust that proxy's certificate authority. In the browser the `[live]` lines appear only in the
test report's system-out (`providers/llm/build/test-results/<task>/`), not on the console.

On an Android device or emulator the settings are instrumentation runner arguments. No CORS applies
there, so Kilo should be usable. CI can run this on an emulator: dispatch *Android CI* (`android-ci.yml`) and read the
`android-live-acceptance` job (non-blocking, added 2026-12-20, not run yet). No device run has been recorded yet:

~~~
./gradlew :providers:llm:connectedAndroidDeviceTest \
  -Pandroid.testInstrumentationRunnerArguments.AIVE_LIVE_RUNTIME_VERIFICATION=1 \
  -Pandroid.testInstrumentationRunnerArguments.AIVE_LIVE_PROVIDER=kilo \
  -Pandroid.testInstrumentationRunnerArguments.class=com.hereliesaz.geministrator.providers.llm.ProviderNeutralLiveRuntimeVerificationTest
~~~

The test prints `[live]` lines (time to each gate, the provider's plan, and the kind of each provider
artifact) to the test report's system-out. If the provider task fails while a plan or escalation is
awaited, the test stops at once and reports the provider's reason instead of waiting out the
timeout.

### Recorded local runs

- 2026-09-26, desktop JVM, Kilo Gateway (`kilo-auto/free`, no key): all 14 steps passed in 1 m 37 s.
  Plan gate reached in 12–18 s; the provider's artifact was a `TaskPlan`.
- 2026-09-26, desktop JVM, LLM7 (no key): passed once (8.2 s), then failed on HTTP 503 and later
  HTTP 429 "Daily token quota exceeded". Anonymous keyless tiers are not reliable enough for a gate.
- 2026-09-28, desktop JVM in a cloud container, Kilo Gateway (no key), `main` at `dccfa26a`: passed
  in 26 s. Plan gate after 12.5 s, failure escalation after 10.3 s; the provider's artifact was a
  `TaskPlan`.

- 2026-09-29, JS in headless Chromium 141 (Karma, through the container's HTTPS proxy), LLM7 with
  `AIVE_LIVE_HOSTED_MODEL=default` (no key): passed. Plan gate after 4.2 s, failure escalation after
  3.3 s, release gate after 3.0 s; the provider's artifact was a `TaskPlan`.
- 2026-09-29, Wasm in headless Chromium 141, same LLM7 setup: passed. Plan gate after 2.1 s, failure
  escalation after 1.0 s, release gate after 3.1 s; the provider's artifact was a `TaskPlan`.
- 2026-09-29, JS in headless Chromium, LLM7 with its catalog default model: failed at once with
  HTTP 400 "Model 'GLM-5.3-Flash' is currently unavailable" (`model_unavailable`).
- 2026-09-29, JS and Wasm in headless Chromium, OVHcloud (no key, default
  `Qwen3-Coder-30B-A3B-Instruct`): failed. OVHcloud answered HTTP 429 "API rate limit exceeded"
  (checked from the same browser and with curl), and the provider task stayed in `Planning` with no
  progress message until the 300 s plan-gate timeout, instead of failing with the provider's reason.
  A JS retry after the limit had briefly cleared timed out the same way. Fixed since: a hosted
  text provider's refusal now ends the run as `Failed` with the provider's reason (for example
  "OVHcloud: HTTP 429 …") instead of reaching the gateway as an observer fault that it retried with
  backoff.
- 2026-09-29, desktop JVM, Kilo Gateway (no key), after the move to the common test tree: passed.
  Plan gate after 11.5 s, failure escalation after 60.6 s; the provider's artifact was a `TaskPlan`.
- 2026-09-29, desktop JVM, Kilo Gateway (no key), `launchFromObjectiveThroughTheLivePlanner`:
  project name and objective through `launchOrchestratedWorkflow` with Kilo as the planner, the
  planned DAG persisted, and its task dispatched to Kilo: passed twice (8.5 s and 12.5 s to the
  first provider response). Earlier attempts failed twice. Once, `kilo-auto` returned an empty
  reply ("did not contain assistant text"). The router picks a different model per request; this
  did not recur, and the launch reports it as a failure rather than retrying. Three times, the plan
  used a role no linked provider could staff ("No agent provider satisfies required capabilities
  [Research]"). Fixed: the planner is now offered only roles a linked provider can staff.
- Same day, both live tests after test runtimes stopped sharing the platform's durable inference
  store (each workflow store now carries its own): the lifecycle test passed in 25 s.
- 2026-10-03, desktop JVM in a cloud container, Kilo Gateway (no key), after the move to the
  engine-owned plan gate: passed in 88 s. The drafted plan was held after 23.6 s with no provider
  run, restored unchanged after the restart, and executed after approval; failure escalation after
  44.6 s.

These are local runs, not the centralized verification below.

### Centralized runs

- 2026-09-29, pull-request run from `acceptance/live-runtime-verification` at `00f9bb6b`, Kilo
  Gateway (no key): passed. Central run
  [36508417915](https://github.com/HereLiesAz/workflows/actions/runs/36508417915); the Gradle build
  including the lifecycle test took 4 m 52 s.
- 2026-10-03, manual dispatch on `main` at `715489be`, Kilo Gateway (no key): passed, both the
  lifecycle test (with the engine-owned plan gate) and `launchFromObjectiveThroughTheLivePlanner`.
  Central run [37149991506](https://github.com/HereLiesAz/workflows/actions/runs/37149991506); the
  verification job took 5 m 23 s.

A manual run is started from the central gateway, not from this repository: dispatch
`HereLiesAz/workflows` → *Central workflow gateway* with `repository` = `aive`,
`source_workflow_path` = `live-runtime-verification.yml` and, for a keyless run,
`inputs_json` = `{"provider":"kilo"}`. Dispatching `live-runtime-verification.yml` in this repository
only runs its hand-off job, and pull requests from any branch other than
`acceptance/live-runtime-verification` skip the verification job while reporting success.

A successful centralized Live Runtime Verification run against this branch is the evidence required
before the matching roadmap items in [`../roadmap.md`](../roadmap.md) are marked complete: the on-runtime verification item
under "Runtime integrity audit" and the "Make one complete workflow actually work end-to-end" section.
Other checked P0 items record implementation with automated test coverage, not live verification.


## Browser memory banks

`tools/web_memory_banks/verify.mjs` checks, in headless Chromium and with no provider or key, that
each workflow's memory bank in the browser is its own worker (`shared/memory-worker/memory.worker.js`
named `bank-<stem>`) with its own OPFS pool, and that banks do not see each other's data. It drives
the app through a dev-only hook (`WebMemoryDebugHook`): active only on `localhost`/`127.0.0.1` with
`?aiveMemoryDebug=<commands>` (`write:<workflow>:<episode>` commits to one bank; `dump` logs every
bank's episodes). The script wraps `Worker` to record worker names and lists the OPFS root. Steps:
(1) first start with a write to each of `wf-a` and `wf-b`; (2) reload with another write to `wf-a`;
(3) reload.

Build a development bundle (web builds resolve published H2G2 artifacts), serve the
distribution together with the webpack output, and run:

~~~
./gradlew :webApp:wasmJsBrowserDevelopmentWebpack
mkdir site && cp -r webApp/build/processedResources/wasmJs/main/. site/ \
  && cp -r webApp/build/kotlin-webpack/wasmJs/developmentExecutable/. site/
NODE_PATH=$(npm root -g) node tools/web_memory_banks/verify.mjs site
~~~

### Recorded runs

- 2026-10-05, JS and Wasm development bundles of `claude/continue-merge-launch` (on `7b84444`), headless
  Chromium 141 (Playwright): all 16 checks passed on both. First start: the unnamed worker opened
  the old shared store, two workers `bank-w-23a67ef60b528ef2-wf-a` and `bank-w-23a67df60b528d3f-wf-b`
  were created, the OPFS root held `.aive-memory`, `.aive-memory-w-…-wf-a` and `.aive-memory-w-…-wf-b`,
  each bank held only its own split episode, and the split report recorded one episode per workflow.
  Reload: no unnamed worker was created (no second split), the report was unchanged, old-store data
  seeded after the split stayed out of the banks, and a write to `wf-a` was visible in `wf-a` only and
  survived a further reload. No SQLite fallback was logged. Android and desktop are not covered.

## Manual acceptance runs

Two roadmap items need a person, a device or a real repository, and cannot be proved by the central
workflow. Record each run below with its date, build and evidence. The app is the 3D world with its HUD:
there are no screens, so each step names the in-world control (the feed line, the rail's Evolve and
Colony places, the mailbox, the creature's card). No run has been recorded since the screens were replaced (0.91).

### Android, in the app

On a phone with the GitHub-flavor APK of the current build:

1. **Evolve → Sources:** connect Kilo Gateway (keyless) with its **Connect** action, and leave it on.
2. **Feed the hive:** type an objective into the world's feed line, for example "Write a haiku about
   memory and save it as `haiku.md`". The project is named from the first words of the objective.
3. **Plan:** the planner makes a hive and the first creature's plan is drafted and held for approval:
   the mailbox badge counts it and the creature's card offers **Approve** and **Reject plan**. Check that no
   creature shows a percentage it did not receive from the provider.
4. **Restart:** force-stop the app from Android settings and reopen it. The run, its plan and its
   state must come back unchanged; no second plan is drafted.
5. **Approve** the plan from the card. The creature works and completes; its card's Steps tab says
   it made an artifact (the world has no artifact viewer yet).
6. **Terminal state:** approve any remaining asks until the run reads Completed. Force-stop and
   reopen once more; it must still read Completed.

Evidence: screenshots of the held plan before and after the restart, and of the completed run, plus
the app version from Android's app info. With a computer and USB debugging, the same lifecycle also
runs as an instrumented test (`connectedAndroidDeviceTest`, above).

### GitHub dispatch, through the app

**From the app.** Colony → Repositories keeps the token for a repository service; the **Repository** line under the goal field attaches the test repository to the first goal (search, then pick it), so a run can be started on it through the app. These steps are the flow to verify.

With a GitHub token that can push to and run workflows on a test repository (`HereLiesAz/test`):

1. **Colony → Repositories:** add the token; link the test repository to the goal (planned).
2. **Feed the hive** on that repository, with an objective that needs a code change, for example
   fixing a planted bug, and the OpenCode agent on GitHub Actions as the executor.
3. **Workflow install:** the plan the agent drafts discloses installing its workflow file in the
   repository; approving the plan on the creature's card is the consent. Approve it and check the
   file lands on the default branch.
4. **Dispatch:** the app starts the run with `workflow_dispatch` and finds it by its `run-name`.
   The task shows the run's steps as they happen, linked to the run on GitHub.
5. **Restart mid-run:** close the app (force-stop on Android) while the run is in progress and
   reopen it. It must reattach to the same run, not dispatch a new one: the repository's Actions tab
   shows one run.
6. **Result:** the run pushes an `aive/opencode-*` branch, and the app collects its `aive-result`
   artifact and reaches a terminal state.

Evidence: the Actions run URL, the branch name, and the Actions tab showing a single run for the
task.

## Android runtime recovery expectations

A runtime retry must not restart a large local-model transfer from byte zero. Memory and
orchestration artifacts use the resumable Android downloader described in
[`PERSISTENCE.md`](PERSISTENCE.md): retained `.download` bytes are resumed with HTTP Range
requests and the final file is accepted only after size/digest verification.

The acceptance surface should distinguish provider/runtime state failure from artifact transport
failure. A transport message such as a request timeout or incomplete `Content-Length` is actionable
download state; it must not be misreported as a completed model install or an empty workflow run.

The Asks stack and the mailbox likewise reflect runtime truth. It may report the download/runtime failure, but a partial
asset is not a task artifact and is never evidence of task completion.
