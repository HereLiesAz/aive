# Memory language resources

Static data the programmatic memory clerks read (see `docs/architecture/MEMORY_DETERMINISTIC_SEMANTICS.md`).

| Output (`shared/src/commonMain/composeResources/files/`) | Script | Source | License |
|---|---|---|---|
| `aive-wordnet-v1.txt.gz` | `build_wordnet_lexicon.py` | Princeton WordNet 3.1 (nltk_data `wordnet31`) | WordNet License; the full notice is embedded in the file |
| `aive-pos-tagger-v1.txt.gz` | `train_pos_tagger.py` | Universal Dependencies English-EWT | CC BY-SA 4.0; the weights are an adaptation and carry the same license (notice embedded) |

UD English-GUM is not used: its UD release is CC BY-NC-SA (non-commercial).

Rebuild, in order (the tagger reads the WordNet file for its features):

~~~
python3 tools/memory_lexicon/build_wordnet_lexicon.py
python3 tools/memory_lexicon/train_pos_tagger.py
~~~

Both downloads cache under `build/` and are pinned by SHA-256. Output is deterministic (fixed seed, gzip mtime 0): rebuilding the
WordNet file gives the shipped one byte for byte (checked 2026-12-29). The shipped tagger was trained before its corpus was pinned: release
2.17 has the same words and the same accuracy (94.4% on its test set) but gives slightly different weights. Retraining rewrites
`pos_tagger_golden.tsv`; the test in `rust/crates/aive-memory/src/consolidate/pos_tagger.rs` compares the tagger with it.
