# Lessons

## Defaults are not rules

When the keeper describes a design as "should", it is a default with room for exceptions. I turned "a role's tasks are done by the creature that already has that role" into a hard rule and proposed an engine lock to enforce it, which would have serialised work the workflow means to run in parallel (Mixture-of-Agents proposers, a deliberate second review).

- Before adding an enforcement mechanism (a lock, a validation, a limit), ask what the legitimate exception looks like and whether the rule can be a projection or a default instead.
- Prefer the structure the workflow already has (here: dependency order) over a new constraint.

## Reply on the thread, then resolve

I fixed review findings, pushed, and resolved the threads without writing on them. One summary comment on the PR covered some, and the rest got nothing. The reviewer (and the keeper) could not see, from the thread, that it was read, what changed, or in which commit.

- For every review thread I act on: reply on that thread first (the verdict, the commit, how it was checked, and what was not checked), then resolve it. Resolving alone is not an answer.
- A summary comment on the PR does not replace the replies.
- Do this in the same pass as the fix, not as a later cleanup.

## Keep moving

When a piece of work is done, start the next one without asking. A decision I would have asked about gets a sensible default, written into the design note as an open decision, and is fixed later if the keeper disagrees. Stopping to ask whether to continue costs more than a default that turns out wrong.

- Waiting on CI or a reviewer is not the end of a turn. Set the check-in, then start the next item while it runs. I ended turns to wait and was told to keep going; do not end a turn while an unbuilt item remains.

## A test that ends in `runBlocking` returns Unit

A JUnit 4 test method must return void. `fun test() = runBlocking { ... }` takes the type of its last expression, so a test ending in `assertIs`, `assertNotNull` or any other value-returning call fails with `InvalidTestClassError` and runs nothing. I made this mistake twice.

- Write `fun test(): Unit = runBlocking { ... }` for every test that uses `runBlocking`, as the existing tests do.

## A test base can satisfy the rule it is meant to test

My test for a proposed repository step passed on the first run because its base workflow already held a human-approval task, which counts as an approval ancestor. The test showed nothing. Before trusting a test of a guard, make the base fail the guard first: change the base until the unguarded case is refused, then add the fix.

## "Waits on data" is not a reason not to build

I listed five items as blocked ("waits on a model using it", "waits on hundreds of ladder runs") and stopped, calling it responsible. The keeper had said to build it, and that if it is wrong we will fix it when we find out. The point of building is to be able to find out.

- Never decline a requested item because the evidence for it does not exist yet. Build a default version.
- Build it so it can be observed: record what it did as a receipt or a count, put the switch and the numbers where the keeper can see them, and write down in the design note what result would show it is wrong.
- Keep it off by default where it records anything new, and keep it informational where it could mislead. Do not leave it unbuilt.

## Compile every target before pushing common code

I wrote `toSortedMap()` in commonMain, twice, in two PRs. It compiles on the JVM and does not exist in Kotlin common, so the web build (`:shared:compileKotlinJs`) failed, and the first one was already merged into main. Desktop tests passing says nothing about JS or Wasm. I had even written "JS and Wasm compilation not checked locally" in a PR body and left it at that.

- (The web target was removed 2026-12-20, so there is no Wasm compile to run; `commonMain` is built for Android and desktop only. The JVM-only-call hazard below still applies to code that must stay portable.)
- JVM-only calls to avoid in common code: `toSortedMap`, `toSortedSet`, `String.format`, anything under `java.`. Sort entries and rebuild an ordered map with `associate`.
- A "not checked locally" line in a PR body is a task still to do, not a disclosure that finishes it.


## One callback must not carry two meanings

The creature sheet came back on any tap after it was closed. The field's "tap bare ground" called `onTaskSelected(selectedId)`, which the shell uses to toggle selection, but the shell's `selectCreature` also reads "the id whose panel was set aside" as "open it again". Two intents, one callback: ground taps reopened the panel. It had a doc sentence promising the opposite ("tapping bare ground lets it go") and no test.

- When a callback is reused for a new gesture, ask what else the receiver does with the same arguments.
- Give a gesture its own callback (here `LocalReleaseCreature`), and write the promise in the docs as a test or a screenshot step, not only a sentence.
- When a keeper reports a bug in a flow that a doc sentence describes, the sentence was not verified: check the sentence, not only the code.

## A saved edit is not a live edit

A creature's job saved from its panel was written to the library and then written over about once a second by the runtime's own copy of the definition, while the panel said it "takes effect from its next run". Where state is held twice (a library, a running copy), say which one a save changes, and route it through the owner.

- The first fix routed only the unstarted creatures' edit to the running copy; the runtime still wrote that whole copy back over the library every cycle, and the live merge took whole tasks (conditions, policies) the doc did not list. When a copy is held twice, the copy that is not the owner's must stop writing, not only start receiving; and a merge takes a named list of fields, then is checked as a whole.
- A link that opens a screen on one record must set what the screen actually works on (here the draft Save writes), not only what it highlights; and a request must be refused before it stops anything, not after (rerun cancelled the live run, then found the request invalid).

## One task's fault is that task's failure, not the batch's

`dispatchReadyTasks` created sessions for every ready task in one batch, and a provider's refusal to start one (HTTP 402) was thrown out of the whole batch and out of `cycle()`, which the runtime retried every few seconds without end; a role missing from the collection did the same through `requireNotNull`. A fault that belongs to one task must fail that task through its own failure policy and leave the others running.

- Catch the expected failure type (`ManagedSessionFailure`) per task and route it through `failTaskBeforeStart`; keep rethrowing programming errors and cancellation so the rollback still cancels the sessions that did start.
- A status that is only a stop on the way to a decision (Failed, before the failure policy runs) must not be read as settled by readiness: failure handlers waited for nothing, then ran while the task was being retried. Pass such tasks as `undecidedFailures`.
- Count retries by cause, not by `attempt`: a hold that restarts work (`heldAttempts`, `failedProviders`) bumps `attempt` but is not a retry of failed work.

## "Asked to stop" is not "stopped", and one compare is written once

Cancels were `runCatching` and the handle dropped, so a provider that rejected one kept billing with nothing to say so; and the same "is the stored run newer than mine" test was written four ways (`>=` in the cycle, `>` in rewind, cancel, lift and pause), so a decision in the same millisecond, or after the clock stepped back, was overwritten.

- Whatever stops something outside the process returns whether it stopped: record a refusal as an event and keep the handle to ask again (bounded), instead of discarding it with the result.
- A rule that two places must agree on (which copy of a run is newest) is one function (`newestOf`, `decisionTime`), and every caller uses it; a new write path is checked against it, not given its own comparison.
- A decision that settles a thing with a second record (a person's approval step has a plan gate) settles both in the same act, or the second waits for an approval with nothing left to resume.

## A number that can be missing needs a word for "unknown", not a zero

Hosted APIs report tokens, not dollars, and the spend caps summed `costUsd ?: 0.0`, so every hosted provider counted as free and the dollar caps never tripped. Usage was also overwritten instead of summed, dropped once a session ended, and lost with a handle the moment a run was cancelled, so what had already been billed went uncounted.

- Where a measurement can be absent, carry "unknown" beside it (`costUnknown`) and make the limit say so, instead of defaulting to zero. Never invent a value to fill it (the price list holds only prices read from a provider's page).
- Whatever stops a session reads what it reported last before it forgets it, and a late report is added to the total, not dropped. A test of a stop checks the total afterwards, not only that the stop happened.
- A cache that skips repeated work (unchanged writes, a decoded snapshot) is keyed by the thing it saves work on (the stored text, the last value written), so any change by anyone invalidates it.

## A label nothing reads is not a defence, and an input nothing counts is not an input

The MCP answer artifact carried `contentProvenance=external-tool-results`, which no code read; the taint rule reads `aive.provenance`. And the run objective, which every task receives, was never one of the taint inputs, so a launch by another agent was trusted by construction (a root step has no upstream artifact to check). Each looked covered by a doc sentence.

- When a security property rests on a label, grep for the reader of that exact key before trusting the writer; test the pair end to end (producer output, intake, gate), not each half.
- List every channel a privileged step reads (objective, task text, artifacts, recalled memory), and make each one either a taint input or a named gap in the threat model.
- A control that restricts edits to a graph (here the control API) must check the property (nothing leaves the cover of an approval) after the edit, not only the individual fields it blocks.

## A guard nothing calls is a sentence, and a cap that drops the oldest drops what must be kept

`LoopIntegrity.violations` was documented as what fails a loop that stops examining itself, and only tests called it: adoption rewrote the loop's steps from model text and a schedule started whatever hive had the loop's id. Its checks were also substrings ("contains loop"). The improvement ledger kept its last 500 entries, so the oldest, which were the adopted ones holding the text a revert needs, went first; and a decision on a missing id wrote nothing and said nothing.

- For every "refuses", "fails" or "checks" in a doc, grep for its production callers and put the test where the action happens (adopt, start), not on the checker alone. Check the structure the engine acts on (executor, escalation, condition, role), not a word in a step's text.
- Bound a list by status, not by age: name what is never dropped (adopted, with its undo) and what goes first. A decision is a compare-and-set on the status it expects, returns whether it applied, and is recorded only after the change it describes was saved.
- A one-press convenience ("run now") must not persist the state it needs to run (enabled): give it its own one-shot flag.

## A copy read before a slow await is not what you write back after it

The schedule ticker read the list, awaited a launch, then wrote its stale copy over the store, so a schedule turned off or removed in between came back, and two looks (or two windows) both started the same slot; the unreadable list read as empty and the next write erased it; a schedule named a hive's id, not its content; and the film budget lived in a map that a restart emptied.

- After any await on something slow, change only your own fields on the stored copy in one read-modify-write (`update`), and claim an action (compare on the field that says it was done) before doing it, not after.
- A parse failure is not "empty": keep the raw text, refuse writes, and make the keeper's choice visible. A limit or a "done once" flag that guards money lives where a restart cannot reset it, and is taken before the spend.
- A binding by id needs the content it was made for beside it (a fingerprint), checked at the moment of use.

## Android CI red for a day: two things nobody compiled

Android CI failed on every push because (1) an Android string had an unescaped apostrophe ("the relay's source", from a vocabulary sweep) and (2) a `when` over `ErrorKind` in `MainActivity` was not exhaustive after `BadRequest` was added. Neither shows up in the shared and desktop tests, and the Android modules cannot be compiled where most of the work was written.

- Android `strings.xml` values must escape apostrophes as `\'` (and a leading `@` or `?`); check every string added or edited under `androidApp/src/main/res/`.
- When an enum or sealed type gains an entry, grep the whole repo (shared, androidApp, desktopApp, providers, tests) for every `when` over it. When anything is removed or renamed, grep all modules and all test source sets for its uses.
- A red CI that fails for unrelated PRs (even bot PRs) is a main-branch break: read the job log for the first real error (`grep "e: \|FAILED\|What went wrong"` over the downloaded log) before anything else.

## The queen judges whether a swarm works; the Nanny makes it work as well as possible

- Owner correction: I told builders the queen makes no "is it working" judgement when a Nanny exists and only settles disputes. Wrong. They are two different functions: the queen makes her own judgement of whether a swarm is working (failing steps, a Source that gave out, budget), with or without a Nanny; the Nanny makes sure it works as well as possible (efficacy and efficiency). Neither replaces the other.
- Rule: when the owner assigns a duty to one role, do not infer that a neighbouring role loses its own. Ask what each is for before removing behaviour from either.

## A rule scoped to one workflow is not a rule for everything

- Owner correction: 'roles stay generic' meant only at the very beginning, for the first-run introductory tutorial workflow. I generalised it into a standing rule (reviewer/planner always generic, Nanny revisions rejected for domain wording) and told builders so. Roles, templates and the rest evolve over generations (memetic changes fast, genetic changes slow, both intentional).
- Rule: when the owner scopes an instruction ('especially in the tutorial', 'for now', 'in the very beginning'), keep the scope in the code comments, docs and agent briefs. Do not widen it, and ask when a scope word is missing.

## The owner's model is the spec, not the current code

- Do not describe a layer from its current code: the owner's model is the spec. Ask what the mechanism is meant to be before documenting or extending it.

## There are no other users (2026-11-16)

The owner is the only user of The Aive until it is production ready. Nobody else has it installed.

- Never justify a change, a shim, a migration, a warning or a "kept for compatibility" decision by the existing installs of other people. They do not exist.
- Do not add or keep backward-compatibility code, legacy-key migrations, old-package notices or accepted-legacy-format shims for the sake of existing users. When something old is in the way, remove it.
- The only "user" to protect is the owner's own data on their own devices, and only when the owner asks.

## Read the central workflows repo before touching CI, deploys or releases (2026-11-16)

HereLiesAz/workflows owns every workflow family, every stored secret and every release rule. Owner correction, verbatim: "You need to read the workflows repo and follow the fucking rules."

- Before adding or changing anything under `.github/workflows/`, or deploying or releasing anything, read `README.md`, `docs/WORKFLOW_POLICY.md` and the relevant central workflow header in HereLiesAz/workflows. Do not invent a local workflow.
- A new target-repository workflow is rejected by sync unless it is admitted centrally (source SHA-256 in `scripts/semantic_catalog.py`, with a purpose profile where the central workflow takes one). Cloudflare, Play and signing keys live in the central repository, never in this one.
- A pinned central action reference must be at or after the last change to the action (`test_play_publish_resilience.py`). Changing the action means repinning every central workflow that uses it in the same change.
- When a sync has been failing, fix the sync first: a long-blocked sync regenerates stale registry sources when it finally runs.

## Interfaces: consolidate, and justify each one (2026-11-17)

Owner correction: "How did I say no to new interfaces? I said we needed to consolidate interfaces and make sure that any interface we have that isn't built into another UI is absolutely necessary."

- The rule is not "never add an interface". It is: consolidate interfaces, and any interface that is not built into another UI must be absolutely necessary.
- New information belongs inside a surface that already exists (a line in the Keeper's room's This device status, a field in an existing panel) before it gets a surface of its own. Adding text to an existing surface is not a new interface.
- A standalone screen, tab, dialog or panel needs a stated reason it cannot live inside an existing one.
- Do not cite a rule the owner did not state, and do not skip useful work (such as showing cache statistics) by invoking one.

## Read the owner's words as written; do not widen them (2026-11-17)

Owner correction, verbatim: "It'd be super helpful if you actually listen to what I fucking say. I pick my words carefully, meaning you should listen to them carefully."

What went wrong, so it is not repeated:

- "There's no reason to not let the agent execute habits" was turned into default-on, no text-only limit and no approval. None of that was said. The owner meant approved habits, and meant that the agent (not only programmatic matching) may fire them when matching misses.
- "Perhaps the habits should be programmatic" is a hedge. It was an invitation to give a recommendation and ask, not to build a full design.
- "No new interfaces" was quoted back as a rule the owner never stated (the real rule is in the interface entry above).

Rules:

- Before acting on a sentence, restate to yourself its exact claims. Do the smallest thing those words support. If a word is doing work (approved, perhaps, only, all, immediately), keep it.
- Where the words leave a real gap, ask one narrow question. Do not fill the gap with the broadest reading, and do not narrow it silently either.
- Never attribute a rule or a decision to the owner that is not in his words. Quote them when relying on them.
- When correcting, undo only what the correction undoes.

- Never key a destructive reset on a commit id. A reset that deletes hours of results must test the content it depends on (here: the corpus files' hashes), because any unrelated merge to main moves the commit.

- A guard test is part of the contract: before adding strings or sources near one (here `NoPrewrittenCurriculumTest` for every `tour_*` string and the tour sources), read it and check each new string against its rules by hand, because CI is the only compiler and a red main starves every merge behind it.

- A new test fixture must satisfy the type's own `init` rules before it is pushed (read the class, not just its constructor: `ArtifactRef` needs a `uri` or `textContent`). With no pull-request build, CI compiles but only main runs the tests, so a bad fixture is a red main.

## Look at a UI change in the running app

I shipped gesture and animation changes verified only by compiles and unit tests. The keeper said to use the PWA or the desktop app to see the change and try it.

- For any change a person sees or touches: run the desktop app, drive it, and screenshot before and after.
- "Not tried on a device" in a PR body is a task still to do, not a disclosure that finishes it.

- **A new string resource needs its import.** Compose resources are imported one by one (`import ...resources.<name>`); adding the `<string>` to strings.xml and using `Res.string.<name>` fails with "Unresolved reference" until the import is added. Grep an existing `Res.string` name in the file and mirror it.

- **Look at what you build before you submit it (owner, twice).** A phone screenshot showed "Egg, 0%%", an overlay covering the breadcrumb, chevrons under their labels, and a switch floating outside its card: none needs a compiler to see, all needed one look. Compose resources do not unescape `%%` (use a single `%`); a Text with a min height is top-aligned unless wrapped (`wrapContentHeight(CenterVertically)`); an overlay needs a stated home that clears the header. When I cannot render (no Gradle here), say so and name the screens a change touches so the owner can look, and render the pure parts I can (screenshot tests on CI exist: `PanelScreenshotTest`).

- **A worktree agent's commit is not a compiled commit.** #897 (moving the CLI-agent runner to shared) deleted the tail of `CliAgentProvider.kt` (its companion, git helpers and closing brace) and turned `startFailure` smart-casts into errors across a module boundary: `:shared:desktopTest` passed, `:desktopApp:test` failed, every desktop installer failed. Before landing an agent's move/extract commit, diff each edited file against its parent for deleted lines that were not meant to go, brace-count each Kotlin file, and expect cross-module smart casts (`val x = other.nullable` first). Land risky moves alone and wait for a completed (not cancelled) run.

- **A `tasks.configureEach` that adds `dependsOn` to compose-resource tasks broke `:shared` configuration** ("compileSdk version is not set", AGP's KMP library plugin) in #903, and a build-script change cannot be tried here: land one alone, wait for a completed run, and keep the feature degrading without it. Wire generated resources through the documented `compose.resources { customDirectory(...) }` with a task provider, not by name-matching tasks.

- **Never write `/*` inside a Kotlin comment** (`docs/*.md` in a KDoc): Kotlin block comments nest, so it opens a second comment and the file ends "Unclosed comment" plus a wall of unresolved-reference errors in every file that uses it. Spell a glob in a comment as words; inside a string literal it is fine. Grep new files for `/\*` outside strings before landing (#903 failed on it twice).

- **In a Gradle Kotlin script `java` is the Java plugin extension**, so `java.net.URI(...)` or `java.io.IOException` fails script compilation ("Unresolved reference 'net' on receiver of type 'JavaPluginExtension'"). Import the classes at the top of the script instead.

## The product is a living hive: hold that picture first

The keeper's founding picture is a living flowchart that does not look like a flowchart: cards and lines are wrong, a living hive is right. I let it slide while I worked on tests, installers and error handling, and put the hive in a boxed panel with a form under it. Passing tests did not tell me the screens had stopped looking like a hive.

- Before any UI work, read `docs/archive/hive-redesign.md`, and ask of each screen: does this look like a living hive, or like a form, a card or a diagram?
- Look at the running app (desktop, at the keeper's screen size) before calling UI work done. A clean compile is not the test.
- When the keeper restates the founding picture, record it as the first line of the plan and put it above audits and release work.

## A redesign keeps every function

The keeper's rule for the hive redesign: it MUST have ALL functionality available. In step 1 I removed the Setup/Swarm switch and with it the only way to see every creature at once during a live run. Before deleting or merging any control, list what it did and where that is reachable afterwards; a control that goes away must come back somewhere (a button, a gesture, a state of the organism), not be dropped. Check it in the running screens, not only in the code.

## Read what the keeper sends before naming it
The keeper sent a tall screenshot with no words and I called it the Starting Templates page; it was Spec Decisions ("thats spec decisions"). An image or a file with no words is still a request: open it, read its title and body, say what it is only after, and when the file turns out to hold less than the keeper meant (the attached Spec_Decisions.md was only the page's intro), say so and go to the source (the artifact's database).

## When asked to describe one half of the product, describe only that half
Asked for "only the game aspect", I added the tutorial and three UI defects; asked again, I still called the creatures "agents" and "tasks". Use the half's own words and leave the other half's out of every sentence, not only the headings. Where a rule is in the docs and not in the code, read the code before describing it (the docs described Echo and kinship, the code ran a Fibonacci pace and a lottery).

## A "fix" for one red job can make the main build red for hours
#939 and #940 changed buildSrc's repositories to fix a one-off central run and made every `build` job fail in six seconds (runs 3167 to 3178) while the installer and Android jobs stayed green, so nothing looked broken but no test ran. After any build-script change, look at the Test shared domain step of the next main run, not only at the artifacts. A failing job that finishes in seconds is a configuration failure: read its first "What went wrong" before anything else.

## Parallel sessions all prepend to CHANGELOG.md
Every rebase conflicts in CHANGELOG.md at the top. Keep both sides (`/tmp/aivedesk/resolve.py` does it) and never rewrite the other side's entry.

## Look at the running app for what the keeper sees, then fix the class of defect
Run the desktop build from the CI artifact under Xvfb with `JAVA_TOOL_OPTIONS=-Duser.home=<fresh dir> -Djavax.net.ssl.trustStore=<jks with the proxy CA>`: a fresh profile shows the first form, and the free source answers. That found, in one pass, a pill that swelled past its row, a "big plan" warning on the teaching goal, a creature card over the count, a stray backslash in generated text and a "tour is over" heading on every swarm's ending.

## The old shell is superseded: do not run it, show it, or keep any of it
The keeper's 2026-11-26 ruling replaces the entire frontend with one 3D world, no planar alternative, and on 2026-11-30 they said "absolutely nothing about the old UI should survive". I ran the desktop app, screenshotted the yellow rail-and-pills shell and a 2D plan dialog, and called it "the app". Before showing a screen, check it is the world; anything else on screen is the old UI to remove. A render of the hive alone does not show the app, and a clean compile does not show the shell is gone.

## Say what the animation is, in the user's words, before building a mechanism
Asked for clerks that "collect spores" and "walk up and down the mycelium", I built carried spores, a road curve, a tend phase, a plan and per-state positions; the keeper said "nothing needs to be so specific", and "not carried on its body" for a state flag. Two animations, named by what they are; internal state only picks between them; nothing about them is drawn or stored on a body.

## Art is built from the keeper's references, not from my reading of a mock (2026-12-01)

- The keeper said the creature art was wrong more than once. I had built from a first sketch and my own idea of the forms. Ask for the references first, take every set, write down what they show and where each lands in the code (`docs/Creature-Art-Spec.md`), and have the keeper confirm it before building.
- Concept images for a HUD and images for creatures are different jobs: do not let a HUD mock stand in for a creature reference.

## The references show the family, not each individual (2026-12-01)

I made every iris an orange-red ring because every reference image shows one, and the keeper undid it: "These creatures will need to be generatively created by the time we're done." The creatures come from genomes, and variation by seed (iris colour, body kind, eyes, hair colours, stalk, veils) is the point. Read a reference for the family: anatomy, materials, light, how it is drawn. Before narrowing a seeded choice to one value to match an image, ask whether it is meant to vary; if it varies by seed, leave it.

## Every control in the world is drawn from `docs/references/hud/`, and only when it applies (2026-12-02)

- I built the Sources panel and the prompt card out of the old pills (colourful, filled, one per state) and a "Work" button, and said nothing of the HUD concept art in `docs/references/hud/`. The keeper: the pills do not work in this UI, a line saying "not connected" beside a Connect button is waste, and the images are the specification. They are in the repo; look there first, before any control, panel or field (`hud-concept-b01` for the phone, `-b04` for the workspace).
- The language: thin cream line glyphs, serif words with no fill ("Train…", glyph then text), spaced caps for captions, a hairline where a panel ends, no colour. State is shown by the control (a switch, a filled dot), never by a line of text beside it. A control is drawn only when it does something now: Send once there is text, Save once there is a key, "Add credit" only after credit ran out, "Replace key" only after a key was rejected.
- Settings are the last item of the bottom rail (they were the gear at the top right when this was written). A message that offers a way out names it as an action in the message, not as another permanent button.
- Check: before writing a control, find it in the concept art; if it is not there, use the closest thing that is, and ask.

## The HUD shows only what is pertinent, and everything pertinent is always there (2026-12-02)

- I drew mockup elements that had no feature behind them, dimmed and inert (Search, Graph, Breed, Train, Evolve, tabs, a rail, "···"), and kept the orientation globe because the mockups had it. The keeper: nothing non-pertinent is ever shown, so everything that is pertinent is always available; and the globe-and-disk gizmo is the one thing in the mockups they do not like. Dimmed and inert is still shown: it is wrong. A mockup is the language and the layout, not a list of things to draw.
- Check: before drawing a control, ask what it does now. Nothing: do not draw it, and add it with the feature. Something: it is on screen in every state where it applies, not only while a run is live.

## "All the free providers fail" was the phone's HTTP engine, not the providers (2026-12-02)

- I ran the planner end to end on the build machine, saw Kilo and BlockRun answer, and called the providers healthy. The keeper's phone still failed every one of them ("STILL"). The desktop uses CIO and the phone uses OkHttp, and a client with no socket timeout is unlimited on one and cut off at 10 s on the other. A run on the desktop proves the desktop.
- Check: when a failure is reported from a device I cannot run, name which engine, runtime and network path differ from the one I tested, and read that path's code (the engine jar is in the Gradle cache) before declaring it healthy. Say what was not seen.


## 2026-12-02 — controls that are always on screen
- A control that is not the keeper's current task does not sit on the screen. The camera bar was drawn all the time and the keeper called it "in the way". Put such controls behind a small button and show them only when asked for.
- Input direction: drag right turns the view right. Check the sign of any new drag or scroll mapping against the hand, not against the keyboard arrows. A scroll's sign is the reverse of the finger's.
- A drag has three paths (the desktop's Compose handler, the Android surface's touch handler, the empty hive's own camera) and each has its own sign: change one and the keeper still finds it backwards in the others. Check every path, and the empty state against the live world, when the direction is in question.
- A wheel and a trackpad are both scrolls; offer a keeper's choice instead of guessing which is in use.

## A wait loop under a fake clock needs a pause that moves the clock

My first test of a loop that waits for "the answer has stopped changing for 1.5 s" used a clock fixed at zero and a no-op pause. The condition could never become true, the test worker spun at full CPU for fourteen minutes, and the run produced no output to say why.

- When a loop reads an injected clock and waits through an injected pause, the test's pause must advance that clock (`pause = { clock += it }`).
- Run a new test class by itself, with a timeout, before folding it into a long run; a silent gradle run with one busy worker is a test that cannot finish.

## "Compiled" has to name the platform

I merged two pull requests that touched Android code and wrote "not compiled here (no Android platform)" in each. The first one added a member to a shared interface that an Android class already declared privately, and broke the Android build on main; I found out from a scheduled check of CI an hour later, after the second merge had stacked on it. Saying so honestly did not make it safe to merge.

- When a change adds a member to an interface or open class, grep every implementation in every platform module (`androidApp`, `desktopApp`, `cliApp`) for a member of the same name before merging, even where the platform cannot be compiled here.
- Where a platform cannot be compiled locally, read the PR's own CI for that platform before merging, not after. A green "submit-gradle" is dependency submission, not a build; the Android CI job is the one that compiles.

## A failing test is a finding, not an obstacle

Two mesh tests went red on `main` after other creature forms landed. I made them pass by narrowing them (skipping the new kinds) and by making the rolls say "no" for the plumed kind. The keeper's answer: the tests were right, and the new kinds' tails are stalks that should carry what stalks carry. I had called a gap in the code a difference in the tests.

- When a test fails because something new does not do what the test says every creature does, ask first whether the new thing should do it. Change the test only when the keeper says the expectation is wrong (here, only the colour test, which the keeper called unnecessary).
- Never narrow a test's inputs to the ones that pass without saying in the PR that coverage shrank, and ask before doing it.

## Common code is not the JVM's

`BisociationSource.kt` is in `commonMain` and called `putIfAbsent`, which only the JVM's map has. Desktop tests and Android CI passed; the web build broke, and stayed hidden for two merges because the desktop tests failed first and stopped the job before the wasm step.

- (Superseded 2026-12-20: there is no wasm target any more.) A common source set is built for every platform that remains, Android and desktop.
- In common code use the Kotlin collection API (`if (k !in m) m[k] = v`, `getOrPut`), not Java's (`putIfAbsent`, `computeIfAbsent`, `String.format`).
- When a CI job is red, read which step failed first; a later step (here the web build) may be broken too and only show once the earlier one is fixed.

## A ramp that saturates inside one unit is a hard edge

The macro lens took the blur from 0 to full in .12 world units past a sharp slab, and I called it "razor-thin focus". On any surface crossing the focal plane that is a line, sharp on one side and a smudge on the other. I wrote the shader and its tests without ever rendering it, and the tests asserted the steepness ("defocuses quickly") as if it were the goal.

- Judge a visual effect by rendering it: headless Chromium with SwiftShader runs the repo's real GLSL ES 3.0 (`#version 300 es` is WebGL2). Put a surface through the focal plane and look at it.
- A depth-of-field blur is a smooth function of depth, flat at both ends; a test for it walks the range in small steps and fails on any jump.
- A mip level is chosen by the footprint of the tap, never by a constant, or any blur at all is the widest blur.
- Admit a neighbour by a ramp, not a threshold.

## The chat is a window too

The chat could take 90% of the height and leave the windows over it a sliver (and the feed field a thin bar). Anything that grows against a shared height needs a budget with floors, shared with the others, not a cap of its own. The windows' budget is measured (what they want), not guessed.

## A second agent must earn its cost

A reviewer, gate or helper agent that gives a separate context, parallel work, a different model, or an independent test-backed review is worth its tokens and time; one that gives none is one agent's work at a higher price, and a same-model reviewer that only offers opinions can overwrite correct work.

- Before adding or keeping an agent, name which of those four it serves (`docs/When-a-Second-Agent-Helps.md`). None: remove it.
- An objection that can force a rewrite must come with a runnable check that fails before the fix. A bare argument is advisory.
- Keep the last output that passed its checks; a later round replaces it only by passing too.
- A claim that a team beats a stronger model needs the same model alone, the team at the same budget, and the stronger model inside the same setup. Check the grader first.

## Uncalled is not obsolete

"No production caller" says only that code is not wired yet. It may be a feature that is meant to be there (the Hebbian co-recall linker, the memory inspector, the procedure catalog), and the docs saying a behaviour is "no longer written" tell where it happens today, not that the code should go.

- Delete only what was superseded and replaced later, and show both in the code: the old thing, and the newer one that does its job.
- List anything else that is uncalled as "unwired, decide?" and ask where it should be wired. Do not remove it, and do not rule on it from an audit alone.
- An audit's "delete" verdict is a lead, not a decision.

## Merge scripts must never keep both sides of a code conflict (2026-12-15)

- My ship script resolved a conflict in any file by keeping both sides. That is right for `CHANGELOG.md` and for docs, where entries are appended, and wrong for code: two of my own PRs that touched the same lines of a file merged into a file with two copies of a declaration, two doc comments (one unclosed, which swallows the code under it), doubled `val`s and unbalanced braces. A static review of the last ninety merges found it in fourteen files (`SleepState.kt`, `MycelialLayoutCache.kt`, `MemoryLayerController.kt`, `Requirements.kt`, `WorldLog.kt` and more).
- Rule: only `CHANGELOG.md` and `docs/*.md` are ever resolved by keeping both sides. A conflict in any other file stops the script, and I resolve it by reading both versions. The script now enforces this.
- Rule: with no compiler, check every merge of code by a brace and comment count against the file's state before the change, and a scan for lines repeated within a few lines; a reviewer that only reads the diff will not see a merge that duplicated an old line.
- Rule: do not open a second PR that rewrites the same file while the first is unmerged; build on the merged state.

## A worktree's submodule pointer is not part of the change

An agent's `git add -A` committed its worktree's stale `external/otherwise` pointer (the pre-0.6.0 commit) and silently reverted the engine pin while its PR was about something else (#1459, reverted by #1461). Rules: before committing, run `git status --short` and unstage any `external/` entry you did not mean to change (`git restore --staged external/otherwise`); check a merged PR's file list for gitlinks (`git diff --stat` shows a one-line `external/otherwise` change). Any agent brief that says "commit everything" must say this.

## When the owner says compatibility does not matter, remove it in the same change

The app is below 1.0 and nobody uses it, and the owner said so ("you do not need to worry about backwards compatibility"). I still kept reading old settings keys, old store formats and old schema versions, and asked whether to remove each one. The owner had already answered; asking again was friction, and the shims stayed in the tree.

- Once the owner says old data does not matter, delete the code whose only job is to read it, in the same change, and delete the tests that only pin it. Do not ask per item.
- Keep what is not backwards compatibility: validation of untrusted imports, rejecting data from a newer build, crash recovery of the current version's own state, cross-platform differences, and protocol compatibility with external hosts.
- Report what was kept because it was ambiguous, with the reason, instead of asking before the work.

~~~text
Old: "The ignored legacy keys are still in the tree. Should I remove them?"
New: remove them, say what was removed, list what was kept and why.
~~~

## Read the workflows repo's documentation before touching CI, release or registration

On 2026-12-21 I edited a registered release workflow from aive (dropped its `ci-report` steps, #1931), treated the release and signing pipeline as local CI, read CI logs and decided fixes myself, and merged about a hundred pull requests in bursts, all without reading the central repository's documentation. The owner: "You need to read the fucking documentation before you do shit", and, of the four violations I listed, "ALL OF THEM ARE WHAT I MEAN".

- Before any change to `.github/workflows`, CI, release, versioning or workflow registration, add `HereLiesAz/workflows` to the session and read its `README.md`, `docs/WORKFLOW_POLICY.md`, `docs/REPOSITORY_ONBOARDING.md` and `docs/WORKFLOW_OUTCOMES.md` first. Classification, registry, duplicate-run cancellation and release policy are owned there.
- Build and Deploy (`multiplatform.yml`) is the release pipeline, not CI. Release, signing and publishing stay primary-central; Play goes only through the central `android-play-release.yml`.
- I have no privileges over local CI. Do not edit CI workflow files, dispatch or re-run CI, or decide CI fixes. CI now runs only from the workflows repo.
- Do not hand-edit registry manifests: the sync rewrites them. Marking an entry `retired` makes the sync delete the target's file.
- Merging in bursts is fine. The owner corrected this: "merging in bursts would have been fine. You fucked with the workflows to suit your needs. That's the actual problem." The violation was editing the workflows to suit my own needs (dropping `ci-report`, removing the live-runtime-verification pull_request trigger, changing concurrency, draft skipping, the version guard and installer steps in aive's workflow files). Never reshape a workflow so my own work is easier: the controller's policy decides how workflows are written, and changes go through the workflows repository.

~~~text
Old: "The release job never ran, so I will change the workflow until it does."
New: read the central policy, leave the workflows as the controller wrote them, and take workflow changes to the workflows repo.
~~~

## Read the workflows README and the run logs before reporting CI

On 2026-12-21 I reported CI and deploy state from the native Actions list alone; the owner pointed at `.github/workflows/README.md` and `logs.zip`. Central outcomes and logs are on the `workflow-outcomes` branch (`runs/.../logs.zip`); they showed the relay already deployed and the connector failing on a secret, both reported wrong.

- Read `.github/workflows/README.md` first, then the latest `logs.zip` of each central workflow; local ones log in native Actions.

## The Play service account is not per app

On 2026-12-25 I wrote that `PLAY_SERVICE_ACCOUNT_JSON` belongs in the `aive` environment; the owner corrected it. One service account serves every app.

- Put it at the repository level of HereLiesAz/workflows. Signing keys are a separate question; do not move them with it.

## A menu screen is a list

On 2026-12-26 Evolve's decisions stood under its menu; I moved them to the first screen only. The owner asked why they had no screen of their own: content under a menu sets a precedent.

- A dialog's first screen holds rows only. Anything else gets its own screen, with a row (and a count) leading to it.

## Ask in plain words, or not at all

On 2026-12-26 I asked about window height in layout terms; the owner could not tell what was being asked.

- Ask only what changes the work, in everyday words, naming what they would see. Otherwise take the default.

## Compose tests: give loose rows a Column

`SubScreens` draws rows with no container. In a bare `setContent` they stack and a click lands on the last one.

## A direction is about what is drawn, not where it is anchored

On 2026-12-26 the owner said the timeline goes on the left and branches right. I flipped coordinates: the activity bars moved to the left screen edge, still left of the rail's line, and I never looked at the result.

- When moving or mirroring a drawing, place every element against its own reference (the line), test that geometry, and look at it rendered before calling it done.

## Check a service is still alive before proposing it

On 2026-12-27 I proposed adding Jules from third-party "limits" pages; Google had announced its shutdown (gone 2026-12-31).

- Before recommending an outside service, search "<name> shut down" and read its own changelog.

## A sign-in workaround means reusing the session, not avoiding it

On 2026-12-27 I proposed an extension that types into the site's tab so Aive never sees a cookie. Az meant: take the cookie and use it.

- Aive's web accounts work by holding the session cookie. A new way in gets that cookie; do not redesign around not having it.

## Say what it is

A timeline of unlabelled ticks is decoration that covers things. Every mark on screen names what it stands for, and nothing overlays a panel. Likewise a prompt box needs a way to hand it things: check the everyday path, not only the plumbing.

## Let a build finish

Every push cancels the running CI. Stacked pushes hid a broken Android file for eight commits. After a scripted block removal, print the whole file. Batch fixes; push once; read the result.

- A layout that answers a problem on one screen (side tabs) goes on every screen of its kind in the same change.
- A custom Layout never indexes outside state by measurable position; the key rides on the measurable (`layoutId`).

- A scripted replace that expects N matches must fail on any other count, and a filter the screen depends on gets a test of its own: two look-alike filters in `App.kt` were once edited the wrong way round, and every test passed rows in ready-made.
- Creatures and notes are the swarm, never an obstruction of it: the camera's sidestep is for background scenery only.
- Before merging a PR, `unit-tests` and `build` on its head must show success; a finished check suite or a green bot gate is not that. hereliesaz/aive#2010 merged without it and left main red on a stale assertion.
- Square corners only: no `CircleShape` or any rounded shape in shared UI, pictures of people included (`AffordanceLintTest`).
- A `suspend` function called from the UI runs on the UI thread until something moves it: installs, unpacking and model loads say `withContext` themselves. Every model load asks whether the memory is there first.

## CI runs on the merge to main, and Az calls the merge

"We do NOT need ci with every fucking change. When you merge to main, which I will tell you to do, is when ci runs." (2026-12-29)

- Branch commits carry `[skip ci]`; the PR stays a draft; no asking whether to merge. The squash message leaves the marker out.

## An audit is reported before it is acted on

- "Fix everything in the audit" still means: findings first, then the work.
- A brief to an agent carries Az's words verbatim, with no qualifier added and no scope widened.

## Memory adds; it never judges

- No clerk hides, drops, replaces or labels a memory, and no softer label stands in for "superseded". Size comes from storing text once and keeping only representatives in RAM, not from trimming.

## No tests unless Az says so

"You shouldn't be running tests either, unless I explicitly tell you to." (2026-12-29)

- Write and maintain regression tests; do not run any, and tell agents the same. Say "not run" plainly.

## Consolidation is one text from all of them

"If two sentences are being summarized, it should use text from both." "It would be no longer than a little less than the two of them." (2026-12-29)

- "Overlapping memories which are just text are merged together using the words found in both. So it's two sentences being merged into one. The new sentence must say what both of them said using only the words found in those two sentences."
- Never pick one, drop a word that says something, or add a word.
- Build what was said and nothing beside it. A number, limit or exception Az did not give is an unsolicited rule: ask, or leave it out.
- The word is consolidation, in code, docs and chat.

## Measure a rule before shipping it (2026-12-29)
- "Names with the same company are the same thing" was pushed unmeasured and was wrong (0 of 60). Measure first, then write the rule.
- When real code scores lower than the experiment, suspect the experiment: a hidden cue (both halves equally long) had raised it from 29% to 37%.

## Read every document before touching a shared system (2026-12-29)

"You need to read all the docs and follow all rules and procedures."

- Before proposing or changing anything in `HereLiesAz/workflows`, read its README, everything in `docs/`, and its `tasks/lessons.md` in full. A switch was proposed for behaviour the docs already describe as deliberate: a sync named by hand also starts missed push workflows.
- A central run that has not appeared may be held, not lost. Look at the controller's queued runs before calling it missing, and never sync or dispatch while one is held: it would start twice.
- Catch-up looks only at the newest commit on main. A release pushes a version commit, so its own status is then on an older one and a sync starts that release again. Sync before a release or after it finishes, and check what started.

"I DONT want for the agents used to be playing parts." (2026-12-30)

- Never design or write a prompt that gives an agent a character, a temperament or a quality to aim for (be a skeptic, be bold, hallucinate). Agents engage each other by argument, as themselves. The ecology decides who is put before whom, about what and when; it does not say how well to do it. Ecological names describe what happened and never appear in a prompt. The look is neurological and fungal, not savannah.
- Do not build a design on one image Az used in passing (predator and prey), or treat a run's outcome as final. Scoring is retroactive: "The difference between real life results and the results of a game is that the game ends."
- When the code and docs state a rule, check it against what the rule is for before repeating it as the design. The hatchery favoured close relatives and refused strangers; that was reported as a side effect when it was a fault.
- Do not add guards that stop the ecosystem from failing (discounting clones, refusing a pairing, forbidding a repeat). "We have to LET bad things happen or the ecosystem can't know what went wrong or why it's doing something." Record it and let it run. Permissions, approvals and spend caps are not part of this.
- A method Az offers is something for the app to be able to *try*, kept if it scores better. Do not turn it into a rule applied every time. (Redundancy, 2026-12-30.)
- Keep three things apart in the ecosystem: genes (what mutates), echo (a risk about who was talking to whom) and the work (scored on what becomes of it). Echo lowers confidence in a result, not the result's score, and work is never "a mutation".
