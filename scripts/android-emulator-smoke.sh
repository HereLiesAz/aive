#!/usr/bin/env bash
# Emulator launch smoke test, run inside reactivecircus/android-emulator-runner (see android-ci.yml).
# Installs the GitHub-flavor debug APK, starts MainActivity, and requires the app process to be
# alive SMOKE_SECONDS later. Always writes the logcat to emulator-smoke-logcat.txt.
set -u
APP_ID="${APP_ID:-com.hereliesaz.aive}"
SECONDS_TO_WATCH="${SMOKE_SECONDS:-20}"
APK=$(ls androidApp/build/outputs/apk/github/debug/*.apk 2>/dev/null | head -1)
if [ -z "$APK" ]; then echo "No debug APK found"; exit 1; fi

adb logcat -c
fail() {
  echo "SMOKE FAIL: $1"
  adb logcat -d > emulator-smoke-logcat.txt 2>&1
  exit 1
}

adb install -r -t "$APK" || fail "install failed"
adb shell am start -W -n "$APP_ID/.MainActivity" || fail "am start failed"
sleep "$SECONDS_TO_WATCH"
PID=$(adb shell pidof "$APP_ID" | tr -d '\r')
[ -n "$PID" ] || fail "process $APP_ID not alive after ${SECONDS_TO_WATCH}s"
if adb logcat -d | grep -q "FATAL EXCEPTION"; then fail "FATAL EXCEPTION in logcat"; fi

adb logcat -d > emulator-smoke-logcat.txt 2>&1
echo "SMOKE OK: $APP_ID alive (pid $PID) after ${SECONDS_TO_WATCH}s"
