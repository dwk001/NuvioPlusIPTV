#!/usr/bin/env bash
# Tries an update on an Android TV emulator with different amounts of free space.
set -u
P=com.example.onncheck; V1=$1; V2=$2; OUT=$3; PART=$4; mkdir -p "$OUT"
say() { echo "$*" | tee -a "$OUT/result.txt"; }
sh_() { adb shell "$@" 2>&1 | tr -d '\r' 2>/dev/null; }
free_mb() { sh_ "df -k /data | tail -1" | awk '{print int($4/1024)}'; }
screen() {
  for _ in 1 2 3 4; do
    sh_ "uiautomator dump /sdcard/ui.xml" >/dev/null
    t=$(sh_ cat /sdcard/ui.xml | grep -o 'text="[^"]*"' | sed 's/text="//;s/"$//' | grep -v '^$' | paste -sd'|')
    [[ -n "$t" ]] && { echo "$t"; return; }; sleep 2
  done; echo "(nothing read)"
}
press() { # taps the button with one of the given labels
  for _ in 1 2 3 4 5 6; do
    sh_ "uiautomator dump /sdcard/ui.xml" >/dev/null
    b=$(sh_ cat /sdcard/ui.xml | grep -oiE "text=\"($1)\"[^>]*bounds=\"[^\"]*\"" | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | tail -1)
    if [[ -n "$b" ]]; then read -r a c d e < <(echo "$b" | tr '[],' '   ' | xargs); sh_ input tap $(((a+d)/2)) $(((c+e)/2)) >/dev/null; return 0; fi
    sleep 2
  done; return 1
}
scenario() { # name, MB left free, MB of app cache, mode
  sh_ "am force-stop $P; am force-stop com.android.packageinstaller; am force-stop com.google.android.packageinstaller; rm -f /data/local/tmp/fill*; input keyevent HOME" >/dev/null
  sh_ "pm clear $P" >/dev/null
  adb install -r -d "$V1" >/dev/null 2>&1 || say "  could not put version 1 back"
  sh_ "appops set $P REQUEST_INSTALL_PACKAGES allow" >/dev/null
  adb shell "cat /data/local/tmp/v2.apk | run-as $P sh -c 'mkdir -p files/updates; cat > files/updates/update.apk'"
  [[ $3 -gt 0 ]] && sh_ "run-as $P sh -c 'mkdir -p cache; dd if=/dev/zero of=cache/old.bin bs=1048576 count=$3'" >/dev/null
  n=0
  # Again if the system cleaned up meanwhile. Pieces of 1 GB: this system's tools take no larger size.
  for _ in 1 2 3; do
    fill=$(( $(free_mb) - $2 )); [[ $fill -lt 15 ]] && break
    while [[ $fill -gt 0 ]]; do n=$((n+1)); part=$(( fill > 1000 ? 1000 : fill )); sh_ "fallocate -l ${part}M /data/local/tmp/fill$n"; fill=$((fill-part)); done
    [[ $3 -gt 0 ]] && break; sleep 4
  done
  say ""; say "## $1: $(free_mb) MB free, $3 MB of clearable cache"
  adb logcat -c
  sh_ "am start -n $P/com.nuvio.tv.MainActivity --es mode $4" >/dev/null; sleep 12
  adb exec-out screencap -p > "$OUT/$(echo "$1" | tr -c 'a-zA-Z0-9' _).png"
  say "  screen: $(screen)"
  if press 'update|install|continue'; then
    for _ in $(seq 20); do sleep 3; [[ "$(sh_ dumpsys package $P | grep -o 'versionCode=[0-9]*' | head -1)" == versionCode=2 ]] && break; done
    say "  screen after confirming: $(screen)"
  fi
  adb logcat -d -s ONNCHECK UpdateInstall InstallStaging PackageInstaller PackageInstallerSession InstallInstalling | grep -v '^-' | grep -v '	at ' | sed -E 's/^.{31}/  log: /' | cut -c1-260 | tail -14 | tee -a "$OUT/result.txt"
  say "  installed: $(sh_ dumpsys package $P | grep -o 'versionCode=[0-9]*' | head -1)"
}
say "Android $(sh_ getprop ro.build.version.release), $(sh_ getprop ro.product.model), $(sh_ getprop ro.product.cpu.abi), data: $(sh_ df -h /data | tail -1)"
adb push "$V2" /data/local/tmp/v2.apk >/dev/null
adb install -r "$V1"
if [[ $PART == before ]]; then
  scenario "before-roomy" 3000 0 system
  scenario "before-tight" 60 0 system
else
  scenario "after-roomy" 3000 0 auto
  scenario "after-tight" 60 0 auto
  scenario "after-tight-cache" 80 900 auto
  scenario "after-450" 450 0 auto
  scenario "after-just-enough-direct" 670 0 auto
  scenario "after-just-enough-screen" 790 0 auto
fi
