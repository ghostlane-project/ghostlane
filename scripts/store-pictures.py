#!/usr/bin/env python3
"""The stores' and the README's pictures, out of what the app has drawn.

    scripts/store-pictures.py icon                 docs/play/icon-512.png, from the app's own icon
    scripts/store-pictures.py take <renders>       puts a run of the render tests where it belongs

<renders> is what `StoreScreenshotsRenderTest` and `StoreArtRenderTest` wrote
(`OLCBOX_RENDER_DIR`), or the unpacked `screen-renders` artifact of
.github/workflows/screen-renders.yml. `take` keeps under docs/ the pictures the
repository shows or pushes, and puts the README's gallery together:

    docs/screenshots/            the App Store's set, 6.9"
    docs/store-art/              the App Store's header and search pictures
    docs/play/screenshots/       Google Play's phone set, 9:16
    docs/play/feature-graphic.png
    docs/readme/gallery-*.webp   the same six pictures as one: a row for a wide
                                 page, two rows of three for a phone

The other sizes are drawn too and are not kept: they are made again by the tests
and only a store wants them. Needs Pillow.
"""
import os
import sys

from PIL import Image, ImageDraw

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DOCS = os.path.join(REPO, 'docs')
BG = (7, 8, 13)  # the app's background, Color.kt


def icon():
    # The app's icon has an alpha channel, and Play paints transparency black
    # under a mask of its own.
    source = Image.open(os.path.join(REPO, 'androidApp/src/main/res/playstore_icon.png')).convert('RGBA')
    flat = Image.new('RGB', source.size, BG)
    flat.paste(source, (0, 0), source)
    flat.save(os.path.join(DOCS, 'play', 'icon-512.png'), optimize=True)
    print('icon', flat.size)


def keep(source, target):
    picture = Image.open(source)
    if picture.mode != 'RGB':
        raise SystemExit(f'{source}: {picture.mode}, and the stores take no alpha channel')
    os.makedirs(os.path.dirname(target), exist_ok=True)
    picture.save(target, optimize=True)
    print(os.path.relpath(target, REPO), picture.size)


def replace_set(renders, prefix, folder):
    """The pictures named `prefix`NN-name.png, in place of whatever set is in `folder`."""
    names = sorted(n for n in os.listdir(renders) if n.startswith(prefix) and n.endswith('.png'))
    if not names:
        raise SystemExit(f'{renders}: no {prefix}*.png')
    os.makedirs(folder, exist_ok=True)
    for old in os.listdir(folder):
        if old.endswith('.png'):
            os.remove(os.path.join(folder, old))
    for name in names:
        keep(os.path.join(renders, name), os.path.join(folder, name[len(prefix):]))


def gallery(columns, width, target):
    """The App Store's set on one transparent sheet, `width` pixels to a picture, corners rounded."""
    folder = os.path.join(DOCS, 'screenshots')
    pictures = [Image.open(os.path.join(folder, n)) for n in sorted(os.listdir(folder)) if n.endswith('.png')]
    gap = width // 14
    height = round(width * pictures[0].height / pictures[0].width)
    rows = -(-len(pictures) // columns)
    sheet = Image.new('RGBA', (columns * width + (columns - 1) * gap, rows * height + (rows - 1) * gap))
    # Drawn four times as large and brought down, for a smooth corner.
    mask = Image.new('L', (width * 4, height * 4))
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, width * 4 - 1, height * 4 - 1], radius=width * 4 // 11, fill=255)
    mask = mask.resize((width, height), Image.LANCZOS)
    for index, picture in enumerate(pictures):
        at = (index % columns * (width + gap), index // columns * (height + gap))
        sheet.paste(picture.convert('RGB').resize((width, height), Image.LANCZOS), at, mask)
    os.makedirs(os.path.dirname(target), exist_ok=True)
    sheet.save(target, quality=88, method=6)
    print(os.path.relpath(target, REPO), sheet.size, os.path.getsize(target))


def take(renders):
    replace_set(renders, 'appstore-6.9in-1320x2868-', os.path.join(DOCS, 'screenshots'))
    replace_set(renders, 'play-phone-1440x2560-', os.path.join(DOCS, 'play', 'screenshots'))
    for shape in ('header-3840x1646', 'search-3840x2560', 'universal-5244x2950'):
        keep(os.path.join(renders, f'appstore-{shape}.png'), os.path.join(DOCS, 'store-art', f'ghostlane-{shape}.png'))
    keep(os.path.join(renders, 'play-feature-1024x500.png'), os.path.join(DOCS, 'play', 'feature-graphic.png'))
    gallery(6, 400, os.path.join(DOCS, 'readme', 'gallery-wide.webp'))
    gallery(3, 400, os.path.join(DOCS, 'readme', 'gallery-phone.webp'))


if __name__ == '__main__':
    if sys.argv[1:] == ['icon']:
        icon()
    elif len(sys.argv) == 3 and sys.argv[1] == 'take':
        take(sys.argv[2])
    else:
        raise SystemExit(__doc__)
