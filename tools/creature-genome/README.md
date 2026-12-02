# Creature genome tools

Measures the node creature paintings and derives their genes, kinship, families, rarity and
breeding difficulty (`docs/Node-Creature-Genome.md`), then builds the breed catalog from that
lineage. The app reads only the catalog (`breeds.json`); the painted genome loci are the design's
and are not read at run time.

~~~
pip install numpy scipy pillow
cd docs/swarm-terrarium/characters
python3 ../../../tools/creature-genome/extract.py /tmp/genes.json
python3 ../../../tools/creature-genome/lineage.py /tmp/genes.json /tmp/lineage.json
python3 ../../../tools/creature-genome/breeds.py
~~~

`docs/swarm-terrarium/lineage.json` is that output with the genus names added by hand (family
numbers from clustering are not stable across re-runs, so names are assigned after review).

`breeds.py` reads `docs/swarm-terrarium/lineage.json` and the rigs in
`shared/src/commonMain/composeResources/files/rigs/`, and writes
`shared/src/commonMain/composeResources/files/breeds.json` (the catalog `Breeds.kt` loads).
Prices and mutation scores in it are placeholders; breeds added by hand go in the same file with
the same fields.
