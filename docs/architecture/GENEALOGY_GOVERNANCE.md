# Genealogy-based inference governance

Genealogy governance is the structural trust layer for compound inference in The Aive.

It exists to answer questions such as:

- Did two candidate outputs actually come from independent information?
- Are several agreeing agents descendants of the same unsupported source?
- Does one candidate derive from another candidate that it is being compared against?
- Is there a circular derivation path?
- Is required provenance missing?

It does **not** answer whether a claim is true, false, correct, contradictory, preferable, or worthy of belief.

That boundary is intentional. Genealogy governance describes information ancestry. Epistemic judgment remains with the active reasoning/orchestration layer. Memory retains the existing human-like behavior described in `MEMORY_BANKING_AND_ATTENTION.md`: related traces remain available, associations surface them into active reasoning, and conscious reasoning handles disagreement before any resulting experience is banked again.

## Runtime model

Every concrete provider-backed inference invocation has an `InferenceGenealogy` record. In addition to task-run, artifact, memory, and tool-evidence ancestry, genealogy can contain direct upstream invocation IDs.

The runtime converts those records into `InferenceGenealogyNode`s in an `InferenceGenealogyGraph`.

`AgentProviderRegistry` owns a shared `InferenceGenealogyGovernanceRuntime`. Its configured compound-inference fabric is wrapped by `GovernedCompoundInferenceFabric`, so every concrete invocation prepared for provider execution is registered before that provider executes.

This wrapper is deliberate: replacing the underlying Blueprint fabric for testing or a future backend must not accidentally disable genealogy registration.

## Structural findings

The current deterministic evaluator can report:

- `MissingGenealogy` — an invocation requested for governance has no registered lineage node.
- `MissingEvidence` — a strict policy requires provenance, but the invocation has neither evidence references nor upstream invocation ancestry.
- `CommonAncestry` — two outputs share evidence, a transitive ancestor, or a direct derivation relationship.
- `CircularDerivation` — lineage contains a cycle.
- `InsufficientIndependence` — a candidate group does not contain enough pairwise-independent members for the requested threshold.
- `UnsupportedConsensus` — apparent agreement does not contain enough structurally independent contributors to count as independent consensus.

These findings are advisory structural facts. They are not truth labels.

## Evidence closure

Independence is evaluated over transitive evidence closure, not only direct references.

For example:

~~~text
source S
   |
 invocation R
   |        |
   v        v
candidate A candidate B
~~~

A and B are not treated as independent simply because their direct input lists differ. Both inherit ancestry from R and ultimately from S.

Likewise, if B directly consumes A, their agreement is not independent corroboration.

## Consensus governance

A `GenealogyConsensusGroup` identifies candidate invocation IDs that an aggregator or verifier wants to treat as agreeing contributors.

The evaluator calculates a maximum pairwise-independent subset and compares it to `minimumIndependentMembersForConsensus`.

This keeps a centralized Mixture-of-Agents aggregator from mistaking repeated descendants of one claim for multiple independent votes.

Agreement still does not prove correctness. A structurally independent consensus merely means the contributors are sufficiently independent under the available genealogy. Verification must still use task acceptance criteria and evidence.

## Memory boundary

Genealogy governance must never:

- select a winning memory trace,
- emit divergence memory relationships,
- delete or supersede a memory because another memory disagrees,
- assign truth probabilities to remembered content,
- rewrite recalled content,
- convert structural independence into an epistemic verdict.

Conflicting memories continue to be handled by The Aive's existing human-like architecture: preserve traces, associate them, surface them to conscious reasoning, reason about the discrepancy, and bank the resulting experience. Memory's own `Diverges` marker is a deterministic structural fact (two memories share a frame and differ in filler), advisory only, never a selection of a winner. A contrast is folded only by a later memory that says both sides (the agent's own words, banked as chat); the pair and that memory become history, and no side is picked.

## Centralized MoA integration

Centralized MoA ([COMPOUND_INFERENCE.md](COMPOUND_INFERENCE.md#centralized-mixture-of-agents)) is the primary consumer of this governance layer:

~~~text
objective
   |
   +--> proposer A --+
   +--> proposer B --+--> genealogy check --> aggregator --> verifier
   +--> proposer C --+
~~~

The check blocks missing or circular lineage. Common ancestry and insufficient independence are passed on as advice, so the aggregator can combine the candidates without presenting their agreement as independent corroboration.

The governance layer itself never chooses which candidate is correct.

## Persistence

The production genealogy graph is durable. `SettingsInferenceGenealogyGraph` persists versioned structural ancestry through the same Settings-backed durability boundary used by the inference fabric, and `AgentProviderRegistry` wires that graph into the default governance runtime.

Governance reports are derived evidence: they can be recomputed from the durable graph and task artifacts rather than becoming a second truth store. Persistence retains derivation structure only, never truth, confidence, contradiction resolution, or model conclusions.

## What a finding leads to

When a run ends, each step whose compared answers shared sources becomes one row in the improvement ledger (source `Genealogy`, `workflow/GenealogyFollowUp.kt`). The keeper sees it with the other proposals, and the self-improvement loop reads the count as evidence. A step of a hive is recorded once, so a dismissed row does not return. The row marks a place to look first. No candidate is replaced and no step is stopped or called wrong because of it.

## Not built

- No screen shows a whole genealogy report; it is kept as the check's artifact.
