#!/usr/bin/env python3
"""Temperature-pill glyphs for statusbar.agsl (scope.md 2026-10-28).

Renders "0123456789" + the degree sign in the status bar clock's font (the Storopia font overlay,
/product/fonts/Storopia.ttf, copy in tools/fonts/) at the clock's digit height, a touch bolder like
the clock chip (4x supersampled, 2 px stroke at 4x = half a pixel), white with coverage in alpha,
side by side in one row -> shaders/live/statusbar_sprite_glyphs.png (pushed with the shader by
`shaderfx push statusbar`). Writes each glyph's x and width into the shader between
`// >>> glyphs` and `// <<< glyphs`.
Usage: make_temp_glyphs.py [--size 32] [--stroke 2]
"""
import argparse
import re
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
FONT = ROOT / "tools/fonts/Storopia.ttf"
OUT = ROOT / "shaders/live/statusbar_sprite_glyphs.png"
SHADER = ROOT / "shaders/live/statusbar.agsl"
GLYPHS = "0123456789°"
SS = 4

ap = argparse.ArgumentParser()
ap.add_argument("--size", type=int, default=25, help="px at 1x (32 = the clock's 23 px digits; 25 = ~18 px for the battery-sized pill)")
ap.add_argument("--stroke", type=int, default=2, help="outline at 4x (2 = half a pixel bolder)")
a = ap.parse_args()

ft = ImageFont.truetype(str(FONT), a.size * SS)
asc, desc = ft.getmetrics()
H = (asc + desc) // SS + 2
cells, x = [], 0
for g in GLYPHS:
    w = int(round(ft.getlength(g) / SS)) + 1
    cells.append((g, x, w))
    x += w + 2                                            # 2 px gutter so neighbours never bleed
big = Image.new("L", (x * SS, H * SS), 0)
d = ImageDraw.Draw(big)
for g, gx, w in cells:
    d.text((gx * SS + SS // 2, SS + asc), g, font=ft, fill=255, anchor="ls", stroke_width=a.stroke, stroke_fill=255)
alpha = big.resize((x, H), Image.BOX)
img = Image.merge("RGBA", (Image.new("L", alpha.size, 255),) * 3 + (alpha,))
img.save(OUT)

# digit box (for vertical centring): rows that hold ink
rows = [y for y in range(H) if alpha.crop((0, y, x, y + 1)).getextrema()[1] > 40]
lines = ["// Rewritten by tools/make_temp_glyphs.py -- do not hand-edit between the markers.",
         f"const float G_H = {float(H)};          // sheet height",
         f"const float G_INK0 = {float(rows[0])};      // first / last row with ink (centre the digits on these)",
         f"const float G_INK1 = {float(rows[-1])};",
         "float glyphX(float i) {"]
for i, (g, gx, w) in enumerate(cells):
    lines.append(f"    if (i < {i}.5) return {float(gx)};")
lines.append("    return 0.0;\n}\nfloat glyphW(float i) {")
for i, (g, gx, w) in enumerate(cells):
    lines.append(f"    if (i < {i}.5) return {float(w)};")
lines.append("    return 0.0;\n}")
block = "\n".join(lines)
src = SHADER.read_text()
new, n = re.subn(r"(// >>> glyphs\n).*?(// <<< glyphs)", lambda m: m.group(1) + block + "\n" + m.group(2), src, flags=re.S)
if n != 1:
    raise SystemExit("no // >>> glyphs ... // <<< glyphs block in " + str(SHADER))
SHADER.write_text(new)
print(f"wrote {OUT.name} {x}x{H}, ink rows {rows[0]}..{rows[-1]}; patched {SHADER.name}")
