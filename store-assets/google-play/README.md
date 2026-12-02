# Google Play listing assets

The release-ready Google Play asset set is generated locally by `tools/play_store_assets.py`; no GitHub Actions workflow in this repository generates or uploads it. Pass exactly four captured screenshots:

~~~bash
python3 tools/play_store_assets.py --output-dir <dir> \
  --screenshot <shot-1.png> --screenshot <shot-2.png> \
  --screenshot <shot-3.png> --screenshot <shot-4.png>
~~~

The central Play release (`android-play-release.yml` in HereLiesAz/workflows) uploads only the release bundle, its mapping and release notes, so listing assets are uploaded to the Play Console manually.

The generator validates the Android adaptive icon structure (the launcher XML resolves the foreground, background and monochrome layers; every density's WebP has its size) and that at least 95% of each adaptive layer's artwork lies inside the centered 66dp safe circle, enforces a single-color Android 13+ monochrome layer, produces a 512×512 RGBA Play icon and a 1024×500 24-bit feature graphic from `branding/aive_logo.png`, three themed-icon previews from the shipped monochrome layer, and normalizes four captured production-UI screenshots to 24-bit PNG.

Current Google Play requirements verified by the generator:

- app icon: 512×512, 32-bit PNG, at most 1 MB;
- feature graphic: 1024×500, JPEG or 24-bit PNG without alpha;
- screenshots: at least two, 320–3840 px per dimension, longest side no more than twice the shortest;
- four screenshots at at least 1080 px are produced to meet Google's current recommendation-surface guidance;
- the adaptive foreground and monochrome layers keep their artwork inside Android's centered 66dp critical safe circle (a thin spike tip may reach past it);
- both adaptive launcher resources resolve the foreground, background, and monochrome layers used by the manifest.

The output directory also includes `validation-report.json`, which records the validated adaptive-icon contract, themed preview dimensions, Play icon/feature graphic dimensions, and the exact dimensions and color mode of all four production screenshots.

Screenshot captures use the real app (the Android build, or the Compose Web app under `/app/`), showing the 3D world with its HUD, not mock marketing UI.

Suggested alt text:
- World: "The Aive's 3D world: a colony of agent creatures around the queen's nucleus, with a rail of places along the bottom edge."
- Creature card: "A selected creature in the Aive's world, with its card showing state, focus and measures."
- World landscape: "The Aive's 3D world in a wide layout, with the creature card at the right and the places rail at the bottom."
- Asks: "A plan decision card over the Aive's world, asking the keeper to approve or send back a plan."
- Feature graphic: "The Aive creature, a rose starburst round a red pupil, large against black with faint strands reaching left, beside the words The Aive and Living swarm orchestration."
