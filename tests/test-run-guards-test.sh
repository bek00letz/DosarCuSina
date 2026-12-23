#!/usr/bin/env bash
# Pins what guards the iPhone test run on GitHub, with made-up runs in seconds instead of
# minutes. The watchdog (tests/stall-watchdog.sh):
#   - a run that ends by itself, or fails by itself, is left alone, and so is a build that
#     writes for longer than the tests' first test is given;
#   - a run whose log stops growing is stopped, failing, with the test that never ended named;
#     so is a build whose log stops growing;
#   - so is one whose log keeps growing while no test starts or ends;
#   - so are tests that never begin, however much they write, or that go quiet before one
#     begins, saying the simulator never started them;
#   - a run that outlives every signal it is sent is left behind, and the script that waits
#     for it goes on at once, failing, so the step ends and its log is kept, even when the
#     signal that wakes it is lost;
#   - a run still going at its deadline is stopped, though its tests keep moving;
#   - Swift Testing's lines are read as they are written: a test with arguments, the
#     zero-width space before some marks, a mark glued after other output, a test case (no test
#     to wait for), an issue recorded before the verdict, and a test host that started again;
#   - a test that runs long, though nothing hangs, has the test host sampled once, its call
#     graph in the log, at most three times a run, and the run still passes; a quick one isn't
#     sampled; a sample that never answers delays neither the run nor its stop;
#   - the simulator's log of the test host and searchd is kept in the results beside each
#     sample and for each test that hit its time allowance, cut to its size and its time, at
#     most so many a run; one that never comes delays neither the run nor its stop;
#   - a report that never ends (finding or sampling a stuck test host, on a runner that crawls)
#     is cut short and the run stopped all the same, by the watch and by the deadline alike,
#     and a run is stopped with everything it started;
#   - a watchdog held up between two looks (its clock jumps) says so, with that time left out
#     of how long the log was quiet, and counted toward the deadline;
#   - while the tests run, the runner's load is written as it happens, one line each, once the
#     simulator has booted, when the first test begins and at each interval; a reading that
#     fails, or a simulator that never answers, holds up neither those lines nor the run, and
#     the lines end with the run however it ends: it passes, fails, is stopped, or is cancelled.
# The test script (tests/run_tests.sh), with a stand-in xcodebuild and xcrun: a long build, then
# tests, passes; tests that never began are tried once more with the simulator started afresh,
# without building again, only once, and only when the run has time left for it; each test is given its time allowance, the run its
# deadline from RUN_MINUTES, the slowest tests are listed, and the build's end is said with the
# runner's load.
# Quieting the simulator (tests/quiet-simulator.sh), with a stand-in simulator: on GitHub's
# runners, while the app builds, the jobs on its list that the simulator has are kept from
# starting, one it doesn't have is said and skipped, the simulator is started again, and the
# tests begin only once that is done; a job near the top of a long list is found; whether a job
# stayed stopped is read from the list after the restart, never from launchctl's answer, and a
# refused disable is said and restarted all the same; a list of its jobs that doesn't come,
# before the restart or after it, is said as such; on a person's Mac nothing is changed; a simulator that never answers holds up neither the build
# nor the tests, and nothing asked of it outlives them.
# Keeping the results small (tests/keep-results-small.sh): a huge log keeps its start and its
# end, a huge result bundle is left out with a note, and small ones are kept as they are.
#
#   tests/test-run-guards-test.sh
#
# The architecture check's job runs it on every pull request. Written for bash 3.2 (macOS)
# and Linux.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# One run in a process of its own, since the watchdog signals the process that waits.
if [[ "${1:-}" == --scenario ]]; then
    shift
    LOG="$1"; shift
    RESULTS="$LOG.results"
    mkdir -p "$RESULTS"
    DEVICE="${FAKE_DEVICE:-}"
    STALL_SECONDS="${SCENARIO_STALL_SECONDS:-2}"
    SLOW_LOOK_EVERY="${SLOW_LOOK_EVERY:-1}"
    SLOW_SAMPLE_SECONDS=2
    SIM_LOG_SECONDS="${SIM_LOG_SECONDS:-2}"
    REPORT_SECONDS="${REPORT_SECONDS:-2}"
    STALL_LOOK_EVERY=1
    STALL_GRACE=1
    FIRST_TEST_SECONDS="${FIRST_TEST_SECONDS:-8}"
    PACE_LOOK_EVERY=1
    PACE_EVERY="${PACE_EVERY:-600}"
    # shellcheck source=tests/stall-watchdog.sh
    source "$REPO_ROOT/tests/stall-watchdog.sh"
    started=$SECONDS
    set +e
    run_watched "${PHASE:-tests}" "$@"
    set -e
    echo "status=$WATCHED_STATUS reported=$STALL_REPORTED left=$STALL_LEFT_BEHIND kind=$STALL_KIND seconds=$((SECONDS - started))"
    exit 0
fi

work="$(mktemp -d "${TMPDIR:-/tmp}/test-run-guards-test.XXXXXX")"
marker="test-run-guards-test-$$"
cleanup() {
    pkill -KILL -f "$marker" 2>/dev/null || true
    pkill -KILL -f "$work/fake-bin" 2>/dev/null || true
    pkill -KILL -f "$work/hang-bin" 2>/dev/null || true
    pkill -KILL -f "$work/pace-stuck-bin" 2>/dev/null || true
    pkill -KILL -f "$work/simlog-stuck-bin" 2>/dev/null || true
    pkill -KILL -f "$work/FAKE-DEVICE" 2>/dev/null || true
    pkill -KILL -f "$work/quiet-stuck-bin" 2>/dev/null || true
    pkill -KILL -f "$work/quiet-bin" 2>/dev/null || true
    rm -rf "$work"
}
trap cleanup EXIT

failures=0
check() {
    local name=$1 expected=$2 actual=$3
    if [[ "$actual" == *"$expected"* ]]; then
        echo "  ✔ $name"
    else
        echo "  ✘ $name: expected “$expected”, got “$actual”" >&2
        failures=$((failures + 1))
    fi
}
seconds_of() { sed -n 's/.*seconds=\([0-9]*\).*/\1/p' <<<"$1"; }
fails() {
    local status
    status=$(sed -n 's/.*status=\([0-9]*\).*/\1/p' <<<"$1")
    if [[ -n "$status" && "$status" != 0 ]]; then echo "  ✔ fails (status $status)"; else echo "  ✘ fails: status ${status:-?}" >&2; failures=$((failures + 1)); fi
}
within() {
    local name=$1 most=$2 taken=$3 unit=${4:-s}
    if [[ -n "$taken" ]] && (( taken <= most )); then
        echo "  ✔ $name ($taken $unit)"
    else
        echo "  ✘ $name: ${taken:-?} $unit, at most $most $unit" >&2
        failures=$((failures + 1))
    fi
}
# Runs one scenario and prints its line. A watchdog that waits forever would hold this test
# too, so each scenario gets 60 s and then counts as never having ended. Each bound on how long
# one takes is 25 s: well over what it takes on a slow runner, well under what the behaviour it
# guards against would take (never ending, or a 45 s report).
# Runs a command in the background for at most $1 seconds; prints "never ended" when it had to
# be stopped, so a guard that waits forever fails this test instead of holding it.
bounded() {
    local most=$1; shift
    "$@" &
    local run=$! waited=0
    while kill -0 "$run" 2>/dev/null && (( waited < most )); do sleep 1; waited=$((waited + 1)); done
    if kill -0 "$run" 2>/dev/null; then
        pkill -KILL -P "$run" 2>/dev/null || true
        kill -KILL "$run" 2>/dev/null || true
        echo "never ended"
        return 0
    fi
    wait "$run" || true
}
# Its line ends with how many of the scenario's own processes (each has its log in its command
# line: the watch, the deadline, the sampler, the pace) outlived it.
scenario() {
    local log="$work/$1.log" outlived; shift
    out=$(STALL_SIGNALS="${SIGNALS:-TERM KILL}" bounded 60 bash "$0" --scenario "$log" "$@" 2>"$log.report")
    outlived=$(pgrep -f "$log" | grep -c . || true)
    [[ $out == "never ended" ]] && echo "status=? reported=? left=? never ended outlived=$outlived" || echo "$out outlived=$outlived"
}
outlived_of() { sed -n 's/.*outlived=\([0-9]*\).*/\1/p' <<<"$1"; }
# Starts a scenario in the background, its line kept for result; wait_for_launched waits for
# all of them.
launched=""
launch() {
    scenario "$@" >"$work/$1.out" &
    launched="$launched $!"
}
wait_for_launched() {
    local pid
    for pid in $launched; do wait "$pid" 2>/dev/null || true; done
    launched=""
}
result() { cat "$work/$1.out"; }

# Every scenario runs at once, since they mostly wait; their checks follow, in order.
# A clock that runs ahead by what a scenario writes in its file, as a runner's clock does
# when the watchdog was held up.
cat >"$work/fake-clock" <<'CLOCK'
#!/bin/bash
echo $(( $(date +%s) + $(cat "$1" 2>/dev/null || echo 0) ))
CLOCK
chmod +x "$work/fake-clock"

# What the report asks the system (how much memory is free, a stack of the test host) stands
# for one that never answers, as on a runner that crawls.
hang="$work/hang-bin"
mkdir -p "$hang"
for tool in memory_pressure sample; do
    printf '#!/bin/bash\nexec sleep 600 # %s\n' "$hang" >"$hang/$tool"
    chmod +x "$hang/$tool"
done

# A sample that answers at once, with a header and binaries around its call graph.
sampler="$work/sample-bin"
mkdir -p "$sampler"
cat >"$sampler/sample" <<'SAMPLE'
#!/bin/bash
# sample <pid> <seconds> -file <file>
{
    echo "Analysis of sampling DosarCuSina (pid $1) every 1 millisecond"
    echo "Call graph:"
    echo "    3 Thread_1   DispatchQueue_1: com.apple.main-thread  (serial)"
    echo "    + 3 waitsHere  (in DosarCuSina)"
    echo "Total number in stack (recursive counted multiple, when >=5):"
    echo "Binary Images:"
    echo "       0x100000000 - DosarCuSina"
} >"$4"
SAMPLE
chmod +x "$sampler/sample"
# The simulator's log: one that answers at once with more than a log is kept to (searchd's line
# first), and one that never answers, keeping its path in its name so one that outlives its run
# can be found.
simlog="$work/simlog-bin" simlog_stuck="$work/simlog-stuck-bin"
mkdir -p "$simlog" "$simlog_stuck"
cat >"$simlog/xcrun" <<'XCRUN'
#!/bin/bash
# xcrun simctl spawn <device> log show …
[[ "$1 $2 $4 $5" == "simctl spawn log show" ]] || exit 0
echo "searchd: fastapps timed out waiting for clips"
for i in $(seq 1 4000); do echo "DosarCuSina: line $i of the test host's log, long enough to fill a few kilobytes"; done
XCRUN
printf '#!/bin/bash\nexec -a "$0 asked" sleep 600\n' >"$simlog_stuck/xcrun"
chmod +x "$simlog/xcrun" "$simlog_stuck/xcrun"
# Tests that take as long as asked, one after the other: tests <how many> <seconds each> <name>.
tests_taking='for i in $(seq 1 "$0"); do echo "◇ Test $2$i() started."; sleep "$1"; echo "✔ Test $2$i() passed after $1 seconds."; done'

# A test host of the run's simulator, as the report looks for it, and a sample that hangs on it.
bash -c "exec -a '$work/FAKE-DEVICE/data/DosarCuSina.app/DosarCuSina' sleep 600" &
host=$!
launch ends bash -c 'for i in 1 2 3; do echo "line $i"; sleep 1; done'

launch fails bash -c 'echo "✘ Test broken() failed after 0.1 seconds."; exit 3'

PHASE=build launch long-build bash -c 'for i in $(seq 1 12); do echo "Compiling file $i"; sleep 1; done'

launch tests-move bash -c 'for i in 1 2 3; do echo "Installing the app"; sleep 1; done
    for i in 1 2 3 4 5; do echo "◇ Test t$i() started."; echo "some output"; sleep 1; echo "✔ Test t$i() passed after 1 seconds."; done'

PHASE=build launch build-hangs bash -c "echo 'Compiling the app'; exec sleep 600 # $marker"

launch hangs bash -c "echo '◇ Test hangs() started.'; exec sleep 600 # $marker"

launch spams bash -c "echo '◇ Test spams() started.'; while :; do echo 'the same line again'; sleep 0.2; done # $marker"

launch never-begins bash -c "while :; do echo 'connecting to the simulator again'; sleep 0.3; done # $marker"

launch quiet-before bash -c "echo 'Installing the app'; exec sleep 600 # $marker"

# No process can ignore KILL; one stuck inside the system outlives it anyway. This run stands
# for it: it ignores TERM, and KILL is left out of what it is sent.
SIGNALS="TERM" launch wont-stop bash -c "trap '' TERM; echo '◇ Test wontStop() started.'; while :; do sleep 1; done # $marker"
# The same, with the signal that wakes the waiting script lost on the way (WINCH, which nothing
# traps, stands for one a shell's wait misses): it goes on all the same.
SIGNALS="TERM" STALL_WAKE=WINCH launch wont-stop-unwoken bash -c "trap '' TERM; echo '◇ Test wontStopUnwoken() started.'; while :; do sleep 1; done # $marker"

STALL_DEADLINE=$(( $(date +%s) + 3 )) STALL_DEADLINE_MINUTES=33 launch deadline bash -c "echo '◇ Test keepsGoing() started.'
    i=0; while :; do i=\$((i + 1)); echo \"◇ Test t\$i() started.\"; sleep 0.3; echo \"✔ Test t\$i() passed after 0.3 seconds.\"; done # $marker"

PATH="$hang:$PATH" launch report-hangs bash -c "echo '◇ Test hangs() started.'; exec sleep 600 # $marker"

PATH="$hang:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" FIRST_TEST_SECONDS=3 launch sample-hangs \
    bash -c "while :; do echo 'connecting to the simulator again'; sleep 0.3; done # $marker"

PATH="$hang:$PATH" STALL_DEADLINE=$(( $(date +%s) + 3 )) STALL_DEADLINE_MINUTES=33 launch deadline-report-hangs bash -c "
    i=0; while :; do i=\$((i + 1)); echo \"◇ Test t\$i() started.\"; sleep 0.3; echo \"✔ Test t\$i() passed after 0.3 seconds.\"; done # $marker"

# The watch finds the hang first and is held in its 45 s report; the deadline still stops the run.
PATH="$hang:$PATH" REPORT_SECONDS=45 STALL_DEADLINE=$(( $(date +%s) + 8 )) STALL_DEADLINE_MINUTES=33 \
    launch deadline-while-watching bash -c "echo '◇ Test hangs() started.'; exec sleep 600 # $marker"

# One child goes at the first signal; one ignores TERM, as a process busy in the system may.
launch with-children bash -c "sleep 600 & # $marker-child
    bash -c \"trap '' TERM; while :; do sleep 1; done # $marker-stubborn\" &
    echo '◇ Test hangs() started.'; wait"

# The clock jumps 2 s in, once a busy runner's watch has surely made its first look, and the
# test goes on 3 s after, so the watch looks across the jump.
STALL_CLOCK="$work/fake-clock $work/stands-still.offset" STOOD_STILL_SECONDS=60 SCENARIO_STALL_SECONDS=12 launch stands-still bash -c "echo '◇ Test slow() started.'; sleep 2
    echo 600 >'$work/stands-still.offset'; sleep 3; echo '✔ Test slow() passed after 600 seconds.'"

STALL_CLOCK="$work/fake-clock $work/past-deadline.offset" STOOD_STILL_SECONDS=60 STALL_DEADLINE=$(( $(date +%s) + 300 )) STALL_DEADLINE_MINUTES=5 \
    launch past-deadline bash -c "echo '◇ Test caughtOut() started.'; sleep 0.5; echo 600 >'$work/past-deadline.offset'
    i=0; while :; do i=\$((i + 1)); echo \"◇ Test t\$i() started.\"; sleep 0.3; echo \"✔ Test t\$i() passed after 0.3 seconds.\"; done # $marker"
# A slow test is sampled once a test, at most three a run (the look for them comes every second,
# and a test is slow after two).
PATH="$simlog:$sampler:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" SLOW_TEST_SECONDS=2 SIM_LOGS_MOST=3 SCENARIO_STALL_SECONDS=10 \
    launch slow-tests bash -c "$tests_taking" 4 5 slow
# Slow tests take every place but the stop's, then the run hangs: the stop still keeps one.
PATH="$simlog:$sampler:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" SLOW_TEST_SECONDS=2 SIM_LOGS_MOST=2 SCENARIO_STALL_SECONDS=8 \
    launch slow-then-stopped bash -c "for i in 1 2; do echo \"◇ Test slowFirst\$i() started.\"; sleep 4; echo \"✔ Test slowFirst\$i() passed after 4 seconds.\"; done
        echo '◇ Test hangs() started.'; exec sleep 600 # $marker"
# Seven tests at once, each long, then their ends: the look comes after all have begun.
PATH="$sampler:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" SLOW_TEST_SECONDS=2 SLOW_LOOK_EVERY=3 SCENARIO_STALL_SECONDS=10 \
    launch side-by-side bash -c 'for i in 1 2 3 4 5 6 7; do echo "◇ Test wide$i() started."; done; sleep 9
        for i in 1 2 3 4 5 6 7; do echo "✔ Test wide$i() passed after 9 seconds."; done'
PATH="$sampler:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" SLOW_TEST_SECONDS=2 SCENARIO_STALL_SECONDS=10 \
    launch quick-tests bash -c "$tests_taking" 8 0.5 quick
PATH="$hang:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" SLOW_TEST_SECONDS=2 SCENARIO_STALL_SECONDS=10 \
    launch slow-sample bash -c "$tests_taking" 1 6 slowSample
PATH="$hang:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" SLOW_TEST_SECONDS=2 SCENARIO_STALL_SECONDS=4 \
    launch hang-while-sampling bash -c "echo '◇ Test hangs() started.'; exec sleep 600 # $marker"
# A test that hits its time allowance, with the log kept to 64 KB; and one whose log never comes,
# while the run goes on, and while it is stopped.
over_limit='echo "◇ Test long() started."; sleep 1
    echo "✘ Test long() recorded an issue at Long.swift:3:5: Time limit was exceeded: 180.000 seconds"
    echo "✘ Test long() failed after 180.0 seconds with 1 issue."; sleep 5'
PATH="$simlog:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" SLOW_TEST_SECONDS=60 SIM_LOG_KB=64 SCENARIO_STALL_SECONDS=10 \
    launch over-limit bash -c "$over_limit"
PATH="$simlog_stuck:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" SLOW_TEST_SECONDS=60 SCENARIO_STALL_SECONDS=10 \
    launch over-limit-log-hangs bash -c "$over_limit"
PATH="$simlog_stuck:$sampler:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" SCENARIO_STALL_SECONDS=3 \
    launch stopped-log-hangs bash -c "echo '◇ Test hangs() started.'; exec sleep 600 # $marker"

# The runner's load while the tests run. A simulator that boots at once; one that never answers
# (asked for 40 s at a time, longer than these runs: lines that waited for it, or a question that
# outlived its run, would show); and a runner whose load can't be read.
pace="$work/pace-bin" stuck="$work/pace-stuck-bin"
mkdir -p "$pace" "$stuck"
printf '#!/bin/bash\necho "    iPhone 18 Pro ($FAKE_DEVICE) (Booted)"\n' >"$pace/xcrun"
# The question that never answers keeps the stand-in's path in its name, so one that outlives its
# run can be found.
printf '#!/bin/bash\nexec -a "$0 asked" sleep 600\n' >"$stuck/xcrun"
printf '#!/bin/bash\nexit 1\n' >"$stuck/sysctl"
chmod +x "$pace/xcrun" "$stuck/xcrun" "$stuck/sysctl"
paced='sleep 2; echo "◇ Test paced() started."; sleep 4; echo "✔ Test paced() passed after 4 seconds."'
PATH="$pace:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" PACE_EVERY=2 SCENARIO_STALL_SECONDS=10 launch pace bash -c "$paced"
PATH="$stuck:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" PACE_EVERY=2 PACE_ASK_SECONDS=40 SCENARIO_STALL_SECONDS=10 launch pace-stuck bash -c "$paced"
# Thousands of tests already in the log at the first look that finds one (this script runs
# with pipefail, as the test script does).
PATH="$pace:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" SCENARIO_STALL_SECONDS=10 launch pace-long bash -c 'sleep 1
    for i in $(seq 1 3000); do echo "◇ Test t$i() started."; echo "✔ Test t$i() passed after 0.1 seconds."; done; sleep 4'
PATH="$stuck:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" PACE_ASK_SECONDS=40 launch pace-fails \
    bash -c 'echo "◇ Test broken() started."; sleep 2; echo "✘ Test broken() failed after 2 seconds."; exit 3'
PATH="$stuck:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" PACE_ASK_SECONDS=40 launch pace-stopped \
    bash -c "echo '◇ Test hangs() started.'; exec sleep 600 # $marker"
# Cancelled, as the runner cancels a job: the script that waits is sent TERM.
cancelled_log="$work/pace-cancelled.log"
PATH="$stuck:$PATH" FAKE_DEVICE="$work/FAKE-DEVICE" PACE_ASK_SECONDS=40 SCENARIO_STALL_SECONDS=60 \
    bash "$0" --scenario "$cancelled_log" bash -c "echo '◇ Test cancelled() started.'; exec sleep 600 # $marker" \
    >"$work/pace-cancelled.out" 2>"$cancelled_log.report" &
cancelled=$!
sleep 4
kill -TERM "$cancelled" 2>/dev/null || true
cancelled_at=$SECONDS
waited=0
while kill -0 "$cancelled" 2>/dev/null && (( waited < 60 )); do sleep 1; waited=$((waited + 1)); done
cancelled_took=$((SECONDS - cancelled_at))
cancelled_outlived=$(pgrep -f "$cancelled_log" | grep -c . || true)

wait_for_launched
{ kill -KILL "$host"; wait "$host"; } 2>/dev/null || true
questions_outlived=$(pgrep -f "$stuck/xcrun" | grep -c . || true)

echo "A run that ends by itself"
out=$(result ends)
check "passes" "status=0 reported=false left=false" "$out"

echo "A run that fails by itself"
out=$(result fails)
check "keeps its own status" "status=3 reported=false left=false" "$out"

echo "A build that writes for longer than the first test is given"
out=$(result long-build)
check "is left alone" "status=0 reported=false left=false" "$out"
within "and runs its whole time" 25 "$(seconds_of "$out")"

echo "Tests that write for a while before the first one, then keep moving"
out=$(result tests-move)
check "are left alone" "status=0 reported=false left=false" "$out"

echo "A build that goes quiet"
out=$(result build-hangs)
check "is stopped as a build" "reported=true left=false kind=build" "$out"
fails "$out"
check "says the build hangs" "the build hangs" "$(cat "$work/build-hangs.log.report")"

echo "A run that hangs"
out=$(result hangs)
check "is stopped, failing" "reported=true left=false" "$out"
fails "$out"
check "names the test that never ended" "Test hangs()" "$(cat "$work/hangs.log.report")"
within "within the quiet time, one look and one signal" 25 "$(seconds_of "$out")"

echo "A run that keeps writing while no test starts or ends"
out=$(result spams)
check "is stopped" "reported=true left=false" "$out"
fails "$out"
check "says the tests stopped moving" "No test started or ended" "$(cat "$work/spams.log.report")"
check "names the test that never ended" "Test spams()" "$(cat "$work/spams.log.report")"
within "within the quiet time, a few looks and one signal" 25 "$(seconds_of "$out")"

echo "Tests that never begin, though they keep writing"
out=$(result never-begins)
check "are stopped as never started" "reported=true left=false kind=never-started" "$out"
fails "$out"
check "says the simulator never started the tests" "the simulator never started the tests" "$(cat "$work/never-begins.log.report")"
within "within the time the first test has, one look and one signal" 25 "$(seconds_of "$out")"

echo "Tests that go quiet before one begins"
out=$(result quiet-before)
check "are stopped as never started" "reported=true left=false kind=never-started" "$out"
check "says no test had begun" "no test had begun" "$(cat "$work/quiet-before.log.report")"

echo "A run that outlives every signal it is sent"
out=$(result wont-stop)
check "is left behind" "reported=true left=true" "$out"
fails "$out"
check "says so" "didn't stop when asked" "$(cat "$work/wont-stop.log.report")"
check "names the test that never ended" "Test wontStop()" "$(cat "$work/wont-stop.log.report")"
within "the waiting script goes on at once" 25 "$(seconds_of "$out")"
check "is still running when the script goes on" "yes" "$(pgrep -f "$marker" >/dev/null && echo yes || echo no)"

echo "A run left behind while the signal that wakes the waiting script is lost"
out=$(result wont-stop-unwoken)
check "is left behind" "reported=true left=true" "$out"
fails "$out"
within "the waiting script goes on all the same" 25 "$(seconds_of "$out")"
check "is still running when the script goes on" "yes" "$(pgrep -f "wontStopUnwoken" >/dev/null && echo yes || echo no)"

echo "A run still going at its deadline, though its tests keep moving"
out=$(result deadline)
check "is stopped at its deadline" "reported=true left=false kind=deadline" "$out"
fails "$out"
check "says it went past its time" "still going after the 33 min it is given" "$(cat "$work/deadline.log.report")"
check "names the test still running" "Test keepsGoing()" "$(cat "$work/deadline.log.report")"
within "at its deadline, one look and one signal" 25 "$(seconds_of "$out")"

echo "A run that hangs while the report never ends"
out=$(result report-hangs)
check "is stopped all the same" "reported=true left=false kind=log" "$out"
fails "$out"
check "says the report was cut short" "The report took longer than 2 s" "$(cat "$work/report-hangs.log.report")"
within "within the quiet time, the report's time and one signal" 25 "$(seconds_of "$out")"

echo "Tests that never begin while sampling their test host never ends"
out=$(result sample-hangs)
check "are stopped as never started" "reported=true left=false kind=never-started" "$out"
check "says the report was cut short" "The report took longer than 2 s" "$(cat "$work/sample-hangs.log.report")"
within "within the first test's time, the report's time and one signal" 25 "$(seconds_of "$out")"

echo "A run at its deadline while the report never ends"
out=$(result deadline-report-hangs)
check "is stopped at its deadline all the same" "reported=true left=false kind=deadline" "$out"
check "says the report was cut short" "The report took longer than 2 s" "$(cat "$work/deadline-report-hangs.log.report")"
within "at its deadline, the report's time and one signal" 25 "$(seconds_of "$out")"

echo "A run at its deadline while the watch is busy stopping it for a hang"
out=$(result deadline-while-watching)
check "is stopped at its deadline, said once" "reported=true left=false kind=log" "$out"
within "at its deadline and one signal, not after the report's time" 25 "$(seconds_of "$out")"

echo "A run stopped with everything it started"
out=$(result with-children)
check "is stopped" "reported=true left=false" "$out"
check "and what it started is gone too" "gone" "$(pgrep -f "$marker-child" >/dev/null && echo "still running" || echo gone)"
check "even what ignored TERM" "gone" "$(pgrep -f "$marker-stubborn" >/dev/null && echo "still running" || echo gone)"

echo "Slow tests, though nothing hangs"
out=$(result slow-tests)
check "pass" "status=0 reported=false left=false" "$out"
report=$(cat "$work/slow-tests.log.report")
check "the test host is sampled, its call graph in the log" "+ 3 waitsHere" "$report"
check "beside the test's name and how long it has run" "Running long: Test slow1() (" "$report"
check "without the sample's header or binaries" "neither" "$([[ $report == *"Analysis of sampling"* || $report == *"Binary Images"* ]] && echo "one is there" || echo neither)"
check "each test once, at most three a run" "3 3" "$(grep -c "Running long:" <<<"$report") $(grep -o "Running long: Test slow[0-9]()" <<<"$report" | sort -u | wc -l | tr -d ' ')"
within "and the run takes its own time" 35 "$(seconds_of "$out")"
check "the simulator's log kept beside each sample, all places but the stop's" "simulator-log-slow-1.txt simulator-log-slow-2.txt" \
    "$(cd "$work/slow-tests.log.results" && ls simulator-log-*.txt | tr '\n' ' ')"
check "naming why" "# Running long: Test slow1() (" "$(head -n 1 "$work/slow-tests.log.results/simulator-log-slow-1.txt")"

echo "Quick tests"
out=$(result quick-tests)
check "pass" "status=0 reported=false left=false" "$out"
check "are never sampled" "none" "$(grep -q "Running long:" "$work/quick-tests.log.report" && echo sampled || echo none)"

echo "Tests that run long side by side"
out=$(result side-by-side)
check "pass" "status=0 reported=false left=false" "$out"
report=$(cat "$work/side-by-side.log.report")
check "are named on one line, five and how many more" "and 2 more. Where the test host" "$report"
check "with one call graph" "1" "$(grep -c "waitsHere" <<<"$report")"

echo "A slow test whose sample never answers"
out=$(result slow-sample)
check "passes" "status=0 reported=false left=false" "$out"
check "says the sample was cut short" "took longer than 2 s" "$(cat "$work/slow-sample.log.report")"
within "in its own time" 25 "$(seconds_of "$out")"

echo "Slow tests, then a hang"
out=$(result slow-then-stopped)
check "is stopped" "reported=true left=false kind=log" "$out"
check "with the simulator's log kept for a slow test and for the stop" "simulator-log-slow-1.txt simulator-log-stopped.txt" \
    "$(cd "$work/slow-then-stopped.log.results" && ls simulator-log-*.txt | tr '\n' ' ')"

echo "A test that hits its time allowance"
out=$(result over-limit)
check "passes as it ran" "status=0 reported=false left=false" "$out"
kept=$(ls "$work/over-limit.log.results"/simulator-log-limit-*.txt 2>/dev/null | head -n 1)
check "has the simulator's log kept" "Time limit was exceeded" "$(head -n 1 "$kept" 2>/dev/null)"
check "with searchd's lines" "searchd: fastapps" "$(sed -n 2p "$kept" 2>/dev/null)"
within "cut to its size" 64 "$(( $(wc -c <"$kept" 2>/dev/null || echo 999999) / 1024 ))" KB
check "once" "1" "$(ls "$work/over-limit.log.results"/simulator-log-*.txt 2>/dev/null | grep -c .)"

echo "A test that hits its time allowance while the simulator's log never comes"
out=$(result over-limit-log-hangs)
check "passes" "status=0 reported=false left=false" "$out"
check "says keeping the log was cut short" "took longer than 2 s" "$(cat "$work/over-limit-log-hangs.log.report")"
within "in its own time" 25 "$(seconds_of "$out")"

echo "A hang stopped while the simulator's log never comes"
out=$(result stopped-log-hangs)
check "is stopped all the same" "reported=true left=false kind=log" "$out"
within "within the quiet time, the report's time and one signal" 25 "$(seconds_of "$out")"
check "and no question for the log outlives its run" "0" "$(pgrep -f "$simlog_stuck/xcrun" | grep -c . || true)"

echo "A test that hangs while its sample never answers"
out=$(result hang-while-sampling)
check "is stopped all the same" "reported=true left=false kind=log" "$out"
within "within the quiet time, the report's time and one signal" 25 "$(seconds_of "$out")"

echo "A watchdog held up while a test runs, then goes on"
out=$(result stands-still)
check "is left alone: the time it was held up isn't the log's quiet" "status=0 reported=false left=false" "$out"
check "says the watchdog was held up, and how long" "The watchdog was held up for 10 min" "$(cat "$work/stands-still.log.report")"

echo "A watchdog held up past the run's deadline"
out=$(result past-deadline)
check "is stopped at once" "reported=true left=false kind=deadline" "$out"
check "says the watchdog was held up" "The watchdog was held up" "$(cat "$work/past-deadline.log.report")"
within "on its first look after, and one signal" 25 "$(seconds_of "$out")"

echo "The runner's load while the tests run"
out=$(result pace)
check "passes" "status=0" "$out"
report=$(cat "$work/pace.log.report")
check "says when the simulator has booted" "The simulator has booted." "$report"
check "and when the first test began" "The first test began." "$report"
check "and again at each interval" "The tests are running." "$report"
odd=$(grep 'Pace, ' <<<"$report" | grep -vE '^Pace, [0-9]+ min [0-9]+ s into the run: load (unknown|[0-9.,]+ over the last minute, [0-9.,]+ over 5 min, [0-9.,]+ over 15 min(, on [0-9]+ cores)?)\. [A-Z]' || true)
check "each one line: how long the run has gone, then the load" "none" "${odd:-none}"
check "and nothing of it outlives the run" "0" "$(outlived_of "$out")"
check "a log already long at the first look still says the first test began" "The first test began." "$(cat "$work/pace-long.log.report")"
out=$(result pace-stuck)
check "a simulator that never answers and a load that can't be read: the run still passes" "status=0" "$out"
within "on time" 25 "$(seconds_of "$out")"
check "the first test is still said" "The first test began." "$(cat "$work/pace-stuck.log.report")"
check "and the question doesn't outlive the run" "0" "$(outlived_of "$out")"
out=$(result pace-fails)
fails "$out"
check "the lines end with a run that fails" "0" "$(outlived_of "$out")"
out=$(result pace-stopped)
check "the lines end with a run the watchdog stops" "reported=true" "$out"
check "with nothing left over" "0" "$(outlived_of "$out")"
check "and with a run that is cancelled" "0" "$cancelled_outlived"
within "at once" 25 "$cancelled_took"
check "no question to the simulator outlives its run" "0" "$questions_outlived"

echo "The test script: a long build, then tests; a second try when the tests never began"
fake="$work/fake-bin"
mkdir -p "$fake"
cat >"$fake/xcodebuild" <<'FAKE'
#!/bin/bash
# Stands in for xcodebuild. build-for-testing writes for FAKE_BUILD_SECONDS (the first run: longer
# than the first test is given);
# each test-without-building is counted, and the first FAKE_NEVER_BEGINS never start a test.
if [[ $1 == build-for-testing ]]; then
    echo build >>"$FAKE_STATE/builds"
    for i in $(seq 1 "${FAKE_BUILD_SECONDS:-1}"); do echo "Compiling file $i"; sleep 1; done
    echo "** TEST BUILD SUCCEEDED **"
    exit 0
fi
[[ $1 == test-without-building ]] || { echo "unexpected: $1" >&2; exit 64; }
echo "$*" >"$FAKE_STATE/test-args"
[[ -f "$FAKE_STATE/restarted" ]] && echo restarted >"$FAKE_STATE/simulator-at-tests"
echo "${STALL_DEADLINE:-}" >"$FAKE_STATE/deadline"
count=$(( $(cat "$FAKE_STATE/calls" 2>/dev/null || echo 0) + 1 ))
echo "$count" >"$FAKE_STATE/calls"
if (( count <= FAKE_NEVER_BEGINS )); then
    while :; do echo "connecting to the simulator again"; sleep 0.3; done
fi
echo "◇ Test works() started."
echo "✔ Test works() passed after 0.1 seconds."
echo "◇ Test takesItsTime() started."
echo "✔ Test takesItsTime() passed after 2.5 seconds."
echo "** TEST SUCCEEDED **"
FAKE
cat >"$fake/xcrun" <<'FAKE'
#!/bin/bash
echo "$*" >>"$FAKE_STATE/xcrun"
FAKE
chmod +x "$fake/xcodebuild" "$fake/xcrun"
test_script() {
    local name=$1 never=$2 build=${3:-1} second=${4:-30} state="$work/$1"
    mkdir -p "$state/results"
    date +%s >"$state/started"
    set +e
    PATH="$fake:$PATH" FAKE_STATE="$state" FAKE_NEVER_BEGINS="$never" FAKE_BUILD_SECONDS="$build" SIMULATOR_ID=FAKE-DEVICE \
        RESULTS_DIR="$state/results" STALL_SECONDS=2 STALL_LOOK_EVERY=1 STALL_GRACE=1 REPORT_SECONDS=2 FIRST_TEST_SECONDS=8 RUN_MINUTES=5 \
        SECOND_TRY_SECONDS="$second" \
        bounded 150 bash -c '"$0"/tests/run_tests.sh >"$1/stdout" 2>"$1/stderr"; echo "exit=$?"' "$REPO_ROOT" "$state" >"$state/out"
    set -e
}
# The four runs at once, then their checks.
for run in "first 0 12" "once 1" "twice 2" "no-time 1 1 400"; do
    # shellcheck disable=SC2086 # each run's arguments, apart
    test_script $run &
    launched="$launched $!"
done
wait_for_launched
out=$(cat "$work/first/out")
check "a build longer than the first test is given, then tests, passes" "exit=0" "$out"
check "the tests ran once" "1" "$(cat "$work/first/calls")"
check "each test has its time allowance, and xcodebuild collects no diagnostics of its own" "-test-timeouts-enabled YES -default-test-execution-time-allowance 180 -maximum-test-execution-time-allowance 180 -collect-test-diagnostics never" "$(cat "$work/first/test-args")"
deadline=$(cat "$work/first/deadline")
gap=$(( ${deadline:-0} - $(cat "$work/first/started") ))
check "the run's deadline is RUN_MINUTES from its start" "yes" "$( (( gap >= 300 && gap <= 315 )) && echo yes || echo "no: $gap s")"
check "the build's end is said with the runner's load" "into the run: load" "$(grep 'The build has ended.' "$work/first/stderr")"
check "the slowest tests are listed, the slowest first" "The slowest tests, in seconds:
  2.5 Test takesItsTime()
  0.1 Test works()" "$(cat "$work/first/stdout")"
out=$(cat "$work/once/out")
check "the second try passes" "exit=0" "$out"
check "without building again" "1" "$(grep -c build "$work/once/builds")"
check "with the simulator started afresh" "simctl shutdown FAKE-DEVICE" "$(cat "$work/once/xcrun" 2>/dev/null)"
check "saying so" "trying once more" "$(cat "$work/once/stderr")"
check "keeping the first try's log" "connecting to the simulator again" "$(cat "$work/once/results/test-first-try.log" 2>/dev/null)"
check "the tests ran twice" "2" "$(cat "$work/once/calls")"
out=$(cat "$work/twice/out")
check "two tries that never begin fail" "failed" "$([[ $out == exit=0 || $out == "never ended" ]] && echo "not failed: $out" || echo failed)"
check "and there is no third" "2" "$(cat "$work/twice/calls")"
out=$(cat "$work/no-time/out")
check "no second try without the time for a whole one" "1" "$(cat "$work/no-time/calls")"
check "fails" "failed" "$([[ $out == exit=0 || $out == "never ended" ]] && echo "not failed: $out" || echo failed)"
check "saying why" "No second try: 4 min of the run's 5 min is left, and a try needs 6 min" "$(cat "$work/no-time/stderr")"

echo "Quieting the simulator"
# A simulator that has three of the list's jobs (one running, two not) and a job of its own,
# and keeps one running all the same after it is started again; its list of jobs never comes
# before the restart, or after it, when FAKE_LIST_HANGS says so, and it refuses every disable
# when FAKE_DISABLE_FAILS does; FAKE_LONG_LIST puts chronod first in a list of 700 jobs, longer
# than a pipe holds, as a real simulator's is. And one that never answers at all.
quiet="$work/quiet-bin" quiet_stuck="$work/quiet-stuck-bin"
mkdir -p "$quiet" "$quiet_stuck"
cat >"$quiet/xcrun" <<'XCRUN'
#!/bin/bash
echo "$*" >>"$FAKE_STATE/xcrun"
case "$1 $2" in
    "simctl boot") echo "booting" ;;
    "simctl shutdown") touch "$FAKE_STATE/restarted" ;;
    "simctl spawn")
        if [[ "$4 $5" == "launchctl disable" && "${FAKE_DISABLE_FAILS:-}" == yes ]]; then
            echo "Could not disable $6"
            exit 1
        fi
        if [[ "$4 $5" == "launchctl list" ]]; then
            if [[ $FAKE_LIST_HANGS == before && ! -f "$FAKE_STATE/restarted" ]] ||
                [[ $FAKE_LIST_HANGS == after && -f "$FAKE_STATE/restarted" ]]; then
                sleep 600
            fi
            printf 'PID\tStatus\tLabel\n'
            if [[ -n "${FAKE_LONG_LIST:-}" ]]; then
                printf -- '-\t0\tcom.apple.chronod\n'
                for i in $(seq 1 700); do printf -- '-\t0\tcom.example.a-label-as-long-as-real-ones-%d\n' "$i"; done
            elif [[ -f "$FAKE_STATE/restarted" ]]; then
                printf -- '-\t0\tcom.apple.chronod\n812\t0\tcom.apple.passd\n'
            else
                printf -- '411\t0\tcom.apple.chronod\n-\t0\tcom.apple.passd\n'
            fi
            printf -- '-\t0\tcom.apple.rapportd\n90\t0\tcom.apple.SpringBoard\n'
        fi ;;
esac
exit 0
XCRUN
# Not exec: the script stays, its path in its command line, so one that outlives its run is found.
printf '#!/bin/bash\necho "$*" >>"$FAKE_STATE/xcrun"\nsleep 600\n' >"$quiet_stuck/xcrun"
chmod +x "$quiet/xcrun" "$quiet_stuck/xcrun"
quiet_script() {
    local name=$1 bin=$2 on_github=$3 quiet_seconds=$4 list_hangs=${5:-never} disable_fails=${6:-} long_list=${7:-} state="$work/$1"
    mkdir -p "$state/results"
    date +%s >"$state/started"
    set +e
    PATH="$bin:$fake:$PATH" FAKE_STATE="$state" FAKE_NEVER_BEGINS=0 FAKE_BUILD_SECONDS=1 SIMULATOR_ID=FAKE-DEVICE \
        RESULTS_DIR="$state/results" STALL_SECONDS=10 STALL_LOOK_EVERY=1 STALL_GRACE=1 REPORT_SECONDS=2 FIRST_TEST_SECONDS=8 RUN_MINUTES=5 \
        QUIET_SIMULATOR=true GITHUB_ACTIONS="$on_github" QUIET_SECONDS="$quiet_seconds" FAKE_LIST_HANGS="$list_hangs" FAKE_DISABLE_FAILS="$disable_fails" FAKE_LONG_LIST="$long_list" \
        bounded 150 bash -c '"$0"/tests/run_tests.sh >"$1/stdout" 2>"$1/stderr"; echo "exit=$?"' "$REPO_ROOT" "$state" >"$state/out"
    set -e
    echo $(( $(date +%s) - $(cat "$state/started") )) >"$state/took"
}
for run in "quieted $quiet true 60" "persons-mac $quiet false 60" "never-answers $quiet_stuck true 4" \
    "list-never-comes $quiet true 4 before" "list-after-never-comes $quiet true 10 after" "disable-refused $quiet true 60 never yes" "long-list $quiet true 60 never no yes"; do
    # shellcheck disable=SC2086 # each run's arguments, apart
    quiet_script $run &
    launched="$launched $!"
done
wait_for_launched
calls=$(cat "$work/quieted/xcrun" 2>/dev/null)
said=$(cat "$work/quieted/stdout")
check "on GitHub's runners, the run passes" "exit=0" "$(cat "$work/quieted/out")"
check "a job on the list keeps from starting, as the system's" "simctl spawn FAKE-DEVICE launchctl disable system/com.apple.chronod" "$calls"
check "and as the person's" "simctl spawn FAKE-DEVICE launchctl disable user/501/com.apple.chronod" "$calls"
check "one that isn't running too" "launchctl disable system/com.apple.rapportd" "$calls"
check "a job off the list is left alone" "left alone" "$(grep -q SpringBoard <<<"$calls" && echo touched || echo "left alone")"
check "one the image doesn't have is said, and skipped" "Not on this image, nothing to do: com.apple.PosterBoard." "$said"
check "with why each job is asked to stay stopped" "Asked to stay stopped: com.apple.passd (Wallet; nothing in the app uses PassKit)." "$said"
check "the simulator is started again" "simctl shutdown FAKE-DEVICE" "$calls"
check "a job running all the same is said" "Running all the same: com.apple.passd." "$said"
check "the tests begin only once it is done" "restarted" "$(cat "$work/quieted/simulator-at-tests" 2>/dev/null)"
check "what it did, from the list after the restart, is in the run's log" "After the restart, 2 of the 3 asked to stay stopped are not running." "$said"
check "and kept with the results" "Asked to stay stopped" "$(cat "$work/quieted/results/quiet-simulator.log" 2>/dev/null)"
said=$(cat "$work/long-list/stdout")
check "a job near the top of a long list is found" "Asked to stay stopped: com.apple.chronod" "$said"
check "and never said not to be on the image" "never" "$(grep -q 'Not on this image, nothing to do: com.apple.chronod' <<<"$said" && echo "said: $said" || echo never)"
check "on a person's Mac, the run passes" "exit=0" "$(cat "$work/persons-mac/out")"
check "with nothing of the simulator changed" "nothing" "$(grep -E 'launchctl|simctl (boot|shutdown)' "$work/persons-mac/xcrun" 2>/dev/null || echo nothing)"
check "saying so" "this Mac's simulators are left as they are" "$(cat "$work/persons-mac/stderr")"
check "a simulator that never answers: the run passes" "exit=0" "$(cat "$work/never-answers/out")"
check "each call is stopped at its time" "Stopped after" "$(cat "$work/never-answers/stdout")"
check "its jobs are said not to have been listed" "Its jobs couldn't be listed, so it is left as it is." "$(cat "$work/never-answers/stdout")"
said=$(cat "$work/list-never-comes/stdout")
check "a list of its jobs that never comes: the run passes" "exit=0" "$(cat "$work/list-never-comes/out")"
check "is said as not listed" "Its jobs couldn't be listed, so it is left as it is." "$said"
check "and never blamed on the image" "never" "$(grep -q 'Not on this image' <<<"$said" && echo blamed || echo never)"
said=$(cat "$work/list-after-never-comes/stdout")
check "one that never comes after the restart: the run passes" "exit=0" "$(cat "$work/list-after-never-comes/out")"
check "is said as not known" "Its jobs couldn't be listed after the restart, so whether they stayed stopped isn't known." "$said"
check "and never counted" "never" "$(grep -qE 'Running all the same|After the restart' <<<"$said" && echo "counted: $said" || echo never)"
said=$(cat "$work/disable-refused/stdout")
check "a job whose disable is refused: the run passes" "exit=0" "$(cat "$work/disable-refused/out")"
check "is said, with both exit codes" "Both ways of disabling com.apple.chronod answered with a failure (exit 1 and 1)" "$said"
check "the simulator is started again all the same" "simctl shutdown FAKE-DEVICE" "$(cat "$work/disable-refused/xcrun" 2>/dev/null)"
check "and what stayed stopped is read from the list after it" "Running all the same: com.apple.passd." "$said"
check "nothing asked of a simulator that answers late outlives the run" "0" "$(pgrep -f "$quiet/xcrun" | grep -c . || true)"
within "the build and the tests go on" 25 "$(cat "$work/never-answers/took")"
check "nothing asked of it outlives the run" "0" "$(pgrep -f "$quiet_stuck" | grep -c . || true)"

echo "Swift Testing's lines, as they are written"
zws=$(printf '\342\200\213') # the zero-width space, as bash 3.2 can write it
cat >"$work/swift-testing.log" <<LINES
◇ Test run started.
◇ Suite "Shapes" started.
◇ Test plain() started.
✔ Test plain() passed after 0.1 seconds.
◇ Test lostInARestart() started.
◇ Test run started.
◇ Test withArguments(size:) started.
◇ Test case passing 1 argument size → .large to withArguments(size:) started.
${zws}◇ Test case passing 1 argument size → .small to withArguments(size:) started.
${zws}✔ Test withArguments(size:) with 2 test cases passed after 0.2 seconds.
◇ Test "A name in quotes" started.
unrecognised property key✔ Test "A name in quotes" passed after 1.1 seconds.
◇ Test failing() started.
✘ Test failing() recorded an issue at Shapes.swift:1:1: Expectation failed: "passed after" in a message
✘ Test failing() failed after 0.3 seconds with 1 issue.
◇ Test "A name in quotes, still running" started.
${zws}◇ Test stillRunning(size:) started.
◇ Test case passing 1 argument size → .large to stillRunning(size:) started.
◇ Test plainer() started.
✔ Test plainer() passed after 0.1 seconds.
LINES
check "only the tests truly running, in the order they began" "  Test \"A name in quotes, still running\"
  Test stillRunning(size:)" "$(bash -c 'source "$0/tests/stall-watchdog.sh"; unfinished_tests "$1"' "$REPO_ROOT" "$work/swift-testing.log")"
check "every line that moves the tests counts, and only those" "19" "$(LOG="$work/swift-testing.log" bash -c 'source "$0/tests/stall-watchdog.sh"; test_events_in 0 "$(wc -c <"$LOG")"' "$REPO_ROOT")"

echo "Keeping the results small"
keep="$REPO_ROOT/tests/keep-results-small.sh"
mb=$((1024 * 1024))
big="$work/big-results"
mkdir -p "$big/Run.xcresult" "$big/golden-archives"
{ echo "FIRST LINE"; head -c $((5 * mb)) /dev/zero | tr '\0' 'x'; echo; echo "LAST LINE"; } >"$big/test.log"
head -c $((3 * mb)) /dev/zero >"$big/Run.xcresult/Data"
echo "kept" >"$big/golden-archives/household.dosar"
LOG_KEEP_MB=2 LOG_HEAD_MB=1 BUNDLE_KEEP_MB=1 "$keep" "$big" >/dev/null
size=$(wc -c <"$big/test.log" | tr -d ' ')
within "a huge log is cut to its limit" $((2 * 1024 + 1)) $((size / 1024)) KB
check "it keeps its start" "FIRST LINE" "$(head -n 1 "$big/test.log")"
check "and its end" "LAST LINE" "$(tail -n 1 "$big/test.log")"
check "and says how much it left out" "MB of the log left out here" "$(cat "$big/test.log")"
check "a huge result bundle is left out" "gone" "$([[ -d "$big/Run.xcresult" ]] && echo there || echo gone)"
check "with a note" "left out" "$(cat "$big/result-bundle-left-out.txt" 2>/dev/null)"
check "what else the run made is kept" "kept" "$(cat "$big/golden-archives/household.dosar")"
small="$work/small-results"
mkdir -p "$small/Run.xcresult"
echo "a short log" >"$small/test.log"
echo "small" >"$small/Run.xcresult/Data"
"$keep" "$small" >/dev/null
check "a small log is kept as it is" "a short log" "$(cat "$small/test.log")"
check "a small result bundle is kept" "small" "$(cat "$small/Run.xcresult/Data" 2>/dev/null)"

if (( failures > 0 )); then
    echo "The test run's guards failed their test ($failures)." >&2
    exit 1
fi
echo "The test run's guards passed their test."
