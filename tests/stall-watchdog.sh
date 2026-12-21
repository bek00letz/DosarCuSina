# The test run's watchdog, sourced by tests/run_tests.sh and pinned by
# tests/stall-watchdog-test.sh. Written for bash 3.2 (macOS) and Linux.
#
# A test that never ends would hold the run until the job's own limit stops it, with
# nothing to show for it. xcodebuild writes to its log the whole time it works (each file it
# compiles, each test as it starts and ends), so a log that stops growing for STALL_SECONDS
# means something hangs. The watchdog then says which tests started and never ended, keeps
# the stacks of this simulator's test host in the results, and stops the run. A run that
# outlives every signal it is sent (a process stuck inside the system) is left behind: the
# watchdog stops waiting for it, so the step still ends and its log is still kept.
#
#   run_watched <command…>   runs the command with its output in $LOG, sets WATCHED_STATUS
#                            (non-zero when the watchdog stopped it) and STALL_REPORTED
#
# Read from the caller:
#   LOG                the log the command writes, the one watched
#   RESULTS            where stacks are kept
#   DEVICE             the simulator whose test host is sampled ("" for none)
#   STALL_SECONDS      how long a quiet log means a hang (default 600)
#   STALL_LOOK_EVERY   seconds between two looks at the log (default 30)
#   STALL_GRACE        seconds each stop signal is given (default 30)
#   STALL_SIGNALS      the signals sent, in order (default "TERM KILL"; a test that stands for a
#                      process KILL can't end leaves KILL out, since no process can ignore it)

STALL_SECONDS="${STALL_SECONDS:-600}"
STALL_LOOK_EVERY="${STALL_LOOK_EVERY:-30}"
STALL_GRACE="${STALL_GRACE:-30}"
STALL_SIGNALS="${STALL_SIGNALS:-TERM KILL}"

# Swift Testing's "◇ Test x() started." with no "✔/✘/➜ Test x() passed/failed/skipped" after it.
unfinished_tests() {
    awk '
        /^◇ Test .* started\.$/ { name = $0; sub(/^◇ /, "", name); sub(/ started\.$/, "", name); open[name] = 1; next }
        /^(✔|✘|➜) Test / {
            for (name in open) {
                if (index($0, name " passed") || index($0, name " failed") || index($0, name " skipped")) delete open[name]
            }
        }
        END { found = 0; for (name in open) { print "  " name; found = 1 } if (!found) print "  (none: no test was running)" }
    ' "$1"
}

stall_minutes() {
    echo "$(( (STALL_SECONDS + 59) / 60 )) min"
}

report_stall() {
    echo "Nothing new in the test log for $(stall_minutes), so something hangs. Stopping the run." >&2
    echo "Tests that started and never ended:" >&2
    unfinished_tests "$LOG" >&2
    echo "The last lines of the log:" >&2
    tail -n 30 "$LOG" >&2 || true
    [[ -n "${DEVICE:-}" ]] || return 0
    # Only this run's simulator: its test host runs from that device's own folder.
    local pid
    for pid in $(pgrep -f "$DEVICE/.*DosarCuSina\.app/DosarCuSina" || true); do
        sample "$pid" 5 -file "$RESULTS/hang-stacks-$pid.txt" >/dev/null 2>&1 || continue
        echo "Where the test host (process $pid) is, kept in $RESULTS/hang-stacks-$pid.txt:" >&2
        sed -n '/^Call graph:/,/^Total number in stack/p' "$RESULTS/hang-stacks-$pid.txt" | head -n 150 >&2
    done
}

# Watches $LOG while the run ($1) lives. On a hang: reports, sends each signal with its grace,
# and if the run is still there after the last, tells the waiting script ($2) to stop waiting.
watch_for_stall() {
    local run=$1 waiting=$2 last=-1 quiet=0 size signal
    while kill -0 "$run" 2>/dev/null; do
        sleep "$STALL_LOOK_EVERY"
        size=$(wc -c <"$LOG" 2>/dev/null | tr -d ' ' || echo 0)
        if [[ "$size" == "$last" ]]; then quiet=$((quiet + STALL_LOOK_EVERY)); else quiet=0; last=$size; fi
        (( quiet >= STALL_SECONDS )) || continue
        touch "$STALL_MARK"
        report_stall || true
        for signal in $STALL_SIGNALS; do
            pkill "-$signal" -P "$run" 2>/dev/null || true
            kill "-$signal" "$run" 2>/dev/null || true
            sleep "$STALL_GRACE"
            kill -0 "$run" 2>/dev/null || return 0
        done
        echo "The run didn't stop when asked (process $run); leaving it behind so the step can end." >&2
        touch "$STALL_ABANDONED"
        kill -USR1 "$waiting" 2>/dev/null || true
        return 0
    done
}

run_watched() {
    STALL_MARK="$(mktemp "${TMPDIR:-/tmp}/stall-mark.XXXXXX")"
    STALL_ABANDONED="$STALL_MARK.abandoned"
    rm -f "$STALL_MARK" "$STALL_ABANDONED"
    "$@" >"$LOG" 2>&1 &
    local run=$!
    watch_for_stall "$run" "$$" &
    local watchdog=$!
    # A script's background work doesn't get Ctrl-C or the runner's stop: pass them on.
    trap 'kill "$run" "$watchdog" 2>/dev/null; exit 130' INT TERM
    # The watchdog's word that the run is left behind: wait returns, and the step goes on.
    trap ':' USR1
    wait "$run"
    WATCHED_STATUS=$?
    kill "$watchdog" 2>/dev/null
    pkill -P "$watchdog" 2>/dev/null
    wait "$watchdog" 2>/dev/null
    trap - INT TERM USR1
    STALL_REPORTED=false
    STALL_LEFT_BEHIND=false
    if [[ -f "$STALL_MARK" ]]; then
        STALL_REPORTED=true
        [[ $WATCHED_STATUS -ne 0 ]] || WATCHED_STATUS=1
    fi
    if [[ -f "$STALL_ABANDONED" ]]; then
        STALL_LEFT_BEHIND=true
    fi
    rm -f "$STALL_MARK" "$STALL_ABANDONED"
    return 0
}
