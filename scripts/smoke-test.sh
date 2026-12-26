#!/usr/bin/env bash
# Drives the real APK on an emulator, the way a day goes: a bank SMS while the app is closed, "Add" on the notification, the same
# payment seen again in the inbox, a cash expense by hand, a restart and an update. Usage: smoke-test.sh app.apk   (CI: build.yml)
set -uo pipefail
APK=$1 PKG=app.outgo OUT=smoke
mkdir -p $OUT

step() { echo "== $*"; }
shot() { adb exec-out screencap -p > "$OUT/$1.png"; }
fail() { echo "::error::$*"; shot failed; dump; adb logcat -b main,system,radio,crash -d > $OUT/logcat.txt; adb shell dumpsys notification --noredact > $OUT/notifications.txt; exit 1; }
dump() { adb exec-out uiautomator dump /dev/tty 2>/dev/null > $OUT/ui.xml; }
# see "text" [seconds]: wait until it is on screen
see() { local end=$((SECONDS + ${2:-60})); while ((SECONDS < end)); do dump; grep -qF -- "$1" $OUT/ui.xml && return 0; sleep 2; done; fail "'$1' is not on screen"; }
# tap "text": the last element with exactly this text or description
tap() { see "$1"; local xy; xy=$(python3 - "$1" $OUT/ui.xml <<'PY'
import re, sys, html
hit = None
for node in re.findall(r"<node [^>]*>", open(sys.argv[2], encoding="utf8").read()):
    a = {k: html.unescape(v) for k, v in re.findall(r'([\w-]+)="([^"]*)"', node)}
    if sys.argv[1] in (a.get("text"), a.get("content-desc")):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", a["bounds"]))
        if x2 > x1 and y2 > y1: hit = ((x1 + x2) // 2, (y1 + y2) // 2)
print(*hit if hit else ())
PY
); [ -n "$xy" ] || fail "can't tap '$1'"; adb shell input tap $xy; sleep 2; }
front() { adb shell dumpsys activity activities | grep -E "(topResumedActivity|mResumedActivity)" | grep -q $PKG; }
open() { adb shell am start -W -n $PKG/.MainActivity >/dev/null; }
notes() { adb shell dumpsys notification --noredact; }
# sms FROM TEXT: from a bank's name, which the emulator's own "sms send" can't do, so the message is encoded here
sms() { adb emu sms pdu "$(python3 - "$1" "$2" <<'PY'
import sys, time
GSM = "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞ\x1bÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà"
def pack(s):
    bits = n = 0; out = []
    for c in s:
        bits |= GSM.index(c) << n; n += 7
        while n >= 8: out.append(bits & 255); bits >>= 8; n -= 8
    if n: out.append(bits & 255)
    return bytes(out)
who, text = sys.argv[1:]
w = pack(who)
t = time.gmtime()
stamp = bytes(int(f"{v % 100:02d}"[::-1], 16) for v in (t.tm_year, t.tm_mon, t.tm_mday, t.tm_hour, t.tm_min, t.tm_sec)) + b"\0"
sca = bytes.fromhex("07911989190000F0")
print((sca + b"\x04" + bytes([len(w) * 2, 0xD0]) + w + b"\x00\x00" + stamp + bytes([len(text)]) + pack(text)).hex().upper())
PY
)"; }
wait_note() { for _ in $(seq 25); do notes | grep -qF -- "$1" && return 0; sleep 2; done; fail "no notification saying '$1'"; }

step "let the emulator settle"
adb shell settings put global hide_error_dialogs 1 # about other apps; a crash of ours is caught at the end
for _ in $(seq 30); do adb shell uptime | awk -F'load average: ' '{split($2,l,","); exit !(l[1]<4)}' && break; sleep 3; done

step "no internet permission"
adb install "$APK" || fail "install"
adb shell dumpsys package $PKG | grep -E "android.permission.INTERNET" && fail "the app can reach the internet"

step "first start"
for p in RECEIVE_SMS READ_SMS POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p; done
adb shell cmd notification allow_listener $PKG/$PKG.AlertListener
adb logcat -c
open; see "Pay however you like" 90; shot 1-welcome
tap "Start"; see "Nothing here yet"; shot 2-empty

step "bank SMS while the app is closed: one notification, and the OTP is ignored"
adb shell input keyevent HOME; sleep 1; adb shell am kill $PKG; sleep 2
sms VM-HDFCBK "Sent Rs.250.00 From HDFC Bank A/C *1234 To SWIGGY On 26/12/26 Ref 123456789012 Not You? Call 18002586161/SMS BLOCK UPI to 7308080808"
sms VM-HDFCBK "123456 is your OTP for payment of Rs.999 at AMAZON. Do not share."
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
sms VK-CANBNK "Dear Customer, Acct XXX123 Dr. INR 260.00 on 06/07/26 to CITY CAFE; UPI: 223456789012; Bal INR 12,345.67.Not you? SMS BLOCKUPI to 9999999999-CanaraBank"
wait_note "₹260 to City Cafe"

step "the same SMS read from the inbox is not a second payment"
for p in RECEIVE_SMS READ_SMS; do adb shell pm grant $PKG android.permission.$p; done
open; see "City Cafe"; tap "Settings"; adb shell input swipe 540 1500 540 700; sleep 1
tap "Find past payments"; see "payment"; shot 5-found
adb shell input keyevent BACK; sleep 1; see "City Cafe"; grep -qF "more waiting" $OUT/ui.xml && fail "a payment was asked about twice"
shot 6-ask; tap "Not an expense"; see "Left out"

step "cash by hand"
tap "Add an expense"; sleep 1; adb shell input text 40; adb shell input keyevent BACK; sleep 1; shot 7-form
tap "Tea & café"; tap "Add"; see "₹290"; shot 8-home

step "back leaves a screen before it leaves the app"
tap "Insights"; see "Where it went"; shot 9-insights; adb shell input keyevent BACK; sleep 2; front || fail "Back left the app"

step "restart, then update over the top: everything is still there"
adb shell am force-stop $PKG; open; see "Swiggy"; see "₹290"
adb install -r "$APK" || fail "update in place"
open; see "Swiggy"; see "₹290"; shot 10-after-update
adb logcat -d | grep -E "FATAL EXCEPTION|not recorded" -A8 && fail "a crash or a lost payment in the log"
echo "== all passed"
