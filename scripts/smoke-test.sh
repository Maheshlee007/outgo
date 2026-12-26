#!/usr/bin/env bash
# Drives the real APK on an emulator, the way a day goes: a bank SMS while the app is closed, "Add" on the notification, the same
# payment seen again in the inbox, a cash expense by hand, a restart and an update. Usage: smoke-test.sh app.apk   (CI: build.yml)
set -uo pipefail
APK=$1 PKG=app.outgo OUT=smoke
mkdir -p $OUT

step() { echo "== $*"; }
shot() { adb exec-out screencap -p > "$OUT/$1.png"; }
fail() { echo "::error::$*"; shot failed; dump; adb logcat -b main,system,radio,crash -d > $OUT/logcat.txt; adb shell dumpsys notification --noredact > $OUT/notifications.txt; exit 1; }
dump() { adb exec-out uiautomator dump /dev/tty 2>/dev/null | sed 's/&amp;/\&/g' > $OUT/ui.xml; }
# see "text" [seconds]: wait until it is on screen
see() { local end=$((SECONDS + ${2:-60})); while ((SECONDS < end)); do dump; grep -qiF -- "$1" $OUT/ui.xml && return 0; sleep 2; done; fail "'$1' is not on screen"; }
# tap "text": the last element with exactly this text or description
tap() { see "$1"; local xy; xy=$(python3 - "$1" $OUT/ui.xml <<'PY'
import re, sys, html
hit = None
for node in re.findall(r"<node [^>]*>", open(sys.argv[2], encoding="utf8").read()):
    a = {k: html.unescape(v) for k, v in re.findall(r'([\w-]+)="([^"]*)"', node)}
    if sys.argv[1].lower() in ((a.get("text") or "").lower(), (a.get("content-desc") or "").lower()):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", a["bounds"]))
        if x2 > x1 and y2 > y1: hit = ((x1 + x2) // 2, (y1 + y2) // 2)
print(*hit if hit else ())
PY
); [ -n "$xy" ] || fail "can't tap '$1'"; adb shell input tap $xy; sleep 2; }
front() { adb shell dumpsys activity activities | grep -E "(topResumedActivity|mResumedActivity)" | grep -q $PKG; }
open() { adb shell am start -W -n $PKG/.MainActivity >/dev/null; }
notes() { adb shell dumpsys notification --noredact; }
# sms TEXT: from a bank's 5-digit number. The emulator can't send from a name (it says OK to "sms pdu" and drops it); see "a named bank" below.
sms() { adb emu sms send 57575 "$1"; }
wait_note() { for _ in $(seq 25); do notes | grep -qF -- "$1" && return 0; sleep 2; done; fail "no notification saying '$1'"; }

step "let the emulator settle"
adb shell settings put global hide_error_dialogs 1 # about other apps; a crash of ours is caught at the end
for _ in $(seq 30); do adb shell uptime | awk -F'load average: ' '{split($2,l,","); exit !(l[1]<4)}' && break; sleep 3; done

step "no internet permission"
adb install "$APK" || fail "install"
adb shell dumpsys package $PKG | grep -E "android.permission.INTERNET" && fail "the app can reach the internet"

step "an update from version 0.1.0 keeps what was saved"
if curl -sfL -o old.apk https://github.com/Maheshlee007/outgo/releases/download/v0.1.0/outgo-v0.1.0.apk; then
  adb uninstall $PKG >/dev/null; adb install old.apk || fail "install 0.1.0"
  open; tap "Start without these"; tap "Add an expense"; sleep 1; adb shell input text 55; adb shell input keyevent BACK; sleep 1; tap "Add"; see "₹55"
  adb install -r "$APK" || fail "update from 0.1.0"
  open; see "₹55"; see "Spending by day"; shot 0-updated
  adb uninstall $PKG >/dev/null; adb install "$APK" || fail "install again"
else fail "could not download version 0.1.0"; fi

step "first start"
for p in RECEIVE_SMS READ_SMS POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p; done
adb shell cmd notification allow_listener $PKG/$PKG.AlertListener
adb logcat -c
open; see "Pay however you like" 90; shot 1-welcome
tap "Start"; see "Nothing here yet"; shot 2-empty

step "bank SMS while the app is closed: one notification, and the OTP is ignored"
adb shell input keyevent HOME; sleep 1; adb shell am kill $PKG; sleep 2
sms "Sent Rs.250.00 From HDFC Bank A/C *1234 To SWIGGY On 26/12/26 Ref 123456789012 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808"
sms "123456 is your OTP for payment of Rs.999 at AMAZON. Do not share."
wait_note "₹250 to Swiggy"; sleep 4
notes | grep -q "₹999" && fail "the OTP was taken for a payment"
adb shell cmd statusbar expand-notifications; sleep 2; shot 3-notification

step "add it from the notification, without opening the app"
dump; grep -qF 'text="Add"' $OUT/ui.xml || { adb shell input swipe 540 500 540 900; sleep 1; }
tap "Add"; adb shell cmd statusbar collapse; sleep 2
open; see "Swiggy"; grep -qF "Not an expense" $OUT/ui.xml && fail "it was added and is still being asked about"; see "₹250"; shot 4-added

step "without SMS access, the messages app's notification does the job"
adb shell pm revoke $PKG android.permission.RECEIVE_SMS; adb shell pm revoke $PKG android.permission.READ_SMS; sleep 3
open; sleep 9 # time for the listener to connect again
adb shell input keyevent HOME; sleep 1
sms "Dear Customer, Acct XXX123 Dr. INR 260.00 on 06/07/26 to CITY CAFE; UPI: 223456789012; Bal INR 12,345.67.Not you? SMS BLOCKUPI to 9999999999-CanaraBank"
wait_note "₹260 to City Cafe"

step "the same SMS read from the inbox is not a second payment"
for p in RECEIVE_SMS READ_SMS; do adb shell pm grant $PKG android.permission.$p; done
open; see "City Cafe"; tap "Settings"; adb shell input swipe 540 1500 540 700; sleep 1
tap "Find past payments"; see "payment"; shot 5-found
tap "What Outgo read"; see "Put in your inbox"; see "A one-time code"; shot 5-log; adb shell input keyevent BACK; sleep 1
adb shell input keyevent BACK; sleep 1; see "City Cafe"; grep -qF "more waiting" $OUT/ui.xml && fail "a payment was asked about twice"
shot 6-ask; tap "Not an expense"; see "Left out"

step "a named bank, missed while Android had the app stopped, is caught up on opening"
adb shell am force-stop $PKG
adb shell cmd appops set com.android.shell WRITE_SMS allow # else Android drops the write without a word
adb shell "content insert --uri content://sms/inbox --bind address:s:VM-HDFCBK --bind date:l:$(date +%s)000 --bind body:s:'Sent Rs.180.00 From HDFC Bank A/C *1234 To CITY PHARMACY On 26/12/26 Ref 323456789012 Not You? Call 18002586161'"
adb shell "content query --uri content://sms/inbox --projection address" | grep -q VM-HDFCBK || fail "the test could not put a message in the inbox"
open; see "City Pharmacy"; see "₹180"; tap "Not an expense"; see "Left out"

step "cash by hand"
tap "Add an expense"; sleep 1; adb shell input text 40; adb shell input keyevent BACK; sleep 1; shot 7-form
tap "Tea & café"; tap "Add"; see "₹290"; shot 8-home

step "back leaves a screen before it leaves the app"
tap "Insights"; see "Where it went"; shot 9-insights; adb shell input keyevent BACK; sleep 2; front || fail "Back left the app"

down() { for _ in $(seq "$1"); do adb shell input swipe 540 1700 540 600 200; sleep 1; done; }

step "a budget that runs over is said once, from the notification's Add"
adb shell input keyevent BACK; open; tap "Settings"; down 1; tap "Monthly budget"; tap "Amount in rupees"; adb shell input text 300; adb shell input keyevent BACK; sleep 1; tap "Save budget"
adb shell input keyevent HOME; sleep 1
sms "Sent Rs.120.00 From HDFC Bank A/C *1234 To ZUDIO On 26/12/26 Ref 423456789012 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808"
wait_note "₹120 to Zudio"; adb shell cmd statusbar expand-notifications; sleep 2; tap "Add"; adb shell cmd statusbar collapse
wait_note "Your monthly budget is over its limit"

step "a backup lands in the folder you pick, and is whole"
open; sleep 1; dump; grep -qF 'content-desc="Settings"' $OUT/ui.xml || { adb shell input keyevent BACK; sleep 1; }
tap "Settings"; down 4; tap "Backup every day"; tap "Choose a folder"; sleep 2; shot 11-picker; tap "Use this folder"; tap "Allow"
tap "Save one now"; see "Backup saved"; shot 12-backup
adb shell "cat /sdcard/Documents/outgo-daily-*" > $OUT/backup.json; python3 -c 'import json,sys; b=json.load(open(sys.argv[1],encoding="utf8")); assert b["app"]=="outgo" and len([t for t in b["txns"] if t["status"]=="CONFIRMED"])==3, b' $OUT/backup.json || fail "the backup is not whole"
rm $OUT/backup.json; adb shell input keyevent BACK; adb shell input keyevent BACK

# The launcher differs per Android version, so this only takes pictures; look at them.
step "the widget"
( fail() { echo "widget: $*"; shot 13-widget-failed; exit 1; }
  adb shell input keyevent HOME; sleep 1; adb shell input swipe 540 1000 540 1000 1500; sleep 1; tap "Widgets"; sleep 2; down 1; tap "Outgo"; sleep 2; shot 13-widget-picker
  xy=$(python3 - $OUT/ui.xml <<'PY'
import re, sys
s = open(sys.argv[1], encoding="utf8").read()
hit = [m for n in re.findall(r"<node [^>]*>", s) if "3 × 1" in n or "3 wide by 1 high" in n for m in [re.findall(r"\d+", re.search(r'bounds="([^"]*)"', n).group(1))]]
print((int(hit[-1][0]) + int(hit[-1][2])) // 2, int(hit[-1][1]) - 120) if hit else None
PY
); [ -n "$xy" ] && adb shell "input motionevent DOWN $xy; sleep 2; input motionevent MOVE 540 1600; sleep 1; input motionevent MOVE 540 1100; sleep 1; input motionevent MOVE 540 1000; sleep 2; input motionevent UP 540 1000"; sleep 4; shot 14-widget-home )

step "restart, then update over the top: everything is still there"
adb shell am force-stop $PKG; open; see "Swiggy"; see "₹410"
adb install -r "$APK" || fail "update in place"
open; see "Swiggy"; see "₹410"; shot 10-after-update
adb logcat -d | grep -E "FATAL EXCEPTION|not recorded" -A8 && fail "a crash or a lost payment in the log"
echo "== all passed"
