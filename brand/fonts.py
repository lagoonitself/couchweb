#!/usr/bin/env python3
"""Makes mpv's two fonts from the Google Sans the Android apps use. Run: uv run --with fonttools python brand/fonts.py"""
import pathlib
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

ROOT = pathlib.Path(__file__).resolve().parent.parent

for weight, name in ((400, "Regular"), (700, "Bold")):
    font = instantiateVariableFont(TTFont(ROOT / "freedooom/assets/fonts/google-sans.ttf"), {"wght": weight})
    for record in font["name"].names:
        # A name of its own, so mpv never takes a Google Sans installed on the computer instead.
        names = {1: "Lagoon Sans", 2: name, 4: f"Lagoon Sans {name}", 6: f"LagoonSans-{name}"}
        record.string = names.get(record.nameID, record.toUnicode())
    os2 = font["OS/2"]
    os2.usWeightClass = weight
    if name == "Bold":
        os2.fsSelection = os2.fsSelection & ~0x40 | 0x20
        font["head"].macStyle |= 1
    # libass sizes text by these. Google Sans leaves room for stacked Indian letters, which would halve every word and subtitle.
    os2.usWinAscent, os2.usWinDescent = 1108, 322
    font.save(ROOT / f"freedooom-desktop/ui/fonts/lagoon-sans-{name.lower()}.ttf")
