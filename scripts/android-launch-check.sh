#!/usr/bin/env bash
# Opens the Android app on a running emulator (or phone) and fails if it stops as it opens:
# a crash on launch that the unit tests, on the JVM, can't see (a pattern flag Android's
# regular expressions refuse, a class the release build's shrinking took out, a missing
# native library). Run by the android-launch job in .github/workflows/android.yml, once for
# each APK it is given.
#
#   scripts/android-launch-check.sh <app.apk> [<another.apk> …]
#
# Each APK is installed fresh (no binder from before), opened at its launcher activity, and
# watched while it settles: the check fails if its process is gone or the log shows a fatal
# exception for it. The log is kept in $LAUNCH_LOGS (default: android-launch-logs/).
set -euo pipefail

APP_ID="com.ar.dosarcusina.app"
ACTIVITY="$APP_ID/.MainActivity"
# How long the app runs before it counts as opened: the first screen, the store opening and
# the catalog's installation all happen in this time.
SETTLE_SECONDS=20
LOGS="${LAUNCH_LOGS:-android-launch-logs}"
mkdir -p "$LOGS"

if [ "$#" -eq 0 ]; then
  echo "usage: $0 <app.apk> [<another.apk> …]" >&2
  exit 2
fi

adb wait-for-device
# The emulator says it has booted before its package manager answers.
until adb shell pm path android >/dev/null 2>&1; do sleep 2; done

status=0
for apk in "$@"; do
  name="$(basename "$apk" .apk)"
  echo "== $name"
  adb uninstall "$APP_ID" >/dev/null 2>&1 || true
  adb install "$apk"
  adb logcat -c
  adb shell am start -W -n "$ACTIVITY"
  sleep "$SETTLE_SECONDS"
  adb logcat -d >"$LOGS/$name.log"
  pid="$(adb shell pidof "$APP_ID" | tr -d '\r' || true)"
  # A fatal exception is the app's when the line after it names the app's process.
  if grep -A 1 "FATAL EXCEPTION" "$LOGS/$name.log" | grep -q "Process: $APP_ID" || [ -z "$pid" ]; then
    echo "::error title=android-launch::$name stopped as it opened; its log is in the run's android-launch-logs."
    grep -A 40 "FATAL EXCEPTION" "$LOGS/$name.log" || echo "(its process is gone, with no exception in the log)"
    status=1
  else
    echo "$name opened and is still running (process $pid)."
  fi
done
exit "$status"
