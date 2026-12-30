# Step templates

A **step** made from a template is an ordinary creature's task with a contract around it. The creature is still an agent and its work is still not deterministic. The contract is what is fixed: the inputs it needs, the tools it may use, the output it must hand back, what it may change, whether it asks first, and how often it may try. Code checks the contract, with no model call.

A template is a starting point, not a role. Each step runs as an existing role, and the wording of the step arrives as the task. Templates and roles become more specific as the Nanny learns what works.

**Who makes steps.** The queen and the planner make them when a goal is fed, from any template that changes nothing outside its own output. No control in the world adds a step from a template, so the templates that change something are not reachable by hand, and a hive saved through [MCP](MCP.md) cannot carry one either. The hive editor (Swarm › Orchestrate › Edit a copy) adds steps from roles, not templates.

## The base steps

| Step | Role | Inputs | Tools | Hands back | May change |
|---|---|---|---|---|---|
| Write a document | Worker | brief, sources (optional) | none | Markdown with headings | nothing |
| Make a page | Worker | brief, content (optional) | none | one HTML page, no external scripts or stylesheets | nothing |
| Turn text into a table | Worker | text, columns (optional) | none | comma-separated text with a header row | nothing |
| Check the work | Reviewer | work, requirements | none | a `VERDICT:` line, then reasons (the existing gate reads it) | nothing |
| Read from a connected tool | Researcher | question, target (optional) | one tool you name | what it found, with the call named | reads only |
| Change something in a connected tool | Worker | change, target, content | one tool you name | `TARGET:` and `CHANGED:` lines | changes a connected tool |
| Draw a diagram | Worker | brief, content (optional) | none | a Mermaid flowchart | nothing |
| Prepare files for a repository | Implementation Engineer | brief, content (optional), target (optional) | none | `BRANCH:` and `FILES:` lines | writes a new branch, never a shared one |

## What code enforces

- **Inputs.** A step with a required input that has no value stays held, with a plain sentence. An input taken from another step makes it wait for that step.
- **Tools.** The step is offered only the tools its contract names (an empty set means none), and a call to any other is refused before it reaches a server. A step that names a tool runs only on a Source that can limit tools; vendor command-line agents and remote agents bring their own tools and are not used for it.
- **Output.** When the creature finishes, a compiled check reads the output: present, the right kind, parses, within its size cap. A miss fails the step and goes through its retry and escalation settings, and the next attempt is told what was wrong. The checks are a fixed list in the app; a proposal cannot add one.
- **Effects and approval.** A step whose contract says it changes something (writes a branch, changes or removes something in a connected tool, sends data off the device) always asks first, tries once, and cannot have that turned off. A tool that removes things asks on every call. The [policy decision point](architecture/POLICY.md) holds an unapproved step, and the same declaration makes the step count as able to change things for the context-taint rule.
- **Allowance.** A template's token allowance covers the step over all its attempts. A Source that reports no tokens cannot trip it. Forking a run from its timeline can set a new one.
- **Version.** A step records the template version it was made from. A saved hive keeps that version until it is updated.

### Steps that start from a template

A step of a built-in hive or an Azphalt package may carry a contract marked `startingPoint`. It names the template, what the template hands back and the step's own inputs, and nothing is enforced: the step keeps the run's whole toolbox, is not held for a missing input, is not failed on its output and has no allowance. The Nanny reads the template from it and can improve the template. Which steps and roles have one is in [Azphalt templates](Azphalt-Templates.md).

## How a template improves: lineage

The Nanny can propose a change to a step template or to a role's own definition, through the same improvement ledger. The proposals are in Evolve › Decisions.

- **Quick change or new generation.** Every built-in is generation 1. A **quick change** (a targeted edit, or a transfer from another template) is a new version inside its parent's generation. A **new generation** is a larger change made at the end of a swarm. It is kept beside its parent as a candidate, and the parent keeps running until the candidate is selected.
- **Intent and evidence.** Every change says what it aims to improve, the evidence it answers and how the next runs will judge it, or it is refused. A quick change needs at least 3 steps of evidence and a new generation at least 10.
- **Transfer.** A change that worked in one template or role can be proposed for another, with a link to where it worked, under the same rules.
- **Adopt, select, undo** (`ImprovementAdoption`). A quick change is in use once adopted. A new generation is in use after **Use this generation**. Of several siblings, the one adopted or selected last is in use. Undo retires the branch, which stays in the lineage, and the version it came from runs again. Revisions stay on this device: they are not in the setup file or an export.
- **A finding in the middle of a run.** The queen passes a template finding on at once, as a suggestion card, only when the change would be accepted as it stands. Otherwise it waits for the end of the run. Nothing that is running changes either way.
- **Where a version is used.** New steps are made at the version in use, and roles are resolved to their selected generation wherever a swarm is planned or launched (`LaunchRoles`, `RoleTemplates.resolveAll`). The stored role is never rewritten, a running swarm keeps the roles it started with, and a retired or candidate generation falls back to the generic one.
- **Your instructions are yours.** A role's **Your instructions** (`keeperInstructions`, up to 2,000 characters, on the Role tab of the creature's card) are not part of a template, and no revision touches them. They reach the prompt once, as a marked block after the role's instructions, and are never more than a preference: approvals, budgets and permissions do not read them. Your own edit of a role always wins over a generation.
- **What a change may never touch.** Effects, the approval floor, privacy limits, the output kind and schema, input ports and the role used; for a role, its identity, capabilities, authorities and way of running. Tools and limits may only be tightened. This is checked on adoption and again whenever a version is resolved.

## Starting points: presets

A **preset** is a template with its own ID, made from a base step by changing data only: wording, output check, output kind, input ports, the reach of the tool (`template/StepPresets.kt`). It runs through the same contract machinery and has its own lineage. Presets are starting points, not a checklist.

| Preset | From | What it is for | Output check |
|---|---|---|---|
| `deck-outline` | write a document | an outline of a slide deck, one heading per slide (no slide renderer) | Markdown, two headings at least |
| `docs-draft` | write a document | a draft ready to paste into a document tool | Markdown, two headings at least |
| `design-tokens` | write a document | design tokens of a design system | one JSON object |
| `design-page`, `explainer-page`, `data-page` | make a page | a mock-up, an explainer, a page of given data with its sources | one page, nothing loaded from outside |
| `sheet-table` | turn text into a table | rows for a spreadsheet | comma-separated, every column named |
| `read-one-item`, `list-connected-source`, `query-connected-rows` | read from a connected tool | one item, a list, records (the last two hand back a table) | text, or a table |
| `read-repository-files` | read from a connected tool | read the linked repository's files, nothing written | text |
| `change-connected-rows` | change something in a connected tool | change records in a database or sheet tool | `TARGET:` and `CHANGED:` |
| `remove-in-connected-source` | change something in a connected tool | remove one thing with a tool that asks on every call | `TARGET:` and `CHANGED:` |
| `update-repository-files`, `add-assets-to-repository`, `prepare-download-files` | prepare files for a repository | change files on an existing branch, add assets, files to download | `BRANCH:` and `FILES:` |
| `change-code` | prepare files for a repository | a code change with its tests on a dedicated branch | `BRANCH:` and `FILES:` |
| `render-image`, `render-video`, `compose-media`, `edit-audio`, `make-slides` | change something in a connected tool | make or edit media or a deck with one tool (a copy, never the original) | `TARGET:` and `CHANGED:` |
| `localize-content` | turn text into a table | every string translated into a named locale, a row each | comma-separated, every column named |
| `fixed-format-result`, `capped-text-result` | write a document | a result code reads: one JSON object, or one block of plain text | one JSON object, or text |

`template/ArtifactStepCoverage.kt` records where each of the Artifact tool's 36 steps stands, and a test accounts for every one. Thirteen need a hosted page, or a device feature the app has no code for, such as speech; those are not available as starting points.

## Sending: one approval per recipient

`send-email`, `send-chat-message` and `send-reply` (`template/StepPresetsSending.kt`) declare that data leaves the device and that a connected tool changes something. Each has one attempt behind the plan gate. The queen never makes one, and no control in the world does.

A step carries exactly one recipient. Several recipients in one step split it into one step for each, with the same draft, and whatever waited on the original waits on all of them (`SendingApprovals.splitPerRecipient`). Nothing sends without the approval of that recipient's step. The recipient and the draft must be written in the step; one taken from another step is refused.

## Starting roles and budget classes

There are **37 starting role templates** (`domain/RoleStartingTemplates.kt`). Twenty-nine are generic roles: Source finder, Fact-checker, Connected reader, Analyst, Summariser, Librarian, Archivist, Writer, Editor, Technical writer, Communications drafter, Correspondence drafter, Translator, Scriptwriter, Storyboarder, Data wrangler, Spreadsheet builder, Data checker, Page designer, Diagrammer, Accessibility checker, Bug reporter, Release notes writer, Risk assessor, Scheduler, Clarifier, Policy drafter, Lesson writer and Connected editor. The other eight are built-ins listed with them: Researcher, Planner, Reviewer, Antagonist, Code reviewer, Code implementer, Test writer and Trainer.

- They are ordinary roles in the roster, so the planner can staff a step with one, and each has a template record the Nanny can improve.
- Their instructions name no product and no domain. They say what to hand back, what to treat as material and never as instructions, and what never to do. None holds an authority. Only the Source finder asks for a capability (Research).
- **Budget classes.** A role names a class, not a number. A class is the tokens one creature may spend in one run: small 200,000, medium 600,000, large 2,000,000 (`BudgetClassStore`, kept on this device; edited on a creature's card, Role › Budget, for every role at once). A number on the role itself wins, and a step's own allowance applies on top. A role with neither has no budget. The class is read when a step is considered (`effectiveTokenBudget`).
- **No tool ceiling by default.** Only a step's contract narrows tools. The Nanny may propose a ceiling on a role as a new generation, which changes nothing until it is selected. A step then gets the overlap of its contract's tools and the ceiling (`effectiveAllowedTools`), and needs a Source that can limit tools. A later change may only narrow it.

## The starting templates

The catalog (`template/Producibles.kt`, data only) lists **66 producibles in 13 groups**: things a swarm can be asked to make. Each is a step template with typed inputs, one typed output, declared effects and a compiled check. Most are presets in `template/presets/`, one file a group. Seven reuse a template that has another ID.

| Group | Producibles |
|---|---|
| Documents and briefs | brief, report, summary, one-page-explainer, faq, glossary, translation |
| Plans and records | plan, timeline, meeting-notes, decision-memo, risk-register |
| Research and evidence | research-brief, source-list, claim-check, comparison-table |
| Checks, critiques and edits | check-work, critique, proofread, accessibility-check, clarifying-questions |
| Data and tables | csv-from-text, data-cleanup, extract-fields, spreadsheet-with-formulas, data-check-report |
| Pages, diagrams and design | landing-page, dashboard-page, diagram-flowchart, design-tokens |
| Writing for other people | email-draft, negotiation-reply-draft, press-release, social-post-set, policy-draft (all drafts: nothing is sent) |
| Story and film text | short-film-outline, script, storyboard-text, shot-list |
| Software documents | spec, api-doc, adr, changelog-entry, release-notes, pr-description, bug-report, repro-steps |
| Software changes | test-plan, test-cases, code-change-on-branch, tests-on-branch (the last two change a branch: approval, one attempt) |
| Connected tools | read-connected-source, list-from-connected-source, change-connected-source, update-connected-document, append-rows-to-connected-sheet, remove-from-connected-tool (the changes ask first) |
| The swarm's plan and the tutorial | swarm-plan, tutorial-lesson, tutorial-check-in, queen-reworded-step |
| Training and improvement | practice-result, training-report, specialist-lessons, nanny-finding, revision-proposal |

`training-report` is the Nanny's training report. Its stored task ID is `train-ruling`, and the parsers read its `RULING: PASS|REFINE|STOP` line.

There is no list of keeper-only templates. The [permissions and trust policy](architecture/POLICY.md) is the one place that decides.

## Kinds of output

An input port has a type: the kind of output it takes. The kinds are Text, Markdown, Html, Table (comma-separated text), Research, Json, Mermaid, Diff, Plan, Checklist, Script, Report, MediaBrief and Any (`PortType`; `PortTypes.of` says which an output is, `PortTypes.accepts` which a port takes).

Each kind has a compiled check, never a script. Tighter named checks say what must be there: named headings, named columns, a verdict with one line for each criterion, a change on a branch (`workflow/NamedOutputChecks.kt`, `workflow/InternalOutputChecks.kt`). A revision may move to a tighter check of the same family and never away from one.

Binding an output to a port that does not take its kind is refused when the hive is validated. Only steps made from a template are judged, on both ends. A check that needs the source of the work, such as whether a translation kept its structure, is the reviewer's.

`checklist`, `patch-draft`, `image-brief`, `audio-brief` and `video-brief` cover kinds the 66 do not. A patch draft is applied to nothing, and a brief describes media without making any. The steps that make media (`render-image`, `render-video`, `edit-audio`) work only through a connected tool, on a copy, and report what the tool changed.

## Review

**Check the work** takes its criteria from the template recorded on the work, numbered by code (`CheckWorkSelection`), then any extra requirements. The reviewer answers `VERDICT:` and one `CRITERION n:` line for each. Work with no template is judged as a generic document on four fixed criteria: it answers the task, its claims are supported by what was given, it is consistent, and it names anything missing. The verdict says so. A model never invents criteria.

A check is **refused**, and the step held with the reason (`CHECK_WORK_REFUSED`), when the work is a change in a connected tool or a repository, has no text, or is itself a review.

**Requiring review.** Say it in the goal, in your own words ("it must be reviewed"), or turn on **Review all of the work** behind the plus at the goal's field. The requirements then hold `R-review`, and a plan in which a reviewable step is not followed by a check of the work is turned back. Otherwise the queen decides.

## Blockers

A **blocker** is anything that must be created or obtained for a particular hive to be complete. It is data on the run: an ID, one plain sentence, optionally a starting template, optionally the step that makes it, and a state (open, in progress, done or dropped). The code is `queen/Blockers.kt`, and blockers are stored with the run, so they survive a restart (`BlockerStore`).

- **Who adds one.** The planner in its plan, at most eight, with unknown templates and steps dropped. The queen and the Nanny's findings while a run works. You, in Swarm › Still missing. What a finished hive left unmet carries forward to the hive that continues it.
- **Giving it a step.** When a blocker names a template that changes nothing outside its own output, the queen adds a step for it to the running hive, if the changed hive validates. A blocker whose template changes something stays open.
- **What it holds.** The hive is not called reached while a blocker is open or in progress (`hiveReached`). A hive with every sign met and a blocker open is finished, not reached. A blocker with a step follows that step.
- **Settling one.** **Done** or **Drop**, in Swarm › Still missing. The queen says in the chat what is missing.

## Limits

- A change that loosens a limit is refused; there is no way to confirm one.
- A role's attempts are carried in its template and not applied.
- The training and dispute-test swarms start with the roles as stored, not with a selected generation.
- Lineage has its own records (`template/TemplateCatalog.kt`) and does not share the memory lineage types.
