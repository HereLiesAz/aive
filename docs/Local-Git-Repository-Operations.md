# Local Git repository operations

The Aive can link a local Git repository and run bounded operations on it through `TaskExecutor.RepositoryOperation`. On Desktop it is the folder itself; on Android it is a copy imported into app storage.

The **Repository** line under the goal field (`RepositoryChooser`) offers **Choose a folder**, and the chosen folder becomes the goal's repository (`parseRepositoryRef`). Swarm › Repositories holds only the GitHub and GitLab connections, not a folder. The desktop picker checks the folder with `git rev-parse --show-toplevel` first.

On Android, `fetch`, `pull`, `push` and `push-set-upstream` are refused in words (an imported copy has no credentials for the remote; use `export` and push from the original folder), and so are the two Entire operations.

Supported operation strings:

- `status`
- `fetch`
- `read-file-proposal-context`: a read-only immutable snapshot of literal regular-file paths in committed HEAD
- `commit-files:<proposal-task-id>:<new-aive-branch>` (or `:auto`): approved changes in a new branch, without touching the checkout or index
- `pull`
- `add-all`
- `push`
- `checkout:<ref>`
- `create-branch:<branch>`
- `worktree-branch:<branch>[@<base>]`: creates the branch from `<base>` (HEAD when omitted) in a new worktree at `<repo>-worktrees/<branch>` beside the repository, leaving the user's checkout, branch and uncommitted changes untouched; the artifact's `worktreePath`, `branch` and `headCommit` describe the new worktree
- `commit:<message>`
- `push-set-upstream:<branch>`
- `export[:<branch>]`: Android only: writes a branch's committed files (the current branch when omitted) back to the folder the repository was imported from, since an imported copy lives in app storage
- `entire-trail:<title>`: publishes the current branch to Entire and opens a Trail for it (`entire trail create`); see [Entire](Entire.md)
- `entire-mirror:</gh|et/owner/repo>`: mirrors a repository onto Entire (`entire repo mirror add --no-wait`); see [Entire](Entire.md)

Desktop command operations are parsed into fixed `ProcessBuilder` argument lists (the Entire operations run the `entire` command in the repository). The snapshot uses the platform reader (Git CLI or JGit) and produces a bounded JSON artifact; it never reads uncommitted contents, follows symlinks, or invokes a checkout. Repository operations are not arbitrary shell commands.

**Two runs never work in the linked folder at once.** `pull`, `add-all`, `push`, `checkout`, `create-branch`, `commit`, `entire-trail` and an `export` of the current branch use the folder's own checkout, and each goes on from what the last one left. So the first live run to reach one of them keeps the folder until that run ends (`LinkedFolderTurns`; kept across a restart), and such steps of any other run on the same folder wait, saying so. The other operations, and agents, which work in worktrees of their own, do not wait. A nested run works in its parent's turn. Test steps that run in the linked folder itself run one after another.

Each operation emits a `CommandOutput` artifact carrying repository metadata:

- repository source
- operation
- command
- exit code
- current branch
- current HEAD commit
- dirty-file count

## A checkpoint per task

Coding tasks run by the Local Git workspace agent (Desktop) each commit their own changes, so a workflow run leaves one Git checkpoint per DAG node that touched the repository:

- Each task works in its own temporary worktree, starting from the newest `headCommit` among its dependencies' artifacts (else the repository's HEAD).
- Its commit's subject is `Aive: <objective>`; the body names the task and the run as trailers:

~~~
Aive-Task: <task name> (<task id>)
Aive-Run: <workflow run id>
Aive-Task-Run: <task run id>
~~~

- The commit then lands on the run's branch, `aive/run-<run id>`: the first task's commit creates it, and each later task whose base is still that branch's tip fast-forwards it. A task that started elsewhere (a parallel sibling got there first), or a run branch checked out in some worktree, keeps the commit on the task's own `aive/<task run>-<id>` branch instead. Branches only ever move by compare-and-swap, with hooks disabled.
- A task whose patch leaves the repository unchanged makes no commit and no checkpoint; its `CommandOutput` artifact carries the unchanged `headCommit`, so later tasks continue from it.
- The task's `CodeChange` artifact records `checkpointCommit` (the commit's sha), `headCommit`, `branch`, and, inside a workflow run, `workflowRunId` and `taskName`. No screen shows the sha and branch: the creature card's Steps tab lists only the attempt, the tokens and how many artifacts the step made.
- With Entire recording on, each task's commit is attached as its own Entire checkpoint ([Entire](Entire.md)).

Evolve › Local agents › **Agent for a local folder** › **Read only** stops this agent before it writes: it reads the repository and plans, and makes no worktree, branch or commit.

Nothing is pushed. The Local Git workspace agent is Desktop only, so Android makes no checkpoints.

## Running tests (`TaskExecutor.TestRunner`)

On Desktop, a `TestRunner` task in a Local Git project runs its test command on this computer (`LocalTestRunnerClient`). The Android build registers no test runner; there, tests run through GitHub Actions or a script executor.

Because it runs repository code, the test task must come after a human-approval task, and that approval must have been granted in the run. Otherwise the task fails without running anything. Put the approval between the work that produces the change and the test:

~~~text
Implement (Local Git agent)  ->  Approve running tests (Human approval)  ->  Run tests (TestRunner "./gradlew test")
~~~

The command:

- is split into arguments without a shell. Single or double quotes group words (no escapes inside them). Shell syntax such as `&&`, `;`, `|`, `>`, `$VAR`, backticks, globs, `~` or a leading `NAME=value` is refused, not interpreted. On Windows, quote a path that contains `\`.
- defaults, when the task gives none, to the Gradle wrapper (`gradlew test`), else `npm test`.
- may name its program as a path (`./gradlew`, `scripts/test.sh`, resolved against the working directory) or by a bare name looked up on `PATH`.

Where it runs, from the newest upstream artifact that names one:

- the `worktreePath` of a `worktree-branch` operation, if it lies under `<repo>-worktrees/`;
- else its `headCommit` (for example the commit a Local Git agent made on its `aive/...` branch), checked out in a temporary detached worktree with hooks disabled and removed afterwards;
- else, when nothing upstream names one, the linked folder itself.

The process gets only an allowlisted environment (`PATH`, `HOME`, locale, temp folders, `JAVA_HOME`, Gradle and Android SDK locations, the Windows system variables) plus `CI=true`; provider keys and tokens are not passed. It is stopped after 20 minutes, when the app closes, or when its workflow stops polling it for two minutes (the run was cancelled or replaced); stopping ends the whole process tree.

The task completes when the command exits with 0 and fails otherwise. Either way it produces a `TestResult` artifact (the test report) with the command, working directory, result, duration and the last 32,000 characters of stdout and stderr, and metadata `exitCode`, `passed`, `timedOut`, `workspace`, `headCommit` or `worktreePath`, `stdoutChars`, `stderrChars` and `outputTruncated`. Downstream tasks, such as a reviewer or verifier, receive it as context. Runs are kept in memory, so a test still running when the app restarts reports Failed and is not run again on its own.

The test runner serves only this device's own runs; pool leases from other devices (distributed compute) cannot use it.
