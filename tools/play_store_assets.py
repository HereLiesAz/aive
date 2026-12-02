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

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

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


def font(repo: Path, size: int, weight: int = 500, width: int = 100) -> ImageFont.FreeTypeFont:
    """Azrienoch, the app's one face, with its serif axis all the way up (the app's `SERF` 100), as the HUD sets it. Width runs 0 (narrowest) to 100."""
    face = ImageFont.truetype(str(repo / "shared/src/commonMain/composeResources/font/azrienoch_vf.ttf"), size)
    face.set_variation_by_axes([weight, width, 100, 0])  # Weight, Width, Serif, Grade
    return face


def logo(repo: Path) -> Image.Image:
    return Image.open(repo / "branding/aive_logo.png").convert("RGBA")


def paste_mark(base: Image.Image, mark: Image.Image, center: tuple[int, int], height: int) -> None:
    """The mark's own artwork (its transparent margin cropped off) at [height] pixels tall, centred on [center]."""
    box = mark.getchannel("A").getbbox()
    art = mark.crop(box)
    width = round(art.width * height / art.height)
    art = art.resize((width, height), Image.LANCZOS)
    base.alpha_composite(art, (center[0] - width // 2, center[1] - height // 2))


def paint_icon(repo: Path, size: int = 512) -> Image.Image:
    """The icon: the creature, pupil at the centre, on black with the banner's dark red glow behind it. Opaque, so a store's own mask only trims corners."""
    image = Image.new("RGBA", (size, size), BLACK + (255,))
    glow = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    centre = size / 2
    for radius, alpha in ((size * 0.50, 30), (size * 0.34, 44), (size * 0.19, 62)):
        gd.ellipse((centre - radius, centre - radius, centre + radius, centre + radius), fill=(150, 12, 40, alpha))
    image.alpha_composite(glow.filter(ImageFilter.GaussianBlur(size * 0.09)))
    # The whole logo canvas, not its cropped artwork: the pupil is the canvas centre, and it must be the icon's centre.
    canvas = round(size * 1.12)
    image.alpha_composite(logo(repo).resize((canvas, canvas), Image.LANCZOS), ((size - canvas) // 2, (size - canvas) // 2))
    return image


def generate_play_icon(repo: Path, output: Path) -> None:
    paint_icon(repo, 512).save(output, optimize=True)


def paint_banner(repo: Path, width: int, height: int) -> Image.Image:
    """The banner: black, the creature large and cropped by the edge with a dark red glow behind its pupil, a faint hyphae network reaching
    left from its spikes, and the name in Azrienoch. Only black, cream and the creature's own red: nothing else is drawn."""
    import math
    import random

    scale = 2  # supersampled lines, then reduced
    image = Image.new("RGBA", (width, height), BLACK + (255,))
    mark = logo(repo)
    # The pupil is the canvas centre of the logo; the spikes reach 0.44 of it. Zoomed so the creature bleeds off the right and bottom.
    pupil = (round(width * 0.775), round(height * 0.47))
    zoom = height * 1.55
    art_size = round(zoom)
    creature = mark.resize((art_size, art_size), Image.LANCZOS)
    cx, cy = pupil

    # Glow behind the creature: a wide, very dark red wash, brightest at the pupil.
    glow = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    for radius, alpha in ((height * 0.95, 26), (height * 0.62, 38), (height * 0.34, 54)):
        gd.ellipse((cx - radius, cy - radius, cx + radius, cy + radius), fill=(150, 12, 40, alpha))
    image.alpha_composite(glow.filter(ImageFilter.GaussianBlur(height * 0.16)))

    # Hyphae: thin curved strands from points around the creature out across the left, with nodes, at a few percent of cream.
    rng = random.Random(1031)
    net = Image.new("RGBA", (width * scale, height * scale), (0, 0, 0, 0))
    nd = ImageDraw.Draw(net)
    nodes = []
    for _ in range(34):
        angle = rng.uniform(math.pi * 0.55, math.pi * 1.45)  # leftward fan
        reach = rng.uniform(0.35, 1.05) * width * 0.78
        sx = cx + math.cos(angle) * height * rng.uniform(0.26, 0.42)
        sy = cy + math.sin(angle) * height * rng.uniform(0.26, 0.42)
        ex = sx + math.cos(angle) * reach + rng.uniform(-40, 40)
        ey = sy + math.sin(angle) * reach * 0.55 + rng.uniform(-60, 60)
        mx = (sx + ex) / 2 + rng.uniform(-150, 150)
        my = (sy + ey) / 2 + rng.uniform(-150, 150)
        points = []
        for i in range(41):
            t = i / 40
            x = (1 - t) ** 2 * sx + 2 * (1 - t) * t * mx + t ** 2 * ex
            y = (1 - t) ** 2 * sy + 2 * (1 - t) * t * my + t ** 2 * ey
            points.append((x * scale, y * scale))
        fade = rng.uniform(0.5, 1.0)
        for i in range(len(points) - 1):
            # fading toward the far end
            a = round(70 * fade * (1 - i / len(points)) ** 1.2)
            nd.line([points[i], points[i + 1]], fill=CREAM + (a,), width=scale)
        nodes.append((ex, ey, fade))
    for ex, ey, fade in nodes:
        r = rng.choice((2, 3, 3, 4)) * scale
        nd.ellipse((ex * scale - r, ey * scale - r, ex * scale + r, ey * scale + r), outline=CREAM + (round(60 * fade),), width=scale)
    image.alpha_composite(net.resize((width, height), Image.LANCZOS))

    # The creature itself.
    layer = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    layer.alpha_composite(creature, (cx - art_size // 2, cy - art_size // 2)) if (cx - art_size // 2) >= 0 and (cy - art_size // 2) >= 0 else None
    if (cx - art_size // 2) < 0 or (cy - art_size // 2) < 0:
        canvas = Image.new("RGBA", (width + 2 * art_size, height + 2 * art_size), (0, 0, 0, 0))
        canvas.alpha_composite(creature, (art_size + cx - art_size // 2, art_size + cy - art_size // 2))
        layer = canvas.crop((art_size, art_size, art_size + width, art_size + height))
    image.alpha_composite(layer)

    # A veil that darkens the left so the name stays legible over the strands.
    veil = Image.new("RGBA", (width, height), (0, 0, 0, 0))
    vp = veil.load()
    for x in range(width):
        a = round(150 * max(0.0, 1 - x / (width * 0.62)) ** 1.5)
        for y in range(height):
            vp[x, y] = (0, 0, 0, a)
    image.alpha_composite(veil)

    draw = ImageDraw.Draw(image)
    unit = height / 500.0
    left = round(width * 0.075)
    title = font(repo, round(112 * unit), 250, 50)
    draw.text((left, round(height * 0.30)), "The Aive", font=title, fill=CREAM)
    rule_y = round(height * 0.30 + 150 * unit)
    draw.line([(left + 4, rule_y), (left + round(120 * unit), rule_y)], fill=(176, 36, 62), width=max(2, round(2 * unit)))
    tag = font(repo, round(24 * unit), 300, 60)
    spaced = " ".join("LIVING SWARM ORCHESTRATION".split(" "))
    x = left + 4
    for ch in spaced:
        draw.text((x, rule_y + round(22 * unit)), ch, font=tag, fill=(214, 207, 196))
        x += draw.textlength(ch, font=tag) + round(4.2 * unit)
    return image.convert("RGB")


def generate_feature_graphic(repo: Path, output: Path) -> None:
    paint_banner(repo, 1024, 500).save(output, optimize=True)


def generate_readme_banner(repo: Path, output: Path) -> None:
    """The GitHub README banner: the same painting at 1600x500 (3.2:1), which GitHub scales to the page width."""
    paint_banner(repo, 1600, 500).save(output, optimize=True)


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
    generate_readme_banner(args.repo, output / "readme-banner-1600x500.png")
    generate_themed_previews(args.repo, output)

    for index, source in enumerate(args.screenshot, start=1):
        normalize_screenshot(source, output / f"screenshot-{index:02d}.png")

    validate_play_assets(args.repo, output)
    write_validation_report(args.repo, output)
    print(f"Validated Google Play asset set in {output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
