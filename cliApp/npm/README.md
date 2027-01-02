# @hereliesaz/aive

`aive` and `aive-cli` for the terminal, with their own Java runtime (in Termux, on Termux's).

~~~sh
npm install -g @hereliesaz/aive
aive run --help       # the engine
aive-cli              # the full-screen view
aive-update           # fetch the newest release
~~~

The first run downloads the release's archive for your computer: Linux x86-64, Windows x86-64, macOS on Apple silicon, or Termux on a 64-bit ARM phone (`pkg install nodejs openjdk-21` first). To use one built here (`./gradlew :cliApp:standaloneCli`), set `AIVE_CLI_ARCHIVE` to its path.
