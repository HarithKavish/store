#!/usr/bin/env bash
# Builds the helpers of the Play Protect scan into the folder $1: installer.apk, which installs a
# file the way Store does (adb install skips Play Protect), and fresh-1.apk to fresh-6.apk, new
# bytes every time, which show that this phone's Play Protect does ask about a file it never saw.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd) out=$(realpath "$1")
tools=$(ls -d "$ANDROID_HOME"/build-tools/3[456].* | sort -V | tail -1)
platform=$(ls "$ANDROID_HOME"/platforms/android-3[456]/android.jar | sort -V | tail -1)

build() { # <package> <label> <java file> <permissions> <out>
  local w; w=$(mktemp -d); cd "$w"
  cat > AndroidManifest.xml <<X
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$1" android:versionCode="1" android:versionName="1">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/>$4
  <application android:label="$2"><activity android:name="scan.Main" android:exported="true" android:launchMode="singleTop"><intent-filter>
    <action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/>
  </intent-filter></activity></application>
</manifest>
X
  cp "$3" Main.java
  javac -nowarn -source 11 -target 11 -cp "$platform" -d classes Main.java
  "$tools/d8" --lib "$platform" --min-api 26 --output . $(find classes -name '*.class')
  "$tools/aapt2" link -o bare.apk -I "$platform" --manifest AndroidManifest.xml
  zip -q bare.apk classes.dex
  "$tools/zipalign" -f 4 bare.apk aligned.apk
  keytool -genkeypair -keystore k.jks -storepass android -keypass android -alias k -keyalg RSA -keysize 2048 -validity 30 -dname "CN=Play scan helper"
  "$tools/apksigner" sign --ks k.jks --ks-pass pass:android --out "$5" aligned.apk
}

permission='<uses-permission android:name="android.permission'
build com.harithkavish.scaninstaller "Scan installer" "$here/Installer.java" \
  "$permission.REQUEST_INSTALL_PACKAGES\"/>$permission.QUERY_ALL_PACKAGES\"/>" "$out/installer.apk"

mkdir -p "$out/src"
for n in 1 2 3 4 5 6; do
  id=$(openssl rand -hex 8)
  echo "package scan; public class Main extends android.app.Activity { public void onCreate(android.os.Bundle b) { super.onCreate(b); setTitle(\"$id\"); } }" > "$out/src/Main.java"
  build "com.harithkavish.fresh$id" "Scan check" "$out/src/Main.java" "" "$out/fresh-$n.apk"
done
