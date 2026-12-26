#!/usr/bin/env bash
set -euo pipefail
package=pro.nrtstudio.kaithub.preview
activity="$package/me.rerere.rikkahub.RouteActivity"

# The same Compose resource ID is used by the existing Android baseline profile.
wait_for_chat() {
  local deadline=$((SECONDS + 90))
  while ((SECONDS < deadline)); do
    if adb shell uiautomator dump /sdcard/kaithub-window.xml >/dev/null 2>&1 &&
       adb shell cat /sdcard/kaithub-window.xml | grep 'resource-id="chat_input"' >/dev/null; then
      return 0
    fi
    sleep 1
  done
  adb shell dumpsys activity activities | grep mResumed || true
  adb logcat -d -b crash -t 200
  return 1
}

first_install_time() {
  adb shell dumpsys package "$package" | awk '/firstInstallTime=/ && !seen++ { print }'
}

if [[ $# -eq 2 ]]; then
  adb install -g "$2"
  before=$(first_install_time)
  test -n "$before"
  adb install -r -g "$1"
  test "$(first_install_time)" = "$before"
else
  adb install -g "$1"
fi
adb shell am start -W -n "$activity"
wait_for_chat
pid=$(adb shell pidof "$package" | tr -d '\r')
test -n "$pid"
adb shell input keyevent KEYCODE_HOME
# Allow ProcessLifecycleOwner to dispatch ON_STOP before checking the process.
sleep 3
test "$(adb shell pidof "$package" | tr -d '\r')" = "$pid"
adb shell am start -W -a android.intent.action.VIEW -c android.intent.category.BROWSABLE \
  -d 'pro.nrtstudio.kaithub.auth://telegram/complete' -p "$package"
wait_for_chat
test "$(adb shell pidof "$package" | tr -d '\r')" = "$pid"
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n "$activity"
wait_for_chat
test "$(adb shell pidof "$package" | tr -d '\r')" = "$pid"
