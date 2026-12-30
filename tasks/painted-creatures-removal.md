# Delete the painted creatures, the breeds and the shop

Done 2026-12-30, on the owner's word: the painted set is "an old design. All of that needs to be deleted"; "Yes, delete the breeds and shop too, once #2022 lands." **Checked by searching for callers only: not compiled and no test run.**

- [x] The painted rigs, `breeds.json`, `creatures.json`, the puppet code and `tools/creature-genome/` with its CI step
- [x] Breeds, the stable, the starter choice, the hatching notice, the Body choice
- [x] The shop and the Google Play Billing library
- [x] Strings, tests, docs, store and legal text

`docs/swarm-terrarium/` and `tasks/breed-names-proposal.md` went earlier, in #2024.

**Kept:** the nine 3D bodies, the queen, the clerks, the Antagonist, the mycelium, `docs/references/`, hatching from runs, and `NodeCreatureRoleClassifier.kt`, which was on the list but is what tells a reviewer's role by its name (`CreatureNeeds.kt`, `ReviewerPollen.kt`).

**Hatching:** the refusal of unlike parents went with the breeds. The pair is now the two that did the most work and can combine (*proposed*). The risk above a 60% match is ruled and not built.

## Left to the owner
- [ ] Turn off any `breed_…` products live in the Play Console, and update the listing, content rating and data safety answers there
