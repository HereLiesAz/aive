#!/bin/sh
# Installs aive and aive-cli for this user (docs/CLI.md): with their own Java runtime on Linux and macOS, on Termux's Java
# in Termux. With a file named, installs that archive; otherwise the newest release's.
set -eu

repo=HereLiesAz/aive
case "$(uname -s)" in
    Linux) os=linux ;;
    Darwin) os=macos ;;
    *) echo "This script is for Linux and macOS; on Windows use install-cli.ps1." >&2; exit 1 ;;
esac
shell=/bin/sh
case "${PREFIX:-}" in
    # Android calls itself Linux, and has no /bin/sh to name in a script.
    *com.termux*) os=termux; shell="$PREFIX/bin/sh" ;;
esac
case "$(uname -m)" in
    x86_64 | amd64) arch=x86_64 ;;
    arm64 | aarch64) arch=aarch64 ;;
    *) echo "There is no package for $(uname -m)." >&2; exit 1 ;;
esac

if [ "$os" = termux ]; then
    [ "$arch" = aarch64 ] || { echo "The Termux package is for 64-bit ARM only." >&2; exit 1; }
    # The jars need Java 21: an older one already on PATH is not enough.
    [ -x "$PREFIX/lib/jvm/java-21-openjdk/bin/java" ] \
        || [ "$(java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n 1)" -ge 21 ] 2>/dev/null \
        || pkg install -y openjdk-21
fi

home="${AIVE_CLI_HOME:-$HOME/.local/share/aive-cli}"
if [ "$os" = termux ]; then
    bin="${AIVE_CLI_BIN:-$PREFIX/bin}"
else
    bin="${AIVE_CLI_BIN:-$HOME/.local/bin}"
fi
# Only an earlier install is ever replaced.
if [ -e "$home" ] && [ ! -d "$home/runtime" ] && [ ! -d "$home/native" ] && [ -n "$(ls -A "$home")" ]; then
    echo "$home is not empty and is not an aive install." >&2
    exit 1
fi

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
archive="${1:-}"
if [ -z "$archive" ]; then
    releases=$(curl -fsSL "https://api.github.com/repos/$repo/releases?per_page=100")
    url=$(printf '%s' "$releases" | grep -o "https://[^\"]*/aive-cli-[^\"]*-$os-$arch\.tar\.gz" | sort -V | tail -n 1)
    [ -n "$url" ] || { echo "No release has a $os-$arch package yet." >&2; exit 1; }
    archive="$tmp/aive-cli.tar.gz"
    curl -fL --progress-bar "$url" -o "$archive"
fi
tar -xzf "$archive" -C "$tmp"

rm -rf "$home"
mkdir -p "$(dirname "$home")" "$bin"
mv "$tmp/aive-cli" "$home"
for name in aive aive-cli; do
    printf '#!%s\nexec "%s/bin/%s" "$@"\n' "$shell" "$home" "$name" > "$bin/$name"
    chmod +x "$bin/$name"
done
echo "Installed aive and aive-cli in $bin."
case ":$PATH:" in
    *":$bin:"*) ;;
    *) echo "Add $bin to your PATH." ;;
esac
