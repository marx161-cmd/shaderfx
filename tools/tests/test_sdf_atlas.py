#!/usr/bin/env python3
"""Checks for tools/make_sdf_atlas.py (run: python3 -I tools/tests/test_sdf_atlas.py). Plain asserts, no pytest."""
import subprocess, sys, tempfile
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
TOOL = ROOT / "tools" / "make_sdf_atlas.py"
CELL, CELLS, BATT_START, RANGE = 64, 19, 16, 8


def build(out):
    subprocess.run([sys.executable, str(TOOL), "--out", str(out),
                    "--battery", str(ROOT / "tools/art/battery_src.png")], check=True)
    return np.array(Image.open(out).convert("RGBA")).astype(int)


def cell(img, i):
    return img[1:1 + CELL, i * CELL:(i + 1) * CELL]


def ink_centre(c):
    ys, xs = np.nonzero(c[:, :, 1] > 128)            # G = inside mask
    assert len(xs) > 0, "cell has no ink"
    return int(ys.mean()), int(xs.mean())


with tempfile.TemporaryDirectory() as d:
    out = Path(d) / "atlas.png"
    img = build(out)
    assert img.shape[1] == CELLS * CELL, f"width {img.shape[1]} != {CELLS * CELL}"
    assert img.shape[0] == CELL + 1, f"height {img.shape[0]} != {CELL + 1}"
    meta = [int(img[0, 100 + i, 0]) for i in range(4)]
    assert meta == [CELL, CELLS, BATT_START, RANGE], f"metrics {meta}"
    # digit 0: inside at an inked pixel, outside at the corner
    c0 = cell(img, 0)
    y, x = ink_centre(c0)
    ys, xs = np.nonzero(c0[:, :, 1] > 128)
    assert c0[ys[0], xs[0], 0] < 128, "inked pixel of '0' must read inside"
    assert c0[0, 0, 0] > 128, "corner of '0' cell must read outside"
    # battery body / cavity / emblem
    body, cav, emb = cell(img, 16), cell(img, 17), cell(img, 18)
    assert body[CELL // 2, CELL // 2, 0] < 128, "battery body centre must be inside"
    cy, cx = ink_centre(cav)
    assert cav[cy, cx, 0] < 128, "cavity centre must be inside"
    ey, ex = ink_centre(emb)
    assert ex < CELL // 3, f"emblem sits in the left third, got x={ex}"
    assert emb[ey, ex, 0] < 128, "emblem centre must be inside"
    # ☭ advance
    adv = int(img[0, 11, 0])
    assert 20 < adv < 64, f"☭ advance {adv}"
    # symbol cells are inked (font fallback worked)
    for i in (11, 12, 13, 14):
        ink_centre(cell(img, i))
print("test_sdf_atlas: OK")
