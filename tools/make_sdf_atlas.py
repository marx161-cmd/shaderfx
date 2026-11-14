#!/usr/bin/env python3
"""SDF atlas for cutout.agsl (scope.md 2026-11-10 "SPEC: TOP-BAND HUD v1").

One row of CELL x CELL cells at y >= 1, metrics row at y = 0:
  pixel x=i      red = advance of cell i in px (inked width + 2*BEARING at cell scale), green = ink centre y (cell px)
  pixel x=100..105 red = [CELL, cells_total, battery_cells_start, sdf_range_px, origami_cell, origami_face_cell]
Cells: 0-9 digits, 10 '.', 11 ☭, 12 ⛧, 13 %, 14 °, 15 '-'  (glyphs: Storopia, symbol-font fallback),
       16 battery body, 17 battery cavity, 18 battery emblem  (from the battery PNG's alpha / cyan / red),
       19 Origami ring = HUD temperature (2026-11-14): crDroid BatteryStyleOrigami's exact outline from
          tools/art/origami_perimeter.svg, drawn in the SQUARE view ORIGAMI_VIEW (x0, y0, side) in vector units,
       20 Origami face (eyes + smile = the ROM's charging "bolt"), tools/art/origami_face.svg, zoomed view FACE_VIEW.
Encoding: R = 128 + clamp(d / range, -1, 1) * 127 with d = signed distance in cell px (negative inside);
          G = 255 inside the mask else 0;  B unused;  A = 255.
Run WITHOUT python -I (scipy lives in the user site-packages).
Usage: make_sdf_atlas.py [--out shaders/live/cutout_shapes.png] [--battery tools/art/battery_src.png] [--cell 64] [--range 8]
"""
import argparse
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont
from scipy import ndimage as ndi

ROOT = Path(__file__).resolve().parents[1]
GLYPHS = list("0123456789.") + ["☭", "⛧", "%", "°", "-"]
BATT_START = len(GLYPHS)          # 16
ORIGAMI_CELL = BATT_START + 3     # 19
FACE_CELL = ORIGAMI_CELL + 1      # 20
CELLS = FACE_CELL + 1             # 21
ORIGAMI_VIEW = (2.575, -3.5, 18.8)   # square view on the 20x12 vector: ink 3.75..20.2 x -0.21..12 centred (cutout.agsl ORI_*)
FACE_VIEW = (7.4, 1.58, 9.2)         # the face is tiny (7.72..16.28 x 5.11..7.25): its own zoomed view (cutout.agsl FACE_*)
RASTER = 512                      # work size before the EDT
SYMBOL_FONTS = ["/usr/share/fonts/google-noto/NotoSansSymbols-Regular.ttf",
                "/usr/share/fonts/google-noto-sans-symbols-fonts/NotoSansSymbols-Regular.ttf"]


def find_font(paths, size):
    for p in paths:
        if Path(p).exists():
            return ImageFont.truetype(p, size)
    import subprocess
    out = subprocess.run(["fc-match", "-f", "%{file}", "Noto Sans Symbols"], capture_output=True, text=True).stdout
    return ImageFont.truetype(out.strip(), size)


def has_glyph(font, ch):
    m = font.getmask(ch).getbbox()
    n = font.getmask("￿").getbbox()       # .notdef shape for comparison
    return m is not None and m != n


BEARING, BASELINE, DIGIT_H = 0.06, 0.875, 0.70   # of the cell: ink starts at BEARING, sits on BASELINE, "0" is DIGIT_H tall


def glyph_mask(ch, storopia, symbols):
    """2026-11-10: ink LEFT-aligned at BEARING and standing on BASELINE (was centred in the cell, which put every
    glyph 10-14 px right of where HudState's advance layout expected it). Advance = ink width + 2 * BEARING."""
    font = storopia if has_glyph(storopia, ch) else symbols
    im = Image.new("L", (RASTER, RASTER), 0)
    d = ImageDraw.Draw(im)
    bb = font.getbbox(ch, anchor="ls")                 # relative to the left-baseline anchor
    d.text((BEARING * RASTER - bb[0], BASELINE * RASTER), ch, font=font, fill=255, anchor="ls")
    return np.array(im) > 128


def font_scaled(path_or_font_paths, is_symbol):
    """size the font so the Storopia '0' is DIGIT_H of the cell tall; symbols use the same size"""
    probe = ImageFont.truetype(str(ROOT / "tools/fonts/Storopia.ttf"), 100)
    bb = probe.getbbox("0", anchor="ls")
    size = int(100 * DIGIT_H * RASTER / (bb[3] - bb[1]))
    return find_font(path_or_font_paths, size) if is_symbol else ImageFont.truetype(str(ROOT / "tools/fonts/Storopia.ttf"), size)


def battery_masks(path):
    im = np.array(Image.open(path).convert("RGBA")).astype(int)
    r, g, b, a = (im[:, :, i] for i in range(4))
    body = a > 128
    emblem = (r > 200) & (g < 90) & (b < 110) & body
    cyan = (r < 60) & (g > 200) & (b > 220) & body
    lab, _ = ndi.label(cyan)
    centre = lab[im.shape[0] // 2, im.shape[1] // 2]
    cavity = lab == centre if centre else cyan
    ys, xs = np.nonzero(body)
    y0, y1, x0, x1 = ys.min(), ys.max() + 1, xs.min(), xs.max() + 1
    pad = int(0.06 * max(y1 - y0, x1 - x0))
    y0, y1, x0, x1 = y0 - pad, y1 + pad, x0 - pad, x1 + pad
    out = []
    for m in (body, cavity, emblem):
        crop = np.zeros((y1 - y0, x1 - x0), bool)
        sy0, sx0 = max(0, y0), max(0, x0)
        crop[sy0 - y0:sy0 - y0 + (min(m.shape[0], y1) - sy0), sx0 - x0:sx0 - x0 + (min(m.shape[1], x1) - sx0)] = \
            m[sy0:min(m.shape[0], y1), sx0:min(m.shape[1], x1)]
        side = max(crop.shape)
        sq = np.zeros((side, side), bool)
        oy, ox = (side - crop.shape[0]) // 2, (side - crop.shape[1]) // 2
        sq[oy:oy + crop.shape[0], ox:ox + crop.shape[1]] = crop
        out.append(np.array(Image.fromarray(sq.astype(np.uint8) * 255).resize((RASTER, RASTER), Image.LANCZOS)) > 128)
    return out


def origami_mask(svg_path, view=None):
    """Render the ROM path (even-odd) at RASTER in `view` (default ORIGAMI_VIEW) with ImageMagick; mask = alpha."""
    import re, subprocess, tempfile
    src = Path(svg_path).read_text()
    d = re.search(r'\sd="([^"]+)"', src).group(1)
    x0, y0, side = view or ORIGAMI_VIEW
    svg = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{RASTER}" height="{RASTER}" viewBox="{x0} {y0} {side} {side}">'
           f'<path fill-rule="evenodd" fill="#fff" d="{d}"/></svg>')
    with tempfile.TemporaryDirectory() as t:
        sp, pp = Path(t) / "o.svg", Path(t) / "o.png"
        sp.write_text(svg)
        subprocess.run(["magick", "-background", "none", str(sp), str(pp)], check=True)
        a = np.array(Image.open(pp).convert("RGBA"))[:, :, 3]
    assert a.shape == (RASTER, RASTER), a.shape
    return a > 128


def sdf_cell(mask, cell, rng):
    """mask at RASTER -> (R, G) arrays at cell size: R = encoded distance, G = inside."""
    d = ndi.distance_transform_edt(~mask) - ndi.distance_transform_edt(mask)   # px at RASTER, +outside
    scale = cell / RASTER
    d_small = np.array(Image.fromarray(d.astype(np.float32), mode="F").resize((cell, cell), Image.LANCZOS)) * scale
    r = np.clip(128 + np.clip(d_small / rng, -1, 1) * 127, 0, 255)
    g = np.where(d_small < 0, 255, 0)
    return r.astype(np.uint8), g.astype(np.uint8), d_small


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=str(ROOT / "shaders/live/cutout_shapes.png"))
    ap.add_argument("--battery", default=str(ROOT / "tools/art/battery_src.png"))
    ap.add_argument("--origami", default=str(ROOT / "tools/art/origami_perimeter.svg"))
    ap.add_argument("--origami-face", default=str(ROOT / "tools/art/origami_face.svg"))
    ap.add_argument("--cell", type=int, default=64)
    ap.add_argument("--range", type=int, default=8)
    a = ap.parse_args()
    cell, rng = a.cell, a.range
    storopia = font_scaled(None, False)
    symbols = font_scaled(SYMBOL_FONTS, True)
    masks = [glyph_mask(ch, storopia, symbols) for ch in GLYPHS] + battery_masks(a.battery) + [origami_mask(a.origami), origami_mask(a.origami_face, FACE_VIEW)]
    img = np.zeros((cell + 1, CELLS * cell, 4), np.uint8)
    img[:, :, 3] = 255
    for i, m in enumerate(masks):
        r, g, d = sdf_cell(m, cell, rng)
        img[1:, i * cell:(i + 1) * cell, 0] = r
        img[1:, i * cell:(i + 1) * cell, 1] = g
        cols = np.nonzero((d < 0).any(axis=0))[0]
        rows = np.nonzero((d < 0).any(axis=1))[0]
        adv = int(cols.max() - cols.min() + 1 + 2 * BEARING * cell) if len(cols) else cell // 2
        img[0, i, 0] = min(255, adv)
        img[0, i, 1] = int(round((rows.min() + rows.max() + 1) / 2)) if len(rows) else cell // 2   # G = ink centre y (flipV pivot)
    for j, v in enumerate([cell, CELLS, BATT_START, rng, ORIGAMI_CELL, FACE_CELL]):
        img[0, 100 + j, 0] = v
    Image.fromarray(img, "RGBA").save(a.out)
    print(f"{a.out}: {img.shape[1]}x{img.shape[0]} cells {CELLS} x {cell}px range {rng}px")


if __name__ == "__main__":
    main()
