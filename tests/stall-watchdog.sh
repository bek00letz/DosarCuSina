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
# with time left to keep its results. Its limits count only the time the watchdog could look: a
# look that takes far longer than asked means the watchdog was held up (it can't tell whether
# the tests were too), which it says, with how much memory was left, and leaves out of how long
# the log was quiet; the deadline counts it, since the hour went by all the same.
# The watchdog then says which tests started and never ended, keeps the stacks of this
# simulator's test host in the results, and stops the run. That report is given
# REPORT_SECONDS and no more: on a runner that crawls, finding and sampling a stuck test host
# can take longer than the job has left, so the report is cut short and the run is stopped
# all the same. The deadline is kept by a timer of its own, apart from the watch over the log,
# so nothing the watch does can hold it up. A run is stopped with everything it started
# (xcodebuild's own diagnostics collection included). A run that
# outlives every signal it is sent (a process stuck inside the system) is left behind: the
# watchdog stops waiting for it, so the step still ends and its log is still kept.
# A test that runs for SLOW_TEST_SECONDS, though nothing hangs, has the test host sampled once,
# its call graph written to the log beside the test's name, so a stall that comes and goes
# shows where it waits on a run that passes too. That has a timer of its own, so it never holds
# up the watch or a stop; at most SLOW_SAMPLES_MOST a run, each cut short after
# SLOW_SAMPLE_SECONDS; it ends with the run and never changes its result.
# The simulator's own log of the test host and of Spotlight's indexer (searchd), the last
# SIM_LOG_MINUTES of it, is kept in the results beside each such sample, for a test that hit its
# time allowance ("Time limit was exceeded") and for a hang before the stop: what a stack can't
# show, which of the system's services the test host was waiting for. Each is given
# SIM_LOG_SECONDS and SIM_LOG_KB at most, SIM_LOGS_MOST a run, and runs where nothing waits for
# it (the slow tests' timer, or the report, which is cut short all the same). It holds only
# those two processes' lines: the runner's paths and the tests' placeholder data.
# While the tests run, how busy the runner is (its load average) is written to the log as it
# happens, with how long the run has gone: once the simulator has booted, when the first test
# begins, and every PACE_EVERY seconds (pace_line, which the script also calls when the build
# ends). It only writes: a reading that fails or hangs is left out, and it ends with the run.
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
#   REPORT_SECONDS     the most seconds the report before a stop is given (default 45)
#   STALL_SIGNALS      the signals sent, in order (default "TERM KILL"; a test that stands for a
#                      process KILL can't end leaves KILL out, since no process can ignore it)
#   STALL_WAKE         the signal that wakes the waiting script at once when its run is left
#                      behind (default USR1; a test that stands for a wake-up lost on the way
#                      sends WINCH, which nothing traps: the script still goes on within a second)
#   STALL_DEADLINE     the time (seconds since 1970) by which the run must have ended, or ""
#   STALL_DEADLINE_MINUTES  how many minutes that is from the start of the whole run, for the report
#   STOOD_STILL_SECONDS     how long one look must take to mean the watchdog was held up (default 120)
#   STALL_CLOCK        the command that says the time in seconds (default "date +%s"; its test
#                      gives one that jumps, as it does when the watchdog was held up)
#   SLOW_TEST_SECONDS  how long a test runs before the test host is sampled (default 20)
#   SLOW_LOOK_EVERY    seconds between two looks for a slow test (default 5)
#   SLOW_SAMPLES_MOST  the most samples of slow tests a run takes (default 3)
#   SLOW_SAMPLE_SECONDS  the most seconds one sample is given (default 20)
#   SIM_LOG_MINUTES    how far back the simulator's log is kept (default 4: a test's 3 minutes and one)
#   SIM_LOG_SECONDS    the most seconds keeping one is given (default 30)
#   SIM_LOG_KB         the most kilobytes one keeps (default 8192)
#   SIM_LOGS_MOST      the most a run keeps, one of them only for a stop (default 4)
#   PACE_START         when the whole run started (seconds since 1970; default: when this is read)
#   PACE_EVERY         seconds between two lines on the runner's load while the tests run (default 300)
#   PACE_LOOK_EVERY    seconds between two looks for the simulator's boot and the first test (default 15)
#   PACE_ASK_SECONDS   the most seconds one question to the simulator is given (default 20)

STALL_SECONDS="${STALL_SECONDS:-600}"
FIRST_TEST_SECONDS="${FIRST_TEST_SECONDS:-600}"
STALL_LOOK_EVERY="${STALL_LOOK_EVERY:-30}"
STALL_GRACE="${STALL_GRACE:-30}"
REPORT_SECONDS="${REPORT_SECONDS:-45}"
STALL_SIGNALS="${STALL_SIGNALS:-TERM KILL}"
STALL_WAKE="${STALL_WAKE:-USR1}"
STALL_DEADLINE="${STALL_DEADLINE:-}"
STOOD_STILL_SECONDS="${STOOD_STILL_SECONDS:-120}"
STALL_CLOCK="${STALL_CLOCK:-date +%s}"
SLOW_TEST_SECONDS="${SLOW_TEST_SECONDS:-20}"
SLOW_LOOK_EVERY="${SLOW_LOOK_EVERY:-5}"
SLOW_SAMPLES_MOST="${SLOW_SAMPLES_MOST:-3}"
SLOW_SAMPLE_SECONDS="${SLOW_SAMPLE_SECONDS:-20}"
SIM_LOG_MINUTES="${SIM_LOG_MINUTES:-4}"
SIM_LOG_SECONDS="${SIM_LOG_SECONDS:-30}"
SIM_LOG_KB="${SIM_LOG_KB:-8192}"
SIM_LOGS_MOST="${SIM_LOGS_MOST:-4}"
PACE_START="${PACE_START:-$(date +%s)}"
PACE_EVERY="${PACE_EVERY:-300}"
PACE_LOOK_EVERY="${PACE_LOOK_EVERY:-15}"
PACE_ASK_SECONDS="${PACE_ASK_SECONDS:-20}"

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

# How busy the runner is, in a few words: its load average over 1, 5 and 15 minutes (macOS's,
# then Linux's), against its cores. Never fails: what can't be read is said to be unknown.
load_now() {
    local load cores
    load=$(sysctl -n vm.loadavg 2>/dev/null | tr -d '{}' || true)
    [[ -n "$load" ]] || load=$(cut -d ' ' -f 1-3 /proc/loadavg 2>/dev/null || true)
    cores=$(sysctl -n hw.ncpu 2>/dev/null || nproc 2>/dev/null || true)
    # shellcheck disable=SC2086 # the three numbers, apart
    set -- $load
    if (( $# >= 3 )); then
        echo "load $1 over the last minute, $2 over 5 min, $3 over 15 min${cores:+, on $cores cores}"
    else
        echo "load unknown"
    fi
}

# One line on the runner's load, as it happens, with how long the run has gone and what just
# happened ($1). Only writes.
pace_line() {
    local gone=$(( $(date +%s) - PACE_START ))
    echo "Pace, $((gone / 60)) min $((gone % 60)) s into the run: $(load_now). $1" >&2 || true
}

# While the tests ($1) run: a line on the runner's load once the simulator ($DEVICE) shows as
# booted, when the first test begins, and every PACE_EVERY seconds. The simulator is asked apart
# from the rest, PACE_ASK_SECONDS at most a time: on a runner that crawls an answer can take
# minutes, and one that doesn't come counts as not booted yet.
print_pace() {
    local run=$1 booted=false began=false next=$((SECONDS + PACE_EVERY)) asker="" asked=0
    local answer="$STALL_MARK.booted"
    [[ -n "${DEVICE:-}" ]] || booted=true
    while kill -0 "$run" 2>/dev/null; do
        if [[ $booted == false && -n "$asker" ]]; then
            if ! kill -0 "$asker" 2>/dev/null; then
                wait "$asker" 2>/dev/null || true
                asker=""
                if grep -qF "$DEVICE" "$answer" 2>/dev/null; then
                    booted=true
                    pace_line "The simulator has booted."
                fi
            elif (( SECONDS - asked >= PACE_ASK_SECONDS )); then
                signal_tree KILL "$asker"
                wait "$asker" 2>/dev/null || true
                asker=""
            fi
        fi
        if [[ $booted == false && -z "$asker" ]]; then
            xcrun simctl list devices booted >"$answer" 2>/dev/null &
            asker=$!
            asked=$SECONDS
        fi
        # grep reads all of it: one that stopped at the first match would cut the reader short,
        # and with pipefail a long log would never count as begun.
        if [[ $began == false ]] && (( $(awk "$swift_testing_marks $swift_testing_events" "$LOG" 2>/dev/null | grep -c '^start' || true) > 0 )); then
            began=true
            pace_line "The first test began."
        fi
        if (( SECONDS >= next )); then
            next=$((next + PACE_EVERY))
            if [[ $began == true ]]; then pace_line "The tests are running."; else pace_line "No test has begun yet."; fi
        fi
        sleep "$PACE_LOOK_EVERY"
    done
    # A question still out when the run ended goes with it.
    [[ -z "$asker" ]] || signal_tree KILL "$asker"
}

# Reads Swift Testing's lines as events, one a line: "start<TAB>Test x()", "end<TAB>Test x()",
# "run" (a test run starts: a test host that started again after a time-out never ends what it
# was running), and "moved" for any other line that says the tests moved on (a suite, a test
# case). The one reader of those lines, for the watch, the report and the sampler. It finds a
# mark anywhere in a line (output glued before it), with or without the zero-width space Swift
# Testing puts before some, and reads a test with arguments ("Test x(a:) with 3 test cases
# passed after…") as the test; a test case ("◇ Test case passing…") is no test to wait for.
# shellcheck disable=SC2016 # awk's own dollars
swift_testing_events='
    function verdict(rest, kind,    name, after, stop, n, i, ends, at) {
        if (rest ~ /^"/) {
            # A display name, in quotes: it ends at the quote before what is said of it.
            stop = 0
            n = split("\" started.|\" passed after|\" failed after|\" skipped|\" with |\" recorded ", ends, "|")
            for (i = 1; i <= n; i++) if ((at = index(rest, ends[i])) && (!stop || at < stop)) stop = at
            if (!stop) return
            name = substr(rest, 1, stop); after = substr(rest, stop + 1)
        } else {
            # A function, with its labels: no space in it.
            stop = index(rest, " "); if (!stop) return
            name = substr(rest, 1, stop - 1); after = substr(rest, stop)
        }
        sub(/^ with [0-9]+ test cases?/, "", after)
        if (kind == "◇" && after ~ /^ started\./) print "start\tTest " name
        else if (kind != "◇" && after ~ /^ (passed after|failed after|skipped)/) print "end\tTest " name
        else if (after !~ /^ recorded /) print "moved"
    }
    {
        line = $0
        while (1) {
            first = 0
            for (k = 1; k <= 4; k++) {
                at = index(line, marks[k] " ")
                if (at && (!first || at < first)) { first = at; mark = marks[k] }
            }
            if (!first) break
            rest = substr(line, first + length(mark) + 1)
            line = rest
            if (rest ~ /^Suite /) { print "moved"; continue }
            if (rest !~ /^Test /) continue
            rest = substr(rest, 6)
            if (rest ~ /^run started\./) { print "run"; continue }
            if (rest ~ /^run /) continue
            if (rest ~ /^case /) { print "moved"; continue }
            verdict(rest, mark)
        }
    }
'
# The marks, set apart so awk reads them as text: ◇ ✔ ✘ ➜.
swift_testing_marks='BEGIN { marks[1] = "◇"; marks[2] = "✔"; marks[3] = "✘"; marks[4] = "➜" }'

# The tests that started and haven't ended since the test run (or the host) last started, one
# a line, as "  Test x()".
unfinished_tests() {
    awk "$swift_testing_marks $swift_testing_events" "$1" | awk -F '\t' '
        $1 == "run" { for (name in open) delete open[name]; n = 0; next }
        $1 == "start" { if (!($2 in open)) order[++n] = $2; open[$2] = 1; next }
        $1 == "end" { delete open[$2] }
        END { found = 0; for (i = 1; i <= n; i++) if (order[i] in open) { print "  " order[i]; found = 1; delete open[order[i]] } if (!found) print "  (none: no test was running)" }
    '
}

minutes_of() {
    echo "$(( ($1 + 59) / 60 )) min"
}

stall_minutes() {
    minutes_of "$STALL_SECONDS"
}

# How many times what the log gained says the tests moved: a test, a test case or a suite
# starting or ending, or the test run starting.
test_events_in() {
    local from=$1 count=$2
    tail -c "+$((from + 1))" "$LOG" 2>/dev/null | head -c "$count" | awk "$swift_testing_marks $swift_testing_events" | grep -c . || true
}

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
    local pid
    for pid in $(test_hosts); do
        sample "$pid" 5 -file "$RESULTS/hang-stacks-$pid.txt" >/dev/null 2>&1 || continue
        echo "Where the test host (process $pid) is, kept in $RESULTS/hang-stacks-$pid.txt:" >&2
        call_graph "$RESULTS/hang-stacks-$pid.txt" >&2
    done
    keep_simulator_log stopped "The run was stopped: $1"
}

# This run's test hosts: only this run's simulator, whose test host runs from that device's own
# folder.
test_hosts() {
    pgrep -f "$DEVICE/.*DosarCuSina\.app/DosarCuSina" || true
}

# A sample's call graph, without its header or the list of binaries, at most 150 lines.
call_graph() {
    awk '/^Call graph:/ { on = 1 } /^(Total number in stack|Sort by top of stack|Binary Images:)/ { exit } on' "$1" | head -n 150 | cut -c1-200
}

# Keeps the simulator's log of the last SIM_LOG_MINUTES for the test host and searchd in
# $RESULTS/simulator-log-$1.txt, saying why ($2): SIM_LOG_KB at most, cut short after
# SIM_LOG_SECONDS by the clock, at most SIM_LOGS_MOST a run (counted by the files kept), the last
# of them kept for a stop ("stopped"), so slow tests and time limits never leave a stop none.
keep_simulator_log() {
    local name=$1 why=$2 file="$RESULTS/simulator-log-$1.txt" reader ends kept most=$((SIM_LOGS_MOST - 1))
    [[ -n "${DEVICE:-}" ]] || return 0
    [[ $name != stopped ]] || most=$SIM_LOGS_MOST
    kept=$(find "$RESULTS" -maxdepth 1 -name 'simulator-log-*.txt' 2>/dev/null | grep -c . || true)
    (( kept < most )) || return 0
    # One process holds the whole pipe, so stopping it and what it started stops every part.
    {
        {
            echo "# $why. The simulator's log of the last $SIM_LOG_MINUTES min, the test host and searchd only."
            xcrun simctl spawn "$DEVICE" log show --last "${SIM_LOG_MINUTES}m" --style compact \
                --predicate 'process == "DosarCuSina" OR process == "searchd"' 2>/dev/null
        } | head -c $((SIM_LOG_KB * 1024)) >"$file"
    } &
    reader=$!
    ends=$((SECONDS + SIM_LOG_SECONDS))
    while kill -0 "$reader" 2>/dev/null && (( SECONDS < ends )); do sleep 1; done
    if kill -0 "$reader" 2>/dev/null; then
        signal_tree KILL "$reader"
        echo "Keeping the simulator's log took longer than ${SIM_LOG_SECONDS} s; kept what came, in $file." >&2
    else
        echo "The simulator's log of the test host and searchd is kept in $file." >&2
    fi
    wait "$reader" 2>/dev/null || true
}

# Every SLOW_LOOK_EVERY seconds while the run ($1) lives: a test that has run SLOW_TEST_SECONDS
# since it was first seen running has the test host sampled, once a test and at most
# SLOW_SAMPLES_MOST times, each sample cut short after SLOW_SAMPLE_SECONDS by the clock. Tests
# running side by side share one sample. The simulator's log is kept beside each sample, and
# whenever the log gains a test that hit its time allowance.
sample_slow_tests() {
    local run=$1 seen="$STALL_MARK.running" taken=0 read=0 size limit now name since slow file pid sampler ends
    : >"$seen"
    while kill -0 "$run" 2>/dev/null; do
        sleep "$SLOW_LOOK_EVERY"
        # Only what the log gained since the last look is read: a log can grow to gigabytes.
        size=$(wc -c <"$LOG" 2>/dev/null | tr -d ' ' || echo 0)
        if (( size > read )); then
            limit=$(tail -c "+$((read + 1))" "$LOG" 2>/dev/null | head -c $((size - read)) | grep -m 1 'Time limit was exceeded' | cut -c1-200 || true)
            read=$size
            [[ -z "$limit" ]] || keep_simulator_log "limit-$size" "A test hit its time allowance: $limit"
        fi
        (( taken < SLOW_SAMPLES_MOST )) || continue
        now=$SECONDS
        # Each running test, with when it was first seen running: "seconds<TAB>name". Only the
        # tests running now can be slow.
        unfinished_tests "$LOG" | sed 's/^  //' | { grep -v '^(none' || true; } >"$seen.now"
        while IFS= read -r name; do
            since=$(awk -F '\t' -v n="$name" '$2 == n { print $1; exit }' "$seen")
            [[ -n "$since" ]] || printf '%s\t%s\n' "$now" "$name" >>"$seen"
        done <"$seen.now"
        # The slow ones on one line, longest running first, five at most and how many more.
        slow=$(awk -F '\t' -v now="$now" -v most="$SLOW_TEST_SECONDS" 'FILENAME == ARGV[1] { running[$0] = 1; next } running[$2] && $3 != "sampled" && now - $1 >= most { print now - $1 "\t" $2 }' "$seen.now" "$seen" \
            | sort -t "$(printf '\t')" -k1,1nr | awk -F '\t' 'NR <= 5 { line = line (NR > 1 ? ", " : "") $2 " (" $1 " s)" } END { if (NR > 5) line = line " and " NR - 5 " more"; if (NR) print line }')
        [[ -n "$slow" ]] || continue
        # Each of them is sampled once, whatever the sample gives.
        awk -F '\t' -v now="$now" -v most="$SLOW_TEST_SECONDS" 'BEGIN { OFS = "\t" } FILENAME == ARGV[1] { running[$0] = 1; next } running[$2] && $3 != "sampled" && now - $1 >= most { $3 = "sampled" } { print }' "$seen.now" "$seen" >"$seen.next" && mv "$seen.next" "$seen"
        taken=$((taken + 1))
        for pid in $(test_hosts); do
            file="$STALL_MARK.slow-$pid-$taken.txt"
            sample "$pid" 3 -file "$file" >/dev/null 2>&1 &
            sampler=$!
            ends=$((SECONDS + SLOW_SAMPLE_SECONDS))
            while kill -0 "$sampler" 2>/dev/null && (( SECONDS < ends )); do sleep 1; done
            if kill -0 "$sampler" 2>/dev/null; then
                signal_tree KILL "$sampler"
                echo "Running long: $slow. Sampling the test host took longer than ${SLOW_SAMPLE_SECONDS} s; going on without it." >&2
                continue
            fi
            {
                echo "Running long: $slow. Where the test host (process $pid) is:"
                call_graph "$file"
            } >&2
            rm -f "$file"
        done
        keep_simulator_log "slow-$taken" "Running long: $slow"
    done
}

# A process and everything it started, the process first, one id a line. Found before any
# signal: once a process is gone, what it started belongs to no one and can't be found from it.
process_tree() {
    local child
    echo "$1"
    for child in $(pgrep -P "$1" 2>/dev/null || true); do process_tree "$child"; done
}

# Sends a signal to a process and everything it started, so it stops whatever it is doing.
signal_tree() {
    local signal=$1 pid
    for pid in $(process_tree "$2"); do kill "-$signal" "$pid" 2>/dev/null || true; done
}

# Writes why the run is stopped ($1), given REPORT_SECONDS: what can take long on a runner that
# crawls (looking for the test host, sampling it, reading a long log) is cut short then, and
# the stop goes on without the rest.
report_within_time() {
    report_stall "$1" &
    # Counted by the clock, not by looks: on a runner that crawls, a second's sleep lasts longer.
    local reporter=$! ends=$((SECONDS + REPORT_SECONDS))
    while kill -0 "$reporter" 2>/dev/null && (( SECONDS < ends )); do
        sleep 1
    done
    if kill -0 "$reporter" 2>/dev/null; then
        signal_tree KILL "$reporter"
        echo "The report took longer than ${REPORT_SECONDS} s, so the run is stopped without the rest of it." >&2
    fi
    wait "$reporter" 2>/dev/null || true
}

# Stops the run ($1), saying why ($3) once: the first to stop it marks why and reports; the
# deadline, coming after, stops it again without a second report. Each signal is sent with its
# grace to the run and everything it started, found before the first: a process of it that
# outlived a signal its run didn't is still sent the next, and once the run is gone, whatever
# is left of it is killed. A run still there after the last signal is left behind, and the
# waiting script ($2) is told to stop waiting.
stop_run() {
    local run=$1 waiting=$2 why=$3 kind=$4 signal tree pid
    # The watch and the deadline may both come at once: making the folder is the one that can't.
    if mkdir "$STALL_MARK.first" 2>/dev/null; then
        echo "$kind" >"$STALL_MARK"
        report_within_time "$why" || true
    fi
    tree=$(process_tree "$run")
    for signal in $STALL_SIGNALS; do
        # What the run started since the last look is stopped too.
        tree=$(printf '%s\n%s\n' "$tree" "$(process_tree "$run")" | awk 'NF && !seen[$0]++')
        # The waiting script reads it too: once the run has gone, it kills what is left at once.
        echo "$tree" >>"$STALL_MARK.tree"
        for pid in $tree; do kill "-$signal" "$pid" 2>/dev/null || true; done
        sleep "$STALL_GRACE"
        if ! kill -0 "$run" 2>/dev/null; then
            for pid in $tree; do kill -KILL "$pid" 2>/dev/null || true; done
            return 0
        fi
    done
    echo "The run didn't stop when asked (process $run); leaving it behind so the step can end." >&2
    # The file is the word; the signal only wakes the waiting script sooner.
    touch "$STALL_ABANDONED"
    kill "-$STALL_WAKE" "$waiting" 2>/dev/null || true
}

# Keeps the run's deadline (STALL_DEADLINE, by the clock) apart from the watch over the log:
# at the deadline the run ($1) is stopped, whatever else is happening.
keep_deadline() {
    local run=$1 waiting=$2
    while kill -0 "$run" 2>/dev/null; do
        if (( $(clock_now) >= STALL_DEADLINE )); then
            stop_run "$run" "$waiting" deadline deadline
            return 0
        fi
        sleep "$STALL_LOOK_EVERY"
    done
}

# Watches $LOG while the run ($1) lives. On a hang: reports, sends each signal with its grace,
# and if the run is still there after the last, tells the waiting script ($2) to stop waiting.
# quiet, still and elapsed count the time the runner ran.
watch_for_stall() {
    local phase=$1 run=$2 waiting=$3 last=0 quiet=0 testing=false still=0 elapsed=0
    local size why kind before after took ran
    while kill -0 "$run" 2>/dev/null; do
        before=$(clock_now)
        sleep "$STALL_LOOK_EVERY"
        after=$(clock_now)
        took=$((after - before))
        ran=$took
        if (( took >= STOOD_STILL_SECONDS )); then
            ran=$STALL_LOOK_EVERY
            {
                echo "The watchdog was held up for $(( (took + 30) / 60 )) min (from $(clock_text "$before") to $(clock_text "$after") UTC): it couldn't look at the log meanwhile, so that time isn't counted as the log being quiet. Whether the tests were held up too, the test log's own times say."
                memory_now
            } >&2
        fi
        elapsed=$((elapsed + ran))
        size=$(wc -c <"$LOG" 2>/dev/null | tr -d ' ' || echo 0)
        if (( size > last )); then
            quiet=0
            if [[ $phase == tests ]] && (( $(test_events_in "$last" "$((size - last))") > 0 )); then
                testing=true; still=0
            else
                still=$((still + ran))
            fi
            last=$size
        else
            quiet=$((quiet + ran))
            still=$((still + ran))
        fi
        if [[ $phase == build ]]; then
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
        stop_run "$run" "$waiting" "$why" "$kind"
        return 0
    done
}

run_watched() {
    STALL_MARK="$(mktemp "${TMPDIR:-/tmp}/stall-mark.XXXXXX")"
    STALL_ABANDONED="$STALL_MARK.abandoned"
    rm -f "$STALL_ABANDONED"
    rmdir "$STALL_MARK.first" 2>/dev/null || true
    : >"$STALL_MARK"
    local phase=$1; shift
    "$@" >"$LOG" 2>&1 &
    local run=$!
    watch_for_stall "$phase" "$run" "$$" &
    local watchdog=$! deadline="" sampler="" pacer="" pid
    if [[ -n "$STALL_DEADLINE" ]]; then
        keep_deadline "$run" "$$" &
        deadline=$!
    fi
    if [[ $phase == tests && -n "${DEVICE:-}" ]]; then
        sample_slow_tests "$run" &
        sampler=$!
    fi
    if [[ $phase == tests ]]; then
        print_pace "$run" &
        pacer=$!
    fi
    # A script's background work doesn't get Ctrl-C or the runner's stop: pass them on.
    trap 'signal_tree KILL "$run"; signal_tree KILL "$watchdog"; [[ -z "$deadline" ]] || signal_tree KILL "$deadline"; [[ -z "$sampler" ]] || signal_tree KILL "$sampler"; [[ -z "$pacer" ]] || signal_tree KILL "$pacer"; exit 130' INT TERM
    # Waits for the run to end or for the watchdog's word that it is left behind
    # ($STALL_ABANDONED), looking every second: going on never hangs on one signal arriving
    # while wait can't take it, as a shell's wait may miss one. The watchdog's signal only
    # wakes it sooner.
    trap ':' USR1
    WATCHED_STATUS=""
    while kill -0 "$run" 2>/dev/null && [[ ! -f "$STALL_ABANDONED" ]]; do
        sleep 1 &
        wait "$!" 2>/dev/null || true
    done
    if [[ -f "$STALL_ABANDONED" ]] && kill -0 "$run" 2>/dev/null; then
        WATCHED_STATUS=1
    else
        wait "$run"
        WATCHED_STATUS=$?
    fi
    # What a stop found the run had started and outlived it (a process that ignores TERM) goes
    # with it: the watch that would have killed it next ends here. A run left behind is left
    # with what it started.
    if [[ -s "$STALL_MARK.tree" ]] && ! kill -0 "$run" 2>/dev/null; then
        for pid in $(sort -u "$STALL_MARK.tree"); do kill -KILL "$pid" 2>/dev/null || true; done
    fi
    # Whatever the watch, the deadline and the pace were doing (a report, a sample, a question
    # to the simulator) ends with the run.
    signal_tree KILL "$watchdog"
    [[ -z "$deadline" ]] || signal_tree KILL "$deadline"
    [[ -z "$sampler" ]] || signal_tree KILL "$sampler"
    [[ -z "$pacer" ]] || signal_tree KILL "$pacer"
    wait "$watchdog" 2>/dev/null
    [[ -z "$deadline" ]] || wait "$deadline" 2>/dev/null
    [[ -z "$sampler" ]] || wait "$sampler" 2>/dev/null
    [[ -z "$pacer" ]] || wait "$pacer" 2>/dev/null
    trap - INT TERM USR1
    STALL_REPORTED=false
    STALL_LEFT_BEHIND=false
    STALL_KIND=""
    if [[ -s "$STALL_MARK" ]]; then
        STALL_REPORTED=true
        STALL_KIND=$(cat "$STALL_MARK")
        [[ $WATCHED_STATUS -ne 0 ]] || WATCHED_STATUS=1
    fi
    if [[ -f "$STALL_ABANDONED" ]]; then
        STALL_LEFT_BEHIND=true
    fi
    rm -f "$STALL_MARK" "$STALL_ABANDONED" "$STALL_MARK.tree" "$STALL_MARK.running" "$STALL_MARK.running.next" "$STALL_MARK.running.now" "$STALL_MARK.booted" "$STALL_MARK".slow-*
    rmdir "$STALL_MARK.first" 2>/dev/null || true
    return 0
}
