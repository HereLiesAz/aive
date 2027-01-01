# Chunked prompts

Some sources take only so many characters in one message (Google AI Mode: fewer than 1,300) but keep a conversation. For those a long prompt can go in parts, as a person would paste a long text into a chat. `providers/llm/.../ChunkedPrompt.kt` does it.

**When it helps.** Only where the limit is per message and the source remembers what came before (a chat session, a browser thread). A source whose API is stateless and replays the whole exchange on every call (the hosted REST text APIs here) gains nothing: each call carries every part again, so the window is the same. For those, a prompt that is too long fails over to another source (`ErrorKind.InputTooLong`, `ProviderFailover`).

**How it goes.**

1. A prompt that fits goes as it is, with no wrapping.
2. A longer one is cut by `PromptChunker.split` into pieces of at most `maxMessageChars` minus a fixed wrapper, at a blank line, else a line break, else a full stop, else a space, and only then inside a word; never inside a surrogate pair. Joined, the pieces are the prompt exactly.
3. The first message says the request comes in N parts and asks for the single word CONTINUE after each part except the last. Every part is headed "Part i of N"; the last says it is the last, so the source answers.
4. After each part but the last the reply must be a continue (the word, bare or with a little around it). Anything else gets one nudge ("Part i of N was received. Reply with only the word CONTINUE."); if that fails, the prompt fails with a message naming the part. It is never guessed at.
5. More than `ChunkedPrompt.DEFAULT_MAX_PARTS` (20) parts is refused before anything is sent.

**Plugging a source in.** Implement `ConversationChannel` (`send(message): reply`, the source keeping the conversation) and wrap it: `ChunkingTextGenerationApi(open = { channel }, maxMessageChars = …)` is a `TextGenerationApi` that opens a fresh conversation per call.

**Google AI Mode sends parts.** It takes only messages shorter than 1,300 characters (`GoogleAiMode.MAX_QUESTION_CHARS`). `GoogleAiModeApi` sends a longer request as parts typed into one blank AI Mode page (`AiModePage.typeAndSend`), each ending in a line of its own (`[end of message N]`) that marks where its reply starts. Twenty parts carry about 20,000 characters.

**Past that, or where the parts do not go through, the request is attached as a file** (`request.md`, `AiModePage.attachDocument`) with a short question pointing at it. Only the Android view can attach: it answers the page's file chooser with a file in this app's private cache, deleted when the view closes. Where neither works, the error says "takes at most 1299", so the request fails over to another source and is never cut.

The page's controls are found by its own labels. None of this has been tried against the live page, and whether AI Mode waits for the last part is not known.

The signed-in chat sites driven through their pages (`WebChatDriver`) keep a conversation and could implement `ConversationChannel`, but no per-message limit is known for any of them.
