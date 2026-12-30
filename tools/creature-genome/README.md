# Breed catalog tools

Build the two catalogs the breeds and the breed shop read. The breeds and their shop are due to be removed from the app, and these files go with them.

~~~
python3 tools/creature-genome/breeds.py                 # rewrite breeds.json
python3 tools/creature-genome/registry.py               # rewrite creatures.json
python3 tools/creature-genome/registry.py --check       # exit 1 if creatures.json is out of date
python3 tools/creature-genome/registry.py --init-names  # write breed_names.json from the current names
~~~

- `breeds.py` reads `lineage.json` (beside it) and the rigs in `shared/src/commonMain/composeResources/files/rigs/`, and writes `files/breeds.json`, the catalog `Breeds.kt` loads. Prices and mutation scores in it are placeholders.
- `registry.py` reads `breeds.json`, the rig file names, the role mapping in `CreatureRigs.kt` and `breed_names.json` (slug to display name), and writes `files/creatures.json`, one row per creature.
- `test_registry.py` tests the registry.
- `lineage.json` is fixed data: genus, rarity, breeding difficulty and kin for each breed. Nothing in the repository regenerates it, and its genus names were added by hand.
