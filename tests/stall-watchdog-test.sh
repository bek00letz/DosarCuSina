#!/usr/bin/env bash
# Pins the test run's watchdog (tests/stall-watchdog.sh) with made-up runs, in seconds
# instead of minutes:
#   - a run that ends by itself, or fails by itself, is left alone;
#   - a run that hangs is stopped, failing, with the test that never ended named;
#   - a run that outlives every signal it is sent is left behind, and the script that waits
#     for it goes on at once, failing, so the step ends and its log is kept.
#
#   tests/stall-watchdog-test.sh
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
    # shellcheck source=tests/stall-watchdog.sh
    source "$REPO_ROOT/tests/stall-watchdog.sh"
    started=$SECONDS
    set +e
    run_watched "$@"
    set -e
    echo "status=$WATCHED_STATUS reported=$STALL_REPORTED left=$STALL_LEFT_BEHIND seconds=$((SECONDS - started))"
    exit 0
fi

work="$(mktemp -d "${TMPDIR:-/tmp}/stall-watchdog-test.XXXXXX")"
marker="stall-watchdog-test-$$"
cleanup() {
    pkill -KILL -f "$marker" 2>/dev/null || true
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
    local name=$1 most=$2 taken=$3
    if [[ -n "$taken" ]] && (( taken <= most )); then
        echo "  ✔ $name ($taken s)"
    else
        echo "  ✘ $name: took ${taken:-?} s, at most $most s" >&2
        failures=$((failures + 1))
    fi
}
# Runs one scenario and prints its line. A watchdog that waits forever would hold this test
# too, so each scenario gets 30 s and then counts as never having ended.
scenario() {
    local log="$work/$1.log"; shift
    STALL_SIGNALS="${SIGNALS:-TERM KILL}" bash "$0" --scenario "$log" "$@" >"$log.line" 2>"$log.report" &
    local run=$! waited=0
    while kill -0 "$run" 2>/dev/null && (( waited < 30 )); do sleep 1; waited=$((waited + 1)); done
    if kill -0 "$run" 2>/dev/null; then
        kill -KILL "$run" 2>/dev/null || true
        echo "status=? reported=? left=? never ended"
        return 0
    fi
    wait "$run" || true
    cat "$log.line"
}

echo "A run that ends by itself"
out=$(scenario ends bash -c 'for i in 1 2 3; do echo "line $i"; sleep 1; done')
check "passes" "status=0 reported=false left=false" "$out"

echo "A run that fails by itself"
out=$(scenario fails bash -c 'echo "✘ Test broken() failed after 0.1 seconds."; exit 3')
check "keeps its own status" "status=3 reported=false left=false" "$out"

echo "A run that hangs"
out=$(scenario hangs bash -c "echo '◇ Test hangs() started.'; exec sleep 600 # $marker")
check "is stopped, failing" "reported=true left=false" "$out"
fails "$out"
check "names the test that never ended" "Test hangs()" "$(cat "$work/hangs.log.report")"
within "within the quiet time, one look and one signal" 8 "$(seconds_of "$out")"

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

if (( failures > 0 )); then
    echo "The watchdog's test failed ($failures)." >&2
    exit 1
fi
echo "The watchdog's test passed."
