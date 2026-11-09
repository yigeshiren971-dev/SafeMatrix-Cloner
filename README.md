# 灵境矩阵（SafeMatrix-Cloner）

灵境矩阵是一个 Android APK 和 iOS IPA 分身实验工程。**本地数据隔离不等于账号风险隔离。** 项目不能保证任何账号免于限制，也不建议把重打包的分身用于主力账号、支付或其他重要操作。优先使用官方客户端；需要同时运行多个账号时，选择设备或组织正式支持的系统空间，并遵守应用服务方的规则。

## Android 的两种隔离方式

- **厂商应用分身或系统资料空间**：系统可让原版应用在另一个 Android 用户或资料空间运行。官方 APK、包名和签名保持原样，系统为不同空间分配独立的 UID 和私有数据。具体应用、通知、联系人和跨空间分享能力由厂商与管理员决定。[Android 多用户](https://source.android.com/docs/devices/admin/multi-user) · [三星应用分身](https://www.samsung.com/us/support/answer/ANS10001650/) · [Android 工作资料](https://developer.android.com/work/guide)
- **本项目当前默认的 APK 重打包**：用 `<原包名>.ljm<序号>` 安装重新签名的 APK。系统为不同包分配独立 UID 与应用私有目录；同一用户的公共媒体和系统入口仍取决于权限与平台策略。运行时注入的兼容层不改变 APK 已被修改的事实，也不能证明服务端如何识别设备或账号。[Android 应用沙盒](https://source.android.com/docs/security/app-sandbox) · [应用签名与更新](https://developer.android.com/google/play/app-updates)

仓库中的 `SystemProfileEngine` 是旧的实验入口，并非厂商分身的等价实现。它目前可能在系统空间不可用时转到旧沙盒；对必须运行官方原包的场景，请直接从设备的系统入口操作。推荐的后续架构是只识别已经存在、用户授权的系统空间，并在不能启动时明确提示，不自动转到重打包路线。

切换到原版应用或系统分身时，通过应用提供的备份、导出、迁移或重新登录完成迁移。现有 `.ljm` 包和原版的包名及签名不同，不能互相覆盖，也不应直接复制登录令牌。

## 代码位置

- `app/src/main/java/com/safematrix/cloner/engine/apkcloner/`：Android APK 重打包、Manifest 修补和分身签名。
- `runtime-hook-src/`：Android 分身的运行时兼容层。Android 构建会生成 `app/src/main/assets/ljm_runtime_hook.dex`。
- `app/src/main/java/com/safematrix/cloner/engine/SystemProfileEngine.kt`：旧系统资料空间实验入口。
- `ios/LingJingMatrix/`：iOS 客户端和 IPA 重打包实验代码。

## 本地构建

项目根目录运行：

```sh
./build_apk.sh
./build_ios_ipa.sh
```

Android 脚本先生成运行时 DEX，再构建调试 APK。iOS 脚本生成本地打包产物。脚本使用本机配置的 SDK 与工具链路径；换机器构建前请核对脚本中的路径。
