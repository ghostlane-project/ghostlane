#!/usr/bin/env python3
"""Cuts the two fonts of pictures the Windows and Linux packages carry.

  subset.py <Twemoji.Mozilla.ttf> <directory to write to>

Run by tools/picture-fonts.sh, which fetches the font and the pinned fontTools.

ghostlane-flags.ttf  every flag of a country, a territory and a part of a country.
ghostlane-marks.ttf  the pictures people put in front of a server's name, and the
                     bolt the app itself puts in front of "Lowest latency".

Two files and not one, because they are asked at different moments: the flags
before the system's own fonts (the emoji font of Windows answers for a flag with
two letters), the marks after all of them. See CarriedPictures.kt.
"""
import os
import sys

from fontTools import subset
from fontTools.ttLib import TTFont
from fontTools.ttLib.tables._g_l_y_f import Glyph

REGIONAL_INDICATORS = range(0x1F1E6, 0x1F200)
TAGS = range(0xE0020, 0xE0080)
BLACK_FLAG = 0x1F3F4  # what the flags of England, Scotland and Wales begin with

# The first lines are pictures by default (Emoji_Presentation). The last are letters
# of a text unless the selector U+FE0F follows, and names do write them with it. A
# text that means the letter keeps it: this file is asked after every other font.
MARKS = (
    "⚡🔥🚀⭐🌟✨💎👑🏆🎯"
    "🌐🌍🌎🌏🌊🌈🌙🏠🏢🏁🚩"
    "🔒🔐🔑🔰✅❌⛔🚫❗❓"
    "🟢🟡🟠🔴🔵🟣⚪💚💙💛💜"
    "🎮🎬🎵📺📱💻📡📶🔋🔌"
    "📢🔔💬📌🎁💰💳📅📊📈"
    "🆓🆕🆙🔝💯⏰⏳⌛🔄🔗"
    "🤖👤👥👍👋🐢🐇🦅🦊🐼🧪"
    "🛡❤☁☀❄✈⚙⚠✔➡▶♾♻☢☣☠⚔⚜"
    "🖥🛰🗝🎖🕊🏝🏖🏔"
)

# The blacks of Twemoji, made for a white page: on this app's near-black cards the
# first stripe of Germany's flag was not there and the flag read as another one.
# Each becomes a dark grey that is told from the ground and still read as black.
# Only the three that fill whole stripes and shapes; the pure black of a coat of
# arms lies on a colour of its own flag and stays.
LIFTED = {0x141414: 0x3E4048, 0x292F33: 0x484C54, 0x31373D: 0x50545D}

COPYRIGHT = (
    "Graphics: Copyright 2020 Twitter, Inc and other contributors (Twemoji), "
    "licensed under CC-BY 4.0. Font: Copyright 2016-2018 Mozilla Foundation (twemoji-colr 0.7.0), "
    "licensed under the Apache License 2.0. Cut down to some of its pictures, "
    "their black made lighter, for Ghostlane."
)
LICENCE_URL = "https://creativecommons.org/licenses/by/4.0/"


def lift_blacks(font):
    for palette in font["CPAL"].palettes:
        for index, colour in enumerate(palette):
            lifted = LIFTED.get(colour.red << 16 | colour.green << 8 | colour.blue)
            if lifted is not None:
                palette[index] = colour._replace(red=lifted >> 16, green=lifted >> 8 & 0xFF, blue=lifted & 0xFF)


def add_space(font):
    """Gives the font a space, the one letter in it that is no picture.

    The flags stand behind every text, so a Persian word is tried in them too. The
    mark inside many such words that keeps two letters apart is drawn as the font's
    space, of no width; in a font without a space it is dropped, and the word then
    comes back from the shaper in two pieces, wider than it was. No space of a text
    is taken from here: the font the text is set in has one and is asked first.
    """
    order = [*font.getGlyphOrder(), "space"]
    font.setGlyphOrder(order)
    font["glyf"].glyphOrder = order
    font["glyf"].glyphs["space"] = Glyph()
    font["hmtx"].metrics["space"] = (font["head"].unitsPerEm // 4, 0)
    for table in font["cmap"].tables:
        if table.isUnicode():
            table.cmap[0x20] = "space"


def cut(source, codepoints, family, target):
    options = subset.Options()
    options.layout_features = ["*"]
    options.hinting = False
    options.notdef_outline = False
    # The time inside the file is the source's own, so that two runs make one file.
    options.recalc_timestamp = False
    options.drop_tables += ["FFTM", "GDEF", "gasp"]

    font = subset.load_font(source, options)
    missing = [hex(c) for c in codepoints if c not in font.getBestCmap()]
    if missing:
        raise SystemExit(f"{family}: the source has no picture for {missing}")
    cutter = subset.Subsetter(options)
    cutter.populate(unicodes=codepoints)
    cutter.subset(font)
    lift_blacks(font)
    add_space(font)

    names = font["name"]
    names.names = []
    for name_id, text in {
        0: COPYRIGHT,
        1: family,
        2: "Regular",
        3: f"{family} (Twemoji Mozilla 0.7.0)",
        4: family,
        5: "Version 0.7.0",
        6: family.replace(" ", ""),
        14: LICENCE_URL,
    }.items():
        names.setName(text, name_id, 3, 1, 0x409)
    font.save(target)


def main():
    source, target = sys.argv[1:]
    has = TTFont(source).getBestCmap()
    flags = [*REGIONAL_INDICATORS, BLACK_FLAG, *(c for c in TAGS if c in has)]
    cut(source, flags, "Ghostlane Flags", os.path.join(target, "ghostlane-flags.ttf"))
    cut(source, sorted(map(ord, MARKS)), "Ghostlane Marks", os.path.join(target, "ghostlane-marks.ttf"))


if __name__ == "__main__":
    main()
