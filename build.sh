#!/bin/sh
# 필요 패키지(Ubuntu): android-sdk-platform-23 aapt dalvik-exchange apksigner zipalign default-jdk
set -eu
cd "$(dirname "$0")"
JAR=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
rm -rf build
mkdir -p build/gen build/classes build/test

javac -encoding utf-8 -d build/test src/com/autorecorder/LongPress.java test/LongPressTest.java
java -cp build/test com.autorecorder.LongPressTest

aapt package -f -m -M AndroidManifest.xml -S res -I "$JAR" -J build/gen -F build/unaligned.apk
javac -encoding utf-8 -source 8 -target 8 -bootclasspath "$JAR" -d build/classes \
    src/com/autorecorder/*.java build/gen/com/autorecorder/R.java
dalvik-exchange --dex --output=build/classes.dex build/classes
(cd build && aapt add unaligned.apk classes.dex >/dev/null)
zipalign -f 4 build/unaligned.apk build/aligned.apk

[ -f debug.keystore ] || keytool -genkeypair -keystore debug.keystore -storepass android \
    -keypass android -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname CN=AutoRecorder
apksigner sign --ks debug.keystore --ks-pass pass:android --out build/AutoRecorder.apk build/aligned.apk
apksigner verify build/AutoRecorder.apk
echo build/AutoRecorder.apk
