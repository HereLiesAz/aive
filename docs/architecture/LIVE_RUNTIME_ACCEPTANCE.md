# Live runtime acceptance

Live runtime acceptance runs one workflow against a real provider, through the normal provider contract, and proves the complete durable lifecycle:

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

The test is `ProviderNeutralLiveRuntimeVerificationTest` in `providers/llm/src/commonTest`. Beside the lifecycle test it has `launchFromObjectiveThroughTheLivePlanner`: a project name and an objective go through `launchOrchestratedWorkflow` with the live provider as the planner, and the planned work is dispatched.

It prints `[live]` lines to the report's system-out: the time to each gate, the plan, and the kind of each artifact. If the provider's task fails while a plan or an escalation is awaited, the test stops at once with the provider's reason.

## Choosing the provider

The test skips unless `AIVE_LIVE_RUNTIME_VERIFICATION` is set, and a live run never reuses a cached Gradle result. `AIVE_LIVE_PROVIDER` names the provider:

- `openai`, `anthropic`, `gemini` or `xai`, when its credential is configured;
- a keyless provider: `kilo`, `llm7` or `ovhcloud`;
- any other hosted OpenAI-compatible provider, for example `groq`, with its key in `AIVE_LIVE_HOSTED_CREDENTIAL` and its model in `AIVE_LIVE_HOSTED_MODEL`.

Anonymous keyless tiers answer HTTP 429 and 503 too often to be a gate. Kilo has been the steadiest, but its router picks a different model for each request.

## Running it

**Desktop**, with settings from the environment:

~~~
AIVE_LIVE_RUNTIME_VERIFICATION=1 AIVE_LIVE_PROVIDER=kilo \
  ./gradlew :providers:llm:desktopTest --tests '*ProviderNeutralLiveRuntimeVerificationTest'
~~~

**An Android device or emulator**, with settings as instrumentation arguments:

~~~
./gradlew :providers:llm:connectedAndroidDeviceTest \
  -Pandroid.testInstrumentationRunnerArguments.AIVE_LIVE_RUNTIME_VERIFICATION=1 \
  -Pandroid.testInstrumentationRunnerArguments.AIVE_LIVE_PROVIDER=kilo \
  -Pandroid.testInstrumentationRunnerArguments.class=com.hereliesaz.geministrator.providers.llm.ProviderNeutralLiveRuntimeVerificationTest
~~~

A manual dispatch of *Android CI* runs this on an emulator, in the non-blocking `android-live-acceptance` job. No device or emulator run is recorded.

**Centrally**, which is the evidence that counts: dispatch `HereLiesAz/workflows` → *Central workflow gateway* with `repository` = `aive`, `source_workflow_path` = `live-runtime-verification.yml` and, for a keyless run, `inputs_json` = `{"provider":"kilo"}`. Dispatching `live-runtime-verification.yml` in this repository runs only its hand-off job. When no provider is named and no credential is available, the central run starts a local Ollama server and uses SmolLM2 through the OpenAI-compatible transport.

The last recorded central run is of 2026-10-03, on `main` at `715489be` with Kilo and no key. Both tests passed: [run 37149991506](https://github.com/HereLiesAz/workflows/actions/runs/37149991506). It predates the Rust run machine.

## Manual acceptance runs

These two need a person, a device or a real repository, and the central workflow cannot prove them. Neither has a recorded run. Record each below with its date, build and evidence.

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
   it made an artifact.
6. **Terminal state:** approve any remaining asks until the run reads Completed. Force-stop and
   reopen once more; it must still read Completed.

Evidence: screenshots of the held plan before and after the restart, and of the completed run, plus
the app version from Android's app info. With a computer and USB debugging, the same lifecycle also
runs as an instrumented test (`connectedAndroidDeviceTest`, above).

### GitHub dispatch, through the app

With a GitHub token that can push to and run workflows on a test repository (`HereLiesAz/test`):

1. **Swarm → Repositories:** add the token. Then, on the **Repository** line under the goal field, search for the test repository and pick it.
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

## Reading a failure

A failed model download is not a runtime failure and is reported as download state: a timeout or a short transfer must never read as an installed model or an empty run, and a partial file is never an artifact. Downloads resume as described in [Persistence](PERSISTENCE.md#model-downloads).
