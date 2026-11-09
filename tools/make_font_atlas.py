#!/usr/bin/env python3
"""Font atlas for cutout.agsl (scope.md 2026-11-09): printable ASCII 32..126 in the status bar clock's font
(Storopia, same as the temperature pill), white with coverage in alpha, one fixed-width cell per glyph.
Glyphs: code 32..126, then 127 = '·' (middle dot), 128 = '…'. Row 0 is METRICS (alpha 255): pixel i (0..96)
red = advance of glyph i (code 32+i) in px; pixel 100 red = cell height, 101 = first ink row, 102 = last ink
row (digits/caps), 103 = cell width. Glyph cells start at y=1.
-> shaders/live/cutout_font.png.  Usage: make_font_atlas.py [--size 25] [--stroke 2]
"""
import argparse
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
FONT = ROOT / "tools/fonts/Storopia.ttf"
OUT = ROOT / "shaders/live/cutout_font.png"
SS = 4
ap = argparse.ArgumentParser()
ap.add_argument("--size", type=int, default=25)
ap.add_argument("--stroke", type=int, default=2)
a = ap.parse_args()
ft = ImageFont.truetype(str(FONT), a.size * SS)
asc, desc = ft.getmetrics()
H = (asc + desc) // SS + 2
chars = [chr(c) for c in range(32, 127)] + ["\u00b7", "\u2026"]
adv = [int(round(ft.getlength(ch) / SS)) + 1 for ch in chars]
CW = max(adv) + 2
W = CW * len(chars)
big = Image.new("L", (W * SS, H * SS), 0)
d = ImageDraw.Draw(big)
for i, ch in enumerate(chars):
    d.text((i * CW * SS + SS // 2, SS + asc), ch, font=ft, fill=255, anchor="ls", stroke_width=a.stroke, stroke_fill=255)
alpha = big.resize((W, H), Image.BOX)
img = Image.new("RGBA", (W, H + 1), (0, 0, 0, 0))
glyphs = Image.merge("RGBA", (Image.new("L", alpha.size, 255),) * 3 + (alpha,))
img.paste(glyphs, (0, 1))
# ink rows of digits + capitals (for vertical centring)
ref = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
rows = set()
for ch in ref:
    i = chars.index(ch)
    cell = alpha.crop((i * CW, 0, i * CW + CW, H))
    for y in range(H):
        if cell.crop((0, y, CW, y + 1)).getextrema()[1] > 40:
            rows.add(y)
for i, v in enumerate(adv):
    img.putpixel((i, 0), (min(255, v), 0, 0, 255))
for i, v in enumerate([H, min(rows), max(rows), CW]):
    img.putpixel((100 + i, 0), (min(255, v), 0, 0, 255))
img.save(OUT)
print(f"{OUT}: {img.size[0]}x{img.size[1]} cell {CW}x{H} ink {min(rows)}..{max(rows)}")
