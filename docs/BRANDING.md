# The Aive branding

The current Aive mark is defined by the source assets in `branding/`.

## Canonical assets

- `branding/aive_logo.png` — current color logo, icon source: the creature (a rose starburst round a ringed red pupil, with small lavender rings drifting round it), on transparency. The pupil's centre is the exact centre of the canvas.
- `branding/aive_monochrome.png` — the same shape in white on transparency (the Android 13+ themed layer, the remote-access notification icon come from it)
- `branding/aive_logo_source.png` — the keeper's original art, 336 x 672, from which both were cut (background noise cleared, the creature lifted out of its black, the pupil located at 171.6, 231.7). Re-cut from this file, not from the logo.

Desktop `.png`, `.ico`, and `.icns` package icons and Web favicon/PWA sizes are generated deterministically from `aive_logo.png` during the build (`buildSrc/.../BrandAssets.kt`). Stale checked-in Desktop/Web icon derivatives are not retained. They are not the bare logo: the creature sits on the same black as Android's launcher icons, in a rounded square (`BrandAssets.plate`).

- **Desktop:** `aive-icon-color.png` (512, the Linux package icon), `aive-icon.ico` (16 to 256, the Windows installer and executable), `aive-icon.icns` (16 to 1024, with the roughly one-tenth margin macOS icons keep), and `aive-icon-<size>.png` for 16, 24, 32, 48, 64, 128, 256 and 512. The app's window takes all of them (`DesktopIcons.kt`, set in `Main.kt`: `Window(icon = ...)` and `iconImages`), so the title bar, the taskbar and alt-tab each get the size that suits them, and the Dock or taskbar icon is set for a run that is not an installed app.
- **Web:** `aive-icon-64.png` (the tab icon, a rounded square) and full-bleed `aive-icon-192.png` and `aive-icon-512.png` (the installed app's icons, declared `any maskable` in `manifest.webmanifest`, whose background is black to match). The privacy and terms pages at the Pages root (`/privacy/`, `/terms/`) are generated from `docs/PRIVACY.md` and `docs/TERMS_OF_SERVICE.md` by `site/legal_pages.py` in the intro site's style (`site/site.css`), so they share its tab icon and nothing is kept by hand.
- **Elsewhere:** the apps page (`site/apps/aive.png`) uses the same plate.

The banner (`branding/aive_banner.png`, 1600×500, at the top of the README; the Play feature graphic `store-assets/google-play/feature-graphic-1024x500.png`, 1024×500, is the same painting) is made by `tools/play_store_assets.py` (`paint_banner`): black, the creature large and cropped by the edge with a dark red glow behind its pupil, a faint strand network reaching left (seeded, so it is the same every time), and the name in Azrienoch at weight 250, width 50, with a rose rule and spaced capitals beneath. Only black, cream and the creature's own colours are used.

The store and GitHub icon (`branding/aive_icon.png`, 512×512, the GitHub avatar; `store-assets/google-play/play-icon-512.png` is the same image, the Play icon) is the creature on black with the banner's dark red glow, painted by `paint_icon` in the same script from the whole logo canvas so the pupil is the exact centre. The launcher icons below are separate and unchanged.

Android's launcher icons are checked in, because the build does not generate them: the legacy and round icons (`mipmap-*/ic_launcher.webp`, `ic_launcher_round.webp`: the creature on black, the pupil at the centre, the longest spike's tip about 0.485 of the canvas from it) and the adaptive layers (`ic_launcher_foreground.webp`, `ic_launcher_monochrome.webp`: 108dp canvases, the pupil at the centre, the tip at 0.38, so the body is inside Android's 66dp safe circle and only a thin spike tip may be cut by a mask). The background layer is black. `ic_launcher-playstore.png`, `drawable/aive_logo.png`, `drawable/aive_monochrome.png` and `site/apps/aive.png` are cut the same way. `tools/play_store_assets.py` checks the launcher resources (sizes, that the layers stay in the safe circle, that the themed layer is one colour) and builds the Play listing icon and feature graphic from `aive_logo.png` (the feature graphic's words in Azrienoch from `azrienoch_vf.ttf`: serif axis 100, weight 250, width 50 for the title; 300 and 55 for the line under it).

The app has no custom splash screen on any platform: Desktop opens its window, the web page shows the app, and Android draws nothing of its own until startup is ready.

Android's platform-owned launch splash (the system draws it from API 31, and it cannot be turned off) stays a neutral brand-color surface with no logo.

## Naming

User-facing product name: **The Aive**

Technical/project shorthand: **Aive** / `aive`

Android application ID and namespace: `com.hereliesaz.aive` (Google Play). The GitHub-release flavor uses the same application ID and namespace.

## Colour rule: content colour is derived from its surface

Scope: this is the rule for any surface drawn in the Azphalt palette (`AzphaltUi.kt`, `AzphaltContrast.kt`); the old widget kit that carried it is deleted, and every surface in the world is the HUD. The HUD is the exception: it draws on its own dark glass with a fixed ink (see "The HUD" below). Every piece of text, icon or glyph is drawn in the exact opposite of the surface it sits on: pure
black on a light surface, pure white on a dark one, whichever has the higher WCAG contrast. That
holds for every ground, pill, card, button, chip, well, sheet and text field, including
nested and translucent surfaces. Nothing hard-codes a text colour, and nothing relies on a theme
default that might not match the surface it lands on.

- One helper owns the rule: `oppositeOf(background)` / `Color.onOpposite()` in
  `shared/.../AzphaltContrast.kt`. It returns black or white, never the background or a near match,
  and is at least 4.58:1 for any opaque surface (so 4.5:1 for text and 3:1 for large or bold text,
  icons and glyphs). A translucent background is composited over the surface beneath it first.
- Disabled, placeholder and other de-emphasised content uses `mutedOnOpposite()`: the opposite
  blended toward the surface as far as it can go while staying at 3:1 or better.
- Every container that paints a background publishes it with `AzphaltSurface(background)`
  (the Material colour scheme is built from the surface with `azphaltColorScheme`). Content then reads
  `LocalContentColor`. A record's well is its own Ink surface, so text in it
  is white on every ground; it never takes the page's text colour.
- Where a Material component sets its own container colour, it must also be given the matching
  content colour (`contentColor`, or `azphaltTextFieldColors()` for text fields).
- Yellow is an accent for fills, never a foreground on a light surface (1.11:1 on Mustard); the
  label on a Yellow fill is black.
- `AzphaltContrastTest` enumerates every palette token (ground pages and folds, hues, caps, Ink,
  Yellow, White) and fails if any surface yields an on-colour below the thresholds.

## The HUD

The world is the only screen, and its chrome is the HUD (`WorldHud.kt`, `WorldControls.kt`), from the keeper's concept art. It is a thin layer over the 3D world, not a surface with a ground.

- **One face.** Every word is Azrienoch with its serif axis (`SERF`) at 100 (`hudSerif`), with small spaced capitals for captions (`hudCaps`). There is no italic. Cormorant Garamond, Archivo Black and DM Sans are not used. The Material type scale carries it too (`azphaltTypography`, passed to `MaterialTheme` in `GeministratorTheme`), so a `Text` that names no family is Azrienoch rather than the platform sans-serif; `AzphaltTypographyTest` fails if a slot keeps another face.
- **Glass.** Panels are a frosted "HUD glass": the world behind them blurred (`Modifier.frosted`, `FrostedGlass.kt`) under a dark teal veil (`0xD9061A1C`) with a hairline edge (`0x33FFFFFF`). Cards are `HudCard`; a verb is a `HudAction`, a field a `HudField`, a switch a `HudSwitch`, a caption a `HudCaption`.
- **Ink.** Text and glyphs are a fixed cream (`HudInk`, `0xFFE9F1EF`), de-emphasised text a dimmer sage (`HudDim`, `0xFF9DB3AF`). On the veil they are 15:1 and 7.8:1 over the world's teal water, and no worse than 10:1 and 5.2:1 over white, so the derived-colour rule above is not needed here.
- **Glyphs.** Thin line glyphs drawn by hand in a 24 x 24 box (`HudGlyph`); no icon font and no filled shapes.
- **Colour means something.** Hues belong to living things, the creatures and the tissue. Controls are cream line work with no fill; the one warm colour on the chrome is the Ember dot on the mailbox while a creature waits on the keeper. A creature's state colour (`hudStateColor`) appears only as the dot beside State.
- **Touch targets.** The rail's places are 72dp tall; the round glyph buttons are 38 to 40dp (`IconButton`, `HudIconButton`), under the 48dp the Azphalt controls keep. Buttons carry roles and descriptions for a screen reader.

## Ground

The "ground" (Mustard, Maroon, Navy, Cerulean, Teal, Pink) is the Azphalt surfaces' page colour. No control in the world chooses it any more: the Keeper's room's Appearance part went with the old shell. `Azphalt.currentGround` keeps its persisted value or its default, and the world's own background is the teal water of the 3D scene. A ground picker, if it returns, joins Settings.
