#!/bin/zsh
set -e

PROJECT_DIR="/Users/wang/Google开发An"
cd "$PROJECT_DIR"

export JAVA_HOME="/opt/homebrew/Cellar/openjdk@21/21.0.13.0.3/libexec/openjdk.jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:/opt/homebrew/bin:$PATH"
export GRADLE_OPTS="-Xmx4096m -Dfile.encoding=UTF-8"

GRADLE_BIN="/Users/wang/.gradle/wrapper/dists/gradle-8.11.1-bin/bpt9gzteqjrbo1mjrsomdt32c/gradle-8.11.1/bin/gradle"

echo "=== [1/4] 检查 Java 运行环境 ==="
java -version

echo "=== [2/4] 定位 Android SDK 环境 ==="
SDK_DIR=""
for candidate in \
    "$HOME/Library/Android/sdk" \
    "$HOME/Android/Sdk" \
    "/opt/homebrew/share/android-commandlinetools" \
    "$PROJECT_DIR/.android-sdk"
do
    if [ -d "$candidate/platforms" ] && [ -n "$(ls -A "$candidate/platforms" 2>/dev/null)" ]; then
        SDK_DIR="$candidate"
        break
    fi
done

if [ -z "$SDK_DIR" ]; then
    echo "本地未检测到完整的 Android SDK platforms，正在项目内自动配置轻量 Android SDK..."
    SDK_DIR="$PROJECT_DIR/.android-sdk"
    mkdir -p "$SDK_DIR/cmdline-tools"
    if [ ! -f "$SDK_DIR/cmdline-tools/latest/bin/sdkmanager" ]; then
        CMDLINE_ZIP="/tmp/commandlinetools-mac.zip"
        curl -L "https://dl.google.com/android/repository/commandlinetools-mac-11076708_latest.zip" -o "$CMDLINE_ZIP"
        unzip -q -o "$CMDLINE_ZIP" -d "$SDK_DIR/cmdline-tools"
        rm -rf "$SDK_DIR/cmdline-tools/latest"
        mv "$SDK_DIR/cmdline-tools/cmdline-tools" "$SDK_DIR/cmdline-tools/latest"
    fi
    yes | "$SDK_DIR/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK_DIR" --licenses >/dev/null 2>&1 || true
    "$SDK_DIR/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK_DIR" "platforms;android-35" "build-tools;35.0.0" "platform-tools"
fi

echo "使用 Android SDK: $SDK_DIR"
echo "sdk.dir=$SDK_DIR" > "$PROJECT_DIR/local.properties"

echo "=== [3/5] 编译分身运行时双视图伪装与自愈引擎 (ljm_runtime_hook.dex) ==="
rm -rf /tmp/ljm_hook_classes
mkdir -p /tmp/ljm_hook_classes
"$JAVA_HOME/bin/javac" --release 8 -encoding UTF-8 \
    -cp "$SDK_DIR/platforms/android-35/android.jar" \
    -d /tmp/ljm_hook_classes \
    "$PROJECT_DIR/runtime-hook-stubs/android/os/Environment.java" \
    "$PROJECT_DIR"/runtime-hook-src/com/safematrix/cloner/runtime/*.java
rm -rf /tmp/ljm_hook_classes/android
"$JAVA_HOME/bin/java" -cp "$SDK_DIR/build-tools/35.0.0/lib/d8.jar" \
    com.android.tools.r8.D8 \
    --min-api 26 \
    --lib "$SDK_DIR/platforms/android-35/android.jar" \
    --output /tmp/ljm_hook_classes \
    /tmp/ljm_hook_classes/com/safematrix/cloner/runtime/*.class
cp -f /tmp/ljm_hook_classes/classes.dex "$PROJECT_DIR/app/src/main/assets/ljm_runtime_hook.dex"

echo "=== [4/5] 开始编译打包 APK (assembleDebug) ==="
"$GRADLE_BIN" assembleDebug --no-daemon --stacktrace

APK_SOURCE="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
APK_TARGET="$PROJECT_DIR/灵境矩阵_v1.9.11.apk"

if [ -f "$APK_SOURCE" ]; then
    cp -f "$APK_SOURCE" "$APK_TARGET"
    rm -f "$PROJECT_DIR/灵境多开_安全矩阵_v1.0.0.apk" "$PROJECT_DIR/灵境矩阵_v1.1.0.apk" "$PROJECT_DIR/灵境矩阵_v1.2.0.apk" "$PROJECT_DIR/灵境矩阵_v1.3.0.apk" "$PROJECT_DIR/灵境矩阵_v1.4.0.apk" "$PROJECT_DIR/灵境矩阵_v1.5.0.apk" "$PROJECT_DIR/灵境矩阵_v1.6.0.apk" "$PROJECT_DIR/灵境矩阵_v1.7.0.apk" "$PROJECT_DIR/灵境矩阵_v1.8.0.apk" "$PROJECT_DIR/灵境矩阵_v1.9.0.apk" "$PROJECT_DIR/灵境矩阵_v1.9.1.apk" "$PROJECT_DIR/灵境矩阵_v1.9.2.apk" "$PROJECT_DIR/灵境矩阵_v1.9.3.apk" "$PROJECT_DIR/灵境矩阵_v1.9.4.apk" "$PROJECT_DIR/灵境矩阵_v1.9.5.apk" "$PROJECT_DIR/灵境矩阵_v1.9.6.apk" "$PROJECT_DIR/灵境矩阵_v1.9.7.apk" "$PROJECT_DIR/灵境矩阵_v1.9.8.apk" "$PROJECT_DIR/灵境矩阵_v1.9.9.apk" "$PROJECT_DIR/灵境矩阵_v1.9.10.apk"
    echo "=== [5/5] APK 打包成功！ ==="
    ls -lh "$APK_TARGET"
else
    echo "未找到输出 APK 文件，请检查构建日志。"
    exit 1
fi
