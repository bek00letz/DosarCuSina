#!/usr/bin/env bash
# Runs the iOS test target (Swift Testing) on an installed simulator. The pull
# request workflow runs this same script, so a local run and CI agree.
#
#   ./tests/run_tests.sh              # iOS tests
#   ./tests/run_tests.sh --android-legacy  # also the first Android version's Room scripts
#                                          # (tests/legacy/android; the new Android app is
#                                          # tested by Gradle, see README)
#   SIMULATOR_ID=<udid> ./tests/run_tests.sh
#
# Building for the tests builds the app with its widgets and share extension.
# After the tests, scripts/catalog-check.py checks that every string the build
# found is in its String Catalog and that the catalogs keep nothing else, and
# scripts/plural-check.py that every counted string has plural forms there.
#
# It never downloads runtimes or creates simulators: it picks an iPhone that is
# already installed with the newest iOS the project supports (its deployment
# target or later), or uses SIMULATOR_ID.
#
# For CI:
#   DERIVED_DATA_PATH=<dir>  keep build products there (cached between runs)
#   RESULTS_DIR=<dir>        keep the full log and the result bundle there, up-to-date
#                            String Catalogs (string-catalogs/) when they fell behind, and
#                            the golden archives made afresh (golden-archives/, laid out as
#                            shared/fixtures/golden/ios/) when GoldenArchiveTests finds them
#                            out of date
#   STALL_MINUTES=<n>        stop the run when its log hasn't grown for n minutes (default 10)
#   RUN_MINUTES=<n>          stop the build and tests still going n minutes after this script
#                            started, by the clock, so the job keeps time for its results
#                            (default: no limit)
#   SECOND_TRY_MINUTES=<n>   how long tests that never began are given to try once more: a
#                            second try starts only when this much of RUN_MINUTES is left
#                            (default 15, a whole test run on a slow runner)
#   QUIET_SIMULATOR=true     on GitHub's runners only, keep a few of the simulator's own jobs
#                            from starting while the app builds (tests/quiet-simulator.sh: why,
#                            which jobs, and when it can go)
#
# Each test has TEST_MINUTES (default 3) to end, locally and on GitHub alike: xcodebuild's own
# time allowance fails a test that runs longer, by its name ("Time limit was exceeded"), stops
# the test host and starts it again for the tests after it, so one slow or stuck test costs
# minutes, not the run. xcodebuild's own diagnostics after a failure (a sysdiagnose, which can
# hold the run for ten minutes on a slow runner) are never collected: the watchdog keeps the
# stacks of a test host that hangs.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PROJECT="$REPO_ROOT/ios/DosarCuSina.xcodeproj"
RUN_ANDROID=false
for arg in "$@"; do
    case "$arg" in
        --android-legacy) RUN_ANDROID=true ;;
        *) echo "Unknown option: $arg" >&2; exit 2 ;;
    esac
done

# The oldest iOS the app runs on, read from the project so it never falls behind.
MIN_IOS=$(awk -F' = ' '/IPHONEOS_DEPLOYMENT_TARGET/ { gsub(/[;" ]/, "", $2); print $2; exit }' "$PROJECT/project.pbxproj")
MIN_MAJOR="${MIN_IOS%%.*}"

# "udid<TAB>name<TAB>iOS version": the first iPhone under the newest iOS major
# version that is at least the deployment target.
pick_simulator() {
    xcrun simctl list devices available | awk -v min="$MIN_MAJOR" '
        /^-- iOS [0-9]/ {
            version = $3; major = version; sub(/\..*/, "", major); major += 0; next
        }
        /^-- / { major = 0; next }
        major >= min && major > best && /iPhone/ {
            match($0, /\(([0-9A-F-]{36})\)/)
            id = substr($0, RSTART + 1, RLENGTH - 2)
            name = $0; sub(/^[[:space:]]+/, "", name); sub(/[[:space:]]+\(.*$/, "", name)
            best = major; chosen = id "\t" name "\t" version
        }
        END { print chosen }'
}

if [[ -n "${SIMULATOR_ID:-}" ]]; then
    DEVICE="$SIMULATOR_ID"
    DESCRIPTION="$SIMULATOR_ID"
else
    PICKED="$(pick_simulator)"
    DEVICE="$(cut -f1 <<<"$PICKED")"
    DESCRIPTION="$(cut -f2 <<<"$PICKED"), iOS $(cut -f3 <<<"$PICKED") ($DEVICE)"
fi
if [[ -z "$DEVICE" ]]; then
    echo "No installed iPhone simulator with iOS $MIN_MAJOR or later. Install one in Xcode, or set SIMULATOR_ID." >&2
    exit 1
fi

if [[ -n "${DERIVED_DATA_PATH:-}" ]]; then
    DERIVED_DATA="$DERIVED_DATA_PATH"
    mkdir -p "$DERIVED_DATA"
    SCRATCH="$(mktemp -d "${TMPDIR:-/tmp}/dosarcusina-tests.XXXXXX")"
else
    DERIVED_DATA="$(mktemp -d "${TMPDIR:-/tmp}/dosarcusina-tests.XXXXXX")"
    SCRATCH="$DERIVED_DATA"
fi
trap 'rm -rf "$SCRATCH"' EXIT

# The run's deadline counts from here, the build included, and so does the time each line on
# the runner's load gives.
PACE_START=$(date +%s)
export PACE_START
if [[ -n "${RUN_MINUTES:-}" ]]; then
    export STALL_DEADLINE=$(( $(date +%s) + RUN_MINUTES * 60 ))
    export STALL_DEADLINE_MINUTES="$RUN_MINUTES"
fi
TEST_SECONDS=$(( ${TEST_MINUTES:-3} * 60 ))
SECOND_TRY_SECONDS="${SECOND_TRY_SECONDS:-$(( ${SECOND_TRY_MINUTES:-15} * 60 ))}"

RESULTS="${RESULTS_DIR:-$SCRATCH}"
mkdir -p "$RESULTS"
BUILD_LOG="$RESULTS/build.log"
TEST_LOG="$RESULTS/test.log"
RESULT_BUNDLE="$RESULTS/DosarCuSinaTests.xcresult"
# GoldenArchiveTests leaves the golden archives as they should be here when the committed
# ones are out of date, CatalogExportTests the built-in catalog (shared/catalog/),
# TravelExportTests the travel rules (shared/travel/), and a shared-case suite that
# writes there its folder of shared/test-vectors/
# (xcodebuild hands TEST_RUNNER_ variables to the tests without the prefix).
if [[ -n "${RESULTS_DIR:-}" ]]; then
    rm -rf "$RESULTS/golden-archives" "$RESULTS/catalog" "$RESULTS/travel" "$RESULTS/test-vectors"
    export TEST_RUNNER_GOLDEN_ARCHIVES_OUT="$RESULTS/golden-archives"
    export TEST_RUNNER_CATALOG_OUT="$RESULTS/catalog"
    export TEST_RUNNER_TRAVEL_OUT="$RESULTS/travel"
    export TEST_RUNNER_VECTORS_OUT="$RESULTS/test-vectors"
fi

# The build and the tests run apart (build-for-testing, then test-without-building), so each
# is watched for what can go wrong in it: the watchdog (tests/stall-watchdog.sh) stops a build
# whose log stays quiet for STALL_MINUTES, however long it takes while it writes, and tests
# whose log stays quiet, or that stop moving, for STALL_MINUTES, or whose first test doesn't
# begin within FIRST_TEST_MINUTES of their start, or a run still going at RUN_MINUTES; it says
# which test hung, and never waits for a run that won't stop. (STALL_SECONDS and
# FIRST_TEST_SECONDS, in seconds, are for its test, tests/test-run-guards-test.sh.)
STALL_SECONDS="${STALL_SECONDS:-$(( ${STALL_MINUTES:-10} * 60 ))}"
FIRST_TEST_SECONDS="${FIRST_TEST_SECONDS:-$(( ${FIRST_TEST_MINUTES:-10} * 60 ))}"
# The simulator's log kept for a test that hit its allowance reaches back to before it began.
SIM_LOG_MINUTES="${SIM_LOG_MINUTES:-$(( ${TEST_MINUTES:-3} + 1 ))}"
# shellcheck source=tests/stall-watchdog.sh
source "$REPO_ROOT/tests/stall-watchdog.sh"
# shellcheck source=tests/quiet-simulator.sh
source "$REPO_ROOT/tests/quiet-simulator.sh"
# From here the quieting may run, so the end stops it too.
trap 'stop_quieting; rm -rf "$SCRATCH"' EXIT

# Run only through run_watched, which starts it in a process of its own: exec makes that
# process xcodebuild itself, so the watchdog's signals and its "still running" reach xcodebuild.
xcodebuild_for() {
    exec xcodebuild "$1" \
        -project "$PROJECT" \
        -scheme DosarCuSina \
        -destination "id=$DEVICE" \
        -derivedDataPath "$DERIVED_DATA" \
        "${@:2}" \
        CODE_SIGNING_ALLOWED=NO
}
run_the_tests() {
    rm -rf "$RESULT_BUNDLE"
    run_watched tests xcodebuild_for test-without-building \
        -resultBundlePath "$RESULT_BUNDLE" \
        -parallel-testing-enabled NO \
        -test-timeouts-enabled YES \
        -default-test-execution-time-allowance "$TEST_SECONDS" \
        -maximum-test-execution-time-allowance "$TEST_SECONDS" \
        -collect-test-diagnostics never
}

# The five tests that took longest, from Swift Testing's "passed after N seconds", so every
# run shows where its time went.
slowest_tests() {
    [[ -f "$1" ]] || return 0
    local lines
    lines=$(sed -nE 's/.*(✔|✘) (Test .*) (passed|failed) after ([0-9.]+) seconds.*/\4 \2/p' "$1" |
        grep -vE '^[0-9.]+ Test run with' | sort -rn | head -n 5 || true)
    [[ -n "$lines" ]] || return 0
    echo "The slowest tests, in seconds:"
    sed 's/^/  /' <<<"$lines"
}

echo "iOS tests on $DESCRIPTION"
set +e
start_quieting "$DEVICE" "$RESULTS/quiet-simulator.log"
LOG="$BUILD_LOG"
run_watched build xcodebuild_for build-for-testing
STATUS=$WATCHED_STATUS
pace_line "The build has ended."
if [[ $STATUS -eq 0 ]]; then
    finish_quieting
    LOG="$TEST_LOG"
    run_the_tests
    # A simulator that never started the tests is started afresh and given one more try; the
    # build is done, so the second try is the tests alone. Only when the run has time left for
    # a whole one: a try that can't finish only holds the runner.
    if [[ $STALL_KIND == never-started && $STALL_LEFT_BEHIND == false ]]; then
        left=$(( ${STALL_DEADLINE:-0} - $(date +%s) ))
        if [[ -n "${STALL_DEADLINE:-}" ]] && (( left < SECOND_TRY_SECONDS )); then
            echo "No second try: $(( left / 60 )) min of the run's $RUN_MINUTES min is left, and a try needs $(( SECOND_TRY_SECONDS / 60 )) min." >&2
        else
            echo "Starting the simulator afresh and trying once more." >&2
            mv "$TEST_LOG" "$RESULTS/test-first-try.log"
            bounded_call 60 xcrun simctl shutdown "$DEVICE" >/dev/null
            run_the_tests
        fi
    fi
    STATUS=$WATCHED_STATUS
fi
set -e
# Why the watchdog stopped the run, in a few words.
stopped_because() {
    if [[ $STALL_KIND == deadline ]]; then
        echo "the run was still going after its $RUN_MINUTES min"
    else
        echo "something hung for $(stall_minutes)"
    fi
}
if [[ $STALL_LEFT_BEHIND == true ]]; then
    # Something of the run is still there; nothing after it can be trusted to finish.
    grep -E "^✘ |^↳ " "$LOG" || true
    echo "iOS tests stopped: $(stopped_because) and didn't stop when asked (which test is said above)." >&2
    [[ -n "${RESULTS_DIR:-}" ]] && echo "The full log is $LOG." >&2
    exit 1
fi
# Build errors and warnings, each failed test with what it expected, and the verdict.
grep -hE "failed on|error:|warning:|\*\* (TEST|BUILD)" "$BUILD_LOG" "$TEST_LOG" 2>/dev/null | sort -u || true
grep -E "^✘ |^↳ " "$TEST_LOG" 2>/dev/null || true
slowest_tests "$TEST_LOG"

# Every string is in its String Catalog, and every counted one has plural forms.
# The build wrote each file's localizable strings, integers marked, to DerivedData;
# the checks read them against the catalogs.
# A run stopped at its deadline has no time left for them: the job keeps the rest for its
# results.
CATALOGS=0
PLURALS=0
WARNINGS=0
if [[ $STALL_KIND == deadline ]]; then
    echo "The catalog, plural and warning checks are left for the next run: this one is out of time." >&2
else
    "$REPO_ROOT/scripts/warnings-check.sh" "$BUILD_LOG" || WARNINGS=$?
    if [[ -d "$DERIVED_DATA/Build/Intermediates.noindex" ]]; then
        python3 "$REPO_ROOT/scripts/catalog-check.py" "$DERIVED_DATA" \
            ${RESULTS_DIR:+--write-to "$RESULTS/string-catalogs"} || CATALOGS=$?
        python3 "$REPO_ROOT/scripts/plural-check.py" "$DERIVED_DATA" || PLURALS=$?
    fi
fi

if [[ $STATUS -ne 0 ]]; then
    if [[ $STALL_REPORTED == true ]]; then
        echo "iOS tests stopped: $(stopped_because) (which test is said above)." >&2
    else
        echo "iOS tests failed (exit $STATUS)." >&2
    fi
    [[ -n "${RESULTS_DIR:-}" ]] && echo "The full logs are $BUILD_LOG and $TEST_LOG, the result bundle $RESULT_BUNDLE." >&2
    if [[ -d "$RESULTS/golden-archives" ]]; then
        echo "The golden archives are out of date; made afresh in $RESULTS/golden-archives (copy over shared/fixtures/golden/ios/ and review the diff of expected/)." >&2
    fi
    if [[ -d "$RESULTS/test-vectors" ]]; then
        echo "Shared test cases are out of date; made afresh in $RESULTS/test-vectors (copy each folder over shared/test-vectors/ and review the diff)." >&2
    fi
    exit "$STATUS"
fi
if [[ $CATALOGS -ne 0 ]]; then
    exit "$CATALOGS"
fi
if [[ $PLURALS -ne 0 ]]; then
    exit "$PLURALS"
fi
if [[ $WARNINGS -ne 0 ]]; then
    exit "$WARNINGS"
fi

if [[ "$RUN_ANDROID" == true ]]; then
    echo "The first Android version's Room scripts"
    python3 "$REPO_ROOT/tests/legacy/android/run_room_tests.py"
    python3 "$REPO_ROOT/tests/legacy/android/adversarial_room_stress_test.py"
fi
