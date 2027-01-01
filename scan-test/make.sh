#!/usr/bin/env bash
# make.sh <package> <version code> <label> <keystore> <out.apk>: a one-screen app, new bytes each time.
set -euo pipefail
pkg=$1 code=$2 label=$3 ks=$4 out=$(realpath -m "$5") java=${6:+$(realpath "$6")}
bt=$(ls -d "$ANDROID_HOME"/build-tools/3[456].* | sort -V | tail -1)
jar=$(ls "$ANDROID_HOME"/platforms/android-3[456]/android.jar | sort -V | tail -1)
ks=$(realpath -m "$ks")
[ -f "$ks" ] || keytool -genkeypair -keystore "$ks" -storepass android -keypass android -alias k -keyalg RSA -keysize 2048 -validity 9000 -dname "CN=Scan test $RANDOM"
w=$(mktemp -d); cd "$w"; mkdir -p src res/values out
perms=''
[ -z "$java" ] || perms='<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES"/><uses-permission android:name="android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION"/><uses-permission android:name="android.permission.QUERY_ALL_PACKAGES"/>'
cat > AndroidManifest.xml <<X
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$pkg" android:versionCode="$code" android:versionName="1.$code">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/>
  $perms
  <application android:label="$label"><activity android:name="scan.Main" android:exported="true" android:launchMode="singleTop"><intent-filter>
    <action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/>
  </intent-filter></activity></application></manifest>
X
echo "<resources><string name=\"t\">$label $code $(cat /proc/sys/kernel/random/uuid)</string></resources>" > res/values/s.xml
cat > src/Main.java <<X
package scan;
public class Main extends android.app.Activity {
  static final String ID = "$(cat /proc/sys/kernel/random/uuid)";
  public void onCreate(android.os.Bundle b) { super.onCreate(b); android.widget.TextView t = new android.widget.TextView(this); t.setText(ID); setContentView(t); }
}
X
[ -z "$java" ] || cp "$java" src/Main.java
javac -source 11 -target 11 -cp "$jar" -d out src/Main.java 2>&1 | grep -v "^warning\|^Note" || true
[ -f out/scan/Main.class ]
"$bt/d8" --lib "$jar" --min-api 26 --output . $(find out -name '*.class')
"$bt/aapt2" compile --dir res -o res.zip
"$bt/aapt2" link -o u.apk -I "$jar" --manifest AndroidManifest.xml res.zip
zip -q u.apk classes.dex
"$bt/zipalign" -f 4 u.apk a.apk
"$bt/apksigner" sign --ks "$ks" --ks-pass pass:android --out "$out" a.apk
sha256sum "$out"
