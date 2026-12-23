#!/usr/bin/env bash
# Takes Google Play's screenshots and draws its icon, on a running Android emulator: installs the
# debug app, starts a screenshot run (the app's ScreenshotStage, debug builds only), opens the app at
# each screen of its made-up household, in light and in dark, and keeps the pictures.
#
#   scripts/play-screenshots.sh <app-debug.apk> <pictures folder> <output folder>
#
# The pictures folder holds what scripts/screenshot-pictures.sh draws on a Mac (PawPaw's photo, the
# passport's specimen page, the invoice the capture scene reads); the run gets a copy.
#
# The pictures land in <output folder>/phone/<order>-<scene>-<light|dark>.png at the emulator's own
# pixels (marketing/frame-screenshots.swift --store google-play frames the light ones), and the
# listing's icon in <output folder>/play-icon-512.png, drawn by the app from its launcher icon.
# It fails when a screen didn't show; SCREENSHOT_LOGS names a folder for the logs.
#
# Run by .github/workflows/play-images.yml on GitHub's emulator, never on a phone: the app keeps the
# run in a folder of its own, but a phone's reminders would still be planned for the made-up
# household. The status bar reads 9:41 with a full battery and full Wi-Fi (the system's demo mode).
set -euo pipefail

APP_ID="com.ar.dosarcusina.app"
ACTIVITY="$APP_ID/.MainActivity"
USAGE="Usage: scripts/play-screenshots.sh <app-debug.apk> <pictures folder> <output folder>"
APK=${1:?$USAGE}
PICTURES=${2:?$USAGE}
OUT=${3:?$USAGE}
for picture in pawpaw.jpg passport.jpg invoice.pdf; do
  [[ -f $PICTURES/$picture ]] || { echo "$PICTURES has no $picture: draw them with scripts/screenshot-pictures.sh." >&2; exit 2; }
done
mkdir -p "$OUT/phone"
LOGS="${SCREENSHOT_LOGS:-$OUT/../play-screenshot-logs}"
mkdir -p "$LOGS"
RUN=$(date +%Y%m%d%H%M%S)
# How long to wait for a screen to show what it shows, and for its motion to settle after.
SHOW_SECONDS=60
SETTLE_SECONDS=2

# Each scene in the listing's order, with words the screen shows once it is there.
SCENES=(
  "01 binder Dosar"
  "02 upcoming Urmează"
  "03 car B-123-ABC"
  "04 capture Unde o pun"
  "05 trip Grecia"
  "06 search Golf"
  "07 document 050000000"
)

adb wait-for-device
until adb shell pm path android >/dev/null 2>&1; do sleep 2; done
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != "1" && "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != "1" ]]; then
  echo "This takes screenshots on an emulator only." >&2
  exit 2
fi

# No system message covers the app: none is shown from now on, and the home app, which can stop
# responding while the phone starts and leave its message up, is stopped, which takes its message
# away. Which app is the home app is the phone's to say. Whether our own app stops responding is
# read from the log (app_responds), never from a message.
adb shell settings put global hide_error_dialogs 1
home=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME |
  tr -d '\r' | grep / | tail -1 | cut -d/ -f1 || true)
[[ -n $home ]] && adb shell am force-stop "$home"

adb uninstall "$APP_ID" >/dev/null 2>&1 || true
adb install "$APK" >/dev/null
# The run's own folder, named by the file the app looks for as it starts (ScreenshotStage), with
# the household's pictures in it.
adb shell run-as "$APP_ID" sh -c "'mkdir -p files/screenshots/$RUN/pictures && echo $RUN > files/screenshot-run'"
adb shell rm -rf /data/local/tmp/dosar-pictures
adb shell mkdir -p /data/local/tmp/dosar-pictures
for picture in pawpaw.jpg passport.jpg invoice.pdf; do
  adb push "$PICTURES/$picture" /data/local/tmp/dosar-pictures/ >/dev/null
  adb shell chmod 644 "/data/local/tmp/dosar-pictures/$picture"
  adb shell run-as "$APP_ID" cp "/data/local/tmp/dosar-pictures/$picture" "files/screenshots/$RUN/pictures/$picture"
done
adb shell rm -rf /data/local/tmp/dosar-pictures

# A clean status bar.
adb shell settings put global sysui_demo_allowed 1
demo() { adb shell am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null; }
# Set again right before each picture: the status bar can start (or start again) after the first
# commands and show the emulator's real time and network. Each time from outside demo mode: sending
# the network again while in it can add a second Wi-Fi icon. Wi-Fi only, full and connected ("fully"
# leaves off the no-internet mark); no mobile signal, whose network type the demo can't leave off.
status_bar() {
  demo exit
  demo enter
  demo clock -e hhmm 0941
  demo battery -e level 100 -e plugged false
  demo network -e wifi show -e level 4 -e fully true
  demo network -e mobile hide
  demo network -e airplane hide -e nosim hide
  demo notifications -e visible false
  sleep 1
}
status_bar

# The screen's accessibility tree, where Compose's words are.
screen_text() {
  adb shell uiautomator dump /sdcard/dosar-ui.xml >/dev/null 2>&1 || true
  adb shell cat /sdcard/dosar-ui.xml 2>/dev/null || true
}

# Waits until the screen shows $1; false when it never does.
shows() {
  local deadline=$((SECONDS + SHOW_SECONDS))
  while ((SECONDS < deadline)); do
    screen_text | grep -qF -- "$1" && return 0
    sleep 1
  done
  return 1
}

# What is in front of everything on the screen, as the phone names its window.
front_window() {
  adb shell dumpsys window 2>/dev/null | tr -d '\r' | grep -m1 'mCurrentFocus=' | sed -E 's/.*mCurrentFocus=//' || true
}

# Whether the app has kept responding, read from the log before it is cleared; said once when it hasn't.
app_stopped=0
app_responds() {
  ((app_stopped)) && return 1
  # grep reads the whole log (no -q), so the log's writer is never cut short and the pipe's status is grep's.
  if adb logcat -d -b events -b system 2>/dev/null | grep -E "am_anr: \[[0-9]+,[0-9]+,$APP_ID,|ANR in $APP_ID( |\(|$)" >/dev/null; then
    echo "The app stopped responding; the log is in $LOGS/logcat.txt." >&2
    adb logcat -d > "$LOGS/logcat.txt" || true
    app_stopped=1
    return 1
  fi
}

# Opens the app at scene $1 and waits for the stage to say it opened.
open_scene() {
  app_responds || missing=1
  adb shell am force-stop "$APP_ID"
  adb logcat -c
  adb shell am start -W -n "$ACTIVITY" --es dosar.screenshots.scene "$1" >/dev/null
  local deadline=$((SECONDS + SHOW_SECONDS))
  until adb logcat -d -s DosarScreenshots:I | grep -q "ready $1"; do
    ((SECONDS < deadline)) || return 1
    sleep 1
  done
}

# Searching: the field, the words, then the keyboard closed so the results show whole. A letter
# typed while the field is still taking focus can go missing, so the words are checked and typed
# again until the field holds them.
keyboard_shown() { adb shell dumpsys input_method | grep -q "mInputShown=true"; }
search_golf() {
  local bounds attempt
  bounds=$(screen_text | tr '>' '\n' | grep -m1 'class="android.widget.EditText"' | grep -o 'bounds="[^"]*"' || true)
  [[ -n $bounds ]] || return 0
  read -r x1 y1 x2 y2 <<<"$(sed -E 's/bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]"/\1 \2 \3 \4/' <<<"$bounds")"
  for attempt in 1 2 3; do
    adb shell input tap $(((x1 + x2) / 2)) $(((y1 + y2) / 2))
    for _ in 1 2 3 4 5 6 7 8 9 10; do keyboard_shown && break; sleep 1; done
    adb shell input keyevent 123 >/dev/null
    for _ in 1 2 3 4 5 6 7 8; do adb shell input keyevent 67 >/dev/null; done
    adb shell input text golf
    sleep 1
    screen_text | grep -q 'class="android.widget.EditText"[^>]*text="golf"\|text="golf"[^>]*class="android.widget.EditText"' && break
  done
  keyboard_shown && adb shell input keyevent 4
  return 0
}

missing=0
for appearance in light dark; do
  if [[ $appearance == dark ]]; then adb shell cmd uimode night yes >/dev/null; else adb shell cmd uimode night no >/dev/null; fi
  for entry in "${SCENES[@]}"; do
    read -r order scene words <<<"$entry"
    name="$order-$scene-$appearance"
    if ! open_scene "$scene"; then
      echo "$name: the app didn't open the scene; in front: $(front_window)." >&2
      missing=1
      continue
    fi
    [[ $scene == search ]] && shows "Caută" && search_golf
    if ! shows "$words"; then
      echo "$name: the screen never showed „$words”; in front: $(front_window)." >&2
      screen_text > "$LOGS/$name.xml"
      adb exec-out screencap -p > "$LOGS/$name.png"
      missing=1
      continue
    fi
    sleep "$SETTLE_SECONDS"
    status_bar
    adb exec-out screencap -p > "$OUT/phone/$name.png"
    echo "$name"
  done
done
app_responds || missing=1
((app_stopped)) || adb logcat -d > "$LOGS/logcat.txt" || true

# The listing's icon, drawn by the app from its launcher icon.
if open_scene icon; then
  adb exec-out run-as "$APP_ID" cat "files/screenshots/$RUN/play-icon-512.png" > "$OUT/play-icon-512.png"
  echo "play-icon-512"
else
  echo "The app didn't draw the icon." >&2
  missing=1
fi

app_responds || missing=1
demo exit
adb shell settings put global hide_error_dialogs 0
adb shell cmd uimode night no >/dev/null
adb shell am force-stop "$APP_ID"
adb shell run-as "$APP_ID" rm -f files/screenshot-run
exit "$missing"
