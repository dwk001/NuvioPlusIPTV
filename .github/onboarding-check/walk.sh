#!/usr/bin/env bash
# Walks through a fresh install on a virtual Android TV. $1: the APK, $2: where the pictures go, $3: the app id.
set -uo pipefail
apk=$1 out=$2 app=$3
mkdir -p "$out/web"
adb() { timeout 90 "$(type -P adb)" "$@"; } # a virtual TV that died must not hang the walk
fail() { echo "::error::$*"; adb logcat -d > "$out/logcat.txt"; grep -A25 -E "FATAL EXCEPTION|ANR in" "$out/logcat.txt" | head -60; exit 1; }
shot() { adb exec-out screencap -p > "$out/$1.png" || fail "the virtual TV is gone at $1"; echo "$(date +%T) shot $1"; }
key() { for k in "$@"; do adb shell input keyevent "$k"; sleep 1; done; }
code() { zbarimg --raw -q "$out/$1.png"; }
open() { adb shell monkey -p "$app" -c android.intent.category.LEANBACK_LAUNCHER 1 | tail -1; }

python3 - "$out/web" <<'PY'
import sys
lines = ["#EXTM3U"]
for i in range(1, 121):
    lines += [f'#EXTINF:-1 tvg-id="ch{i}" group-title="Group {i % 6 + 1}",Test Channel {i}', f"http://10.0.2.2:8099/live/{i}.ts"]
open(sys.argv[1] + "/list.m3u", "w").write("\n".join(lines) + "\n")
PY
(cd "$out/web" && exec python3 -m http.server 8099) > "$out/web.log" 2>&1 &

adb install -g "$apk" || fail "install"
adb shell settings put system screen_off_timeout 1800000
adb logcat -c
open; sleep 25; shot 01-sign-in
key DPAD_RIGHT; shot 02-sign-in-continue-focused
key DPAD_CENTER; sleep 6; shot 03-playlist-step
url=$(code 03-playlist-step) || fail "no QR code on the playlist step"
echo "QR code says $url"
[[ "$url" =~ ^http://([0-9.]+):([0-9]+)/([a-z0-9]{8})$ ]] || fail "unexpected QR address"
port=${BASH_REMATCH[2]} token=${BASH_REMATCH[3]}
adb forward tcp:9100 "tcp:$port"
curl -fsS "http://127.0.0.1:9100/$token" -o "$out/phone-page.html" || fail "the phone page does not open"

add() { curl -fsS "http://127.0.0.1:9100/$token/add" --data-urlencode kind=m3u --data-urlencode "name=$1" --data-urlencode "url=$2"; echo; }
add "Typo" "http://10.0.2.2:8099/lisst.m3u" || fail "the phone could not send"
sleep 12; shot 04-wrong-link
key DPAD_LEFT; shot 05-try-again-focused
key DPAD_CENTER; sleep 4; shot 06-back-to-start
key DPAD_CENTER; sleep 4; shot 07-form-for-the-remote
key BACK; key BACK; sleep 3; shot 08-form-closed
adb shell pidof "$app" > /dev/null || fail "the app is gone after closing the form"
add "My IPTV" "http://10.0.2.2:8099/list.m3u" || fail "the phone could not send"
sleep 2; shot 09-loading
sleep 15; shot 10-loaded
key DPAD_CENTER; sleep 5; shot 11-after-continue
curl -m 5 -fsS "http://127.0.0.1:9100/$token" > /dev/null 2>&1 && fail "the phone page is still open after the step"
key DPAD_RIGHT; key DPAD_CENTER; sleep 5; shot 12-advanced
key DPAD_CENTER; sleep 3; shot 13-layout
for i in 1 2 3; do key DPAD_DOWN; done; key DPAD_CENTER; sleep 12; shot 14-home
adb shell am force-stop "$app"; sleep 2; open; sleep 25; shot 15-second-start
adb shell am start -W -a android.intent.action.VIEW -d nuvio://livetv "$app" > /dev/null; sleep 12; shot 16-live-tv

# A second fresh start, skipping the step.
adb shell pm clear "$app"; open; sleep 25
key DPAD_RIGHT; key DPAD_CENTER; sleep 6; shot 20-playlist-step
key DPAD_DOWN DPAD_DOWN DPAD_DOWN; shot 21-skip-focused
key DPAD_CENTER; sleep 5; shot 22-after-skip
adb shell am force-stop "$app"; sleep 2; open; sleep 20; shot 23-second-start-after-skip
adb logcat -d > "$out/logcat.txt"
grep -E "FATAL EXCEPTION|ANR in $app" "$out/logcat.txt" && fail "the app crashed"
echo done
