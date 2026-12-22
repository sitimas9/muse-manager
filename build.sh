#!/usr/bin/env bash
# Build Muse Manager (buatan sendiri) — pipeline manual, tanpa Gradle.
# Prasyarat: JDK 17 (java, javac, keytool) + curl + unzip + zip.
# Semua unduhan dipin versinya dan disimpan di tools/ (tidak ikut source).
set -euo pipefail
cd "$(dirname "$0")"

TOOLS=tools
SDK=$TOOLS/android-sdk
BT=$SDK/build-tools/35.0.0
PLATFORM=$SDK/platforms/android-35
ANDROID_JAR=$PLATFORM/android.jar
# Jangan kemas kelas lama bila source dipindah atau dihapus.
rm -rf build/gen build/classes build/dex build/test-classes
mkdir -p "$TOOLS/libs" build/gen build/classes build/dex

fetch() { # url dest
  if [ ! -f "$2" ]; then
    echo "Unduh $2"
    curl -fsSL --retry 2 -o "$2.part" "$1"
    mv "$2.part" "$2"
  fi
}

# --- Android SDK: platform 35 + build-tools 35.0.0 (zip resmi Google) ---
if [ ! -f "$ANDROID_JAR" ]; then
  fetch https://dl.google.com/android/repository/platform-35_r02.zip "$TOOLS/platform-35.zip"
  mkdir -p "$SDK/platforms"
  unzip -q -o "$TOOLS/platform-35.zip" -d "$SDK/platforms"
fi
if [ ! -x "$BT/aapt2" ]; then
  fetch https://dl.google.com/android/repository/build-tools_r35_linux.zip "$TOOLS/build-tools-35.zip"
  mkdir -p "$SDK/build-tools"
  unzip -q -o "$TOOLS/build-tools-35.zip" -d "$SDK/build-tools"
  # Zip resmi mengekstrak ke folder android-15
  [ -d "$SDK/build-tools/android-15" ] && mv "$SDK/build-tools/android-15" "$BT"
fi

# --- androidx.webkit 1.12.1 + dependensinya (Google Maven, versi dipin) ---
MAVEN=https://dl.google.com/dl/android/maven2
fetch $MAVEN/androidx/webkit/webkit/1.12.1/webkit-1.12.1.aar "$TOOLS/webkit-1.12.1.aar"
fetch $MAVEN/androidx/core/core/1.1.0/core-1.1.0.aar "$TOOLS/core-1.1.0.aar"
fetch $MAVEN/androidx/annotation/annotation-experimental/1.4.1/annotation-experimental-1.4.1.aar "$TOOLS/annotation-experimental-1.4.1.aar"
fetch $MAVEN/androidx/annotation/annotation/1.8.1/annotation-1.8.1.jar "$TOOLS/libs/annotation-1.8.1.jar"
for a in webkit-1.12.1 core-1.1.0 annotation-experimental-1.4.1; do
  if [ ! -f "$TOOLS/libs/$a/classes.jar" ]; then
    mkdir -p "$TOOLS/libs/$a"
    unzip -q -o "$TOOLS/$a.aar" classes.jar -d "$TOOLS/libs/$a"
  fi
done
LIBS="$TOOLS/libs/webkit-1.12.1/classes.jar:$TOOLS/libs/core-1.1.0/classes.jar:$TOOLS/libs/annotation-experimental-1.4.1/classes.jar:$TOOLS/libs/annotation-1.8.1.jar"

echo "== tes lokal (kredensial sintetis) =="
mkdir -p build/test-classes
javac -encoding UTF-8 -cp "$ANDROID_JAR" -d build/test-classes \
  src/id/lizaa/musemanager/ProxyParser.java \
  src/id/lizaa/musemanager/BatchImport.java \
  src/id/lizaa/musemanager/UpdateChecker.java \
  src/id/lizaa/musemanager/Account.java \
  src/id/lizaa/musemanager/IpChecker.java \
  src/id/lizaa/musemanager/ProxyTunnel.java \
  src/id/lizaa/musemanager/Downloader.java \
  src/id/lizaa/musemanager/DownloadTask.java \
  src/id/lizaa/musemanager/AccountTools.java \
  src/id/lizaa/musemanager/HubTools.java \
  src/id/lizaa/musemanager/UploadFinder.java \
  src/id/lizaa/musemanager/UploadInjector.java \
  src/id/lizaa/musemanager/LocalProxyBridge.java \
  src/id/lizaa/musemanager/VirtualMouse.java \
  src/id/lizaa/musemanager/KeyboardGuard.java \
  src/id/lizaa/musemanager/BlobDownloader.java \
  src/id/lizaa/musemanager/LeakGuard.java \
  test/id/lizaa/musemanager/OfflineNetworkTest.java \
  test/id/lizaa/musemanager/ProxyParserTest.java
java -cp "build/test-classes:$ANDROID_JAR" id.lizaa.musemanager.ProxyParserTest
java -cp "build/test-classes:$ANDROID_JAR" id.lizaa.musemanager.OfflineNetworkTest

echo "== aapt2 compile+link =="
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/app-unsigned.apk \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  --custom-package id.lizaa.musemanager --java build/gen \
  --min-sdk-version 26 \
  --target-sdk-version 35 \
  --version-code 18 \
  --version-name 3.14-preview \
  build/res.zip

echo "== javac =="
find src build/gen -name '*.java' > build/sources.txt
javac --release 11 -encoding UTF-8 \
  -cp "$ANDROID_JAR:$LIBS" \
  -d build/classes @build/sources.txt

echo "== d8 =="
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output build/dex \
  $(find build/classes -name '*.class') \
  "$TOOLS/libs/webkit-1.12.1/classes.jar" \
  "$TOOLS/libs/core-1.1.0/classes.jar" \
  "$TOOLS/libs/annotation-experimental-1.4.1/classes.jar" \
  "$TOOLS/libs/annotation-1.8.1.jar"

echo "== kemas + zipalign + tanda tangan debug =="
cp build/app-unsigned.apk build/app-with-dex.apk
(cd build/dex && zip -q ../app-with-dex.apk classes.dex)
"$BT/zipalign" -f 4 build/app-with-dex.apk build/app-aligned.apk

if [ ! -f preview.keystore ]; then
  keytool -genkeypair -keystore preview.keystore -storepass android -keypass android \
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Muse Manager Ours,C=ID"
fi
"$BT/apksigner" sign --ks preview.keystore --ks-pass pass:android --key-pass pass:android \
  --out Muse-Manager-v3.14-preview.apk build/app-aligned.apk
"$BT/apksigner" verify --verbose Muse-Manager-v3.14-preview.apk

echo "== selesai =="
ls -lh Muse-Manager-v3.14-preview.apk
sha256sum Muse-Manager-v3.14-preview.apk
