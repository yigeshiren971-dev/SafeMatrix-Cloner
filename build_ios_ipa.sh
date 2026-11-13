#!/bin/zsh
set -e

PROJECT_DIR="/Users/wang/Google开发An"
IOS_DIR="$PROJECT_DIR/ios/LingJingMatrix"
BUILD_DIR="/tmp/ljm_ios_ipa_build"
APP_BUNDLE="$BUILD_DIR/Payload/LingJingMatrix.app"
IPA_OUTPUT="$PROJECT_DIR/灵境矩阵_iOS_v1.9.11.ipa"

echo "=== [1/5] 准备 iOS 构建工作目录 ==="
rm -rf "$BUILD_DIR"
mkdir -p "$APP_BUNDLE"
mkdir -p "/tmp/swift-module-cache"

SDK_PATH="/Library/Developer/CommandLineTools/SDKs/MacOSX.sdk"

echo "=== [2/5] 编译 ARM64 iOS 原生二进制 (Swift 5 / UIKit / SwiftUI / WebKit) ==="
/usr/bin/swiftc -O \
    -target arm64-apple-ios17.0-macabi \
    -sdk "$SDK_PATH" \
    -F "$SDK_PATH/System/iOSSupport/System/Library/Frameworks" \
    -I "$SDK_PATH/System/iOSSupport/usr/include" \
    -module-cache-path "/tmp/swift-module-cache" \
    "$IOS_DIR/LingJingMatrixApp.swift" \
    "$IOS_DIR/Models/CloneModels.swift" \
    "$IOS_DIR/Engine/ZipArchiveEngine.swift" \
    "$IOS_DIR/Engine/IPACloneEngine.swift" \
    "$IOS_DIR/Engine/IdentityIsolationEngine.swift" \
    "$IOS_DIR/Engine/CloneRepository.swift" \
    "$IOS_DIR/Views/IsolatedWorkspaceView.swift" \
    "$IOS_DIR/Views/MainMatrixView.swift" \
    -o "$APP_BUNDLE/LingJingMatrix"

echo "=== [3/5] 重写 Mach-O LC_BUILD_VERSION 与 iOS 动态库符号路径 ==="
/usr/bin/vtool -set-build-version ios 15.0 18.0 -replace \
    -output "$APP_BUNDLE/LingJingMatrix" "$APP_BUNDLE/LingJingMatrix"

/usr/bin/install_name_tool \
    -change "/System/Library/Frameworks/Combine.framework/Versions/A/Combine" "/System/Library/Frameworks/Combine.framework/Combine" \
    -change "/System/Library/Frameworks/CoreFoundation.framework/Versions/A/CoreFoundation" "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation" \
    -change "/System/Library/Frameworks/Foundation.framework/Versions/C/Foundation" "/System/Library/Frameworks/Foundation.framework/Foundation" \
    -change "/System/iOSSupport/System/Library/Frameworks/SwiftUI.framework/Versions/A/SwiftUI" "/System/Library/Frameworks/SwiftUI.framework/SwiftUI" \
    -change "/System/iOSSupport/System/Library/Frameworks/UIKit.framework/Versions/A/UIKit" "/System/Library/Frameworks/UIKit.framework/UIKit" \
    -change "/System/iOSSupport/System/Library/Frameworks/WebKit.framework/Versions/A/WebKit" "/System/Library/Frameworks/WebKit.framework/WebKit" \
    "$APP_BUNDLE/LingJingMatrix"

chmod 755 "$APP_BUNDLE/LingJingMatrix"

echo "=== [3.5/5] 编译 iOS 分身运行时自愈引擎 (libLjmIosHook.dylib) ==="
/usr/bin/clang -O2 -dynamiclib -fobjc-arc \
    -target arm64-apple-ios17.0-macabi \
    -isysroot "$SDK_PATH" \
    -F "$SDK_PATH/System/iOSSupport/System/Library/Frameworks" \
    -I "$SDK_PATH/System/iOSSupport/usr/include" \
    -framework Foundation \
    -install_name "@executable_path/libLjmIosHook.dylib" \
    "$IOS_DIR/RuntimeHook/LjmIosRuntimeHook.m" \
    -o "$APP_BUNDLE/libLjmIosHook.dylib"

/usr/bin/vtool -set-build-version ios 15.0 18.0 -replace \
    -output "$APP_BUNDLE/libLjmIosHook.dylib" "$APP_BUNDLE/libLjmIosHook.dylib"

/usr/bin/install_name_tool \
    -change "/System/Library/Frameworks/CoreFoundation.framework/Versions/A/CoreFoundation" "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation" \
    -change "/System/Library/Frameworks/Foundation.framework/Versions/C/Foundation" "/System/Library/Frameworks/Foundation.framework/Foundation" \
    "$APP_BUNDLE/libLjmIosHook.dylib"

chmod 755 "$APP_BUNDLE/libLjmIosHook.dylib"

echo "=== [4/5] 封装 iOS Info.plist、应用图标与 Ad-Hoc 签名 ==="
cat > "$APP_BUNDLE/Info.plist" << 'EOF'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
	<key>CFBundleDevelopmentRegion</key>
	<string>zh_CN</string>
	<key>CFBundleDisplayName</key>
	<string>灵境矩阵</string>
	<key>CFBundleExecutable</key>
	<string>LingJingMatrix</string>
	<key>CFBundleIdentifier</key>
	<string>com.safematrix.cloner.ios</string>
	<key>CFBundleInfoDictionaryVersion</key>
	<string>6.0</string>
	<key>CFBundleName</key>
	<string>LingJingMatrix</string>
	<key>CFBundlePackageType</key>
	<string>APPL</string>
	<key>CFBundleShortVersionString</key>
	<string>1.9.11</string>
	<key>CFBundleVersion</key>
	<string>120</string>
	<key>DTPlatformName</key>
	<string>iphoneos</string>
	<key>LSRequiresIPhoneOS</key>
	<true/>
	<key>MinimumOSVersion</key>
	<string>15.0</string>
	<key>UIDeviceFamily</key>
	<array>
		<integer>1</integer>
		<integer>2</integer>
	</array>
	<key>LSSupportsOpeningDocumentsInPlace</key>
	<true/>
	<key>UIFileSharingEnabled</key>
	<true/>
	<key>UIUserInterfaceStyle</key>
	<string>Dark</string>
	<key>UIApplicationSceneManifest</key>
	<dict>
		<key>UIApplicationSupportsMultipleScenes</key>
		<true/>
	</dict>
	<key>UILaunchScreen</key>
	<dict/>
	<key>CFBundleIcons</key>
	<dict>
		<key>CFBundlePrimaryIcon</key>
		<dict>
			<key>CFBundleIconFiles</key>
			<array>
				<string>AppIcon60x60</string>
			</array>
			<key>CFBundleIconName</key>
			<string>AppIcon</string>
		</dict>
	</dict>
	<key>UISupportedInterfaceOrientations</key>
	<array>
		<string>UIInterfaceOrientationPortrait</string>
		<string>UIInterfaceOrientationLandscapeLeft</string>
		<string>UIInterfaceOrientationLandscapeRight</string>
	</array>
	<key>CFBundleURLTypes</key>
	<array>
		<dict>
			<key>CFBundleTypeRole</key>
			<string>Editor</string>
			<key>CFBundleURLName</key>
			<string>com.safematrix.cloner.ios</string>
			<key>CFBundleURLSchemes</key>
			<array>
				<string>ljmatrix</string>
			</array>
		</dict>
	</array>
	<key>NSAppTransportSecurity</key>
	<dict>
		<key>NSAllowsArbitraryLoads</key>
		<true/>
	</dict>
</dict>
</plist>
EOF

/usr/bin/plutil -convert binary1 "$APP_BUNDLE/Info.plist"
printf "APPL????" > "$APP_BUNDLE/PkgInfo"

ICON_SRC="$IOS_DIR/Assets.xcassets/AppIcon.appiconset/icon_1024.png"
/usr/bin/sips -z 120 120 "$ICON_SRC" --out "$APP_BUNDLE/AppIcon60x60@2x.png" >/dev/null
/usr/bin/sips -z 180 180 "$ICON_SRC" --out "$APP_BUNDLE/AppIcon60x60@3x.png" >/dev/null
/usr/bin/sips -z 152 152 "$ICON_SRC" --out "$APP_BUNDLE/AppIcon76x76@2x~ipad.png" >/dev/null

/usr/bin/codesign --force --deep --sign - "$APP_BUNDLE"

echo "=== [5/5] 打包生成 iOS IPA 安装包 ==="
rm -f "$IPA_OUTPUT" "$PROJECT_DIR/灵境矩阵_iOS_v1.4.0.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.5.0.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.6.0.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.7.0.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.8.0.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.9.0.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.9.1.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.9.2.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.9.3.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.9.4.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.9.5.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.9.6.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.9.7.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.9.8.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.9.9.ipa" "$PROJECT_DIR/灵境矩阵_iOS_v1.9.10.ipa"
cd "$BUILD_DIR"
/usr/bin/zip -qry -9 "$IPA_OUTPUT" Payload
ls -lh "$IPA_OUTPUT"
echo "=== iOS IPA 打包完成: $IPA_OUTPUT ==="
