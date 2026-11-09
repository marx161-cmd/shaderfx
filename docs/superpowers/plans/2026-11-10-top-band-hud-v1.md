# Top-Band HUD v1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace the stock right half of the Pixel's status bar with one hologram instrument drawn by `cutout.agsl`: a lens that recolours what is under the band, projected glyph readouts (☭ temperature, ⛧ download MB/s, flipped-⛧ upload MB/s), the user's battery icon, a Tix clock, and a wild neko who bats things over and runs to taps.

**Architecture:** Pure-Java state (`TixClock`, `Readouts`, `HudState`) computes everything that is not pixels and is JUnit-tested on the JVM; `BehindCapture` (hardened spike) feeds the backdrop as a GPU texture; `CutoutFx` is glue that packs state into uniforms; `cutout.agsl` draws. One SDF atlas (`cutout_shapes.png`, made by `tools/make_sdf_atlas.py`) holds the battery fields and the glyphs.

**Tech Stack:** Java 17 + Kotlin (LSPosed module in SystemUI, compileSdk 36, public SDK + reflection for hidden APIs), AGSL (RuntimeShader), Python 3 + Pillow + scipy (tools), JUnit 4.13.2 (cached in ~/.gradle), `~/bin/shaderfx` (bash) for push/test, adb over Tailscale (`-s 100.69.13.12:5555`).

**Spec:** `scope.md`, entries "2026-11-10 00:50 — SPEC: TOP-BAND HUD v1" through "01:07 CORRECTION" (and the brainstorm entries before them).

## Global Constraints

- Band = CutoutFx overlay 1280x330 px; status bar 67 px; ring at (640,102) r≈61 (from `ring.bounds()`), rail y = `floorY()` = ringY + ringR + 2.
- Left of the ring stays empty. Objects from the ring's right edge + 24 px to x = 1250, order: ☭ temp · ⛧ down · flipped-⛧ up · battery icon · Tix clock (far right).
- Palette: teal `#00FFA3`, red `#FF0062`, light teal `#66FFE8`, near-black `(0.02,0.06,0.05)`. Red for battery < 20 %.
- Lens: capture at 1/4 scale (320x82), 10 Hz default, palette-complement per 12 px box, luminance weight 2, detail `0.55 + 0.45*(1-y)`, slab alpha 0.85, fallback to plain dark fill after 2 s without a capture.
- Cost rule: full frame rate only while something moves or a hero is up; otherwise the lens tick drives redraws.
- Neko: pixel art, never rotated, sprite scale 2.0; glyph/shape rendering via SDF, no grain finer than 6 px.
- No pills anywhere. Nothing of Iconify's touched. Stock clock/battery/traffic stay off (user's settings).
- Build: `./gradlew --offline -q assembleDebug`; install `BLAZER_SYSAPP_INSTALL_OK=1 adb -s 100.69.13.12:5555 install -r app/build/outputs/apk/debug/app-debug.apk`; reload hooks `adb shell 'su -c "kill $(pidof com.android.systemui)"'`. Shader push: `shaderfx push cutout` (after Task 5).
- Commits: stage explicit paths only (never `git commit -a`); phone tests announced to the user in batches.

## Review Focus

1. Time 00:00 → every Tix group has 0 lit pips; the grid must still read as a clock (ghost pips visible). Test in Task 1.
2. Download > 99.9 MB/s or battery 100 % → readouts must not overflow their slot or overlap the neighbour. Tests in Task 2 (format) and Task 7 (layout widths).
3. Capture failing (returns null) for > 2 s → slab falls back to plain fill, logged once, no frame spam. Test in Task 4.
4. Tap while neko is mid-climb or napping on the charging battery → she finishes/leaves cleanly, no teleport. Phone test in Task 6.
5. Charger disconnect while napping → she wakes (STARTLE) and the battery hero plays once; no stuck NAP. Phone test in Task 6.

---

### Task 1: JVM tests + `TixClock` (pure Java)

**Files:**
- Modify: `app/build.gradle.kts:34-37` (add `testImplementation("junit:junit:4.13.2")`)
- Create: `app/src/main/java/dev/marx/shaderfx/hud/TixClock.java`
- Test: `app/src/test/java/dev/marx/shaderfx/hud/TixClockTest.java`

**Interfaces:**
- Produces: `final class TixClock` with `static final int[] GROUP_SIZES = {3, 9, 6, 9}` (hour tens, hour ones, minute tens, minute ones), `static final int PIPS = 27`;
  `void setTime(int hour24, int minute)` (lights/unlights pips IN PLACE: adds the lowest-index unlit pip of the group when the digit grows, unlights the highest-index lit pip when it shrinks);
  `void bat(int pip, long nowMs)` (pip leaves its group: `offset(pip)` eases to the rail position `+1.0` over 1000 ms and the pip counts as unlit until recollected);
  `void recollect(int group, long nowMs)` (all batted pips of the group return, lit count restored to the digit);
  `void hourly(long nowMs)` (recollect all groups);
  `boolean lit(int pip)`, `float offset(int pip, long nowMs)` (0 = in place, 1 = fully rolled away, eased), `int group(int pip)`,
  `float[] pack(long nowMs)` (27 floats: `lit ? 1 : 0` + `offset` * 2 → shader decodes `floor(v/2)`=offset bucket, no: pack as `lit*1 + offset*0.5`? — decide: `v = (lit ? 1f : 0f) + 2f * offset`, offset in [0,1], shader reads `lit = fract(v) == 0 && v < 2 ? ...` is ambiguous → use TWO arrays instead: `float[] litPack()` (27 of 0/1) and `float[] offsetPack(long nowMs)` (27 of 0..1)).
- Consumes: nothing.

- [ ] **Step 1: Add JUnit to `app/build.gradle.kts`** — in `dependencies { }` add `testImplementation("junit:junit:4.13.2")`.
- [ ] **Step 2: Write the failing tests** in `TixClockTest.java`:
  - `setTime_23_45_lightsCounts`: after `setTime(23,45)` lit counts per group are `{2,3,4,5}`.
  - `setTime_00_00_allDark`: `{0,0,0,0}`; `GROUP_SIZES` sums to 27.
  - `minuteTick_changesOnePipInPlace`: `setTime(10,8)` then `setTime(10,9)` → exactly one pip changed, all others identical.
  - `bat_rollsOutAndUnlights`: `setTime(23,45); bat(firstLit(3), 0)`; `lit(p)` false; `offsetPack(500)[p]` in (0.3,0.7); `offsetPack(1000)[p] == 1f`.
  - `recollect_restoresDigit`: after bat, `recollect(3, 2000)` → lit count of group 3 back to 5, offset 0.
  - `hourly_recollectsAll`: bat one pip in two groups, `hourly()` → all counts restored.
- [ ] **Step 3: Run `./gradlew --offline -q testDebugUnitTest --tests 'dev.marx.shaderfx.hud.TixClockTest'`** — expected: FAIL (class not found).
- [ ] **Step 4: Implement `TixClock`** (easing: `offset = smoothstep(0,1, (now-batAt)/1000)` — implement smoothstep by hand, no android imports).
- [ ] **Step 5: Run the tests** — expected: PASS.
- [ ] **Step 6: Commit** `git add app/build.gradle.kts app/src/main/java/dev/marx/shaderfx/hud/TixClock.java app/src/test/java/dev/marx/shaderfx/hud/TixClockTest.java && git commit -m "hud: TixClock (pips lit in place, bat/recollect/hourly) + JUnit"`

### Task 2: `Readouts` — formatting and glyph codes (pure Java)

**Files:**
- Create: `app/src/main/java/dev/marx/shaderfx/hud/Readouts.java`
- Test: `app/src/test/java/dev/marx/shaderfx/hud/ReadoutsTest.java`

**Interfaces:**
- Produces: `final class Readouts` with glyph codes = atlas cell indices (Task 3 fixes the atlas order: cells 0-9 digits, 10 `.`, 11 `☭`, 12 `⛧`, 13 `%`, 14 `°`, 15 `-`);
  `static String mbps(double bytesPerSecond)` → MB/s text with the rule: `< 0.005` → `"0.00"`; `< 10` → two decimals (`"5.20"`? NO: spec example `5.2` → ONE decimal below 10, `"0.1"` style; ≥ 10 → integer, e.g. `"12"`, ≥ 100 → `"100"`; cap at `"999"`);
  `static String temp(float c)` → `"32"` (rounded, clamped -9..99); `static String battery(int pct)` → `"64"`, `"100"`;
  `static int[] codes(String s)` (digits/`.`/`-` → cells; other chars → cell 15);
  `static final int SYM_TEMP = 11, SYM_DOWN = 12, SYM_UP_FLIPPED = 12` (same glyph; the shader flips via a flag).
- Consumes: nothing.

- [ ] **Step 1: Write the failing tests**: `mbps_examples` (`5_200_000 → "5.2"`, `100_000 → "0.1"`, `4_000 → "0.00"`, `12_300_000 → "12"`, `2e9 → "999"`); `temp_rounds_clamps` (`31.6f → "32"`, `120f → "99"`); `battery_100`; `codes_mapsDigitsDotDash` (`"5.2" → {5,10,2}`, `"-3" → {15,3}`).
- [ ] **Step 2: Run tests** — expected FAIL.
- [ ] **Step 3: Implement `Readouts`** (no android imports; `String.format(Locale.ROOT, ...)`).
- [ ] **Step 4: Run tests** — expected PASS.
- [ ] **Step 5: Commit** `git add app/src/main/java/dev/marx/shaderfx/hud/Readouts.java app/src/test/java/dev/marx/shaderfx/hud/ReadoutsTest.java && git commit -m "hud: Readouts (MB/s, temp, battery text + glyph codes)"`

### Task 3: `tools/make_sdf_atlas.py` → `shaders/live/cutout_shapes.png`

**Files:**
- Create: `tools/make_sdf_atlas.py`, `tools/tests/test_sdf_atlas.py` (plain `python3 -I` script with asserts, run by hand)
- Create (output): `shaders/live/cutout_shapes.png`; Copy input: `tools/art/battery_src.png` (= `~/drop/cyberpunk-battery-icon--front-view--horizontal-bat.png-1794266581265.png`)

**Interfaces:**
- Produces: PNG, cells of `CELL = 64` px on row 1.. (y ≥ 1), metrics row y = 0: pixel x=i red = cell advance (px of the 64-cell actually inked, for glyph spacing), x=100..103 red = `[CELL, cells_total, battery_cells_start, sdf_range_px]`.
  Cell order (indices used by `Readouts`): 0-9 digits (Storopia), 10 `.`, 11 `☭`, 12 `⛧`, 13 `%`, 14 `°`, 15 `-`, then battery fields 16 body, 17 cavity, 18 emblem (each an SDF of the mask, distances encoded `128 + clamp(d/sdf_range_px, -1, 1) * 127` in the R channel; G = 255 inside the mask, B unused).
  Symbol glyphs from `Noto Sans Symbols` when Storopia lacks them (check `getmask().getbbox()` AND that the bbox differs from `.notdef`'s).
  `sdf_range_px = 8` (at cell scale). Battery fields are made from the PNG alpha (body), cyan component at centre (cavity), red mask (emblem), rasterised at 512 px then EDT then resized to 64 px cells; aspect preserved, padded.
- Consumes: `Storopia.ttf` in `tools/fonts/`, system font Noto Sans Symbols.

- [ ] **Step 1: Write `tools/tests/test_sdf_atlas.py`**: builds the atlas into a temp path, asserts: image width `== 19 * 64`, metrics `[100..103]` red `== [64, 19, 16, 8]`; cell 0 (`0`) centre pixel R `< 128` (inside ink) at the glyph's ink centre and `> 128` at the cell corner; cell 16 (body) R `< 128` at the cell centre, cell 17 (cavity) R `< 128` at the cavity centre, cell 18 (emblem) R `< 128` somewhere in its left third; advance of cell 11 (`☭`) in (20, 64).
- [ ] **Step 2: Run `python3 -I tools/tests/test_sdf_atlas.py`** — expected FAIL (module missing).
- [ ] **Step 3: Implement `make_sdf_atlas.py`** (`argparse`: `--out`, `--battery tools/art/battery_src.png`, `--cell 64`, `--range 8`; raster with Pillow `ImageFont`, EDT with `scipy.ndimage.distance_transform_edt`, down-scale with `Image.resize(LANCZOS)` of the float field, not of the mask).
- [ ] **Step 4: Run the test** — expected PASS; then run the tool for real to produce `shaders/live/cutout_shapes.png`.
- [ ] **Step 5: Commit** `git add tools/make_sdf_atlas.py tools/tests/test_sdf_atlas.py tools/art/battery_src.png shaders/live/cutout_shapes.png && git commit -m "tools: SDF atlas (digits, ☭ ⛧ % ° . -, battery body/cavity/emblem)"`

### Task 4: `BehindCapture` (harden the spike) and remove `SpikeBehind`

**Files:**
- Create: `app/src/main/java/dev/marx/shaderfx/BehindCapture.java` (from `SpikeBehind.java`, then delete the spike file)
- Modify: `app/src/main/java/dev/marx/shaderfx/CutoutFx.java:170` (poll call) and `:273-278` (bind block)
- Delete: `app/src/main/java/dev/marx/shaderfx/SpikeBehind.java`

**Interfaces:**
- Produces: `final class BehindCapture` — `static void poll(View overlay)` (main thread, every 500 ms from `watch()`); flag file `/data/local/tmp/shaderfx/hud_lens.txt` (absent = off, content `"on"` or an interval ms; default interval 100); `static void setFast(boolean fast)` (fast = 33 ms, else the configured interval); `static BitmapShader shader()` (null when off OR stale > 2000 ms → fallback), `static boolean fresh()`, `static int width()/height()`, `static BitmapShader dummy()`; log tag lines `"behind: n=60 avg=… max=… fail=… buf=WxH interval=…"` and ONE `"behind: stale, fallback"` per outage.
- Consumes: nothing new (same WMS capture + skip-screenshot as the spike).

- [ ] **Step 1: Rename/move** `SpikeBehind` → `BehindCapture`; change the flag file name, default interval 100, add `lastOkMs`, `fresh()`, `setFast()`, stale logging (once per outage, reset on the next OK).
- [ ] **Step 2: Update `CutoutFx`**: `BehindCapture.poll(view)` in `watch()`; in `prepare()` bind `iBehind` to `shader()` or `dummy()`, `iBehindOn = fresh() ? 1 : 0`, `iBehindSize`. Delete `SpikeBehind.java`.
- [ ] **Step 3: Build** `./gradlew --offline -q assembleDebug` — expected exit 0.
- [ ] **Step 4: Phone check (announce to user: SystemUI restarts once)**: install + kill SystemUI; `adb shell 'su -c "rm -f /data/local/tmp/shaderfx/spike_behind.txt; echo on > /data/local/tmp/shaderfx/hud_lens.txt"'`; after 10 s `adb logcat -d -s ShaderFx | rg 'behind:'` shows `interval=100`, `fail=0`. Then `rm hud_lens.txt` → within 1 s a `"behind: OFF"` line and the band draws without the lens.
- [ ] **Step 5: Commit** `git add app/src/main/java/dev/marx/shaderfx/BehindCapture.java app/src/main/java/dev/marx/shaderfx/CutoutFx.java && git rm -q app/src/main/java/dev/marx/shaderfx/SpikeBehind.java && git commit -m "hud: BehindCapture (lens source, 10 Hz, fast mode, stale fallback) replaces the spike"`

### Task 5: `shaderfx` tool learns the `cutout` surface

**Files:**
- Modify: `~/bin/shaderfx:14` (`SURFACES` += ` cutout`), `:44-56` (`cmd_push`: also push `shaders/live/cutout_*.png` — font, shapes), `cmd_test` (add `cutout) record cutout 4 'echo 50 > /data/local/tmp/shaderfx/hud_debug.txt; sleep 3; rm …' …` is NOT possible before Task 9; add instead: `cutout) ensure; sh_ "rm -f $LIVE/hud_lens.txt"; screenshot top 330 px to /tmp/claude…/cutout_test.png` — exact: `ad exec-out screencap -p > "$REPO/.test/cutout.png" && python3 -c 'crop 0,0,1280,330'`), header comment line 6.
- Note: the tool lives in `~/bin`, not the repo; after editing, copy it to `tools/shaderfx.sh` in the repo for history (`cp ~/bin/shaderfx tools/shaderfx.sh`).

- [ ] **Step 1: Edit the tool** as above.
- [ ] **Step 2: Verify** `shaderfx push cutout` prints the push and `(+ cutout_font.png)`, `(+ cutout_shapes.png)`; `shaderfx status` lists `cutout live = repo`; `shaderfx test cutout` writes the crop.
- [ ] **Step 3: Commit** `cp ~/bin/shaderfx tools/shaderfx.sh && git add tools/shaderfx.sh && git commit -m "tool: cutout surface (push with cutout_*.png, status, test = top-band crop with lens off)"`

### Task 6: NekoBrain — lanes, mischief, charging nap, run-to-tap

**Files:**
- Modify: `app/src/main/java/dev/marx/shaderfx/NekoBrain.java` (enum `Act` += `BAT, TAP, NAP, HISS, RUN`; enum `Lane { BACK, FRONT }`)

**Interfaces:**
- Produces: `void objects(float[] xs, float[] ws, float[] tipped)` (4 objects left→right: x, width, 1 = knocked over; called every frame from `HudState`), `void onCharging(boolean on)`, `void onNetSpike()`, `void onHour()`, `void onTap(float x)` (screen x; she RUNs there; on arrival, if an object within 16 px is tipped → `fixed` callback), `void setListener(Listener l)` with `interface Listener { void bat(int obj); void tap(int obj); void fixed(int obj); void batPip(); }`, `Lane lane()`, `boolean napping()`, `float napX()`.
- Cadence constants: `MISCHIEF_MIN_S = 20, MISCHIEF_MAX_S = 60`; BAT chooses a random object (pip for the clock object → `batPip()`), TAP is free (any pass-by, 30 % chance per object passed).
- Consumes: `HudState` geometry (Task 7).

- [ ] **Step 1: Implement** the new acts in `step(float dt)`: RUN uses `RUN_V`; BAT = 350 ms swipe facing the object then `listener.bat(i)`; TAP = 300 ms; NAP = move to the battery's x, climb onto it (`feetY = floorY - 6`), sleep sprite until `onCharging(false)` → STARTLE then idle; HISS = `STARTLE` facing the net object + one step back. Lane: toggles when she passes an object gap (`x` crosses `xs[i] - 8` while moving).
- [ ] **Step 2: Build** — exit 0.
- [ ] **Step 3: Phone check (announce)**: debug file `/data/local/tmp/shaderfx/neko_debug.txt` with one word per line consumed by `CutoutFx` (Task 9 wires it; for now log-only): skip — verify in Task 9's phone batch instead; here only build.
- [ ] **Step 4: Commit** `git add app/src/main/java/dev/marx/shaderfx/NekoBrain.java && git commit -m "neko: lanes, BAT/TAP/NAP/HISS/RUN, charging nap, run to tap, repair on arrival"`

### Task 7: `HudState` — layout, tip/fall, hero, uniforms (pure Java)

**Files:**
- Create: `app/src/main/java/dev/marx/shaderfx/hud/HudState.java`
- Test: `app/src/test/java/dev/marx/shaderfx/hud/HudStateTest.java`

**Interfaces:**
- Produces: `final class HudState` (no android imports; time passed in):
  `void geometry(float ringRightX, float railY, float rightEdge)` (rightEdge = 1250);
  `void readouts(float tempC, double downBps, double upBps, int batteryPct, boolean charging, boolean hot, long nowMs)`;
  `void time(int h, int m, long nowMs)` (→ `TixClock`, calls `hourly` when the hour changes);
  `void tip(int obj, long nowMs)` (angle eases 0→70° in 400 ms, stays `FALL_S = 4` s glitching, then re-projects 600 ms), `void fix(int obj, long nowMs)`, `void hero(long nowMs)` (battery 2x for 3 s), `void batPip(long nowMs)` (random lit pip of a random group → `TixClock.bat`), `void recollectHour(long nowMs)`;
  getters for the shader: `float[] objX()` (4), `float[] objW()` (4), `float[] objTip()` (4: angle deg), `float[] objGlitch()` (4: 0..1), `float heroScale()`, `int[] tempCodes()`, `int[] downCodes()`, `int[] upCodes()`, `int[] battCodes()`, `float[] tixLit()`, `float[] tixOffset()`;
  widths: glyph advance from atlas metrics passed in `setAdvances(int[] adv)`; layout = left to right from `ringRightX + 24` with `GAP = 28`: temp (sym + text), down (sym + text), up (sym flipped + text), battery (`BATT_W = 95`), clock (`TIX_W = 190`); if the total exceeds `rightEdge - start`, shrink `GAP` down to 12 before clipping.
- Consumes: `TixClock`, `Readouts` (Tasks 1-2).

- [ ] **Step 1: Write the failing tests**: `layout_order_and_noOverlap` (with adv 16 px per glyph: objects in order temp, down, up, battery, clock; each `objX[i] + objW[i] + GAP <= objX[i+1]`; clock right edge `<= 1250`); `layout_wideValues_shrinkGap` (down = 999 MB/s, battery 100 → still `<= 1250`, gap ≥ 12); `tip_timeline` (`tip(1, 0)`: `objTip[1]` at 200 ms in (20,50), at 400 ms `== 70`, at 4400 ms still 70 with glitch > 0, at 5200 ms `== 0`); `hero_scale` (1 → 2 within 150 ms → back to 1 after 3000 ms); `hourChange_recollects` (bat a pip at 10:59, `time(11,0)` restores it).
- [ ] **Step 2: Run tests** — FAIL.
- [ ] **Step 3: Implement `HudState`**.
- [ ] **Step 4: Run tests** — PASS.
- [ ] **Step 5: Commit** `git add app/src/main/java/dev/marx/shaderfx/hud/HudState.java app/src/test/java/dev/marx/shaderfx/hud/HudStateTest.java && git commit -m "hud: HudState (layout, tip/fall, hero, Tix glue, uniform packs)"`

### Task 8: `cutout.agsl` — rail, lens slab, glyph readouts, battery, Tix, tip/fall, lanes

**Files:**
- Modify: `shaders/live/cutout.agsl` (remove `pill()`, `pillW()`, `pillX0()` and the `iGlyphs` temp-pill path; keep ring/dict/text/neko)
- Keep (as `shaders/keep/cutout-20261110-prehud.agsl`): the current shader via `shaderfx keep cutout prehud`.

**Interfaces:**
- Consumes uniforms (set by Task 9): `iBehind`, `iBehindOn`, `iBehindSize`; `iRail` (x0, x1, y, alpha); `iObj[4]` float4 (x, w, tipDeg, glitch) as `iObjX[4] iObjW[4] iObjTip[4] iObjGlitch[4]`; `iTempCodes[3] iTempN`, `iDownCodes[4] iDownN`, `iUpCodes[4] iUpN`, `iBattCodes[3] iBattN`; `iBatt` (pct 0..1, charging, hot, heroScale); `iTixLit[27] iTixOff[27]`; `iShapes` + `iShapesMeta` (cell, cells, battStart, range) read from the atlas metrics row like `fmeta`; `iCatLane` (0 back, 1 front).
- Produces: functions `vec4 lensLayer(vec2 p)` (palette-complement slab, alpha 0.85, fallback fill when `iBehindOn < 0.5`), `float sdfCell(int cell, vec2 uv)` (decodes R → signed px at cell scale), `vec4 glyphString(vec2 p, float x0, float baseY, int sym, bool flipSym, float[] codes, int n, float h)` (SDF glyphs at height `h = 34`, extrusion = 3 copies offset (1,1)…(3,3) px at 0.35 brightness under the face, lean 8°, beam = `holoLine` from the rail to the glyph bottom), `vec4 batteryLayer(vec2 p, float x0, float w)` (rule: filled part solid with emblem + `iBattCodes` cut out, drained part lines; red < 0.2; eroded 2 px at scale 1, hero via `iBatt.w`), `vec4 tixLayer(vec2 p, float x0)` (3-high columns, pip radius 5 px, pitch 14 px, hours teal, minutes red, unlit ghost 0.25, offset rolls along the rail), `vec2 tipTransform(vec2 p, int i)` (rotate about the object's base on the rail by `iObjTip[i]`, glitch = scanline tear by `iObjGlitch[i]`), lanes: `cat()` drawn before objects when `iCatLane < 0.5` (tinted 0.6 by the slab) else after.
- Order in `main`: lens slab → rail + beams → cat (back) → objects (tipTransform each) → cat (front) → ring/dict/text layers as today.

- [ ] **Step 1: `shaderfx keep cutout prehud`** (after Task 5) — expected `kept …/cutout-prehud.agsl`.
- [ ] **Step 2: Implement** the functions above; compile check = push and read `status/cutout.txt` first word (`OK`, not `ERROR`).
- [ ] **Step 3: Visual checks (lens off: `rm hud_lens.txt`; `shaderfx test cutout` after each)** with Task 9's `hud_debug.txt` overrides: `time 23:45`, `batt 64`, `batt 100`, `batt 12` (red), `temp 32`, `net 5200000 100000`, `tip 3`, `hero`. Expected per crop: objects in order, nothing past x 1250, digits legible at 34 px, battery digits cut out at 64 %, lines at 12 %.
- [ ] **Step 4: Commit** `git add shaders/live/cutout.agsl shaders/keep/cutout-prehud.agsl && git commit -m "cutout.agsl: HUD v1 — lens slab, rail, glyph readouts, battery SDF, Tix, tip/fall, neko lanes"`

### Task 9: `CutoutFx` glue — state, uniforms, taps, charging, debug file

**Files:**
- Modify: `app/src/main/java/dev/marx/shaderfx/CutoutFx.java` (fields `HudState hud`, `Sprite shapes = new Sprite("cutout_shapes.png")`; `prepare()` fills all Task 8 uniforms; `busy()` += `hud.animating(now) || cat.busy()`; neko listener → `hud.tip/batPip/fix`; `BehindCapture.setFast(media playing)`)
- Modify: `app/src/main/java/dev/marx/shaderfx/StatusBarFx.java` (add `static boolean isCharging()` from the charger event already received — `ACTION_BATTERY_CHANGED` plugged state; `static float tempC()`)
- Modify: `app/src/main/kotlin/dev/marx/shaderfx/cutout/hook/CutoutHook.kt:169-215` (`startTapMonitor`: a tap anywhere in the band rect `y < 330` and NOT in the ring box → `CutoutFx.onBandTap(e.rawX)`; ring box keeps the Guake toggle)
- Modify: `app/src/main/kotlin/dev/marx/shaderfx/cutout/hook/NetworkSpeedMonitor.kt` (expose `var bytesPerSecondDown: Double`, `bytesPerSecondUp: Double` — add TX sampling next to RX, same smoothing)
- Create: debug file reader in `CutoutFx`: `/data/local/tmp/shaderfx/hud_debug.txt`, one `key value` per line: `time HH:MM`, `batt N`, `charging 0|1`, `temp C`, `net DOWN UP` (bytes/s), `tip I`, `hero`, `bat`, `tap X`, `clear`; polled in `watch()`; absent = live data.

**Interfaces:**
- Consumes: Tasks 1-8. Media playing = `BeatSource.get(ctx).frame().on` (field `on` of `Frame`).
- Produces: `static void onBandTap(float x)` (→ `cat.onTap(x)`), the debug file protocol above.

- [ ] **Step 1: Wire everything** as listed; remove the old temp-pill uniforms path (`StatusBarFx.pillLeft()` stays for `statusbar.agsl`).
- [ ] **Step 2: Build** — exit 0; `./gradlew --offline -q testDebugUnitTest` — all green.
- [ ] **Step 3: Phone batch (announce: one SystemUI restart, ~10 min of the user's bar)**: install, kill SystemUI, `shaderfx push cutout`; run the Task 8 Step 3 checklist via `hud_debug.txt`; then `clear` and live data: `adb shell dumpsys battery set ac 1` → neko walks to the battery and sleeps, hero plays; `dumpsys battery reset` → she startles; `echo 'tap 900' > hud_debug.txt` → she runs to x 900; `tip 1` then `tap <objX[1]>` → she runs and the object re-projects on arrival; `echo on > hud_lens.txt` → lens on, `behind:` stats `fail=0`, `interval=100`; play music → `interval=33` within 2 s, stop → back to 100.
- [ ] **Step 4: Commit** `git add app/src/main/java/dev/marx/shaderfx/CutoutFx.java app/src/main/java/dev/marx/shaderfx/StatusBarFx.java app/src/main/kotlin/dev/marx/shaderfx/cutout/hook/CutoutHook.kt app/src/main/kotlin/dev/marx/shaderfx/cutout/hook/NetworkSpeedMonitor.kt && git commit -m "hud: CutoutFx glue (uniforms, band taps, charging, media fast lens, debug file)"`

### Task 10: Docs and records

**Files:**
- Modify: `README.md` (surfaces: add `cutout` with its files `cutout.agsl`, `cutout_font.png`, `cutout_shapes.png`, flags `hud_lens.txt`, `hud_debug.txt`; the screenshot caveat), `scope.md` (append "BUILT" entry with what shipped, measured lens stats, open items), `~/homelab/docs-consolidated/60-pixel-blazer.md` (one line: stock clock/battery/traffic off, band draws them; lens hides the band in screenshots when on).
- Memory: update `project_shaderfx.md` (HUD v1 shipped/open) in the memory dir.

- [ ] **Step 1: Write the docs**, **Step 2: Commit** `git add README.md scope.md && git commit -m "docs: HUD v1"`; docs-consolidated change in the homelab tree is not a git repo — just edit.
