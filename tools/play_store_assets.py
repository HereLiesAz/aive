#!/usr/bin/env python3
"""Generate and validate Google Play listing assets for The Aive.

The mark is the creature in `branding/aive_logo.png` (the keeper's own art, `branding/aive_logo_source.png`); the launcher icons are the
mipmap WebPs under `androidApp/src/main/res`. Nothing here draws a mark of its own.
"""
from __future__ import annotations

import argparse
import json
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFont

BLACK = (0, 0, 0)
CREAM = (245, 241, 232)
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
#: Android's adaptive-icon canvas is 108dp; the launcher's mask may cut to a circle 66dp across, so critical artwork stays inside it.
SAFE_ZONE_DIAMETER_FRACTION = 66.0 / 108.0
DENSITIES = {"mdpi": (48, 108), "hdpi": (72, 162), "xhdpi": (96, 216), "xxhdpi": (144, 324), "xxxhdpi": (192, 432)}
THEMED_PREVIEW_NAMES = (
    "themed-icon-light.png",
    "themed-icon-dark.png",
    "themed-icon-warm.png",
)
THEMES = {
    "themed-icon-light.png": ((239, 228, 255), (82, 55, 110)),
    "themed-icon-dark.png": ((37, 30, 48), (219, 190, 255)),
    "themed-icon-warm.png": ((255, 228, 202), (112, 55, 20)),
}
RES = "androidApp/src/main/res"


def font(size: int, bold: bool = False) -> ImageFont.FreeTypeFont | ImageFont.ImageFont:
    candidates = [
        Path("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf" if bold else "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),
        Path("/usr/share/fonts/truetype/liberation2/LiberationSans-Bold.ttf" if bold else "/usr/share/fonts/truetype/liberation2/LiberationSans-Regular.ttf"),
    ]
    for candidate in candidates:
        if candidate.is_file():
            return ImageFont.truetype(str(candidate), size)
    return ImageFont.load_default()


def logo(repo: Path) -> Image.Image:
    return Image.open(repo / "branding/aive_logo.png").convert("RGBA")


def paste_mark(base: Image.Image, mark: Image.Image, center: tuple[int, int], height: int) -> None:
    """The mark's own artwork (its transparent margin cropped off) at [height] pixels tall, centred on [center]."""
    box = mark.getchannel("A").getbbox()
    art = mark.crop(box)
    width = round(art.width * height / art.height)
    art = art.resize((width, height), Image.LANCZOS)
    base.alpha_composite(art, (center[0] - width // 2, center[1] - height // 2))


def generate_play_icon(repo: Path, output: Path) -> None:
    image = Image.new("RGBA", (512, 512), BLACK + (255,))
    paste_mark(image, logo(repo), (256, 256), 410)
    image.save(output, optimize=True)


def generate_feature_graphic(repo: Path, output: Path) -> None:
    image = Image.new("RGBA", (1024, 500), BLACK + (255,))
    paste_mark(image, logo(repo), (270, 250), 400)
    draw = ImageDraw.Draw(image)
    draw.text((515, 178), "The Aive", font=font(66, bold=True), fill=CREAM)
    draw.text((519, 270), "Agentic workflow orchestration", font=font(26), fill=(218, 211, 202))
    image.convert("RGB").save(output, optimize=True)


def monochrome_mask(repo: Path) -> Image.Image:
    """The Android 13+ themed layer, as the app ships it, at 512 px: its alpha is the shape the launcher tints."""
    layer = Image.open(repo / RES / "mipmap-xxxhdpi/ic_launcher_monochrome.webp").convert("RGBA")
    return layer.resize((512, 512), Image.LANCZOS).getchannel("A")


def generate_themed_previews(repo: Path, output_dir: Path) -> None:
    mask = monochrome_mask(repo)
    assert mask.getbbox() is not None, "monochrome resource is an empty mask"
    for name, (background, foreground) in THEMES.items():
        image = Image.new("RGB", (512, 512), background)
        image.paste(Image.new("RGB", image.size, foreground), (0, 0), mask)
        image.save(output_dir / name, optimize=True)


def normalize_screenshot(source: Path, output: Path) -> None:
    image = Image.open(source).convert("RGB")
    image.save(output, optimize=True)


def validate_launcher_manifest(repo: Path) -> None:
    manifest = ET.parse(repo / "androidApp/src/main/AndroidManifest.xml").getroot()
    application = manifest.find("application")
    assert application is not None, "AndroidManifest.xml has no <application>"
    assert application.attrib.get(ANDROID_NS + "icon") == "@mipmap/ic_launcher"
    assert application.attrib.get(ANDROID_NS + "roundIcon") == "@mipmap/ic_launcher_round"


def validate_launcher_resources(repo: Path) -> None:
    for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
        root = ET.parse(repo / RES / "mipmap-anydpi-v26" / name).getroot()
        refs = {child.tag: child.attrib.get(ANDROID_NS + "drawable") for child in root}
        assert refs.get("background") == "@color/ic_launcher_background", refs
        assert refs.get("foreground") == "@mipmap/ic_launcher_foreground", refs
        assert refs.get("monochrome") == "@mipmap/ic_launcher_monochrome", refs

    for density, (legacy, adaptive) in DENSITIES.items():
        folder = repo / RES / f"mipmap-{density}"
        for name, size in (("ic_launcher", legacy), ("ic_launcher_round", legacy), ("ic_launcher_foreground", adaptive), ("ic_launcher_monochrome", adaptive)):
            with Image.open(folder / f"{name}.webp") as image:
                assert image.size == (size, size), f"{density}/{name} must be {size}x{size}, is {image.size}"
        # The adaptive layers keep their artwork inside the circle every launcher mask can cut to; only a thin spike tip may reach past it.
        for name in ("ic_launcher_foreground", "ic_launcher_monochrome"):
            layer = Image.open(folder / f"{name}.webp").convert("RGBA")
            size = layer.width
            radius = size * SAFE_ZONE_DIAMETER_FRACTION / 2
            alpha = layer.getchannel("A")
            pixels = alpha.load()
            centre = (size - 1) / 2
            total = inside = 0
            for y in range(size):
                for x in range(size):
                    weight = pixels[x, y]
                    total += weight
                    if (x - centre) ** 2 + (y - centre) ** 2 <= radius ** 2:
                        inside += weight
            assert total > 0, f"{density}/{name} is empty"
            assert inside / total >= 0.95, f"{density}/{name} has too much artwork outside the 66dp safe circle ({inside / total:.1%} inside)"
            assert pixels[0, 0] == 0 and pixels[size - 1, size - 1] == 0, f"{density}/{name} must not paint the background layer"
        # The themed layer is one colour: whatever the launcher tints.
        mono = Image.open(folder / "ic_launcher_monochrome.webp").convert("RGBA")
        raw = mono.tobytes()
        opaque = [raw[i:i + 3] for i in range(0, len(raw), 4) if raw[i + 3] > 200]
        assert opaque and all(p == b"\xff\xff\xff" for p in opaque), f"{density}/ic_launcher_monochrome must be one colour"
    validate_launcher_manifest(repo)


def validate_play_assets(repo: Path, output_dir: Path) -> None:
    icon = Image.open(output_dir / "play-icon-512.png")
    assert icon.size == (512, 512)
    assert icon.mode == "RGBA"
    assert (output_dir / "play-icon-512.png").stat().st_size <= 1024 * 1024

    feature = Image.open(output_dir / "feature-graphic-1024x500.png")
    assert feature.size == (1024, 500)
    assert feature.mode == "RGB"

    mask = monochrome_mask(repo)
    for name, (background, foreground) in THEMES.items():
        path = output_dir / name
        image = Image.open(path)
        assert image.size == (512, 512), f"{path.name} must be 512x512"
        assert image.mode == "RGB", f"{path.name} must be 24-bit RGB"
        expected = Image.new("RGB", image.size, background)
        expected.paste(Image.new("RGB", image.size, foreground), (0, 0), mask)
        assert ImageChops.difference(image, expected).getbbox() is None, f"{path.name} must be rendered from the shipped monochrome layer"

    screenshots = sorted(output_dir.glob("screenshot-*.png"))
    assert len(screenshots) == 4, "Final Google Play proof requires exactly four production screenshots"
    for path in screenshots:
        image = Image.open(path)
        assert image.mode == "RGB", f"{path.name} must be 24-bit RGB"
        low, high = sorted(image.size)
        assert 320 <= low <= 3840
        assert high <= 3840
        assert high <= low * 2

    # Four >=1080px screenshots satisfy Google's current recommendation eligibility.
    recommended = [p for p in screenshots if min(Image.open(p).size) >= 1080]
    assert len(recommended) >= 4, "Generate four >=1080px screenshots for recommended-app surfaces"


def write_validation_report(repo: Path, output_dir: Path) -> None:
    screenshots = []
    for path in sorted(output_dir.glob("screenshot-*.png")):
        with Image.open(path) as image:
            screenshots.append({"file": path.name, "width": image.width, "height": image.height, "mode": image.mode})

    themed_previews = []
    for name in THEMED_PREVIEW_NAMES:
        with Image.open(output_dir / name) as image:
            themed_previews.append({"file": name, "width": image.width, "height": image.height, "mode": image.mode})

    report = {
        "adaptiveIcon": {
            "canvasDp": [108, 108],
            "safeCircleDiameterDp": 66,
            "foreground": "@mipmap/ic_launcher_foreground",
            "monochrome": "@mipmap/ic_launcher_monochrome",
            "manifestIcon": "@mipmap/ic_launcher",
            "manifestRoundIcon": "@mipmap/ic_launcher_round",
            "densities": sorted(DENSITIES),
            "artworkInsideSafeCircleValidated": True,
            "monochromeSingleColorValidated": True,
            "themedPreviewsDerivedFromMonochromeResource": True,
        },
        "googlePlay": {
            "icon": {"file": "play-icon-512.png", "width": 512, "height": 512, "mode": "RGBA"},
            "featureGraphic": {"file": "feature-graphic-1024x500.png", "width": 1024, "height": 500, "mode": "RGB"},
            "themedPreviews": themed_previews,
            "screenshots": screenshots,
        },
    }
    (output_dir / "validation-report.json").write_text(json.dumps(report, indent=2, sort_keys=True) + "\n", encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--repo", type=Path, default=Path("."))
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--screenshot", action="append", type=Path, default=[])
    args = parser.parse_args()

    output = args.output_dir
    output.mkdir(parents=True, exist_ok=True)
    for stale in output.glob("screenshot-*.png"):
        stale.unlink()
    validate_launcher_resources(args.repo)
    generate_play_icon(args.repo, output / "play-icon-512.png")
    generate_feature_graphic(args.repo, output / "feature-graphic-1024x500.png")
    generate_themed_previews(args.repo, output)

    for index, source in enumerate(args.screenshot, start=1):
        normalize_screenshot(source, output / f"screenshot-{index:02d}.png")

    validate_play_assets(args.repo, output)
    write_validation_report(args.repo, output)
    print(f"Validated Google Play asset set in {output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
