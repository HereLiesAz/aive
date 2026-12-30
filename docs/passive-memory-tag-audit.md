# Passive memory tag audit

**As built.** Invariant: every agent turn that reaches a model or provider carries
bounded, recipient-scoped, cue-only tags. `PassiveMemoryCallSiteScanTest` (desktopTest) enforces the provider-bound rows.
A new call site needs the adapter or a row here.

| Call site | Path | Cue adapter | Status |
|---|---|---|---|
| `ProviderBackedManagedSessionGateway.message` | Keeper message to session | `withIncomingMemory` | covered |
| `...externalMessage` | duplex/peer ingress | `withIncomingMemory` (untrusted label, no Keeper attribution) | covered |
| `...answerKeeperQuestion` | structured Keeper answer | `withIncomingMemory` | covered |
| `...` peer consultation, two advisory sends | peer/group | `withIncomingMemory` | covered |
| `...sendMemoryMessage` | memory's own text from the observer | none, by design (already the cue text; a second recall would loop) | intentional |
| `...startSession` (`provider.start`) | entry for every new session | `withRecalledMemory(newSession = true)` | covered |
| `...draftPlanWithUsage` | provider plan drafts | `withRecalledMemory()` | covered |
| `...reconnect` | resumed session | observer `onSessionReconnected`; no new model text. Both coordinator paths (`resume` and the mid-cycle `mergeHandles`) reconnect with the rebuilt request, so the session's later messages carry cues (a session whose task or role is no longer defined is reconnected with only what the run still knows, project, run, task run and role id, through `reconnectWithMemoryContext`; the provider is given nothing) | covered |
| `DirectChatMemory.planner` / `reviewer` | launch and draft planners, companions, repair, plan review | scoped cue adapter | covered (`planAndDecide`, `draftSwarm`, `replanRunWith`, `repairFailureEscalation`, Hall Monitor trial) |
| `DirectChatMemory.voice` / `configuredVoice` | disputes, training, research facts, collective answer, peer advisory, Queen wording | scoped cue adapter | covered |
| Tutorial planner / reviewer / writer | `TutorialLaunch` | scoped cue adapter | covered |
| `ApplicationRuntime.reviseRunWithQueen` (`queen.answer`) | the queen's revision of a running swarm | scoped cue adapter (`configuredVoice`, conversation `revision:<run>`) | covered |
| `ApplicationRuntime.ruleOnQuarantine` (`queen.answer`) | the queen's ruling on a septic creature's quarantined output | scoped cue adapter (`configuredVoice`, conversation `quarantine:<run>:<step>`) | covered |
| `reviewRunAsAntagonist` (`askWithin`, `answerCollectively`) | the Antagonist's review and plea, the queen's answer | scoped cue adapter (`configuredVoice`, conversation `antagonist:<run>`) | covered |
| `ApplicationRuntime.sortMemoryOnce` (`model.answer`) | idle creatures weighting a note by relevance | none, by design: the prompt is the note itself, so cue tags of the same memory would only echo it; it is memory's own organising, opt-in and off by default | intentional |
| `ApplicationRuntime` peer advisory (`caller.answer`) | dormant specialist advice | scoped cue adapter (`memory.voice`) | covered |
| `OrchestrationDecisions` (`model.answer`) | local decision model | none | not an agent turn; dormant, never released |
| `StructuredMemoryMicroAgent.generate` | memory's own consolidation | none | not an agent turn; memory writing |
| Inference fabric `planner.plan` | inference plan, no model text | none | not a model call |

**Capture.** A direct chat's replies are banked, never its prompts (`DirectChatMemory`).

- Every reply of a call is kept in the model's own words: one that was cut off, one that could not be read, and one the call moved on
  from. The planners, the plan reviewer and the queen's model hand their words on with `reportModelReply` and `reportCutOffReply`. A
  service's cut off reply travels on the failure (`CutOffReply`), and its label says `cut off`. It is still never used as an answer.
- Inside a run the replies go to the run's bank: a new plan for a running swarm, a repair, the queen's rulings, disputes, the Antagonist's review.
- Before a run they go to a bank of their own (`session:direct:…`): planning, plan review, drafts, research. When the plan is started,
  its planning bank joins the run's project (`placeDirectChat`), so the project's runs recall it. A declined plan or a draft joins no
  project. Nothing is moved or copied.
- Ask The Aive keeps its own record (`CollectiveMemoryCapture`), a cut off reply included.
- A dormant specialist's advice is banked by the session gateway, and only once the asker has accepted it. The tutorial is not banked.

`PassiveMemoryCallSiteScanTest` fails if a `sendMessage` appears outside the gateway, an unadapted one appears inside it, a second
`provider.start` is added, or a place that asks for a model's answer is not in its list (`everyModelAnswerCallSiteIsKnown`).
