#!/usr/bin/env python3
"""Pack any ANeko skin into the sheet the shader surfaces sample.

An ANeko skin is a folder with `skin.xml` (the motion state machine) plus one PNG per
frame (`akubi1.png`, `mati2.png`, ...). `statusbar.agsl` reads exactly one sheet,
`statusbar_sprite.png`, laid out in 8 columns with square cells and indexed the way
`neko_atlas_index.txt` says. This tool turns any skin - a local folder, a zip from the
Aneko catalog, or a catalog name fetched by URL - into that same layout, so any of the
~438 skins can be dropped into a surface without touching the shader.

    ./tools/aneko_atlas.py list [--refresh]
    ./tools/aneko_atlas.py build <skin-dir-or-zip> [--cell N] [--out DIR] [--name SLUG] [--preview]
    ./tools/aneko_atlas.py fetch "<catalog name>"  [same options] [--install]

Outputs in --out (default ~/builds/android/extract/aneko/atlas):

    <slug>_atlas.png    8 columns x ceil(frames/8) rows, cell x cell, nearest-resized
    <slug>_index.txt    frame name -> index / col / row (same format as neko_atlas_index.txt)
    <slug>_skin.json    the skin.xml state machine, repeats expanded, with ms durations
    <slug>_map.json     canonical slots (sit/scratch/sleep/yawn/run/wall/awake) -> this skin's frames
    <slug>_frames.glsl  optional constants for a shader - only with --glsl
    <slug>_preview.png  4x contact sheet with labels - only with --preview

Frame order is alphabetical by file name, which is what the live oneko atlas uses, so the
stock skin reproduces `neko_atlas_32.png` pixel for pixel and `F_*` constants keep their
meaning. `--install` copies the sheet to `shaders/live/statusbar_sprite.png` (the only
sheet the status bar reads today); it is never implicit, because that replaces the live cat.

Skins disagree about frame names (the stock oneko skin says `mati`/`kaki`/`rtogi`, the Pink
Nose Neko skin says `awake`/`scratch`/`rightclaw`), so the tool also resolves each skin to
canonical `S_*` slots and reports every fallback. A shader written against `S_SIT1`,
`S_SCRATCH2`, `S_RUN_R1`, ... then works with any skin; `F_<NAME>` constants are still
emitted for shaders that already speak one family's names.

Catalog: https://pass-with-high-score.github.io/Aneko-skin/skin.json (cached 1 day in
~/.cache/shaderfx/aneko-skin.json). Skins are community art under their own authors;
`skin.xml` names the author and it is preserved in the JSON.
"""

import argparse
import io
import json
import math
import os
import re
import shutil
import sys
import tempfile
import time
import urllib.request
import zipfile
import xml.etree.ElementTree as ET

from PIL import Image, ImageDraw

CATALOG_URL = "https://pass-with-high-score.github.io/Aneko-skin/skin.json"
CACHE = os.path.join(os.path.expanduser("~"), ".cache", "shaderfx", "aneko-skin.json")
CACHE_TTL = 24 * 3600
DEFAULT_OUT = os.path.join(os.path.expanduser("~"), "builds", "android", "extract", "aneko", "atlas")
LIVE_SHEET = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "shaders", "live",
                         "statusbar_sprite.png")
COLS = 8                      # statusbar.agsl does mod(frame, 8.0)
CELL = 32                     # the APK stores 64 px frames; 32 is the size the bar uses
MAX_ITEMS = 64                # enough of a state to rebuild its rhythm; loops are endless anyway

# Canonical slots every oneko descendant can fill, in the order tried. Patterns are full
# matches on the frame stem, case-insensitive; the first hit wins and the pattern position
# says whether it was the natural name or a fallback.
SEMANTIC = [
    ("AWAKE",    ["awake", "startled"]),
    ("SIT1",     ["mati1", "sit1", "wait1", "idle1", "stand1", "rest1", "awake"]),
    ("SIT2",     ["mati2", "sit2", "wait2", "idle2", "stand2", "rest2"]),
    ("SCRATCH1", ["kaki1", "scratch1", "wash1"]),
    ("SCRATCH2", ["kaki2", "scratch2", "wash2"]),
    ("SLEEP1",   ["sleep1", "sleep"]),
    ("SLEEP2",   ["sleep2", "sleep"]),
    ("YAWN1",    ["akubi1", "yawn1", "yawn", "yawn2"]),
    ("YAWN2",    ["akubi2", "yawn2", "yawn"]),
    ("YAWN_L",   ["akubi_l", "yawn_l", "yawnleft"]),
    ("YAWN_R",   ["akubi_r", "yawn_r", "yawnright"]),
    ("RUN_R1",   ["right1", "moveright1", "runright1", "run_right1"]),
    ("RUN_R2",   ["right2", "moveright2", "runright2", "run_right2"]),
    ("RUN_L1",   ["left1", "moveleft1", "runleft1", "run_left1"]),
    ("RUN_L2",   ["left2", "moveleft2", "runleft2", "run_left2"]),
    ("WALL_R1",  ["rtogi1", "rightclaw1", "wallright1", "clawright1"]),
    ("WALL_R2",  ["rtogi2", "rightclaw2", "wallright2", "clawright2"]),
    ("WALL_L1",  ["ltogi1", "leftclaw1", "wallleft1", "clawleft1"]),
    ("WALL_L2",  ["ltogi2", "leftclaw2", "wallleft2", "clawleft2"]),
    ("HOP",      ["jump1", "jump", "awake"]),
]
PAIRS = [("SIT1", "SIT2"), ("SCRATCH1", "SCRATCH2"), ("SLEEP1", "SLEEP2"), ("YAWN1", "YAWN2"),
         ("YAWN1", "YAWN_L"), ("YAWN1", "YAWN_R"),
         ("RUN_R1", "RUN_R2"), ("RUN_L1", "RUN_L2"), ("WALL_R1", "WALL_R2"), ("WALL_L1", "WALL_L2")]


# ---------------------------------------------------------------- catalog
def catalog(refresh=False):
    if not refresh and os.path.exists(CACHE) and time.time() - os.path.getmtime(CACHE) < CACHE_TTL:
        with open(CACHE, encoding="utf-8") as f:
            return json.load(f)
    with urllib.request.urlopen(CATALOG_URL, timeout=30) as r:
        data = json.load(r)
    os.makedirs(os.path.dirname(CACHE), exist_ok=True)
    with open(CACHE, "w", encoding="utf-8") as f:
        json.dump(data, f)
    return data


def cmd_list(args):
    skins = catalog(args.refresh)
    for s in skins:
        print("%-22s %-34s %s" % (s["name"], s["package"], s.get("author") or ""))
    print("\n%d skins" % len(skins))


def fetch_skin(name):
    skins = catalog()
    hits = [s for s in skins if s["name"].lower() == name.lower()]
    if not hits:
        hits = [s for s in skins if name.lower() in s["name"].lower()]
    if not hits:
        sys.exit("no catalog skin matches %r (try: aneko_atlas.py list)" % name)
    if len(hits) > 1:
        sys.exit("%r matches %d skins: %s" % (name, len(hits), ", ".join(s["name"] for s in hits[:12])))
    s = hits[0]
    tmp = tempfile.mkdtemp(prefix="aneko-skin-")
    zip_path = os.path.join(tmp, "skin.zip")
    print("fetching %s  (%s)" % (s["name"], s["url"]))
    with urllib.request.urlopen(s["url"], timeout=60) as r, open(zip_path, "wb") as f:
        shutil.copyfileobj(r, f)
    return zip_path, s


# ---------------------------------------------------------------- skin reading
def skin_dir_of(path):
    """A folder with skin.xml, extracting a zip to a temp dir first."""
    if os.path.isdir(path):
        for root, _dirs, files in os.walk(path):
            if "skin.xml" in files:
                return root
        sys.exit("no skin.xml under %s" % path)
    if zipfile.is_zipfile(path):
        tmp = tempfile.mkdtemp(prefix="aneko-skin-")
        with zipfile.ZipFile(path) as z:
            z.extractall(tmp)
        for root, _dirs, files in os.walk(tmp):
            if "skin.xml" in files:
                return root
        sys.exit("no skin.xml in %s" % path)
    sys.exit("%s is neither a folder nor a zip" % path)


def parse_skin(skin_dir):
    """skin.xml -> (params, states). Repeats expand to MAX_ITEMS; endless loops are flagged."""
    tree = ET.parse(os.path.join(skin_dir, "skin.xml"))
    root = tree.getroot()
    params = dict(root.attrib)
    endless = [False]

    def items(node, out):
        for child in node:
            tag = child.tag.split("}")[-1]
            if tag == "item":
                out.append([child.attrib.get("drawable", "").strip(),
                            int(child.attrib.get("duration", "-1"))])
            elif tag == "repeat-item":
                count = int(child.attrib.get("repeatCount", "-1"))
                block = []
                items(child, block)
                if not block:
                    continue
                if count < 0:                      # no repeatCount = forever
                    endless[0] = True
                    count = MAX_ITEMS // len(block) + 1
                for _ in range(count):
                    out.extend(list(i) for i in block)
                    if len(out) >= MAX_ITEMS:
                        return
            if len(out) >= MAX_ITEMS:
                return
        del out[MAX_ITEMS:]

    states = {}
    for m in root:
        tag = m.tag.split("}")[-1]
        if tag != "motion":
            continue
        endless[0] = False
        seq = []
        items(m, seq)
        states[m.attrib.get("state")] = {
            "nextState": m.attrib.get("nextState"),
            "checkWall": m.attrib.get("checkWall"),
            "checkMove": m.attrib.get("checkMove"),
            "loop": endless[0],
            "items": seq,
        }
    return params, states


def resolve(names):
    """Canonical slots -> this skin's frame indices, with fallbacks recorded."""
    lowered = {n.lower(): n for n in names}
    index = {n: i for i, n in enumerate(names)}
    slots = {}
    for slot, patterns in SEMANTIC:
        for rank, pat in enumerate(patterns):
            hit = lowered.get(pat)
            if hit is not None:
                slots[slot] = {"frame": hit, "index": index[hit], "via": pat, "rank": rank}
                break
    # a slot that could not be named rides its sibling (`SIT2` -> `SIT1`) so paced two-frame
    # animation still runs instead of freezing on one pose
    for a, b in PAIRS:
        if b not in slots and a in slots:
            slots[b] = dict(slots[a], via="=" + a, rank=9)
    return slots


def frame_files(skin_dir, all_frames=False):
    """Alphabetical PNG stems, restricted to what skin.xml actually references.

    The reference set is read straight from the XML: the state expansion above is capped, so
    frames used only past the cap (the yawn frames after a 50x sleep loop, for instance) would
    otherwise look unreferenced and fall out of the atlas.
    """
    used = set()
    for node in ET.parse(os.path.join(skin_dir, "skin.xml")).getroot().iter():
        if node.tag.split("}")[-1] == "item":
            name = (node.attrib.get("drawable") or "").strip()
            if name:
                used.add(name)
    have = {}
    for f in os.listdir(skin_dir):
        if f.lower().endswith(".png") and f.lower() != "icon.png":
            have[os.path.splitext(f)[0]] = os.path.join(skin_dir, f)
    names = sorted(have) if all_frames else (sorted(n for n in have if n in used) or sorted(have))
    missing = sorted(used - set(have))
    if missing:
        print("warning: skin.xml references missing frames: %s" % ", ".join(missing))
    extra = sorted(set(have) - used)
    if extra:
        print("note: %d frame(s) on disk not used by skin.xml, skipped: %s"
              % (len(extra), ", ".join(extra[:8]) + (" ..." if len(extra) > 8 else "")))
    if not names:
        sys.exit("no frames found in %s" % skin_dir)
    return names, have


# ---------------------------------------------------------------- shader patch
ID_OPEN, ID_CLOSE = "// >>> frame ids", "// <<< frame ids"


def patch_shader(shader_path, glsl_path):
    """Replace the S_* block between the markers in a shader with this skin's ids."""
    with open(glsl_path, encoding="utf-8") as f:
        ids = [ln.rstrip("\n") for ln in f if ln.startswith("const float S_")]
    if not ids:
        sys.exit("no S_ ids in %s (run with --glsl)" % glsl_path)
    with open(shader_path, encoding="utf-8") as f:
        lines = f.read().split("\n")
    a = next((i for i, ln in enumerate(lines) if ln.strip().startswith(ID_OPEN)), None)
    b = next((i for i, ln in enumerate(lines) if ln.strip().startswith(ID_CLOSE)), None)
    if a is None or b is None or b < a:
        sys.exit("%s has no '%s' / '%s' markers - not a skin-swappable shader"
                 % (shader_path, ID_OPEN, ID_CLOSE))
    with open(shader_path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines[:a + 1] + ids + lines[b:]))
    print("      patched %s (%d frame ids)" % (shader_path, len(ids)))


# ---------------------------------------------------------------- build
def slugify(s):
    s = re.sub(r"[^a-z0-9]+", "-", s.lower()).strip("-")
    return s or "skin"


def build(src, cell, out_dir, name, preview, glsl, install, all_frames=False, patch=None):
    skin_dir = skin_dir_of(src)
    params, states = parse_skin(skin_dir)
    names, paths = frame_files(skin_dir, all_frames)

    imgs = {n: Image.open(paths[n]).convert("RGBA") for n in names}
    sizes = {im.size for im in imgs.values()}
    if len(sizes) > 1:
        print("warning: mixed frame sizes %s, using %s" % (sorted(sizes), imgs[names[0]].size))

    rows = math.ceil(len(names) / COLS)
    w, h = COLS * cell, rows * cell
    sheet = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    index = {}
    for i, n in enumerate(names):
        im = imgs[n]
        if im.size != (cell, cell):
            im = im.resize((cell, cell), Image.NEAREST)
        col, row = i % COLS, i // COLS
        sheet.paste(im, (col * cell, row * cell))
        index[n] = (i, col, row)

    slug = slugify(name or params.get("name") or os.path.basename(skin_dir))
    os.makedirs(out_dir, exist_ok=True)
    atlas = os.path.join(out_dir, "%s_atlas.png" % slug)
    sheet.save(atlas)

    with open(os.path.join(out_dir, "%s_index.txt" % slug), "w", encoding="utf-8") as f:
        f.write("# cols=%d cell=%dx%d frames=%d\n" % (COLS, cell, cell, len(names)))
        for n in names:
            i, col, row = index[n]
            f.write("%s %d col=%d row=%d\n" % (n, i, col, row))

    meta = {
        "name": params.get("name") or slug,
        "package": params.get("package"),
        "author": params.get("author"),
        "source": os.path.abspath(skin_dir),
        "cell": cell,
        "cols": COLS,
        "rows": rows,
        "atlas": os.path.basename(atlas),
        "params": {k: v for k, v in params.items() if k not in ("name", "package", "author")},
        "frames": {n: {"index": index[n][0], "col": index[n][1], "row": index[n][2]} for n in names},
        "states": {k: dict(v, items=[{"frame": a, "ms": b} for a, b in v["items"]])
                   for k, v in states.items()},
    }
    with open(os.path.join(out_dir, "%s_skin.json" % slug), "w", encoding="utf-8") as f:
        json.dump(meta, f, indent=1)

    slots = resolve(names)
    with open(os.path.join(out_dir, "%s_map.json" % slug), "w", encoding="utf-8") as f:
        json.dump({"slug": slug, "name": meta["name"], "slots": slots}, f, indent=1)

    print("wrote %s  %dx%d  %d frames  (%d cols x %d rows, %d px cells)"
          % (atlas, w, h, len(names), COLS, rows, cell))
    print("      %s_index.txt  %s_skin.json  %s_map.json" % (slug, slug, slug))
    fallback = [s for s, v in slots.items() if v["rank"] > 0]
    missing = [s for s, _ in SEMANTIC if s not in slots]
    if fallback:
        print("      slots on a fallback name: " + ", ".join(
            "%s<-%s" % (s, slots[s]["via"]) for s in fallback if slots[s]["rank"] < 9))
    if missing:
        print("      WARNING: no frame for %s - a shader using them will not compile"
              % ", ".join(missing))

    if glsl:
        consts = ["// %s - frame ids for shaders (8-col atlas, %d px cells)" % (slug, cell),
                  "const float CELL = %d.0;" % cell, "",
                  "// canonical slots: the same shader runs on any skin", ]
        for s, _ in SEMANTIC:
            if s in slots:
                consts.append("const float S_%s = %d.0;%s" % (s, slots[s]["index"],
                              "   // via " + slots[s]["via"] if slots[s]["rank"] else ""))
        consts += ["", "// this skin's own frame names"]
        for n in names:
            consts.append("const float F_%s = %d.0;" % (re.sub(r"[^A-Za-z0-9]", "_", n).upper(), index[n][0]))
        path = os.path.join(out_dir, "%s_frames.glsl" % slug)
        with open(path, "w", encoding="utf-8") as f:
            f.write("\n".join(consts) + "\n")
        print("      %s_frames.glsl (%d S_ slots + %d F_ frames)" % (slug, len(slots), len(names)))
        if patch:
            patch_shader(os.path.abspath(os.path.expanduser(patch)),
                         os.path.join(out_dir, "%s_frames.glsl" % slug))

    if preview:
        scale, pad, label = 4, 2, 10
        pw, ph = COLS * (cell * scale + pad) + pad, rows * (cell * scale + pad + label) + pad
        pv = Image.new("RGBA", (pw, ph), (28, 30, 38, 255))
        d = ImageDraw.Draw(pv)
        for n in names:
            i, col, row = index[n]
            x = pad + col * (cell * scale + pad)
            y = pad + row * (cell * scale + pad + label)
            big = sheet.crop((col * cell, row * cell, col * cell + cell, row * cell + cell)) \
                       .resize((cell * scale, cell * scale), Image.NEAREST)
            pv.alpha_composite(big, (x, y))
            d.text((x, y + cell * scale + 1), "%d %s" % (i, n), fill=(170, 180, 200, 255))
        path = os.path.join(out_dir, "%s_preview.png" % slug)
        pv.save(path)
        print("      %s_preview.png (%dx, labelled)" % (slug, scale))

    if install:
        dest = os.path.abspath(LIVE_SHEET)
        sheet.save(dest)
        print("      INSTALLED -> %s" % dest)
        print("      this replaced the live status bar sheet; `shaderfx push statusbar` after a restart,")
        print("      or just wait a second - the module hot-reloads it by mtime.")
    return atlas


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)

    p = sub.add_parser("list", help="print the Aneko skin catalog")
    p.add_argument("--refresh", action="store_true")
    p.set_defaults(func=cmd_list)

    for cmd, needed in (("build", True), ("fetch", True)):
        p = sub.add_parser(cmd, help="pack a skin folder/zip" if cmd == "build" else "download + pack a catalog skin")
        p.add_argument("source", help="skin folder or zip" if cmd == "build" else "catalog skin name (exact or substring)")
        p.add_argument("--cell", type=int, default=CELL)
        p.add_argument("--out", default=DEFAULT_OUT)
        p.add_argument("--name", default=None, help="slug override")
        p.add_argument("--preview", action="store_true", help="4x labelled contact sheet")
        p.add_argument("--glsl", action="store_true", help="write <slug>_frames.glsl constants")
        p.add_argument("--install", action="store_true", help="copy the sheet to shaders/live/statusbar_sprite.png")
        p.add_argument("--all-frames", action="store_true",
                       help="include on-disk frames skin.xml never references (default: skip, like the app)")
        p.add_argument("--patch-shader", default=None, metavar="FILE",
                       help="rewrite the // >>> frame ids block in this shader with this skin's ids")
        p.set_defaults(func=cmd_build_or_fetch, kind=cmd)

    args = ap.parse_args()
    args.func(args)


def cmd_build_or_fetch(args):
    if args.kind == "fetch":
        zip_path, skin = fetch_skin(args.source)
        build(zip_path, args.cell, os.path.expanduser(args.out), args.name or skin["name"],
              args.preview, args.glsl or args.patch_shader, args.install, args.all_frames,
              args.patch_shader)
    else:
        build(args.source, args.cell, os.path.expanduser(args.out), args.name,
              args.preview, args.glsl or args.patch_shader, args.install, args.all_frames,
              args.patch_shader)


if __name__ == "__main__":
    main()
