# Sleep: short-term memory while awake, consolidation while asleep

Status: **design**, from the owner's proposal of 2026-12-15. Nothing here is built. It is the plan the owner asked to see before any code.

## The idea

The owner's model (see [`RECONSOLIDATION.md`](RECONSOLIDATION.md)): consolidation is what sleep is for, and it is slow, costly work. So the app should do the same.

- **Awake** (the app is open): it builds *short-term memory*. Experience is banked as it happens and can be recalled at once, but it is not yet rewritten, condensed or tied into the web.
- **Asleep** (the app is closed, or the device is idle and charging): a background service does the *heavy consolidation*, exactly as designed, with no keeper waiting on it.

## Why this fits what we found

On the phone, the memory layer's own consolidation (`MemoryLayerController.drainBank` looping `consolidateOne` while the app is open) is what filled the heap and froze the screen. Whole-bank passes (pair summaries, associators, rewrites) ran beside the keeper's work. Moving them out of the foreground removes the contention rather than tuning it.

## What stays awake and what sleeps

Awake (cheap, bounded, per episode): deposit the episode and its sections; the quick clerks that give an episode its first tags and phrases; recall by recency, keyword triggers and the saved vectors; the recollection record (what was recalled is banked with the session).

Asleep (heavy, whole-bank or model-bound): condensation; pair summaries; consolidation rewrites and detail spill; the deliberation absorber; the lexical, programmatic, valid-time and category associators; the recollection linker; embedding new memories; vector compaction.

The split follows the queue: an episode's early stages are awake work, its later stages and every whole-bank pass are sleep work. The exact stage boundary is the first thing to settle against `MemoryQueueEntry.stage`.

## Where sleep runs

- **Android:** a periodic `WorkManager` job with constraints: charging, device idle, battery not low. It opens each bank (they are separate SQLite files) and runs the same `AgentMemoryLayer.consolidateOne` loop, then stops. A hosted clerk (a model reached over the network) additionally needs an unmetered connection, and the keeper's hosted-consent setting still governs it.
- **Desktop:** on a quit that the keeper allows, and on a schedule while idle, through the same loop; a small background process or the app's own idle timer.
- **Fallback while awake:** if the keeper leaves the app open and untouched for a long idle stretch, it may sleep in place. A manual "Sleep now" in Settings > Memory.
- **Web:** out of scope.

## What does not change

Memory is add-only; clerks add and never judge truth; a memory never grows; every superseded version stays in history; the queue is the single source of work and survives a kill. Sleep changes *when* the stages run, not what they do. An interrupted sleep resumes from the queue, as a failed drain does now.

## Open questions for the owner

1. Is recall while awake allowed to see short-term memories that have not been consolidated? (Proposed: yes; they are real memories, just unrewritten.)
2. Should a keeper be able to say "sleep now", and see what the last sleep did (a short journal line)?
3. For hosted clerks: do they run only while asleep (cheaper, delayed) or may awake work use them for the first tags?
4. How long may short-term memory wait before the app insists on a sleep (a cap on the awake backlog)?
