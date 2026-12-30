# The graph of tags

**As built.** Code: `aive_memory::bank::tags`; recall uses it in `GraphRecall::with_tags`.

## What is a node

A tag, and nothing else. A tag is a word or name of the chat, as written, in lower case. It has one record in a bank however often it is said.

A memory is not in the graph. It holds a list of its tags, and that list is its context. Saying something again adds an entry to a list, never another record of the tag.

The only links are between tags. Two memories are never linked because they are alike. What a bank still links between memories:

| Link | Why it is kept |
|---|---|
| `ConsolidatedFrom` | what a merged memory was made of |
| `Diverges`, `Attests`, `VariantOf` | what contradicts what |
| `Summarizes`, `Categorizes`, `Outlines` | what a summary, category or outline is of |
| `AssociatedWith` | only the bridge the keeper makes by hand |

## Which tags are linked

The graph decides; no number does. Two tags alike in meaning at all (by the vector model) are linked **unless some third tag is nearer to both than they are to each other**. A tag in a crowd gets a few links; a tag that joins several crowds gets many. A new tag cuts the links it stands between and makes its own, so the graph is the same whatever order the tags came in.

## Weight

A merged memory holds every tag of its members, each at the sum of the weights they held it with. So a memory's weight on a tag grows with how many of the memories it was made from held it, and a rare tag is never lost.

## Recall

1. Words, tags and vectors rank the memories.
2. Up to three memories whose surroundings are like the best result's are added (`Contexts`).
3. Up to three more are added through the tags: the question's tags and the best result's tags lead to the tags linked to them, and those to the memories that hold them.

What 2 and 3 add comes last and displaces nothing.

## Where it is

On disk. A tag's vector is read only when a new tag is linked. Recall reads the links of the tags in question and the lists that hold them. The words memories are found by are on disk too (`memory_term`); how often a memory says one is counted from its text when it is scored.

| Table | Holds |
|---|---|
| `memory_tagged` | the memories that hold a tag, and how heavily |
| `memory_node_tag` | the tags a memory holds: the same from the other end |
| `memory_tag` | a tag's vector and its links, each with how alike the two are |
| `memory_term` | the memories that hold a word |

A list is packed: a row holds many members, most of them one byte, rather than one pair. A tag counts as part of every project that says it.

A bank of an older schema is not converted. The first writer to open it moves it, whole, to `<name>.schema<N>` and starts an empty bank.

## Measured

One real chat of 172 KB (751 memories, 73 questions; an answer counts when a result is from the same goal as the question):

| | |
|---|---|
| RAM for the bank and recall | 0.3 MB |
| File, with the vectors of memories and tags and the tag links | 4.8 MB in schema 5, 28 times the chat; not measured again since |
| Questions answered | 92% |
| Time per question | 43 ms |

- Why memories are not linked to each other: with stored links between them, the same 37 questions were answered 84% of the time, and 89% without.
- The tags add little on top of the contexts on this chat: 92% to 92–93%.
- Why no chosen number of links: on a word list, the graph's own limit found 37% of related words and a flat ten links each found 41%. The graph's needs no number to be picked.
- Finding the pairs to consolidate took 0.2 s at 751 memories and 6.5 s at 6,008.

### How large a bank is

`cargo bench --locked -p aive-memory --bench bank_size` makes chats from a fixed seed, puts them through the clerks into a bank file, and asks it 40 questions from a new process. It takes about a minute after it is built. All sizes are bytes for each 1,000 bytes of chat; the times are from one cloud machine.

Schema 5, with no graph kept:

| Sessions | Chat | Memories | Tags | Stored per 1,000 | Held per 1,000 | Resident per 1,000 | First recall | Recall |
|---|---|---|---|---|---|---|---|---|
| 1 | 13 KB | 315 | 176 | 41479 | 2762 | 361598 | 13 ms | 5.7 ms |
| 10 | 133 KB | 2279 | 894 | 25298 | 1993 | 66343 | 118 ms | 42.6 ms |
| 100 | 1335 KB | 18536 | 4734 | 21469 | 1459 | 22518 | 769 ms | 403.3 ms |

Schema 6:

| Sessions | Chat | Memories | Tags | Stored per 1,000 | Graph per 1,000 | Held per 1,000 | Resident per 1,000 | First recall ever | First recall of a run | Recall |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | 13 KB | 315 | 176 | 28814 | 1714 | 2762 | 396428 | 18 ms | 9 ms | 6.0 ms |
| 10 | 133 KB | 2279 | 894 | 14329 | 1228 | 1993 | 66559 | 123 ms | 44 ms | 41.9 ms |
| 100 | 1335 KB | 18536 | 4734 | 10346 | 901 | 1459 | 17337 | 933 ms | 416 ms | 446.6 ms |

- **Graph** is the graph of vectors, kept beside the bank ([Bounded memory](BOUNDED_MEMORY.md)). Schema 5 made it again on the first recall of every run.
- One chat pays for the empty tables: a page of 4 KB each, about 135 KB in all.
- The same questions had as many answers before and after.
- What is left at 100 sessions, for each 1,000 bytes of chat: 3,886 vectors, 1,985 text and ids, 1,156 memories, 635 the index of texts, 304 the word index, 233 tag vectors' numbers and links, the rest other records and indexes.

What made it smaller:

| Was | Is |
|---|---|
| a vector for each memory and each tag | each vector once, however many say those words (12,626 for 18,536 memories and 4,734 tags) |
| a row for each word, tag, episode or link of a memory | packed lists |
| a summary deflated alone | deflated after the chat it was made from |
| ids split once | ids split at every colon, so each start is stored once |
| what a column says, also in the body | said by the column alone |
| a 64-bit hash of each text in its row and again in an index | a 32-bit hash in the index; the text itself decides |
