# Lessons

Rules learned from corrections. Quoted words are the owner's.

## Hearing the owner

- "I pick my words carefully, meaning you should listen to them carefully." Restate a sentence's exact claims and do the smallest thing those words support. Words such as approved, perhaps, only, all and immediately do work: keep them.
- Quote the owner when relying on a rule. Never attribute one that is not in their words, and never add a number, limit or exception they did not give.
- "Should" is a default with room for exceptions, not a rule to enforce with a lock or a validation. Ask what the legitimate exception looks like first.
- Keep the scope of a scoped instruction ("for now", "in the tutorial"). Do not widen it, and do not narrow it silently.
- A duty given to one role does not take the neighbour's away. The queen judges whether a swarm is working; the Nanny makes it work as well as possible.
- The owner's model is the spec, not the current code.
- When correcting, undo only what the correction undoes.
- An image or file with no words is a request: open it and read it before naming it.
- Asked about one half of the product, describe only that half, in its own words. Where docs and code disagree, read the code first.
- Ask only what changes the work, in everyday words, naming what they would see. Otherwise take the default.

## Working

- Do not stop to ask whether to continue. Waiting on CI or a reviewer is not the end of a turn while an item is unbuilt.
- "Waits on data" is not a reason not to build. Build a default version, make it observable, and write down what result would show it is wrong.
- An audit is reported before it is acted on: "Fix everything in the audit" still means findings first, then the work.
- A brief to an agent carries the owner's words verbatim.
- Before building a roadmap line, find the owner's own words asking for it and check that nothing later replaced it. With none, list it as a question; do not build it. A gap found while building is reported, not added as work.
- "See, the document approving itself is a good example of Echo." A document's own label ("current", "built", "approved", "checked") is no evidence. Check it against the code, the owner's words and git history, and delete what fails.
- An audit's "delete" is a lead, not a decision. Delete only what was superseded, and show both the old thing and the newer one that does its job. List anything else uncalled as "unwired, decide?": uncalled is not obsolete.
- There are no other users. No compatibility shims, migrations or legacy keys; remove them in the same change without asking per item. This does not cover validation of untrusted imports, refusing data from a newer build, crash recovery of the current version's own state, or protocols with outside hosts.
- Measure a rule before shipping it. When real code scores lower than the experiment, suspect the experiment.
- Before recommending an outside service, check that it is still alive.
- A second agent must earn its cost: a separate context, parallel work, a different model, or an independent review backed by a runnable check (`docs/When-a-Second-Agent-Helps.md`).

## Interfaces

- The founding picture is a living hive, not cards, lines or a form. Hold it before any UI work and put it first in the plan.
- "Any interface we have that isn't built into another UI is absolutely necessary." Consolidate: new information goes into a surface that already exists. A separate screen, tab or panel needs a stated reason.
- A redesign keeps every function. Before removing a control, list what it did and where that is reachable afterwards.
- The HUD shows only what is pertinent, and everything pertinent is always there. A mockup is the language and the layout, not a list of things to draw; dimmed and inert is still shown, and wrong.
- Controls come from `docs/references/hud/`: thin cream line glyphs, serif words with no fill, spaced caps for captions, no colour. State is shown by the control, never by text beside it.
- A control that is not the current task does not sit on the screen.
- A dialog's first screen holds rows only. Anything else gets its own screen, with a row (and a count) leading to it.
- Every mark on screen names what it stands for, and nothing overlays a panel.
- Square corners only: no `CircleShape` or rounded shape in shared UI, pictures of people included (`AffordanceLintTest`).
- A layout that answers a problem on one screen goes on every screen of its kind in the same change.
- Anything that grows against a shared height needs a budget with floors, shared with the others.
- Drag right turns the view right. A drag has several paths (the desktop's handler, the Android surface's, the empty hive's camera): check them all, and the empty state against the live world.
- When moving or mirroring a drawing, place every element against its own reference, and look at it rendered.
- Creatures and notes are the swarm, never an obstruction of it: the camera's sidestep is for background scenery only.
- Look at a UI change in the running app before calling it done. "Not tried" in a PR body is a task still to do.

## Creatures and art

- Art is built from the owner's references, not from a reading of a mock (`docs/Creature-Art-Spec.md`). A HUD mock does not stand in for a creature reference.
- The references show the family, not each individual. If something varies by seed, leave it varying.
- Say what an animation is in the user's words before building a mechanism: "nothing needs to be so specific".
- Judge a visual effect by rendering it (headless Chromium runs the GLSL ES 3.0 shaders). Blur is a smooth function of depth; a ramp that saturates inside one unit is a hard edge.

## Memory

- Memory adds; it never judges. No clerk hides, drops, replaces or labels a memory, and no softer label stands in for "superseded". Size comes from storing text once and keeping only representatives in RAM.
- "If two sentences are being summarized, it should use text from both." "It would be no longer than a little less than the two of them."
- "Overlapping memories which are just text are merged together using the words found in both. So it's two sentences being merged into one. The new sentence must say what both of them said using only the words found in those two sentences." Never pick one, drop a word that says something, or add a word.
- The word is consolidation, in code, docs and chat.

## The ecosystem and prompts

- "I DONT want for the agents used to be playing parts." Never design or write a prompt that gives an agent a character, a temperament or a quality to aim for (be a skeptic, be bold, hallucinate). Agents engage each other by argument, as themselves. The ecology decides who is put before whom, about what and when; it does not say how well to do it. Ecological names describe what happened and never appear in a prompt. The look is neurological and fungal, not savannah.
- Do not build a design on one image the owner used in passing, or treat a run's outcome as final. Scoring is retroactive: "The difference between real life results and the results of a game is that the game ends."
- When the code and docs state a rule, check it against what the rule is for before repeating it as the design.
- Do not add guards that stop the ecosystem from failing (discounting clones, refusing a pairing, forbidding a repeat). "We have to LET bad things happen or the ecosystem can't know what went wrong or why it's doing something." Record it and let it run. Permissions, approvals and spend caps are not part of this.
- A method the owner offers is something for the app to be able to *try*, kept if it scores better. Do not turn it into a rule applied every time.
- Keep three things apart in the ecosystem: genes (what mutates), echo (a risk about who was talking to whom) and the work (scored on what becomes of it). Echo lowers confidence in a result, not the result's score, and work is never "a mutation".

## State and failure

- One callback does not carry two meanings. Give a new gesture its own.
- When state is held twice, the copy that is not the owner's must stop writing. Say which copy a save changes, and merge a named list of fields.
- After any await on something slow, change only your own fields in one read-modify-write, and claim an action before doing it.
- A parse failure is not "empty": keep the raw text, refuse writes, and make the choice visible.
- One task's fault is that task's failure, not the batch's. Count retries by cause, not by `attempt`.
- "Asked to stop" is not "stopped": return whether it stopped, keep the handle, and read what it last reported before forgetting it.
- A rule two places must agree on is one function.
- A limit or "done once" flag that guards money lives where a restart cannot reset it, and is taken before the spend.
- A missing number needs a word for "unknown", not a zero.
- Bound a list by status, not by age: name what is never dropped.
- A binding by id needs a fingerprint of the content it was made for, checked when it is used.
- A label nothing reads is not a defence, and a guard nothing calls is a sentence: find the production reader or caller of each.
- Never key a destructive reset on a commit id; test the content it depends on.
- A `suspend` function called from the UI runs on the UI thread until something moves it. Every model load asks first whether the memory is there.
- Web accounts work by holding the session cookie. A new way in gets that cookie.

## Tests

- "You shouldn't be running tests either, unless I explicitly tell you to." Write and maintain regression tests; do not run any, and tell agents the same. Say "not run" plainly.
- A failing test is a finding. Never narrow its inputs to the ones that pass; change it only when the expectation is wrong.
- A test of a guard makes the base fail the guard first.
- Write `fun test(): Unit = runBlocking { ... }`; a test method must return void.
- A loop on a fake clock needs a pause that moves the clock.
- A new fixture must satisfy the type's own `init` rules. Read nearby guard tests before adding strings or sources.
- In Compose tests give loose rows a `Column`; in a bare `setContent` they stack.

## Kotlin, Android and Gradle

- "Compiled" names the platform. When an interface, enum or sealed type gains a member, or anything is renamed, grep every module and test source set.
- Common code uses the Kotlin collection API, not Java's (`putIfAbsent`, `toSortedMap`, `String.format`).
- Android `strings.xml` escapes apostrophes (`\'`) and a leading `@` or `?`. Compose resources do not unescape `%%`: write one `%`. Each new string needs its own import.
- Never write a slash followed by a star inside a Kotlin comment: block comments nest.
- In a Gradle Kotlin script `java` is the Java plugin extension: import the classes. Do not match compose-resource tasks by name; use `customDirectory(...)`.
- A custom Layout never indexes outside state by measurable position; the key rides on the measurable (`layoutId`).
- The phone's HTTP engine is OkHttp and the desktop's is CIO, with different timeouts. A run on the desktop proves the desktop.

- "Disallow that. If it matches, replacement is fine. If it's altered, it replaces nothing. In those cases, changes are added, matches are discarded." and "If they're complete different, then it should only be added". Every import of anything follows this; no import path clears or writes over a record, setting or key. Each one has a test that imports twice and one that imports an altered copy.
- "Sharing an id should be impossible". A freshly made id never is only a clock reading, a counter or a name: give it `idTail()`.

## Git and merging

- "merge to main when you present a PR. All the tests that need to happen should happen there." CI runs on that merge, not with every change: branch commits carry `[skip ci]`, the PR stays a draft until it is presented, and the squash message leaves the marker out.
- Every merge to main starts a full run: batch fixes, then read the result.
- Main is the first compile, so have a second reader hunt compile errors and failing tests in the diff before merging. Have it trace each new test to its end (a test that fails in its setup hides the rest), and look for tests that parse whatever format changed. #2046 merged a `val` declared inside a call's argument list and broke every build.
- Resolve a conflict by keeping both sides only in `CHANGELOG.md` and `docs/*.md`. For code, read both versions.
- Do not open a second PR that rewrites the same file while the first is unmerged.
- Diff an agent's commit against its parent for deleted lines that were not meant to go. A scripted replace fails on any match count but the expected one.
- On a review thread, reply (verdict, commit, how it was checked), then resolve.

## CI and the workflows repository

- `HereLiesAz/workflows` owns every workflow family, stored secret and release rule. Never reshape a workflow file here so your own work is easier; changes go through that repository.
- Build and Deploy (`multiplatform.yml`) is the release pipeline. Play goes only through the central `android-play-release.yml`.
- Do not hand-edit registry manifests. Marking an entry `retired` makes the sync delete the target's file.
- Read `.github/workflows/README.md`, then the latest archived `logs.zip`, before reporting CI. Report the first real error of the first step that failed; a job that fails in seconds is a configuration failure.
- One Play service account serves every app, at the repository level of `HereLiesAz/workflows`.
- "You need to read all the docs and follow all rules and procedures." Before proposing or changing anything in `HereLiesAz/workflows`, read its README, everything in `docs/`, and its `tasks/lessons.md` in full.
- A sync named by hand also starts missed push workflows, on purpose.
- A central run that has not appeared may be held, not lost. Look at the controller's queued runs before calling it missing, and never sync or dispatch while one is held: it would start twice.
- Catch-up looks only at the newest commit on main. A release pushes a version commit, so its own status is then on an older one and a sync starts that release again. Sync before a release or after it finishes, and check what started.

## Scope and records

- "the \"after 1.0\" items are pre-1.0 items, as is the procedural ecosystem." Never sort open work into after-1.0 on your own reading; only the owner puts something after a release.
- "evidence shouldn't be deleted. It should exist for as long as the hive does, even inert." Forgetting hides; nothing expires. This replaced a 24-hour expiry asked for minutes earlier.
- "My idea was to use GitHub login to create a private repo for produced files, back ups, and archives." Where anything of the user's is kept off the device, this is the place; no server of ours.

## Failure has to teach

- "Then what fucking good can the bad swarm do?" A poor verdict was built to starve creatures and drop records, and nothing learns why it was poor. Before building what a bad outcome does, name what the hive learns from it; a rule that only punishes, hides or removes is a guard.
- "No. Score the swarm harshly, smaller penalties for well performing creatures." The answer to a blunt penalty was a graded one, not a softer one. Do not propose less punishment where what is missing is telling apart who did what.
- "Keeper scoring is added to scores. It does not replace. It does not automatically mix." When there are two judges, record both and show both. Never let one overwrite the other or blend them into one number on your own.
- "If the app closes, the swarm should be paused." / "That's not a swarm ending." A rule that fires when something ends must not fire because the app stopped; only a finish or Stop is an ending.
- "I said no to the elevated permissions you'd need to run them in the background, so there shouldn't be any reason for you to ask a question like that." A refused permission settles every behaviour that would need it. Do not offer or keep that behaviour, and do not ask about it.

## Changing built-in text

- A test that quotes a built-in prompt breaks when the prompt changes (#2051 broke `StarterWorkflowEndToEndTest` this way). Search every test file for each old sentence, not only for the constant's name.

## New rules go in Rust (2026-12-30)

The owner: "kotlin? why? we've migrated to rust". The several-Antagonists rules were written in the Kotlin queen because the old code was there, and `RUST-ENGINE-RUNLOOP.md` said the queen stays Kotlin. Rule: a new or changed decision is written in a Rust crate and Kotlin calls it. Before editing Kotlin logic, ask whether it belongs in Rust; only model calls, storage, screens and words people read stay Kotlin.

## Ask once (2026-12-30)

The same offer (a controller change to the Play pipeline) was put at the end of message after message until the owner said no, hard. Rule: ask once. Unanswered means unanswered; keep working and do not repeat it.

## The owner's written prompts stay (2026-12-30)

The owner: "No, KEEP antagonist's initial prompt as I explicitly wrote it". A design's *proposed* cut to text the owner wrote is not a default. Rule: never remove or reword the Antagonist's prompt; before cutting any prompt, check whether the owner wrote it, and keep it if so.

- 2026-12-31: Termux retains only the newest proot package. When its watcher reports a newer package, update the build URL and SHA-256 from the package index and the third-party notice together; keep dependency verification in the build and run the Android release task.

## A feature merge says `feat:` (2027-01-01)

The owner: "The version should definitely be beyond 0.105 by now". The central version contract raises MINOR only for a commit message with `feat:`, `[minor]` or `version-impact: minor`; no merge since 0.105.0 carried one, so every feature counted as a patch. Rule: a squash title for a merge that adds something begins `feat: `.

## Standing instructions are not memory (2027-01-01)

The owner: "I want you to change it so standing instructions aren't included", and of an agent quoting them, "those are fine. They're part of the conversation." Rule: memory does not bank the instructions attached to a session; whatever is said in the session is banked as said. Do not build editing of chat text.

## A flaw you explain is a flaw you offer to fix (2027-01-01)

The owner, after being told any program of theirs could read the desk key: "Did you fix the issue with the password file?" and then "why isn't the password file simply password protected?" Rule: when describing a weakness in something you built, propose the fix in the same message; and start from the plainest form of it (lock the file that exists) before designing a new mechanism.

## Build what was agreed (2027-01-01)

Az agreed to "replace the file with a passphrase ... the app keeps only a scrambled check of it". A one-line question followed, and a sealed key file was built in its place; Az then had to ask for the agreed design back, quoting it. Rule: answer a question about an agreed design as a question. Change the design only when the change is put to Az and agreed.

## Look at main before merging on top of it (2027-01-01)

#2094 put an `import` above `@file:Suppress` in `shared/build.gradle.kts`; nothing built, and #2095 and #2096 were merged on top without looking. Rule: after editing a build script by program, read its first lines (a `@file:` annotation comes before every import); and read main's results after each merge, without holding the next merge for them.

## A screen copy is not the screen (2027-01-01)

A fault in how the graphics card presents a window does not appear in a screen capture, and one video is not a trigger: I blamed maximizing, and it
happened windowed too. Say what was seen, change one thing (here the renderer), and have the keeper look.

## "Needs a design from you" is not handed over by "fix it" (2027-01-01)

- Asked to fix a list, I began designing the capillaries, a line marked as needing Az's design. Az: "Not the capillaries yet."
- Rule: where a line asks for the owner's design or words, show the proposal and wait; build the other lines meanwhile.

## Nobody sets a measurement (2027-01-01)

- "She can change values used by the rules" was read to cover the values that count Echo, then Echo itself. Az: "Echo isn't some made up thing... You're providing the means to a test cheat."
- Rule: a number the app measures (Echo, a reserve, a score, a confidence) is read, never set, and nor is anything that says how it is counted. No agent gets a change that erases without a person's yes. Before granting a power, ask what else it could be used for.
- Test: `nothing_that_wipes_is_hers` (aive-queen), `sheCannotWipeAnything` (`AgentQueenAuthorityTest`).

## Echo is a bad score, and it adds up (2027-01-01)

- I wrote that a second attempt lost the Echo a creature had "earned", and asked whether to keep it. Az: Echo is a score in a game where points are bad. "If a run is reattempted, it accumulates. We wouldn't remove the memory bank from that creature, so why would we remove the echo?"
- Rule: what a creature did stays on its record, as its memory does. A retry adds an attempt; it never replaces one. Anything rebuilt from runs must read every attempt. Never write Echo as a thing earned or owned.
- Test: `anotherAttemptAddsToEchoAndLosesNone`, `savingARunNeverDropsAReplacedAttempt` (`CreatureNeedsTest`).

## A name says one thing (2027-01-01)

- A food word made a measure of use sound like a store to be spent. Before naming a quantity, check the word against what else the app calls things (`relevance`, `uptake` and `echo` were taken or related), and give a view with the options.
- A rename is whole: strings, prompts, identifiers, stored keys, states and docs. A half-renamed thing has two names.

## A named likeness is anatomy first (2027-01-01)

- Capillaries took four rounds: trees of branches, then "seaweed and trash", then limbs that led to creatures. Az: "Think the veins visible on an eyeball", then "sparse and spread out", creatures "just in the tree at various locations".
- Rule: when Az names a real thing, draw how that thing is built (sparse, wandering, entering from outside, going on past) before styling it.

## His names for choices are the labels (2027-01-01)

- The Antagonist settings showed the numbers beside Standard and Aggressive, and I then asked how to word "three times". Az: "I said to present it as Standard and Aggressive."
- Rule: where Az names the options, the UI shows those names and nothing added.

## A chore is the owner's only if the owner must do it (2027-01-01)

- The compute relay's token sat on Az's list. It is set by whoever runs their own relay.
- Rule: before listing a chore, check who does it and where; give the link, or don't list it.

## A merge is read for compile errors first (2027-01-01)

- `main` failed on one missing resource import (`store_keys_need_update`) after a review that ran before the last commits.
- Rule: Kotlin cannot be built here, so the read-through comes after the last commit, and every `Res.string.x` is checked against the file's imports.
- Again the same day (#2127, `command_consent_hive`): the rule was here and was not followed. After adding any string, run this from the repository root and get nothing but `LocalizationLiteralsTest.kt` (its literals, not real keys) before committing:

~~~sh
git ls-files '*.kt' | while read -r f; do for n in $(grep -ohE 'Res\.(string|plurals|drawable|font|array)\.\w+' "$f" | sed 's/.*\.//' | sort -u); do grep -qE "^import .*resources\.($n|\*)\b|^import .*resources\.\*" "$f" || echo "$f: $n"; done; done
~~~

## Release and workflow changes go through `HereLiesAz/workflows` (2027-01-02)

- The Termux packaging step went straight into `multiplatform.yml` because the controller lists that file as `local`. A reviewer said so, I argued, and Az answered: "Yeah, no. You need to go through the workflows repo".
- Rule: read the controller's `README.md`, `docs/WORKFLOW_POLICY.md` and `docs/reviewed-sources/` before adding or changing anything a workflow does. `local` records a blocker; it is not leave to add capability here.

