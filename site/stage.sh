#!/usr/bin/env bash
# Stages the static GitHub Pages site into OUT (default: build/pages), as deploy-pages in
# .github/workflows/multiplatform.yml publishes it, minus the web app (/app/), which that job adds
# from the Wasm build. Run it locally and serve OUT to preview, e.g.
#   site/stage.sh /tmp/pages && python3 -m http.server -d /tmp/pages 8000
#
# Layout:
#   /             site/index.html, site.css, sw.js (retires the old puppet-rig worker)
#   /assets/      the banner (from branding/) and the Azrienoch subset (checked in, see below)
#   /apps/        site/apps/ (installer links)
#   /privacy/     generated from docs/PRIVACY.md by site/legal_pages.py (the Android manifest and the connector name this URL)
#   /terms/       generated from docs/TERMS_OF_SERVICE.md the same way
#
# site/assets/azrienoch-latin.woff2 is a Latin subset of the app's variable font. Regenerate it with
#   pyftsubset shared/src/commonMain/composeResources/font/azrienoch_vf.ttf \
#     --unicodes="U+0020-007E,U+00A0-00FF,U+2013-2014,U+2018-201D,U+2026,U+00B7" \
#     --flavor=woff2 --layout-features='*' --output-file=site/assets/azrienoch-latin.woff2
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
out="${1:-$root/build/pages}"

mkdir -p "$out/assets"
cp "$root/site/index.html" "$root/site/site.css" "$root/site/sw.js" "$out/"
cp "$root/site/assets/azrienoch-latin.woff2" "$out/assets/"
cp "$root/branding/aive_banner.png" "$out/assets/aive_banner.png"
cp -R "$root/site/apps" "$out/apps"
# The privacy and terms pages are built from the Markdown, not copied: nothing is kept by hand.
python3 "$root/site/legal_pages.py" "$out" "$root"

missing=0
for staged in \
  index.html site.css sw.js \
  assets/aive_banner.png assets/azrienoch-latin.woff2 \
  apps/index.html apps/aive.png \
  privacy/index.html terms/index.html; do
  if [ ! -s "$out/$staged" ]; then
    echo "::error::Missing or empty Pages file: $staged" >&2
    missing=1
  fi
done
exit "$missing"
