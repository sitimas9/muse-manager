#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
classpath="build/classes:tools/android-sdk/platforms/android-35/android.jar"
javac -encoding UTF-8 -cp "$classpath" -d build/test-classes test/id/lizaa/musemanager/LoopbackTest.java
java -cp "build/test-classes:$classpath" id.lizaa.musemanager.LoopbackTest
