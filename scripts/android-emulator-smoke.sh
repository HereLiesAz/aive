#!/usr/bin/env bash
# Emulator smoke test, run inside reactivecircus/android-emulator-runner (see android-ci.yml).
#
# Flow: install the GitHub-flavor debug APK -> cold start -> the app's activity is the resumed one and its window has content ->
# HOME and bring it back (resume) -> force-stop and cold start again (second launch reads what the first wrote) -> no crash, no ANR,
# the process is alive after each step. Always writes the logcat to emulator-smoke-logcat.txt.
set -u
APP_ID="${APP_ID:-com.hereliesaz.aive}"
SECONDS_TO_WATCH="${SMOKE_SECONDS:-20}"
APK=$(ls androidApp/build/outputs/apk/github/debug/*.apk 2>/dev/null | head -1)
if [ -z "$APK" ]; then echo "No debug APK found"; exit 1; fi

adb logcat -c
fail() {
  echo "SMOKE FAIL: $1"
  adb logcat -d > emulator-smoke-logcat.txt 2>&1
  adb exec-out screencap -p > emulator-smoke-screen.png 2>/dev/null || true
  exit 1
}

# `am start` exits 0 even when it cannot start the activity, so its text is what says whether it did.
launch() {
  local out
  out=$(adb shell am start -W -n "$APP_ID/.MainActivity" 2>&1 | tr -d '\r') || fail "am start failed ($1)"
  echo "$out"
  if echo "$out" | grep -qE "^Error|Exception|Status: (timeout|error)"; then fail "the activity did not start ($1)"; fi
}

# The app's process is alive, the logcat holds no crash or ANR of it, and its activity is the resumed one.
check_alive() {
  local pid
  pid=$(adb shell pidof "$APP_ID" | tr -d '\r')
  [ -n "$pid" ] || fail "process $APP_ID not alive ($1)"
  if adb logcat -d | grep -E "FATAL EXCEPTION|ANR in" | grep -q .; then
    if adb logcat -d | grep -E -A3 "FATAL EXCEPTION|ANR in" | grep -q "$APP_ID"; then fail "crash or ANR of $APP_ID in logcat ($1)"; fi
  fi
  adb shell dumpsys activity activities | tr -d '\r' | grep -E "mResumedActivity|topResumedActivity" | grep -q "$APP_ID" ||
    fail "$APP_ID is not the resumed activity ($1)"
  echo "ok: alive (pid $pid) and resumed ($1)"
}

# The window has drawn something: a UI dump of the foreground window carries the app's package on at least one node.
check_window() {
  adb shell uiautomator dump /sdcard/aive-ui.xml >/dev/null 2>&1 || true
  adb pull /sdcard/aive-ui.xml emulator-smoke-ui.xml >/dev/null 2>&1 || fail "no UI dump ($1)"
  grep -q "package=\"$APP_ID\"" emulator-smoke-ui.xml || fail "the window shows no content of $APP_ID ($1)"
  echo "ok: window has content ($1)"
}

adb install -r -t -g "$APK" || fail "install failed"

# 1. First launch.
launch "first launch"
sleep "$SECONDS_TO_WATCH"
check_alive "first launch"
check_window "first launch"

# 2. Away and back (the activity is stopped and resumed).
adb shell input keyevent KEYCODE_HOME
sleep 3
launch "resume"
sleep 5
check_alive "resume"

# 3. Cold start again, on what the first run wrote.
adb shell am force-stop "$APP_ID"
sleep 2
launch "second cold start"
sleep "$SECONDS_TO_WATCH"
check_alive "second cold start"
check_window "second cold start"

adb logcat -d > emulator-smoke-logcat.txt 2>&1
echo "SMOKE OK: $APP_ID launched, resumed and cold-started twice without a crash"
