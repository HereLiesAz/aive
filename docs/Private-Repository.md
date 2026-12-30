# Private repository

A private repository on your own GitHub account, `aive-keep`, made with your GitHub sign-in. It is off until you switch it on.

Built 2026-12-30. Not compiled or run when written.

## Switching it on

Settings → Repositories → GitHub, once connected → **Private repository**. The app makes `aive-keep` if it is not there. A token
pasted by hand needs the right to create repositories (the classic `repo` scope); the sign-in button asks for it already.

## What goes into it

~~~
files/<hive> <id>/<swarm>/<creature> - <label>.<ext>   what a swarm produces, as it is made
archives/<hive> <id>.ive                                a hive, when you archive it
backups/The Aive memory.aive-memory                     the sealed memory backup, when you ask
~~~

- **Produced files** are sent while their swarm is live, one commit for what is new. An artifact that is only a link is written as a note
  naming it; pictures, film frames and other binary media are not sent.
- **Archives** are the same `.ive` file an export makes. Hives archived before the switch was on are sent when it is switched on.
  Open one with the app's ordinary project import.
- **Backups** are under Settings → Memory, beside the file backup: the same sealing and passphrase. One file is written; git keeps the
  earlier ones.

## What it never does

- Nothing is sent to a repository that is not private; it is checked before every write.
- Anything shaped like a key is masked in produced files and archives before they are sent. The mask reads shapes, so a secret
  that looks like ordinary text would not be caught. Backups hold no keys and are sealed.
- Nothing is deleted from it, and nothing in it is read back except the backup you ask to restore.

If GitHub refuses something, its words appear under the switch, and the app tries again when those files or that archive next come up.

Code: `GitHubPrivateRepository.kt`; test: `GitHubPrivateRepositoryTest.kt`.
