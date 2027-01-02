# Changelog

What changed in **The Aive**, for people who use it or build on it. Every merge to `main` ships a `MAJOR.MINOR.PATCH.BUILD` build (docs/VERSIONING.md), and all builds of one minor line share one GitHub Release.

This is a condensed log. The full earlier one, with every internal step, is in git history: `git show 161a7a3:CHANGELOG.md`.

## Late memories wait rather than vanish (2027-01-02)

- **Changed** an agent holds up to 64 recalled messages it could not be sent, not 8. They arrive with later prompts, oldest first, as many as one prompt holds, and the rest wait. Test written, not run.

## Releases are built in one place (2027-01-02)

- **Changed** the APK, the installers and the terminal programs are built and published by `HereLiesAz/workflows`, no longer by this repository. Each merge to `main` gets its own `MAJOR.MINOR.PATCH` release. Not yet run.
- **Changed** the build number starts again at 4950, above every released one, so installers keep counting upward.

## The terminal programs in Termux (2027-01-02)

- **Added** releases carry `aive` and `aive-cli` for Termux on a 64-bit ARM phone (`aive-cli-…-termux-aarch64.tar.gz`); `scripts/install-cli.sh` and the npm package install it. It runs on Termux's Java. The Rust programs build for Android; release 0.140.8.4906 carries the package; nobody has run it.
- **Changed** in Termux, programs the engine starts are also given `PREFIX` and `LD_PRELOAD`, without which scripts do not start there, CLI agents included. Test written, not run.
- **Fixed** an older Java already in Termux no longer stands in for Java 21: the installer fetches 21 and the program uses it. Test written, not run.

## Google sign-in in release builds (2027-01-01)

- **Added** release builds take the Desktop and Android client ids from the `aive` environment. Not tried.

## The installers read the `aive` environment (2027-01-01)

- **Fixed** Google's desktop secret, kept in the `aive` environment, did not reach the installers.

## The command question (2027-01-01)

- **Fixed** it did not say which hive "all from this role, this hive" meant. It names the hive now.
- **Fixed** an answer to a question that had timed out could land on a like one asked after it. Tests written, not run.

## Pairing the Claude connector (2027-01-01)

- **Fixed** the connector refused every pairing code as no longer valid: it could not reach the relay. Tests written, not run.
- **Changed** release installers for computers are given Google's desktop secret. Google sign-in is still off until the two client ids are set.

## On npm (2027-01-01)

- **Added** `npm install -g @hereliesaz/aive` installs the terminal programs (0.1.0). Not yet installed from there or run.

## Commands, asked first (2027-01-01)

- **Added** agents can run commands through one tool of the app's. You see each command whole and say no, once, or all from that role for this hive (never an Antagonist's). Model Sources that call tools, Claude Code and Codex have it; on a phone it runs in the hidden Termux runtime ([docs/Commands.md](docs/Commands.md)).
- **Changed** Codex's own shell is off, so everything it runs, reading a file included, waits for your yes. Where nobody can be asked it cannot run anything.
- **Fixed** a build that could not fetch Blood's guide tries again next time.
- **Changed** the core's interface is version 84. Tests written, not run; Kotlin not compiled.

## Joining from another computer (2027-01-01)

- **Fixed** a computer that reconnects at once is no longer turned away because its finished connection still counted. Tests not run, Kotlin not compiled.

## Blood's guide (2027-01-01)

- **Added** the Blood language's own guide for agents comes with the app, as its authors have it when the app is built. Command-line agents are told where it is and may use `blood` where you have installed it; as they are run today, only Codex can run commands. The app installs nothing. Tests not run, Kotlin not compiled.

## The Antagonist's choices, by name (2027-01-01)

- **Changed** Swarm › Antagonist shows High, Medium, Low and Standard, Aggressive, without the numbers behind them. Kotlin not compiled.

## Looked at on a screen (2027-01-01)

- The owner reports the on-screen checks done: Windows drawing, the world against the art references, large fonts and reduced motion.

## Veins (2027-01-01)

- **Added** each Source that feeds a creature now has a vein in the world: sparse, thin and red, coming in from outside, with the creatures it feeds at places along its branches and fainter vessels behind. The Source's name runs beside it.
- **Added** short bright pulses travel a vein while its Source feeds running work. A finished Source's vein stays, dim and still. Reduced motion shows no pulses.
- **Changed** the core's interface is version 82. Tests not run, Kotlin not compiled.


## The Store's keys come with the app (2027-01-01)

- **Changed** the keys of azphalt.store are built in, so a first visit cannot substitute others. Keys a device kept or accepted for it before are no longer read. A new key of the store arrives in an update of the app, and the Store screen says so.
- **Fixed** the store's key for proof of purchase no longer vouches for packages. Tests not run, Kotlin not compiled.

## The Antagonist's choices (2027-01-01)

- **Changed** Swarm › Antagonist offers two choices in place of three numbers. How often: High (one Antagonist to every 5 creatures, the default), Medium (6) or Low (7). Attempts each: Standard (2, the default) or Aggressive (3). What you had set before reads as the default.
- **Removed** the setting for takeovers each. It is one.
- **Changed** what the Antagonist and the queen are told about a takeover now states your attempts: "twice", or "thrice" with Aggressive. Nothing else in it changed.

## Google Drive (2027-01-01)

- **Added** Settings › Repositories › Google Drive: sign in with Google, and Settings › Memory can back up to the app's hidden folder in your Drive and restore from it. Memory sync can run through it too, on its switch. The app asks for that folder only. It shows in builds that are given a Google client id; none is yet ([setup](docs/Google-Drive.md)).
- **Changed** restoring from Drive brings in every device's backup that your passphrase opens.
- **Not built** Gemini through your Google account: Google would bill it to a Cloud project, not to your Gemini plan.

- **Changed** the core's interface is version 81. Tests not run, Kotlin not compiled.

## A guest scorer (2027-01-01)

- **Added** Swarm › Guest scorer, off until you turn it on: an agent also scores each ended swarm, good or poor with every creature in order. That is another request to a model, held to your hourly spend cap.
- **Added** its scores are shown beside the others (a creature's **Guest score**, and each swarm in Past hives) and added to none of them. The queen reads them in her planning, apart from her own. The only score it gets is the one you may give its scoring in Past hives.
- **Changed** the core's interface is version 79. Tests not run, Kotlin not compiled.

## Thinking stays live while a model uses tools (2027-01-01)

- **Fixed** an API model offered tools showed no thinking until each reply was whole. Claude, OpenAI, xAI, Gemini and OpenAI-compatible services now stream those turns, and memory can answer mid-thought there too. A compatible server that will not stream with tools is still asked whole.
- **Added** every such API model can read the app's own documentation, also when it has no other tool. No permission is asked, and it does not mark the answer as outside content.
- **Changed** an OpenAI-compatible service's reasoning is sent back with its tool results (DeepSeek requires it), and `<think>` spans are left out of a tool run's answer.

## MCP through Rust (2027-01-01)

- **Changed** MCP servers reached by address are now carried by Rust. It trusts only the certificates it ships with and reads no system proxy. On a processor it cannot use, Kotlin's client carries on. Core ABI 78. Tests not run, Kotlin not compiled.
- **Changed** the queen sends you to a creature's Role, not its "Mind".

## Family lines (2027-01-01)

- **Added** Evolve › Decisions › Family lines: each creature that was born, its parents, how much they had in common at its birth, and its line followed back. For a child of one parent it says what now differs from that parent and from the start of its line, so a near-copy can be seen to drift.
- **Changed** the core's interface is version 80. Tests not run, Kotlin not compiled.

## You set the Antagonist's numbers (2027-01-01)

- **Added** Swarm › Antagonist: creatures to each Antagonist (1 to 50, normally 5), takeovers each (1 to 3, normally 1) and attempts each (1 to 3, normally 2). A change applies to swarms already under way. The Antagonist's instructions still say one takeover and two attempts. An agent queen cannot change these numbers.
- **Changed** the core's interface is version 77.

## A standalone `aive-cli` (2027-01-01)

- **Changed** `aive-cli` now works with nothing else running: it attaches to an `aive serve` already running, else starts the engine from its own package and stops it on leaving (asking first while swarms are at work). The desktop app is reached with `--app`; `--serve` is gone. Not yet run against a real engine.
- **Added** the terminal passphrase is set from inside `aive-cli`: offered while there is none, changed with `--set-passphrase`.
- **Added** a creature waiting for approval is approved from `aive-cli`, once everything it is about has been on screen. It goes down the input of the engine `aive-cli` started, with the passphrase's key, not over the API.
- **Added** Sources are switched, and keys and repository tokens kept and forgotten, from `aive-cli`, in the protected store the desktop app uses. The `aive` engine now reads that store as well as the environment.
- **Added** `aive serve` keeps memory and run scores of its own, obeys the spend caps and model choices, and adopts a trained specialist when its offer step is approved; `aive-cli` shows and changes these where it does for the app.
- **Added** MCP servers work in `aive serve`: the app's list, their tools offered to hosted Sources, and from `aive-cli` adding one, letting one run unasked and answering what a call asks.
- **Added** from `aive-cli`: remote access through the relay (switched on or off, its code shown or replaced) and the compute pool (joined, left, devices paired and unpaired) of the headless engine.
- **Added** menus in `aive-cli` (`:`): start from a goal or continue a swarm, rerun or rewind from a creature, give its output yourself, hold output, say something to it, retry or stop it, reject its plan, read everything it left, keep what is still missing, decide the queen's suggestions, archive a project, export and import project files.

## Resonance (2027-01-01)

- **Changed** what a creature gains when others take up its work is now called **Resonance**, opposite Echo, and nothing about it is named after food. Its states are Resonant, Faint, Fading and Silent; a role that falls silent can be switched off (Evolve › Decisions › Silent roles).
- **Changed** nothing kept under the old names is carried over: that switch starts off again, and an agent queen's changes to the old values no longer apply.
- **Changed** the core's interface is version 76.

## An agent queen sets the rest of the numbers (2027-01-01)

- **Fixed** the queen can no longer wipe anything: she cannot set a creature's Echo or reserve or change how Echo is counted, and a creature she makes begins with its parent's Echo.
- **Fixed** trying a step again no longer drops the Echo of the attempt it replaces. Every attempt is kept with its swarm, whoever sent it round, and Echo adds up across all of them.
- **Fixed** the reserve and a creature's observed traits count every attempt too, so she may still send a step round again.
- **Added** she may set the memory numbers (they are your own memory settings, and you can set them back), the planning and training limits, and how many steps of a swarm run at once. The Antagonist, scoring, approvals, permissions, tools and spending stay out of her reach.
- **Changed** the core's interface is version 75.

## Mood ring (2027-01-01)

- **Added** a creature's card, the queen's and the chat take a very faint tint. Cards: only when there is something to know at once (red for broken or stopped, blue for waiting on you, amber for going wrong). Chat: violet, deepening with the hive's Echo, which counts how few different Sources can answer as well as the creatures' own.

## Arguments in the chat (2027-01-01)

- **Added** arguments between agents are in the chat, each as a fold that is shut until opened: the Antagonist against a creature, disputes, messages between creatures, and training rulings. Every turn is whole.

## An agent queen sets more of the rules' numbers (2027-01-01)

- **Added** values she may set: integrity, births, the life signals, disputes, retry waits, what you are warned of, who is asked for help, and how often a new Source is tried. Every one starts where it was.
- **Fixed** a value she could already set that did not apply everywhere: the starting reserve when the better-fed creature is picked.

## What changed a mind, descent, and headless failures (2027-01-01)

- **Added** a run records which earlier result an agent says changed its mind.
- **Added** each creature born records its parents and the genes they share.
- **Added** `aive eval --arrangements --wild` also reads the headless engine's record.
- **Changed** the Nanny is given its duties without being told it is one.

## Command-line agents on a phone read the documentation (2027-01-01)

- **Added** each run of a command-line agent on a phone gets a copy of the app's documentation, and is told where.

## Shared reports are public issues (2027-01-01)

- **Changed** what Share with the maintainer sends is posted as a public issue on GitHub, and the switch says so. If you had it on, it is off now.
- **Fixed** the Claude connector's deploy sets its sign-in secrets again, its Google client id among them.

## Account sign-in on desktop (2027-01-01)

- **Added** on a Source's page: account sign-in on desktop, as on Android. OpenRouter, Hugging Face and Pollinations.
- **Fixed** two of the queen's messages that sent you to the "Keeper's room": they name Evolve.
- **Changed** "the Story" is now called History.

## Desktop: sign-in with Google, and the torn window (2027-01-01)

- **Fixed** a site sign-in refused with "This browser or app may not be secure": the window is now a plain one. Close it once you are signed in.
- **Fixed** a band tearing across the window on Windows: the app now draws with OpenGL there. `SKIKO_RENDER_API` still chooses another.

## A habit journal from before 20 December opens again (2027-01-01)

- **Fixed** "no such column: operation" on the swarm's card: such a journal now gains the column before the schema indexes it.

## Standalone terminal install (2027-01-01)

- **Added** `./gradlew :cliApp:standaloneCli`: one archive holding `aive`, `aive-cli` and their own Java runtime.
- **Added** installers for it: `scripts/install-cli.sh`, `scripts/install-cli.ps1`, and the npm package `@hereliesaz/aive` (`cliApp/npm`). The package is not published yet.
- **Added** the archive to each release, for Linux x86-64, Windows x86-64 and macOS on Apple silicon. Both programs are run from it before it is attached.
- **Fixed** releases carried no terminal programs for Windows: the check that unpacks them failed on the runner's path.

## GitHub sign-in survives the trip to the browser (2027-01-01)

- **Fixed** signing in gave up if one request failed while you were in the browser (Android blocks a background app's network). It now keeps waiting until GitHub answers or the code expires.
- **Added** a line under the code saying to come back to the app, since GitHub does not send you.

## Agents can read the app's documentation (2027-01-01)

- **Changed** every documentation page in the repository is packed into the app when it is built, not only the top of `docs/`.
- **Added** the pages are written to a folder at start. Claude Code, Gemini CLI and other command-line agents on a computer are told where; API models get a `read_app_doc` tool beside their other tools. No permission is asked.

## Free keyless sources are on by default (2027-01-01)

- **Changed** Google AI Mode and the ChatGPT and Perplexity guest chats now start linked, once, like the free gateways, and take automatic work in turn with them. Disconnect any in Sources.
- **Changed** `aive serve` and `aive run` link the free gateways.

## Google AI Mode takes long requests in parts (2027-01-01)

- **Changed** AI Mode takes only messages shorter than 1,300 characters, so a longer request now goes to it in parts, on Android and the desktop, instead of being refused past 1,800. A very long one is attached as a file where that works, else it moves to another Source. Not yet tried against Google's page.

## A passphrase for your terminal (2027-01-01)

- **Changed** the key that lets a terminal act as you is no longer a file any program of yours could read. It is made from a **terminal passphrase** and kept nowhere; only a check of it is on disk. Set one under This device › Control API (for `aive serve`, `aive desk --set-passphrase`), and `aive desk` and `aive-cli` ask for it. Until one is set, a terminal gets no more than a connected agent. The old file is removed. A passphrase set in the build just before this one must be set again. Not yet run against a real app.

## More to see from a terminal (2027-01-01)

- **Added** `aive-cli` shows what a step cost, where it ran and what it wrote; a creature's instructions and why its Source is failing; local agents; a repository's state; and searches the Store. Not yet run against a real app.
- **Fixed** `aive-cli` names the creature in a swarm's events.

## Memory sync (2027-01-01)

- **Added** **Sync memory** under the private repository (Settings › Repositories › GitHub), off until switched on: type a passphrase and press **Sync now** on each device, and each adds what the others remember. It only adds; keys and settings do not go; it does not run by itself. Not yet run.
- **Changed** importing memory now also discards your own record when it comes back under an import id from a copy that held another version of it.

## Memory keeps the conversation, not the instructions (2027-01-01)

- **Changed** Memory no longer banks the standing instructions a session is given: role and swarm instructions, how to ask and reach others, and the memory protocol. The plugin no longer banks the host's own instructions. What is said, thought and done is banked as before. Banks keep what they already hold.

## Memory, schedules and settings in a terminal (2027-01-01)

- **Added** `aive-cli` reads, searches and adds to a swarm's memories, starts training from it, switches and runs schedules, and sets spend caps and models, checks and removes MCP servers and switches compute sharing, through keeper routes. `aive serve` has only the schedules. Not yet run against a real app.
- **Changed** A program running under your account that reads the second key can now do these too (docs/THREAT_MODEL.md).

## The keeper's keys in a terminal (2027-01-01)

- **Added** `aive-cli` pauses, resumes and judges a swarm, answers what a creature asks, and starts a hive with text files or a repository, through new control API routes (`/keeper/...`) that need a second key. Connected agents never get it; other programs running under your account can read it. Not yet run against a real app.

## Hives made in a terminal (2027-01-01)

- **Added** `aive-cli` makes, drafts, changes and deletes hives and their creatures, shows proposals, schedules, packages, repositories and settings, and (`--serve`) removes a desk session. Hives made there get the queen. A `y` typed before its question was drawn no longer stops a swarm. Not yet run against a real app.

## The app in a terminal (2027-01-01)

- **Added** `aive-cli` now shows your real hives, swarms and creatures, from the running app or (`--serve`) from `aive serve`: start and stop swarms, read their steps and events, set a creature's Source, see what waits for you and answer the keeper desk. The simulation is behind `--scenario`, `--seed`, `--record` and `--replay`. Approving, installing agents and secrets stay in the app and `aive`. Not yet run against a real app.
- **Added** `aive-cli` scrubs a run back and on by checkpoint with `[` and `]`, and branches a recording under other rules with `--fork` and `--rule`, saying where the two first differ. A branched recording now plays from its branch.

## The queen's own changes (2026-12-31)

- **Added** where her creature is filled by an agent, the queen changes a swarm herself as its steps end: she rewrites, adds, reassigns and repeats steps, rests or stops the swarm, edits, wakes, sleeps and makes creatures, and sets the values the ecology's rules use. No approval of yours is asked for these. Scoring, approvals, permissions, tools, spending and your rules are refused. Each change and refusal is shown in Messages and the log. Not yet run on live models.

## The rest of the ecosystem (2026-12-31)

- **Added** a swarm is also marked doubted when what it committed is later read as taken back: every file it replaced is found as it was before, after having been read from the repository as the swarm left it. Past hives and the queen say which of the two it was. No points change, and your next verdict on it settles it. Only changes made through the app's approved file proposals are seen. Not yet run.
- **Added** `aive eval --arrangements` also reports which claims an agent says, itself, changed its mind. Nothing is scored by it.
- **Added** `aive eval --arrangements` reports how often a claim that was right was turned down, and only use showed it.
- Confidence is raised where different models reached one place without hearing each other, and Past hives says how the less and the more confident results have held.
- A swarm that fell short has the places that rested on one model repeated named for the queen to look at first.
- Where the record of how roles did says nothing, the one better fed by being taken up is given the step.
- A hatched creature carries one parent's instructions: they are not joined with the others' or added to by mutation.
- Arrangement experiment: each result keeps the colony's genes and how often its lines fell alike; with `--store` the best arrangement for each climate is named, and `--bred` runs it again with one change beside it.
- A spore bank across hives needed nothing built: the roles are one roster shared by every hive.
- A step lost after you changed what was asked and ran it again comes back as a season fossil, beside drought.

## Positions (2026-12-31)

- **Changed** each step of a swarm is sent its situation: what waits on it, what has been said to it and by whom, what it may touch, and the form of its answer. It is asked to quote what it takes up and to say what changed its mind.
- **Changed** the rules sent to every agent ahead of its own instructions are cut to one: never make a change you did not ask for, and ask first. The others (time stamps, audit requests, terseness and the like) are gone; your own instructions to a creature are where such things go.
- **Changed** the planner and the plan reviewer are no longer cast in parts: a step's objective says what is at issue, and its role says who is asked.
- **Unchanged** the Antagonist's prompt is sent as written.

## Fixes (2026-12-31)

- **Fixed** Past hives shows a confidence as soon as it is worked out, and works it out for swarms that completed before there was one.
- **Fixed** a creature waking or going dormant no longer writes over an edit you make to it at the same moment.
- **Fixed** a change the queen sends with an empty reason is no longer refused.

## The return (2026-12-31)

- **Added** `aive eval --arrangements --wild` makes its cultures from your real failures: a step or a line your swarms lost for good, or a result you judged poor, comes back as its shape alone, and a new problem is put through the same condition. Today that condition is a Source that stopped answering. It reads the desktop app's record on this computer (ecosystem stage 7). Not yet run on live models.

## Evolution (2026-12-31)

- **Added** a completed swarm shows a confidence out of 100 under it in Past hives: how much there was to go on behind its result. Echo lowers it. No agent is sent it and it changes no score.
- **Changed** no output is held for a creature's Echo, and the queen is no longer asked to release one. A hold you set on a step, and every approval, works as before.
- **Changed** a starved creature the app switches off (Evolve › Decisions › Starved roles) is now dormant: it comes back on by itself if what starved it is taken back, such as a poor verdict you change.
- **Changed** how alike two parents are, for the Echo their child inherits and so its chance of mutating, is now the share of genes they have in common (Source, model, what they may touch, and what they remember), not how alike their instructions are.

## Several swarms, learning and remote hosts (2026-12-30)

- **Changed** `aive eval --arrangements` now runs cultures made from a seed: five kinds of problem, ground of different sizes and patchiness, and conditions that really happen (less room, a Source that stops answering, a question that changes, a missing note, a stray statement, a planted instruction). `--store` keeps each result and passes over seeds that no longer tell the arrangements apart; `--held-back` makes the ones kept for testing; `--calm` keeps the problems and drops the conditions. `--problems` is now `--cultures` (ecosystem stage 5). Not yet run on live models.
- Private repository: with your GitHub sign-in, produced files, archived hives and sealed backups can go to `aive-keep`, a private repository on your account. Off until switched on ([Private repository](docs/Private-Repository.md)).
- **Fixed** a proposed change to a swarm is now refused when it drops a step's wait on your approval, releases a held output, changes who checks a step or removes a check. A new run condition or a move to another device is put to you.
- **Fixed** bugs found while moving the queen to Rust: a verdict is read only from a line that states one; a pass that names no report passes nothing; planning calls are counted once, also when the plan is made again; settled blockers no longer count against the limit of eight; a plan step may not depend on a later one; a training domain written in any script can be adopted; an endless or unreadable trainer limit is ignored.
- **Added** a creature's card shows its step score: what its steps earned as they happened, by rule.
- **Added** a swarm is marked doubted, in Past hives and to the queen, when a swarm continuing it fails a test or CI step; your next verdict on it settles that.
- **Changed** with no model, the queen now reviews an ended swarm by rules, placing each creature by what its steps came to, instead of costing every creature 10.
- **Fixed** a training round now goes on after the app is closed and opened again, and approving a specialist offered before the restart adopts it.
- **Changed** the queen's rules now run in Rust; apart from the fixes here, nothing you see changes.
- **Added** more than one Antagonist: one for every five creatures, or part of five. Each may put its case for a takeover twice and hold one takeover, and no two go after the same role.
- **Changed** the queen's review of a swarm no longer ranks the Antagonist among the creatures: it takes no mark.
- **Added** places: the planner may send several steps as lines to one result. Any one arriving is enough, losing one does not end the swarm while another can still arrive, and the lines do not starve each other.
- **Changed** Android: closing the app pauses its swarms, in every build. They no longer go on in the background, and a swarm asked for from outside waits until you open the app.
- **Changed** your verdict on a swarm no longer replaces the queen's or changes her marks. It counts as its own score, and she is told it beside her review when she plans.
- **Added** the queen reviews every swarm that completes, fails or is stopped: she judges it and ranks its creatures, and no two get the same mark. A poor swarm is scored harshly, less so for those who did well. Without her review every creature takes -10; closing the app is not an ending, so a review it cuts off waits for the next opening. Marks show on the creature card, move its reserve, and she reads her reviews when she plans the next swarm. A review is one more model call per swarm.
- **Changed** the built-in roles no longer play parts: each is told what is put to it, what it may not do and the form to answer in. Your own instructions and the Antagonist are unchanged. A creature's shape is drawn partly from its text, so built-in ones look a little different.
- **Added** `aive eval --arrangements`: the same generated problems argued in ten arrangements on the same tokens (ecosystem stage 1). Not yet run on live models.
- **Changed** a poor verdict now reaches what was built on that swarm: creatures are not fed by it, its steps are left out of the training export, the queen is told it had been believed good, a creature hatched from it says so, and a change to the point values that rested on it is undone. Changing the verdict back restores it, except that a creature already switched off for an empty reserve stays off.
- **Added** Past hives shows the verdict on every ended swarm, stopped ones included, and lets you change it. While a swarm is judged poor, what succeeded in it counts as failure when the app picks what to use; finishes no test checked now count, as you judge them.
- **Changed** no import replaces anything (setup files, neighborhood files, memory and procedure imports, restores). What matches what you have is discarded, what is new is added, and what was altered is added beside yours. Settings, keys and the crash-report switch you already have stay; a built-in role the file edited arrives as a switched-off copy.
- **Fixed** ids made from a clock reading or a name could be shared by two records; each now ends in a random tail.
- **Fixed** with every hive archived, a start no longer brings a saved neighborhood file back in.
- **Added** a hive can be archived from Past hives, with all its swarms, and brought back from Archived. Nothing in it is deleted.
- **Changed** a claim between agents that you forget, or that drops off past 200, is no longer shown or used, and is no longer deleted.
- **Added** Evolve's Decisions screen says when the self-improvement swarm skipped examining itself, or has not done so for three weeks.
- **Added** Settings › Licences shows the licences and third-party notices, which every app now carries.
- **Added** a plugin from a git repository now brings the scripts and other files its skills, commands, hooks and servers use, on a computer and on a phone. They are listed before you approve anything. If one changes in a later commit, the hook or server that uses the plugin's files is off until you approve it again. Links and paths that lead out of the plugin are refused. Switch hooks and servers on again after updating a plugin.
- **Changed** no child is refused at birth. A swarm running only on on-device models now has children, and a child that cannot do its parents' work is born and fails at it. Parents whose tool limits share nothing give their child the first parent's limit.
- **Changed** the Kotlin copies of rules that Rust had taken over are gone, with the tests that compared the two. The frozen Rust fixtures stay.
- **Added** several swarms can run at the same time. Starting, forking, opening or stopping one no longer touches another, and after a restart every one that was live goes on. A swarm left behind now goes on spending; hourly caps are shared and per-swarm caps still hold.
- **Added** a swarm in the background that waits for you is now in Messages and counts in the badge. An agent's question can be answered there; for anything else, "Show it" puts that swarm on show.
- **Added** Android, GitHub version: with Remote access or Agent server on, swarms that were still going when you closed the app go on, also after Android ended the process. A notification names each swarm that waits for you, once.
- **Changed** remote access on the phone and in `aive serve` reports every live swarm, with `shown` on the one on show (Remote API version 4). The Claude connector lists the others as `otherRuns`.
- **Changed** `aive run` and `aive resume` follow every live swarm until none goes on. In the console of `aive serve`, `approve <run-id> <task-id>` names the swarm when several wait.
- **Added** two swarms on the same linked folder take turns with Git steps that use its checkout.
- **Changed** past hives lists unfinished swarms first; open one to switch to it. A schedule waits only for its own hive. In a chat bot, `/stop <run id>` stops the swarm you name.
- **Added** the app also picks roles, models, procedures and habits by how they have done before, and still tries others now and then. It never swaps a role or model you chose.
- **Added** a step proposed by another creature waits for that creature's work when it uses it.
- **Added** xAI can give paid advice to other creatures when you choose `grok-4.3`.
- **Added** `aive eval` compares working separately, under one lead and collectively, at the same cost. It has not been run on real Sources.
- **Changed** "Keep training examples" also keeps steps that a test or a reviewer accepted or turned back. It is off unless you turn it on, and examples leave the device only in a file you save.
- **Added** training and packaging steps for a small model made from those examples (`tools/refinement_training`). No model has been trained.
- **Added** the desktop app can be reached from your own paired app: Settings › This device › Remote access. Off until you turn it on, and only while the app is open.
- **Added** closing the desktop app's window while Remote access or the Agent server is on, or a swarm is working, keeps The Aive in the system tray. Swarms go on and new ones can start. The tray menu opens the window or quits, and a notification says when a plan or a swarm waits for you. Where the system has no tray (common on GNOME), closing the window still quits. Not yet tried on a real desktop.
- **Changed** starting the desktop app again shows the window that is already open, or in the tray, instead of opening a second copy on the same data. On macOS the Dock icon does this too.
- **Changed** agents whose parents are more than 60% alike are born with more Echo, and more often with a mutation, the closer the match. A new agent's own Echo now sets how much is added to its chance of mutating, from the first point instead of from 30.
- **Fixed** the live Android check now lets the verifier's output in at both steps that wait for it, as a person would. It passed for the first time (2026-12-30).
- **Fixed** a swarm that ended in the background was kept live for good when no model could give the Antagonist's last review.
- **Fixed** the memory setting for how alike two memories must be did nothing. It now decides which memories are merged for their likeness alone, and starts at 75 percent, the number that was used all along. A value set before is not carried over.
- **Added** desktop: Evolve › Local agents › Agent for a local folder › Read only. The app's own coding agent then reads and plans, and changes nothing. The mode existed without a switch.
- **Changed** the threat model covers the reports shared with the maintainer, and the third-party notices name the libraries that were missing.
- **Fixed** Cmd-Q on macOS ended the app without finishing the memory work that was left. It now quits as the tray's Quit does.
- **Added** Android, GitHub version: other agents on the phone can call The Aive once Agent server is on. With it or Remote access on, a swarm asked for from outside starts even when the app is closed, and a notification tells you when its plan needs your yes.
- **Fixed** Android: switching Agent server off and straight on again could say that its port was taken.
- **Fixed** a step given to the desktop's Local Git agent could write its new branch before anyone approved its plan, when its role did not ask to write. It now waits, as with every other coding agent.
- **Changed** the documents were checked against the code. Outdated text is gone, and the privacy policy now names the agent directory search, kept prompt pictures, the relay's device list and the desktop's two switches for other programs.
- **Added** the Codex and Gemini CLI plugins keep memory the way the Claude Code plugin does: each session is saved, encrypted, to the repository's own memory branch, and related memories are added to what you type. Codex runs hooks only after you trust them in `/hooks`. `/remindme` works in both; in Codex, type a space before it. Antigravity is not covered.
- **Added** `scripts/measure-prompt-hook.py` measures how long memory adds to each prompt.
- **Fixed** the Rust client called a server with an untrusted certificate "refused or unreachable". It now says that a secure connection could not be made.
- **Fixed** the name of a kept secret (`{{secret:NAME}}`) in an agent's answer was blanked out as if it were the secret.
- **Fixed** a settings file that a plugin was added to could have `1.50` rewritten as `1.5`. Numbers now stay as written.
- **Fixed** a memory answer that names a source it was not given is refused again, also when its words would have been left out anyway.
- **Fixed** a command-line agent that was stopped could still be listed as running for a while.
- **Fixed** the live Android check had no Rust library in its test app.
- **Fixed** Rust memory tests that expected older names, scores or counts, and Kotlin tests that did not compile.

## What the swarm shows (2026-12-30)

- **Added** a creature shows when its Source is much slower than usual or is failing other steps, and when part of its request did not fit. Its card says which.
- **Added** every Source's time is recorded, leaving out waits for a person, even when the Source reports none.

## The command line and other programs (2026-12-30)

- **Added** plugins from a git repository can be looked inside and installed on a phone, for the agents in its Linux runtime.
- **Added** a plugin's commands work in Codex and Copilot CLI, as skills. Commands that take words typed after them are left out, and the screen says so.
- **Added** hooks and MCP servers of Codex, Copilot and Gemini plugins can be approved one by one, for each agent. Remove takes out exactly what was added. Codex also asks you to trust a new hook in Codex itself.
- **Added** the OpenAI-compatible endpoint sends the answer as it is written and reports token counts. It still answers only on this computer.
- **Added** the Store adds the MCP servers a package brings, and each server remembers its package.
- **Added** command-line agents, remote agents and the headless command line can use a kept secret by name. The prompt never holds its value. `aive secrets` lists, keeps, allows, denies and removes them.
- **Added** `aive run --repository <folder|address|owner/name>` links a repository.
- **Added** role kits for Copilot CLI and Crush, inside the phone's Linux runtime, and for one swarm. You can browse a marketplace, use plugin commands, and approve a plugin's hooks and servers one by one.
- **Added** `aive-mcp --http` can answer on a public address of your own once you set a token of 32 characters or more. ChatGPT connects through a sign-in page.
- **Added** `aive serve` can host an A2A server (`AIVE_A2A_SERVER=on`) and the relay link (`AIVE_REMOTE_ACCESS=on`). Both are off.
- **Fixed** training and dispute swarms use the role generation you selected.
- **Changed** the desktop, the phone and the command line build an agent's prompt with the same code.

## Models on your own device, and desktop updates (2026-12-30)

- **Added** a computer without llama.cpp fetches its official build when you run a GGUF model, and refuses one with the wrong checksum. A llama.cpp you installed is still used first. An Intel Mac still needs one installed.
- **Added** the Store lists language models that run on your own phone or computer and says which fit in memory. The desktop app can install and run them.
- **Added** the desktop app can download an update, check it and open its installer when you ask.
- **Added** on the desktop you can add the newest crash to the report you share with the maintainer.
- **Added** you can keep training examples from refinement work, save them to a file and train with the new notebook. It is off unless you turn it on.
- **Fixed** new screens that called a swarm a run, a step a job or a neighborhood a project.
- **Fixed** installing LFM3-VL-2B failed, because the app could not read how its package describes the images it takes.

## Smaller memory banks (2026-12-30)

- **Changed** a memory bank takes about half the space at 100 sessions. Each vector is stored once and lists are packed.
- **Changed** banks made by earlier versions are not read. Each is moved whole to `<name>.schema<N>` beside a new, empty one, so nothing is deleted but old memories are not recalled.
- **Changed** the graph of vectors is kept between runs, so the first recall of a run on a large bank takes about half as long.
- **Added** a repeatable measurement of bank size and recall time: `cargo bench -p aive-memory --bench bank_size`.

## Memory that reads every language (2026-12-30)

- **Fixed** thinking in any script triggers recall, including languages written without spaces.
- **Changed** a run recalls from the runs that continue it, with or without a project.
- **Changed** recall for a model on the device is fitted to that model's own limit. Each memory is shortened instead of some being dropped, and the run says so.
- **Changed** every lesson for a role is proposed, however long the role's text is.
- **Changed** a hosted clerk's phrases and summaries must be the chat's own words. If they are not, the built-in clerk's are used.
- **Added** deep sleep merges what overlaps across a lineage into the run's own bank. Ancestors' banks are only read.
- **Added** a bridge card appears when a handoff between two specialists goes round without progress.
- **Added** a note shows its earlier wordings, and **Look at one memory** lists the sessions from around the same time.
- **Added** each working agent's attention can be set or held back in Settings.
- **Added** re-planning, research before a run and the Antagonist's review have cues and are remembered. A started plan's planning chat joins its project's memory.
- **Fixed** a reply that was cut off or could not be read is kept and labelled as such.
- **Changed** old delivery records are added up by month, with every count kept.
- **Fixed** the memory label says how many notes are drawn, and search can fly to one that is not.
- **Fixed** `aive memory bank --prompt` no longer stores the first prompt twice.
- **Removed** the Kotlin vector indexes and the second model clerk, which Rust had replaced.

## What the world was missing (2026-12-30)

- **Added** Sources offers account sign-in for OpenRouter, and for Hugging Face and Pollinations where the build has their client IDs.
- **Added** remote agents can be searched for in a public directory, and the app suggests some.
- **Added** a repository hosted by Entire can be cloned from the Entire section.
- **Added** everything a project's swarms made can be saved at once.
- **Added** memory notes can be read as a list or on a flat map.
- **Added** hives can be composed, folded, opened, split across devices and rehearsed in the hive editor. A creature's card can fork a run or open a copy to edit. Desktop workers take script steps.
- **Added** the app offers to stop asking about a role's plans after enough approvals in a row, and each agreement can be taken back. A goal can require review of all its work.
- **Added** a creature's Role tab sets how its work is done, what it can read and write, and its budget.
- **Added** screens that come with an installed package are shown, and can start that package's own hives.

## More of the app runs on Rust (2026-12-30)

- **Changed** command-line agents run on Rust. Programs they leave behind are ended with them, also when the app closes.
- **Added** `aive-cli mcp` connects an MCP client to a running app without Java.
- **Changed** free Sources keep their request limits by one rule, in Rust. The limits are stated there once.
- **Added** MCP over HTTP can run in Rust. It is off: it would send MCP tokens through a cryptography library nobody has audited.
- **Removed** the Kotlin builders of the agents' and the Antagonist's bodies; Rust has built both for some time.
- **Changed** Rust's reference data is checked against the app's own Kotlin instead of hand-written Java copies of it.

## What can be checked is checked (2026-12-30)

- **Added** each run keeps digests of what its providers answered and checks them when it is resumed or opened. A difference is said in the chat and the Log. Nothing is refused.
- **Added** exported project files are signed. At the start, a file this device did not sign is opened only after you agree, and a file you pick in Settings says what its signature is worth.
- **Added** the store's signing keys are kept on first use, and a new key counts only after you accept it. You can trust a publisher yourself, and take it back.
- **Changed** a worker checks a signed approval before it changes a repository. A new device joins a pool with a one-time invite or the owner's token. The relay needs `AIVE_RELAY_OWNER_TOKEN` to start, and all devices and the relay must be updated together (compute protocol 5).
- **Fixed** the Gemini bridge no longer takes old clipboard text for an answer, reads password fields or presses the wrong button.
- **Added** Sources says once, for each keyless gateway that is on, that what it is sent leaves the device and may be logged.
- **Changed** the privacy policy covers guest chats, Antigravity, sign-in through the browser extension and command-line agents. Your own refusals of usage reporting (`DO_NOT_TRACK` and the like) are passed to those agents.
- **Added** a test keeps OpenSSL out of the Rust build.

## The collective learns from its own record (2026-12-30)

- **Added** work left to the app goes mostly to the Source that has done best in that role, and sometimes to another. A result you take back stops counting at once.
- **Added** a program that joined The Aive can ask your creatures for advice (`aive_session_ask`), in one conversation that continues when it rejoins, from this computer or another. The join request says so before you allow it.
- **Added** the world shows notes passing between creatures, a creature chosen for its skill, and a dispute being settled. A thin strand marks exactly which creature heard a note, even where two share a role.
- **Added** Settings ranks creatures by how their finished work held up, and keeps the history of settled objections and of what was checked again.
- **Added** tests run again on the same commit, and what each side of a dispute first held, are kept as checked-again records. When disputes keep ending without agreement, the app can suggest one more round; you adopt it and can put it back.
- **Added** paid advice between creatures also works with OpenAI, Gemini, DeepSeek and Claude Sonnet 5.5, each with its own limit check.
- **Added** a note can cite causes from other runs, and its extra causes are shown. When a creature looks for a skill, the app also checks the project's other runs, and how a dormant specialist's finished work turned out.
- **Added** if a step's answers shared sources, the improvement list says so. Nothing is blocked.
- **Changed** the app checks a structured ladder level's document and sends a bad one back before a reviewer is paid.
- **Changed** command-line agents and joined programs start from the finished work their step builds on, through reviews and approvals, not always from `HEAD`. If that commit is missing, the step fails and says so.
- **Fixed** Gemini's thinking counts as billed output, and a dispute's ruling after an investigation is no longer always recorded as a failed replication.

## The Claude Code plugin remembers (2026-12-30)

- **Added** the Claude Code plugin keeps each session's chat, and its subagents' chats, in memory and brings up cues from earlier sessions as you write. Everything is encrypted and kept as commits on a git branch of its own, `aive-banks`. Nothing leaves your computer unless you choose a remote.
- **Added** `aive memory git`: the status, sync and remote of that memory, how many generations recall reaches, neighbouring repositories to search too, and the key.
- **Added** a workflow you can install on the memory branch, to consolidate on GitHub instead of on your computer.

## More of the world within reach (2026-12-30)

- **Added** Schedules: change what starts a schedule, and set a trigger's smallest gap and its daily cap.
- **Added** on a creature's card in a live swarm: hold its output from the steps after it, and release it.
- **Added** Evolve, Decisions, Starved roles: turns the switching off of unused hatched roles on or off. It is off until you turn it on.
- **Added** a finished swarm can be judged later, from Past hives. One verdict for each swarm.
- **Added** in a copied hive, a step's role, objective and acceptance criteria can be changed.
- **Added** on Android, a hive's card can go through the share sheet.
- **Added** when the saved data is damaged, a copy of it can be saved before starting fresh.
- **Added** the world shows a creature cut off from its provider, one that keeps failing, one with too many unreviewed producers, one with no place to run, a failure since dealt with, a budget running out, the hive's sleep, who consulted whom, and how much each strand has been used.
- **Added** when a remote agent stops for input, its question is among the Asks, with a line to answer in.
- **Added** Setup file, Import a neighborhood: lists what an `.ive` file holds and brings in only what you choose.
- **Changed** labels and click labels of controls are checked for translation, and the ones that were fixed English are now resources.

## No library reports on you (2026-12-30)

- **Fixed** ONNX Runtime, the library that runs the on-device models, sends usage events to Microsoft unless it is told not to, and nothing told it. It is now switched off before it starts, on Android, the desktop and the command line. DJL's own report is switched off too. Earlier builds could send those events; the [privacy policy](docs/PRIVACY.md#analytics-advertising-and-tracking) says so.

## Names a memory is filed under (2026-12-30)

- **Fixed** a name with a digit in it, such as "cache0" or "utf8", was cut in two, and memories were filed under half of it.
- **Fixed** "The migration failed. The team reverted it." was remembered as the team being reverted.
- **Fixed** a category is now a word the memories in it share, also where one of them says it in an unusual place. "e.g." and "We" are no longer taken for names.

## Reports reach the maintainer (2026-12-30)

- **Fixed** in the Google Play build, a report about something an agent said opened with no recipient. It is now addressed to the support address; you still read it and send it yourself.

## GitLab CI files, all of them (2026-12-30)

- **Fixed** a GitLab agent could still change a CI file that another CI file includes, or one a job starts as a child pipeline. Those are refused too.

## Every word of a long text is searched (2026-12-30)

- **Fixed** the memory cues of a long text came from its first 12 uncommon words; a later one counted only if it named a tag. All of them are now searched, in the same 12 searches or fewer.

## Six faults (2026-12-30)

- **Fixed** a swarm the Hall Monitor froze stayed frozen. The Nanny now brings its review to you as a card, and your answer moves it on.
- **Fixed** adopting a habit said a step was added and added none. Adopt now asks which of your hives takes the step and adds it there; Revert takes it out.
- **Fixed** a failed agent looked like a healthy one. Two crossed dull red rings now bar it.
- **Fixed** a GitLab agent could change its project's CI files. A change that touches one is refused before anything is written.
- **Fixed** recall dropped memories before ranking them. It now ranks every one it finds, and returns as many as before.
- **Fixed** the desktop and the headless control server both used port 41243. The headless one now defaults to 41246.

## The painted creatures are gone (2026-12-30)

- **Removed** the painted 2D creatures, the breeds, the starter choice, the hatching notice, the Body choice on a creature's card, and the breed shop. The app sells nothing, and the Android build no longer carries the Google Play Billing library. The 3D creatures are unchanged.
- **Changed** which two agents a finished run hatches a child from: the two that did the most work and can combine. It used to be the two most alike, and agents under 60% alike were usually refused. How alike they are no longer decides either.
- A choice of breed saved by an earlier build is ignored.
- **Removed** the local training dashboard and the local GPU trainer. The training notebooks cover all nine specialists.

## Secrets, and habits that do not ask (2026-12-30)

- **Added** Evolve › Tools › **Secrets**. A password, key or token is kept in the platform's credential store under a name. An agent writes `{{secret:NAME}}`; the app puts the value in when it calls the tool, asks you the first time each tool uses it, and blanks it out of what comes back. A local MCP server can be given one in its environment.
- **Added** an agent that needs a secret can ask for it (`ask_for_secret`). You type it into a card that hides it; the agent gets the name, never the value.
- Not covered: a vendor's command-line agent, a remote agent, a browser agent and the headless command line ([how it works](docs/architecture/MCP_HOST.md#secrets)).
- **Changed** a habit replays without asking, a deployment or a GitHub Action included, unless it handled something that looks like a password or key. That one asks until you approve its continued use. A repository change, a declared effect and a chat post still wait for an approval, as they do in every task.
- **Changed** an action whose arguments look like a secret forms a habit like any other action.
- **Fixed** the run loop gave out its effects in the wrong order when several steps started in one pass.
- **Removed** what was finished, replaced or false: the archive, the terrarium design brief, old plans and audits, and the scripts that generated fixtures now frozen. All of it is in git history. Open work is in [one roadmap](docs/roadmap.md).
- Messages that sent you to places the app no longer has now name the right one.

## The rest of the Rust move (2026-12-30)

- The run machine lives as long as its run. Each pass of the loop sends it only the tasks that changed, in one call instead of two (ABI 64).
- The loop (`cycleLocked`) is a list of named phases. Rust decides how system steps are parked and released and which way a failure goes; the Kotlin rules are deleted.
- **Changed:** a step of any kind found half-started goes to you, never back in line, even when its service is missing on this device.
- What a run's records say to the hive's light (memories in use, deliveries, finished work) is read in Rust, in one call each time the run changes.
- Memory text is hashed, measured, cut and sorted by character, not by UTF-16 half. An emoji is never cut in two, and letters of every script can be searched. Bank schema 5: an older bank keeps every memory when opened; its search words and vectors are made again.
- **Local MCP servers on the desktop run in Rust.** Closing one asks it to end first, then kills it and everything it started.
- Hosted models' streamed answers can go through Rust, for all four formats, but still go through Ktor (`HOSTED_STREAM_TRANSPORT`). That is Az's choice; the consequences are in `docs/RUST-RUNTIME-DESIGN.md`, section 3b. The Linux library grew from 9.9 MB to 15.0 MB with it.
- The Rust runtime's encryption library stays. On a processor it cannot run on, the app says so instead of crashing.
- Rust was measured against Kotlin, and so was the JSON that carries records between them (`docs/NATIVE-LIBRARIES.md`). The JSON stays: replacing it would save 21 ms of a 290 ms read, on a bank of 20,000 memories only.
- `:shared:benchAiveFfi` no longer runs every test first.

## Choose the model, and how much it thinks (2026-12-30)

- **Added** a **Model and thinking** row wherever a Source is connected (Evolve › Sources): each API key or free link, command-line agent, and signed-in web account. With nothing chosen, everything stays as it was.
- An API Source lists the models its own service says it has. A command-line agent on a computer lists them where its program can. Any model can be typed.
- The amount of thinking goes to each service the way it takes it. A model that refuses the amount is asked without it, and the row says so.
- A web account's model and thinking are picked in the site's page by the names it shows. If a name is not there, the site's own choice answers and the row says so. The page selectors are not checked against the live sites.
- OpenCode on GitHub Actions takes a model too, on the GitHub connection (Repositories): free OpenCode Zen models only.
- A change is used from the next run. A model Aive has no price for stops a run under a dollar cap.

## Specialists are credited only with what they spoke of (2026-12-30)

- **Fixed** the specialist directory crediting an agent with any subject at all. It now counts only tags the question names by a word of theirs. A subject spoken of often and a two-letter name (CI, UI) count too.

## The run machine speaks in types (2026-12-30)

- What the Rust run machine writes to the journal and asks of the app are typed values instead of text codes, so a case the app does not handle no longer compiles. What a run does is unchanged.
- **Fixed** a system step that waited on two answers at once and was not checked again after the first. The app does not run that part of the machine yet.
- A step of the machine copies only the state it may have to put back.

## The memory layer's text and errors, the Rust way (2026-12-30)

- One module, `aive_memory::text`, replaces two that rebuilt Kotlin's `String` functions. It returns pieces of the text instead of copies.
- Sentences, sections and the word reader run on the linear-time pattern engine; `aive-memory` no longer depends on `fancy-regex`.
- **Changed:** letters and digits outside the Basic Multilingual Plane count as letters and digits, a cut never leaves half a character, and only `\n` and `\r` end a line.
- A refused habit record, archive or added step has a typed reason (`habits::invalid::Invalid`, `macros::AddRefusal`). The sentences people see are the same.

## Long prompts reach the on-device models whole (2026-12-29)

- **Fixed** the on-device planner, specialists and small-task model losing the end of any prompt over 512 tokens, with no error.
- A prompt too long for the model's own context is refused with a message.
- Android reads a prompt in small pieces, as desktop does, so a long one does not use up the memory.

## The memory layer, rebuilt to its design (2026-12-29)

- **Removed both attempts at trained memory clerks**: the epoch-8 models and the per-clerk adapters after them, with their engines, corpus, notebooks and settings. The memory layer keeps one on-device model, its vector model; every summary is made of the chat's own words.
- **Fixed** opening memory starting a model download: the vector model is fetched only when you install it, and used as soon as it is installed.
- **Overlapping memories are merged into one**: two sentences become one sentence that says what both said, using only their words. No memory is picked over another, hidden or marked, and two are enough: the old group-size limits are gone. Memories the vector model links by meaning are grouped too, not only those that share words.
- **Two memories that share no words can be merged too.** The graphs decide what is the same thing ("crash" and "go down", by the dictionary), and never join names they hold as alternatives. The vectors pick, from the ways of saying both in one sentence, the one closest to both.
- **The graph of vectors**: memories, names, acts, phrases and categories whose surroundings are alike though nothing connects them, at 48 bytes each. A consolidated memory stands in it for its members, so it generalizes and shrinks as the text does. Recall adds up to three memories it finds after the ranked ones.
- **A graph of tags.** Each word or name of the chat is in it once, linked only to other tags, by meaning; the graph itself decides how many links a tag has. A memory lists its tags, and a merged one holds its members' tags with their weight. Recall goes from the question's tags to the ones linked to them, and to the memories that hold those.
- Memories to be merged are found from their saved vectors when needed, not from links stored beforehand.
- **Links between memories, and the summaries written for each link, are no longer made.** They were most of what the memory layer held in RAM. A memory keeps what it was merged from and what it diverges from. The Memory Web still counts what sessions recalled.
- **Recall lost memories that said the whole question.** They tied with every memory sharing one keyword and could be cut before ranking; ties now go by words and meaning.
- **A chat is stored once.** Its sections, the memories in its own words and its prompt point into it, ids are not repeated, long text is compressed, and a vector takes a quarter of the room. Existing banks are rewritten this way when opened.
- **Memory takes far less room.** Recall reads the bank from disk for each question and keeps no copy of it. One real 172 KB chat took about 187 MB of RAM and 26 MB on disk before; between questions it takes 0.3 MB of RAM and 4.8 MB on disk now, 2.7 MB of it before vectors, and more questions about it are answered (92%, from 84%), in about 43 ms each.
- **The vector model is in RAM only while something is being embedded.** Loading it adds about 0.16 s to a question on a desktop processor.
- **Repeated runs fold into their habit.** The runs of one action are one record with its counts instead of a record each: 5,000 runs take 0.6 to 2.0 MB instead of 6.4 MB, and the habits and sequences formed from them are the same. Only identical actions are folded; what was said about a habit stays whole.
- **Learning from a chat no longer loads the whole bank.** Each step reads the chat it is on and the queue, and the words of a message are looked up on disk.
- **Merging, contrasting, bisociation, the hive and the Memory screens no longer load the whole bank.** Each reads the memories it needs or shows; the hive reads a note from disk when you open or search for it.
- **Removed "Stop trying" from the memory queue.** It let a chat leave the queue without ever becoming memory. A chat that keeps failing waits until it is retried.
- **A long memory's vector covers all of it.** Only its first 512 tokens were read before; the rest could not be found by meaning.
- **A verb keeps its own word.** "Saved" was filed as "persist", "removed" as "delete" and "verify" as "test", so the same act had two names.
- Bookkeeping no longer reaches the word index: a memory's ids, times and counts were searched as if someone had said them. Labels nothing read (which clerk, how it was scored, how long a summary took) are not stored.
- The training rows for the on-device adapter no longer include offered habits, which the app never sends that model.
- Android and desktop share one copy of the on-device model code.
- **No more limit of six memories per recall.** A prompt is given as many as it has room for, strongest first and each line whole. A weak match comes last instead of being left out.
- An on-device task whose adapter cannot run is refused with the reason, instead of being answered by an untrained base model.

## No on-device model, no on-device task (2026-12-27)

- Fixed the freezes and memory kills around on-device models on Android: installing runs off the UI thread, and a model is loaded only when there is memory for it.
- A task goes to the device only when the model can run now; too little free memory or a hot device routes it elsewhere.
- Fixed the camera coming to rest inside or against background scenery, which hid the whole swarm.
- Fixed suggestion cards showing through the Memory panel.
- Self-improvement suggestions are split into **New**, **Available** and **Adopted**.
- The Store's search results and Installed list have side tabs: Hives, Roles, Models, LLMs, Data.
- **Sign in with GitHub** in Repositories (device code, optional). It shows your name and picture, and the chooser lists your repositories, organisation ones included, most recently changed first.
- A tool-permission card's buttons read **Deny**, **Approve** and **Always**.

## Timeline on screen, and a camera that steps aside (2026-12-27)

- The whole timeline fits between the breadcrumbs and whatever is below it.
- Tapping the selected event again opens what is known about it, with forking there; the "Fork here" button is gone.
- When something covers more than a quarter of the screen in front of the swarm, the camera orbits slowly past it.

## Side tabs for every destination (2026-12-27)

- **Swarm, Memory, Evolve and Settings** are side tabs: the rail at the left, the chosen screen beside it.
- A window that needs the room drops the chat to a lower detent and gives the height back on closing.
- Nav bar words are one fixed, smaller size and do not grow with the text-size settings.
- Fixed a crash when a window closed while the screen was being laid out.

## 0.105 — plus to attach, east-pointing send, no outlined icons (2026-12-27)

- Attach is a plus at the start of the prompt, and the send arrow points east.
- Icon buttons have no outline anywhere.
- "Needs you" is a label, not a button; the back arrow beside it clears the filter.

## 0.105 — web accounts replace API keys; every CLI has an install (2026-12-27)

- **Grok, Perplexity, Le Chat and Kimi accounts** join Claude, ChatGPT and Gemini.
- **A signed-in account is used instead of that company's API key**; the key is the fallback.
- **Guest chats:** ChatGPT and Perplexity can be asked with no key and no account.
- **Antigravity agent:** Google's cloud agent, on your Gemini key.
- **Sign in from your own browser (desktop):** an extension (`browser-extension/`) hands a chat site's session cookie from Chrome, Edge, Brave or Firefox to Aive.
- **Install** is offered for Grok, Antigravity, Cursor, Muse, Aider and Goose, and for OpenCode on a phone. Kilo and Copilot CLI are no longer offered on phones: neither has an Android build.
- Phone CLI agents run side by side, up to four, and each run's output is saved to Downloads/Aive/logs.
- Fixed phone sign-ins for Codex, Qwen Code and Gemini CLI, and phone installs that could not start.
- **+ Attach on the prompt:** files or a whole folder go with the goal as text; other binary files by name only.
- **Photos reach models that can see them** (OpenAI, Claude, Gemini and compatible services), shrunk as needed. On-device, CLI and web-chat agents see only the file name.
- **A Files screen** in the Swarm menu: every file added to a goal and everything the hives made, searchable.
- The timeline names its steps, and the viewed tick says what happened there.
- On a Source's page and under Local agents, tapping a row installs, connects, signs in or opens its settings, and the row says which state it is in.

## 0.105 — timeline ticks branch right (2026-12-27)

- The timeline's activity bars run right from its line, not off the screen's edge.

## 0.105 — otherwise v0.7.5 (2026-12-27)

- `otherwise` is `v0.7.5`, from `v0.7.4`.

## 0.105 — live desktop pass fixes (2026-12-27)

- Text size buttons read "100%", not "100%%".
- Scroll arrows no longer lie over words.
- The breadcrumb names where you are (Hive › Memory, Evolve or Settings), not always Swarm.

## 0.105 — menus are rows (2026-12-27)

- **Swarm** opens on rows only: Orchestrate, Merge, Past hives, Still missing and re-plan, Repositories, Schedules, Artifacts.
- The new-schedule form, and the hive editor's step, add and save forms, are screens of their own. The editor asks before dropping a changed copy.
- Bisociate left the past hives' rows; it stays on a memory note and in Memory's Write and import.
- Creature card: Run again and Assign work are on Overview. Queen card: two rows, About and How much she says.

## 0.105 — audit fixes (2026-12-25)

- **Menus.** Evolve, Swarm, Schedules, This device, Memory and Agents' notes open on rows, each a screen of its own. Back and Escape step out of a page before closing its window. A package file opens the Store with its review. Past hives searches every run.
- What the swarm hatched and proposes has its own Evolve screen, **Decisions**. Specialists moved to Evolve, and the subscription preference to Sources.
- **Removals ask first**: endpoints, schedules, logs, claims, bots, Sources and sign-outs, repository tokens, pool devices, LAN callers, models, Store packages, host programs and more.
- **Run control** (ABI 59). A vetoed release no longer loops, a refused start no longer starves the tasks behind it, and a rewind can clear a clock. A failed provider call on a plan decision is retried as decided. Pause, spend stop and failure follow into nested runs, whose decisions can be made from the parent. An effectful step is marked before dispatch, so a crash cannot repeat it.
- **Command-line agents.** The phone script's automation-file guard runs; long answers are kept and usage is reported; the desktop guards refuse a cut listing and follow link chains. `aive serve` closes on signals.
- **Security.** Destructive camelCase tools ask again; code that carries a key is refused, not rewritten; a CI file needs a `May change:` line in the approved plan; pairing switches off after nine wrong codes; a compute lease is not run twice; the connector's consent page names the client; the control API cannot edit a creature that can change a repository or run commands.
- **Memory and providers.** Unreadable capture datasets are kept, backups say which banks they left out, replayed habits deliver the approved text, and non-streamed answers keep every text part. Script and Gemini timeouts count as failures.
- The plan is visible on phones, typed text stays with its own card, and chat bots restart on a new token.
- The privacy policy covers the chat bots and fal, and says what uninstalling on desktop leaves behind.
- A memory bank in the retired Kotlin layout is kept beside the new one as `<name>.schema1`, and an empty bank is started.
- Fixed the Windows worktree guard taking a rooted link target (`\etc\hosts`) for one inside the worktree.

## 0.91 to 0.105 — from 2026-11-19

The minor line went from 0.91 to 0.92 on 2026-11-26 (`0.92.5.1`) and has since moved on to 0.105.

### Hive and screens

- Shared creatures walk between their tasks again; they stay still with reduced motion.
- One dialog style everywhere: the same translucent dark glass, one outline, a fixed header with a back chevron at the top left, and a close X. No dark scrim behind dialogs.
- Scroll chevrons sit at the centre of the top and bottom edges.
- **The chat is a collapsible tree that mirrors the swarm**: the Queen, then each step under the step it builds on. Selecting a row selects the creature, and the other way round. Runs of thinking or report lines fold under one row.
- The mailbox is a link into the chat, filtered to what waits on you. The chat can be closed by dragging it past its lowest detent.
- Fixed the prompt box and chat riding up above the keyboard on Android.
- Fixed cards and columns drawing over the breadcrumbs and mailbox row.
- The place called Colony is now **Swarm**.
- Dragging to orbit keeps the held point under the finger.
- Habits your swarms formed are listed only on Memory › Habits, no longer among Evolve's proposals.
- The Queen's card shows who she is and a short list; how much she says is a page of its own.
- **The run timeline**: a rail with a lane per creature, a mark for every file made, and a playhead that shows the world as the journal had it at that tick. **Fork** a run from any tick with changed constraints.
- **Bridge cards** float across gaps between dense clusters in the Memory place, with a comparison, an owner choice, **Synthesize bridge** and **Dismiss**.
- A note you select or read a bridge card about stays put while the Memory Web lays itself out again.
- A memory note's title is its first sentence, and a summary of two identical memories shows once.
- **Text size** (Settings › This device): 85 to 150 percent.
- Corners are square everywhere, items are separated by lines, and what can be tapped looks tappable (`docs/UI-Conventions.md`).
- Every dialog and floating panel has a width of its own; only the chat has a drag handle.
- Dragging the chat's handle changes its height with the finger and settles at the nearest detent; quick sideways flicks count as swipes.
- A selected creature is the centre the camera orbits and looks at.
- Failures on screens are said plainly instead of showing raw exception text; the raw text is in the log.

### Runs and the Queen

- A septic creature's output (Echo 85 or more when the run began) is quarantined until the queen has checked it. She never lifts your own output hold.
- You can say how a run went (**Good result** / **Poor result**), and the app tunes the Queen's point values from outcomes, one at a time, within 1 to 10 with fixed signs. Points already given do not change.
- The Queen is scored as things happen, once each, from your decisions, the engine's journal and test or CI steps, and gets a per-run breakdown when she plans. A failure the provider caused costs her nothing.
- A scheduled or remote start of a Self-improvement cycle that no longer keeps its own rules is refused with the reasons; you can still start it yourself. The cycle sees the swarm's counts again, marked as outside content.
- The Antagonist's takeover ceiling is counted in the run machine (ABI 58).
- Fixed runs with budgeted roles never starting their tasks.
- Your pause stops the creatures' deadline clocks too.

### Memory and habits

- **Recall before a prompt stops at heredity**: the run's lineage, its project and its repository, not every retained bank. Explicit searches still reach everything. The `RecallReachPolicy` setting is gone.
- Projects linked to the same repository share a repository collective above the project. `aive memory cues` and `bank` take `--repository`.
- Recall delivery is measured: where each delivered memory came from, its size, whether it was taken up and how the session ended (Settings › Memory).
- `aive memory` closes its banks, so a finished bank file holds everything banked.
- A resumed session whose task or role is gone still gets memory cues.
- Bank schema 2: binary bodies, typed columns and write-ahead logging, about half the file size and faster to read. An older bank is refused with a re-import message, not migrated.
- The built-in embedder hashes UTF-8 and cuts whole characters (version 3); older vectors are made again.
- Habits learn sequences whose steps differ in their arguments, and fill each step from the event that recalls them; effect steps still ask you.
- Codex's finished commands, tool calls, searches and file changes are read from its output as actions.
- **Memory is a short index of pages**: Models, Engine for each stage, Recall and consolidation, Habits, Write and import, Banks and history, Export and backup, Queue and work, Agents' notes.
- **Macros.** An event, or what you say to an agent, can recall an action habit and start a run of its own. Multi-step habits replay as a chain, and arguments that differ are filled from the event or the habit refuses.
- A macro that only reads runs without approval and posts its result to your chat with no model call; every other one waits for you.
- An agent's MCP tool calls are kept as exact, replayable actions. A call that looks like it carries a secret is not kept, and an interrupted replay is never sent again. Claude Code's tool calls are banked but never replayed.
- A failed task or a CI report in a run cues its live agents.
- Bisociation prompts for a new goal follow your reach setting (Near, Usual, Wide) and draw on every bank; each has a Copy button.

### Sources and tools

- `otherwise` is `v0.7.4`, from `v0.7.0`.
- MCP tools reach OpenAI and Grok under the same consent, and a script can `await` a batch of tool calls at once (`tools.<name>.async(args)`).
- OpenAI and Grok tool turns price cached input at the cached rate.
- Relevant files are fetched from a linked GitLab repository (gitlab.com only), as from GitHub and local ones.
- Google-blocked sign-in guidance goes away once you have signed in.
- The bisociation engine comes from JitPack instead of a git submodule. Its non-commercial word-association data does not ship.
- **Google Play build:** no local command-line agents and no downloaded runtime, and a **Report** link on AI output.

### Schedules, hosts and other devices

- The relay ends its replay with `replay_complete` (protocol version 4; update the relay with the apps). A task whose lease it dropped fails instead of waiting forever, a slice runs on this device instead, and a restarted app picks its relay tasks up again.
- The JavaScript **Script sandbox** (off by default) is on Android too, from Android 13, with the desktop's consent and limits. Each run writes one line to the Log tab.
- One script step can be split into 2 to 8 `slices` across your paired devices. No screen sets `slices` yet.
- A schedule can wait for a web call (desktop, loopback only, with its own secret token) or for new mail (through a connected MCP mail tool).
- **Opt-in: share with the maintainer** (Settings › This device, off by default) sends counts and typed, redacted notes to `POST /v1/reports` on `aive-relay`. The exact text is shown first; sending every day is a separate switch, also off.
- `aive serve` can join a compute pool (`AIVE_COMPUTE=1`; it takes work only with `AIVE_COMPUTE_SHARE=1`).
- The open project can be exported as a `.ive` file (Settings › Setup file).
- **Add the coding suite's schedules** in Schedules. Your own copy of a suite hive stands in for the built-in one.
- A certificate of your own for remote join is a field on the Host desk (a PKCS #12 file and a password file); the password is never stored.
- `aive serve` runs schedules from a schedule store of its own; every step that asks still waits for you.
- `aive-mcp --http` serves the MCP bridge over Streamable HTTP on loopback (port 41245) with its own bearer token.
- **`aive_session_read_file`**: a joined session with no working copy can read its step's files.

### Security

- A hook or pipeline file is changed only when the plan you approve has a `May change:` line naming it. OpenCode's workflow file follows the same rule.
- **The compute relay can no longer read your tasks.** Envelopes, progress and results are sealed end to end to devices you **paired** by comparing codes in Settings › Other devices (`aive serve`: `AIVE_COMPUTE_PAIRED_NODES`, replacing `AIVE_COMPUTE_ALLOWED_NODES`). There is no plaintext path and nothing is shared with older clients or relays.
- A script reaches only the tools its step names.
- Redaction catches a Telegram bot token inside an API address and a password written into an address. The desktop crash log is owner-only.
- Context from outside sources and repositories is scanned for prompt injection. A flagged artifact gets one warning line before its text; nothing is removed (`docs/THREAT_MODEL.md`).
- A dispatched GitHub Actions run is checked to be the workflow that was asked for.

### Platform and build

- Azphalt packages build with `@azphalt/azp` 0.7.0, from 0.5.0.
- Emulated Java behaviour (regular expressions, `HashMap` order, UTF-16 hashing) is gone from the Rust memory code; redaction and habit scans run up to a few hundred times faster (`docs/RUST-DE-JAVA.md`).
- The swarm's per-frame beat, glow, motion and lights are computed in Rust, and meshes cross to the renderer as leased native memory instead of copies.
- The Kotlin in-memory and Settings memory stores are deleted; every bank is Rust's.
- `multiplatform.yml` (Build and Deploy) is the release pipeline and no longer reports as CI.
- **The browser build of the app is removed**, with its Wasm targets and SQLite worker. The website keeps the intro, apps, privacy and terms pages.
- **The run loop is decided in Rust.** One run machine settles readiness, dispatches, reconciles reports, enforces deadlines, role budgets and spend caps, applies the failure policy and takes your pause, rewind and approval commands; Kotlin gathers facts and carries out what it answers (`docs/RUST-ENGINE-RUNLOOP.md`).
- **The memory layer runs in Rust and the Kotlin one is deleted**: banks, recall, consolidation, associators, the Memory Web and its layout, procedures, habits and replay. A missing native library is an error (`NativeCoreUnavailable`), with no Kotlin fallback.
- The Android emulator smoke test is removed from CI, and Live Runtime Verification runs only when started by hand.
- The modules compile against Android API 37.1, which had blocked every Play release build since 2026-12-19.
- Read paths for old memory records are removed.
- Android builds are 64-bit only (`arm64-v8a`, `x86_64`).
- The 3D world's meshes, layout, memory selection and render frame are built in Rust; the mycelium is drawn as instances, 117 MB of vertices down to 5.5 MB with the same look.
- Workflow readiness, retry backoff and the journal's hash chain are computed in Rust.

## 2026-12-20

### Hive and screens

- A desktop window has three columns: popup windows at the left, the chat in the middle, dialogs at the right. A dialog moves across when its side is full.
- Child windows have a back button at the top left. Windows are swiped sideways, not vertically, and scroll arrows show where there is more.
- The log says a repeated line once, with a count, and a cause in full once per run. Each of the Queen's suggestions is a message of its own.
- **Update notices are messages, not dialogs**, never offer an older version, and leave when they are out of date. The desktop app checks GitHub every six hours and only tells you.
- **Motion** is a slider from none to all, stepped down when frames run long. The desktop follows the operating system's reduce-motion setting.
- **Adjust to this device**: a low battery, heat or little free memory turns down motion, detail and memory work.
- A creature's card shows the notes it sent and received.
- Settings › This device can show, copy and erase the desktop's local crash log. Nothing is sent.
- Most interface text, the starting roles and the catalogs are string resources, ready for translation.
- Clickable rows have roles for screen readers and 48dp targets. The memory search no longer covers the header on a phone, asks no longer stack on top of each other, and the chat background is dark enough to read on.
- Startup failures say the reason plainly.
- **The chat log says what happened**: failures, retries, approvals, and what agents say to one another, with the Queen in a voice of her own. Selecting a creature narrows it to that role.
- A message in the mailbox opens the chat at that spot, and a new ask opens the chat to itself.
- "Keeper" is now "you", or "the user" where an agent reads it. The feed's button says **Start** or **Continue**, and the plan card says **Approve**.
- An empty feed suggests an objective.
- Back and Escape close whatever is on top. Hives that cannot be opened are said so, with **Try again** and, for damaged data, **Start fresh**, which keeps a copy.
- Settings › Log chooses how many lines come back at start (0 to 200) and writes lines memory does not hold yet to the selected swarm's memory.
- The chat shares a phone's screen with open windows and never reaches the header; dialogs stay below it.
- Dialog tabs stand down the side, and wide pages have one navigation, the bottom rail.
- **The world is seen through a macro lens**: the selected creature, or the Queen, is in focus, the rest softens with distance, and names blur with their creatures. The camera always travels instead of jumping, and zoom works at any time.
- Detail goes where you look: the selected and working creatures and the memories nearest them are drawn whole. The world steps its detail up or down by how the device keeps up.
- The world lays out at most 6,000 memories; the rest stay in the bank and the Memory place.
- Creatures are smaller than the Queen, and the memory network's strands stay visible from far away.
- Buttons, tabs and sliders have names for screen readers and 48dp touch areas, and Sources can be reordered without a drag.
- A horizontal drag turns the view the right way on Android.
- **The 3D world is the only screen.** The rail, header, Keeper's room, 2D hive, flowchart and Mermaid views, old inboxes and the old widget kit are gone. Where the world cannot be drawn, a plain message says so and the controls around it still work.
- **Creature rendering**: colours, body kind, pores and hitchhikers come from each creature's seed; links are sculpted axons; the selected creature is ringed and named.
- The water behind the colony is deep and mixed, colours are strong, and the memory network is a faint web of your real notes and links.
- **Light shows what the run records**: a used memory flashes blue, a pulse travels to whom a creature talks, a working creature beats, a finished one bursts once its context is in memory, and the Queen pulses while she works.
- Tardigrades carry a finished creature's spores to memory and patrol the network. With motion off they are not shown.
- Marks for a held output, a fevered or sick Echo, a creature waiting on you, and a strand that waits for a failure.
- **A rail of places** along the bottom of every layout, with Settings at its end: Colony, Train, Memory and Evolve, each drawn when there is something to do in it.
- **Settings is split by place.** Evolve holds the ways to a model, Memory the memory settings, Colony the hives, repositories, schedules and artifacts; Settings keeps this device, other devices, chat bots, traces, Entire and the setup file.
- **Asks are cards or messages in the world, not dialogs**: a tool's consent, an MCP server's question, an update, a crash report.
- A mailbox envelope at the top right counts what waits on you. The Queen can be selected at any time and has a card with **Quiet** or **Helpful**.
- **The creature's card** has Overview, Steps, Role and Memory tabs with real measures only: instructions, preferred Source, body, notes written and read, **Assign work** and **Run again from here**.
- **Evolve** lists hatched children to adopt, improvement proposals to adopt, dismiss or undo, and what the stable hatched.
- **The log** is plain lines over the water, can be folded and resized, and a line takes you to what it is about.
- Dialogs on a phone share one dock and no longer overlap.
- Camera controls open on request, with a **Mouse / Trackpad** choice. The keyboard, pinch and two-finger pan work.
- The first run offers a tour and asks you to choose your first creature.
- One typeface, Azrienoch, everywhere.
- New app icon, banner and store artwork.
- Tapping an installed Store listing asks before it removes it.
- The noun for one execution is **swarm**, and pausing is **Rest** and **Wake**.
- The custom splash screen is gone.

### Runs and the Queen

- **A step that can write to a linked repository waits for you to approve its plan** by default, whichever agent runs it.
- **Re-plan** and **Revise** on a live hive: the planner proposes added steps, or the Queen answers your objection. What the revision gate flags reaches you as a message; a rejected revision changes nothing.
- A revision may not remove or weaken an approval or verification step.
- A specialist can propose a step (**Add the step** / **No**); it can never hand work to another agent.
- **Disputes** collect each party's assessment before showing any, rotate the facilitator, keep objections across turns and restarts, and go to you while a material objection is open. Messages say who was persuaded and which cited facts were checked.
- Agents' notes to each other can state a basis (observation, inference, opinion), cite evidence and name more than one cause; all are shown as unverified. Waking an idle specialist is rate-limited.
- Specialists keep a record of verified skills. You can name one for a role and take tools away from it, never add any.
- You are told, with the reason, when a hive rests, cannot go on, is stopped or fails.
- A copy of a hive can be edited step by step (add, rename, duplicate, remove) and copied as a card.
- A step that checks work goes to a different provider from the one that made it, when there is one. A reject blocks only when it carries evidence, and a failing retry no longer overwrites output that passed.
- The Antagonist may make three pleas a run, up from two.
- **Stop** asks once, in place, before it ends the steps in progress.
- Two corrections from you to one role can become a proposed standing instruction in Evolve.
- Fixed two launches in the same millisecond overwriting each other.
- **Edit a hive's dependency strands in 3D** on a copy. **Orchestrate** starts a named hive, **Merge** continues from two or more runs, and a first goal can carry a repository.
- The colony lists what a live hive still needs, with **Done**, **Drop** and a line to add one.
- **The Antagonist** is always present. It reviews a run by itself, argues that one role is not capable, and may ask to take over that role's unstarted work, once a run, if the Queen is persuaded or you approve. Its body appears only while it has a case or a takeover.
- **Reviewers pollinate**: each review they can be credited with breeds an unadopted child of the reviewer and the producers it reviewed. Other hatched children can also take traits from extra parents.
- **Trophic support**: a role is fed when its work is read and approved, and the credit is shared among the producers. A starved hatched role can be retired, never deleted (off by default).
- Observed traits (cost, tolerance, resilience, signal) are read from finished runs, and a creature's partner tasks beyond its synaptic capacity cost it integrity.
- **Echo** counts memory a role wrote itself, criticism returned to it, and contagion from a septic producer. The Queen, the Nanny and the Antagonist see each role's numbers.
- Writing roles must record an unlikely pair of memories to work from, or say why none (`docs/Bisociation.md`).
- **Every swarm has the Queen.** One without her is given her when it is saved or started.
- A plan can have three parents: the Queen's draft and two other planners', merged and checked. With one Source, or one that answers only a few requests a minute, she plans alone.
- A hatch can have up to three parents, chosen for fit and for being new.
- A run that has started can be amended: finished and running steps never change, and the Queen can give a blocker its own step. A follow-up hive inherits what its parent still needed.
- **A repository is never required to run a hive.** With none linked, repository roles work in text.
- The Queen says what each creature works from, and the app's own docs are bundled for her to read.
- In a swarm that teaches the app, the creatures write the tour's lessons and the Queen mends or revises them as it runs. It asks "With me so far?" and never tests you.
- **Have every result reviewed** is a switch when you start a hive.
- A step whose effect may have happened before a restart is escalated as "Outcome unknown after restart" instead of being repeated.
- A retry after a provider failure waits 5 s, doubling to 60 s. Tasks behind a failed one end as cancelled with the reason, and output that breaks its contract says so.
- A spend cap already reached starts no new creature.

### Memory and habits

- **Memory and habit learning are always on.** Settings › Memory loses Consolidate now, Pause consolidation, Remember and Learn habits.
- **Memory is never deleted**: no Clear all memory, no forgetting an episode, no raw-history retention, no caps and no dedup. Import and restore only add.
- **Memory is not a tool**: `aive_memory_search`, `aive_memory_read` and `aive_memory_propose` and their routes are gone; an agent's one command is `/remindme`.
- Everything a session says is banked whole, with progress, plan, completion and usage events; long chats are stored in shards and nothing is scrubbed on the way in.
- What the memory layer supplies is banked too, naming the memories recalled, and carries no "untrusted" note.
- A headless memory engine: `aive memory bank | cues | drain`.
- A decline restarts a habit's count instead of disqualifying it. Quarantine, the promotion ladder and the ledger caps are gone; how many runs form a habit is set in the Habits panel.
- A read-only text habit replays with no model call and no approval; a habit with effects asks each time until you approve its continued use, which you can turn off.
- Repeated actions whose arguments vary fold into one memory with slots, and a later memory that says both sides of a contrast folds the pair.
- **Sleep.** Heavy memory work waits until the swarm is idle: napping clears the backlog, sleeping does the long passes, and deep REM finishes in the background after the app closes (WorkManager on Android, a tray icon with Quit now on the desktop).
- When idle, an installed MiniLM model gives memories a second, better vector, used to re-rank recall and to link memories close in meaning. The built-in embedder stays the default.
- The most urgent memory work goes first, and waiting work gains weight, so small jobs no longer wait behind a long pass and upkeep is not starved.
- Settings › Memory › **Recall from entry points** (off by default) reads a small subgraph instead of the bank.
- Very large banks are searched as sign bits and re-scored from disk.
- Settings › Memory lists what the memory does on its own when idle, how often and at what cost.
- **Idle creatures sort memory** (off by default): free roles weigh how relevant a note is to them; the weight only breaks ties in that role's recall.
- **Bisociate** in Settings › Memory, on a memory and on a hive row shows unlinked memory pairs and the engine's prompt for each. You choose the reach and which writing roles are asked for a pair.
- The Store lists text data packages. An installed mechanism lexicon suggests mechanisms for new notes, which you accept or dismiss.
- Settings › Memory shows what the agents wrote to one another, their claims, the specialists, and open objections in disputes, which you can close. You choose how long notes are kept (an hour to 30 days; default one day).
- Settings › Memory can import chat history, write a memory by hand, export notes or one file, back up to a sealed `.aive-memory` file and restore it.
- Settings › Memory shows the consolidation queue with parked entries to retry, which swarm's bank is shown, one memory with its earlier wordings and links, the on-device models and the engine of each stage.
- A **Habits** panel: formed habits and sequences, your own words on each, approval and revocation for replay, and procedure export and import.
- What an agent recalls is saved with its session, and memories recalled together are linked.
- Recall's vectors are saved in the bank, so a restart no longer embeds every memory again, and one index is kept and updated instead of rebuilt after every commit.
- Fixed memory work that ran phones out of memory and froze them at start-up: tag lookups, index builds and pair summaries no longer run on the main thread or walk the whole bank each time.
- One unreadable bank no longer stops consolidation for the rest.
- Fixed on-device memory models that could not be downloaded.
- **The Memory Web**: every memory drawn as a mind map and readable as linked notes, with export to Obsidian markdown.

### Sources and tools

- A rate-limited Source waits as long as its provider asks (up to an hour), and its row says how long and why. LLM7 is paced at one request a second.
- A refusal from a keyless Source no longer switches it off for good, and a reasoning route that ends before writing an answer is asked again with no output cap.
- Google AI Mode names why it cannot answer (sign-in, consent, a human check, no AI Mode) instead of timing out, and the desktop no longer sends a made-up browser name.
- The app explains that Google refuses sign-in inside a chat site's window, and to use email.
- **One row per vendor in Sources.** Claude, ChatGPT, Gemini, Grok and Kilo each have a page with every way in: key, web account, free link and command-line agents.
- A Source that fails for good (rejected key, spent balance) is switched off and waits under **Disabled**, with the reason in the chat.
- Installing local agents on a phone queues, and the chat log shows what the installer prints, how it ended and why it failed.
- Importing a setup file asks before it moves memory work to a hosted source.
- A failed store search says it failed instead of "Nothing found."
- **Claude, ChatGPT and Gemini through your own account**: sign in once, no API key, chat and research only (`docs/Web-Sessions.md`).
- **Add my own endpoint**: Ollama, LM Studio or any OpenAI-compatible address. Plain http is for this computer and private networks only.
- **Use my subscriptions first**, and **Allow Sources that bill every call** (off). A creature set to a command-line agent that cannot run fails and says why, instead of using a paid key.
- Command-line agents are in the Sources picker, and can be signed in on a phone.
- **GGUF models** from the Store run on a phone through `llama.cpp` (`docs/Local-GGUF.md`).
- **LFM3-1.7B and LFM3-VL-2B** can be installed from the Store and run on Android, and **Liquid AI** is a hosted Source (`docs/Liquid-LFM3.md`).
- **Meta Muse** is a Source and **Muse Code** a local agent.
- The Azphalt Store is a section of its own: a tap prepares a package and shows its signer and what it may use, and only **Install** installs it.
- Free Sources no longer stop after ten seconds on a phone, and a free allowance that comes back by itself is a rate limit, not a spent balance.
- MCP servers can be added by registry search, address or command, checked and removed, and spend caps are set in Sources.
- **Artifact folders**: save a run's artifacts to a project folder by hand or automatically (`docs/Artifact-Folders.md`).
- **Command-line agents run on the phone** in a hidden Linux runtime, downloaded on the first install.
- Goose and Crush join the command-line agents, and BlockRun the free Sources.
- A request too long for a Source moves to another one instead of being retried. Google AI Mode on Android takes a long request as an attached file.
- A free Source that answers with no text hands over to the next one.

### Schedules, hosts and other devices

- **The collective answers on an OpenAI-compatible API** on loopback (`GET /v1/models`, `POST /v1/chat/completions`), with streaming. It is advisory only and has no tools; hanging up cancels the turn.
- **Host tie-in.** Claude Code, Codex, Gemini CLI and Antigravity can list and request schedules, packages and repository plans; every write waits for you on the Host desk (Settings › Local agents).
- **A host session can work as a role**: it joins, takes steps and hands back results as outside content. A role that writes a repository submits a change, checked and applied on its own branch.
- `aive desk` is the Host desk in a terminal, for `aive serve`. Requests nobody answers are declined after ten minutes, never allowed.
- Joining from another computer, off at every start: TLS with a pinned certificate, a one-time pairing code and an address allowlist.
- Plugins, skills and MCP settings for those hosts are generated from one catalog (`docs/Host-Plugins.md`).
- **Role kits**: a command-line agent works with its role's skill or instruction file, in its worktree for that run, or in its own user folder if you opt in, with Check and Remove. Kits can come from the Store or from a pinned commit of a git repository, skills and agents only.
- Compute relay tasks are sealed to the devices you allow, so the relay cannot read them. On Android this needs version 12.
- Work sent to other devices runs again; claimed work used to expire and requeue forever.
- The desktop resolves spreadsheet and SQL surfaces and runs local JavaScript steps, as Android does.
- Settings gains Schedules, Remote agents, Chat bots, Artifacts, Traces, Entire, Local agents and Setup file.
- **Telegram and Discord bots** (desktop and `aive serve`): notifications, status and run control for one paired account, and a **Post to my chat** step behind an approval. No chat can approve anything (`docs/Chat-Bots.md`).
- A headless engine started with `AIVE_ALLOW_REMOTE_APPROVAL=1` lets the control API approve a waiting creature. It is off by default and can never reject or release.
- `aive serve` lists real Sources and runs the command-line agents you enabled.
- The desktop A2A server is off until you turn it on, and serves only HTTPS when open to the network.

### Security

- A proposal may not change CI or automation files.
- Trace-export headers move into the platform's protected store.
- Approvals inside an imported project file say they were not checked here.
- Messages from chat apps, peers and the API are marked with where they came from; only your own paired chat can give commands.
- The desktop app keeps a local crash log, `~/.aive/crash.log`, with keys and the home folder hidden.
- Desktop databases can be read by their owner alone.
- A project's file name can no longer name a folder on Windows.
- Closing a local MCP server ends the processes its launcher started.
- A run's event log is hash-chained, and the log says if it was changed after it was written.
- Each hosted model call records its model and a hash and length of the request, never the text.

### Platform and build

- Backwards compatibility is removed while the app is before 1.0: workflow snapshot upgrades, old database migrations and old settings keys.
- **A Rust workspace at `rust/`**: `aive-core` (simulation, hygiene rules, replay), `aive-ascii` (terminal renderer), `aive-cli` (terminal front end), `aive-runtime` (processes, MCP over stdio, hosted-LLM streaming over rustls) and `aive-ffi`.
- `aive-ffi`, the UniFFI boundary, is in the app; a missing native library is a named error, with no fallback.
- Rust TLS is `rustls-graviola`, pinned exactly.
- Kotlin 2.5.0, Compose Multiplatform 1.13.0, Gradle 9.9.4, ktor 3.6.3, LiteRT-LM 0.21.0, Play Billing 9.2.1 and the latest stable of the rest. JGit stays on 5.13, because newer ones need Android API 33.
- The phone's Linux runtime maps `/usr`, `/bin`, `/etc` and the rest into the guest, and a failed setup says which check failed.
- Windows and macOS installers run the desktop tests before packaging.
- The puppet-rig editor is removed.
- The privacy and terms pages are generated from `docs/PRIVACY.md` and `docs/TERMS_OF_SERVICE.md`.
- One Android `versionCode` scheme, the counter in `version.properties`, for the GitHub and Play builds.
- A main-thread watchdog and a start-up trace write to logcat (`AiveWatchdog`, `AiveStartup`), and the Play build's R8 mapping is uploaded.
- The release build runs the command-line app's and the MCP bridge's tests. Dependabot covers npm and cargo.
- The native crates use `jni` 0.22.
- The app has a page at `/apps/` with the newest installers.
- The Windows installer replaces an install of the same version.
- Fixed release builds that closed at launch, and out-of-memory closes on phones: phones build a lighter world, one at a time.
- The bisociation engine comes from `HereLiesAz/otherwise`, pinned at `v0.6.0`.
- A workflow watches the pinned Termux `proot` packages and opens an issue when they move.
- The palette comes from `conveyance-h2g2` 0.6.0.
- The minor version moves from 0.60 to 0.91, one for each feature merged since 0.60.

## 0.60 — from 2026-10-27

### Hive and screens

- **What it made** lists every artifact of a run as creatures finish, with a filter, Copy and Open.
- **All runs** opens a list of every run of every project, with a status filter.
- Back closes the creature first, then goes back the way you came.
- **New words on every screen**: swarm for the workflow and hive for its goal; **Queen**, **Nanny**, **Source**, **Story**, **Messages**, **Orphan**, **Breeds**, **Nursery** and **Shop** (`docs/Vocabulary.md`).
- **The first launch is one form**: the goal, your own key if you want one, and **Start**. Asked to teach the app, the Queen runs a guided tour over the real screens, and that swarm is your first hive.
- **Creatures are born**: only the next generation is drawn, as eggs that hatch when the engine releases their steps. One creature walks between a role's ordered steps.
- **Edit** adds, removes and rewires creatures, with Undo, and turns a creature over to show its step. A new hive can be drafted from a description or started from a saved one.
- **A run's timeline** has a waterfall of every attempt with its tokens and cost, the events, the memory view and the full log by source and role.
- A role lists what it has done across every run.
- A creature's card says its state, Source, place in the plan and which creatures feed it, and it opens the role's editor for lasting changes.
- Wide windows get a rail, docked panels and pages for Messages and settings. Tablets, Chromebooks and the web app use the wide layouts from 600dp.
- Settings have six parts, with **Reduce motion**, **Always show labels** and swatches for the ground.
- A failed action shows a plain notice instead of flipping the app to STOPPED, and names and counts are links to where they are changed.
- Fields suggest what you typed there before. The text stays on this device, and one switch turns it off.
- The app is set in **Azrienoch**.

### Runs and the Queen

- **Approved habits replay**: a text habit answers with no model call, one with effects is proposed as ordinary steps behind their own approval, and an agent can call one with `/habit`.
- **The first-launch tour** opens at once with fixed chapters, waits on what the swarm does and rings the creature it is about. **Teach me** replays it.
- **The plan is reviewed before a run exists**: the Queen drafts it, a reviewer approves it or sends it back, and nothing starts until you press **Start**. It survives a restart.
- The Queen checks a plan in code against what you wrote and set (step limit, approvals before anything that changes a repository, available roles).
- She prefers the smallest plan that will do and offers **Use one creature instead** or **Use a swarm instead**.
- She looks at what is already connected before she plans, and may ask once to search an agent directory, showing the exact words. A switch turns this off.
- **The Queen speaks in Messages**, Quiet by default or Helpful. She can offer one change at a time to a running swarm with **Go ahead** and **No thanks**; she never offers to loosen an approval.
- She keeps **blockers**: what must still be made or obtained before the hive's goal is reached.
- **Disputes** between creatures start only when both agree to her approach, can use one bounded research or test, and otherwise come to you.
- **The Nanny's** reports, freezes and findings reach you in Messages, and what goes unused is carried to the next run.
- **Effects are approved one by one.** A step that sends, changes a connected source or pushes always asks, showing the concrete effect. Delegation, offered after repeated approvals of the same creature's plans, covers only plans and steps without effects.
- A step that can change things waits for you when its inputs hold outside or unknown content. Every input is labelled with where it came from.
- A repository change needs an approval a person actually granted; a skipped or conditional one no longer counts.
- **Budgets stop spending**: a token budget for each role, a dollar cap for each run and each hour. Only cost a Source reports counts.
- Token budgets are small, medium or large, and you set what each size means.
- **Time allowed** for a creature, automatic by default and learned from finished attempts. At twice the allowance the attempt is stopped and treated as timed out.
- **Pause, Resume and Stop** a live run, **Rewind to here** in place, and **Run again from here** or **Change what it made** on a finished one.
- Cancelling a run also cancels its GitHub Actions runs, nested runs and leases on other devices, as far as it can.
- **Thirty-seven starting roles**, up from eight, and starting templates for documents, tables, research, code, media briefs, gated messages and more, each with a checked output (`docs/Step-Templates.md`).
- Image, audio and video steps say they make briefs, not media.
- Templates and roles improve by generations, with evidence, and can be reverted.
- **A training swarm** turns a generic role and a domain into a specialist with sourced lessons. Nothing is adopted without your approval.
- **A self-improvement cycle** reads the swarm's own history and only proposes. Approve, dismiss or revert its proposals in one list (`docs/architecture/SELF_IMPROVEMENT.md`).
- **Your instructions** on each role, and for the Queen, are added to every prompt but cannot override approvals, budgets or permissions.
- A reviewing step that states `VERDICT: reject` or `revise` holds the work after it.
- **A coding suite** of eighteen hives, six of them scheduled and read-only (`docs/Coding-Workflows.md`).
- **A short-film hive** (desktop, with OpenAI and ffmpeg): storyboard, frames, review and an `.mp4`, with an image budget (`docs/Short-Film.md`).
- A failing script, test or deployment fails only its own step, and a started external run is never started twice.
- An agent can ask with choices, a confirm, a short form or a table, drawn only from the app's own controls (`docs/Agent-UI.md`).

### Memory and habits

- **Memory arrives by itself.** Agents get a cue cloud, key phrases and summaries that go deeper as they stay on a topic. `/remindme` sends the session so far to memory; `/deliberate` is gone.
- The whole session is banked, with the agent's thinking and your messages in the middle of it.
- A role's lessons arrive by association, not as a block in every prompt.
- **Habits**: an operation done three or more times is offered as facts, never as an instruction. You can flag it, let it stand, replace it or override it, see its log and propose it as a step (`docs/architecture/HABITS_AS_MEMORY.md`).
- An agent can record a decision on a habit with a `HABIT-DECISION:` line, ignored when untrusted content was in front of it.
- A condensed memory that lost its sources' values or negation is declined, and a failing model behind a clerk is given time to recover.

### Sources and tools

- **Google AI Mode** is a Source you can add on Android and the desktop: no key, one answer a question, no tools. The Queen can ask it, after your yes, when she researches a plan.
- **More command-line agents**: Antigravity, Grok Build, GitHub Copilot CLI, Cursor, Amp, Kilo Code, OpenCode and Aider. A missing one with an npm package has an **Install** button.
- Every connected Source has a switch that turns it off and keeps its key.
- The first hive runs on the free Sources, without a permission dialog first.
- A routing gateway's one-off refusal is asked again, twice at most.
- The app-integration LiteRT-LM model can be installed.
- **Keyless Sources start on**: a new install can feed a hive at once. One switch turns them all off, and a line says prompts sent to them leave the device and may be logged.
- **Local command-line agents (desktop)**: Claude Code, Codex, Gemini CLI and Qwen Code under your own login, only after an approved plan, in their own git worktree (`docs/Local-CLI-Agents.md`).
- **Failover**: out of credit, a rejected key, a rate limit, a timeout or being offline moves the work to the next Source and says so. A pinned creature stays with its Source.
- A creature's Source is chosen on its role: **Auto** or one connected Source. Each step shows which one answered it.
- Errors are classified by status and code before words, so a bad request no longer reads as "Out of credit".
- Ollama Cloud says when a model needs credits.
- **Tools from MCP servers**, by address or, on the desktop, by command. A server's tools run only after you allow them, once a run or always, and a tool that deletes data asks on every call (`docs/architecture/MCP_HOST.md`).
- An MCP server can ask you for input during a call you allowed, and its long tasks are followed to their result.
- **Script sandbox** (desktop, off by default): an agent's short JavaScript calls its MCP tools in one step, with no network, files or system access.
- Hosted Sources use prompt caching and report cached tokens (`docs/architecture/PROMPT_CACHING.md`).
- The desktop runs a workflow's tests itself in a Local Git project, after an approval.
- Each coding task in a Local Git project makes its own commit on the run's branch.
- **On-device small tasks**: LiteRT-LM runs Qwen2.5-0.5B-Instruct on Android and desktop, preferred over ONNX Runtime. Both reuse a role's prompt prefix, and both are given memory's recall.
- The Store's Android signature check no longer depends on the device's own cryptography. Four packages that repeated a built-in are removed.
- A local MCP server that sends one line over 8 MB is stopped, and its last error output is shown.

### Schedules, hosts and other devices

- `aive sources` and `aive agents` list and manage Sources and agents. Changes work only from a terminal at that computer, never over the control API.
- **A Claude connector** (`connector/`): a read-only remote MCP server over the relay, with Google sign-in, that shows device status, the swarm, its story and what waits for you (`docs/Connector.md`).
- **The headless `aive` command line**: `run`, `resume` and `serve` work without the desktop UI (`docs/CLI.md`).
- **Hives run on a schedule**: off until you turn one on, only while the app is open, once for any number of missed slots. A time of day is typed in the device's own time zone.
- A schedule can start on a web call to the desktop's A2A server or on new mail, with a minimum gap and a daily cap (`docs/Scheduled-Workflows.md`).
- **Other agents can use The Aive through MCP** (desktop): a stdio bridge to a control API that is off by default, on loopback, with a token for each install. Approvals can never be decided over it (`docs/MCP.md`).
- **A2A**: connect a remote agent by its Agent Card and give it to a role; the desktop's own A2A server publishes a card and takes work with a token. Its results are treated as outside content (`docs/A2A.md`).
- The A2A server can be opened to the local network, with an allowance for each computer and at most 6 workflows a minute.
- **Look for orphans** searches SearchA2A's public agent catalog; what a listing says of itself is labelled as unverified.
- A hive can be shared and restored as a **hive card**, without keys.
- Compute says why a device is not taking pool work, **Require external power** works on the desktop, and a hot phone declines relay jobs.
- Remote access is in the GitHub Android build only.
- Hosts lists your other devices.

### Security

- A lost provider key asks you to reconnect instead of making a new one silently.
- A desktop without a system key store keeps keys for the session only, unless `AIVE_ALLOW_PLAINTEXT_SECRETS=1` is set.
- Only the relay's owner can revoke another device or re-enrol a revoked one (`AIVE_RELAY_OWNER_TOKEN`). Remote leases refuse GitHub Actions work.
- A setup file cannot move the compute relay, a pairing, a publisher pin or a model's address without saying so.
- An imported `.ive` file's roles never overwrite yours. Installing an older version of a package needs your approval.
- Fixed a package id, and a file name from an Android folder import, that could reach outside its own folder.
- OpenCode's workflow no longer shows the repository token to its install step.
- Replies, streams, packages and downloads are read with size limits.
- Fixed several ways a paid call could run twice or go uncounted: the observer's retry, the tool loop, memory interrupts and the image pipeline.
- Remembered text and MCP settings are left out of Android backup.

### Platform and build

- CI builds only on a merge to main.
- **The licence is Apache-2.0**, in place of PolyForm Noncommercial 1.0.0. Bundled third-party code, data, fonts and models keep their own.
- Settings, files and names written only by older builds, and the app's retired name (`haive`), are no longer read.
- One version line everywhere: GitHub, desktop and Google Play take it from `version.properties`. It is the first line of the settings.
- One GitHub Release for each minor line holds every build's APK and installers.
- The Kotlin/JS web target is removed; WebAssembly is the only web build, and ONNX Runtime Web runs on it.
- A reinstall on Android starts fresh, and an upgrade forgets which screen was open but keeps drafts.
- A copy installed from Google Play is told to update through Play, not from GitHub.
- Every native library is aligned for 16 KB pages.
- The runtime and the workflow database no longer run on the UI thread.
- One unreadable workflow record is kept aside instead of marking the whole store corrupt. Unreadable stored lists are kept too, never overwritten.
- Settings that grow (memory journal, schedules, inference state, lineage) are capped or stored in chunks, so they no longer hit the desktop's 8,192-character limit.

## 0.9.6 — from 2026-09-19

### Hive and screens

- Every node is drawn as a creature; the older sprites are gone.
- Drafts, navigation, appearance and settings are kept across restarts.
- Android draws edge to edge.

### Runs and the Queen

- **Plan approval belongs to the engine**: the plan is drafted first, and the run begins only after you approve it. A held plan survives a restart.
- **A run can continue an earlier run or combine several**, and the run list shows the lineage.
- **Nested workflows** run as child runs, up to four levels deep, and loops are refused.
- Local orchestration is exact code, with one small on-device decision model for the few calls that need judgement, instead of a 0.5B model for each role.
- The agent router stops choosing a provider after three failures in a row, and a step with no criteria needs verification instead of passing.

### Memory and habits

- **A Memory screen on every platform**: the pipeline live, engines for each stage, the queue, on-device models, and forget, export and import. Desktop and web now have memory.
- **Memory is organised by run**: a run reads the memory of the runs it continues, then its project's, and nothing outside the project.
- Every session has a summary tree, and every link between memories a short summary of the two.
- **Memories that disagree are never merged.** Both are kept and recalled together, until an agent deliberates and names one (`/deliberate`).
- Similar memories are condensed into a new version, and the originals are kept as history.
- Memory answers inside a session: an agent follows a `#tag` or says what it wants to remember, and summaries come back mid-session where the provider allows it.
- Recall gives rare words more weight, understands synonyms, and links memories that keep surfacing together.
- Memory stages run on built-in clerks with no download, and read text with WordNet and a part-of-speech tagger. Each stage can use a hosted provider instead. The first trained memory models are no longer offered.
- Raw history is kept unless you cap it by size or age.
- Memory moved to SQLite. Consolidation no longer stalls on ordinary sessions.

### Sources and tools

- **OpenCode as an automatic coding agent** for GitHub repositories: it runs on GitHub Actions with a free model and no key, and hands back a pushed `aive/opencode-*` branch and a patch. Installing it needs your approval.
- New hosted providers with free tiers: Ollama Cloud, Z.ai, Cloudflare Workers AI, and Kilo Gateway, LLM7 and OVHcloud with no key.
- Planning runs on the linked cloud provider, on Android and the desktop. The on-device planner and its 3.86 GB download are gone.
- The Jules provider is removed, and any stored Jules key is deleted.
- The Store offers hosted language models and, on Android, on-device models (ONNX, LiteRT, MediaPipe, Sherpa-ONNX, Vosk) with verified, resumable downloads, updates and rollback.
- Hosted providers stream, and ask the model for its visible reasoning. Reasoning is billed as output.
- Roles can share CSV, TSV, XLSX, public Google Sheets, SQLite and Mermaid data, and run JavaScript or Python steps on it.
- A failed task records the provider's own error.

### Schedules, hosts and other devices

- **Remote Access (Android, off by default)**: your own IDEaz on another device can run prompts and start workflows here, end to end encrypted, with a pairing code (`docs/Remote-API.md`).
- Compute-pool workers check every lease again before running it, and a repository change on another device needs the same approval as a local one.

### Security

- API keys are not sent over plain `http://` except to this computer and private networks, and macOS keychain writes no longer put the secret on a command line.
- The web app encrypts saved credentials.
- Crash reports of GitHub builds are off by default; Play builds have no reporter.
- The installed-Gemini accessibility bridge (GitHub builds) shows what it reads before it asks for access.
- BouncyCastle is pinned to 1.85, which fixes five advisories.

### Platform and build

- Projects save and load as portable `.ive` files.
- **The GitHub Android build is now `com.hereliesaz.aive`**, the same as Google Play. Installs under `com.hereliesaz.haive` are a separate app and do not upgrade in place.
- Update checks: the Play build asks Google Play, the GitHub build opens the release page. The app never installs an APK itself.
- Every module compiles to Java 21 bytecode, and Android release builds are shrunk with R8.

## Foundation — before 0.9.6

### Added

- Compose Multiplatform apps for Android, desktop, JavaScript and WebAssembly.
- A workflow domain and runtime that do not depend on one provider.
- The Jules provider.
- Company roles for planning, implementation, testing, review, recovery and release.
- Durable runs with retries, escalation, approval gates, artifacts and progress.
- An animated workflow mindmap that follows the live run, with an inspector.
- The Aive's brand and icons, and a privacy policy.

### Changed

- The product was renamed from Geministrator to **The Aive**, and the repository to `aive`.
- The Android application ID is `com.hereliesaz.aive`.
- Progress belongs to a task's run, not to an agent.
- `main` is the product branch.

### Removed

- The source trees of the earlier IDE.
- Text backup snapshots made by the repository, and their workflow.
