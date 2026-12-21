#!/usr/bin/env bash
# Keeps what a failed or stopped iPhone test run leaves in its results folder small enough to
# upload within the job's time: a run that wrote the same thing over and over can leave a log
# of gigabytes, and its result bundle holds a copy of it.
#
#   tests/keep-results-small.sh <results folder>
#
#   - a log (build.log, test.log, …) over LOG_KEEP_MB (default 50) keeps its first LOG_HEAD_MB
#     (default 5) and its end, with a line saying how much was left out between them;
#   - the result bundle over BUNDLE_KEEP_MB (default 300) is left out, with a note saying so;
#   - everything else (the stacks of a hang, catalogs and golden archives made afresh) is kept.
#
# Pinned by tests/test-run-guards-test.sh. Written for bash 3.2 (macOS) and Linux.
set -euo pipefail

results="${1:?Usage: tests/keep-results-small.sh <results folder>}"
LOG_KEEP_MB="${LOG_KEEP_MB:-50}"
LOG_HEAD_MB="${LOG_HEAD_MB:-5}"
BUNDLE_KEEP_MB="${BUNDLE_KEEP_MB:-300}"
mb=$((1024 * 1024))

[[ -d "$results" ]] || exit 0

for log in "$results"/*.log; do
    [[ -f "$log" ]] || continue
    size=$(wc -c <"$log" | tr -d ' ')
    keep=$((LOG_KEEP_MB * mb))
    if (( size > keep )); then
        head_bytes=$((LOG_HEAD_MB * mb))
        tail_bytes=$((keep - head_bytes))
        left_out=$(( (size - head_bytes - tail_bytes) / mb ))
        {
            head -c "$head_bytes" "$log"
            printf '\n… %s MB of the log left out here, to keep it small enough to upload …\n' "$left_out"
            tail -c "$tail_bytes" "$log"
        } >"$log.small"
        mv "$log.small" "$log"
        echo "$(basename "$log") was $((size / mb)) MB: kept its first $LOG_HEAD_MB MB and its last $((tail_bytes / mb)) MB."
    fi
done

for bundle in "$results"/*.xcresult; do
    [[ -d "$bundle" ]] || continue
    size_mb=$(( $(du -sk "$bundle" | cut -f1) / 1024 ))
    if (( size_mb > BUNDLE_KEEP_MB )); then
        rm -rf "$bundle"
        echo "The result bundle $(basename "$bundle") was $size_mb MB, over $BUNDLE_KEEP_MB MB: left out; the log has the run." \
            | tee "$results/result-bundle-left-out.txt"
    fi
done
