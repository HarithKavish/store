#!/usr/bin/env bash
# phone.sh <name> <step>...   step = scan:<apk> (tap "Scan app") or look:<apk> (refuse if asked)
set -uo pipefail
name=$1; shift
mkdir -p shots
adb shell settings put global verifier_verify_adb_installs 1
adb shell settings put global package_verifier_user_consent 1
adb shell dumpsys package com.android.vending | grep -m1 versionName
sleep 60
texts() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml 2>/dev/null; }
tap() { # tap <xml> <text>
  local b; b=$(python3 - "$1" "$2" <<'P'
import sys,re
for n in re.findall(r'<node [^>]*>',sys.argv[1]):
    t=re.search(r' text="([^"]*)"',n); c=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n)
    if t and c and t[1].lower()==sys.argv[2].lower():
        x1,y1,x2,y2=map(int,c.groups()); print((x1+x2)//2,(y1+y2)//2); break
P
); [ -n "$b" ] && adb shell input tap $b; }
i=0
for step in "$@"; do
  mode=${step%%:*} apk=${step#*:}; i=$((i+1)); tag="$name-$i-$mode-$(basename "$apk" .apk)"
  asked=no last=""
  adb install -r "$apk" > out.txt 2>&1 & pid=$!
  for n in $(seq 1 60); do
    kill -0 $pid 2>/dev/null || break
    x=$(texts); t=$(grep -o ' text="[^"]\+"' <<<"$x" | sed 's/ text=//' | tr '\n' ' ')
    if [ "$t" != "$last" ]; then echo "  [$tag] ${t:0:400}"; last=$t; adb exec-out screencap -p > "shots/$tag-$n.png"; fi
    if grep -qi "scan app\|hasn.t seen\|scan recommended" <<<"$t"; then
      asked=yes
      if [ "$mode" = scan ]; then tap "$x" "Scan app"; else tap "$x" "Don't install app" || tap "$x" "Don’t install app"; fi
    fi
    for ok in "Install" "Got it" "OK"; do [ "$mode" = scan ] && tap "$x" "$ok" && break; done
    sleep 3
  done
  kill $pid 2>/dev/null
  echo "RESULT $tag asked=$asked install=$(tr '\n' ' ' < out.txt | tail -c 200)" | tee -a results.txt
  adb shell input keyevent HOME
done
