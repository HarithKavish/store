#!/usr/bin/env bash
# Installs ReWeb 0.0.6 through the test Store, then taps Update ONCE and watches for a minute.
set -uo pipefail
P=com.harithkavish.store.debug; D=/sdcard/Android/data/$P/files; who=${1:-store}
mkdir -p shots
echo "android $(adb shell getprop ro.build.version.sdk)"
adb shell settings put global package_verifier_user_consent 1
adb install store.apk
adb shell appops set --uid $P REQUEST_INSTALL_PACKAGES allow; adb shell appops set $P REQUEST_INSTALL_PACKAGES allow
dump() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml 2>/dev/null; }
words() { python3 -c "
import sys,re
o=[]
for n in re.findall(r'<node [^>]*>',sys.argv[1]):
    for k in ('text','content-desc'):
        m=re.search(' '+k+'=\"([^\"]+)\"',n)
        if m: o.append(m[1][:50])
print(' | '.join(dict.fromkeys(o))[:330])" "$1"; }
tap() { b=$(python3 - "$1" "$2" <<'P'
import sys,re
for n in re.findall(r'<node [^>]*>',sys.argv[1]):
    w=[m for m in re.findall(r' (?:text|content-desc)="([^"]*)"',n)]
    c=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n)
    if sys.argv[2] in w and c:
        a=list(map(int,c.groups())); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
P
); [ -n "$b" ] && adb shell input tap $b; }
watch() { # watch <tag> <seconds> [button to keep pressing in Android's dialogs]
  local end=$((SECONDS+$2)) last="" n=0
  while [ $SECONDS -lt $end ]; do
    x=$(dump); t=$(words "$x")
    if [ "$t" != "$last" ]; then n=$((n+1)); echo "  [$1 +$((SECONDS-end+$2))s] $t"; last=$t; adb exec-out screencap -p > shots/$1-$n.png; fi
    [ -n "${3:-}" ] && grep -q "Do you want to" <<<"$t" && { tap "$x" "$3"; }
    sleep 1
  done; }
version() { adb shell dumpsys package com.reweb.browser | grep -m1 versionName; adb shell dumpsys package com.reweb.browser | grep -m1 "installerPackageName"; }
adb shell am start -n $P/com.harithkavish.store.ui.StoreListActivity >/dev/null; sleep 30
adb shell mkdir -p $D; adb shell touch $D/old
if [ "$who" = store ]; then
  adb shell am force-stop $P; adb logcat -c
  adb shell am start -n $P/com.harithkavish.store.ui.StoreListActivity >/dev/null; sleep 12
  x=$(dump); words "$x"; tap "$x" Get; watch first 60 Install
else adb install apps/reweb/mobile/android/reweb-v0.0.6.apk; fi
version; adb logcat -d -s STORETEST:I | sed 's/.*STORETEST: /   log /'
adb shell rm $D/old; adb shell am force-stop $P; sleep 40; adb logcat -c
adb shell am start -n $P/com.harithkavish.store.ui.StoreListActivity >/dev/null; sleep 12
x=$(dump); echo "BEFORE: $(words "$x")"; echo "== ONE TAP ON UPDATE"; tap "$x" Update; watch once 50
adb logcat -d -s STORETEST:I | sed 's/.*STORETEST: /   log /'; version
adb logcat -d > shots/once.log; adb logcat -c
x=$(dump); t=$(words "$x"); echo "AFTER: $t"
echo "== SECOND TAP"; tap "$x" Update || tap "$x" Confirm; watch twice 20
adb logcat -d -s STORETEST:I | sed 's/.*STORETEST: /   log /'; version; adb logcat -d > shots/twice.log
true
