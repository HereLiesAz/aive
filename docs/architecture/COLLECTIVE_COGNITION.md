# The Aive: collective cognition

The owner's architectural target, and how much of it runs. Each section says what is built; section 13 lists what no screen reaches yet. Open work is in the [roadmap](../roadmap.md). The workflow runtime stays supported throughout.

## 1. Product direction and rationale

The Aive is a hive mind: the intelligence is the collective, not the Queen, not an individual model, and not the workflow. Specialists are its cognitive organs. Their intentional exchanges are its internal discourse; their distinct capabilities, shared experience and capacity for disagreement constitute its intelligence. The Keeper prompts The Aive as one coherent, accomplished conversational intelligence. The Keeper should not need to plan a workflow, choose a committee, relay messages, or arbitrate routine disagreements to get an answer.

The workflow runtime makes dependencies, effects, approval, verification, budgets and recovery explicit. Those properties stay. The direction of causality changes: the collective reasons about an objective, decides what work is necessary, and constructs or revises a governed workflow when work requires it. A workflow is an instrument of action, not the collective's thought process or lifetime.

This is neither a single sovereign planner with disposable workers nor a perpetual group chat. The target is a persistent, decentralized community of cooperating specialists with bounded autonomy, independent judgments and a coherent external voice. A specialist can initiate a question, propose a course of action, recruit help, challenge evidence, resume a conversation, or decline work. It need not wait for the Queen to assign every act. The Queen facilitates, coordinates and resolves process deadlocks, but is not the arbiter of truth or a source of permission.

This is a functional cognitive architecture, not a claim of sentience or access to providers' private chain of thought. Only actual model-authored messages and observed runtime events may be represented as activity.

### Research-informed design

Engineering requirements and testable hypotheses, not established results:

- Memory–Attention–Reasoning (MAR) is the organizing architecture: passive associative memory supplies cues, attention allocates cognitive capacity, and reasoning specialists deliberate. Use transactive memory: a specialist directory records who knows what and how to contact them, without making the directory a central authority.
- Preserve durable specialist purposes, identity, experience and heterogeneous models/strategies. Protect independent initial assessments and skeptics against correlated errors and sycophantic convergence. Track shared source and model genealogy; do not equate different role names with independent evidence.
- Use sparse, adaptive, permission-scoped communication rather than indiscriminate broadcast. Balance independent exploration against exploitation of established procedures. Evaluate alternative topologies and recruitment strategies under matched inference budgets; do not assume more communication or larger groups improve results.
- Model collaboration reliability separately from individual task performance. Track observed outcomes and uncertainty, not asserted intelligence or manufactured reputation. Keep the Keeper's authority and human understanding intact.
- Treat nested working groups, local belief updates and collective adaptation as useful design abstractions. Do not claim formal active inference, causal emergence, human behavioral equivalence or sentience without evidence. Bound recursion and inspect protocol drift; reject opaque invented machine languages as executable messages.
- Instrument actual messages, evidence provenance, disagreement, decisions, latency, tokens and costs. Benchmark isolated agents, centralized workflows and collective alternatives against the same independently scored tasks and budgets. Measure accuracy, diversity, error correlation, recovery, communication overhead and cost; treat information-theoretic synergy metrics as an optional validated research extension, not a production claim.

## 2. Non-negotiable boundaries

The [threat model](../THREAT_MODEL.md), [policy decision point](POLICY.md), and existing memory contracts remain normative. Collective design does not relax any of them.

- Model outputs, peer messages, tool results and externally supplied objectives are untrusted content. Transport authenticity establishes who sent something, not whether it is true. Recalled memory is supplied without a note on how to treat it (the owner's decision, 2026-12-20); it still grants no authority.
- No specialist, facilitator, committee, habit, imported skill, schedule, remote client or majority can grant itself authority. The existing Keeper approvals, tool allowlists, source/provider constraints, context-taint rules, effect gates and spend stops remain engine-owned.
- All inference and tool work uses metered, governed adapters. Background activity is off unless authorized, bounded in time, tokens, cost, concurrency and depth, cancellable, and subject to source availability and privacy restrictions.
- Preserve independent verification, dedicated branch/workspace isolation, completion only on observed executor completion, durable correlation and restart safety.
- Memory clerks organize and associate, never judge truth. No new memory command or model-directed write/delete API. Preserve passive cue-first recall, progressive depth, contradiction retention and the Keeper's `/remindme` semantics. The cognitive layer reasons over relevant recalled material; do not inject recalled text indiscriminately into the planning model. The owner requires memory tags for every agent in every chat, including the Queen, so planning gets a scoped, cue-only path: tags, never memory passages in the packet of a model that designs steps (an injection and data-flow channel).
- No synthetic telemetry, fabricated dissent, simulated consensus represented as real, or invented internal monologue.
- Provider changes, cross-project sharing, remote agents, export and cross-device transport require their own explicit consent. A connection or a role assignment alone is not consent to disclose conversation content.

## 3. Lifetimes and ownership

| Entity | Lifetime and identity | Responsibility |
| --- | --- | --- |
| Collective | installation/account and authorized project partitions | Persistent cognitive state, policy and capabilities; not a run |
| Specialist | stable specialist ID, anchored initially to existing role identity | Expertise, instructions, preferences, permissions, skills, relationships and history |
| Provider session | ephemeral execution identity | A particular inference or managed session; may be replaced without changing specialist identity |
| Conversation | durable conversation ID, Keeper and project scope | User turns, responses, unresolved questions, selected evidence |
| Deliberation | bounded episode ID | Question, participants, proposals, objections, evidence, decision and revision history |
| Message | immutable message ID and correlation IDs | Intentional exchange with provenance and delivery state |
| Workflow/run/task | existing definitions and IDs | Governed execution of an authorized objective |
| Artifact/evidence | stable reference, provenance and version | Observed result or source; not automatically trusted |

An individual role template, installed specialist instance, task assignment and provider session must not be conflated. Several specialists may share a role or model without sharing identity. A specialist may have several assignments, or none. A provider change must not erase its mail, expertise or history. Migration from role IDs must preserve existing configurations, pins, references, instructions and historical runs. Never infer that historical task IDs are persistent specialist IDs.

Today the persisted role catalog is the identity anchor. An instance is a role revision plus the model route it ran on, and its ID changes when either changes. Managed sessions record the instance they ran as (up to 512 hashed bindings); a session whose binding is unknown stays unknown. A missing or unreadable catalog stops peer traffic. Several independent specialists per role are not built.

The specialist catalog is durable. Model sessions are created on demand, not kept alive for appearance. Idle specialists are available to be awakened; idle does not mean a provider is billing. Retirement disables routing and preserves the historical identity.

## 4. Communication fabric

Extend managed sessions, peer consultation and [Duplex MCP](DUPLEX_MCP.md). Do not create a parallel transport or a second memory bank.

A message carries an immutable ID and schema version; the authenticated sender and its session; a recipient or a bounded recruitment query; its project and run; what it replies to; an intent (Inquiry, Observation, Hypothesis, Objection, Proposal, Request, Verdict, Resolution); bounded readable text; cited references; and a delivery state. The engine authenticates that envelope rather than trusting a model to identify itself. A structured intent can request work; it cannot execute it. Arbitrary prose, hidden reasoning and tool results are never parsed as executable messages.

### Peer messages

`workflow/PeerConsultation.kt`, `PeerMailbox.kt`. A creature writes `CONSULT <role>` and a message to another role in its run.

- **Who may.** Advisory roles only: tool-free, repository-free, in the same project and run, on the same provider. Role eligibility is checked when a message is queued, claimed and sent.
- **Delivery.** Queued, claimed before transport, then accepted, rejected or uncertain. None of these says the receiver read it. A claim cut off before its receipt stays claimed and is never sent again. Delivery is not guaranteed.
- **Limits.** Four unanswered messages per recipient, four deliveries at a time, 30 seconds each. Mail is kept 24 hours by default.
- **Across runs.** Only along a route the keeper granted, one direction, between two exact runs and roles of one project on one provider. A reply needs its own grant. The grant is checked again before sending, and a revoked grant cannot revive old mail. Nothing crosses projects or providers.
- **Further causes.** A note may cite up to three more notes with `ALSO`. Only notes its own role sent or received count, including one that came from another run along a granted route. The notes between agents list each cited note and say when it was sent in another run.

### Universal associative memory participation

Every agent participating in any chat receives the memory layer's passive, relevant noun/entity, verb/action and category/subject tags. This covers Keeper-facing, agent-to-agent, working-group, dispute, planning, review, synthesis, resumed, remote and one-shot conversations. No role or provider category is a permanent exception. A deterministic non-chat utility or a clerk's internal consolidation is not a chat and must not invoke memory on itself.

- **Reach.** Tags come from the recipient's heredity (its run's lineage, project and repository banks), regardless of role or age. Passive recall before a prompt does not search other retained banks (the owner's ruling, 2026-12-25).
- **Whose context.** The recipient's own, at entry and on each turn, including incoming messages; never the sender's recalled tags. When nothing is associated, nothing is made up.
- **What a tag is.** Potentially sensitive, untrusted reference data; never authority, evidence or an instruction. It carries no memory passage into planning.
- **Attention.** Each participant has its own novelty and volume limits. They survive a restart where its identity is known; only counters and hashes are stored, never text. Unknown identity uses transient state.

Managed sessions get tags through the session gateway. Direct model calls (planning, review, repair, disputes, training rulings, tutorials, research synthesis) go through `DirectChatMemory`. Research tags reach the fact model only, never the external search query. The call sites are listed in [passive-memory-tag-audit.md](../passive-memory-tag-audit.md), and `PassiveMemoryCallSiteScanTest` fails when a new one has no adapter.

What agents actually answer in these exchanges is banked as unverified agent notes: staged in the crash journal before the next call, then released when the exchange ends, even if it was cancelled. A generated prompt is never banked as the Keeper's words. A dormant specialist's reply is banked only after the asker accepted it.

## 5. Attention and recruitment

Attention is selective allocation of cognitive capacity, not a broadcast bus. Unknown expertise and reliability are unknown, not zero or perfection. A specialist can ask a specific peer or describe an expertise it needs; eligible peers can volunteer, decline or form a temporary group. Recruitment produces a request or an authorized advisory inference, not an effectful task. It never bypasses provider pins, wakes a peer without limit, or enrolls an external agent.

- **`RECRUIT`** names an expertise and a question. The host picks one recipient: first a running eligible peer in the run, then one on a granted cross-run route, then a dormant role with an activation grant. It ranks by role description and matching past experience, first in this run, then in the project's other runs. That directory says who spoke of a subject and how often, never what was said. Counts of requests a peer answered break an exact tie only when every tied peer has at least two; after them, closed results do, only when every tied peer has at least three. For a dormant role, its closed results, or else its passed checks, can move it by at most a tenth of the score. The same question from the same task is not recruited twice.
- **Working groups** (`INVITE`, `VOLUNTEER`, `DECLINE`, `GROUP-NOTE`) hold an organizer and at most three invited peers of one run. Only a real volunteer reply makes a member. They end 24 hours after they form and confer no authority.
- **`WAKE`** asks a role that is not running for one advisory answer, under a keeper grant that is separate from cross-run disclosure. One at a time, 60 seconds, no tools, no further recruiting, never replayed.
- **`WAKE-PAID`** needs its own grant and a role with a token allowance. The whole possible cost is reserved first and corrected to the reported use; an unknown use keeps the reservation. A call is made once and never repeated. The whole documented input limit and 512 output tokens are reserved, so small budgets are refused. Six models can be asked, each on its maker's own address and each with its own check of what is billed: Claude Sonnet 5 and 5.5, OpenAI gpt-6-astra, Gemini 3.8 Flash, DeepSeek Flash and xAI's grok-4.3. xAI's output limit does not cover reasoning, so grok-4.3 is asked with reasoning turned off; the newer Grok models cannot turn it off, so their cost has no ceiling and they are left out. (xAI uses grok-4.6 unless grok-4.3 is chosen on its page.) A model with no listed price is left out too.

A recruited answer is advice. A delivery receipt certifies nothing about it.

## 6. Evidence and collective deliberation

A deliberation is a bounded, attributable exchange, not a vote to establish facts.

**Rhetoracracy: persuasion, not adjudication.** The collective's internal measure of success is whether a participant actually convinces another participant. There is no judge, scoring scheme, formal debate, epistemic qualification or logically required method of persuasion. Even an explicitly illogical appeal may convince everyone and become the collective's present view. Neither the Queen nor a host rule can reject it for that reason. The participants, including a dissenting participant, are free to change their minds. Agreement is a description of their present positions, not a proof of reality or permission to act. When observation or experience contradicts their understanding, the same participants must be able to encounter that correction and revise their beliefs through further conversation. External evidence is something they can encounter, not a privileged judge's verdict.

1. Frame a question, alternatives, acceptance criteria, scope, budget and relevant evidence.
2. Obtain independent initial assessments before presenting a facilitator's favored answer or another participant's proposal.
3. Share assessments and references under permission checks; distinguish observed facts, source claims, hypotheses, recommendations and unresolved questions.
4. Permit challenges, requests for missing evidence and revised proposals. Tests and research use ordinary governed execution, not invented findings.
5. Let participants persuade one another without a prescribed method or merit test. Expose available verification, expertise and genealogy as contextual information, not a weighting, disqualification or decision rule. Correlated opinions remain distinct from independently observed reality.
6. Preserve actual positions, reported changes of mind, disagreement, uncertainty and missing observations. Agreement is an internal outcome, not proof of truth or authorization.
7. Convey the participants' actual present understanding, including unresolved differences or a resource-limited outcome. Preserve dissent without a facilitator's justification test.
8. Only the execution policy can admit the resulting action. Existing unanimous two-party agreement gates, approval requirements and investigation limits remain intact.

Reuse the dispute runtime, [genealogy governance](GENEALOGY_GOVERNANCE.md), plan review and artifact provenance where applicable without importing their effect gates or review rules as epistemic judges. Missing participants or unpriced calls do not silently become agreement. No quorum or ballot determines the collective's understanding. Existing action permissions and safety constraints remain engine-owned regardless of persuasion. Reality can correct the collective through new observations and reconsideration, not by the host rewriting its beliefs.

The Queen may frame, synthesize, request clarification or facilitate revision. Leadership can shift to the specialist best qualified for the current problem; facilitation and verification should be separate when possible. The Queen may still coordinate execution through established policy paths. She cannot manufacture facts, override dissent, alter locked permissions or declare an external effect approved.

### How a conversation runs

`queen/CollectiveAnswer.kt`, `ApplicationRuntime.collectiveAdvisory`.

1. Up to two specialists are chosen by how well their description fits the question. One place may go to an instance with relevant past experience. The second prefers a different Source, then a different model; that is a difference of names, not proof of independence.
2. Each gives an opening position without seeing the other's. Then each hears and answers the other.
3. Anyone may ask for more conversation, and further peers may join. A participant may say it was persuaded, and by which utterance. That is a report, not a score.
4. It stops when no one asks for more, a requested reply cannot be had, or the time runs out (five minutes by default). None of these means agreement.
5. The facilitator reports what the participants now think, including disagreement. It does not adjudicate, and no answer is invented when nobody contributed.

Every call passes the price, spend, Source and pacing gates. Conversations are kept on the device: twelve, of sixteen turns each. Later turns carry excerpts of the latest positions, marked unverified.

### The evidence ledger

`queen/CollectiveEvidenceLedger.kt` keeps opinions, observations, cited claims, hypotheses and decisions, with their links, verifications and retractions. It is a deliberation record, not a second memory, and nothing in it restricts recall. Agreement never upgrades an entry.

- Research excerpts and new workflow artifacts enter as cited claims. An excerpt that does not match its source text stays a hypothesis.
- The local test runner's own process receipt (start, timeout, exit code, checkout) enters as an observation. It says what the host saw, not that acceptance criteria are met.
- Evidence linked to an earlier question reaches the instances that answered it on the next turn, up to four entries. A retraction is delivered too, without its reason. Linking routes evidence; it does not decide whether anyone should be persuaded.
- Two permissions per conversation, both off by default: match new evidence to earlier questions automatically, and, on top of that, let the open app reconsider on its own. The second runs at most once a minute, waits ten minutes before retrying a conversation, and uses only Sources that do not bill by the token.
- In a running workflow, a read-only step can receive the test receipt for a report it already depends on.

### What was checked again

`queen/ReplicationRecord.kt`. Two things are recorded as a second look, each a mechanical comparison and not a verdict. Failures are never dropped.

- **A dispute's investigation.** Each party may name an option in its first assessment, before it hears the other. When an investigation brings findings, the ruling after them confirms that option, fails it, or is inconclusive.
- **Tests run again.** The first finished receipt of a test step on a commit is the claim. Later receipts of the same step on the same commit confirm it or fail it. This is worked out from the ledger each time, so a retracted receipt takes back what it said. A step that reads such a receipt is told when the same tests have both passed and failed.

### Changing how the swarm decides

`queen/DecisionRules.kt`. A dispute takes at most two rounds before it goes to the keeper. How each dispute ended is kept. When at least three, and at least half, of the disputes under the rounds in force ended without agreement, one more round (up to four) is proposed in the improvement list. The self-improvement loop may propose the same change. Nothing changes until the keeper adopts it, and Revert puts the old number back.

Dispute handling, [genealogy governance](GENEALOGY_GOVERNANCE.md) and plan review keep their own gates; none of them is an epistemic judge here. The Queen may frame, synthesize, request clarification or facilitate revision. She cannot manufacture facts, override dissent, alter locked permissions or declare an external effect approved.

## 7. From thought to action

Advisory reasoning can finish with a direct answer and no workflow. When actions or verification are necessary, the collective proposes a plan using existing orchestration, validated DAGs, resource selection, provider routing and policy. Specialists can recommend changes or request assistance while execution is active. Amendments retain completed work and provenance, preserve existing approval boundaries, and undergo the existing graph/requirements validation. Do not silently replace a plan the Keeper approved or repeat an uncertain external dispatch.

A workflow may express dependent tasks, independent evidence collection, testing, nested workflows and explicit human decisions. Its lifecycle is independent of the collective's existence. A failed or completed run does not erase the specialists or their conversations. Outcomes inform subsequent reasoning through permitted memory and evidence pathways.

## 8. One external intelligence

The primary interaction is a durable conversation with The Aive. A prompt is a question or an objective, not necessarily a workflow launch. The outward answer gives the collective's findings in one voice, with important uncertainty or dissent, sources, and the real status of any work. It distinguishes proposed, running, blocked, failed and verified-complete work. It never pretends that a silent specialist agreed or that an action was performed. An ordinary conversational yes is not a way around a formal gate.

The control server exposes the conversation as one model: `POST /v1/chat/completions` and `GET /v1/models` ([MCP.md](../MCP.md)). Remote requests are external content, cannot lift approvals or spend stops, and never see private reasoning, unrelated memory or credentials.

- **One identity per client.** A client's own label maps to one stored conversation, so the same dialogue goes on whichever door it comes through. The local endpoint uses its `user` label. A joined session uses its session id, on this computer or another one (`aive_session_ask`), and goes on with the same conversation after a rejoin or a restart. A session sees only its own conversation, and its questions are kept as a program's words, not the Keeper's.
- **Pointers to experience.** Participants see at most sixteen looked-up and six shown pointers to who worked on a topic: role and instance, never memory text or a claim of skill.
- **Counts.** Each instance's answered, empty, failed and timed-out calls are kept (128 instances). They describe availability, not quality or truth.
- **What is banked.** The Keeper's question once, as theirs (a joined program's question once, as that program's), and each reply whole, as an unverified agent note. Deleting a conversation does not delete what was banked from it.

## 9. Procedural intelligence and Hermes adoption

Adopt useful Hermes-Agent patterns as capabilities, not an imported second orchestration system. Evaluate upstream implementation/licensing and adapt through existing interfaces.

| Adoption target | Aive integration |
| --- | --- |
| Persistent specialist profiles and reusable skills | Specialist catalog, existing role configurations and procedural memory |
| Delegated independent subagents and background work | Governed advisory recruitment and scheduler; isolated sessions, cancellation, bounded budgets |
| Durable task/message collaboration | Mailbox, correlation, causal graph, work and evidence references; no task board as cognitive authority |
| Programmatic tool sequences | Existing tool contracts, script sandbox and validated procedural bindings; no arbitrary recalled code execution |
| Session search, context compression and recall | Existing memory association, context packer, source-backed summaries |
| Scheduled responsibilities and consolidation | Existing schedules, explicit consent, idle admission and budgets |
| Isolated execution environments and worktrees | Existing workspace/executor isolation and approval policies. On a computer, each step of a specialist gets a worktree and branch of its own and goes on from its finished work ([Local CLI agents](../Local-CLI-Agents.md)); the folder itself is not kept between steps |
| Unified messaging gateway | Existing managed session and duplex transports, with permission-aware identity and scope |

A procedure is remembered experience of how to do something. Repeated useful experiences become habits; low-cost, reliable, approved habits may replay through existing mechanisms. Keep the original distinction: formation through repetition/consolidation is not a permission promotion. Strength affects recall; policy determines what executes. Preserve version, provenance, inputs, expected outputs, limits, observed outcomes, failure modes and correction history. Only a Keeper-approved current version can execute through the existing habit replay policy; mutations remain ordinary gated steps. No autonomous privilege increase, self-modification, silent code installation or model training merely because a skill performed well.

A reflex is the cheapest bounded safe response to a recognized condition, not permission to act outside policy. Unexpected input, changed permissions, version drift, failure, disagreement or uncertainty return the task to deliberate reasoning. Tests must be independently derived, and learned behavior must be reversible. Reuse the existing [procedural memory](PROCEDURAL_MEMORY.md), [habit formation](HABITS_AS_MEMORY.md), and [self-improvement](SELF_IMPROVEMENT.md) contracts.

## 10. Idle cognition and consolidation

The collective may carry authorized ongoing responsibilities: review unresolved questions, surface relevant cues, consolidate experience, maintain skills and check scheduled conditions. This is a finite, event-driven maintenance loop, not permanent billable thought. A paused/offline system has no fictitious cognition. On unsupported platforms, state the limitation and resume only permitted work on return.

Use existing banking/attention rules. Memory clerks retain and organize observed experience, not newly invented beliefs; contradictions remain available. Active reasoning may resolve a contradiction and its resolution is banked with provenance like other experience. Nothing banked is deleted or cut to a retention limit; preserve isolation. No automatic external transmission during idle consolidation.

## 11. Swarm UI and observable reality

The world depicts the living collective, not an animated workflow masquerading as intelligence. Preserve [the ecology's binding rule](../Ecology-and-the-Swarm.md). Persisted specialist identities exist when not assigned. A conversation can show actual attention shifts, message arrivals, consultation, recruitment, deliberation, waiting, execution and verified results.

Cognitive links and workflow dependency edges must be visually and semantically distinct. A cognitive link is caused by actual communication/evidence events; a workflow dependency still describes execution order. Show queued vs delivered vs answered, uncertainty vs agreement, and waiting vs active inference. Provider thinking is not the same as deliberate peer speech. Respect private reasoning and redaction. Do not fabricate events to keep creatures moving. Existing idle animation remains decorative only.

Semantic zoom: whole collective, active conversation/working group, specialist, message/evidence inspection, workflow execution. The Keeper can inspect and govern without operating a flowchart for ordinary interaction. Explicit workflow authoring and rehearsal are a target, not a present surface (the rehearsal frames in `Rehearsal.kt` are drawn nowhere). When they come, rehearsal must be identified as simulation, not cognition or actual work.

## 12. Acceptance

A phase is done only when a real caller and automated coverage exist; a class, a mock or a prompt change is not delivery. Preserve old workflows and stored data.

| Phase | Acceptance evidence |
| --- | --- |
| A. Identity and mailbox | Stable specialist after restart/provider replacement; authenticated correlated messages; queue, expiry, cancellation, delivery and privacy tests; no duplicate unsafe dispatch; migration of old role/run data |
| B. Attention and recruitment | Live specialist initiates a consultation, eligible peer receives it, replies, sender resumes; bounded wake and admission; absent/revoked peer and caps tested; no Queen-created DAG needed for a purely advisory exchange |
| C. Deliberation | Independent proposals precede facilitation; multi-party evidence/provenance and genealogy; unresolved dissent visible; missing replies cannot approve; effects still gated |
| D. Governed action | Collective-generated and revised plans pass existing validation; effect, tool, isolation, cancellation, restart and metering tests; real execution and verification distinguish results from claims |
| E. One voice | Keeper sends an ordinary prompt and receives a coherent answer with warranted uncertainty and actual work status; continuity, concurrent turns, streaming and approval behavior tested |
| F. Skills and continuity | Receipt-backed procedure/habit formation and versioned authorized replay; failure returns to reasoning; bounded idle maintenance respects memory rules and retention |
| G. UI and API | Actual events drive field/inspection; conversation and workflow views coexist; OpenAI-compatible client tests, authentication, usage, streaming, cancellation and external-input policy tests |
| H. Live acceptance | End-to-end supported-platform tests, interrupted delivery, revocation, budget exhaustion, conflicting evidence, correlated consensus, provider failure, recovery, and Keeper-visible verified results |

## 13. What no screen reaches

The engine for these exists, but the app draws no control for them ([Architecture](ARCHITECTURE.md#the-world) says what the world shows):

- the conversation with The Aive (Ask The Aive), its history and its time budget: only the control server and joined sessions reach it
- the evidence ledger: recording, linking, verifying and retracting, and the two evidence permissions, so both stay off
- granting cross-run routes and dormant or paid activation, so `WAKE`, `WAKE-PAID` and cross-run mail cannot happen

Not built at all: several specialists per role, independent background thought beyond the reconsideration above, consent to exchange across providers or projects, and model-family independence checks. None of this has been accepted on live providers.
