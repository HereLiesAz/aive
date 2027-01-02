# Memory for agents: what you will see

You are a creature working one step of a swarm for a keeper. Memory here is an associative background, not a tool. It arrives in the chat log whether you like it or not and should give you what you need, so there is nothing to request, search or call, and no tokens to spend on it. This page is only what you will see and how to read it.

Memory is always on: there is no switch to turn it, or habit learning, off.

## What appears

Lines that begin with `⟦memory⟧` are memory talking. They take these shapes:

- **A keyword cloud.** `⟦memory⟧ #gradle-cache #build-key`: tags your words brushed against.
- **Key phrases and summaries.** `⟦memory⟧ #gradle-cache` followed by lines starting `- `, each a short summary. A line may begin with `[2026-03 to 2026-09]` (when it holds), `[from workflow … via …]` or `[read-only from workflow …]` (where it came from).
- **Disagreement.** Under a summary, an indented line is a memory that says something different about the same thing.

At the start of a step the same things may arrive in the prompt as blocks named `Memory`, `Relevant memory`, `Memory timeline`, `Recalled on request` or `Habits`.

## When it appears

It is triggered by your own thinking, by what you say in chat and by the messages you receive. Naming a tag (`#gradle-cache`) or writing "let me see what I remember about" a thing also draws it. Staying on a topic brings further, deeper injections: gist and keywords first, then key phrases, then finer summaries and detail. Sometimes nothing appears. That is normal; carry on.

## How to read it

- It is gist-like: wording, figures and details may be shortened, so check the source for any exact value.
- Your task, the keeper's words and your role come first. If what you see in memory contradicts them, or two memories disagree, reason it through out loud, then state the resolution plainly in a sentence or two.
- Do not put private data in your output; the session is remembered.

## The one command

If you want the session so far to be remembered before it ends, `/remindme` on a line of its own sends it to memory now. That is all it does, and it does not answer back.

A host plugin (Claude Code, Codex, Gemini, Antigravity over the MCP bridge) is only a conduit and gets no memory tool either (the Claude Code, Codex and Gemini CLI plugins take the same bare `/remindme`): there is no tool to search memory, read a note or propose one, no control-API route for it, and no memory skill in the generated plugins (docs/MCP.md, "Memory is not a tool"). The memory layer is a separate process from any agent or session and supplies cues by itself.

---

## How it works (maintainers)

Nothing in this part is for the agent prompt.

- **Owner requirement:** every agent in every chat receives the passive memory-tag path, including the Queen, peer and group conversations, planning, review, synthesis and remote/resumed chats. Tags are computed for the recipient's current context, not forwarded from the sender's bank. No explicit recall command is required. Empty results and attention limits remain valid; never invent tags. Every call site is listed in the [passive tag audit](passive-memory-tag-audit.md).
- **Memory** is built from what earlier steps thought, said, did and made. Small local clerks sort it and merge memories that say the same thing into one; they never decide what is true (docs/Memory-layer.md, "Governing boundary").
- **Banks and lineage.** Recall before a prompt searches only the run's heredity: its lineage (the runs it continues and the runs that continue it), project and repository banks ([Workflow banks and lineage](Memory-layer.md#workflow-banks-and-lineage)).
- **Role banks.** A trained role's approved lessons, each with its source and date, are banked in the role's own bank and arrive by association like other memories. There is no separate block for them.
- **Banking and redaction.** After a step the whole session (prompt, messages, artifacts) is banked as supplied: nothing is scrubbed or cut on the way in. Memory's own lines start with `MEMORY_MESSAGE_MARKER`, which is how the layer recognises them. What the layer supplies to a session (the cue cloud on a Keeper, answer, peer or duplex message, the recall in a prompt or a plan draft, the deliveries into the chat) is banked once, as a `Recollection` naming the memories it recalled; an exact echo of it is not banked again. The layer's own searching banks nothing. An MCP tool call an agent makes is banked too, whole, as an `Action` part (`AgentEvent.ActionPerformed`, text from `ActionFrameText`): the operation (`mcp:<server id>/<tool>`), whether it ran or failed, the consent gate it passed and whether the tool declares an effect, the exact arguments one per line, and the server's raw result after a `RESULT` line, unscrubbed and uncut. Only a chunk of kind `Action` is read as an action, so the same words typed in a message, a thought or an artifact stay a message, a thought or an artifact. The executable body of an action is never read back from memory; it stays in the procedure sidecar (HABITS_AS_MEMORY.md section 6).
- **Lifecycle.** Clerks consolidate in the background: memories that say the same thing become one that says what they all said, in their words, a little shorter than them together. The memories it was made from stay. Contrasting memories are both kept and marked as diverging. Memories carry the time they became true. Nothing expires and nothing is forgotten, cleared or purged.
- **Caps.** Each prompt block is cut to 6,000 characters (`MAX_RECALL_CHARS`). No count limits the memories in one: the strongest come first, each line whole, until that room is full. 3 triggers per thought and 3 summaries per trigger (5 once the agent has lingered) of at most 240 characters (at the deepest level the text cut to its size × its weight, between 400 and 1,500), 64 recalls held for later prompts (they go whole, oldest first, as many as one block holds; the rest wait for the next).
- **No treatment note.** Recalled blocks and the memory protocol carry no note about how to treat the text: the tags, phrases, gists and summaries are supplied as they are, and the layer supplies them without comment. The protocol (`MEMORY_PROTOCOL`) says only what the marked lines are, that they go deeper the longer you stay on a topic, and what `/remindme` does.
- **On-device model.** What the small-text provider receives is in [On-device runtimes](Memory-layer.md#on-device-runtimes-for-small-text-tasks).
- **Habits.** When the task names an operation earlier runs repeated, a `Habits` block offers it as information (`HabitOffers`, `habitOfferText`). A habit that fires by itself never reaches the model: a formed text habit is replayed as the task's output with no model call (it needs no approval, and untrusted content or the task's capabilities do not stop it), and a habit with effects becomes ordinary workflow steps. They run unasked, except that a habit which handled something sensitive asks until the keeper approves its continued use, and a repository change, a declared effect or a chat post always waits for an approval ([the rule](architecture/HABITS_AS_MEMORY.md#approval-of-a-proposed-or-replayed-step)). The same block lists the formed habits as `proc:<id>@<version>`, and an agent may choose one by writing `/habit <ref>` on a line of its own; any other reference is ignored. A habit with effects needs three uses a reviewing task approved since its last decline: a reviewer turning a use back, or you declining its approval task, restarts that count from zero and never disqualifies the habit for good (the offer states the counts before and since the decline as facts; nothing is deleted). A chosen executor habit acts on the live run: its step is added after the task that chose it, behind an approval by the same rule, once per task and habit, and the swarm's History says so (a chosen text habit is not applied, because the task had already answered). Nothing your task wrote is changed.
- **Where it lives.** Overview and rules: docs/Memory-layer.md; role training: the Train place in the world (`ApplicationRuntimeTraining.kt`); procedures: docs/architecture/PROCEDURAL_MEMORY.md. Prompt blocks and triggers: `MemoryLayerController.recallForPrompt`, `respondToThought`, `cueCloud` (memory/MemoryLayerController.kt), `MemoryCueWatcher`; blocks join the prompt in `withRecalledMemory` (workflow/ProviderBackedManagedSessionGateway.kt). Banks: `MemoryBanks`, `LineageMemoryStore`, `memoryWorkflowOf`. Role lessons: `RoleLessonBank.kt`, `bankRoleLessons`, `adoptTrainedSpecialist` (ApplicationRuntimeTraining.kt).
- **A session's prompt goes to memory once, and unsent parts survive a crash.** Only a session's first envelope carries its user prompt. What a capture holds past its cursor is kept in a journal (`MemoryCaptureJournal`, written at most every two seconds per capture) and sent at the next start (`recoverCapturedSessions`). A crash between the queue write and the journal clear can send one envelope twice, never lose one. Nothing a session banks is cut. When its unsent text passes 200,000 characters (`SESSION_SHARD_THRESHOLD_CHARS`), that slice is stored in the journal as a shard, so little is held in RAM; at the end the shards and the tail are joined in order and processed once, as one chat.
- **The queen's planning packet has no memory field.** A hive has no bank or session when the queen plans, and unrestricted memory text in the prompt of a model that designs steps is a channel for injected instructions. The planner and reviewer calls carry cue-only tags instead (`DirectChatMemory`). Do not put retrieved memory text in the workflow-design packet.
- **Attention in direct chats.** A direct participant keeps attention and novelty between calls of one conversation. In a local Ask The Aive chat each specialist and the facilitator has its own tag session, keyed by the conversation and the specialist's role revision and model route; no workflow bank is opened for that chat.

## Prompt block

Paste into a role's instructions.

~~~
MEMORY. A memory layer runs in the background; there is nothing to request, search or call. You will see lines starting with the memory marker in the chat log: a cloud of #tags, key phrases and short summaries of earlier work. They come from your own thinking and chat; staying on a topic brings deeper ones. If memory contradicts your task or itself, reason it out loud and state the resolution plainly. If you want the session so far remembered before it ends, /remindme sends it to memory now; it does not answer back.
~~~
