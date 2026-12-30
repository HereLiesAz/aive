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
| `memory_tagged` | which memory holds which tag, and how heavily |
| `memory_tag` | a tag's vector |
| `memory_tag_link` | the links |
| `memory_term` | which memory holds which word |

A bank of an older schema is brought to this layout in place when it is opened; every memory stays. A tag counts as part of every project that says it.

## Measured

One real chat of 172 KB (751 memories, 73 questions; an answer counts when a result is from the same goal as the question):

| | |
|---|---|
| RAM for the bank and recall | 0.3 MB |
| File, before vectors | 2.7 MB |
| File, with the vectors of memories and tags and the tag links | 4.8 MB, 28 times the chat: 1.3 MB tag vectors, 0.8 MB text and ids, 0.4 MB word index, 0.4 MB tag links, 0.3 MB memory vectors, the rest records and indexes |
| Questions answered | 92% |
| Time per question | 43 ms |

- Why memories are not linked to each other: with stored links between them, the same 37 questions were answered 84% of the time, and 89% without.
- The tags add little on top of the contexts on this chat: 92% to 92–93%.
- Why no chosen number of links: on a word list, the graph's own limit found 37% of related words and a flat ten links each found 41%. The graph's needs no number to be picked.
- Finding the pairs to consolidate took 0.2 s at 751 memories and 6.5 s at 6,008.
