# Delete the painted creatures, the breeds and the shop

The owner, 2026-12-30: the painted set is "an old design. All of that needs to be deleted"; the reference plates and the 3D creatures are current; "Yes, delete the breeds and shop too, once #2022 lands."

**Do not start until PR #2022 has merged.** It changes `SpatialWorld.kt`, `CreatureCard.kt` and `CreatureNeeds.kt`, which this touches. Start from `main` after that, in a pull request of its own, and trace every caller again first: this list was made on 2026-12-30 by searching, not by compiling.

## Goes
- [ ] `docs/swarm-terrarium/` (311 files, 98 MB)
- [ ] `composeResources/files/rigs/` (126 files, 13 MB), `files/breeds.json`, `files/creatures.json`
- [ ] The 2D puppet code: `puppet/`, `CreatureRigs.kt`, `MascotCharacterCatalog.kt`, `CreatureRegistry.kt`, `NodeCreatureRoleClassifier.kt`. `A2aDrifters.kt` and `WorkflowTerrariumProjection.kt` use its tables: give them what they need another way
- [ ] `tools/creature-genome/`, its step in `.github/workflows/android-ci.yml`, `tasks/breed-names-proposal.md`
- [ ] Breeds: `Breeds.kt`, `BreedParents.kt`, `StableHost.kt`, `StableUi.kt`, `CreatureBodyView.kt` if only the pickers use it, the starter choice and hatching notice in `WorldPlaces.kt`, the Body choice on the creature's card, the starter count in `SpatialWorld.kt`
- [ ] Shop: `BreedPurchases.kt`, `PlayBreedPurchases.kt`, their use in `MainActivity.kt` and `App.kt`, the billing library and permission if nothing else uses them
- [ ] The `Stable` argument in `Hatchery` callers, `ReviewerPollen.kt` and `SpatialOrganismMorphology.kt`. Without a breed, a founder's body already comes from its own settings
- [ ] Strings, and tests that cover only what is deleted
- [ ] Docs: the genome page's painted loci, breeds, rarity and lineage; Node-Creatures, Keepers-Room, Vocabulary, Navigation-Map, Ecology-and-the-Swarm, Swarm-OS, ARCHITECTURE, roadmap, BUILDING, index
- [ ] Store and legal text: `PRIVACY.md`, `TERMS_OF_SERVICE.md`, `RELEASE-CHECKLIST.md`, `store-assets/google-play/` (`LISTING.md`, `DATA_SAFETY.md`, `PERMISSIONS.md`)

## Stays
The nine 3D bodies, the queen, the clerks, the Antagonist, the mycelium, `docs/references/`, and hatching from runs.

## To watch
- Hatching refuses parents under 60% alike unless three breed genera took part (`fertilityAllowsPair`). The owner has ruled that backwards: it is *more* than 60% that carries risk. Remove the refusal with the breeds; do not keep it with the genera gone, or unlike parents could never breed.
- Any breed products live in the Play Console are the owner's to turn off.
