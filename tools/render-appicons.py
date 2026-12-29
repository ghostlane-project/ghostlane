#!/usr/bin/env python3
"""Render Ghostlane launcher icons (Pillow only).

The mark: a lane — two parallel edges on a 32° diagonal — with three dots
running along it, the front one lime and the two behind it fading into the
tile, a trail. Drawn in a 32-unit box centred at (16, 16) like the old favicon
mesh was. Pictures of 32 px and less get a drawing of their own (SMALL), since
the full one melts into the tile there.

Outputs:
  androidApp/src/main/res/mipmap-*/ic_launcher.png          legacy launcher
  androidApp/src/main/res/mipmap-*/ic_launcher_{background,foreground}.png
                                                            adaptive layers (108dp)
  androidApp/src/main/res/mipmap-*/ic_qs_tile.png           monochrome QS tile
  androidApp/src/main/res/drawable/ic_launcher_monochrome.xml
                                                            themed-icon layer
  androidApp/src/main/res/drawable-xhdpi/tv_banner.png      the mark only; the
                                                            wordmark is kept
  androidApp/src/main/res/playstore_icon.png                512 store icon
  androidApp/src/main/res/drawable/ic_splash.xml            Android 12+ start window
  androidApp/src/main/res/drawable/ic_splash_light.xml      the same in the light look
  sharedUI/src/androidMain/res/drawable/ic_stat_ghostlane.xml   notification small icon
  desktopApp/appIcons/{LinuxIcon.png,WindowsIcon.ico,MacosIcon.icns}
  iosApp/iosApp/Assets.xcassets/AppIcon.appiconset          light, dark, tinted

Usage: python3 tools/render-appicons.py [repo-root]
"""
from dataclasses import dataclass
from PIL import Image, ImageDraw
import json
import math
import os
import sys

SS = 8  # supersampling factor

BG = "#07080D"
LIME = "#B5F23D"
INDIGO = "#6675FF"
# The rails: 4:1 against BG. The darker colour they had (1.5:1) left nothing of
# the lane but the lime dot at small sizes.
EDGE = "#6B6E8C"

# Density buckets: legacy launcher px, adaptive layer px (108dp), QS tile px.
DENSITIES = {
    "hdpi": (72, 162, 36),
    "xhdpi": (96, 216, 48),
    "xxhdpi": (144, 324, 72),
    "xxxhdpi": (192, 432, 96),
}

ICO_SIZES = (16, 20, 24, 32, 40, 48, 64, 128, 256)
# The sizes Pillow writes into an .icns; 32 is the Retina picture of 16 pt.
ICNS_SIZES = (32, 64, 128, 256, 512, 1024)

ADAPTIVE_XML = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@mipmap/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
"""


def _blend(colour: str, alpha: float) -> str:
    """`colour` laid over the tile at `alpha`, as an opaque colour: the legacy
    tile and the adaptive foreground both sit on BG, and ImageDraw replaces
    pixels rather than compositing, so a real alpha would punch a hole."""
    c = tuple(int(colour[i:i + 2], 16) for i in (1, 3, 5))
    b = tuple(int(BG[i:i + 2], 16) for i in (1, 3, 5))
    return "#%02X%02X%02X" % tuple(round(b[i] + (c[i] - b[i]) * alpha) for i in range(3))


# The lane axis: 32° up and to the right, half-length `half`; the two edges sit
# ±`offset` from it. Dots along the axis (position in units of `half`, radius in
# favicon units, opacity). The dimmest dot is still 3:1 against BG.
#
# The desktop tray draws the same mark in code (LaneMarkPainter in
# sharedUI/src/jvmMain/.../desktop/DesktopTrayIcon.kt): change the two together.
LANE_ANGLE_DEG = 32.0


@dataclass(frozen=True)
class Lane:
    half: float
    offset: float
    stroke: float
    dots: tuple


FULL = Lane(half=11.0, offset=4.2, stroke=1.5,
            dots=((-0.78, 1.6, 0.70), (-0.22, 2.0, 0.85), (0.50, 2.6, 1.0)))

# For 32 px and below: heavier edges further apart, bigger dots, and two of them,
# because a third is a smudge at 16 px. Desktop tray: LaneMarkPainter.
SMALL = Lane(half=10.6, offset=5.6, stroke=2.6,
             dots=((-0.42, 2.8, 0.85), (0.48, 3.9, 1.0)))
SMALL_UPTO = 32

# The opacities of a one-colour mark, which the system tints: the trail has to
# show in one colour too.
MONO_ALPHAS = (0.60, 0.80, 1.0)


def _axis() -> tuple:
    ang = math.radians(LANE_ANGLE_DEG)
    return math.cos(ang), -math.sin(ang)


def _mesh(d: ImageDraw.ImageDraw, u: float, cx: float, cy: float, mono: bool,
          lane: Lane = FULL, grey: bool = False) -> None:
    """Draw the lane glyph. `u` = one favicon viewBox unit; (cx, cy) = glyph centre.

    `mono` is one colour told apart by alpha, for the system to tint; `grey` is
    the opaque greyscale picture iOS asks for on its tinted home screen.
    """
    dx, dy = _axis()
    px, py = -dy, dx
    width = max(1, round(lane.stroke * u))
    edge = "#FFFFFF" if mono else "#808080" if grey else EDGE

    for side in (-1, 1):
        ox, oy = side * px * lane.offset * u, side * py * lane.offset * u
        p0 = (cx - dx * lane.half * u + ox, cy - dy * lane.half * u + oy)
        p1 = (cx + dx * lane.half * u + ox, cy + dy * lane.half * u + oy)
        d.line([p0, p1], fill=edge, width=width)
        r = width / 2
        for (x, y) in (p0, p1):
            d.ellipse([x - r, y - r, x + r, y + r], fill=edge)

    for index, (t, radius, alpha) in enumerate(lane.dots):
        x = cx + dx * lane.half * u * t
        y = cy + dy * lane.half * u * t
        front = index == len(lane.dots) - 1
        if mono:
            colour = (255, 255, 255, round(255 * MONO_ALPHAS[index - len(lane.dots)]))
        elif grey:
            v = round(255 * alpha)
            colour = (v, v, v)
        else:
            colour = LIME if front else _blend(INDIGO, alpha)
        r = radius * u
        d.ellipse([x - r, y - r, x + r, y + r], fill=colour)


def tile(size: int, outline: bool = False) -> Image.Image:
    """Legacy/store icon: dark rounded tile with the mesh glyph.

    Small pictures take the SMALL drawing; `outline` adds a one-pixel rim in the
    rail colour to those, so that the tile does not vanish into a dark taskbar.
    """
    s = size * SS
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    u = s / 32.0
    small = size <= SMALL_UPTO
    d.rounded_rectangle([0, 0, s - 1, s - 1], radius=7 * u, fill=BG,
                        outline=EDGE if small and outline else None,
                        width=SS)
    _mesh(d, u, s / 2, s / 2, mono=False, lane=SMALL if small else FULL)
    return img.resize((size, size), Image.LANCZOS)


# Apple's grid for a Mac icon: an 824 px tile with corners of 185 px, centred in
# a 1024 canvas. A tile that fills the canvas stands a quarter larger in the Dock
# than the icons beside it on the systems that do not reshape it.
MAC_CANVAS, MAC_TILE, MAC_RADIUS = 1024, 824, 185


def mac_tile(size: int) -> Image.Image:
    s = size * SS
    side = s * MAC_TILE / MAC_CANVAS
    edge = (s - side) / 2
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([edge, edge, s - edge - 1, s - edge - 1],
                        radius=side * MAC_RADIUS / MAC_TILE, fill=BG)
    _mesh(d, side / 32.0, s / 2, s / 2, mono=False,
          lane=SMALL if size <= SMALL_UPTO else FULL)
    return img.resize((size, size), Image.LANCZOS)


def adaptive_background(size: int) -> Image.Image:
    """Adaptive background layer: flat brand colour, the system applies the mask."""
    return Image.new("RGBA", (size, size), BG)


# Ink bounds of the lane glyph in favicon units, from the geometry above: the
# far corners of the two edges (half-length 11, offset 4.2, half-stroke 0.75)
# reach x ±12.3 and y ±10.1 around the centre, and the farthest ink from the
# centre is 12.5 units. The glyph is symmetric about (16, 16).
INK_SPAN = 24.6
INK_HEIGHT = 20.3
INK_CENTRE_Y = 16.0
INK_RADIUS = 12.5

# An adaptive icon is a 108dp canvas, of which a mask shows a 72dp circle at
# most and Android promises only a 66dp one; launchers also zoom and shift the
# layer. So the ink's farthest point stays inside the 66dp circle, with air.
ADAPTIVE_SAFE_DIAMETER = (66.0 / 108.0) * 0.9
ADAPTIVE_INK_FRACTION = ADAPTIVE_SAFE_DIAMETER * INK_SPAN / (2 * INK_RADIUS)


def _glyph_only(size: int, fraction: float, mono: bool) -> Image.Image:
    """Glyph on transparency, its ink filling `fraction` of the canvas."""
    s = size * SS
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    u = (s * fraction) / INK_SPAN
    # shift down so the ink box — not the nominal box — is centred
    _mesh(d, u, s / 2, s / 2 + (16.0 - INK_CENTRE_Y) * u, mono=mono)
    return img.resize((size, size), Image.LANCZOS)


def adaptive_foreground(size: int) -> Image.Image:
    """Adaptive foreground: glyph inside the circular safe zone, transparent bg."""
    return _glyph_only(size, fraction=ADAPTIVE_INK_FRACTION, mono=False)


def qs_tile(size: int) -> Image.Image:
    """Quick Settings tile: monochrome glyph on transparency (system tints it)."""
    return _glyph_only(size, fraction=0.90, mono=True)


def monochrome_vector() -> str:
    """The themed-icon layer: the mark in one colour, as a vector on the 108dp canvas."""
    u = 108 * ADAPTIVE_INK_FRACTION / INK_SPAN
    centre = 54.0
    dx, dy = _axis()
    px, py = -dy, dx

    def n(v: float) -> str:
        return f"{v:.2f}".rstrip("0").rstrip(".")

    paths = []
    for side in (-1, 1):
        ox, oy = side * px * FULL.offset * u, side * py * FULL.offset * u
        paths.append(
            f'    <path\n'
            f'        android:pathData="M{n(centre - dx * FULL.half * u + ox)},{n(centre - dy * FULL.half * u + oy)}'
            f' L{n(centre + dx * FULL.half * u + ox)},{n(centre + dy * FULL.half * u + oy)}"\n'
            f'        android:strokeColor="#FFFFFFFF"\n'
            f'        android:strokeLineCap="round"\n'
            f'        android:strokeWidth="{n(FULL.stroke * u)}" />\n'
        )
    for (t, radius, _), alpha in zip(FULL.dots, MONO_ALPHAS):
        x = centre + dx * FULL.half * u * t
        y = centre + dy * FULL.half * u * t
        r = radius * u
        paths.append(
            f'    <path\n'
            f'        android:fillAlpha="{n(alpha)}"\n'
            f'        android:fillColor="#FFFFFFFF"\n'
            f'        android:pathData="M{n(x - r)},{n(y)} a{n(r)},{n(r)} 0 1,0 {n(2 * r)},0'
            f' a{n(r)},{n(r)} 0 1,0 -{n(2 * r)},0 Z" />\n'
        )
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<!-- Written by tools/render-appicons.py. -->\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="108dp"\n'
        '    android:height="108dp"\n'
        '    android:viewportWidth="108"\n'
        '    android:viewportHeight="108">\n' + "".join(paths) + '</vector>\n'
    )


# The mark on the Android TV banner: the centre and the width of its ink, in the
# banner's own 320 x 180 pixels, left of the wordmark.
TV_MARK_CENTRE, TV_MARK_WIDTH, TV_MARK_BOX = (64, 90), 70, (0, 40, 112, 140)


def tv_banner(banner: Image.Image) -> Image.Image:
    """`banner` with the mark drawn anew; the wordmark beside it is left alone."""
    s = Image.new("RGB", (banner.width * SS, banner.height * SS), BG)
    cx, cy = TV_MARK_CENTRE
    _mesh(ImageDraw.Draw(s), TV_MARK_WIDTH * SS / INK_SPAN, cx * SS, cy * SS, mono=False)
    drawn = s.resize(banner.size, Image.LANCZOS)
    out = banner.convert("RGB")
    out.paste(drawn.crop(TV_MARK_BOX), TV_MARK_BOX[:2])
    return out


def ios_icon(size: int, look: str = "light") -> Image.Image:
    """iOS app icon: square, no rounded corners, in one of its three looks.

    "light" is the icon; "dark" is the mark alone, over the system's own dark
    ground; "tinted" is greyscale on black, which the system colours.

    iOS applies its own superellipse mask, and an alpha channel gets an App Store
    submission rejected — so the light and tinted ones are RGB with the corners
    left square.
    """
    s = size * SS
    mode, ground = {
        "light": ("RGB", BG),
        "dark": ("RGBA", (0, 0, 0, 0)),
        "tinted": ("RGB", "#000000"),
    }[look]
    img = Image.new(mode, (s, s), ground)
    d = ImageDraw.Draw(img)
    u = (s * 0.72) / INK_SPAN
    _mesh(d, u, s / 2, s / 2 + (16.0 - INK_CENTRE_Y) * u, mono=False, grey=look == "tinted")
    return img.resize((size, size), Image.LANCZOS)


def _vector_mark(u: float, cx: float, cy: float, mono: bool, stroke: float, dots) -> list:
    """The lane glyph as vector-drawable paths, the same geometry as `_mesh`."""
    import math

    ang = math.radians(LANE_ANGLE_DEG)
    dx, dy = math.cos(ang), -math.sin(ang)
    px, py = -dy, dx
    paths = []
    for side in (-1, 1):
        ox, oy = side * px * LANE_OFFSET * u, side * py * LANE_OFFSET * u
        x0, y0 = cx - dx * LANE_HALF * u + ox, cy - dy * LANE_HALF * u + oy
        x1, y1 = cx + dx * LANE_HALF * u + ox, cy + dy * LANE_HALF * u + oy
        colour = "#FFFFFFFF" if mono else EDGE
        paths.append(
            f'    <path android:pathData="M{x0:.2f},{y0:.2f} L{x1:.2f},{y1:.2f}"\n'
            f'        android:strokeColor="{colour}" android:strokeWidth="{stroke * u:.2f}"\n'
            f'        android:strokeLineCap="round" />'
        )
    for index, (t, radius, alpha) in enumerate(dots):
        x, y, r = cx + dx * LANE_HALF * u * t, cy + dy * LANE_HALF * u * t, radius * u
        if mono:
            colour = "#%02XFFFFFF" % round(255 * alpha)
        else:
            colour = LIME if index == len(dots) - 1 else _blend(INDIGO, alpha)
        paths.append(
            f'    <path android:pathData="M{x - r:.2f},{y:.2f} a{r:.2f},{r:.2f} 0 1,0 {2 * r:.2f},0 '
            f'a{r:.2f},{r:.2f} 0 1,0 {-2 * r:.2f},0 Z"\n        android:fillColor="{colour}" />'
        )
    return paths


def _vector(size_dp: int, paths: list) -> str:
    head = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<!-- Written by tools/render-appicons.py. -->\n"
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:width="{size_dp}dp"\n    android:height="{size_dp}dp"\n'
        f'    android:viewportWidth="{size_dp}"\n    android:viewportHeight="{size_dp}">\n'
    )
    return head + "\n".join(paths) + "\n</vector>\n"


# Android 12+ draws the splash icon on a 288dp square and shows the inner circle
# of 192dp of it (no icon background), so the ink has to fit that circle.
SPLASH_DP = 288
SPLASH_RADIUS_DP = 96 * 0.86


def splash_vector() -> str:
    u = SPLASH_RADIUS_DP / INK_RADIUS
    c = SPLASH_DP / 2
    return _vector(SPLASH_DP, _vector_mark(u, c, c, False, LANE_STROKE, LANE_DOTS))


# The status bar draws the small icon at 24dp, one colour. The launcher's thin
# edges and faint tail vanish there, so the same mark is drawn heavier.
STATUS_STROKE = 2.3
STATUS_DOTS = ((-0.78, 1.7, 0.55), (-0.2, 2.2, 0.75), (0.52, 3.0, 1.0))


def status_vector() -> str:
    u = 23.0 / INK_SPAN
    return _vector(24, _vector_mark(u, 12.0, 12.0, True, STATUS_STROKE, STATUS_DOTS))


def write_vectors(root: str) -> None:
    for path, text in (
        ("androidApp/src/main/res/drawable/ic_splash.xml", splash_vector()),
        # The lime dot is not seen on a pale ground: the light look's accent there.
        ("androidApp/src/main/res/drawable/ic_splash_light.xml", splash_vector().replace(LIME, "#3E6600")),
        ("sharedUI/src/androidMain/res/drawable/ic_stat_ghostlane.xml", status_vector()),
    ):
        full = os.path.join(root, path)
        os.makedirs(os.path.dirname(full), exist_ok=True)
        with open(full, "w") as fh:
            fh.write(text)
        print(f"wrote {full}")


def save(img: Image.Image, path: str) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path)
    print(f"wrote {path} {img.size}")


def main(root: str) -> None:
    res = os.path.join(root, "androidApp/src/main/res")

    for dpi, (legacy_px, adaptive_px, tile_px) in DENSITIES.items():
        base = os.path.join(res, f"mipmap-{dpi}")
        save(tile(legacy_px), os.path.join(base, "ic_launcher.png"))
        save(adaptive_background(adaptive_px), os.path.join(base, "ic_launcher_background.png"))
        save(adaptive_foreground(adaptive_px), os.path.join(base, "ic_launcher_foreground.png"))
        save(qs_tile(tile_px), os.path.join(base, "ic_qs_tile.png"))

    # Wire the adaptive icon so Android 8+ uses the masked layers.
    xml_dir = os.path.join(res, "mipmap-anydpi-v26")
    os.makedirs(xml_dir, exist_ok=True)
    xml_path = os.path.join(xml_dir, "ic_launcher.xml")
    with open(xml_path, "w") as fh:
        fh.write(ADAPTIVE_XML)
    print(f"wrote {xml_path}")

    vector_path = os.path.join(res, "drawable/ic_launcher_monochrome.xml")
    os.makedirs(os.path.dirname(vector_path), exist_ok=True)
    with open(vector_path, "w") as fh:
        fh.write(monochrome_vector())
    print(f"wrote {vector_path}")

    banner_path = os.path.join(res, "drawable-xhdpi/tv_banner.png")
    with Image.open(banner_path) as banner:
        redrawn = tv_banner(banner)
    save(redrawn, banner_path)

    save(tile(512), os.path.join(res, "playstore_icon.png"))
    write_vectors(root)

    icons = os.path.join(root, "desktopApp/appIcons")
    save(tile(512), os.path.join(icons, "LinuxIcon.png"))

    # Every frame drawn at its own size: Windows resizes a missing one, softly.
    ico_path = os.path.join(icons, "WindowsIcon.ico")
    frames = [tile(px, outline=True) for px in ICO_SIZES]
    frames[-1].save(ico_path, sizes=[f.size for f in frames], append_images=frames[:-1])
    print(f"wrote {ico_path}")

    icns_path = os.path.join(icons, "MacosIcon.icns")
    mac = [mac_tile(px) for px in ICNS_SIZES]
    mac[-1].save(icns_path, append_images=mac[:-1])
    print(f"wrote {icns_path}")

    # iOS: single 1024 icons in the asset catalog (Xcode 14+ single-size form).
    appiconset = os.path.join(root, "iosApp/iosApp/Assets.xcassets/AppIcon.appiconset")
    images = []
    for look, suffix in (("light", ""), ("dark", "Dark"), ("tinted", "Tinted")):
        name = f"AppIcon1024{suffix}.png"
        save(ios_icon(1024, look), os.path.join(appiconset, name))
        entry = {"filename": name, "idiom": "universal", "platform": "ios", "size": "1024x1024"}
        if look != "light":
            entry["appearances"] = [{"appearance": "luminosity", "value": look}]
        images.append(entry)

    with open(os.path.join(root, "iosApp/iosApp/Assets.xcassets/Contents.json"), "w") as fh:
        json.dump({"info": {"author": "xcode", "version": 1}}, fh, indent=2)
        fh.write("\n")
    with open(os.path.join(appiconset, "Contents.json"), "w") as fh:
        json.dump({"images": images, "info": {"author": "xcode", "version": 1}}, fh, indent=2)
        fh.write("\n")
    print("wrote iOS asset catalog")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else ".")
