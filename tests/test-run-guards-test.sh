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
#     for it goes on at once, failing, so the step ends and its log is kept.
# The test script (tests/run_tests.sh), with a stand-in xcodebuild and xcrun: a long build, then
# tests, passes; tests that never began are tried once more with the simulator started afresh,
# without building again, and only once.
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
    RESULTS="$(dirname "$LOG")"
    DEVICE=""
    STALL_SECONDS=2
    STALL_LOOK_EVERY=1
    STALL_GRACE=1
    FIRST_TEST_SECONDS="${FIRST_TEST_SECONDS:-8}"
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
# too, so each scenario gets 30 s and then counts as never having ended.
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
scenario() {
    local log="$work/$1.log"; shift
    out=$(STALL_SIGNALS="${SIGNALS:-TERM KILL}" bounded 30 bash "$0" --scenario "$log" "$@" 2>"$log.report")
    [[ $out == "never ended" ]] && echo "status=? reported=? left=? never ended" || echo "$out"
}

echo "A run that ends by itself"
out=$(scenario ends bash -c 'for i in 1 2 3; do echo "line $i"; sleep 1; done')
check "passes" "status=0 reported=false left=false" "$out"

echo "A run that fails by itself"
out=$(scenario fails bash -c 'echo "✘ Test broken() failed after 0.1 seconds."; exit 3')
check "keeps its own status" "status=3 reported=false left=false" "$out"

echo "A build that writes for longer than the first test is given"
out=$(PHASE=build scenario long-build bash -c 'for i in $(seq 1 12); do echo "Compiling file $i"; sleep 1; done')
check "is left alone" "status=0 reported=false left=false" "$out"
within "and runs its whole time" 15 "$(seconds_of "$out")"

echo "Tests that write for a while before the first one, then keep moving"
out=$(scenario tests-move bash -c 'for i in 1 2 3; do echo "Installing the app"; sleep 1; done
    for i in 1 2 3 4 5; do echo "◇ Test t$i() started."; echo "some output"; sleep 1; echo "✔ Test t$i() passed after 1 seconds."; done')
check "are left alone" "status=0 reported=false left=false" "$out"

echo "A build that goes quiet"
out=$(PHASE=build scenario build-hangs bash -c "echo 'Compiling the app'; exec sleep 600 # $marker")
check "is stopped as a build" "reported=true left=false kind=build" "$out"
fails "$out"
check "says the build hangs" "the build hangs" "$(cat "$work/build-hangs.log.report")"

echo "A run that hangs"
out=$(scenario hangs bash -c "echo '◇ Test hangs() started.'; exec sleep 600 # $marker")
check "is stopped, failing" "reported=true left=false" "$out"
fails "$out"
check "names the test that never ended" "Test hangs()" "$(cat "$work/hangs.log.report")"
within "within the quiet time, one look and one signal" 8 "$(seconds_of "$out")"

echo "A run that keeps writing while no test starts or ends"
out=$(scenario spams bash -c "echo '◇ Test spams() started.'; while :; do echo 'the same line again'; sleep 0.2; done # $marker")
check "is stopped" "reported=true left=false" "$out"
fails "$out"
check "says the tests stopped moving" "No test started or ended" "$(cat "$work/spams.log.report")"
check "names the test that never ended" "Test spams()" "$(cat "$work/spams.log.report")"
within "within the quiet time, a few looks and one signal" 10 "$(seconds_of "$out")"

echo "Tests that never begin, though they keep writing"
out=$(scenario never-begins bash -c "while :; do echo 'connecting to the simulator again'; sleep 0.3; done # $marker")
check "are stopped as never started" "reported=true left=false kind=never-started" "$out"
fails "$out"
check "says the simulator never started the tests" "the simulator never started the tests" "$(cat "$work/never-begins.log.report")"
within "within the time the first test has, one look and one signal" 12 "$(seconds_of "$out")"

echo "Tests that go quiet before one begins"
out=$(scenario quiet-before bash -c "echo 'Installing the app'; exec sleep 600 # $marker")
check "are stopped as never started" "reported=true left=false kind=never-started" "$out"
check "says no test had begun" "no test had begun" "$(cat "$work/quiet-before.log.report")"

echo "A run that outlives every signal it is sent"
# No process can ignore KILL; one stuck inside the system outlives it anyway. This run stands
# for it: it ignores TERM, and KILL is left out of what it is sent.
out=$(SIGNALS="TERM" scenario wont-stop bash -c "trap '' TERM; echo '◇ Test wontStop() started.'; while :; do sleep 1; done # $marker")
check "is left behind" "reported=true left=true" "$out"
fails "$out"
check "says so" "didn't stop when asked" "$(cat "$work/wont-stop.log.report")"
check "names the test that never ended" "Test wontStop()" "$(cat "$work/wont-stop.log.report")"
within "the waiting script goes on at once" 10 "$(seconds_of "$out")"
check "is still running when the script goes on" "yes" "$(pgrep -f "$marker" >/dev/null && echo yes || echo no)"

echo "The test script: a long build, then tests; a second try when the tests never began"
fake="$work/fake-bin"
mkdir -p "$fake"
cat >"$fake/xcodebuild" <<'FAKE'
#!/bin/bash
# Stands in for xcodebuild. build-for-testing writes for longer than the first test is given;
# each test-without-building is counted, and the first FAKE_NEVER_BEGINS never start a test.
if [[ $1 == build-for-testing ]]; then
    echo build >>"$FAKE_STATE/builds"
    for i in $(seq 1 12); do echo "Compiling file $i"; sleep 1; done
    echo "** TEST BUILD SUCCEEDED **"
    exit 0
fi
[[ $1 == test-without-building ]] || { echo "unexpected: $1" >&2; exit 64; }
count=$(( $(cat "$FAKE_STATE/calls" 2>/dev/null || echo 0) + 1 ))
echo "$count" >"$FAKE_STATE/calls"
if (( count <= FAKE_NEVER_BEGINS )); then
    while :; do echo "connecting to the simulator again"; sleep 0.3; done
fi
echo "◇ Test works() started."
echo "✔ Test works() passed after 0.1 seconds."
echo "** TEST SUCCEEDED **"
FAKE
cat >"$fake/xcrun" <<'FAKE'
#!/bin/bash
echo "$*" >>"$FAKE_STATE/xcrun"
FAKE
chmod +x "$fake/xcodebuild" "$fake/xcrun"
test_script() {
    local name=$1 never=$2 state="$work/$1"
    mkdir -p "$state/results"
    set +e
    out=$(PATH="$fake:$PATH" FAKE_STATE="$state" FAKE_NEVER_BEGINS="$never" SIMULATOR_ID=FAKE-DEVICE \
        RESULTS_DIR="$state/results" STALL_SECONDS=2 STALL_LOOK_EVERY=1 STALL_GRACE=1 FIRST_TEST_SECONDS=8 \
        bounded 75 bash -c '"$0"/tests/run_tests.sh >"$1/stdout" 2>"$1/stderr"; echo "exit=$?"' "$REPO_ROOT" "$state")
    set -e
}
test_script first 0
check "a build longer than the first test is given, then tests, passes" "exit=0" "$out"
check "the tests ran once" "1" "$(cat "$work/first/calls")"
test_script once 1
check "the second try passes" "exit=0" "$out"
check "without building again" "1" "$(grep -c build "$work/once/builds")"
check "with the simulator started afresh" "simctl shutdown FAKE-DEVICE" "$(cat "$work/once/xcrun" 2>/dev/null)"
check "saying so" "trying once more" "$(cat "$work/once/stderr")"
check "keeping the first try's log" "connecting to the simulator again" "$(cat "$work/once/results/test-first-try.log" 2>/dev/null)"
check "the tests ran twice" "2" "$(cat "$work/once/calls")"
test_script twice 2
check "two tries that never begin fail" "failed" "$([[ $out == exit=0 || $out == "never ended" ]] && echo "not failed: $out" || echo failed)"
check "and there is no third" "2" "$(cat "$work/twice/calls")"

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
