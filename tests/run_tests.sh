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

RESULTS="${RESULTS_DIR:-$SCRATCH}"
mkdir -p "$RESULTS"
LOG="$RESULTS/test.log"
RESULT_BUNDLE="$RESULTS/DosarCuSinaTests.xcresult"
rm -rf "$RESULT_BUNDLE"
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

# A test that never ends would hold the run until the job's own limit stops it, with
# nothing to show for it. xcodebuild writes to its log the whole time it works (each file it
# compiles, each test as it starts and ends), so a log that stops growing for STALL_MINUTES
# means something hangs: the watchdog says which tests started and never ended, keeps the
# stacks of this simulator's test host in the results, and stops the run, which then fails.
STALL_MINUTES="${STALL_MINUTES:-10}"
STALLED="$SCRATCH/stalled"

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

report_stall() {
    echo "Nothing new in the test log for $STALL_MINUTES min, so something hangs. Stopping the run." >&2
    echo "Tests that started and never ended:" >&2
    unfinished_tests "$LOG" >&2
    echo "The last lines of the log:" >&2
    tail -n 30 "$LOG" >&2 || true
    # Only this run's simulator: its test host runs from that device's own folder.
    local pid
    for pid in $(pgrep -f "$DEVICE/.*DosarCuSina\.app/DosarCuSina" || true); do
        sample "$pid" 5 -file "$RESULTS/hang-stacks-$pid.txt" >/dev/null 2>&1 || continue
        echo "Where the test host (process $pid) is, kept in $RESULTS/hang-stacks-$pid.txt:" >&2
        sed -n '/^Call graph:/,/^Total number in stack/p' "$RESULTS/hang-stacks-$pid.txt" | head -n 150 >&2
    done
}

watch_for_stall() {
    local build=$1 last=-1 quiet=0 size
    while kill -0 "$build" 2>/dev/null; do
        sleep 30
        size=$(stat -f %z "$LOG" 2>/dev/null || echo 0)
        if [[ "$size" == "$last" ]]; then quiet=$((quiet + 30)); else quiet=0; last=$size; fi
        if (( quiet >= STALL_MINUTES * 60 )); then
            touch "$STALLED"
            report_stall || true
            pkill -TERM -P "$build" 2>/dev/null || true
            kill -TERM "$build" 2>/dev/null || true
            sleep 30
            pkill -KILL -P "$build" 2>/dev/null || true
            kill -KILL "$build" 2>/dev/null || true
            return 0
        fi
    done
}

echo "iOS tests on $DESCRIPTION"
set +e
xcodebuild test \
    -project "$PROJECT" \
    -scheme DosarCuSina \
    -destination "id=$DEVICE" \
    -derivedDataPath "$DERIVED_DATA" \
    -resultBundlePath "$RESULT_BUNDLE" \
    -parallel-testing-enabled NO \
    CODE_SIGNING_ALLOWED=NO > "$LOG" 2>&1 &
BUILD=$!
watch_for_stall "$BUILD" &
WATCHDOG=$!
# A script's background work doesn't get Ctrl-C or the runner's stop: pass them on.
trap 'kill "$BUILD" "$WATCHDOG" 2>/dev/null; exit 130' INT TERM
wait "$BUILD"
STATUS=$?
kill "$WATCHDOG" 2>/dev/null
pkill -P "$WATCHDOG" 2>/dev/null
wait "$WATCHDOG" 2>/dev/null
trap - INT TERM
if [[ -f "$STALLED" && $STATUS -eq 0 ]]; then
    STATUS=1
fi
set -e
# Build errors and warnings, each failed test with what it expected, and the verdict.
grep -E "failed on|error:|warning:|\*\* TEST" "$LOG" | sort -u || true
grep -E "^✘ |^↳ " "$LOG" || true

# Every string is in its String Catalog, and every counted one has plural forms.
# The build wrote each file's localizable strings, integers marked, to DerivedData;
# the checks read them against the catalogs.
CATALOGS=0
PLURALS=0
WARNINGS=0
"$REPO_ROOT/scripts/warnings-check.sh" "$LOG" || WARNINGS=$?
if [[ -d "$DERIVED_DATA/Build/Intermediates.noindex" ]]; then
    python3 "$REPO_ROOT/scripts/catalog-check.py" "$DERIVED_DATA" \
        ${RESULTS_DIR:+--write-to "$RESULTS/string-catalogs"} || CATALOGS=$?
    python3 "$REPO_ROOT/scripts/plural-check.py" "$DERIVED_DATA" || PLURALS=$?
fi

if [[ $STATUS -ne 0 ]]; then
    if [[ -f "$STALLED" ]]; then
        echo "iOS tests stopped: something hung for $STALL_MINUTES min (which test is said above)." >&2
    else
        echo "iOS tests failed (exit $STATUS)." >&2
    fi
    [[ -n "${RESULTS_DIR:-}" ]] && echo "The full log is $LOG, the result bundle $RESULT_BUNDLE." >&2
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
