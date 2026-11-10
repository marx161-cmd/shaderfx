#!/usr/bin/env bash
# DESC: Phone shader surfaces (LSPosed module shaderfx): status, push, check, test, keep, restore, off/on, log, skin
# TAGS: pixel, shader, lsposed, systemui, test
# ARGS: status | push <surface> [file] | check | test <surface> | keep <surface> [name] | restore <surface> [name] | off <surface> | on <surface> | log | surfaces | skin list|<name>
#
# Surfaces: qs_backdrop qs_post qs_ships qs_media qs_notif qs_common charging unlock back_arrow volume statusbar reveal screen_off cutout
# Phone live dir: /data/local/tmp/shaderfx/   Repo: ~/builds/android/android-mods/shaderfx/
# Doc: ~/builds/android/android-mods/shaderfx/README.md (same file on the phone next to the shaders)
set -u
PHONE=100.69.13.12:5555
REPO=~/builds/android/android-mods/shaderfx
LIVE=/data/local/tmp/shaderfx
TMP=${TMPDIR:-/tmp}/shaderfx-$$
SURFACES="qs_backdrop qs_post qs_ships qs_media qs_notif qs_common charging unlock back_arrow volume statusbar reveal screen_off cutout"

ad() { adb -s "$PHONE" "$@"; }
sh_() { adb -s "$PHONE" shell "$@"; }
die() { echo "shaderfx: $*" >&2; exit 1; }
ensure() { adb connect "$PHONE" >/dev/null 2>&1; ad get-state >/dev/null 2>&1 || die "phone not reachable over adb ($PHONE)"; }

ext() { case "$1" in screen_off) echo frag;; *) echo agsl;; esac; }
valid() { case " $SURFACES " in *" $1 "*) return 0;; *) die "unknown surface '$1' (one of: $SURFACES)";; esac; }

cmd_surfaces() { for s in $SURFACES; do echo "$s"; done; }

cmd_status() {
  ensure
  echo "== modules (LSPosed)"
  sh_ 'su -c "/data/adb/lspd/cli modules ls"' 2>/dev/null | grep -E "dev\.marx" | sed 's/^/  /'
  echo "== hooks"
  for p in hooks_systemui hooks_android; do printf '  %-14s %s\n' "$p" "$(sh_ cat $LIVE/status/$p.txt 2>/dev/null | tr -d '\r' || echo 'no status (hooks not loaded?)')"; done
  echo "== surfaces (live file | repo shaders/live | module status)"
  for s in $SURFACES; do
    e=$(ext "$s"); f="$s.$e"
    pm=$(sh_ "md5sum $LIVE/$f 2>/dev/null | cut -c1-8" | tr -d '\r')
    lm=$(md5sum "$REPO/shaders/live/$f" 2>/dev/null | cut -c1-8)
    st=$(sh_ "cat $LIVE/status/$s.txt 2>/dev/null" | tr -d '\r' | head -1 | cut -c1-90)
    if [ -z "$pm" ]; then live="OFF (no file)"; elif [ "$pm" = "$lm" ]; then live="live = repo"; else live="live $pm != repo ${lm:-none}"; fi
    printf '  %-12s %-28s %s\n' "$s" "$live" "${st:--}"
  done
  echo "== beat clock"; sh_ "cat $LIVE/beat/status.txt 2>/dev/null" | tr -d '\r' | head -1 | sed 's/^/  /'
}

cmd_push() {
  ensure; s=${1:?surface}; valid "$s"; e=$(ext "$s"); src=${2:-$REPO/shaders/live/$s.$e}
  [ -f "$src" ] || die "no such file: $src"
  ad push "$src" "$LIVE/$s.$e" >/dev/null || die "push failed"
  sh_ "chmod 666 $LIVE/$s.$e"
  for sp in "$REPO"/shaders/live/${s}_sprite*.png "$REPO"/shaders/live/${s}_font.png "$REPO"/shaders/live/${s}_shapes.png; do
    [ -f "$sp" ] || continue
    b=$(basename "$sp")
    ad push "$sp" "$LIVE/$b" >/dev/null && sh_ "chmod 666 $LIVE/$b" && echo "  (+ $b)"
  done
  if [ "$s" = screen_off ]; then
    # old colorfade-live hook still serves this path until the next reboot (scope.md 2026-10-23)
    ad push "$src" /data/local/tmp/color_fade_frag.glsl >/dev/null
  fi
  [ "$src" != "$REPO/shaders/live/$s.$e" ] && cp "$src" "$REPO/shaders/live/$s.$e"
  echo "pushed $s ($(wc -c < "$src") bytes). Module status after next use:"
  case "$s" in
    screen_off) echo "  (GLSL: compile happens at the next lock; run 'shaderfx check' now to be sure)";;
    *) sleep 1.5; sh_ "cat $LIVE/status/$s.txt 2>/dev/null" | tr -d '\r' | sed 's/^/  /';;
  esac
}

cmd_check() {
  ensure
  sh_ 'am force-stop dev.marx.shaderfx; am start -n dev.marx.shaderfx/.CheckActivity >/dev/null 2>&1; sleep 4; cat /data/local/tmp/shaderfx/status/check.txt; am force-stop dev.marx.shaderfx; am start -n com.termux/.app.TermuxActivity >/dev/null 2>&1' | tr -d '\r'
}

record() { # record <name> <seconds> <trigger shell snippet> [ffmpeg filter]
  local name=$1 secs=$2 trig=$3 vf=${4:-"fps=15,scale=224:-1,tile=9x5"}
  sh_ 'dumpsys power' | grep -q "Display Power: state=ON" || die "screen is off (or locked and dark): wake + unlock the phone first, screenrecord cannot capture"
  sh_ "rm -f /sdcard/shaderfx_$name.mp4; screenrecord --size 640x1428 --time-limit $secs /sdcard/shaderfx_$name.mp4 & sleep 0.8; $trig; wait" >/dev/null 2>&1
  mkdir -p "$REPO/captures" "$TMP"
  ad pull "/sdcard/shaderfx_$name.mp4" "$TMP/$name.mp4" >/dev/null || die "pull failed"
  local out="$REPO/captures/$name-$(date +%Y%m%d-%H%M%S).png"
  ffmpeg -loglevel error -y -i "$TMP/$name.mp4" -vf "$vf" "$out" && echo "contact sheet: $out"
  sh_ "cat $LIVE/status/$name.txt 2>/dev/null" | tr -d '\r' | sed 's/^/  status: /'
}

cmd_test() {
  ensure; s=${1:?surface}; valid "$s"
  case "$s" in
    charging)   record charging 4 'cmd statusbar charging-ripple';;
    unlock)     record unlock 3 'cmd statusbar auth-ripple custom 640 2350';;
    back_arrow) record back_arrow 3 'input swipe 1275 1800 700 1800 600';;
    qs_*)       record "$s" 4 'cmd statusbar expand-settings; sleep 2.5; cmd statusbar collapse';;
    volume)     record volume 5 'input keyevent 24; sleep 1.2; input keyevent 25; sleep 1.0; input keyevent 25; sleep 0.8; input keyevent 24';;
    statusbar)  record statusbar 4 'dumpsys battery set ac 1; sleep 1.8; dumpsys battery reset' 'fps=30,crop=640:70:0:0,scale=640:70,tile=2x30';;
    reveal)     die "no scripted test: lock, then wake with fingerprint or power button (the reveal is the wake mask); 'shaderfx log' shows 'reveal: started'";;
    screen_off) python3 -I "$REPO/tools/screen_off_preview.py" "$REPO/shaders/live/screen_off.frag";;
    cutout)     ensure; sh_ "rm -f $LIVE/hud_lens.txt"; sleep 1.5; mkdir -p "$REPO/.test"
                ad exec-out screencap -p > "$REPO/.test/cutout.png" || die "screencap failed"
                python3 -I -c "from PIL import Image; im=Image.open('$REPO/.test/cutout.png'); im.crop((0,0,im.size[0],330)).save('$REPO/.test/cutout.png')"
                echo "lens OFF (hud_lens.txt removed); top band -> $REPO/.test/cutout.png";;
    *) die "no test for $s";;
  esac
}

cmd_keep() {
  s=${1:?surface}; valid "$s"; e=$(ext "$s"); name=${2:-$(date +%Y%m%d)}
  dst="$REPO/shaders/keep/$s-$name.$e"; cp "$REPO/shaders/live/$s.$e" "$dst" && echo "kept $dst"
  ensure && ad push "$dst" "$LIVE/keep/" >/dev/null && echo "mirrored to phone keep/"
}

cmd_restore() {
  s=${1:?surface}; valid "$s"; e=$(ext "$s")
  if [ -n "${2:-}" ]; then f="$REPO/shaders/keep/$s-$2.$e"; else f=$(ls -t "$REPO"/shaders/keep/$s-*.$e 2>/dev/null | head -1); fi
  [ -f "${f:-}" ] || die "no keep file for $s (ls $REPO/shaders/keep/$s-*)"
  echo "restoring $f"; cmd_push "$s" "$f"
}

cmd_off() { ensure; s=${1:?surface}; valid "$s"; e=$(ext "$s"); sh_ "mv $LIVE/$s.$e $LIVE/$s.$e.off" && echo "$s off (stock look)"; }
cmd_on()  { ensure; s=${1:?surface}; valid "$s"; e=$(ext "$s"); sh_ "mv $LIVE/$s.$e.off $LIVE/$s.$e" && echo "$s on"; }
cmd_log() { ensure; sh_ "logcat -d -s ShaderFx ShaderFxCheck" | tail -${1:-40}; }

cmd_skin() { # skin list | skin <catalog name | folder | zip> [--cell N] [--install]
  local what=${1:?usage: shaderfx skin list | skin <name|dir|zip> [--cell N] [--install]}; shift || true
  case "$what" in
    list) python3 -I "$REPO/tools/aneko_atlas.py" list; return;;
  esac
  local out=~/builds/android/extract/aneko/atlas install=0
  args=()
  for a in "$@"; do
    case "$a" in -i|--install) install=1;; *) args+=("$a");; esac
  done
  # --install means "this character is the bar": rewrite the shader's frame ids too, so the
  # canonical S_* slots point at the new skin's pictures
  [ "$install" = 1 ] && args+=(--patch-shader "$REPO/shaders/live/statusbar.agsl")
  if [ -d "$what" ] || [ -f "$what" ]; then
    python3 -I "$REPO/tools/aneko_atlas.py" build "$what" --out "$out" --preview --glsl "${args[@]+"${args[@]}"}"
  else
    python3 -I "$REPO/tools/aneko_atlas.py" fetch "$what" --out "$out" --preview --glsl "${args[@]+"${args[@]}"}"
  fi
  if [ "$install" = 1 ]; then
    # the bar reads exactly one sheet; installing means "this character is the bar now"
    local sheet
    sheet=$(ls -t "$out"/*_atlas.png | head -1)
    [ -f "${sheet:-}" ] || die "packing produced no atlas"
    cp "$sheet" "$REPO/shaders/live/statusbar_sprite.png"
    echo "installed $(basename "$sheet") as shaders/live/statusbar_sprite.png"
    cmd_push statusbar
  fi
}

c=${1:-status}; shift || true
case "$c" in
  status|push|check|test|keep|restore|off|on|log|surfaces|skin) "cmd_$c" "$@";;
  *) sed -n '2,7p' "$0"; exit 1;;
esac
