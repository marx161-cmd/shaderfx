#!/usr/bin/env python3
"""Builds shaders/live/statusbar_sprite.png: the status bar cat, 5 frames of 16x16 in a row
(walk A, walk B, sit, sleep, jump), facing RIGHT; the shader mirrors it for left.
Edit the ASCII art and re-run; then `shaderfx push statusbar` sends the sheet along.
Legend: . transparent  w fur  k dark (eyes)  m magenta (nose / collar)  g shadow fur
"""
import struct, zlib, os

FRAMES = {
"walkA": """
................
............ww..
...........wwww.
..........wwwwww
..........wwkwkw
..........wwwwww
..........wwwmww
.w........wwwww.
.ww.wwwwwwwmww..
..wwwwwwwwwwww..
...wwwwwwwwwww..
....wwwwwwwww...
....ww..ww......
....ww...ww.....
...ww.....ww....
................
""",
"walkB": """
................
............ww..
...........wwww.
..........wwwwww
..........wwkwkw
..........wwwwww
..........wwwmww
.w........wwwww.
.ww.wwwwwwwmww..
..wwwwwwwwwwww..
...wwwwwwwwwww..
....wwwwwwwww...
....ww...ww.....
.....ww..ww.....
....ww....ww....
................
""",
"sit": """
................
...........ww...
..........wwww..
.........wwwwww.
.........wwkwkw.
.........wwwwww.
.........wwwmww.
........wwwwww..
.......wwwmwww..
......wwwwwwww..
.w....wwwwwwww..
.ww..wwwwwwwww..
..wwwwwwwwwwww..
.....ww....ww...
.....ww....ww...
................
""",
"sleep": """
................
................
................
................
................
.......wwwwww...
.....wwwwwwwww..
....wwwwwwwwwww.
...wwwwwwwwkwkw.
..wwwwwwwwwwwww.
..wwwwwwwwwwmww.
..wwwwwwwwwwwww.
...wwwwwwwwwww..
....wwwwwwwww...
................
................
""",
"jump": """
................
............ww..
...........wwww.
..........wwwwww
..........wwkwkw
..........wwwwww
..........wwwmww
.w........wwwww.
.ww.wwwwwwwmww..
..wwwwwwwwwwww..
...wwwwwwwwwww..
....wwwwwwwww...
....wwwwwwww....
................
................
................
""",
}
ORDER = ["walkA", "walkB", "sit", "sleep", "jump"]
COL = {"w": (235, 242, 255, 255), "k": (20, 20, 36, 255), "m": (255, 20, 115, 255),
       "g": (150, 160, 190, 255), ".": (0, 0, 0, 0)}

W, H = 16 * len(ORDER), 16
px = [[(0, 0, 0, 0)] * W for _ in range(H)]
for fi, name in enumerate(ORDER):
    rows = [r for r in FRAMES[name].strip("\n").splitlines()]
    assert len(rows) == 16, (name, len(rows))
    for y, row in enumerate(rows):
        assert len(row) == 16, (name, y, row)
        for x, ch in enumerate(row):
            px[y][fi * 16 + x] = COL[ch]

raw = b"".join(b"\x00" + bytes(c for p in row for c in p) for row in px)
def chunk(t, d): return struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", W, H, 8, 6, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")
out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "shaders", "live", "statusbar_sprite.png")
open(out, "wb").write(png)
print("wrote", os.path.normpath(out), f"{W}x{H}")
