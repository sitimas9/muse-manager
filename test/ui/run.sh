#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
out=build/ui
mkdir -p "$out/com/android/tools" "$out/screens"
cat > "$out/com/android/tools/test_config.properties" <<EOF
android_merged_manifest=$PWD/AndroidManifest.xml
android_resource_apk=$PWD/build/app-unsigned.apk
android_custom_package=id.lizaa.musemanager
EOF
cp="$out:build/classes:tools/libs/core-1.1.0/classes.jar:tools/libs/webkit-1.12.1/classes.jar"
mkdir -p tools/robo
while read -r digest url; do
  jar="tools/robo/${url##*/}"
  if [[ ! -f "$jar" ]]; then
    curl -fsSL --retry 2 "$url" -o "$jar.part"
    mv "$jar.part" "$jar"
  fi
  echo "$digest  $jar" | sha256sum --check --status || {
    echo "Checksum tidak cocok untuk $jar" >&2
    exit 1
  }
  if [[ "$jar" == *.aar ]]; then
    unzip -p "$jar" classes.jar > "$jar.jar"
    jar="$jar.jar"
  fi
  [[ "$jar" == *android-all-8* ]] || cp="$cp:$jar"
done < test/ui/dependencies.lock
javac -cp "$cp" -d "$out" test/ui/MuseUiTest.java
mkdir -p "$out/tmp"
java -Djava.io.tmpdir="$PWD/$out/tmp" -Xmx1100m -XX:ActiveProcessorCount=3 -Djava.awt.headless=true -Drobolectric.usePreinstrumentedJars=false \
  -Drobolectric.offline=true -Drobolectric.dependency.dir="$PWD/tools/robo" \
  -cp "$cp" org.junit.runner.JUnitCore id.lizaa.musemanager.MuseUiTest
