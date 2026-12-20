#!/usr/bin/env bash
# Regenerates (or, with --check, verifies) the committed Kotlin bindings of rust/crates/aive-ffi.
# The bindings are generated from the built library (UniFFI proc-macros, no UDL), so a changed Rust signature means
# running this script and committing the diff. docs/NATIVE-LIBRARIES.md.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
out="$root/shared/src/jvmNativeMain/kotlin"
cd "$root/rust"
cargo build --locked -p aive-ffi --features bindgen
target="${CARGO_TARGET_DIR:-$root/rust/target}"
case "$(uname -s)" in
  Darwin) lib="$target/debug/libaive_ffi.dylib" ;;
  MINGW*|MSYS*|CYGWIN*) lib="$target/debug/aive_ffi.dll" ;;
  *) lib="$target/debug/libaive_ffi.so" ;;
esac
dest="$out"
if [ "${1:-}" = "--check" ]; then dest="$(mktemp -d)"; fi
"$target/debug/uniffi-bindgen" generate --library "$lib" --language kotlin --no-format --out-dir "$dest"
if [ "${1:-}" = "--check" ]; then
  if ! diff -u "$out/uniffi/aive_ffi/aive_ffi.kt" "$dest/uniffi/aive_ffi/aive_ffi.kt"; then
    echo "The committed Kotlin bindings are stale: run scripts/generate-ffi-bindings.sh and commit the result." >&2
    exit 1
  fi
  echo "Kotlin bindings are current."
fi
