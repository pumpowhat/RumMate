#!/usr/bin/env bash
set -euo pipefail

mkdir -p acceptance-artifacts
(
  cd backend
  exec node dist/main.js
) > acceptance-artifacts/backend.log 2>&1 &
backend_pid=$!
trap 'kill "$backend_pid" 2>/dev/null || true' EXIT
trap 'adb -s emulator-5564 exec-out screencap -p > acceptance-artifacts/failure.png || true; adb -s emulator-5564 shell cat /data/local/tmp/f9-ui.xml > acceptance-artifacts/failure.xml || true; adb -s emulator-5564 logcat -d -s AndroidRuntime > acceptance-artifacts/android-runtime.log || true' ERR
curl --silent --fail --retry 20 --retry-delay 1 --retry-connrefused http://127.0.0.1:3000/health > /dev/null
python3 -u acceptance/f9-polls.py
