# Artifact folders

A project's artifacts can be saved to a folder the keeper picks. Off until a folder is chosen.

## Where

Swarm › **Artifact folder** (offered where the platform has a folder picker, for the project that is open) chooses, changes and stops the folder, and switches **Save as they are made** on and off. Choosing a folder switches it on. **Save everything made** writes every artifact of every swarm in the project at once, whatever was written before, and says how many files were saved. There is no button to save one artifact: Swarm › **Files** copies its text or opens its link.

## What is written

One subfolder per run, `run-<n> <hive name>` (`run-<last 8 of the id>` if the run's number is not known). Files are named `<creature> - <label>.<ext>`; the extension follows the media type (markdown by default). An artifact with no text but a link is written as a short note naming the link. Nothing is ever overwritten: a taken name gets ` (2)`, ` (3)`.

## Rules

- The folder is per project and per device, kept in this device's settings, never in the project, an export or a `.ive` bundle.
- A repository is not needed.
- Saving as they are made covers the active run only; an artifact already written is not written twice.
- Desktop: a folder chooser; paths are checked to stay inside the chosen folder. Android: the system folder picker (persistent permission).

## Code

`ArtifactFolders.kt` (settings, planner, saver, `ArtifactFolderHost`), `DesktopArtifactFolderService`, `AndroidArtifactFolderService`; the hook is `ApplicationRuntime.saveArtifactsAsMade`.
