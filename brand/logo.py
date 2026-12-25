#!/usr/bin/env python3
"""Draws the Lagoon Movies logo everywhere: a white TV with two antennas on Lagoon Music's black tile.
Change it here, then run: uv run --with pillow python brand/logo.py (needs rsvg-convert)."""
import io
import pathlib
import re
import subprocess
from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parent.parent
TOP, BOTTOM = "#242424", "#0C0C0C"  # As in Lagoon Music.
# Drawn on a 256 x 256 square with one thick round line: the set, then the two antennas.
MARK = "M74 100H182A24 24 0 0 1 206 124V182A24 24 0 0 1 182 206H74A24 24 0 0 1 50 182V124A24 24 0 0 1 74 100Z M88 50L128 98L168 50"
THICK = 19
FADE = f'<linearGradient id="tile" x2="0" y2="1"><stop stop-color="{TOP}"/><stop offset="1" stop-color="{BOTTOM}"/></linearGradient>'
RIM = ('<linearGradient id="rim" x2="0" y2="1"><stop stop-color="#FFF" stop-opacity=".3"/><stop offset=".5" stop-color="#FFF" stop-opacity=".08"/>'
       '<stop offset="1" stop-color="#FFF" stop-opacity=".22"/></linearGradient>')
TILE = (f'<defs>{FADE}{RIM}</defs><rect width="256" height="256" rx="58" fill="url(#tile)"/>'
        '<rect x="1" y="1" width="254" height="254" rx="57" fill="none" stroke="url(#rim)" stroke-width="2"/>'
        f'<path fill="none" stroke="#FFF" stroke-width="{THICK}" stroke-linecap="round" stroke-linejoin="round" d="{MARK}"/>')


def svg(box, body):
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {box}">{body}</svg>\n'


def png(source, width):
    out = subprocess.run(["rsvg-convert", "-w", str(width)], input=source.encode(), stdout=subprocess.PIPE, check=True).stdout
    return Image.open(io.BytesIO(out)).convert("RGBA")


def vector(w, h, body):
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt"\n'
            f'    android:width="{w}dp" android:height="{h}dp" android:viewportWidth="{w}" android:viewportHeight="{h}">\n{body}</vector>\n')


def tile(w, h):
    return (f'  <path android:pathData="M0 0H{w}V{h}H0Z">\n    <aapt:attr name="android:fillColor">\n'
            f'      <gradient android:type="linear" android:startX="0" android:startY="0" android:endX="0" android:endY="{h}" android:startColor="{TOP}" android:endColor="{BOTTOM}"/>\n'
            '    </aapt:attr>\n  </path>\n')


def group(x, y, scale, shape):
    return f'  <group android:translateX="{x}" android:translateY="{y}" android:scaleX="{scale}" android:scaleY="{scale}">\n    {shape}\n  </group>\n'


LINE = (f'<path android:strokeColor="#FFFFFF" android:strokeWidth="{THICK}" android:strokeLineCap="round" android:strokeLineJoin="round" '
        f'android:pathData="{MARK}"/>')


def main():
    square = svg("256 256", TILE)
    (ROOT / "brand/lagoon-movies.svg").write_text(square)
    desk = ROOT / "freedooom-desktop/build-res"
    (desk / "icon.svg").write_text(square)
    png(square, 512).save(desk / "icon.png")
    png(square, 256).save(desk / "icon.ico", sizes=[(n, n) for n in (16, 24, 32, 48, 64, 128, 256)])
    png(square, 1024).save(desk / "icon.icns")

    (ROOT / "freedooom/res/drawable/icon.xml").write_text(vector(96, 96, tile(96, 96) + group(0, 0, .375, LINE)))
    (ROOT / "freedooom-mobile/res/drawable/icon.xml").write_text(vector(96, 96, tile(96, 96) + group(0, 0, .375, LINE)))
    (ROOT / "freedooom-mobile/res/drawable/icon_fg.xml").write_text(vector(108, 108, group(22, 22, .25, LINE)))
    name = "".join(re.findall(r'<path fill="#FFF" d="([^"]*)" id="name"/>', (ROOT / "docs/assets/banner.svg").read_text()))
    (ROOT / "freedooom/res/drawable/banner.xml").write_text(vector(320, 180, tile(320, 180) + group(19, 47, .335, LINE)
                                                                + group(100, 105, .285, f'<path android:fillColor="#FFFFFF" android:pathData="{name}"/>')))


if __name__ == "__main__":
    main()
