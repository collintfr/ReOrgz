#!/usr/bin/env bash
# Tests the app on an Android emulator. It has two parts:
#   app    a server at home and an update. GitHub runs this on every push.
#   alarm  an alarm, a restart, and another alarm. GitHub runs this once a week.
# Without a part, it runs both.
set -euo pipefail
part=${1:-both}
app=com.collintfr.reorgz
run() {
  local out
  out=$(adb shell am instrument -w -e class "$app.PhoneTest#$1" "$app.test/androidx.test.runner.AndroidJUnitRunner")
  echo "$out"
  grep -q "^OK (1 test)" <<<"$out"
}
# On a slow machine, the emulator's own home screen sometimes stops for a while, and Android's message about it covers the app.
# If ReOrgz itself stops, its test still fails.
adb shell settings put global hide_error_dialogs 1
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
folder=/sdcard/Documents/org-test
adb shell mkdir -p $folder
adb shell "printf '* TODO Buy milk\nSCHEDULED: <%s>\n' \$(date +%F) > $folder/home.org"
mkdir -p build/phone
run youPickAFolder || { adb exec-out screencap -p > build/phone/pick-a-folder.png; exit 1; }
adb shell cat $folder/home.org | grep "DONE Buy milk"
adb shell "cat '$folder/sub/made here.org'" | grep "From the app"
if [ "$part" != alarm ]; then
  # A Git server that lets in only the key from pairing, like the user's own.
  home=$(mktemp -d)
  git init -q --bare -b main "$home/notes.git"
  ssh-keygen -q -t ed25519 -N '' -f "$home/host"
  printf '%s\n' "Port 2222" "HostKey $home/host" "AuthorizedKeysFile $home/keys" "StrictModes no" "PasswordAuthentication no" "UsePAM no" "PidFile none" > "$home/config"
  "$(PATH=$PATH:/usr/sbin command -v sshd)" -D -e -f "$home/config" 2> build/phone/ssh.log & ssh=$!
  PHONE_KEYS="$home/keys" NOTES_ADDRESS="ssh://$(id -un)@10.0.2.2:2222$home/notes.git" python3 scripts/home_server.py & server=$!
  trap 'kill $server $ssh' EXIT
  run yourServerAnswers || { adb exec-out screencap -p > build/phone/chat.png; exit 1; }
  git --git-dir "$home/notes.git" show main:home.org | grep "Buy milk"
  # An install over the old app stops the test, so compare the install times instead.
  installed() { adb shell dumpsys package $app | grep -m1 lastUpdateTime; }
  adb shell appops set $app REQUEST_INSTALL_PACKAGES allow
  before=$(installed)
  run anUpdateInstalls || true
  sleep 5
  after=$(installed)
  if [ "$before" = "$after" ]; then echo "The update didn't install."; adb exec-out screencap -p > build/phone/update.png; adb logcat -d | grep -i reorgz | tail -40; exit 1; fi
fi
if [ "$part" = app ]; then exit 0; fi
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
