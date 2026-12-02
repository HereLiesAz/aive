# Artifact folders

A project's artifacts can be saved to a folder the keeper picks. Off until a folder is chosen.

## Where

Status: the saving is built; the world has no control for it. The folder row on the hive's "What it made" (**Choose a folder**, **Save all**, **Save automatically**, each artifact's **Save**) went with the old shell, and no panel in the world replaces it yet. A folder already chosen on this device is still honoured, and `ApplicationRuntime.saveArtifactsAsMade` still saves as artifacts are made when automatic saving was on. Choosing, changing and stopping from the world is not built.

## What is written

One subfolder per run, `run-<n> <hive name>` (`run-<last 8 of the id>` if the run's number is not known). Files are named `<creature> - <label>.<ext>`; the extension follows the media type (markdown by default). An artifact with no text but a link is written as a short note naming the link. Nothing is ever overwritten: a taken name gets ` (2)`, ` (3)`.

## Rules

- The folder is per project and per device, kept in this device's settings, never in the project, an export or a `.ive` bundle.
- A repository is not needed.
- Saving as they are made covers the active run only; an artifact already written is not written twice. The keeper's own Save always writes, into a numbered file if need be.
- Desktop: a folder chooser; paths are checked to stay inside the chosen folder. Android: the system folder picker (persistent permission). Web: no folder service.

## Code

`ArtifactFolders.kt` (settings, planner, saver, `ArtifactFolderHost`), `DesktopArtifactFolderService`, `AndroidArtifactFolderService`; the hook is `ApplicationRuntime.saveArtifactsAsMade`.
