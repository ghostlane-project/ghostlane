#!/usr/bin/env python3
"""The stores' and the README's pictures, out of what the app has drawn.

    scripts/store-pictures.py icon                 docs/play/icon-512.png, from the app's own icon
    scripts/store-pictures.py take <pictures>      puts what tools/store-pictures drew where it belongs

<pictures> is the folder tools/store-pictures/make.mjs wrote, or `store/` of the
unpacked `screen-renders` artifact of .github/workflows/screen-renders.yml.
`take` keeps the pictures the repository shows or pushes, and puts the README's
gallery together:

    docs/play/screenshots/            Google Play's phone set, 9:16, in English
    docs/play/feature-graphic.png
    fastlane/metadata/android/en-US/  the same for F-Droid
    docs/readme/hero-*.webp           the top of the README: wide, and for a phone
    docs/readme/services-*.webp       its part about services and their countries
    docs/readme/gallery-*.webp        eight of the App Store's pictures as one: two
                                      rows of four, and four of two for a phone
    docs/readme/support-*.webp        the card in its part about money
    docs/badges/{guide,support-project}*.webp

The README's are in two languages: `-ru` for README.ru.md, none for README.MD.
Everything else, the App Store's sets among it, is drawn again when a store wants
it and is not kept. Needs Pillow.
"""
import os
import shutil
import sys

from PIL import Image, ImageDraw

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DOCS = os.path.join(REPO, 'docs')
FDROID = os.path.join(REPO, 'fastlane', 'metadata', 'android', 'en-US', 'images')
BG = (7, 8, 13)  # the app's background, Color.kt

# The README says in words that there is no account and no advertising, and eight pictures make two even rows.
NOT_IN_GALLERY = ('07-rules', '09-no-account')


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


def drawn(pictures, prefix, language):
    """The pictures `prefix`NN-name-`language`.png, as (NN-name, path)."""
    end = f'-{language}.png'
    names = sorted(n for n in os.listdir(pictures) if n.startswith(prefix) and n.endswith(end))
    if not names:
        raise SystemExit(f'{pictures}: no {prefix}*{end}')
    return [(n[len(prefix):-len(end)], os.path.join(pictures, n)) for n in names]


def replace_set(found, folder):
    """These pictures in place of whatever set is in `folder`."""
    os.makedirs(folder, exist_ok=True)
    for old in os.listdir(folder):
        if old.endswith('.png'):
            os.remove(os.path.join(folder, old))
    for name, source in found:
        keep(source, os.path.join(folder, f'{name}.png'))


def web(picture, target, width=None):
    if width and width < picture.width:
        picture = picture.resize((width, round(picture.height * width / picture.width)), Image.LANCZOS)
    os.makedirs(os.path.dirname(target), exist_ok=True)
    picture.save(target, quality=88, method=6)
    print(os.path.relpath(target, REPO), picture.size, os.path.getsize(target))


def gallery(found, columns, width, target):
    """Pictures of a set on one transparent sheet, `width` pixels to a picture, corners rounded."""
    pictures = [Image.open(source) for _, source in found]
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
    web(sheet, target)


def take(pictures):
    phones = os.path.join(DOCS, 'play', 'screenshots')
    replace_set(drawn(pictures, 'play-1440x2560-', 'en'), phones)
    feature = os.path.join(DOCS, 'play', 'feature-graphic.png')
    keep(os.path.join(pictures, 'play-feature-1024x500-en.png'), feature)
    shutil.rmtree(os.path.join(FDROID, 'phoneScreenshots'), ignore_errors=True)
    shutil.copytree(phones, os.path.join(FDROID, 'phoneScreenshots'))
    shutil.copyfile(feature, os.path.join(FDROID, 'featureGraphic.png'))
    for language in ('en', 'ru'):
        end = '.webp' if language == 'en' else f'-{language}.webp'
        shown = [each for each in drawn(pictures, 'appstore-1320x2868-', language) if each[0] not in NOT_IN_GALLERY]
        gallery(shown, 4, 440, os.path.join(DOCS, 'readme', f'gallery-wide{end}'))
        gallery(shown, 2, 440, os.path.join(DOCS, 'readme', f'gallery-phone{end}'))
        for name, target, width in (
            ('readme-hero', 'readme/hero-wide', 2000), ('readme-hero-phone', 'readme/hero-phone', 1080),
            ('readme-services', 'readme/services-wide', 2000), ('readme-services-phone', 'readme/services-phone', 1080),
            ('readme-support', 'readme/support-wide', None), ('readme-support-phone', 'readme/support-phone', None),
            ('button-guide', 'badges/guide', None), ('button-support', 'badges/support-project', None),
        ):
            web(Image.open(os.path.join(pictures, f'{name}-{language}.png')), os.path.join(DOCS, target + end), width)


if __name__ == '__main__':
    if sys.argv[1:] == ['icon']:
        icon()
    elif len(sys.argv) == 3 and sys.argv[1] == 'take':
        take(sys.argv[2])
    else:
        raise SystemExit(__doc__)
