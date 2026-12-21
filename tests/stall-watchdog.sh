# The test run's watchdog, sourced by tests/run_tests.sh and pinned by
# tests/test-run-guards-test.sh. Written for bash 3.2 (macOS) and Linux.
#
# A test that never ends would hold the run until the job's own limit stops it, with
# nothing to show for it. xcodebuild writes to its log the whole time it works (each file it
# compiles, each test as it starts and ends), so any of these means something hangs:
#   - the log stops growing for STALL_SECONDS;
#   - once tests have started, no test starts or ends for STALL_SECONDS, though the log may
#     keep growing (a test or the simulator writing the same thing over and over);
#   - xcodebuild said "Testing started" and no test began within STALL_SECONDS, or no test
#     began within FIRST_TEST_SECONDS of the start at all (the simulator never started them).
# The watchdog then says which tests started and never ended, keeps the stacks of this
# simulator's test host in the results, and stops the run. A run that
# outlives every signal it is sent (a process stuck inside the system) is left behind: the
# watchdog stops waiting for it, so the step still ends and its log is still kept.
#
#   run_watched <command…>   runs the command with its output in $LOG, sets WATCHED_STATUS
#                            (non-zero when the watchdog stopped it), STALL_REPORTED,
#                            STALL_LEFT_BEHIND and STALL_KIND (log, tests, or never-started:
#                            stopped before any test began)
#
# Read from the caller:
#   LOG                the log the command writes, the one watched
#   RESULTS            where stacks are kept
#   DEVICE             the simulator whose test host is sampled ("" for none)
#   STALL_SECONDS      how long a quiet log, or tests that stop moving, mean a hang (default 600)
#   FIRST_TEST_SECONDS how long after the start the first test must begin (default 1200)
#   STALL_LOOK_EVERY   seconds between two looks at the log (default 30)
#   STALL_GRACE        seconds each stop signal is given (default 30)
#   STALL_SIGNALS      the signals sent, in order (default "TERM KILL"; a test that stands for a
#                      process KILL can't end leaves KILL out, since no process can ignore it)

STALL_SECONDS="${STALL_SECONDS:-600}"
FIRST_TEST_SECONDS="${FIRST_TEST_SECONDS:-1200}"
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

minutes_of() {
    echo "$(( ($1 + 59) / 60 )) min"
}

stall_minutes() {
    minutes_of "$STALL_SECONDS"
}

# How many lines of what the log gained match a pattern.
lines_in() {
    local from=$1 count=$2 pattern=$3
    tail -c "+$((from + 1))" "$LOG" 2>/dev/null | head -c "$count" | grep -cE "$pattern" || true
}
# Swift Testing's lines for a test or a suite starting or ending.
test_events='^(◇|✔|✘|➜) (Test|Suite) '
# xcodebuild's line once the build is done and the test runner is being started.
testing_started='^Testing started'

report_stall() {
    case "$1" in
        tests) echo "No test started or ended for $(stall_minutes), though the log kept growing, so something hangs. Stopping the run." >&2 ;;
        ready) echo "Testing started, but no test began within $(stall_minutes): the simulator never started the tests. Stopping the run." >&2 ;;
        first) echo "No test began within $(minutes_of "$FIRST_TEST_SECONDS") of the start: the build or the simulator never got to the tests. Stopping the run." >&2 ;;
        quiet-before-tests) echo "Nothing new in the test log for $(stall_minutes), and no test had begun: the build or the simulator hangs. Stopping the run." >&2 ;;
        *) echo "Nothing new in the test log for $(stall_minutes), so something hangs. Stopping the run." >&2 ;;
    esac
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
    local run=$1 waiting=$2 last=0 quiet=0 testing=false still=0 ready=false since_ready=0 elapsed=0
    local size gained signal why kind
    while kill -0 "$run" 2>/dev/null; do
        sleep "$STALL_LOOK_EVERY"
        elapsed=$((elapsed + STALL_LOOK_EVERY))
        [[ $ready == true ]] && since_ready=$((since_ready + STALL_LOOK_EVERY))
        size=$(wc -c <"$LOG" 2>/dev/null | tr -d ' ' || echo 0)
        if (( size > last )); then
            quiet=0
            gained=$((size - last))
            if (( $(lines_in "$last" "$gained" "$test_events") > 0 )); then testing=true; still=0; else still=$((still + STALL_LOOK_EVERY)); fi
            if [[ $ready == false ]] && (( $(lines_in "$last" "$gained" "$testing_started") > 0 )); then ready=true; fi
            last=$size
        else
            quiet=$((quiet + STALL_LOOK_EVERY))
            still=$((still + STALL_LOOK_EVERY))
        fi
        if [[ $testing == true ]]; then
            if (( quiet >= STALL_SECONDS )); then why=log
            elif (( still >= STALL_SECONDS )); then why=tests
            else continue
            fi
            kind=$why
        else
            if (( quiet >= STALL_SECONDS )); then why=quiet-before-tests
            elif [[ $ready == true ]] && (( since_ready >= STALL_SECONDS )); then why=ready
            elif (( elapsed >= FIRST_TEST_SECONDS )); then why=first
            else continue
            fi
            kind=never-started
        fi
        echo "$kind" >"$STALL_MARK"
        report_stall "$why" || true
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
    STALL_KIND=""
    if [[ -f "$STALL_MARK" ]]; then
        STALL_REPORTED=true
        STALL_KIND=$(cat "$STALL_MARK")
        [[ $WATCHED_STATUS -ne 0 ]] || WATCHED_STATUS=1
    fi
    if [[ -f "$STALL_ABANDONED" ]]; then
        STALL_LEFT_BEHIND=true
    fi
    rm -f "$STALL_MARK" "$STALL_ABANDONED"
    return 0
}
