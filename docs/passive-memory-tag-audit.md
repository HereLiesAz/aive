# Passive memory tag audit

Checked against `shared/src/commonMain` on 2026-12-15. Invariant: every agent turn that reaches a model or provider carries
bounded, recipient-scoped, cue-only tags. `PassiveMemoryCallSiteScanTest` (desktopTest) enforces the provider-bound rows.
Searched for: provider `sendMessage`, `provider.start`, `draftPlanWithUsage`, `reconnect`, `QueenModel.answer`,
`OrchestrationAgentRuntime.plan/repair`, `PlanReviewer.review`.

| Call site | Path | Cue adapter | Status |
|---|---|---|---|
| `ProviderBackedManagedSessionGateway.message` | Keeper message to session | `withIncomingMemory` | covered |
| `...externalMessage` | duplex/peer ingress | `withIncomingMemory` (untrusted label, no Keeper attribution) | covered |
| `...answerKeeperQuestion` | structured Keeper answer | `withIncomingMemory` | covered |
| `...` peer consultation, two advisory sends (about lines 1119, 1544) | peer/group | `withIncomingMemory` | covered |
| `...sendMemoryMessage` | memory's own text from the observer | none, by design (already the cue text; a second recall would loop) | intentional |
| `...startSession` (`provider.start`) | entry for every new session | `withRecalledMemory(newSession = true)` | covered |
| `...draftPlanWithUsage` | provider plan drafts | `withRecalledMemory()` | covered |
| `...reconnect` | resumed session | observer `onSessionReconnected`; no new model text. Both coordinator paths (`resume` and the mid-cycle `mergeHandles`) now reconnect with the rebuilt request, so the session's later messages carry cues (a session whose task or role is no longer defined is reconnected with only what the run still knows, project, run, task run and role id, through `reconnectWithMemoryContext`; the provider is given nothing) | covered |
| `DirectChatMemory.planner` / `reviewer` | launch and draft planners, companions, repair, plan review | scoped cue adapter | covered (`planAndDecide`, `draftSwarm`, `repairFailureEscalation`, Hall Monitor trial) |
| `DirectChatMemory.voice` / `configuredVoice` | disputes, training, research facts, collective answer, peer advisory, Queen wording | scoped cue adapter | covered |
| Tutorial planner / reviewer / writer | `TutorialLaunch` | scoped cue adapter | covered |
| `ApplicationRuntime.reviseRunWithQueen` (`queen.answer`) | the queen's revision of a running swarm | scoped cue adapter (`configuredVoice`, conversation `revision:<run>`; found uncovered on 2026-12-15 and fixed) | covered |
| `ApplicationRuntime.ruleOnQuarantine` (`queen.answer`) | the queen's ruling on a septic creature's quarantined output | scoped cue adapter (`configuredVoice`, conversation `quarantine:<run>:<step>`; added with the quarantine and found uncovered on 2026-12-25) | covered |
| `ApplicationRuntime.sortMemoryOnce` (`model.answer`) | idle creatures weighting a note by relevance | none, by design: the prompt is the note itself, so cue tags of the same memory would only echo it; it is memory's own organising, opt-in and off by default | intentional |
| `ApplicationRuntime` peer advisory (`caller.answer`) | dormant specialist advice | scoped cue adapter (`memory.voice`) | covered |
| `OrchestrationDecisions` (`model.answer`) | local decision model | none | not an agent turn; dormant, never released |
| `StructuredMemoryMicroAgent.generate` | memory's own consolidation | none | not an agent turn; memory writing |
| Inference fabric `planner.plan` | inference plan, no model text | none | not a model call |

Result: one call site was found without the adapter (the queen's run revision, added after the first audit) and is now wrapped. `PassiveMemoryCallSiteScanTest.everyModelAnswerCallSiteIsKnown` now also lists every place a model's answer is asked for, by file and count, so a new one fails until it is wrapped or added here. The scan test
fails if a new `sendMessage` appears outside the gateway, an unadapted one appears inside it, or a second
`provider.start` is added.
