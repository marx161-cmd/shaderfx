# shaderfx — scope.md

Append-only. New decisions get a new dated entry; never edit or delete an old one.

## 2026-10-23 — one module for every phone shader surface, with the testing built in

**Why (user, 2026-10-23, from the bus):** "could we maybe set up a unified module that allows for
easier access, has all of the different shaders at one spot and also takes over the testing bc
my memory already isnt the best and this is getting a bit scattered". Until today the phone's
LSPosed shader surfaces were four separate modules with four live directories, four status-file
conventions and four ways of testing:

| surface | old module | old live file |
|---|---|---|
| QS backdrop / post glitch / media card / notification cards | `qs-shader-live` (`dev.marx.qsshader`) | `/data/local/tmp/qs_shader/{backdrop,post,media,notif,common}.agsl` |
| charging ripple + unlock ripple | `ripple-live` (`dev.marx.ripplelive`) | `/data/local/tmp/ripple_shader/{ripple,unlock}.agsl` |
| gestural back arrow | `back-arrow-live` (`dev.marx.backarrow`) | `/data/local/tmp/back_arrow/arrow.agsl` |
| screen-off fade (ColorFade, system_server) | `colorfade-live` (`dev.marx.colorfademod`) | `/data/local/tmp/color_fade_{frag,vert}.glsl` |

**What:** `shaderfx` (`dev.marx.shaderfx`), one LSPosed module scoped to `com.android.systemui`
**and** `android` (system_server), containing the four hook sets **ported 1:1** (same classes,
same hook points, same safety rules: a shader that fails to compile falls back to stock, never
to black, never crashes). The port changes paths and names only; every look stays exactly what
is live today, so "did the merge break anything" can be answered before any look work starts.

**One live directory on the phone: `/data/local/tmp/shaderfx/`** (mode 0777, writable from
Termux, adb shell and SystemUI alike):

| file | surface | language | trigger to see it |
|---|---|---|---|
| `qs_backdrop.agsl` | shade backdrop (over apps only) | AGSL | open the shade over an app |
| `qs_post.agsl` | the big glitch snapshot on the whole shade | AGSL | same |
| `qs_media.agsl` | media card | AGSL | same, with music |
| `qs_notif.agsl` | notification cards | AGSL | same |
| `qs_common.agsl` | shared helpers (`//#include qs_common.agsl`) | AGSL | — |
| `charging.agsl` | charging ripple | AGSL | plug in, or `cmd statusbar charging-ripple` |
| `unlock.agsl` | unlock ripple | AGSL | fingerprint, or `cmd statusbar auth-ripple custom X Y` |
| `back_arrow.agsl` | gestural back arrow | AGSL | swipe from the edge |
| `screen_off.frag` + `screen_off.vert` | screen-off fade | GLSL ES 1.0 | lock the screen (fade mode) |
| `status/<surface>.txt` | written by the module on every (re)load: `OK …` or the compile error | — | `shaderfx status` |
| `status/hooks_systemui.txt`, `status/hooks_android.txt` | proof that the hooks are loaded in that process (pid + time) | — | same |
| `beat/` | the QS song maps + go clock (`index.json`, `maps/`, `go.txt`, `beat_offset_ms.txt`, `status.txt`) — moved from `qs_shader/` | — | — |
| `keep/` | approved restore set, one file per surface | — | `shaderfx restore` |
| `README.md` | the same table, for on-device editing | — | — |

`/data/local/tmp/qs_shader` becomes a symlink to `shaderfx/beat` so the two comrade scripts that
write there (`~/bin/beatmaps-sync-pixel`, `~/bin/shader-go-signal`) keep working; both are
repointed to the new path as well.

**Testing lives in `~/bin/shaderfx` on comrade** (ops repo), one command per question the user
keeps having to re-derive:

- `shaderfx status` — per surface: live file vs repo `shaders/live/`, the module's status line,
  hooks loaded or not, which LSPosed modules are enabled.
- `shaderfx push <surface> [file]` — push a file to the live slot, wait for the module's status
  line, print it (OK / error). Default file = repo `shaders/live/<surface>`.
- `shaderfx check` — run the on-device `CheckActivity`: compiles every `.agsl` with
  `RuntimeShader` and `screen_off.frag/.vert` with the real EGL/GLES driver, result in
  `status/check.txt` and logcat `ShaderFxCheck`.
- `shaderfx test <surface>` — trigger the surface (the commands in the table), screen-record it,
  pull, build a contact sheet in `~/builds/android/android-mods/shaderfx/captures/`. The
  screen-off fade is rendered **offline** on comrade with glslViewer and the real ColorFade
  opacity/gamma curve (never puts the phone to sleep).
- `shaderfx keep <surface> [name]` / `shaderfx restore <surface> [name]` — snapshot / restore.
- `shaderfx off <surface>` / `on <surface>` — rename the live file away / back (stock look).
- `shaderfx log` — the module's logcat tags.

**Repo layout:** `app/` (the module), `shaders/live/` (exactly what is live, same names as the
phone), `shaders/keep/` (approved snapshots with dates), `shaders/attic/` (rejected / older
candidates from the four old modules, kept for reference), `captures/` (test output, ignored by
git), `README.md` (the operator doc; a copy goes to the phone).

**Switch-over plan:** build + install `shaderfx`, create the live dir with the current live
files, enable it in LSPosed with scope **`system`** + `com.android.systemui`, disable the four old
modules, restart SystemUI → the SystemUI surfaces switch immediately. The screen-off hook lives
in system_server, so it switches at the **next reboot**; until then the old `colorfade-live`
hook keeps serving `/data/local/tmp/color_fade_frag.glsl`, and `shaderfx push screen_off`
writes both paths. Old module APKs stay installed (disabled) until the unified one has survived
a reboot, then they are uninstalled.

**Not in this module:** SpectreBoard's keyboard shader (lives in SpectreBoard's own repo, it is
not a hook), ShaderEditor wallpapers, Iconify settings (never touched, standing rule).

**Order after the switch:** the look fixes from the 2026-10-23 review, in this order: back arrow
(RenderEffect on the panel, tear + chroma on the real arrow), charging ripple (big hard events,
no confetti), unlock (no opaque veil, wide bright tear edges). Each is a dated entry here.

## 2026-10-23 — screen-off v3 APPROVED on the real screen; back arrow next (RenderEffect)

User after the switch-over: "perfect thats much better, both in terms of overview and how my
screen off animation is looking". `shaders/live/screen_off.frag` (= `keep/screen_off-content-
gradient-v3-20261023.frag`) is the approved screen-off look. No further screen-off work planned.

**Back arrow, decision:** the paint-shader approach (option 1 in back-arrow-live's scope) cannot
tear the arrow: the stroke is ~12 px and the background block ~120×110 px, so 7 px holes and a
3 px chroma offset of a smooth pattern inside a thin stroke read as a blurry comet (captured
2026-10-23). Switch to the parked option 2: a `RenderEffect` (`createRuntimeShaderEffect`, input
`iContent`) on the whole `BackPanel` view, set from the `onDraw` before-hook, plus
`postInvalidateOnAnimation()` while the shader is live so the flicker gets frames even when the
springs are at rest. The shader slices the REAL rendered panel (arrow + block) into horizontal
bands, shifts/flings/drops bands, and draws magenta/cyan ghosts of the content at ±ca px
(luminance-tinted, because the theme colours have no red to split). Missing/broken file →
`setRenderEffect(null)` = stock arrow. File name and uniforms: `back_arrow.agsl`, `iContent`,
`iResolution`, `iTime`.

## 2026-10-23 — back arrow v2 (RenderEffect), charging v2, unlock v2 pushed; awaiting the user's eyes

All three compile on the real driver (`shaderfx check` PASS 12:53) and are live:

- **back_arrow.agsl v2** + new `BackArrowHook` (RenderEffect on the panel, module rebuilt and
  SystemUI restarted 12:51). Bands 5–9 px re-rolled per tick, half shifted ±6–26 px, 7 % flung
  ±110 px, 14 % dropped; magenta/cyan ghosts at ±4–8 px tinted by brightness; flecks, 8 % blank
  frames, rare white flash.
- **charging.agsl v2**: full-width scan bars (black / accent / white, 28 % of rows, 12–46 px,
  re-rolled every 100 ms) that exist only inside the front, each ending at its own radius
  (ragged front by construction, no ring); 2–3 big dead-pixel blocks; 18 % blank frames.
- **unlock.agsl v2**: no veil. Scar → rip open in ~180 ms to a 380 px gap; edges 7–19 px wide
  with a hard inner side, broken per row; chroma ghosts outside; per-row fragments flung up to
  160 px outward; hard close in the last 20 %.

v1 of each stays in `shaders/keep/` (`back_arrow-paint-tear-20261023.agsl`,
`charging-corruption-front-20261023.agsl`, `unlock-scar-tear-20261023.agsl`); `shaderfx restore
<surface> <name>` brings one back. Not yet seen on screen: the phone was dark when they landed.

## 2026-10-23 — back arrow v2, charging v2, unlock v2 APPROVED ("this genuinely looks great")

All three looks from the previous entry are approved on the real screen. Snapshots:
`keep/back_arrow-rendereffect-tear-approved-20261023.agsl`,
`keep/charging-scanbars-approved-20261023.agsl`, `keep/unlock-rip-noveil-approved-20261023.agsl`
(repo and phone `keep/`). Together with screen-off v3 this closes the 2026-10-23 review.

Still open (housekeeping, not looks): after the next reboot, confirm `status/hooks_android.txt`
appears (screen-off hook now served by shaderfx) and then uninstall the four old module APKs
(`dev.marx.qsshader`, `dev.marx.ripplelive`, `dev.marx.backarrow`, `dev.marx.colorfademod`).

## 2026-10-23 — more spots: volume dialog LIVE (untested on screen), status bar next

User: "can we maybe have a look if we can tackle a few additional ones from that list?" and
"is the status bar fair game too?" Checked in the tree + the phone's dex:

- **C1 screen-on via ColorFade: impossible here.** `DisplayPowerController` in this Android has
  no `mColorFadeOnAnimator` at all; the only screen-on surface is SystemUI's `LightRevealScrim`
  (a View drawing a RadialGradient rect; it cannot see content, so a synthetic black mask with
  a glitchy front). Planned after the status bar.
- **C2 volume dialog: LIVE as `volume.agsl` (`VolumeFx`).** The ROM runs the NEW dialog
  (`volume.dialog.VolumeDialog`, Compose slider), the legacy `VolumeDialogImpl` is not in the
  dex. Hooks `VolumeDialog.onStart/onStop`; RenderEffect on `R.id.volume_dialog`; levels polled
  from `AudioManager` (music/ring/notification/alarm/call/accessibility), any change = a hit with
  direction; per-open seed picks one of 3 scenes; surges on open, on hits, on beats. Test:
  `shaderfx test volume` (volume up/down keys, net level unchanged). Compiles (check PASS);
  not yet seen on screen (phone dark).
- **Status bar: yes, fair game**, `statusbar.phone.PhoneStatusBarView` (own window). Rule
  agreed with the user: EVENT-DRIVEN only, zero frames when idle (it is on screen all day).
  Bursts (~0.6 s) on: a notification posted (`NotificationListener.onNotificationPosted`),
  charger plugged/unplugged (ACTION_POWER_CONNECTED/DISCONNECTED), and beats while music plays
  — beats only if `statusbar.agsl` declares `iBeatPhase` (the shader opts in). Scene: a glitch
  front sweeping the REAL bar from the event's side (notification icons left, battery right).
- **B5 chat island**: the expanded panel is a `ComposeView` in its own window
  (`AxDynamicBarExpandedPanel.overlayView`); a RenderEffect on that view is possible. Later.
- Fixed in passing: `handleLoadPackage` runs twice in SystemUI (second call has a class loader
  without SystemUI classes, every findClass fails) — `ShaderFx` now installs once per process.

## 2026-10-23 — volume dialog APPROVED; "no fine grain" is now a rule

User on the volume dialog: "The broad blocks look great. The tiny aspects look a bit like dust
grain." → the 3×2 px white static flecks were removed from `volume.agsl` and `back_arrow.agsl`,
and the 2 px bar-edge lines in `charging.agsl` became 6 px. User: "perfect". Rule for every
surface from here: big hard blocks and bands, nothing finer than ~6 px. Snapshots
`keep/*-nograin-approved-20261023.agsl`.

## 2026-10-23 — status bar LIVE (`statusbar.agsl`, `StatusBarFx`), awaiting the user's eyes

Hooks: `PhoneStatusBarView` constructors (attach), `NotificationListener.onNotificationPosted`
(event 0), ACTION_POWER_CONNECTED/DISCONNECTED receiver (event 1), BeatSource beat-count
changes (event 2, only while the shader declares `iBeatPhase`; BeatSource stays active for the
bar then, 500 ms file poll + a 100 ms main-thread check while a song plays). Bursts: 0.7 s /
0.9 s / 0.22 s, Choreographer loop only inside a burst, `setRenderEffect(null)` after. Shader:
a front sweeping the real bar from the event's side, bands torn + chroma-split only behind it,
40 px white-hot front, no grain. Test: `shaderfx test statusbar` (simulated charger via
`dumpsys battery set ac 1` / `reset`, crops the bar). Compiles (check PASS), attached at
13:07; not yet seen on screen.

## 2026-10-23 — screen-on reveal LIVE (`reveal.agsl`, `RevealFx`), awaiting the user's eyes

`LightRevealScrim.onDraw` before-hook: while `0 < revealAmount < 1` and the gradient has a
size, draw `reveal.agsl` over the view and skip the stock RadialGradient rect; otherwise stock.
The reveal animator runs on every keyguard transition whose "revealed" state changes
(OFF/DOZING/AOD → LOCKSCREEN/GONE and back; `DEFAULT_REVEAL_DURATION` 500 ms), so with doze
off it still fires on every wake (and on every lock, closing). Effect: the fingerprint circle,
power-button sweep or lift keeps its stock centre/size (`iCenter`, `iSize`), but the rim is a
stack of 8–18 px bands with hard per-band radius offsets (±18 %), 14 % lagging black bars,
10 % punched open early, and a magenta/cyan fringe band at the rim. Mask only: the scrim sits
above all content. No scripted test (the wake needs a real finger/button); `shaderfx log`
shows `reveal: started`. Compiles (check PASS), hook installed 13:09.

## 2026-10-23 — status bar v2: idle worm in the empty space, two frame rates

User: "can we do more with the status bar? a tiny shader shouldn't nuke my battery much, or
am I misjudging that? … can we only change elements present or can we have something tiny do
something in the empty space?" Answer given: the shader's size is irrelevant, the cost of an
animated bar is the composite per frame (the panel cannot drop to its idle refresh while
anything moves) — so the knob is the FRAME RATE, not the pixel count. Decision:
- Two rates in `StatusBarFx`: bursts at full rate (< 1 s, events as before) and an IDLE loop at
  12 fps (`IDLE_FPS`, a Handler, not Choreographer) that only runs while `statusbar.agsl`
  declares `iIdle`. Delete that uniform → zero frames between events again. Measure over an
  afternoon if the user wants numbers (batterystats cpu/wakelock lines, not the power profile).
- Yes to empty space: the RenderEffect covers the whole bar view. The module passes the
  geometry of what IS there — `iRects[24]`/`iRectN` (visible leaf views: clock, icons, chips,
  battery), `iCutout` (camera hole), `iGap` (widest free stretch at mid height, recomputed
  every 500 ms) — so creatures stay in the gaps and never cross text.
- v2 shader: a 7-blob worm (6.5 px discs, hard edges, teal/magenta) patrolling `iGap`; with
  music it jumps to a new spot on every beat and flashes white in the first 12 % of the beat;
  without music it re-targets every 2.6 s. Bursts unchanged.

## 2026-10-23 — status bar v3: the pixel-art CAT replaces the worm ("that worm thing is a bit weird")

User asked for something like Neko / the desktop mascots. `StatusBarFx` now binds
`statusbar_sprite.png` (live dir, nearest-filtered, hot-reloaded) to `uniform shader iSprite`
when the shader declares it, with `iSpriteSize`. The sheet is 5 frames of 16×16 facing right
(walk A, walk B, sit, sleep, jump), generated from ASCII art by `tools/make_cat_sprite.py`
(edit the art, re-run, `shaderfx push statusbar` sends the sheet along). `statusbar.agsl` v3
draws it at 2.5× hard pixels inside `iGap`, clipped by the rects: every 6 s walk / sit / sleep
(two rising z blocks), jump on beats, run with a notification sweep. Idle loop stays 12 fps.
Live 13:31 (sprite 80×16 bound); not yet seen by the user.

## 2026-10-23 — status bar cat APPROVED ("omg thats adorable")

`keep/statusbar-cat-approved-20261023.agsl` + `keep/statusbar_sprite-cat-approved-20261023.png`.

## 2026-10-23 — PROPOSED (not built): status-bar cat becomes classic Neko
User wants the approved pixel cat to be "neko". Assets extracted to
`~/builds/android/extract/aneko/atlas/` (35 frames of 32x32, black/white oneko art; the current cat is
16x16 x5 frames). Open decisions BEFORE building: (a) what neko chases in a status bar (nothing exists
like a cursor: touch point / notification icons / battery / beat-driven targets); (b) keep the shader
stateless (time-function of iNow) vs. state in StatusBarFx Kotlin; (c) tint white to the current teal/magenta
palette or keep oneko black/white; (d) 32 px on a ~24 px bar needs a downscale or letting it overflow.
Live cat untouched; approved copy stays in keep/.

## 2026-10-23 — status bar v4: NEKO built + LIVE (user decisions: downscale, chase left/right at random on notifications, keep white)
Decisions (user, same day): downscale 32 px -> 40 px (S=1.25, nearest); on a notification she runs LEFT or
RIGHT at random; keep the classic black/white oneko art (no tint). Built: `statusbar.agsl` v4 + 35-frame
atlas as `statusbar_sprite.png` (256x160, 8 cols); `StatusBarFx.java` adds `iNekoTime/iNekoDir/iNekoPrev`
(own clock, a running neko is not restarted within 3 s, so beats/chargers never cut a run) and
BURST_NOTIF_MS 700 -> 1700 so the run is drawn at full frame rate. Story: startled (awake) -> runs to the
wall in that direction (420 px/s) -> claws wall -> sit -> scratch -> sit -> look -> sleep (yawn every 34 s);
beats = startled hop. Rest position = the wall she last ran to (centre before the first notification).
Also added a rate-limited log line `statusbar gap X..Y bar WxH rects:` (logcat ShaderFx).
Verified on the real phone: shader compiles (`shaderfx check` PASS), neko asleep with zZ renders crisp,
notification -> startled -> run -> wall claw -> sit seen in a screen recording. NOT yet judged by the user.
Old pixel cat kept: keep/statusbar-cat-approved-20261023.agsl + keep/statusbar_sprite-cat-approved-20261023.png
(restore with `shaderfx restore statusbar`).

## 2026-10-23 — neko v4.1 (two fixes from user feedback + testing)
1. "it seems to sleep all the time": the idle was sleep-forever after the notification story. Now a 23 s loop:
   sleep 12 s, yawn 3.5, sit 2, scratch 2, sit 2, look 1.5, repeat (awake ~half the time).
2. Half of the notifications produced no run (random direction = the wall she was already at). Now the
   module keeps `nekoF0/nekoF1` (start/end as 0..1 fraction of the free gap, uniform `iNekoF`, replaces
   `iNekoPrev`): she runs a random 45-100 % of the room in a random direction (flips if no room), claws the
   wall only if she actually reaches it. Verified in a screen recording: startled -> run left -> sit ->
   scratch -> sit -> sleep -> loop. Pending user's eyes.

## 2026-10-23 — neko APPROVED ("thats perfect thats so adorable")
`keep/statusbar-neko-approved-20261023.agsl` + `keep/statusbar_sprite-neko-approved-20261023.png`. Module changes
(StatusBarFx.java: iNekoTime/iNekoDir/iNekoF, 1.7 s notification burst, gap log line) are in the working tree,
not committed. Next extraction job: Artificial Koi (see ~/builds/android/extract/scope.md).

## 2026-10-24 — any ANeko skin is now a one-command swap (`tools/aneko_atlas.py`)

User: "i have cloned the repo of the neko app already thats wheee status bar neko is frkm" ->
"where else can we smuggle in neko" -> chose "pack any skin -> atlas".

**What the clone gives us** (`~/builds/android/extract/aneko/reborn`, upstream
`pass-with-high-score/ANeko` 2.4.4, LGPL-2.1): `app/src/main/assets/aneko/` = `skin.xml` + 35
frames of 64x64 oneko art - the source of the approved bar cat. Beyond it: the real motion
machine (`stop` sit 5 s -> scratch x4 -> `wait` sit/sleep loop x50/yawn L-R / `awake` 750 ms /
8 move states / 4 wall-claw states, acceleration 160, maxVelocity 100) and a catalog of **438
skins** in the same format (`pass-with-high-score.github.io/Aneko-skin/skin.json`), plus a
second hi-res "CodexPet" format (8x9, 192x208 cells, idle/run/wave/jump/fail/wait/review +
8 look directions) that the app still uses only for downloaded pets.

**Built:** `tools/aneko_atlas.py` (no deps beyond Pillow) and `shaderfx skin` as its operator
front. `shaderfx skin list` / `shaderfx skin "<catalog name>"` / `shaderfx skin <folder|zip>`,
plus `--cell`, `--all-frames`, `--install`. A pack writes `<slug>_atlas.png` (8 cols, what the
shader samples), `_index.txt`, `_skin.json` (state machine, repeats expanded, real durations),
`_map.json`, `_frames.glsl` and a labelled `_preview.png` into
`~/builds/android/extract/aneko/atlas/`.

**The trap that made this more than a repacker:** skins do not agree on frame names. Stock
oneko is `mati`/`kaki`/`rtogi`; Pink Nose Neko is `awake`/`scratch`/`rightclaw` with 31 frames.
Pointing the shader's hardcoded oneko indices at another skin silently draws the wrong pose
(she would sleep where she should sit). So the tool resolves every skin to canonical slots
(`S_SIT1/2`, `S_SCRATCH1/2`, `S_SLEEP1/2`, `S_YAWN1/2/_L/_R`, `S_RUN_R1/2`, `S_RUN_L1/2`,
`S_WALL_R1/2`, `S_WALL_L1/2`, `S_AWAKE`, `S_HOP`), takes sibling fallbacks for one-frame
skins (`SIT2 <- SIT1`, `YAWN_L/R <- YAWN1`), and prints every fallback it had to take.

**Shader side:** `statusbar.agsl` now names those slots and keeps them in a
`// >>> frame ids` / `// <<< frame ids` block; `--install` rewrites just that block from the
new skin's `_frames.glsl`. The block currently holds the approved oneko ids, and a patch run
with the stock skin differs from the approved file only by a trailing comment - so the
identifier rename (`F_MATI1` -> `S_SIT1` &c) changes no value and no look.

**Verified:** stock skin reproduced the live sheet **pixel for pixel** and produced an index
file identical to `neko_atlas_index.txt`; `shaderfx check` PASS 2026-10-24 01:29; the sheet was
re-pushed to the phone and read back as identical to the approved atlas, with `statusbar:
sprite 256x160` in logcat (the hot reload works). Packed for comparison: Neko, Nekocool,
Marmalade, Socks, Peach, Alien, Pink Nose Neko.

**Not yet done:** no non-oneko skin has been installed on the bar (only the stock sheet was
pushed, deliberately, so the approved look could not change); `statusbar.agsl` still hardcodes
the pose timings rather than reading `_skin.json`'s real durations; the CodexPet hi-res format
is parsed by nothing yet.

## 2026-10-24 — ships: TIE fighter in the shade, droid on the media card

User: "can we keep my quicksettings plus media card as they are but add the T fighter and if they
have another star wars ship that too?" then "why did you put both into the QS menu can you put
droid into media?".

**Catalog:** exactly one Star Wars ship exists (`Tie Fighter`, tajas20006). No X-Wing / Falcon /
Star Destroyer / Interceptor under any spelling. `Droid` is the Android robot, not a droid ship.
Packed both with `tools/aneko_atlas.py` (`tie-fighter`, `droid`).

**Rule this follows:** the four approved shade shaders (`qs_backdrop`, `qs_post`, `qs_media`,
`qs_notif`) keep their look. Additions are separate draws: nothing in those files was rewritten
except `qs_media.agsl`, which gained the droid and still renders the same card under it.

- **TIE fighter** — `qs_ships.agsl` + `qs_ships_sprite.png`, drawn by `ShadeShipsFx`, its own
  view on the shade **window root**. Crosses every 12 s (5.2 s flight), alternating direction,
  two-frame bank wobble, 3x = 96 px, at 0.80 of the height. Frames only while the shade is more
  than 75 % open; nothing at all when closed.
- **Droid** — `qs_media.agsl` + `qs_media_sprite.png`, bound by `MediaCardFx` as `iSprite`;
  walks the card's bottom edge right (10 s), left (10 s), then spins on the spot (6 s), 2x =
  64 px. `iSpriteSize == 0` (sheet missing) makes the shader skip it, so the card can never
  break because a PNG is absent.

**Two pitfalls, both hit:**
1. AGSL does not allow a `shader` as a function parameter (`error: parameters of type 'shader'
   not allowed`) — the sampler must be inlined per sheet (`sampleTie`, `sampleDroid`).
2. The notification stack is a **sibling of the panel drawn after it**, so a view added to the
   panel sits UNDER the cards (first attempt: ships invisible behind notifications). The overlay
   belongs on the shade window root, the same view `PostFx` puts its RenderEffect on. Consequence:
   the ships are inside `qs_post`'s snapshot and get the chroma-split like everything else.

**Verified:** `shaderfx check` PASS 2026-10-24 01:39 (`qs_ships`, `qs_media` both OK); screenshots
with the shade open show the TIE crossing at 0.80 height and the droid on the card's bottom edge.

**State:** module + shaders pushed; `qs_post` was switched off for one clean look and switched back
on. Nothing committed - the tree holds this plus the approved neko work and the atlas tool.

## 2026-10-24 — screen-off wasn't switching: the scope entry was `android`, not `system`

User: "check why screen off didnt switch to our new shaderfx build bc it should have i rebooted".
It had rebooted (uptime matched) and the module was still not in system_server.

**Cause.** LSPosed's scope entry for system_server is the special package name **`system`**, not
`android`. `android` is the framework *resource* package; nothing is ever launched for it, so the
entry is inert. The port set `android` (the name `handleLoadPackage` reports at runtime), which
looks right in `scope ls` and injects nowhere. Evidence: LSPosed's boot log shows system_server
(pid 1754, uid 1000) loading only the modules whose scope row says `system`:
`disableaudiofocus`, `xaudiocapture`, `iconify` — never `dev.marx.shaderfx`; and in
`/data/adb/lspd/config/modules_config.db` the old `colorfademod` has `(852,'system',0)` while
shaderfx had `(1190,'android',0)`. `hooks_android.txt` never appearing was the symptom.

**Fix applied 2026-10-24:** `scope add dev.marx.shaderfx system/0`, `scope rm dev.marx.shaderfx
android/0`. The scope now reads `com.android.systemui` + `system`. Takes effect at the next boot:
LSPosed reads system_server's scope only when that process starts, so a reinstall or SystemUI
restart can never load it - this is reboot-only, unlike every SystemUI surface.

**Rule for future modules:** in LSPosed, scope `system` = system_server; `android` = nothing.
`LoadPackageParam.packageName` is "android" inside system_server, but the scope name is `system`.

## 2026-10-28 -- temperature pill + neko without the beat hop + neko scratches the pill when hot (user)

**User asks (replacing the Battery Monitor app, which only showed the temp and kept landing in the
island pill):** battery temperature in the status bar, in its OWN little pill drawn like the clock and
battery pills: cut-out letters (the backdrop shows through), same green; at >= 40 C it turns the
magenta-red of the user's UI. Neko stops hopping to the music ("super repetitive") and just does
normal neko things; when the temperature is hot, neko scratches the temp pill.
**Measured (screenshots 10-28):** clock chip = Iconify gradient #00FFA3 -> #00FFB2 left to right
(renders #00FDA5), 44 px tall (y 11..55), fully round ends; magenta-red = the dock icons' #FC0060
(Iconify accents #FF004C/#FF004D are the same family); font = the Storopia overlay
(/product/fonts/Storopia.ttf); battery temp now 32.4 C (dumpsys battery).
**Plan (Claude):** StatusBarFx reads EXTRA_TEMPERATURE from the battery broadcast it already gets ->
iTemp (C), iHot (>= 40, back below 39), iHotTime (s since it got hot); a second optional image
`iGlyphs` = statusbar_glyphs.png (digits + degree sign rendered from Storopia at the clock's digit
height by tools/make_temp_glyphs.py, metrics written into the shader between markers). The pill sits
at the right end of neko's gap, so she walks to it: while hot she runs there and claws it (the
wall-claw frames), with sit pauses; afterwards she rests next to it. Beat hop removed (the bar's beat
bursts stay). Notifications don't move her while she is scratching.
**Built + LIVE 2026-10-28 03:04 (uncommitted, user to judge):** module rebuilt (`./gradlew assembleDebug`;
`--offline` no longer works, AGP 9.1.0 left the Gradle cache) + installed + SystemUI restarted;
`shaderfx push statusbar` sends statusbar_sprite_glyphs.png along (its `_sprite*` glob). Pill at the
right end of the gap (left of the net speed), Storopia at 32 px + 2 px stroke at 4x = the clock's
weight, 44 px tall, centred on the 67 px bar. Test via `dumpsys battery set temp 415` (reset:
`dumpsys battery reset`): pill turned #FC0060 "42", neko ran to it and clawed it. v4 kept as
keep/statusbar-neko-beathop-20261028.agsl (+ _sprite png). The ShaderEditor island chip ("normal ·
ri... 73%") is not one of the bar's leaf views, so neko can walk over it -- not changed.
- 10-28 03:05 (user: "shrink it to the size of the battery one and shorter than that too"): pill 34 px tall (= battery pill), pad 9, glyphs at 25 px.
- 10-28 03:20 (user: "perfect now its uniform"): the pill is part of content() -- the bursts (beat/notification/charger) tear and ghost it with the rest of the bar; neko stays on top.

## 2026-11-09 — Cutout surface: phdp ring + labels ported in, cutout tap = Guake trigger

User: take over the camera-ring module (`eu.hxreborn.phdp` 2.11.0, GPL-3.0) incl. its text
(percent + filename, currently also showing ShaderEditor's ring-mode progress); **no app icons**;
"different rings later". Plus a tap on the camera hole fires the Guake toggle
(crDroid/GUAKE_TERMUX_SCOPE.md).

- Ported 1:1 (Kotlin, `app/src/main/kotlin/dev/marx/shaderfx/cutout/`): download tracking,
  ring renderers, finish effects, labels, badge, speed. Dropped: app icon, Duo integration,
  settings UI. Hooks rewritten on the legacy API in `CutoutHook.kt`. No androidx (3 helpers in
  `util/Compat.kt`). This makes shaderfx GPL-3.0 if it is ever published.
- Settings: `/data/local/tmp/shaderfx/cutout_prefs.xml` = copy of the user's phdp_settings.xml,
  same keys, polled every 2 s (live-editable).
- Tap: down+up inside the cutout box (+14 dp), no drag, < 350 ms, on PhoneStatusBarView →
  haptic + broadcast `dev.marx.guake.TOGGLE`; drags still pull the shade.
- Order: 1:1 look first; an AGSL ring is a later, separate step.

## 2026-11-09 — Cutout surface live, tap moved to an input monitor; user: "looks great"

- The phone reports no cutout (FLAG_MASK_DISPLAY_CUTOUT); phdp always drew around its stand-in
  circle + the user's calibration offset. The camera (~y 102) sits mostly below the 67 px status
  bar, so the status-bar touch hook missed it. Tap now = SystemUI `InputMonitorCompat`
  (back-gesture style, consumes nothing) inside the calibrated ring box + 14 dp. Verified:
  tap at (640,102) fires `dev.marx.guake.TOGGLE`, tap at (640,400) does not.
- Known: the app under the hole still gets that tap too (monitors cannot un-deliver it).
- Test hook: set `test_progress` in cutout_prefs.xml to 0..99 (shows), 100 (finish + clear), -1 idle.
- phdp unticked in LSPosed by the user; uninstall it once this has run a while.

## 2026-11-09 — Ring survives SystemUI restarts

phdp's tracker only learned progress from new posts, so after a SystemUI restart the ring stayed blank until
the app posted again (ShaderEditor's 36 % ring status never changed -> ring gone all morning). CutoutHook now
hooks NotificationListener.onListenerConnected and feeds getActiveNotifications() to the tracker. Verified:
restart -> "seeded ring from 15 active notifications" -> ring back at 36 %. (The island bar has the same gap
— user declined a fix, "I can wait"; it returns on the app's next post.)

## 2026-11-09 — ONE top-band shader: ring + text + neko together (user: "YES … then neko can climb up the ring")

Why: the point of porting phdp was to have everything in our shader, so neko can interact with the ring
and things can be positioned sensibly. statusbar.agsl is a RenderEffect on PhoneStatusBarView (1280x67)
and cannot paint below the bar, where most of the ring is (y ~23..180).
Decided:
- New surface `cutout.agsl` (live, /data/local/tmp/shaderfx/) in a full-width TOP-BAND overlay window
  (status bar + camera area). Draws the progress ring, percent + filename text, and NEKO.
- Neko moves out of statusbar.agsl (with her state: runs, direction, hot temp pill + scratching).
  statusbar.agsl keeps the bar's own bursts.
- Text via a glyph atlas (extend the temp-pill digit sheet to full ASCII); filename passed as char codes.
- Uniforms: progress, active count, finish/error times, cutout centre/radius (calibrated), status-bar
  icon rects + free gap, time, beat clock, percent, filename.
- Cost rule unchanged: full rate only while something moves, else idle loop / nothing.
- phdp Canvas drawing stays as fallback when cutout.agsl is missing or fails to compile.
Open: ring look (hologram/plasma/orbit offered), filename font (not answered yet — default = same pixel
style as the temp glyphs). Neko climbs the ring (user wish).
- 2026-11-09 built: `CutoutFx.java` (top-band overlay, 330 px, TYPE_SECURE_SYSTEM_OVERLAY, frames only while busy
  + 12 fps idle), `shaders/live/cutout.agsl` (ring + glow + segmented finish + error flash, filename/percent from
  `cutout_font.png` = tools/make_font_atlas.py Storopia ASCII with a metrics row, the pill, neko at 1.6x who runs
  to the ring on a new download, hops on and walks around it with the progress, leaps off on finish).
  statusbar.agsl draws neko/pill only while `iNekoElsewhere` = 0 (cutout.agsl not live). Verified live on the
  phone with the real ShaderEditor ring at 36 %. User offered to draw a climbing sprite (2 frames + cling,
  32x32, wall on her left, climbing up) -> free slots after frame 26.
- 2026-11-09 correction: rotating her around the ring was a misunderstanding ("you rotated the poor kitty").
  User wants: neko strolls freely on TWO LEVELS and uses the ring as a LADDER to the upper row; a very faint
  teal ring always glows (her ladder + the terminal tap's aim point); a tad bigger (2.0x); on the bar row she
  ARMY-CRAWLS with the user's two drawn frames (tools/art/neko_crawl_{a,b}_user_20261109.png -> sheet cells
  35-36 / 37-38, 64x32; old sheet keep/statusbar_sprite-before-crawl-20261109.png). Climbing = frames 23/32/31
  upright on the ring's left side. Floor = ring bottom, +-250 px. Events: notification -> startle + up,
  download -> down to watch, finish -> hop, hot -> up to the pill. Her life is Java (NekoBrain.java; a shader
  has no memory), cutout.agsl draws the rect it picks. Verified on the phone: startle -> climb -> bar.
- 2026-11-09 APPROVED ("that looks awesome"): HOLOGRAM FLOOR — her floor raised to ring bottom +2 px, a thin
  line while a download runs; the FULL notification title scrolls under it as a marquee (64 chars, width from
  the atlas metrics), percent stands on it right of the ring; all in the status bar's palette (clock chip
  #00FFA3 -> #00FFB2, #FC0060 faint for the background ring / fringe); real '·' and '…' in the atlas (codes
  127/128, metrics moved to pixels 100-103). Old bar-row text removed. Copies: keep/cutout-approved-20261109.agsl,
  keep/statusbar_sprite-crawl-approved-20261109.png, keep/cutout_font-approved-20261109.png.
- 2026-11-09 v2 APPROVED ("oh now it fits"): the wide floor was in the way in apps -> ONE PATH: short floor stub left
  of the ring (percent under it) -> ladder (ring's left side) -> top of the ring (her nap spot, feet follow the
  curve) -> BRIDGE lowered 14 px from the ring top, starting where the ring's right side meets it, to the
  temperature pill (title scrolls under it). Up top only crawl / sleep / yawn / claw; scratching the pill is a
  regular pastime (3 s, then back to the ring top). After climbing up she first crawls onto the ring (was:
  slept floating left of it). Copy: keep/cutout-approved-path-20261109.agsl.

## 2026-11-09 — Dictation look on the camera ring (user: on/off, red / grey / green flash)

User: "going red for dictating, maybe a different shape than the normal, the ring glitched or flared out;
grey for working; flashing green for sending back". No countdown.
- SpectreBoard tags its dictation notification with `dev.marx.dictation.state` = rec | busy | done | fail.
  DownloadProgressHook reads that first (before the download package filter), never tracks it as a
  download, and reports removal of that key as null. CutoutFx: iDict (0/1 rec/2 busy), iDictTime, iDictDone;
  "fail" reuses the red error blink. Full frame rate while a dictation runs.
- cutout.agsl dictLayer: REC = hot red ring with flame tongues licking outwards, breathing, glitch frames
  (slices jump sideways, RGB split), pops in from 0.6x. BUSY = red collapses into a grey ring with a slow
  sweeping bright arc. DONE = green flash, dip, flash, plus a shock ring flying out (1 s). Dictation owns the
  ring while it runs (a download underneath is hidden until it ends).
- Installed + live 19:17 (shader compiled with the new uniforms). Not yet seen by the user.
- 2026-11-09 19:47 v2 after the user's first look ("cool 🔥" but "a bit pink", "way thinner with shorter spikes,
  not taking over up there"): own DICT_RED #FF080F instead of PILL_HOT, no pink fringes/centre, ring 0.6x the
  stroke (was 1.3x), flame tongues 8 + 1.5 px (was 26 + 6), smaller glitch jumps. v1 copy in the session
  scratchpad only. Live, awaiting the user's look.

## 2026-11-09 23:00 — ring 30 px below the camera (user: "ring around the camera is too low", "Neko is shifted too low too")

- Cause: `/data/local/tmp/shaderfx/cutout_prefs.xml` (copied from phdp_settings.xml) carried phdp's calibration
  `ring_offsets_by_rotation = 0.0,30.0|…`. The port's path bounds are already the real hole: device cutoutSpec
  `m 689,102 a 49,49 …` = circle centre (640, 102) r 49 (status bar inset 204 = 2 x 102). +30 px put the ring at
  y 132 (measured 131.5, r 61 = 49 x 1.25). Neko's floor row = ringY + ringR + 2, so she dropped 30 px with it.
- Fix: offset set to `0.0,0.0` live (FilePrefs polled); measured ring centre (639.5, 101.5) r 61.4. Scale 1.25 kept.
  Backup: cutout_prefs.xml.bak-20261109 on the phone. Undo = copy it back.
- Note: phdp's own settings (eu.hxreborn.phdp) untouched; our copy is independent.

## 2026-11-09 23:50 — CORRECTION of the 23:00 entry: the real cause was the display-cutout overlay, not the offset

- The 23:00 "fix" (zeroing ring_offsets) was wrong and is reverted (cutout_prefs.xml = backup again, offset 0,30 / scale 1.25).
- Real cause: the phone runs with the AOSP cutout-emulation overlay `com.android.internal.display.cutout.emulation.noCutout`
  ENABLED (status bar 67 px, apps draw under the camera; the whole top band was designed for this). At the 21:56 reboot
  the overlay came up DISABLED (DisplayDeviceInfo still carried the noCutout spec/FLAG_MASK_DISPLAY_CUTOUT, so it was on
  at early boot and got switched off during boot — by what is unknown). Real cutout -> status bar 204 px, apps pushed
  down ~137 px, port got the real cutoutPath instead of its mock circle (640,72 r36) -> the +30/x1.25 calibration (tuned
  to the mock) landed 30 px low, neko rows and the pill gap followed. User's 07:58 screenshot confirms the old state.
- Fix: `cmd overlay enable-exclusive --category com.android.internal.display.cutout.emulation.noCutout` (live, no
  reboot) -> statusBars frame [0,0][1280,67], ring back on the hole, user: "fixed it".
- Check first if the top band ever shifts again: `adb shell cmd overlay list | grep noCutout` must show [x].
- 2026-11-09 23:58 addendum (user: "I restarted Iconify, that's how I fixed it"): the overlay enable and the user's
  Iconify-driven SystemUI restart happened in the same minute; WM showed the 67 px bar 5 s after the enable, but the
  visible bar needs SystemUI to relayout. Recipe = BOTH: enable noCutout, then restart SystemUI (Iconify's button or
  `su -c 'killall com.android.systemui'`). Why the overlay dropped at boot: still unknown.

## 2026-11-10 00:10 — BRAINSTORM: unify the right half of the bar (net · clock · battery · temp) with the ring

User: "take the network measuring thing, the clock and the battery and unify this whole thing so it looks coherent";
zone = "from directly left of the cutout with the cutout ring, then on top and all the way to the right. The left side
is needed for the island pill and the pip storage."
- Options offered: A pill row (temp-pill language x4), B HUD strip grown out of the ring (ring = hub, strip = extended
  hologram floor, segments net | clock | battery | temp, neko on the roof, ring = ladder), C quiet text. Recommended B.
  USER CHOICE PENDING.
- Background: neither surface sees what is behind it (statusbar.agsl iContent = bar's own pixels; cutout.agsl = own
  transparent window). User wants the band to SEE the pixels under it ("funny stuff like negatives") — and not only the
  orrery wallpaper: apps, videos docked under the bar, Termux drop-down, PiP. => route: SystemUI-side SurfaceControl
  layer capture of the top 330 px, downscaled, into a HardwareBuffer -> BitmapShader -> `uniform shader iBehind`,
  excluding our own overlay layer. Wallpaper-side export (ShaderEditor) rejected: home-only.
- NEXT = SPIKE (throwaway flag in CutoutFx): can we capture the strip into a GPU buffer, excluding our overlay, at
  >= 15-30 Hz, and what does a sample cost? Measure over orrery, a docked video, Termux. Then design B with iBehind.
- 2026-11-10 00:20: DECIDED — stock right cluster (clock chip, battery, kB/s) is hidden by the USER via settings, not by
  our hook ("I can answer that with yes" / "All off"); bar verified empty right of the ring except our temp pill (now at
  the far right by the gap rule). The band owns ring -> right edge. Lineage keys unchanged (status_bar_clock=0,
  battery_style=3), so the chips came from elsewhere (Iconify?) — user to say where they were switched off.
- 2026-11-10 00:25 user: "We have a cute little cat. We can make it walk behind holograms, hit at them, make them fall
  over, whatever." => readouts become hologram OBJECTS on the floor line (projected), two lanes (behind / in front),
  neko can bat them (glitch), tip them (fall + re-project), nap on the warm battery. Proposal pending (see reply).
- 2026-11-10 00:35 DECIDED: clock = TIX clock (user: "i like the tix one"). Neko = WILD (frequent mischief, slabs stay
  knocked over), tap on the band = scolding -> everything snaps upright. Berlin clock / polar ring rejected.
  Open: pip shuffle cadence (4 s vs beat-locked), colours, 24 h.
- 2026-11-10 00:45: battery icon = USER-DRAWN vector (SVG, silhouette; body + cavity paths for the fill level; optional
  charging/low/hot variants -> SDF morph). Baked by a new tools/make_sdf_atlas.py (ImageMagick raster -> scipy EDT ->
  one PNG + metrics row, bound as `uniform shader iShapes`). Only the battery needs it; pips/slabs/dots stay analytic,
  neko stays pixel art. User drops files in ~/drop/battery*.svg.
- 2026-11-10 01:00 DECIDED (user): battery icon = user's cyberpunk battery (drop/cyberpunk-battery-icon…png, alpha mask
  is the source; SVG is a 268-path trace, ignored). Rule: FILLED part = solid slab with the hammer-and-sickle AND the
  percentage digits (Storopia) CUT OUT; the fill DRAINS with charge; in the DRAINED part everything flips to LINES
  (body outline, emblem outline, digit strokes). Small size renders the body eroded 2 px (drops hairlines); hero size 2x
  on events. Preview battery_v2_preview.png sent 01:00.
- 2026-11-10 01:00 DECIDED (user): Tix pips SHUFFLE ONLY BY THE CAT — no timer. Minute changes only light/unlight a pip
  in place; positions change only when neko bats them.

## 2026-11-10 00:36 — SPIKE RESULT (background capture for the band lens) — code is THROWAWAY (SpikeBehind.java, iBehind block)
- (Clock note: the 00:45/01:00 labels on the two entries above were estimates; real times ~00:20-00:30.)
- Mechanism that works on this ROM: `IWindowManager.captureDisplay(0, CaptureArgs{crop 1280x330, frameScale 0.25}, sync listener)`
  (same call as SystemUI's ImageCaptureImpl) -> ScreenshotHardwareBuffer -> Bitmap.wrapHardwareBuffer -> BitmapShader ->
  `uniform shader iBehind`. Self-exclusion = SurfaceControl.Transaction.setSkipScreenshot(our overlay, true). All via
  reflection (module compiles against the public SDK). DisplayCaptureArgs/display tokens are NOT reachable from SystemUI
  on Android 16 (moved to DisplayControl); setExcludeLayers exists only for layer captures.
- Numbers: capture avg ~12 ms, max 25-35 ms, 0 failures, buf 320x82. CPU SystemUI: off 31-46 %, 10 Hz 28-41 % (free),
  30 Hz 67-97 % (+0.4 core). SurfaceFlinger unchanged (35-50 %). SystemUI frames @30 Hz: 3.4 % janky, p90 19 ms, p95 24 ms.
- CONSEQUENCE: skip-screenshot hides the band from ALL screenshots/recordings (incl. adb screencap) while the lens runs.
  Open: whether ScreenCapture.capture(...).setIncludeSystemOverlays(false) (new flagged API) could exclude us without
  the skip flag. User's visual verdict pending.
- 2026-11-10 00:42 SPIKE VERDICT: user "perfect" on the PALETTE-COMPLEMENT lens at 10 Hz (not a pure negative: per 12 px
  box pick the FARTHEST of {teal 00FFA3, red FF0062, light teal 66FFE8, near-black}, luminance weighted 2x, backdrop
  texture kept as inverted brightness inside the pick). 1 Hz = snapshot feel (too slow), 30 Hz = +0.4 core, 10 Hz = free
  and approved. Lens = GO for the design; 30 Hz burst while media plays = still open.

## 2026-11-10 00:50 — SPEC: TOP-BAND HUD v1 (strip + lens + Tix clock + battery + net + wild neko) — FOR USER REVIEW

Decisions carried from the 2026-11-10 brainstorm entries above; nothing here is new unless marked PROPOSED.

### Zone and layering
- The band = the existing CutoutFx overlay (1280x330, y 0..330). Left of the ring stays EMPTY (island pill, PiP).
- From the ring to the right edge: ONE hologram instrument. Stock clock/battery/traffic are OFF (user, settings).
- Depth order (back -> front): lens slab -> rail + projector beams -> back-lane neko -> hologram objects -> front-lane neko.

### The rail and the strip
- Rail = the hologram floor line, extended from the ring's right edge to x = 1250, at y = floorY (ringY + ringR + 2,
  today ~165). Everything on the right stands on it. Projector dots on the rail under each object.
- Lens slab (PROPOSED geometry): the strip's body from y 0 to the rail, x from ring edge + 24 to 1250, drawn with the
  LENS (below). The bar row (y 0..67) and the hologram row (67..rail) share one slab.

### Lens (approved at the spike)
- `iBehind` = capture of the band rect at 1/4 scale (320x82) via IWindowManager.captureDisplay + skip-screenshot on our
  overlay (SpikeBehind -> hardened `BehindCapture`): background HandlerThread, 10 Hz default. 30 Hz while a media
  session is playing (BeatSource session active) = OPEN, user decides after seeing video at 10 Hz.
- Palette-complement: per 12 px box, farthest of {00FFA3, FF0062, 66FFE8, near-black} with luminance weighted 2x;
  backdrop texture kept as inverted brightness (0.55 + 0.45*(1-y)). Slab alpha PROPOSED 0.85 so the real backdrop
  bleeds through faintly.
- Failure = no capture for > 2 s -> slab falls back to the plain dark fill (today's pill fill). Logged once.
- KNOWN: band invisible in screenshots/recordings while the lens runs. Mitigation to try during the build:
  ScreenCapture.capture(...).setIncludeSystemOverlays(false) instead of skip-screenshot; if it excludes us, prefer it.

### Objects on the rail, left -> right (PROPOSED order; widths at bar scale)
1. TIX CLOCK (~190 px): groups [3][9][6][9] as 3-high pip columns (3x1, 3x3, 3x2, 3x3), 24 h. Lit pips = digit.
   Hours teal, minutes red, unlit = ghost. Minute tick = light/unlight one pip IN PLACE. Positions change ONLY when
   neko bats a pip (no timer). A batted pip rolls along the rail (eased, 1 s), the group reads one less until the next
   bat of that group "re-collects" (PROPOSED: re-collect also on the hour, so a group never stays wrong > 60 min).
2. NET SPEED (~70 px): two thin pip columns (down, up), height = log10(kB/s) mapped to 0..8 pips, from
   NetworkSpeedMonitor (1 s samples already in the port). Red flare on a spike (> 10x the 10 s average).
3. BATTERY (~95 px wide at 34 px tall): the user's SDF icon (body / cavity / emblem fields from the PNG alpha),
   rule = filled part solid with emblem + Storopia percentage CUT OUT, drains with charge, drained part = LINES;
   < 20 % red; eroded 2 px at bar scale; HERO 2x (68 px) for 3 s on: charger plug/unplug, tap on it, neko nap.
4. TEMP PILL: unchanged look, moves onto the rail as the 4th object (hot/scratch behaviour kept).
Gaps PROPOSED 28 px; total ~ 190+70+95+70+3*28 = 509 px of the ~525 available -> fits, no overflow handling in v1.

### Neko (WILD)
- Two lanes on the floor row: BACK (behind objects, tinted through them) and FRONT. Lane swap at object gaps.
  Upper row + ring ladder unchanged. Her sprite stays pixel art, never rotated.
- Acts added to NekoBrain: BAT (swipe at an object: pip -> rolls; slab/battery -> tips 70 deg about its base, lies
  glitching 4 s, re-projects), TAP (passing paw: 300 ms scanline jitter + chroma split), NAP (on the battery when
  charging or hot; battery sags 3 px), HISS (net spike: arch + 1 step back). Existing CLAW stays for the temp pill.
- Cadence WILD: a mischief act every 20-60 s at random, plus event-tied ones (hour -> bat the clock, charge complete
  -> bat the battery, net spike -> hiss). A tap on the band = SCOLD: everything snaps upright, pips re-collect,
  she sulks (sits, no mischief) for 60 s. Nothing reads wrong for > 60 s except by the user's own tap timing.

### Data sources (all already in the process)
- Time: System clock, minute receiver. Battery: BatteryManager (level, charging, temp) — StatusBarFx has it.
- Net: NetworkSpeedMonitor. Media playing: BeatSource session/go. Downloads: CutoutHook (ring unchanged).

### Cost rule
- Frames: full rate only while an object or neko moves or a hero is up; otherwise the lens tick (10 Hz) drives
  redraws; nothing else. Lens off (flag or failure) -> back to today's idle 12 fps / none.

### Code shape
- Java: `BehindCapture` (from SpikeBehind, + fallback, + rate switch), `HudState` (clock pips, net, battery, temp,
  object rects + tip/fall state), NekoBrain extensions (lanes, BAT/TAP/NAP/HISS, scold), CutoutFx glue (uniforms).
- Shader: cutout.agsl gains sections: lens, rail, tix, net, battery (SDF), objects' tip/fall transform.
  Uniforms PROPOSED: iBehind/iBehindOn/iBehindSize, iRail (x0, x1, y, alpha), iTix[27] pip states, iNet (down, up,
  flare), iBatt (pct, charging, hot, hero), iObj[4] (x, w, tip angle, glitch), iShapes + iShapesMeta (SDF atlas).
- Tool: `tools/make_sdf_atlas.py` (PNG/SVG masks -> EDT -> atlas PNG + metrics row). shaderfx tool: add `cutout`
  surface (push/keep/restore) — today it does not know it.
- Settings: stock cluster off by user (done). Nothing of Iconify's touched.

### Testing
- `shaderfx push cutout` + screenshots WITH the lens flag off (screenshots can't see the band with it on); lens on =
  user's eyes + `spike: behind` style stats log (avg/max ms, fails) kept as `behind:` log lines.
- Battery: `dumpsys battery set level N / set ac 1 / reset`. Net: a download. Clock: `date` is not settable -> test
  Tix with a debug uniform override file `hud_debug.txt` (PROPOSED). Neko acts: debug trigger file as today.

### Out of scope v1
- Island pill / PiP side, QS header, lockscreen variants, anything left of the ring, 30 Hz burst (open), screenshots
  showing the band while the lens runs (unless includeSystemOverlays works).

- 2026-11-10 00:52 user: probe lens stays ON on the phone during the build ("doesnt matter keep it in").

## 2026-11-10 00:58 — SPEC v1 corrections from the user's review
- ORDER on the rail, ring -> right edge: TEMP PILL (closest to the middle) · NET SPEED · BATTERY · TIX CLOCK (far right).
  (Replaces the PROPOSED order above.)
- NET SPEED = NUMBERS in MB/s, not pips ("so I don't go crazy guessing"): Storopia cut-out digits in the pill language,
  PROPOSED format one row `↓0.42 ↑0.03` MB/s (down first, 2 significant digits, unit once; < 0.01 shows `0.00`).
- CHARGING makes neko SLEEP ON THE BATTERY (the nap trigger = charger connected; hot stays = scratching the temp pill).
- TAP on the band = NEKO RUNS TO WHERE YOU TAPPED (replaces the scold). PROPOSED: if the tap lands on a knocked-over
  object she sets it upright on arrival (that is how you repair things); tapping empty rail = she just comes over.
  Self-repair of pips on the hour stays.

## 2026-11-10 01:05 — SPEC v1 change: NO PILLS, projected symbol+number readouts
- User: "drop the pills ... label stuff arbitrarily ... project well readable, slightly 3D-looking numbers and symbols
  like ☭32 ⛧5.2 ⛧0.1 (battery, then download and upload; upload = flipped pentagram)".
- Readouts = hologram GLYPH STRINGS standing on the rail, no backgrounds: `☭32` battery %, `⛧5.2` download MB/s,
  flipped-⛧ `0.1` upload MB/s. Flipped pentagram = the ⛧ glyph mirrored vertically in the shader (no drawing needed).
- Look: SDF glyphs (Storopia digits + a symbol font for ☭ ⛧), slight 3D = extrusion (depth copies, darker) + a lean,
  hologram beam from the rail, lens-complement colours. Readable first.
- Open (asked 01:05): temp readout symbol or drop it; fate of the drawn battery icon (hero/nap spot vs dropped);
  Tix clock unchanged = assumed yes.
- 2026-11-10 01:07 CORRECTION (user: "Temp. Not battery lol"): `☭32` is the TEMPERATURE readout (degrees C). So:
  ring -> `☭32` temp · `⛧5.2` download MB/s · flipped-⛧ `0.1` upload MB/s · BATTERY = the user's drawn icon (cut-out %,
  drain/line rule, neko sleeps on it while charging) · TIX CLOCK far right. No pills anywhere. Spec v1 = FINAL.

## 2026-11-10 09:20-09:40 — HUD v1 FIRST PHONE PASS (installed; the 01:51 build had never been installed)
- Context: the user's "status bar back working" = the 01:51 `hud-v1` build was built but not installed (I had asked for
  the go and the session ended). Installed 09:21 (module 073ab4a line of commits), one SystemUI restart per install.
- BUG 1 (compile): AGSL = strict ES2 -> `index expression must be constant`. Array indices must be literals or the
  counter of an ES2 for-loop, never a function parameter or a running counter. Fixed: `codeAt` unrolled, Tix drawn
  as ONE loop over 27 pips (group/column derived from the pip), `tipTransform(p, x, w, tip)` takes values. While the
  shader failed, the OLD cutout program kept drawing (reload-failed-keeps-old-program rule).
- BUG 2 (battery size): the 64-cell was mapped to a 34 px SQUARE, so the horizontal icon came out 34 px wide. Now
  scaled by its inked box (cell x 3..60, y 18..45 = 58x28): BATT_W 95 -> 46 px tall; % digits sized to the cavity.
- BUG 3 (string width): atlas glyphs were CENTRED in their cells, so every glyph drew 10-14 px right of the advance
  layout -> the upload readout's last digit hid under the battery. make_sdf_atlas.py now left-aligns the ink at a
  6 % bearing ON A BASELINE (0.875 of the cell; '0' = 0.70 cell tall); metrics row G = ink centre (flipV pivot).
  Shader GLYPH_BASE 0.875: glyphs stand on the rail instead of floating. Battery cells unchanged (verified identical).
- USER VERDICT 09:27 on the first live look: "clock has the right size, the rest is definitely too small and
  everything is too low." Changes: rail/floor = ringY + r/2 (~126 px, was ring bottom + 2 = 153); GLYPH_H 60 with a
  FIT RULE (the three readouts shrink together, never below 30 px, only when the clock would pass the right edge);
  room freed for that: EDGE_PAD 24 -> 12, TIX_W 190 -> 156 (its real pip width), RIGHT_EDGE 1250 -> 1268.
  Result: digit ink ~30 px, all three readouts fully visible, battery 95x46 standing on the rail. The rail's width is
  the hard limit: bigger digits only by shrinking battery/clock.
- Checked on the phone (lens off, hud_debug.txt): 23:45 on the Tix clock, temp 32, 5.2 / 0.1 MB/s, battery 64
  (digits cut out), 100 (solid), 12 (red, lines only), `tip 1` (download readout lies at 70 deg glitching), `hero`.
  Live: ☭36 (battery temp), 76 %, clock 09:37 correct; `dumpsys battery set ac 1` -> neko walked to the battery and
  lay on it (back lane); lens ON: 10 Hz, avg 15 ms, max 27 ms, fail 0, buf 320x82. Lens left ON (user 00:52).
- OPEN / unjudged: hero grows to the RIGHT over the clock for its 3 s (grow about the centre or up only?); after
  `dumpsys battery reset` she was asleep by the ring 2 s later (startle not seen, one frame only); 30 Hz music lens
  not tested; the debug digits in the 12 % state are small (cavity-bound); README/docs entry below.
- 2026-11-10 09:45 correction: the phone IS on a real charger (dumpsys after `reset`: AC powered true, 76 -> 78 %), so
  the "startle after unplug" was never testable this morning; the asleep-by-the-ring frame is her charging nap. Not a bug.
- 2026-11-10 09:50 user (live): "still sitting at the lower edge of the cutout instead of the upper one" + "the green
  debug bar is back". (1) RAIL = island-pill bottom: floorY = barH - 4 = 63 px (NekoBrain), so readouts/battery/clock
  live in the 67 px status bar row again ("aligns with the island pill, we aren't using that space anymore"). Neko's
  ring ladder is now 10 px tall (ring top 53) — harmless, revisit if it looks odd. (2) GREEN BAR = the lens over a
  BLACK app background: the "most opposite" palette colour of black is bright green at full strength -> solid bar.
  Fix in cutout.agsl: `lensPresence()` fades the slab to 0 over near-black (luma + 0.5*saturation < 0.04..0.22);
  the lens only shows where there is content under it. User: "yes its gone".
- 2026-11-10 12:12-12:21 SYSTEMUI CRASH LOOP (3 crashes, dropbox system_app_crash): `ArrayIndexOutOfBoundsException
  length=5 index=-1` at HudState.tip <- CutoutFx$2.bat <- NekoBrain.step, on SystemUI's main thread (onDraw). ROOT
  CAUSE: goBat(obj) set `target = obj` and WALKED there; on the way laneSwaps() rolled a passing TAP (30 % per object
  edge) which took over `target`, and the TAP's finish reset it to -1 before the walk resumed; on arrival the BAT
  fired `listener.bat(-1)`. Latent since 69a04cb (neko lanes); the 09:50 rail move put four object edges on the
  walk to the clock, so it finally hit. FIX (this commit): the BAT arrival lambda re-sets `target = obj`; BAT guards
  `target >= 0` like TAP; HudState.tip/tap/fix ignore out-of-range objects (never throw inside SystemUI). TEST:
  NekoBrainTest reproduces it with the CutoutFx wiring (NekoBrain.clock / NekoBrain.rnd are injectable statics now,
  production = SystemClock / java.util.Random) and failed with the production exception before the fix; HudStateTest
  covers the guard. Installed 12:27, hooks loaded pid 29574.
- 2026-11-10 12:40 user: "all of them are too big, we are shoving the clock out of the right side, the Pixel has cut
  corners so I can't see the last row of the clock; put everything smaller together, always the smallest size (the
  stuff changes size), reduce the space between them." Built (uncommitted, to be judged): ONE FIXED SIZE — GLYPH_H 30
  (the old fit-rule floor), FIT RULE REMOVED (glyphH constant; gap only shrinks to GAP_MIN 8 if the rail would ever
  overflow), battery 62x30 (BATT_W 62, was 95x46), Tix pips PIP_R 3.5 / PITCH 10 / GROUP_GAP 7 = 111x30 (TIX_W 111,
  was 156x42), GAP 28 -> 14. RIGHT_EDGE 1268 -> 1208: the 157 px corner arc (centre 1123,157) leaves glass only up to
  x 1216 at the objects' top (y 31), which is why the clock's right pips were cut. Live 12:32: objects end ~x 1100,
  the rail line still runs to 1208. HudStateTest: layout_wideValues_sizeFixed_bunchedLeft replaces the shrink-gap test.
- 2026-11-10 12:50 user (on the wallpaper, no screenshot possible with the lens on): "when something bright flashes
  by, or I switch to an app that is blue, the entire background of the band goes full green and a bit pixeled."
  CAUSE: the approved lens picks ONE palette colour per 12 px box (farthest from the content); over a FLAT field every
  box picks the same colour -> one solid slab at alpha 0.85 (green = farthest from blue), and the 12 px boxes show at
  its edges. The 09:50 presence gate only covers near-black. FIX (live, shader only): `lensTexture()` = luma spread
  over a 5x5 box of the 1/4 buffer; slab alpha *= mix(0.18, 1.0, texture). Flat content -> faint tint; the wallpaper's
  mosaic keeps full strength. Undo = drop the one `a *= mix(...)` line in lensLayer. User to judge.
- 2026-11-10 13:30 SYSTEMUI KILLED x3 (12:32-13:29, user: "screen goes black a short time, twice"): NOT a crash —
  `ActivityManager: Uid 10347 sent too many (5750) Binders to uid 1000` then `Killing com.android.systemui: Too many
  Binders sent to SYSTEM`. CAUSE = the LENS CAPTURE: `BehindCapture.capture()` creates a fresh one-shot
  `ScreenCaptureInternal.createSyncCaptureListener()` binder per call and passes it to WMS.captureDisplay; system_server
  keeps a BinderProxy per call until its GC frees it; at 30 Hz (media playing) the live count rose 28/s (measured
  5003 -> 5862 in 31 s) -> limit 6000 -> kill every ~3.5 min of 30 Hz. At 10 Hz GC kept up (the 09:49-12:12 run never
  hit it). ACTION: hud_lens.txt removed (lens OFF, slab = plain dark fill), BehindCapture.ENABLED = false in code
  (user: "if it's the screenshot thing we can just not do that"). Real fix, not built: one reusable listener binder.
  User wants the cheap "luma / bright-and-dark" variant instead — which signal that is = being confirmed.
- 2026-11-10 13:35 user picked the replacement: SystemUI's OWN light/dark bar signal ("the cheap bright-and-dark thing").
  BUILT + INSTALLED 13:41: StatusBarFx hooks `DarkIconDispatcherImpl.applyDarkIntensity(float)` (verified in the ROM's
  SystemUI dex: fields mDarkIntensity/mTintAreas, methods applyDarkIntensity/applyIconTint) -> `iDark` 0..1 (0 = dark
  content under the bar = light icons, 1 = bright content = dark icons; animates with SystemUI's own tint transition;
  on the home screen it comes from the wallpaper's colour hints). cutout.agsl lensLayer without the lens:
  col = mix(teal*0.45, HUD_DARK, iDark), alpha = 0.85 * mix(0.3, 0.8, iDark) -> faint teal glass over dark content,
  dark glass over bright content so the holograms stay readable. Costs nothing per frame; no binders. Tint values are
  the knobs to tune live. hud_lens.txt gone; BehindCapture.ENABLED=false (a stray flag file can no longer start it).
- 2026-11-10 (afternoon) DECISION — HUD v2 "symbols, not numbers". User, after a live screenshot showed the HUD
  less legible than the stock status bar (green-on-green, thin slanted 30 px digits, ☭/⛧ fused with their digits,
  battery 62x30 with emblem + cut-out % unreadable): "ditch the current bat, temp and net, replace each with 1 symbol
  (maybe 2 for net) and colour code where necessary". KEPT as is: neko, the Tix clock ("the one thing that's readable").
  SPEC:
  * TEMP = one solid upright ☭ that FILLS from the bottom in 10 % steps of the current decade, colour = decade
    (user's scheme): 20-29 BLUE, 30-39 GREEN (bar teal-green #00FFA3), 40+ RED (#FF0062). fill = (t mod 10 + 1)/10, so
    30 = a 10 % sliver, 39 = full; at 40 it turns red and drops to a sliver. < 20 = blue sliver, >= 50 = full red.
  * NET = two ⛧: down (upright) fills from the TOP down, up (flipped) fills from the BOTTOM up; fill = log scale
    3.2 KB/s .. 100 MB/s (each 10x = ~22 %); zero = outline only. The pair sits closer together than other objects.
  * BATTERY = the user's battery BODY only (no emblem, no digits), draining left to right; red < 20 %, charging = the
    fill edge breathes (as before).
  * Unfilled part of every symbol = outline + faint inner tint; every symbol gets a dark halo so it reads on the slab.
    Upright (no 8 deg lean), symbol ink ~34 px tall (was ~23 px ink in 30 px cells).
  * TAP a symbol -> its exact number (34°, 2.1, 0.0, 76%) drops out BELOW the bar as a hologram for 3 s, then fades
    back up (user's original idea). The cat still runs to the tap (user: "we keep the cat"); battery tap = hero.
- 2026-11-10 17:37-17:38 SYSTEMUI CRASH LOOP x3 (my fault, install ORDER): `shaderfx push cutout` went out ~1 min
  BEFORE the APK install; the OLD module filled iBattCodes with 3 floats, the NEW shader declares iBattCodes[4] ->
  "mismatch in byte size for uniform" in CutoutFx.codesU on SystemUI's main thread. Stopped by itself when the new
  APK + SystemUI restart landed (hooks 17:38:13, stable after). RULE: when a shader change alters a uniform's SIZE or
  adds a uniform the old code sets wrongly, INSTALL THE APK FIRST, then push the shader (or push both before one
  restart). Real fix, not built: ShaderFile.setArray should catch IllegalArgumentException and log, never throw.
- 2026-11-10 17:38 HUD v2 INSTALLED, UNCOMMITTED, user to judge. Live: ☭ / ⛧ / flipped ⛧ / battery body / Tix.
  Debug check (temp 34, net 2.1 / 0.04 MB/s, batt 15, tap on ☭): "34°" dropped below the bar in green, battery red.
  Seen: the cat stands on the ☭ a lot (it is next to her ring spot, and a tap sends her onto the symbol you tapped).
- 2026-11-10 evening user: "you kept the battery symbol we said we wanted to drop, also that green backdrop is still
  there". (1) BATTERY = ONE ⚡ bolt (new atlas cell 19, DejaVu Sans Bold, ink 49 cell px like ☭, cells 0-18 unchanged),
  fills from the bottom, teal, red < 20 %, charging = the fill line breathes, battery tap = hero 2x tall. The user's
  battery drawing (cells 16-18) is no longer drawn. (2) SLAB REMOVED: lensLayer returns 0 (no teal/dark glass at all);
  the symbols' dark halo does the contrast. Rail line kept.
- 2026-11-10 17:50 follow-up: the DejaVu ⚡ and the line ⛧ were thin strokes, so full and empty looked the same on the
  phone. Cell 19 is now an own CHUNKY BOLT polygon (ink 34x49); new cell 20 = SOLID ⛧ (cell 12 with holes filled):
  the net symbols fill that body and the pentagram lines are cut out of the filled part (faint lines in the empty
  part). Checked on the phone: live battery 40 % = bottom 40 % of the bolt solid; debug 30 MB/s down = star almost
  full from the top, 0.4 MB/s up = lower half, 35 °C = green ☭ 60 %. No slab. SystemUI stable (no crash since 17:38:11).
- 2026-11-10 evening DECISION (user, after "these symbols don't work for being filled at all"): use the ROM's own
  crDroid status-bar icon styles, which the user sees in the phone's theme picker: BATTERY = FaintUI battery style
  (vendor/themes/apks/BatteryStyleFaintUIOverlay.apk: 24x15 body, 4 pill segments, tip), NET = Nothing OS dots
  (vendor/addons/themes/icons/Wi-Fi/NothingDotWiFi: 3-2-1 dot triangle that lights from the tip; download = as drawn
  (points down), upload = flipped), TEMP = Aquarium (icons/Statusbar/AquariumSignal: rounded tank, wavy water rises).
  Drawn ANALYTICALLY in cutout.agsl from the vectors' geometry (rounded boxes, circles, sine water), not the atlas;
  the bolt / solid-star atlas cells from 17:50 are reverted (atlas back to cells 0-18). Colours unchanged: temp water
  by decade (20s blue, 30s green, 40+ red, level = degree within the decade), battery red < 20 %, tap = number drops.
- 2026-11-10 evening user: "Awesome thx" on the crDroid icons (Aquarium / Nothing dots / FaintUI), then "align them
  right side as before we took over" -> HudState.layout right-aligns the group: clock ends at RIGHT_EDGE (1208), order
  unchanged (tank, down, up, battery, clock), never starts left of ring + EDGE_PAD. The rail still runs from the tank.
- 2026-11-10 evening user: "the cat still moves only crouched, could it move normally again or is there not enough
  space?" + "can the battery show it's charging, something subtle". (1) NekoBrain: upright run frames wherever her
  feet are >= 58 px down (ink top row 3 of 32 at 2x stays on screen), crawl only above that (the ring top itself);
  speed follows the pose. (2) Charging (FaintUI-style): a bolt knocked out of the segments (3 capsules after the
  overlay's config_batterymeterBoltPath, with a dark gap) + a soft light sweeping left -> right through the
  segments every ~2.2 s. Replaces the old "next segment breathes".
- 2026-11-10 evening user: "just the sweep pls, no lightning" -> charging = ONLY the light sweep through the segments;
  the knocked-out bolt is removed.

## 2026-11-11 19:05 — Tix bat rule FIXED (implementation had drifted from the 11-10 01:00 decision)
- User 18:56: clock read wrong. Cause: the build made neko's bat ROLL pips off onto the rail (unlit until the hour /
  next bat on that group); a wild cat emptied groups -> 18:59 read "0 4 4 9". That was never the plan.
- DECIDED (user): a bat SCRAMBLES which pips of one group are lit — same count, new positions; nothing leaves the clock,
  so it always reads the true time. TixClock.scramble(g, rnd); bat/recollect/hourly/roll removed; iTixOff stays
  (always 0) so cutout.agsl is unchanged. Verified on the phone 19:03 = 1 9 0 3.

## 2026-11-11 19:20 — ONE NEKO: lives on the rail, climbs down to chase text cursors (DISCUSSED, not built)
- User idea: unite the Termux neko and the status-bar neko into ONE cat that lives up in the band but comes down to
  chase text cursors anywhere.
- DECIDED (user): cursor source = the KEYBOARD only (SpectreBoard). The IME gets the cursor's screen position in any
  text field via InputMethodService.onUpdateCursorAnchorInfo (requestCursorUpdates) and passes it to shaderfx.
  No accessibility service, no separate Termux -> shaderfx channel.
- Catch found: Termux's TerminalView never sends CursorAnchorInfo, so the keyboard cannot see the Termux cursor.
  Proposed step 2: add the standard requestCursorUpdates/updateCursorAnchorInfo to the Termux fork (~20 lines,
  TerminalView.java) so Termux is just another app to the keyboard.
- Proposed shape (awaiting user OK): brain = NekoBrain in shaderfx (SystemUI); when she leaves the band she gets a
  small cat-sized overlay window that follows her (not a full-screen layer); climbs down when a cursor appears, sits
  beside/above it (not on the text), chases moves, sleeps on idle, climbs back up when the keyboard closes.
  Termux's own drawn neko (TerminalPets) retires; Caza + MicroBot stay in Termux. Off the band she is not tappable
  (touches pass through).
- Open: transport SpectreBoard -> SystemUI (broadcast vs file vs socket), climb animation path, what she does on
  fast typing.

## 2026-11-11 19:40 — ONE NEKO step 1 BUILT + live-tested; run-left fix
- User GO 19:15 ("pls go ahead"). Built as proposed in the 19:20 entry:
  - SpectreBoard `spectre/NekoCursor.kt` + LatinIME hooks: forwards the caret (CursorAnchorInfo insertion marker,
    matrix -> screen px) as explicit broadcast `dev.marx.shaderfx.NEKO_CURSOR` (on, x, top, bottom) to SystemUI, ONLY
    while isInputViewShown(); "gone" on onFinishInputView / onFinishInput / onWindowHidden / caret update with the
    keyboard hidden; IME onCreate sends "gone" (a restarted IME never strands her). (InputLogic already requested
    cursor monitoring.)
  - shaderfx NekoBrain: Level.CURSOR + Act.JUMP (parabolic hop, 380-1100 ms by distance). New caret -> jump down, sit
    RIGHT of the caret (left near the screen edge), feet on the line bottom; same line -> runs along; gone > 1.5 s ->
    jumps home onto the rail (front lane). While away, band events (tap, net, hour, hot, charging, download) don't move
    her; a notification startles her in place. Idle poses as on the floor.
  - NekoFollower: 160x112 untouchable overlay (same type 2015 as the band) drawing the sprite with Canvas while she is
    away; the band shader gets iCatRect = 0 then. Window only moves when she does.
- Live test 19:22-19:35 in AOSP Messaging: jump down, sit by "meow", run along while typing, home on BACK — all OK.
  Bugs found + fixed live: a focused field keeps reporting the caret after BACK (she followed it) -> isInputViewShown
  gate; leaving the app mid-slide skipped "gone" -> onFinishInput gone.
- Run-left bug (user 19:15: "runs backwards when running to the left"): frames 15/16 are ALREADY left-facing and the
  shader mirrors on flip = double flip. Now always RUN_R1 (right-facing, verified on the sheet) + mirror.
- Not yet: Termux caret (step 2), climb/fall animation polish (step 3). Known: crDroid logs a requestLayout stack
  trace per follower move (debug log spam during jumps only).

## 2026-11-11 19:55 — LEDGES: she hops down the screen's own edges (DECIDED, user "yes pls")
- User: descent a tad slower + use steps the screen offers (top side of text etc).
- What the overlay knows today: bar geometry, dark intensity, the caret (SpectreBoard). Nothing about content.
- DECIDED: an AccessibilityService INSIDE the shaderfx app (no new app), enabled over adb/root. It reads node bounds
  (no text) ONCE per trip, on request from SystemUI (broadcast request -> reply with ledge list), never continuously.
  Ledge = top edge of a visible element (text line, button, image, row), filtered (no full-screen containers, not
  in the band, min width).
- Path: from the rail, hop ledge to ledge toward the caret (a hop ~ a third to half a screen, a short perch on
  each), last hop next to the caret; home = same upward. No ledges -> one slower jump (fallback).
- Slower: hops 0.5-0.9 s + ~0.3 s perch; a full descent ~2-4 s.

## 2026-11-11 20:05 — LEDGES BUILT + live-tested
- LedgeService (AccessibilityService in the shaderfx app, res/xml/ledge_service.xml): on broadcast
  dev.marx.shaderfx.LEDGES_REQUEST walks TYPE_APPLICATION windows (<=1500 nodes), replies dev.marx.shaderfx.LEDGES
  (x0,x1,y triples; visible, w>=70, top>=180, no full-screen containers, near-duplicates merged). Enabled via
  `settings put secure enabled_accessibility_services` (APPENDED to texttoolspro + AppManager entries).
- CutoutFx: caret arrives while she is home -> request ledges, set off on reply or after 300 ms; caret gone ->
  ledges re-requested after 1 s for the way home.
- NekoBrain.plan(): greedy stops ~HOP_STEP 520 px apart drifting toward the goal x (min drop 140, reach 380 + 0.3*dy),
  Act.PERCH 320 ms (sit pose) on each; hops 480-1500 ms. A notification on a perch startles, then she continues.
- Live (Vodafone thread, recorded): down = band -> date line -> bubble text lines -> caret, ~3 s. Home = ledge hops
  up after the 1.5 s wait, ~5-6 s total; arrived on the ring. Known: after BACK the layout shifts and she sits at the
  old caret spot (now inside a bubble) for the 1.5 s wait.

## 2026-11-11 20:15 — LEDGES APPROVED
- User: "Thats perfect lol ... she just casually hopping down from the status bar is adorable af". Speeds stay as built.

## 2026-11-11 20:25 — ONE NEKO step 2 DONE (Termux)
- termux-app: TerminalView sends CursorAnchorInfo; Termux cursor pet retired by config (cursor= commented in
  ~/.termux/pets/pets.properties). Live OK: prompt, typing, Enter, home on BACK. Caza + MicroBot stay in Termux.

## 2026-11-14 — temperature symbol: Aquarium tank -> Origami (user: "lets maybe do Origami for temp then i guess")
- Picked from the crDroid icon gallery (artifact XtyXuXHoVnZLQtAAtf4qYm): BatteryStyleOrigami (vendor/themes/apks), 20 x 12
  units. Outline too curvy for hand SDFs -> exact ROM path rasterised into SDF atlas cell 19 (make_sdf_atlas.py
  ORIGAMI_VIEW square view, tools/art/origami_perimeter.svg; cells 0-18 byte-identical). Water = the style's own fill mask
  (rounded box 5..19 x 1.55..10.95 r 4.1), wavy surface kept from the tank; level/colour rule unchanged.
- HudState.TEMP_W = 16.45 * BATT_H / 12.21 (landscape, battery height). Installed APK -> SystemUI restart (no PiP) ->
  push cutout + atlas; status OK; screenshot: cat-ear frame, blue, filled. Old shader: keep/cutout-pre-origami-20261114.agsl.
- Same night, user: "could we make them larger because it looks they only use half the available height": one scale
  HudState.HUD_K = 1.4 for every rail object (SYM_H 47.6, BATT_H 39.2, battery width from BATT_H, Tix 155 x 42 =
  cutout.agsl PIP_R/PIP_PITCH/GROUP_GAP x 1.4). Readout digits (GLYPH_H 30) unchanged. Installed + pushed, OK; objects
  now span ~y 12..60 above the rail at 62; neko still fits left of them.
- Then (user: "the top right dot of the right most clock cell is cut off, move it ever so slightly leftward, like
  everything"): the fixed CutoutFx.RIGHT_EDGE 1208 was sized for object tops at y 31; with HUD_K the clock's top pip row
  starts at y ~18 where the 157 px corner arc ends at x ~1198. Now CutoutFx.rightEdge(topY) = arc x at the CLOCK's top
  row - 6 px margin (= ~1190; rail end follows). Rightmost ink 1204 -> 1188, screenshot OK. APK only (no shader change).
- Then (user: blue "pops out heavily since it's not in my palette, cyan that"; "get rid of the green line underneath";
  "more like holo overlay, slight transparency, subtle scanlines"): low band of tempCol/netCol = HUD_TEAL2 #66FFE8 (was
  HUD_BLUE #3B85FF); railLayer returns nothing (rail + projector dots off; iRail still set for the code below it);
  holoLook() on hudObjects: 80 % opacity, every 3rd row 35 % dimmer, STATIC (moving lines would force full-rate redraws).
  Shader only, pushed OK, screenshot checked.
- Then (user: "why does our origami cat have no face? xD"): the face is the ROM's config_batterymeterBoltPath (eyes + smile,
  shown only while charging in crDroid). Now always on: SDF atlas cell 20 (tools/art/origami_face.svg, zoomed FACE_VIEW
  7.4/1.58/9.2 so the 8.6 x 2.1-unit face stays sharp; cells 0-19 identical), drawn in origamiLayer dark where the water
  covers it (the ROM's bolt knockout), line colour above. Pushed OK, screenshot: face visible.

## 2026-11-23 CLEAN BAR (user: "my entire lower area is already cleaned ... really everything ... stay hidden until I bring it back")
BarHide.java: a TAP on the status bar's left corner hides the WHOLE top band -- the bar's content and everything
statusbar.agsl paints (View.setTransitionAlpha(0) on PhoneStatusBarView: touches still arrive, the shade still pulls
down), the cutout ring window (CutoutFx.setHidden), the cat's follower window (NekoFollower) and crDroid's island pill
(Settings.Secure ax_dynamic_bar_enabled 0, the old value kept in Global shaderfx_bar_pill_prev). The next tap on the
corner brings all of it back; nothing else does (no event shows it). State: Settings.Global shaderfx_bar_hidden,
restored after a SystemUI restart. Tap corner: shown = the left 7 % of the bar (the island pill starts at x ~105 of 1280
and must keep its own tap) or up to a visible left clock's right edge; hidden = the left 22 %.
Tested by adb taps at (70, 34): HIDDEN -> pill setting 0, bar empty in the screenshot; SHOWN -> pill 1, all back.
Not committed.
GESTURE CHANGED twice the same morning (user): the left-corner tap was "almost impossible to hit"; a swipe left from
the pill's edge opened the notification; FINAL = a TAP on the RIGHT part of the bar (x >= 78 % of the width, the
dot-matrix clock). ViewGroup.dispatchTouchEvent is hooked too (filtered to the bar) so a child cannot keep the events.
Tested by adb: tap (1110, 34) hides, again shows; a tap on the left side does nothing.

## 2026-12-03 -- screen-off SHATTER (user: v3 "still a bit weak"; picked shatter with glitching crack lines; may last 2-3x longer)
Why v3 was weak (offline render captures/screen_off-20261203-192314.png): its second half is 1-3 px torn specks (breaks our own
"no grain finer than ~6 px" rule, which came later), nothing travels across the screen, and on dark screens it has no material.
NEW `shaders/wip/screen_off-shatter-v2.frag` (v1 = same with earlier timing): Voronoi shards (~200 px) crack from an impact point
(0.50, 0.58); the cracks are glitching lines (stepped per-segment flicker, RGB split across the crack, datamosh row shifts near
it, cyan / magenta light of their own so dark screens get an event); shards then detach in order of distance from the impact,
tilt, drop half a cell and shrink away into the dark with a glitching lit rim. Stateless: per pixel the 3x3 nearby shards'
transforms are inverted (shrink + small drift never reaches beyond one cell). Every shard shows the real screenshot (warp, never
replace). Offline: captures/shatter-v2-*.png (on captures/shot_terminal_20261203.png). PowerVR compile OK (shaderfx check).
PUSHED LIVE 19:37 (v3 stays in keep/screen_off-content-gradient-v3-20261023.frag; way back: `shaderfx restore screen_off` or
`shaderfx push screen_off shaders/keep/screen_off-content-gradient-v3-20261023.frag`).
DURATION: ColorFadeHook now reads `screen_off_ms.txt` in the live dir at every screen change (300..6000, default 1200), so
the length is tunable without a rebuild. Module built + installed 19:36; the system_server hook loads at REBOOT only -> until
the next reboot it stays 1200 ms. File set to 2400 (2x). The shader is timed in fractions, so a longer length = slower.
2026-12-03 19:45 owner on v2: "they look very uniformly and orderly" -> v3 `shaders/wip/screen_off-shatter-v3.frag` PUSHED LIVE:
log-polar Voronoi around the impact (17 rays, conformal KA = 17/2pi, R0 48 px core): radial cracks + rings, splinters near the
impact, big slabs far out; seeds jittered 0.04..0.96; crack width x0.4..2.2, brightness x0.35..1.65 and colour (cyan / magenta /
white) per segment; break-off order only roughly by distance (jitter 0.16, ~14 % stubborn shards +0.14); shards also blown
outward. Offline captures/shatter-v3b-*.png.
2026-12-04 owner VERDICT on the real screen: shatter v3 "screen off is great" -> APPROVED, stays live. Copy kept as
shaders/keep/screen_off-shatter-v3-20261203.frag. No further screen-off work planned.

## 2026-12-29 heal-all
Screen-off shader "not running": doze_always_on was 1 -> SystemUI controls the screen-off, ColorFade never runs. Set to 0.
BarHide now watches Settings.Global shaderfx_bar_hidden, so `settings put global shaderfx_bar_hidden 0|1` works from outside
(used by Cybersyn's heal_all.sh). Installed + tested both ways. Missing neko = she was down by the text cursor, as designed.
