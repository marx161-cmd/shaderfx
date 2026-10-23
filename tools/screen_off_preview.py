#!/usr/bin/env python3
"""Offline preview of the screen-off fade (shaderfx `test screen_off`).

Renders shaders/live/screen_off.frag (or the file given) on comrade with glslViewer against a
fresh phone screenshot at eight evenly spaced moments of the 1200 ms animation, using the REAL
ColorFade curve (verified 2026-10-23 in crDroid ColorFade.draw() + DisplayPowerController):
    f = (1 - cos(pi t)) / 2            (ObjectAnimator default AccelerateDecelerate, level 1->0)
    opacity = 1 - f^2
    gamma   = 1 / ((0.5 * sign(cos(pi f)) * cos(pi f)^2 + 0.5) * 0.9 + 0.1)
Never puts the phone to sleep. Output: captures/screen_off-<stamp>.png (contact sheet).
"""
import math, os, re, subprocess, sys, tempfile, time

PHONE = "100.69.13.12:5555"
REPO = os.path.expanduser("~/builds/android/android-mods/shaderfx")
frag = sys.argv[1] if len(sys.argv) > 1 else os.path.join(REPO, "shaders/live/screen_off.frag")
work = tempfile.mkdtemp(prefix="screen_off_")
shot = os.path.join(work, "shot.png")
with open(shot, "wb") as f:
    subprocess.run(["adb", "-s", PHONE, "exec-out", "screencap", "-p"], stdout=f, check=True, timeout=180)

src = open(frag).read()
src = "\n".join(l for l in src.splitlines() if not l.startswith("#extension") and "uniform samplerExternalOES" not in l)
src = src.replace("texUnit", "u_tex0")
src = re.sub(r"\bUV\b", "v_texcoord", src)
src = src.replace("varying vec2 v_texcoord;", "").replace("precision highp float;", "")
hdr = "#ifdef GL_ES\nprecision highp float;\n#endif\nuniform sampler2D u_tex0;\nvarying vec2 v_texcoord;\n"

ts = [0.1, 0.25, 0.4, 0.55, 0.7, 0.8, 0.88, 0.95]
ok = True
for i, t in enumerate(ts):
    f = (1 - math.cos(math.pi * t)) / 2
    c = math.cos(math.pi * f); sign = -1 if c < 0 else 1
    opacity = 1 - f * f
    gamma = 1.0 / ((0.5 * sign * c * c + 0.5) * 0.9 + 0.1)
    s = src.replace("uniform float opacity;", f"const float opacity = {opacity:.6f};").replace("uniform float gamma;", f"const float gamma = {gamma:.5f};")
    fp = os.path.join(work, f"f{i}.frag"); open(fp, "w").write(hdr + s)
    out = os.path.join(work, f"f{i}.png")
    r = subprocess.run(["glslViewer", fp, shot, "--headless", "--noncurses", "-w", "640", "-h", "1428",
                        "-e", f"screenshot,{out}", "-e", "quit"], stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=180)
    err = "error" in (r.stdout + r.stderr)
    ok &= not err
    print(f"t={t:.2f} opacity={opacity:.3f} gamma={gamma:.2f} {'COMPILE ERROR' if err else 'ok'}")
    if err:
        print("\n".join(l for l in (r.stdout + r.stderr).splitlines() if "error" in l)[:1200])
if ok:
    os.makedirs(os.path.join(REPO, "captures"), exist_ok=True)
    sheet = os.path.join(REPO, "captures", f"screen_off-{time.strftime('%Y%m%d-%H%M%S')}.png")
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", os.path.join(work, "f%d.png"), "-vf", "scale=240:-1,tile=8x1", sheet], check=True)
    print("contact sheet (t = 0.1 .. 0.95 of the fade, left to right):", sheet)
sys.exit(0 if ok else 1)
