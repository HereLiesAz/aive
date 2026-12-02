# Artifact folders

A project's artifacts can be saved to a folder the keeper picks. Off until a folder is chosen.

## Where

Status: built, with a control. Settings › **Artifacts** (offered where the platform has a folder picker, for the project that is open) chooses, changes and stops the folder, and switches **Save as they are made** on and off. A folder already chosen on this device is honoured, and `ApplicationRuntime.saveArtifactsAsMade` saves as artifacts are made when that is on. The per-artifact **Save** and **Save all** on the hive's "What it made" went with the old shell and are not back; the web has no folder picker, so there is no section there.

## What is written

One subfolder per run, `run-<n> <hive name>` (`run-<last 8 of the id>` if the run's number is not known). Files are named `<creature> - <label>.<ext>`; the extension follows the media type (markdown by default). An artifact with no text but a link is written as a short note naming the link. Nothing is ever overwritten: a taken name gets ` (2)`, ` (3)`.

## Rules

- The folder is per project and per device, kept in this device's settings, never in the project, an export or a `.ive` bundle.
- A repository is not needed.
- Saving as they are made covers the active run only; an artifact already written is not written twice. The keeper's own Save always writes, into a numbered file if need be.
- Desktop: a folder chooser; paths are checked to stay inside the chosen folder. Android: the system folder picker (persistent permission). Web: no folder service.

## Code

`ArtifactFolders.kt` (settings, planner, saver, `ArtifactFolderHost`), `DesktopArtifactFolderService`, `AndroidArtifactFolderService`; the hook is `ApplicationRuntime.saveArtifactsAsMade`.
