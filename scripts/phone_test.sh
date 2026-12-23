#!/usr/bin/env bash
# Rings an alarm on an Android emulator, restarts it, and checks that the next alarm rings.
set -euo pipefail
app=com.collintfr.reorgz
run() {
  local out
  out=$(adb shell am instrument -w -e class "$app.PhoneTest#$1" "$app.test/androidx.test.runner.AndroidJUnitRunner")
  echo "$out"
  grep -q "^OK (1 test)" <<<"$out"
}
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell appops set $app MANAGE_EXTERNAL_STORAGE allow
run anAlarmRingsAndStops
run setAnAlarmForAfterTheRestart
adb reboot
sleep 10
adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 2; done
for _ in $(seq 1 80); do
  if adb shell dumpsys activity services $app | grep -q "RingService"; then
    sleep 3
    mkdir -p build/phone
    adb exec-out screencap -p > build/phone/alarm-after-restart.png
    echo "The alarm rang after the restart."
    exit 0
  fi
  sleep 5
done
adb logcat -d | grep -i reorgz | tail -80
echo "The alarm didn't ring after the restart."
exit 1
