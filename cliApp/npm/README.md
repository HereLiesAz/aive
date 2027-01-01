# @hereliesaz/aive

`aive` and `aive-cli` for the terminal, with their own Java runtime.

~~~sh
npm install -g @hereliesaz/aive
aive run --help       # the engine
aive-cli              # the full-screen view
aive-update           # fetch the newest release
~~~

The first run downloads the release's archive for your computer: Linux x86-64, Windows x86-64 or macOS on Apple silicon. Not yet published to npm. To use one built here (`./gradlew :cliApp:standaloneCli`), set `AIVE_CLI_ARCHIVE` to its path.
