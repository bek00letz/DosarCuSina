#!/usr/bin/env bash
# Draws what Google Play's screenshots show beside the household's data (PawPaw's photo, the
# specimen passport page, the practice invoice the capture scene reads) with the iPhone app's own
# drawing code: compiles ios/DosarCuSina/Services/Screenshots/ScreenshotPictures.swift and
# ios/DosarCuSina/Views/Onboarding/SampleInvoice.swift with marketing/screenshot-pictures/main.swift
# and runs it. Needs a Mac (Core Graphics).
#
#   scripts/screenshot-pictures.sh <household.json> <output folder>
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d "${TMPDIR:-/tmp}/dosar-pictures.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT
swiftc -D DEBUG -O -o "$WORK/pictures" \
  "$REPO_ROOT/ios/DosarCuSina/Services/Screenshots/ScreenshotPictures.swift" \
  "$REPO_ROOT/ios/DosarCuSina/Views/Onboarding/SampleInvoice.swift" \
  "$REPO_ROOT/marketing/screenshot-pictures/main.swift"
"$WORK/pictures" "$@"
