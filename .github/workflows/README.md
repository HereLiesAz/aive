# Repository automation

<!-- central-workflow-outcomes:begin -->
## Workflow outcomes

Latest completed execution across refs. Append `&view=json` to a badge URL for the exact executor, run/attempt and links; `&view=run` opens the archive when available, otherwise native Actions.
Central outcomes and logs live on this repository's `workflow-outcomes` branch: `runs/<run-id>/<attempt>/` (primary) or `runs/1504479950/<run-id>/<attempt>/` (secondary). Local CI logs stay in native Actions.
After cloning a starter, verify the badge URL uses the new repository ID and confirm it in JSON when an outcome exists; sync refreshes inherited badge IDs. [Live progress and log delivery](https://github.com/HereLiesAz/workflows/blob/main/docs/WORKFLOW_OUTCOMES.md#live-progress-subscriptions) are relayed by the Worker without a reporting Actions run.
Central hand-off tracker runs do not count as execution. Reusable workflows are reported by their callers.
A grey unknown badge means no recorded outcome. No logs are stored in this README.

| Workflow | Execution | Outcome |
| --- | --- | --- |
| Android CI | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fandroid-ci.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fandroid-ci.yml&view=run) |
| Android GitHub Release | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fandroid-github-release.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fandroid-github-release.yml&view=run) |
| Android Play Release | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fandroid-play-release.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fandroid-play-release.yml&view=run) |
| BITCOS Engine | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fbitcos-engine.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fbitcos-engine.yml&view=run) |
| Deploy Aive Connector | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fconnector-deploy.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fconnector-deploy.yml&view=run) |
| Dependency Submission | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fdependency-submission.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fdependency-submission.yml&view=run) |
| Desktop Release | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fdesktop-release.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fdesktop-release.yml&view=run) |
| Live Runtime Verification | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Flive-runtime-verification.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Flive-runtime-verification.yml&view=run) |
| Build and Deploy | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fmultiplatform.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Fmultiplatform.yml&view=run) |
| Orchestration Specialist Training | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Forchestration-specialist-training.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Forchestration-specialist-training.yml&view=run) |
| Deploy Aive Relay | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Frelay-deploy.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Frelay-deploy.yml&view=run) |
| Rust workspace | Central | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Frust.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Frust.yml&view=run) |
| Termux proot watch | Local | [![Latest outcome](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Ftermux-proot-watch.yml)](https://workflows.hereliesaz.workers.dev/outcome/1031039591?workflow=.github%2Fworkflows%2Ftermux-proot-watch.yml&view=run) |

<!-- central-workflow-outcomes:end -->
