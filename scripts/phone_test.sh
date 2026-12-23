#!/usr/bin/env bash
# Picks a folder on an Android emulator, rings an alarm, restarts, and checks that the next alarm rings.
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
folder=/sdcard/Documents/org-test
adb shell mkdir -p $folder
adb shell "printf '* TODO Buy milk\nSCHEDULED: <%s>\n' \$(date +%F) > $folder/home.org"
mkdir -p build/phone
run youPickAFolder || { adb exec-out screencap -p > build/phone/pick-a-folder.png; exit 1; }
adb shell cat $folder/home.org | grep "DONE Buy milk"
adb shell "cat '$folder/sub/made here.org'" | grep "From the app"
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
