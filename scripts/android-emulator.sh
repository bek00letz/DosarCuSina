# shellcheck shell=bash
# What the scripts that drive an Android emulator share, sourced by each of them (the launch check
# and the phone tests, the Play screenshots): no system message covers the app, and whether the app
# itself stopped responding is read from the log.

# No system message covers the app from now on: none is shown, and the home app, which can stop
# responding while the emulator starts and leave its message up, is stopped, which takes its message
# away. Which app is the home app is the phone's to say. Whether the app stops responding is read
# from the log (stopped_responding), never from a message.
hide_system_messages() {
  adb shell settings put global hide_error_dialogs 1
  local home
  home=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME |
    tr -d '\r' | grep / | tail -1 | cut -d/ -f1 || true)
  if [[ -n $home ]]; then
    adb shell am force-stop "$home"
  fi
}

# System messages shown again, as the emulator shows them.
show_system_messages() {
  adb shell settings put global hide_error_dialogs 0
}

# Whether the log shows that app $1 stopped responding: the events' am_anr, or the system's „ANR in”.
stopped_responding() {
  # grep reads the whole log (no -q), so the log's writer is never cut short and the pipe's status is grep's.
  adb logcat -d -b events -b system 2>/dev/null | grep -E "am_anr: \[[0-9]+,[0-9]+,$1,|ANR in $1( |\(|$)" >/dev/null
}

# What is in front of everything on the screen, as the phone names its window.
front_window() {
  adb shell dumpsys window 2>/dev/null | tr -d '\r' | grep -m1 'mCurrentFocus=' | sed -E 's/.*mCurrentFocus=//' || true
}
