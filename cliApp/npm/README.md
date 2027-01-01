# @hereliesaz/aive

`aive` and `aive-cli` for the terminal, with their own Java runtime.

~~~sh
npm install -g @hereliesaz/aive
aive run --help       # the engine
aive-cli              # the full-screen view
aive-update           # fetch the newest release
~~~

The first run downloads the release's archive for your computer. Not yet published to npm, and no release carries the archive yet; with one built here (`./gradlew :cliApp:standaloneCli`), set `AIVE_CLI_ARCHIVE` to its path.
