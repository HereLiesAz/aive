# Private repository

A private repository on your own GitHub account, `aive-keep`, made with your GitHub sign-in. It is off until you switch it on.

Built 2026-12-30; memory sync 2026-12-31. Not compiled or run when written.

## Switching it on

Settings → Repositories → GitHub, once connected → **Private repository**. The app makes `aive-keep` if it is not there. A token
pasted by hand needs the right to create repositories (the classic `repo` scope); the sign-in button asks for it already.

## What goes into it

~~~
files/<hive> <id>/<swarm>/<creature> - <label>.<ext>   what a swarm produces, as it is made
archives/<hive> <id>.ive                                a hive, when you archive it
backups/The Aive memory.aive-memory                     the sealed memory backup, when you ask
sync/memory.aive-memory                                 the sealed memory your devices share, when sync is on
~~~

- **Produced files** are sent while their swarm is live, one commit for what is new. An artifact that is only a link is written as a note
  naming it; pictures, film frames and other binary media are not sent.
- **Archives** are the same `.ive` file an export makes. Hives archived before the switch was on are sent when it is switched on.
  Open one with the app's ordinary project import.
- **Backups** are under Settings → Memory, beside the file backup: the same sealing and passphrase. One file is written; git keeps the
  earlier ones.

## Sync memory across devices

Under the private repository's switch: **Sync memory**, off until you switch it on. Switched on, it asks for a passphrase and offers
**Sync now**. On each device, switch both on, type the same passphrase and press it.

- **What goes.** What every swarm on the device remembers, sealed exactly as a [backup](PRIVACY.md) is. Not settings, keys, models,
  procedures and habits, the links between swarms, or the swarms and hives themselves. So what arrives from another device is searchable,
  and reaches a prompt before it only along the lineage this device already has.
- **The passphrase** is yours to type, on each device and each time the screen is opened. It is not stored, not sent, and has nothing to
  do with your GitHub sign-in. Lose it and the file cannot be opened; what each device already holds stays.
- **Merging** is the import's rule, both ways: what matches is discarded, what is new is added, and two versions of one record are both
  kept, on both devices. Nothing is replaced or removed.
- **A sync** brings the file in, then writes it again only if this device holds something it lacks. It writes only over the version it
  read, so a device that wrote in between is brought in first. A passphrase that does not open the file changes nothing on either side.
- **It runs when you press it**, with the app open. Nothing syncs by itself or in the background.

Limits: the sealed file must stay under 64 MiB, and git keeps every version of it, so the repository grows with each sync that writes.
Work a device had not yet consolidated when it synced is consolidated on each device that receives it, and each keeps both results.

## What it never does

- Nothing is sent to a repository that is not private; it is checked before every write.
- Anything shaped like a key is masked in produced files and archives before they are sent. The mask reads shapes, so a secret
  that looks like ordinary text would not be caught. Backups hold no keys and are sealed.
- Nothing is deleted from it, and nothing in it is read back except the backup you ask to restore and the memory you ask to sync.

If GitHub refuses something, its words appear under the switch, and the app tries again when those files or that archive next come up.

Code: `GitHubPrivateRepository.kt`, `memory/MemorySync.kt`, `memory/MemoryAdditiveImport.kt`,
`rust/crates/aive-memory/src/imports.rs`; tests: `GitHubPrivateRepositoryTest.kt`, `memory/MemorySyncTest.kt`.
