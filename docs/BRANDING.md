# The Aive branding

The Aive mark is defined by the source assets in `branding/`.

## Canonical assets

- `branding/aive_logo.png`: the color logo and icon source: the creature (a rose starburst round a ringed red pupil, with small lavender rings drifting round it), on transparency. The pupil's centre is the exact centre of the canvas.
- `branding/aive_monochrome.png`: the same shape in white on transparency (the Android 13+ themed layer, the remote-access notification icon come from it)
- `branding/aive_logo_source.png`: the keeper's original art, 336 x 672, from which both were cut (background noise cleared, the creature lifted out of its black, the pupil located at 171.6, 231.7). Re-cut from this file, not from the logo.

Desktop `.png`, `.ico`, and `.icns` package icons are generated deterministically from `aive_logo.png` during the build (`buildSrc/.../BrandAssets.kt`). They are not checked in. They are not the bare logo: the creature sits on the same black as Android's launcher icons, in a rounded square (`BrandAssets.plate`).

- **Desktop:** `aive-icon-color.png` (512, the Linux package icon), `aive-icon.ico` (16 to 256, the Windows installer and executable), `aive-icon.icns` (16 to 1024, with the roughly one-tenth margin macOS icons keep), and `aive-icon-<size>.png` for 16, 24, 32, 48, 64, 128, 256 and 512. The app's window takes all of them (`DesktopIcons.kt`, set in `Main.kt`: `Window(icon = ...)` and `iconImages`), so the title bar, the taskbar and alt-tab each get the size that suits them, and the Dock or taskbar icon is set for a run that is not an installed app.
- **Site:** the privacy and terms pages at the Pages root (`/privacy/`, `/terms/`) are generated from `docs/PRIVACY.md` and `docs/TERMS_OF_SERVICE.md` by `site/legal_pages.py` in the intro site's style (`site/site.css`), so they share its tab icon and nothing is kept by hand.
- **Elsewhere:** the apps page (`site/apps/aive.png`) uses the same plate.

The banner (`branding/aive_banner.png`, 1600×500, at the top of the README; the Play feature graphic `store-assets/google-play/feature-graphic-1024x500.png`, 1024×500, is the same painting) is made by `tools/play_store_assets.py` (`paint_banner`): black, the creature large and cropped by the edge with a dark red glow behind its pupil, a faint strand network reaching left (seeded, so it is the same every time), and the name in Azrienoch at weight 250, width 50, with a rose rule and spaced capitals beneath. Only black, cream and the creature's own colours are used.

The store and GitHub icon (`branding/aive_icon.png`, 512×512, the GitHub avatar; `store-assets/google-play/play-icon-512.png` is the same image, the Play icon) is the creature on black with the banner's dark red glow, painted by `paint_icon` in the same script from the whole logo canvas so the pupil is the exact centre. The launcher icons below are separate.

Android's launcher icons are checked in, because the build does not generate them: the legacy and round icons (`mipmap-*/ic_launcher.webp`, `ic_launcher_round.webp`: the creature on black, the pupil at the centre, the longest spike's tip about 0.485 of the canvas from it) and the adaptive layers (`ic_launcher_foreground.webp`, `ic_launcher_monochrome.webp`: 108dp canvases, the pupil at the centre, the tip at 0.38, so the body is inside Android's 66dp safe circle and only a thin spike tip may be cut by a mask). The background layer is black. `ic_launcher-playstore.png`, `drawable/aive_logo.png`, `drawable/aive_monochrome.png` and `site/apps/aive.png` are cut the same way. `tools/play_store_assets.py` checks the launcher resources (sizes, that the layers stay in the safe circle, that the themed layer is one colour) and builds the Play listing icon and feature graphic from `aive_logo.png` (the feature graphic's words in Azrienoch from `azrienoch_vf.ttf`: serif axis 100, weight 250, width 50 for the title; 300 and 55 for the line under it).

The app has no custom splash screen on any platform: Desktop opens its window, and Android draws nothing of its own until startup is ready.

Android's platform-owned launch splash (the system draws it from API 31, and it cannot be turned off) stays a neutral brand-color surface with no logo.

## Naming

User-facing product name: **The Aive**

Technical/project shorthand: **Aive** / `aive`

Android application ID and namespace: `com.hereliesaz.aive` (Google Play). The GitHub-release flavor uses the same application ID and namespace.

## Colour rule

The HUD draws on its own glass with a fixed ink (below). Only a Material component that sets no colour of its own takes the theme's, and there content is the exact opposite of its surface: `oppositeOf(background)` / `Color.onOpposite()` in `shared/.../AzphaltContrast.kt` returns black or white, whichever has the higher WCAG contrast (at least 4.58:1 on any opaque surface; a translucent one is composited over what is beneath it first), and `mutedOnOpposite()` softens it to no less than 3:1. `azphaltColorScheme` builds the theme's colours from those, on the saved page colour (`Azphalt.currentGround`, which nothing in the world lets the keeper choose). `AzphaltContrastTest` holds the thresholds for every palette colour.

## The HUD

The world is the only screen, and its chrome is the HUD (`WorldHud.kt`, `WorldControls.kt`), from the keeper's concept art. It is a thin layer over the 3D world, not a surface with a ground.

- **One face.** Every word is Azrienoch with its serif axis (`SERF`) at 100 (`hudSerif`), with small spaced capitals for captions (`hudCaps`). There is no italic and no second face. The Material type scale carries it too (`azphaltTypography`, passed to `MaterialTheme` in `GeministratorTheme`), so a `Text` that names no family is Azrienoch rather than the platform sans-serif; `AzphaltTypographyTest` fails if a slot keeps another face.
- **Glass.** Panels are a frosted "HUD glass": the world behind them blurred (`Modifier.frosted`, `FrostedGlass.kt`) under a dark teal tint (`FrostTint`, 20%; `FrostTintFlat`, 70%, only where the world cannot be sampled) with a hairline edge (`0x33FFFFFF`); the rules are in [UI conventions](UI-Conventions.md#one-dialog-style). Cards are `HudCard`; a verb is a `HudAction`, a field a `HudField`, a switch a `HudSwitch`, a caption a `HudCaption`.
- **Ink.** Text and glyphs are a fixed cream (`HudInk`, `0xFFE9F1EF`), de-emphasised text a dimmer sage (`HudDim`, `0xFF9DB3AF`). They do not derive from the surface; `GlassContrastTest` holds their contrast on the glass.
- **Glyphs.** Thin line glyphs drawn by hand in a 24 x 24 box (`HudGlyph`); no icon font and no filled shapes.
- **Colour means something.** Hues belong to living things, the creatures and the tissue. Controls are cream line work; the one warm colour on the chrome is the Ember count on the mailbox while something waits on the keeper. A creature's state colour (`hudStateColor`) appears only as the dot beside State.
- **Mood ring.** A few surfaces take a very faint wash (`MoodTint.kt`). Cards (8%) only when there is something you need to know at once: red for broken or stopped, blue for waiting on you, amber for going wrong. A creature's card: it failed or was fed by a septic producer; it waits on you; it is trying again. The queen's card: she lacks something she needs; something she relays waits on you. The chat takes the whole hive's Echo, violet, up to 10%: half is the creatures' own cumulative Echo against the septic line, half is how few different Sources can answer (switched on, or working a step, and not benched); one Source is all of that half, two are half of it.
- **Touch targets.** The rail's places are 72dp tall; the glyph buttons (`IconButton`, `HudIconButton`) are at least 48dp square. Buttons carry roles and descriptions for a screen reader.
