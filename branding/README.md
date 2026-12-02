# The Aive brand assets

This directory contains the canonical brand sources for The Aive.

## Canonical sources

- `aive_logo.png` — current color logo and icon source: the creature, its pupil at the exact centre of the canvas
- `aive_monochrome.png` — the same shape in white on transparency
- `aive_logo_source.png` — the keeper's original art (336 x 672); the two above are cut from it

Desktop/Web icon sizes are generated deterministically from `aive_logo.png` by the Gradle brand pipeline.

Generated platform derivatives live under each module's `build/generated/brand` tree and are not canonical source files. Desktop and Web consume those generated assets.
