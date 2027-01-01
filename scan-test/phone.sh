#!/usr/bin/env bash
# phone.sh <name> <step>...   step = scan:<apk> (tap "Scan app") or look:<apk> (refuse if asked)
set -uo pipefail
name=$1; shift
mkdir -p shots
adb shell settings put global verifier_verify_adb_installs 1
adb shell settings put global package_verifier_user_consent 1
adb shell dumpsys package com.android.vending | grep -m1 versionName
I=com.harithkavish.scaninstaller
adb install apks/installer.apk
adb shell appops set $I REQUEST_INSTALL_PACKAGES allow
adb shell appops set --uid $I REQUEST_INSTALL_PACKAGES allow
echo "allowed: $(adb shell appops get $I REQUEST_INSTALL_PACKAGES | tr '\n' ' ')"
adb shell am start -n $I/scan.Main >/dev/null
adb shell mkdir -p /sdcard/Android/data/$I/files
sleep 40
echo "network: $(adb shell dumpsys connectivity | grep -c 'VALIDATED') validated, ping $(adb shell ping -c1 -W3 play.googleapis.com 2>&1 | head -1)"
texts() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml 2>/dev/null; }
tap() { # tap <xml> <text>
  local b; b=$(python3 - "$1" "$2" <<'P'
import sys,re,html
for n in re.findall(r'<node [^>]*>',sys.argv[1]):
    t=re.search(r' text="([^"]*)"',n); c=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n)
    if t and c and html.unescape(t[1]).lower()==sys.argv[2].lower():
        x1,y1,x2,y2=map(int,c.groups()); print((x1+x2)//2,(y1+y2)//2); break
P
); [ -n "$b" ] && adb shell input tap $b; }
i=0
for step in "$@"; do
  mode=${step%%:*} apk=${step#*:}; i=$((i+1)); tag="$name-$i-$mode-$(basename "$apk" .apk)"
  asked=no last=""
  f=$(basename "$apk"); adb push "$apk" /sdcard/Android/data/$I/files/$f >/dev/null
  adb logcat -c
  adb shell am start -n $I/scan.Main --es file $f >/dev/null
  for n in $(seq 1 30); do
    adb logcat -d -s SCANINST:I | grep -q "done" && break
    x=$(texts); t=$(grep -o ' text="[^"]\+"' <<<"$x" | sed 's/ text=//' | tr '\n' ' ')
    if [ "$t" != "$last" ]; then echo "  [$tag] ${t:0:400}"; last=$t; adb exec-out screencap -p > "shots/$tag-$n.png"; fi
    if grep -qi "scan app\|hasn.t seen\|scan recommended" <<<"$t"; then
      asked=yes
      if [ "$mode" = scan ]; then tap "$x" "Scan app"; else tap "$x" "Don't install app" || tap "$x" "Don’t install app"; fi
    fi
    if grep -qi "allow from this source" <<<"$t"; then tap "$x" "Allow from this source"; sleep 1; adb shell input keyevent BACK
    elif grep -qi "unknown apps from this source" <<<"$t"; then tap "$x" "Settings"; fi
    for ok in "Install" "Update" "Got it" "OK"; do tap "$x" "$ok" && break; done
    sleep 3
  done
  adb logcat -d > "shots/$tag.log"
  grep -iE "finsky.*(verifyapps|verify_apps|verification|PP|protect)" "shots/$tag.log" | cut -c1-330 | sed 's/^/  PP /' | head -25 || true
  echo "RESULT $tag asked=$asked install=$(adb logcat -d -s SCANINST:I | grep done | sed 's/.*SCANINST: //' | tr '\n' ' ')" | tee -a results.txt
  adb shell input keyevent HOME
done
