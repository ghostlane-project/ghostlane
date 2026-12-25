#!/usr/bin/env python3
"""The two pictures of the Windows installer: dialog.bmp and banner.bmp.

    python3 -I scripts/windows-installer/art.py [--png DIR]

scripts/windows-msi.ps1 puts them in the place of WiX's own two, which have the
same size: 493x312 behind the first and the last page, 493x58 across the others.
The wizard writes black text on both, so everything it writes on stays white and
the dark of the app keeps to where no text goes: the left third of the large
one, the right end of the strip. The mark is the app icon's, and the name is set
in the app's own font.

The bitmaps are committed; run this again only to change them. It needs
rsvg-convert. --png keeps what it drew as PNG too, to look at.
"""
import os
import struct
import subprocess
import sys
import tempfile
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
FONTS = os.path.join(HERE, "..", "..", "sharedUI", "src", "commonMain", "composeResources", "font")
NIGHT, LIME, LANE, DIM, DIMMER = "#07080D", "#B5F23D", "#2A2D42", "#454DA3", "#25295A"


def mark(x, y, size):
    """The icon's mark, its 512 grid drawn `size` wide at (x, y)."""
    scale = size / 512
    return (
        f'<g transform="translate({x} {y}) scale({scale})">'
        f'<g stroke="{LANE}" stroke-width="23" stroke-linecap="round">'
        '<path d="M71 292 L370 106"/><path d="M142 406 L441 220"/></g>'
        f'<circle cx="139" cy="329" r="26" fill="{DIMMER}"/>'
        f'<circle cx="223" cy="276" r="32" fill="{DIM}"/>'
        f'<circle cx="331" cy="209" r="42" fill="{LIME}"/></g>'
    )


def dialog():
    return (
        '<svg xmlns="http://www.w3.org/2000/svg" width="493" height="312">'
        '<rect width="493" height="312" fill="#FFFFFF"/>'
        f'<rect width="164" height="312" fill="{NIGHT}"/>'
        + mark(10, 52, 144) +
        '<text x="82" y="232" text-anchor="middle" font-family="Space Grotesk" font-weight="700" '
        'font-size="27" fill="#FFFFFF">Ghostlane</text></svg>'
    )


def banner():
    return (
        '<svg xmlns="http://www.w3.org/2000/svg" width="493" height="58">'
        '<rect width="493" height="58" fill="#FFFFFF"/>'
        f'<rect x="436" y="5" width="48" height="48" rx="10" fill="{NIGHT}"/>'
        + mark(436, 5, 48) + '</svg>'
    )


def rasterise(svg, folder):
    # Only the app's fonts, so that the name looks the same wherever this runs.
    conf = os.path.join(folder, "fonts.conf")
    with open(conf, "w") as f:
        f.write(f'<?xml version="1.0"?><fontconfig><dir>{os.path.abspath(FONTS)}</dir>'
                f'<cachedir>{folder}/cache</cachedir></fontconfig>')
    return subprocess.run(["rsvg-convert", "--format=png"], input=svg.encode(), check=True,
                          capture_output=True, env={**os.environ, "FONTCONFIG_FILE": conf}).stdout


def pixels(png):
    """(width, height, rows of RGB) of the 8-bit PNG rsvg-convert writes."""
    at, chunks, header = 8, [], None
    while at < len(png):
        size, kind = struct.unpack_from(">I4s", png, at)
        body = png[at + 8:at + 8 + size]
        at += 12 + size
        if kind == b"IHDR":
            header = struct.unpack(">IIBBBBB", body)
        elif kind == b"IDAT":
            chunks.append(body)
    width, height, depth, colour = header[:4]
    assert depth == 8 and colour in (2, 6) and header[6] == 0, header
    step = 3 if colour == 2 else 4
    raw, stride = zlib.decompress(b"".join(chunks)), width * step
    rows, above = [], bytearray(stride)
    for y in range(height):
        kind, row = raw[y * (stride + 1)], bytearray(raw[y * (stride + 1) + 1:(y + 1) * (stride + 1)])
        for i in range(stride):
            left = row[i - step] if i >= step else 0
            up, corner = above[i], above[i - step] if i >= step else 0
            if kind == 1:
                row[i] = (row[i] + left) & 255
            elif kind == 2:
                row[i] = (row[i] + up) & 255
            elif kind == 3:
                row[i] = (row[i] + (left + up) // 2) & 255
            elif kind == 4:
                guess = left + up - corner
                near = min((left, up, corner), key=lambda v: abs(guess - v))
                row[i] = (row[i] + near) & 255
        rows.append([tuple(row[i:i + 3]) for i in range(0, stride, step)])
        above = row
    return width, height, rows


def bitmap(width, height, rows):
    """A 256-colour Windows bitmap. Colours are rounded to fewer steps until they fit."""
    for step in (1, 2, 4, 8, 16, 32):
        rounded = [[tuple(min(255, (c + step // 2) // step * step) for c in p) for p in row] for row in rows]
        palette = sorted({p for row in rounded for p in row})
        if len(palette) <= 256:
            break
    index = {p: i for i, p in enumerate(palette)}
    pad = bytes((4 - width % 4) % 4)
    data = b"".join(bytes(index[p] for p in row) + pad for row in reversed(rounded))
    table = b"".join(bytes((b, g, r, 0)) for r, g, b in palette) + bytes(4 * (256 - len(palette)))
    offset = 14 + 40 + len(table)
    return (struct.pack("<2sIHHI", b"BM", offset + len(data), 0, 0, offset)
            + struct.pack("<IiiHHIIiiII", 40, width, height, 1, 8, 0, len(data), 3780, 3780, 256, 0)
            + table + data)


def main(argv):
    keep = argv[argv.index("--png") + 1] if "--png" in argv else None
    with tempfile.TemporaryDirectory() as folder:
        for name, svg in (("dialog", dialog()), ("banner", banner())):
            png = rasterise(svg, folder)
            if keep:
                with open(os.path.join(keep, name + ".png"), "wb") as f:
                    f.write(png)
            with open(os.path.join(HERE, name + ".bmp"), "wb") as f:
                f.write(bitmap(*pixels(png)))


if __name__ == "__main__":
    main(sys.argv[1:])
