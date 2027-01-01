# Starts the packaged desktop app on a virtual screen, and uses it with a real mouse and keyboard.
{ runCommand, reorgz, xvfb-run, openbox, xdotool, imagemagick, makeFontsConf, dejavu_fonts }:
runCommand "reorgz-desktop-test" {
  nativeBuildInputs = [ reorgz xvfb-run openbox xdotool imagemagick ];
  FONTCONFIG_FILE = makeFontsConf { fontDirectories = [ dejavu_fonts ]; };
} ''
  export HOME=$PWD/home XDG_DATA_HOME=$PWD/home/data
  mkdir -p $out home/notes home/data/reorgz
  printf '* Garden\n' > home/notes/home.org
  echo "{\"folder\":\"$HOME/notes\",\"ready\":true}" > home/data/reorgz/settings.json

  cat > use.sh <<'X'
  set -euo pipefail
  fail() { echo "$1"; import -window root $out/fault.png || true; cat app.log; grep -r "" home/notes || true; exit 1; }
  waitFor() { for _ in $(seq 120); do if eval "$2" > /dev/null 2>&1; then return; fi; sleep 0.25; done; fail "$1"; }
  start() {
    reorgz > app.log 2>&1 &
    app=$!
    waitFor "The window didn't open." "xdotool search --name '^ReOrgz\$'"
    window=$(xdotool search --name '^ReOrgz$' | tail -1)
    sleep 3
    xdotool windowsize --sync $window 1280 800 || true
    xdotool windowmove $window 0 0 windowactivate $window
    sleep 1
  }
  close() {
    xdotool windowquit $window
    waitFor "The app didn't close." "! kill -0 $app"
    wait $app || fail "The app stopped with a fault."
  }
  write() {
    sleep 1
    xdotool type --delay 30 "$1"
    sleep 0.5
    xdotool key ctrl+Return
    waitFor "The note \"$1\" isn't in the file." "grep -rx '\* TODO $1' home/notes"
  }

  openbox &
  start
  # With the keyboard.
  xdotool key ctrl+n
  write "Book the dentist"
  # With the mouse, on "New note" in the left bar.
  xdotool mousemove 75 103
  sleep 0.3
  xdotool click 1
  write "Buy seeds"
  sleep 1
  import -window root $out/window.png
  close
  # The second start finds everything again.
  start
  close
  [ "$(cat home/notes/home.org)" = "* Garden" ] || fail "The app changed a file that you didn't edit."
  X
  xvfb-run -s "-screen 0 1280x820x24" bash use.sh
''
