# Sourced by tests/run_tests.sh, after tests/stall-watchdog.sh. On GitHub's Mac runners only,
# keeps a few of the iPhone simulator's own jobs from starting, while the app builds, so the
# runner is calm again by the time the tests start.
#
# Why: on GitHub's macOS image 20261216.0451.1 (Xcode 27, 3 cores), a booted iPhone simulator
# keeps the runner's load in the hundreds for many minutes with nothing of ours running: 367 at
# three and a half minutes after it booted, 319 at nine, while the tests' first test never began.
# With the jobs below disabled and the simulator started again, the load fell to 151 four
# minutes after that second boot and to 30 after nine. It is a workaround for that image, not
# for anything in the app or its tests: it can go once a run without it (QUIET_SIMULATOR left
# out of the workflow) starts its first test within a few minutes on GitHub again.
#
# Disabling a job is kept in the simulator's own data, so the simulator is started again after
# it and the jobs never start in the boot the tests use. Every call to the simulator has a time
# limit, and the whole quieting QUIET_MINUTES; whatever doesn't answer in time is said and left,
# and the tests go on all the same.
#
#   QUIET_SIMULATOR=true   quiet the simulator (the workflow sets it); honoured only where
#                          GITHUB_ACTIONS=true, so the simulators on a person's Mac are never
#                          changed
#   QUIET_MINUTES=<n>      the quieting's whole time, every step included (default 12: it took
#                          about 7½ minutes on that image, alone on the runner)
#
# It overlaps the build, but doesn't hide behind it: there the build took 6 to 7 minutes, so the
# tests wait for the quieting's last minute or so and begin soon after the second boot, while
# the load is still falling. Each run's log says how long the tests waited for it.

# The jobs kept from starting, each "label|why". A label an image doesn't have is said in the
# log and skipped.
QUIET_SIMULATOR_JOBS=(
    "com.apple.chronod|WidgetKit's host, which starts every installed widget extension to draw it; the app only asks it to reload its widgets, never reading the answer, and no test looks at a widget"
    "com.apple.PosterBoard|draws the Lock Screen's wallpapers, starting their poster extensions; no test looks at the Lock Screen"
    "com.apple.contacts.postersyncd|keeps contacts' posters in step; the app only opens the contact picker, which no test does"
    "com.apple.passd|Wallet; nothing in the app uses PassKit"
    "com.apple.rapportd|finds nearby devices (Continuity); a simulator on a runner has none"
)
QUIET_MINUTES="${QUIET_MINUTES:-12}"
# (QUIET_SECONDS, in seconds, is for its test, tests/test-run-guards-test.sh.)
QUIET_SECONDS="${QUIET_SECONDS:-$(( QUIET_MINUTES * 60 ))}"

# Whether to quiet the simulator: only when asked, and only on GitHub's runners.
quiet_simulator_wanted() {
    [[ ${QUIET_SIMULATOR:-} == true ]] || return 1
    if [[ ${GITHUB_ACTIONS:-} != true ]]; then
        echo "QUIET_SIMULATOR is for GitHub's runners: this Mac's simulators are left as they are." >&2
        return 1
    fi
    return 0
}

say_quiet() { echo "Quiet simulator, $(clock_text "$(date +%s)"): $*"; }

# bounded_call SECONDS COMMAND…: runs the command with what it says kept, stops it (and what it
# started) once its time is up, or once QUIET_DEADLINE passes if that comes first, then writes
# what it said, indented. Returns its status, or 124 when it was stopped or never started.
bounded_call() {
    local limit=$1 left said pid started code=0
    shift
    if [[ -n "${QUIET_DEADLINE:-}" ]]; then
        left=$(( QUIET_DEADLINE - $(date +%s) ))
        if (( left < limit )); then limit=$left; fi
        if (( limit <= 0 )); then
            echo "Out of time, so not asked: $*"
            return 124
        fi
    fi
    said=$(mktemp "${TMPDIR:-/tmp}/bounded-call.XXXXXX")
    "$@" >"$said" 2>&1 </dev/null &
    pid=$! started=$SECONDS
    while kill -0 "$pid" 2>/dev/null && (( SECONDS - started < limit )); do sleep 0.2; done
    if kill -0 "$pid" 2>/dev/null; then
        signal_tree TERM "$pid"
        sleep 1
        signal_tree KILL "$pid"
        wait "$pid" 2>/dev/null || true
        echo "Stopped after $limit s: $*"
        code=124
    else
        wait "$pid" || code=$?
    fi
    sed 's/^/    /' "$said" || true
    rm -f "$said"
    return "$code"
}

# Boots the simulator ($1) and waits until it says it has finished booting.
quiet_boot() {
    local started=$SECONDS
    bounded_call 300 xcrun simctl boot "$1" || true
    if bounded_call 300 xcrun simctl bootstatus "$1" -b; then
        say_quiet "Booted in $(( SECONDS - started )) s; $(load_now)."
    else
        say_quiet "The boot didn't finish in time."
    fi
}

# Reads the simulator's ($1) jobs into QUIET_LISTED, one label a line, the running ones as
# "running <label>". Fails, writing what bounded_call said, when the list didn't come whole: a
# call stopped, refused or never asked, or one that listed nothing.
QUIET_LISTED=""
quiet_jobs() {
    local said code=0
    QUIET_LISTED=""
    said=$(bounded_call 60 xcrun simctl spawn "$1" launchctl list) || code=$?
    if (( code != 0 )); then
        [[ -n "$said" ]] && echo "$said"
        return "$code"
    fi
    QUIET_LISTED=$(awk 'NF >= 3 && $1 != "PID" { print ($1 == "-" ? "" : "running ") $NF }' <<<"$said")
    [[ -n "$QUIET_LISTED" ]]
}

# Keeps the jobs in QUIET_SIMULATOR_JOBS from starting in the simulator ($1), then starts it
# again without them. Whether one was kept from starting is read from the jobs it lists after
# the restart, never from what launchctl answered. Writes every step; never fails, and ends by
# QUIET_MINUTES.
quiet_simulator() {
    set +e
    local device=$1 started=$SECONDS entry label why names asked="" first second total stopped=0 still=""
    QUIET_DEADLINE=$(( $(date +%s) + QUIET_SECONDS ))
    say_quiet "Booting $device to keep ${#QUIET_SIMULATOR_JOBS[@]} of its jobs from starting, while the app builds; $(load_now)."
    quiet_boot "$device"
    if ! quiet_jobs "$device"; then
        say_quiet "Its jobs couldn't be listed, so it is left as it is."
        return 0
    fi
    # Looked up in a here-string, never through a pipe grep -q may close early (pipefail would
    # read the closed pipe as a job that isn't there).
    names=$(sed 's/^running //' <<<"$QUIET_LISTED")
    for entry in "${QUIET_SIMULATOR_JOBS[@]}"; do
        label=${entry%%|*} why=${entry#*|}
        if ! grep -qxF "$label" <<<"$names"; then
            say_quiet "Not on this image, nothing to do: $label."
            continue
        fi
        asked="$asked $label"
        # Either way of naming the job may be the one this simulator takes.
        first=0 second=0
        bounded_call 30 xcrun simctl spawn "$device" launchctl disable "system/$label" || first=$?
        bounded_call 30 xcrun simctl spawn "$device" launchctl disable "user/501/$label" || second=$?
        say_quiet "Asked to stay stopped: $label ($why)."
        if (( first != 0 && second != 0 )); then
            say_quiet "Both ways of disabling $label answered with a failure (exit $first and $second); the list after the restart says whether it stayed stopped."
        fi
    done
    if [[ -z "$asked" ]]; then
        say_quiet "None of its jobs is on this image; it is left as it is."
        return 0
    fi
    say_quiet "Starting it again without them."
    bounded_call 180 xcrun simctl shutdown "$device"
    quiet_boot "$device"
    if ! quiet_jobs "$device"; then
        say_quiet "Its jobs couldn't be listed after the restart, so whether they stayed stopped isn't known."
    else
        for label in $asked; do
            if grep -qxF "running $label" <<<"$QUIET_LISTED"; then
                still="$still $label"
            else
                stopped=$((stopped + 1))
            fi
        done
        [[ -n "$still" ]] && say_quiet "Running all the same:$still."
        total=$(wc -w <<<"$asked" | tr -d ' ')
        say_quiet "After the restart, $stopped of the $total asked to stay stopped are not running."
    fi
    say_quiet "Done in $(( SECONDS - started )) s; $(load_now)."
    return 0
}

# Started in the background by start_quieting, waited for by finish_quieting.
QUIET_PID=""
QUIET_LOG=""
QUIET_UNTIL=0

# start_quieting DEVICE LOG: when wanted, quiets the simulator in the background, writing to LOG.
start_quieting() {
    quiet_simulator_wanted || return 0
    QUIET_LOG=$2
    QUIET_UNTIL=$(( $(date +%s) + QUIET_SECONDS + 30 ))
    quiet_simulator "$1" >"$QUIET_LOG" 2>&1 &
    QUIET_PID=$!
    echo "Quieting the simulator while the app builds (GitHub's runners only; its steps follow the build)."
}

# Waits for the quieting to end, at most until its time is up, says what it did, and goes on
# whatever it did. Stops one still going after its time.
finish_quieting() {
    [[ -n "$QUIET_PID" ]] || return 0
    local waited_from=$SECONDS
    while kill -0 "$QUIET_PID" 2>/dev/null && (( $(date +%s) < QUIET_UNTIL )); do sleep 0.2; done
    if kill -0 "$QUIET_PID" 2>/dev/null; then
        stop_quieting
        echo "Quiet simulator: stopped, still going after its $QUIET_MINUTES min; the tests go on all the same." >>"$QUIET_LOG"
    else
        wait "$QUIET_PID" 2>/dev/null || true
    fi
    QUIET_PID=""
    if (( SECONDS - waited_from > 1 )); then
        echo "Quiet simulator: the tests waited $(( SECONDS - waited_from )) s for it." >>"$QUIET_LOG"
    fi
    cat "$QUIET_LOG" 2>/dev/null || true
}

# Stops the quieting and the calls it is waiting on, if it is still going.
stop_quieting() {
    [[ -n "$QUIET_PID" ]] || return 0
    signal_tree KILL "$QUIET_PID"
    wait "$QUIET_PID" 2>/dev/null || true
}
