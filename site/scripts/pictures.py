#!/usr/bin/env python3
"""The site's pictures of the app, made from the app's own renders.

    GLBOX_RENDER=1 ... :sharedUI:jvmTest --tests '*DocsPictures*'
    python3 -I site/scripts/pictures.py [folder of the renders]

The renders are docs-<screen>-<look>-<language>.png (DocsPicturesRenderTest).
Writes docs/site/pictures/, site/static/img/phone-*, window-*, services-* and og-*.png.
Needs Pillow built with raqm, and fontTools with brotli.
"""
import io
import pathlib
import sys

from fontTools.ttLib import TTFont
from PIL import Image, ImageDraw, ImageFont

ROOT = pathlib.Path(__file__).resolve().parents[2]
LOOKS = ("dark", "light")
LANGS = ("en", "ru", "fa")
PAGE_SCREENS = ("main", "add", "settings", "routing", "question", "rules", "flows", "services", "services-add", "services-country", "services-flows")
FONTS = ROOT / "sharedUI/src/commonMain/composeResources/font"
IMG = ROOT / "site/static/img"
OG_LINES = {
    "en": "An open-source VPN app for your own servers",
    "ru": "VPN с открытым кодом для ваших серверов",
    "fa": "برنامهٔ متن‌باز برای سرورهای خودتان",
}


def at_width(picture, width):
    if picture.width <= width:
        return picture
    return picture.resize((width, round(picture.height * width / picture.width)), Image.LANCZOS)


def webp(picture, path, width):
    at_width(picture, width).save(path, quality=86, method=6)


def persian_font(size):
    """The site's own cut of the Arabic-script letters, unpacked for Pillow."""
    font = TTFont(ROOT / "site/static/fonts/arabic-400.woff2")
    font.flavor = None
    held = io.BytesIO()
    font.save(held)
    held.seek(0)
    return ImageFont.truetype(held, size)


def card(lang, screen):
    """The picture a link to the site is shown with, 1200 by 630."""
    og = Image.new("RGB", (1200, 630), (7, 8, 13))
    draw = ImageDraw.Draw(og)
    phone = at_width(screen, 300)
    mask = Image.new("L", phone.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, phone.width, phone.height + 40), radius=30, fill=255)
    rtl = lang == "fa"
    og.paste(phone, (90 if rtl else 810, 60), mask)
    icon = Image.open(ROOT / "androidApp/src/main/res/playstore_icon.png").convert("RGBA")
    icon = icon.resize((128, 128), Image.LANCZOS)
    x = 1110 if rtl else 90
    og.paste(icon, (x - 128 if rtl else x, 110), icon)
    anchor = "ra" if rtl else "la"
    title = ImageFont.truetype(str(FONTS / "space_grotesk_bold.ttf"), 92)
    draw.text((x, 280), "Ghostlane", font=title, fill=(232, 236, 242), anchor=anchor)
    size = 34
    while True:
        line = persian_font(size) if rtl else ImageFont.truetype(str(FONTS / "ibm_plex_sans_regular.ttf"), size)
        more = {"direction": "rtl", "language": "fa"} if rtl else {}
        if draw.textlength(OG_LINES[lang], font=line, **more) <= 660 or size <= 20:
            break
        size -= 1
    draw.text((x, 420), OG_LINES[lang], font=line, fill=(150, 158, 180), anchor=anchor, **more)
    small = ImageFont.truetype(str(FONTS / "ibm_plex_mono_medium.ttf"), 24)
    draw.text((x, 510), "GHOSTLANE-PROJECT.GITHUB.IO", font=small, fill=(181, 242, 61), anchor=anchor)
    og.save(IMG / f"og-{lang}.png", optimize=True)


def main():
    renders = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "sharedUI/build/look"
    names = [f"docs-{s}-{look}-{lang}.png" for s in PAGE_SCREENS + ("window",) for look in LOOKS for lang in LANGS]
    missing = [n for n in names if not (renders / n).is_file()]
    if missing:
        sys.exit(f"{len(missing)} renders are missing in {renders}, first {missing[0]}")

    def load(screen, look, lang):
        return Image.open(renders / f"docs-{screen}-{look}-{lang}.png").convert("RGB")

    for lang in LANGS:
        for look in LOOKS:
            for screen in PAGE_SCREENS:
                webp(load(screen, look, lang), ROOT / f"docs/site/pictures/{screen}-{lang}-{look}.webp", 480)
            webp(load("main", look, lang), IMG / f"phone-{look}-{lang}.webp", 600)
            webp(load("window", look, lang), IMG / f"window-{look}-{lang}.webp", 1000)
            for screen in ("services", "services-country"):
                webp(load(screen, look, lang), IMG / f"{screen}-{look}-{lang}.webp", 600)
        card(lang, load("main", "dark", lang))
    print(f"{len(names)} renders read")


if __name__ == "__main__":
    main()
