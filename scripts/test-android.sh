#!/bin/sh
# Offline local development verification, not a release or runtime attestation.
set -eu
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME to the installed Android SDK}"
: "${GRADLE:?Set GRADLE to the qualified Gradle executable}"
case "$GRADLE" in /*) ;; *) echo "GRADLE must be an absolute executable path" >&2; exit 2;; esac
test -x "$GRADLE"
signer="$ANDROID_HOME/build-tools/36.0.0/apksigner"
test -x "$signer"
sh scripts/test-core.sh
python3 -B scripts/test_android_reports.py
started=$(python3 -c 'import time; print(time.time_ns())')
"$GRADLE" --offline --no-daemon --max-workers=2 --rerun-tasks :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
python3 -B scripts/verify_android_reports.py --not-before-ns "$started"
"$signer" verify --verbose app/build/outputs/apk/debug/app-debug.apk
