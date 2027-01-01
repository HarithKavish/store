#!/usr/bin/env bash
# scan.sh <helpers folder> <apps folder>: on the running virtual phone, installs every APK of the
# apps folder through the helper installer and taps "Scan app" when Play Protect asks. Google then
# knows the file, and other phones are not asked about it. Never fails: a release does not wait for it.
set -uo pipefail
helpers=$1 apps=$2
I=com.harithkavish.scaninstaller
aapt2=$(ls "$ANDROID_HOME"/build-tools/3[456].*/aapt2 | sort -V | tail -1)
summary=${GITHUB_STEP_SUMMARY:-/dev/null}
mkdir -p shots

adb shell settings put global package_verifier_user_consent 1
adb install "$helpers/installer.apk"
adb shell appops set --uid $I REQUEST_INSTALL_PACKAGES allow
adb shell am start -n $I/scan.Main >/dev/null
adb shell mkdir -p /sdcard/Android/data/$I/files
sleep 40

tap() { # <screen> <text of the button>
  local at; at=$(python3 - "$1" "$2" <<'P'
import html, re, sys
for node in re.findall(r'<node [^>]*>', sys.argv[1]):
    text = re.search(r' text="([^"]*)"', node)
    box = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if text and box and html.unescape(text[1]).lower() == sys.argv[2].lower():
        x1, y1, x2, y2 = map(int, box.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
P
  )
  [ -n "$at" ] && adb shell input tap $at
}

scan() { # <apk> <tries>: sets $result
  local apk=$1 name package asked screen words last log
  package=$("$aapt2" dump packagename "$apk")
  name=$(basename "$apk" .apk)
  adb push "$apk" "/sdcard/Android/data/$I/files/$name.apk" >/dev/null
  for try in $(seq 1 "$2"); do
    asked=no last="" log=shots/$name-$try.log
    adb uninstall "$package" >/dev/null 2>&1
    adb logcat -c
    adb shell am start -n $I/scan.Main --es file "$name.apk" >/dev/null
    for n in $(seq 1 30); do
      adb logcat -d -s SCANINST:I | grep -q "done" && break
      adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1
      screen=$(adb shell cat /sdcard/u.xml 2>/dev/null)
      words=$(grep -o ' text="[^"]\+"' <<<"$screen" | sed 's/ text=//' | tr '\n' ' ')
      [ "$words" = "$last" ] || { last=$words; adb exec-out screencap -p > "shots/$name-$try-$n.png"; }
      if grep -qi "scan app" <<<"$words"; then asked=yes; tap "$screen" "Scan app"; fi
      for button in "Install" "Update" "Got it" "OK"; do tap "$screen" "$button" && break; done
      sleep 3
    done
    adb logcat -d > "$log"
    adb shell input keyevent HOME
    if [ $asked = yes ]; then result="scanned now"; return; fi
    # Google's answers: 0 is known and safe, 15 is not worth asking about, 9 is unknown (Android
    # did not wait for the question, so try again).
    if grep -qE "VerifyApps: Verification package=$package,.*response=(0|15)" "$log"; then result="phones are not asked"; return; fi
    sleep 5
  done
  result="no answer"
}

report() { # <name> <result>
  echo "$1: $2"
  echo "| $1 | $2 |" >> "$summary"
}

printf '### Play Protect scan\n\n| File | Result |\n|---|---|\n' >> "$summary"
# Play Protect lets files through until it has finished starting, so wait until it asks about one
# it cannot know. Each try needs its own file: after one try it is not new any more.
for n in 1 2 3 4 5; do
  scan "$helpers/fresh-$n.apk" 1
  [ "$result" != "scanned now" ] || break
done
report "a brand-new file, before" "$result"
before=$result
for apk in "$apps"/*.apk; do
  [ -f "$apk" ] || continue
  scan "$apk" 3
  report "$(basename "$apk")" "$result"
  [ "$result" != "no answer" ] || echo "::warning::$(basename "$apk") was not scanned; phones may ask about it."
done
scan "$helpers/fresh-6.apk" 1
report "a brand-new file, after" "$result"
[ "$before$result" = "scanned nowscanned now" ] || echo "::warning::Play Protect on the virtual phone did not ask about a brand-new file, so the results above prove little."
exit 0
