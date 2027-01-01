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
      grep -q "done" <<<"$(adb logcat -d -s SCANINST:I)" && break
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
    # Installed after the question means the scan ended well.
    if [ $asked = yes ] && grep -q "SCANINST: done 0" "$log"; then result="scanned now"; return; fi
    # Google's answers: 0 is known and safe, 15 also installs without a question, 9 is a file it
    # does not know. Play Protect does not offer the scan for 9 every time, so try again.
    if grep -qE "VerifyApps: Verification package=$package,.*response=(0|15)" "$log"; then result="phones are not asked"; return; fi
    sleep 5
  done
  result="not scanned"
}

report() { # <name> <result>
  echo "$1: $2"
  echo "| $1 | $2 |" >> "$summary"
}

printf '### Play Protect scan\n\n| File | Result |\n|---|---|\n' >> "$summary"
# Play Protect is slow to start and lets the first file through, so that one is not a real app.
scan "$helpers/warmup.apk" 1
for apk in "$apps"/*.apk; do
  scan "$apk" 5
  report "$(basename "$apk")" "$result"
  [ "$result" != "not scanned" ] || echo "::warning::$(basename "$apk") was not scanned; phones may ask about it."
done
exit 0
