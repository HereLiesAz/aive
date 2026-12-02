# Repository search and role customization

Both halves are engine features that lost their screens in the consolidation into the world (0.91). The logic stays; the world offers part of it.

## Connected repository selection

`RemoteRepositoryDiscoveryClient` (`RepositoryDiscovery.kt`) searches the connected GitHub or GitLab account and returns `RepositorySuggestion`s, owned repositories first, with the default branch. `App` still takes the search (`onSearchRepositories`) and the platforms still build it, but nothing in the world calls it: the world launches a swarm with no repository, and the locator field, its search dropdown and the local-folder picker went with the launch form. Attaching a repository to a goal from the world is planned and waits on the keeper's answer on how it should be done (`tasks/consolidation-plan.md`, "Repositories on a goal").

What is in the world: Settings > **Repositories** keeps the token for repository services (`RepositoriesSection.kt`; see [Repository services](Repository-Services.md)).

## Roles

The saved role collection is authoritative for new workflow construction. Starter tasks and injected test and environment-planning tasks resolve roles by authority rather than assuming a fixed built-in role id. Deterministic system workers and repetitive programmatic executors are outside the collection.

`ApplicationRuntime.saveRole`, `saveRoleCollection` and `resetRoleCollection` keep the full set of editable properties (identity, description, standing instructions, provider preference, required capabilities, authorities), but the role editor and roster screens are gone. What the keeper can change in the world is two fields of an agent role, on the **Role** tab of the creature's card: the keeper's standing instructions and the preferred Source. They apply to runs that start afterwards.

Removed roles are retained internally as disabled definitions so historical or already-running workflows can still resolve the role they were created with. Resetting restores The Aive's built-in role definitions and order while retaining removed custom definitions only for historical compatibility.
