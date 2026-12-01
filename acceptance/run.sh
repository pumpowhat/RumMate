#!/usr/bin/env bash
set -euo pipefail

export RUMMATE_ADB=adb
export RUMMATE_SHOTS="$PWD/acceptance-artifacts"
mkdir -p "$RUMMATE_SHOTS"

capture_failure() {
  adb -s emulator-5564 exec-out screencap -p > "$RUMMATE_SHOTS/last-screen.png" || true
  adb -s emulator-5564 shell cat /data/local/tmp/rummate-navigation.xml > "$RUMMATE_SHOTS/navigation.xml" || true
  adb -s emulator-5564 shell cat /data/local/tmp/rummate-preview.xml > "$RUMMATE_SHOTS/preview.xml" || true
  adb -s emulator-5564 logcat -d -s AndroidRuntime > "$RUMMATE_SHOTS/android-runtime.log" || true
}
trap capture_failure ERR

python3 -u acceptance/previews.py android/app/build/outputs/apk/debug/app-debug.apk
python3 -u acceptance/navigation.py
