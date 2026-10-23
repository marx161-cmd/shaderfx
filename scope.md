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
files, enable it in LSPosed with scope `android` + `com.android.systemui`, disable the four old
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
