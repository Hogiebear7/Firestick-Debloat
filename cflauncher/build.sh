#!/usr/bin/env bash
set -e
export MSYS_NO_PATHCONV=1 MSYS2_ARG_CONV_EXCL='*'

SDK="C:/Users/conor/AppData/Local/Android/Sdk"
BT="$SDK/build-tools/35.0.0"
AJAR="$SDK/platforms/android-34/android.jar"
JBR="C:/Program Files/Android/Android Studio/jbr"
export JAVA_HOME="$JBR"
export PATH="$JBR/bin:$PATH"

PROJ="C:/Users/conor/Firestick-Debloat/cflauncher"
cd "$PROJ"
rm -rf build && mkdir -p build/classes

echo "== [1/7] package resources+assets+manifest into base.apk (aapt v1) =="
"$BT/aapt.exe" package -f -M AndroidManifest.xml -S res -A assets -I "$AJAR" -F build/base.apk

echo "== [2/7] compile Java =="
"$JBR/bin/javac.exe" --release 11 -classpath "$AJAR" -d build/classes src/com/conor/cflauncher/*.java

echo "== [3/7] dex with d8 =="
"$BT/d8.bat" --lib "$AJAR" --min-api 21 --output build build/classes/com/conor/cflauncher/*.class

echo "== [4/7] add classes.dex into apk =="
cd build
"$BT/aapt.exe" add base.apk classes.dex
cd "$PROJ"

echo "== [5/7] zipalign =="
"$BT/zipalign.exe" -f 4 build/base.apk build/aligned.apk

echo "== [6/7] keystore (PERSISTENT, outside build dir so the signature stays stable) =="
KS="$PROJ/cf-release.keystore"
if [ ! -f "$KS" ]; then
  "$JBR/bin/keytool.exe" -genkeypair -keystore "$KS" -storepass android -keypass android \
    -alias cfkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=CleanFrame,O=Conor,C=IE"
fi

echo "== [7/7] sign =="
"$BT/apksigner.bat" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --min-sdk-version 21 --out build/cflauncher.apk build/aligned.apk

echo "== DONE =="
ls -la build/cflauncher.apk
