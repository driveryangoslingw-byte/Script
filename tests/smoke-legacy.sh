#!/usr/bin/env bash
set -euo pipefail
pkg=org.familycontrol.legacy
activity="$pkg/org.familycontrol.tablet.MainActivity"
adb install -r app-debug.apk
adb shell am start -W -n "$activity" | tee launch.txt
grep -q 'Status: ok' launch.txt
sleep 4
adb shell pidof "$pkg" >/dev/null 2>&1 || adb shell ps | grep -q "$pkg"
adb shell uiautomator dump /sdcard/family-control.xml >/dev/null
adb pull /sdcard/family-control.xml family-control.xml >/dev/null
grep -q 'Family Control Legacy' family-control.xml
adb shell am force-stop "$pkg"
adb shell am start -W -n "$activity" | grep -q 'Status: ok'
adb reboot
adb wait-for-device
for i in $(seq 1 90); do
  [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break
  sleep 2
done
adb shell input keyevent 82 || true
adb shell am start -W -n "$activity" | grep -q 'Status: ok'
sleep 4
adb shell pidof "$pkg" >/dev/null 2>&1 || adb shell ps | grep -q "$pkg"
echo "Install, startup, restart and post-reboot startup smoke test passed; no paired-device tests."
