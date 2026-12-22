# The test run's watchdog, sourced by tests/run_tests.sh and pinned by
# tests/test-run-guards-test.sh. Written for bash 3.2 (macOS) and Linux.
#
# A test that never ends would hold the run until the job's own limit stops it, with
# nothing to show for it. xcodebuild writes to its log the whole time it works (each file it
# compiles, each test as it starts and ends), so any of these means something hangs:
#   - the log stops growing for STALL_SECONDS, in the build or in the tests;
#   - in the tests (xcodebuild test-without-building, the build already done), no test begins
#     within FIRST_TEST_SECONDS, however much is written (the simulator never started them);
#   - once tests have begun, no test starts or ends for STALL_SECONDS, though the log may keep
#     growing (a test or the simulator writing the same thing over and over).
# A build is never held to when a test begins: it takes as long as it takes while it writes.
# The watchdog also stops a run still going at STALL_DEADLINE, by the clock, so the step ends
# with time left to keep its results. Its limits count only the time the runner ran: a look
# that takes far longer than asked means the runner itself stood still (every process on it
# waited, this watchdog too), which it says, with how much memory was left, and leaves out of
# how long the log was quiet; the deadline counts it, since the hour went by all the same.
# The watchdog then says which tests started and never ended, keeps the stacks of this
# simulator's test host in the results, and stops the run. A run that
# outlives every signal it is sent (a process stuck inside the system) is left behind: the
# watchdog stops waiting for it, so the step still ends and its log is still kept.
#
#   run_watched build|tests <command…>
#                            runs the command with its output in $LOG, watched as a build or
#                            as the tests, and sets WATCHED_STATUS (non-zero when the watchdog
#                            stopped it), STALL_REPORTED, STALL_LEFT_BEHIND and STALL_KIND
#                            (build, log, tests, never-started: no test began, or deadline)
#
# Read from the caller:
#   LOG                the log the command writes, the one watched
#   RESULTS            where stacks are kept
#   DEVICE             the simulator whose test host is sampled ("" for none)
#   STALL_SECONDS      how long a quiet log, or tests that stop moving, mean a hang (default 600)
#   FIRST_TEST_SECONDS how long after the tests' start the first test must begin (default 600)
#   STALL_LOOK_EVERY   seconds between two looks at the log (default 30)
#   STALL_GRACE        seconds each stop signal is given (default 30)
#   STALL_SIGNALS      the signals sent, in order (default "TERM KILL"; a test that stands for a
#                      process KILL can't end leaves KILL out, since no process can ignore it)
#   STALL_DEADLINE     the time (seconds since 1970) by which the run must have ended, or ""
#   STALL_DEADLINE_MINUTES  how many minutes that is from the start of the whole run, for the report
#   STOOD_STILL_SECONDS     how long one look must take to mean the runner stood still (default 120)
#   STALL_CLOCK        the command that says the time in seconds (default "date +%s"; its test
#                      gives one that jumps, as a runner's clock does when it stood still)

STALL_SECONDS="${STALL_SECONDS:-600}"
FIRST_TEST_SECONDS="${FIRST_TEST_SECONDS:-600}"
STALL_LOOK_EVERY="${STALL_LOOK_EVERY:-30}"
STALL_GRACE="${STALL_GRACE:-30}"
STALL_SIGNALS="${STALL_SIGNALS:-TERM KILL}"
STALL_DEADLINE="${STALL_DEADLINE:-}"
STOOD_STILL_SECONDS="${STOOD_STILL_SECONDS:-120}"
STALL_CLOCK="${STALL_CLOCK:-date +%s}"

clock_now() {
    $STALL_CLOCK
}

# A time of day, in UTC as GitHub's log shows it (macOS's date, then Linux's).
clock_text() {
    date -u -r "$1" +%H:%M:%S 2>/dev/null || date -u -d "@$1" +%H:%M:%S 2>/dev/null || echo "$1"
}

# How much memory the runner had left, where it can say: a runner that runs out of memory
# stands still while it swaps.
memory_now() {
    local free swap
    free=$(memory_pressure -Q 2>/dev/null | sed -n 's/.*free percentage: //p' || true)
    swap=$(sysctl -n vm.swapusage 2>/dev/null || true)
    [[ -n "$free" ]] && echo "Memory free on the runner: $free."
    [[ -n "$swap" ]] && echo "Swap: $swap."
    return 0
}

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

report_stall() {
    case "$1" in
        tests) echo "No test started or ended for $(stall_minutes), though the log kept growing, so something hangs. Stopping the run." >&2 ;;
        first) echo "No test began within $(minutes_of "$FIRST_TEST_SECONDS") of the tests' start: the simulator never started the tests. Stopping the run." >&2 ;;
        quiet-before-tests) echo "Nothing new in the test log for $(stall_minutes), and no test had begun: the simulator never started the tests. Stopping the run." >&2 ;;
        build) echo "Nothing new in the build log for $(stall_minutes), so the build hangs. Stopping it." >&2 ;;
        deadline) echo "The run is still going after the ${STALL_DEADLINE_MINUTES:-?} min it is given, so it is stopped while there is time to keep its results." >&2 ;;
        *) echo "Nothing new in the test log for $(stall_minutes), so something hangs. Stopping the run." >&2 ;;
    esac
    echo "Tests that started and never ended:" >&2
    unfinished_tests "$LOG" >&2
    echo "The last lines of the log:" >&2
    tail -n 30 "$LOG" >&2 || true
    memory_now >&2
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
# quiet, still and elapsed count the time the runner ran; the deadline goes by the clock.
watch_for_stall() {
    local phase=$1 run=$2 waiting=$3 last=0 quiet=0 testing=false still=0 elapsed=0
    local size signal why kind before after took ran
    while kill -0 "$run" 2>/dev/null; do
        before=$(clock_now)
        sleep "$STALL_LOOK_EVERY"
        after=$(clock_now)
        took=$((after - before))
        ran=$took
        if (( took >= STOOD_STILL_SECONDS )); then
            ran=$STALL_LOOK_EVERY
            {
                echo "The runner stood still for $(( (took + 30) / 60 )) min (from $(clock_text "$before") to $(clock_text "$after") UTC): every process on it waited, this watchdog too, so a test that seems slow across that time is the runner's, not the test's."
                memory_now
            } >&2
        fi
        elapsed=$((elapsed + ran))
        size=$(wc -c <"$LOG" 2>/dev/null | tr -d ' ' || echo 0)
        if (( size > last )); then
            quiet=0
            if [[ $phase == tests ]] && (( $(lines_in "$last" "$((size - last))" "$test_events") > 0 )); then
                testing=true; still=0
            else
                still=$((still + ran))
            fi
            last=$size
        else
            quiet=$((quiet + ran))
            still=$((still + ran))
        fi
        if [[ -n "$STALL_DEADLINE" ]] && (( after >= STALL_DEADLINE )); then
            why=deadline; kind=deadline
        elif [[ $phase == build ]]; then
            (( quiet >= STALL_SECONDS )) || continue
            why=build; kind=build
        elif [[ $testing == true ]]; then
            if (( quiet >= STALL_SECONDS )); then why=log
            elif (( still >= STALL_SECONDS )); then why=tests
            else continue
            fi
            kind=$why
        else
            if (( quiet >= STALL_SECONDS )); then why=quiet-before-tests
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
    local phase=$1; shift
    "$@" >"$LOG" 2>&1 &
    local run=$!
    watch_for_stall "$phase" "$run" "$$" &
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
