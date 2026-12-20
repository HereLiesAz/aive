## Workflow outcomes and events

Before polling GitHub, read what the repo already records.

- **Where to look:** `.github/workflows/README.md` lists outcomes by original workflow (Execution: Central or Local). Append `&view=json` to a badge URL for the exact `execution_repository`, `run_id`, `attempt`, `run_url` and, when available, `logs_url`. Append `&view=run` for the stored outcome/log directory or native execution. After cloning a template, verify the badge URL uses the new repository ID and confirm it in JSON when an outcome exists.
- **Logs:** central outcomes and logs live on the original repository's `workflow-outcomes` branch under `runs/<run-id>/<attempt>/` (primary) or `runs/1504479950/<run-id>/<attempt>/` (secondary). Use the JSON or terminal Check Run rather than guessing the path. Concatenate numbered ZIP parts if needed. Local CI logs remain in native Actions. A green hand-off tracker is not a green execution; a pending archive is not missing or failed.
- **Live reporting:** subscribe to the PR (`subscribe_pr_activity`) where available and use [the Worker progress stream](https://github.com/HereLiesAz/workflows/blob/main/docs/WORKFLOW_OUTCOMES.md#live-progress-subscriptions) for run/job lifecycle and archive updates. Reconnect with the last sequence; identify runs by execution repository, run ID and attempt. Never put bearer credentials in URLs. Do not poll, sleep, add a reporting workflow, or dispatch a duplicate run just to get results.
- **Execution:** ordinary CI stays in the target repository; the Worker directly dispatches eligible registered central workflows without a runner-bound gateway. The secondary account is CodeQL-only overflow, not another controller; do not copy central secrets or choose an executor in target workflow requests.
- **Bots:** summaries and "review unavailable" notices are information, not tasks. Act only on a finding you have verified.
- **Honesty:** if you could not run a check, say so. A pending check is not a passing one.

<!-- entire-agent:begin -->
Read .entire/agent-guide.md for this repository's workflow, source inspection, and verification guidance.
@.entire/agent-guide.md
<!-- entire-agent:end -->

Documentation: start at docs/README.md, the index that marks each document current, design or archive. Open work is in docs/roadmap.md; what shipped is in CHANGELOG.md.
