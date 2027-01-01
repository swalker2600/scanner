#!/bin/bash
# Makes scanner.apk without Gradle. Needs the JDK (17 or newer) and the Android SDK with build-tools and platform 36.
#   ANDROID_HOME=~/Android/Sdk ./build.sh
# Signs with the key in KEYSTORE and KEYSTORE_PASS_FILE, or else with a test key that it makes itself.
set -e; cd "$(dirname "$0")"; [ ! -f local.sh ] || . ./local.sh
P=$ANDROID_HOME/platforms/android-36/android.jar; T=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
[ -s "$P" ] || { echo "Set ANDROID_HOME to an Android SDK with platform 36"; exit 1; }
O=$(mktemp -d); trap 'rm -r "$O"' EXIT
"$T/aapt2" compile --dir res -o "$O/res.zip"
"$T/aapt2" link -o "$O/a.apk" --manifest AndroidManifest.xml -I "$P" "$O/res.zip"
mkdir "$O/c"; javac -nowarn -Xlint:-options -source 17 -target 17 -cp "$P" -d "$O/c" $(find src -name '*.java')
"$T/d8" --min-api 33 --lib "$P" --output "$O" $(find "$O/c" -name '*.class')
cp lists/*.txt "$O/"; (cd "$O" && zip -q a.apk classes.dex makers.txt companies.txt); "$T/zipalign" -f 4 "$O/a.apk" "$O/b.apk"
if [ -z "$KEYSTORE" ]; then
  KEYSTORE=test.p12; KEYSTORE_PASS_FILE=$O/pass; echo android > "$O/pass"
  [ -f test.p12 ] || keytool -genkeypair -keystore test.p12 -storetype PKCS12 -storepass android -alias test -keyalg RSA -validity 9999 -dname CN=test 2>/dev/null
fi
"$T/apksigner" sign --ks "$KEYSTORE" --ks-pass "file:$KEYSTORE_PASS_FILE" --v4-signing-enabled false --out scanner.apk "$O/b.apk"; ls -l scanner.apk
