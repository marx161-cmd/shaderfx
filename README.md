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
| `qs_media.agsl` | media card | same, with music playing | AGSL |
| `qs_notif.agsl` | notification cards | same | AGSL |
| `qs_common.agsl` | shared helpers for the four above (`//#include qs_common.agsl`) | — | AGSL |
| `charging.agsl` | charging ripple | plug the cable, or `cmd statusbar charging-ripple` | AGSL |
| `unlock.agsl` | unlock ripple | fingerprint, or `cmd statusbar auth-ripple custom 640 2350` | AGSL |
| `back_arrow.agsl` | gestural back arrow | swipe in from the edge | AGSL |
| `volume.agsl` | the volume dialog (real dialog torn; surges on every level change and on beats) | press a volume key | AGSL |
| `statusbar.agsl` + `statusbar_sprite.png` | the status bar: a pixel-art cat in the free space (sprite sheet = 5 frames of 16×16: walk A, walk B, sit, sleep, jump; regenerate with `tools/make_cat_sprite.py` or drop in any sheet) at 12 fps while the shader declares `iIdle`, plus bursts on notification / charger / beats | always on; plug the cable for a burst | AGSL |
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

Repo: `~/builds/android/android-mods/shaderfx/` — `shaders/live/` mirrors the phone,
`shaders/keep/` approved snapshots, `shaders/attic/` older candidates, `scope.md` decisions.

## On the phone (Termux)

    nano /data/local/tmp/shaderfx/qs_post.agsl        # edit, save, open the shade
    cat /data/local/tmp/shaderfx/status/qs_post.txt   # OK or the compile error
    cp /data/local/tmp/shaderfx/keep/qs_post-snapshot-v5-wavecarried-banger-20261018.agsl /data/local/tmp/shaderfx/qs_post.agsl

Rebuild/install the module from comrade:

    cd ~/builds/android/android-mods/shaderfx && ./gradlew --offline -q assembleDebug
    BLAZER_SYSAPP_INSTALL_OK=1 adb -s 100.69.13.12:5555 install -r app/build/outputs/apk/debug/app-debug.apk
    adb -s 100.69.13.12:5555 shell 'su -c "kill $(pidof com.android.systemui)"'   # SystemUI hooks reload
    # the screen-off hook lives in system_server: it reloads at the next reboot

Screen-off notes: the shader gets `opacity` and `gamma` from ColorFade, which are NOT linear in
time; use `f = sqrt(1-opacity); p = acos(1-2f)/pi` for the elapsed fraction (see
`shaders/live/screen_off.frag`). Design rules that have held up: warp the real content, never
replace it with synthetic colour; one big event per open beats subtle/rare; hard cuts, not slides.
