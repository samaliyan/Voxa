#!/usr/bin/env bash
# Full test on a running emulator (see .github/workflows/ui-test.yml). Screenshots, UI dumps, the report
# and the log go to tests/ui/out. Exit code = number of failed checks.
set -uo pipefail
API="${1:-0}"
cd "$(dirname "$0")"
OUT="$PWD/out"; rm -rf "$OUT"; mkdir -p "$OUT"
PKG=io.github.samaliyan.voxa
APK=../../app/build/outputs/apk/debug/app-debug.apk
FAILS=0
log() { echo "[ui] $*" | tee -a "$OUT/report.txt"; }
fail() { log "FAIL: $*"; FAILS=$((FAILS+1)); }

dump() {
  timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; timeout 15 adb exec-out cat /sdcard/ui.xml > "$OUT/.ui.xml"
  if grep -q "t responding" "$OUT/.ui.xml" 2>/dev/null; then
    local w; w=$(python3 find_node.py "$OUT/.ui.xml" "Wait")
    [ -n "$w" ] && { echo "[ui] (closed a system 'not responding' dialog)" >> "$OUT/report.txt"; adb shell input tap $w; sleep 2; }
    timeout 30 adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; timeout 15 adb exec-out cat /sdcard/ui.xml > "$OUT/.ui.xml"
  fi
}
shot() {
  sleep "${2:-1.5}"
  adb exec-out screencap -p > "$OUT/$1.png"
  dump; cp "$OUT/.ui.xml" "$OUT/$1.xml"
  python3 check_layout.py "$OUT/$1.xml" "$PKG" >> "$OUT/report.txt" || fail "layout problem on $1"
  log "shot $1"
}
nfind() { dump; python3 find_node.py "$OUT/.ui.xml" "$1" "${2:-}"; }
tap() {
  local p; p=$(nfind "$1" "${2:-}")
  if [ -z "$p" ]; then fail "cannot find '$1'"; return 1; fi
  adb shell input tap $p; sleep 1.2; return 0
}
expect() { [ -n "$(nfind "$1" "${2:-}")" ] && log "ok: sees '$1'" || fail "expected '$1' on screen"; }
wait_for() {
  local t="${3:-20}"
  for i in $(seq 1 "$t"); do [ -n "$(nfind "$1" "${2:-}")" ] && { log "ok: sees '$1'"; return 0; }; sleep 1; done
  fail "expected '$1' within ${t}s"; return 1
}
back() { adb shell input keyevent KEYCODE_BACK; sleep 1.2; }
open_app() { adb shell am start -f 0x14000000 -n "$PKG/.MainActivity" > /dev/null; sleep 3; }
# adb shell joins its arguments into one command line, so the script is quoted once more
app_sh() { adb shell "run-as $PKG sh -c '$1'"; }
index() { app_sh 'cat files/transcripts/index.json 2>/dev/null'; }

log "API $API"
adb install -r "$APK" || { echo "install failed"; exit 1; }
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null
adb logcat -c

# 1. first start, no model yet
adb shell cmd uimode night no
open_app
shot 01-home-empty
expect "Voxa"
expect "دانلود مدل"
tap "دانلود مدل" && { shot 02-models; back; }
tap "تنظیمات" && { shot 03-settings; adb shell input swipe 540 1700 540 500 400; shot 04-settings-bottom; back; }

# 2. a small model, as if imported (the real ones are too big for the test)
adb push models/ggml-tiny.bin /data/local/tmp/m.bin > /dev/null && adb shell chmod 644 /data/local/tmp/m.bin
app_sh 'mkdir -p files/models && cp /data/local/tmp/m.bin files/models/custom.bin && ls -l files/models' | tee -a "$OUT/report.txt"
open_app
shot 05-home-model-ready

# 3. share a recording into the app, as a recorder app would
adb push models/jfk.wav /sdcard/Download/jfk.wav > /dev/null
adb shell content call --method scan_volume --uri content://media --arg external_primary > /dev/null 2>&1
sleep 3
MID=$(adb shell content query --uri content://media/external/file --projection _id --where "\"_display_name='jfk.wav'\"" | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1)
log "media id: ${MID:-none}"
[ -n "$MID" ] || fail "recording not in the media store"
adb shell am start -a android.intent.action.SEND -t audio/wav --grant-read-uri-permission \
  --eu android.intent.extra.STREAM "content://media/external/file/$MID" -n "$PKG/.MainActivity" > /dev/null
sleep 3
shot 06-sheet
expect "jfk.wav"
tap "آنلاین · Groq" && shot 07-sheet-online
tap "روی گوشی · آفلاین"
tap "English"
shot 08-sheet-ready
tap "شروع تبدیل"
shot 09-working 2
done=0
for i in $(seq 1 240); do
  if index | grep -q '"status":"done"'; then done=1; break; fi
  if index | grep -q '"status":"failed"'; then break; fi
  [ "$i" = 6 ] && shot 10-progress 0
  sleep 1
done
index > "$OUT/index.json"
[ "$done" = 1 ] && log "ok: transcription finished" || fail "transcription did not finish: $(cat "$OUT/index.json")"
grep -qi "ask not what your country" "$OUT/index.json" && log "ok: text recognised" || fail "expected sentence not in the result"
shot 11-home-done

# 4. the transcript
tap "jfk" && {
  shot 12-transcript
  expect "ask not" "(?i)ask not"
  tap "پخش" && { sleep 2; shot 13-playing 0; tap "توقف پخش"; }
  tap "گزینه‌های بیشتر" && { shot 14-menu; back; }
  tap "جستجو" && { adb shell input text "country"; shot 15-search; back; back; }
  back
}

# 5. dark mode
adb shell cmd uimode night yes
sleep 2
open_app
shot 20-dark-home
tap "jfk" && { shot 21-dark-transcript; back; }
tap "تنظیمات" && { shot 22-dark-settings; back; }
adb shell cmd uimode night no

# 6. crashes
adb logcat -d > "$OUT/logcat.txt"
if grep -q "FATAL EXCEPTION\|Fatal signal" "$OUT/logcat.txt"; then
  fail "the app crashed (see logcat.txt)"
  grep -A30 "FATAL EXCEPTION\|Fatal signal" "$OUT/logcat.txt" | head -80 >> "$OUT/report.txt"
fi
grep "Voxa" "$OUT/logcat.txt" | tail -40 >> "$OUT/report.txt"
log "done: $FAILS failed"
exit "$FAILS"
