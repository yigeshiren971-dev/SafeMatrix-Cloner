# Runtime metadata regression

`RuntimeMetadataRegression.java` runs on Android with `app_process`. It uses synthetic
ApplicationInfo / LoadedApk fixtures and does not read installed applications' data.

Compile after `./build_apk.sh` (which creates `/tmp/ljm_hook_classes`):

```sh
mkdir -p /tmp/ljm-runtime-tests
"$JAVA_HOME/bin/javac" --release 8 \
  -cp .android-sdk/platforms/android-35/android.jar:/tmp/ljm_hook_classes \
  -d /tmp/ljm-runtime-tests tests/runtime/RuntimeMetadataRegression.java
"$JAVA_HOME/bin/java" -cp .android-sdk/build-tools/35.0.0/lib/d8.jar \
  com.android.tools.r8.D8 --min-api 28 \
  --lib .android-sdk/platforms/android-35/android.jar \
  --output /tmp/ljm-runtime-tests \
  /tmp/ljm-runtime-tests/com/safematrix/cloner/runtime/*.class
adb push /tmp/ljm-runtime-tests/classes.dex /data/local/tmp/ljm-tests.dex
adb push app/src/main/assets/ljm_runtime_hook.dex /data/local/tmp/ljm-runtime.dex
adb shell app_process \
  -Djava.class.path=/data/local/tmp/ljm-tests.dex:/data/local/tmp/ljm-runtime.dex \
  /system/bin com.safematrix.cloner.runtime.RuntimeMetadataRegression
```

Set `ANDROID_SERIAL` when multiple devices are connected. Tests require API 28+.

Validated 2026-11-13: API 35 emulator and Samsung S23 Ultra Android 16 passed with
engine 120. Engine 119 fails the already-mapped metadata case with
`AssertionError: code path must sync even if metadata already mapped`.

These tests cover runtime metadata only. Successful login and individual content
feeds require separate end-to-end testing on updated clones; they are not proven
by a passing metadata test or APK build.
