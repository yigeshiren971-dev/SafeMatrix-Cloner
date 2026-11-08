#!/bin/zsh
set -e

PROJECT_DIR="/Users/wang/Google开发An"
cd "$PROJECT_DIR"

export JAVA_HOME="/opt/homebrew/Cellar/openjdk@21/21.0.13.0.3/libexec/openjdk.jdk/Contents/Home"
export PATH="$JAVA_HOME/bin:/opt/homebrew/bin:$PATH"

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

echo "=== [3/4] 开始编译打包 APK (assembleDebug) ==="
"$GRADLE_BIN" assembleDebug --no-daemon --stacktrace

APK_SOURCE="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
APK_TARGET="$PROJECT_DIR/灵境矩阵_v1.5.0.apk"

if [ -f "$APK_SOURCE" ]; then
    cp -f "$APK_SOURCE" "$APK_TARGET"
    rm -f "$PROJECT_DIR/灵境多开_安全矩阵_v1.0.0.apk" "$PROJECT_DIR/灵境矩阵_v1.1.0.apk" "$PROJECT_DIR/灵境矩阵_v1.2.0.apk" "$PROJECT_DIR/灵境矩阵_v1.3.0.apk" "$PROJECT_DIR/灵境矩阵_v1.4.0.apk"
    echo "=== [4/4] APK 打包成功！ ==="
    ls -lh "$APK_TARGET"
else
    echo "未找到输出 APK 文件，请检查构建日志。"
    exit 1
fi
