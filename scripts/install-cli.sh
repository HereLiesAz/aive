#!/bin/sh
# Installs aive and aive-cli for this user, with their own Java runtime (docs/CLI.md).
# With a file named, installs that archive; otherwise the newest release's. Linux and macOS.
set -eu

repo=HereLiesAz/aive
case "$(uname -s)" in
    Linux) os=linux ;;
    Darwin) os=macos ;;
    *) echo "This script is for Linux and macOS; on Windows use install-cli.ps1." >&2; exit 1 ;;
esac
case "${PREFIX:-}" in
    *com.termux*) echo "The bundled Java does not run in Termux. Build aive-cli there: cargo build --release -p aive-cli" >&2; exit 1 ;;
esac
case "$(uname -m)" in
    x86_64 | amd64) arch=x86_64 ;;
    arm64 | aarch64) arch=aarch64 ;;
    *) echo "There is no package for $(uname -m)." >&2; exit 1 ;;
esac

home="${AIVE_CLI_HOME:-$HOME/.local/share/aive-cli}"
bin="${AIVE_CLI_BIN:-$HOME/.local/bin}"
# Only an earlier install is ever replaced.
if [ -e "$home" ] && [ ! -d "$home/runtime" ] && [ -n "$(ls -A "$home")" ]; then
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
    printf '#!/bin/sh\nexec "%s/bin/%s" "$@"\n' "$home" "$name" > "$bin/$name"
    chmod +x "$bin/$name"
done
echo "Installed aive and aive-cli in $bin."
case ":$PATH:" in
    *":$bin:"*) ;;
    *) echo "Add $bin to your PATH." ;;
esac
