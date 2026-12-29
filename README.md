# shaderfx — every live phone shader in one place

One LSPosed module (`dev.marx.shaderfx`, "ShaderFX" in LSPosed) and one directory on the phone:

    /data/local/tmp/shaderfx/

Edit a file there (Termux `nano`, or `shaderfx push` from comrade), use the surface, and the
change is live within a second. A broken shader never crashes anything: that surface shows the
stock look until the file compiles again. The module writes one status line per surface in
`status/`.

| file | what it draws | how to see it | language |
|---|---|---|---|
| `qs_backdrop.agsl` | dark backdrop behind the shade, over apps only | open the shade over an app | AGSL |
| `qs_post.agsl` | the big glitch "snapshot" on the whole shade (scar / pixels / chroma) | same | AGSL |
| `qs_ships.agsl` + `qs_ships_sprite.png` | a TIE fighter crossing the open shade (own view on the shade window root, so the four shade shaders above are untouched) | open the shade, wait for it | AGSL |
| `qs_media.agsl` + `qs_media_sprite.png` | media card, plus a droid walking along its bottom edge | same, with music playing | AGSL |
| `qs_notif.agsl` | notification cards | same | AGSL |
| `qs_common.agsl` | shared helpers for the four above (`//#include qs_common.agsl`) | — | AGSL |
| `charging.agsl` | charging ripple | plug the cable, or `cmd statusbar charging-ripple` | AGSL |
| `unlock.agsl` | unlock ripple | fingerprint, or `cmd statusbar auth-ripple custom 640 2350` | AGSL |
| `back_arrow.agsl` | gestural back arrow | swipe in from the edge | AGSL |
| `volume.agsl` | the volume dialog (real dialog torn; surges on every level change and on beats) | press a volume key | AGSL |
| `statusbar.agsl` + `statusbar_sprite.png` | the status bar: a pixel-art cat in the free space (sprite sheet = 5 frames of 16×16: walk A, walk B, sit, sleep, jump; regenerate with `tools/make_cat_sprite.py` or drop in any sheet) at 12 fps while the shader declares `iIdle`, plus bursts on notification / charger / beats | always on; plug the cable for a burst | AGSL |
| `cutout.agsl` + `cutout_font.png` + `cutout_shapes.png` | the top band (overlay, 330 px): notification ring around the camera, and right of it the HUD rail — `☭` battery temperature °C, `⛧` download and flipped-`⛧` upload in MB/s, the drawn battery (% cut out, lines only below 20 %, red), the Tix clock — neko walks the rail. Lens: `hud_lens.txt` present = the slab shows the complement of what is under it (10 Hz capture; screenshots then do NOT show the band). Test overrides: `hud_debug.txt`, one `key value` per line (`time 23:45`, `batt 64`, `charging 1`, `temp 32`, `net 5200000 100000` bytes/s, `tip 1`, `hero`, `bat`, `tap 900`, `clear`); delete the file for live data. Atlas: `tools/make_sdf_atlas.py` (left-aligned glyphs on a baseline) | always on; `shaderfx test cutout` removes the lens flag and crops the band | AGSL |
| `reveal.agsl` | screen-ON reveal: the black mask that opens when the screen wakes (fingerprint circle / power-button sweep); a mask shader, cannot see content | lock, then wake | AGSL |
| `screen_off.frag` (+ `.vert`) | screen-off fade | lock the screen (fade mode, not while charging) | GLSL ES 1.0 |

Other things in the directory:

- `status/<surface>.txt` — `OK …` or the compile error, written by the module each time it
  (re)loads the file. `status/hooks_systemui.txt` and `status/hooks_android.txt` say when the
  hooks were last loaded into SystemUI and system_server; `status/check.txt` is the last
  `shaderfx check` result.
- `beat/` — the song maps and beat clock the QS shaders use (`index.json`, `maps/`, `go.txt`).
  Filled from comrade by `beatmaps-sync-pixel` and `shader-go-signal`. `/data/local/tmp/qs_shader`
  is a symlink to it (old path).
- `keep/` — approved snapshots to restore from (same names as the repo's `shaders/keep/`).

## From comrade: `shaderfx`

    shaderfx status                      # what is live, module status per surface, hooks loaded?
    shaderfx push charging [file]        # push repo shaders/live/charging.agsl (or a file) and show the status line
    shaderfx check                       # compile every live shader on the real driver (CheckActivity)
    shaderfx test charging               # trigger + screen-record + contact sheet in captures/
    shaderfx test screen_off             # offline render on comrade with the real ColorFade curve
    shaderfx keep unlock scar-v2         # snapshot the live file as shaders/keep/unlock-scar-v2.agsl (+ phone keep/)
    shaderfx restore unlock [name]       # push a snapshot back (newest if no name)
    shaderfx off back_arrow / on …       # stock look / back
    shaderfx log                         # the module's logcat
    shaderfx skin list                   # the ANeko skin catalog (438 characters)
    shaderfx skin "Nekocool"             # pack a skin: atlas + index + map + preview
    shaderfx skin "Peach" --install      # pack it AND make it the bar (patches the frame ids)

Repo: `~/builds/android/android-mods/shaderfx/` — `shaders/live/` mirrors the phone,
`shaders/keep/` approved snapshots, `shaders/attic/` older candidates, `scope.md` decisions.

## Skins — any ANeko character in the bar

The bar's neko is one skin from ANeko Reborn (`~/builds/android/extract/aneko/reborn`,
upstream `pass-with-high-score/ANeko`). Every skin is a `skin.xml` (the motion state machine)
plus one PNG per frame, and the catalog holds 438 of them, so the character is a
one-command swap. `tools/aneko_atlas.py` does the packing:

    shaderfx skin list                       # names + packages + authors
    shaderfx skin "Nekocool"                 # fetch + pack into ~/builds/android/extract/aneko/atlas
    shaderfx skin <folder|zip>               # a local skin folder or a downloaded skin zip
    shaderfx skin "Peach" --install          # pack, patch the shader's frame ids, push to the bar
    ... --cell 64                            # bigger cells (the bar still draws her at 40 px)
    ... --all-frames                         # include frames skin.xml never references

Each pack writes

| file | what it is |
|---|---|
| `<slug>_atlas.png` | 8 columns of square cells — the sheet the shader samples |
| `<slug>_index.txt` | frame name → index / col / row |
| `<slug>_skin.json` | the skin.xml state machine, repeats expanded, real ms durations |
| `<slug>_map.json` | canonical slots → this skin's frames, with the fallbacks it took |
| `<slug>_frames.glsl` | `S_*` slot ids + `F_*` frame ids as GLSL constants |
| `<slug>_preview.png` | labelled 4x contact sheet |

Skins disagree about frame names — stock oneko says `mati`/`kaki`/`rtogi`, Pink Nose Neko says
`awake`/`scratch`/`rightclaw` — so the tool resolves each skin to canonical slots (`S_SIT1`,
`S_SCRATCH2`, `S_SLEEP1`, `S_YAWN1`, `S_RUN_R1`, `S_WALL_L1`, `S_HOP`, …) and prints every
fallback. `statusbar.agsl` reads those ids from its `// >>> frame ids` block; `--install`
rewrites exactly that block, which is why one shader runs on every character.

Each skin's `skin.xml` names its author; `_skin.json` keeps it, so credit travels with the
sheet. The stock skin reproduces the live sheet pixel for pixel (checked).

## On the phone (Termux)

    nano /data/local/tmp/shaderfx/qs_post.agsl        # edit, save, open the shade
    cat /data/local/tmp/shaderfx/status/qs_post.txt   # OK or the compile error
    cp /data/local/tmp/shaderfx/keep/qs_post-snapshot-v5-wavecarried-banger-20261018.agsl /data/local/tmp/shaderfx/qs_post.agsl

Rebuild/install the module from comrade:

    cd ~/builds/android/android-mods/shaderfx && ./gradlew --offline -q assembleDebug
    BLAZER_SYSAPP_INSTALL_OK=1 adb -s 100.69.13.12:5555 install -r app/build/outputs/apk/debug/app-debug.apk
    # FIRST: no PiP open? (a SystemUI restart orphans an open PiP: stuck in the top stash, untappable,
    # only `am stack remove <task>` frees it — 2026-11-11). Must print 0, else wait / ask the user:
    adb -s 100.69.13.12:5555 shell 'dumpsys activity activities | grep -c "mode=pinned"'
    adb -s 100.69.13.12:5555 shell 'su -c "kill $(pidof com.android.systemui)"'   # SystemUI hooks reload
    # the screen-off hook lives in system_server: it reloads at the next reboot

Screen-off needs the always-on display OFF (`settings put secure doze_always_on 0`): with it on, SystemUI draws the
screen-off itself and ColorFade (this shader) never runs.

Screen-off notes: the shader gets `opacity` and `gamma` from ColorFade, which are NOT linear in
time; use `f = sqrt(1-opacity); p = acos(1-2f)/pi` for the elapsed fraction (see
`shaders/live/screen_off.frag`). Design rules that have held up: warp the real content, never
replace it with synthetic colour; one big event per open beats subtle/rare; hard cuts, not slides.

## Credits & licence

- `cutout/` (punch-hole download ring) is ported from
  [hxreborn/punch-hole-download-progress](https://github.com/hxreborn/punch-hole-download-progress) (GPL-3.0).
- The status-bar cat's sprite tooling reads [oneko](https://en.wikipedia.org/wiki/Neko_(software))-style skins;
  no skin or sprite images are included — each skin's own `skin.xml` names its author.
- Hooks via LSPosed / Xposed API.
- This module: GPL-3.0-or-later (see `LICENSE`). Built for one rooted Pixel 10 Pro on crDroid; proof of concept, not maintained.
