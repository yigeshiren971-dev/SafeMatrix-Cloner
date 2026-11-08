# 灵境多开·安全矩阵 (SafeMatrix Cloner)

一款专为 **高风控大厂应用（闲鱼、支付宝、微信、QQ、淘宝等）** 打造的 **双引擎防封 + 同一应用不限个数多开** Android 客户端工程。

---

## 一、核心特性与防封架构

为什么市面上普通开源多开器（如未改版的 VirtualApp / BlackBox）多开微信、闲鱼、支付宝容易触发“环境异常”或封号？
1. **重签名必死**：修改 APK 包名重新签名会被微信、支付宝 Native 层 V2/V3 签名块校验当场识别。
2. **设备码雷同连坐**：所有分身共享同一 `ANDROID_ID` 与 `MediaDrm` 硬件 ID，一旦同机登录多个闲鱼/微信号，风控后台直接判定为“同设备群控/矩阵小号”连坐封禁。
3. **沙盒路径与内存特征暴露**：`/proc/self/maps` 中暴露 `libblackbox.so`、`libva++.so`、`xposed` 等黑名单关键字。

针对以上三大痛点，本项目设计并实现了 **「双引擎分级防封架构 (Dual-Engine Anti-Ban Architecture)」**：

### 1. 金刚盾 · 系统原生多用户零封号引擎 (`SystemProfileEngine`)
* **适用场景**：微信、闲鱼、支付宝、QQ 等主力高价值账号。
* **核心原理**：
  * 调用 Android 原生多用户容器与 `cmd package install-existing --user <userId> <pkg>` 零拷贝映射机制。
  * **0 字节修改官方 APK、100% 原装 V2/V3 签名、0 Hook、0 注入 `.so`**，分身直接运行在系统原生 `zygote` 孵化的正统进程中。
  * 配合 `setprop fw.max_users 64` 突破系统默认双开限制，实现系统级多开。

### 2. 隐匿盾 · 免授权深度反检测沙盒引擎 (`StealthSandboxEngine`)
* **适用场景**：免配置开箱即用，支持任意已安装 APP 一键无限新建分身（`#1, #2, #3, #4...` 不设上限）。
* **六大防封护盾 (`AntiDetectionHook` & `DeviceIdentityGenerator`)**：
  1. **原版签名无损穿透**：动态代理 `IPackageManager`，当分身自检签名（`GET_SIGNATURES` / `GET_SIGNING_CERTIFICATES`）时，100% 穿透返回宿主真机上正版 APK 的官方原装签名证书。
  2. **一机一码 · 合规硬件指纹持久化隔离**：
     * 每个分身创建时自动生成独立的 16 位 `ANDROID_ID`、64 位 `MediaDrm` 数字版权硬件 ID（闲鱼/支付宝必查项）、标准 `OAID`。
     * 严格遵循 **Luhn 模 10 校验位算法** 生成 15 位虚拟设备识别码，遵循 **IEEE OUI 真实厂商单播前缀** 生成虚拟网卡 MAC 与路由器 `Wi-Fi BSSID`（防同路由器 AP 节点批量关联）。
     * **实例级恒定持久化**：分身创建后指纹固定绑定，绝不每次启动乱变（避免触发“频繁换设备”风控）；同时支持手动点击「一键洗白换新机」。
  3. **独立隔离进程池 (`:p0` ~ `:p9`)**：每个分身运行在独立的 Linux 子进程（不同 PID）与独立 `DexClassLoader` 内存中，数据存储在无特征路径 `.sys_rt_env/u_<index>/<pkg>` 下。
  4. **Native C++ 隐匿保护 (`libhwui_ext_runtime.so`)**：
     * 摒弃敏感库名，伪装为系统渲染扩展库；
     * 使用 `prctl(PR_SET_NAME)` 将子进程名伪装为目标原版包名，并通过 `prctl(PR_SET_DUMPABLE, 0)` 阻止外部风控探针 `ptrace` 扫描内存。
  5. **隐藏 ADB / 开发者选项与敏感包名列表**：将 `ADB_ENABLED` 伪装为 `0`，并对分身隐藏本机已安装的多开器/Magisk/Hook 框架包名。
  6. **大厂风控雷达扫描 (`RiskScanner`)**：自动扫描本机已安装应用内嵌的阿里无线保镖 (`libsgmain.so`)、腾讯图灵盾 (`libwechatnormsg.so` / `libtersafe.so`)、数美、同盾等风控组件。

---

## 二、项目目录结构

```text
SafeMatrix/
├── app/
│   ├── build.gradle.kts
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml                  # 声明 QUERY_ALL_PACKAGES 与 :p0~:p9 独立沙盒进程池
│       ├── cpp/
│       │   ├── CMakeLists.txt
│       │   └── stealth_native.cpp               # Native C++ 进程名伪装与反 ptrace 探测保护
│       ├── java/com/safematrix/cloner/
│       │   ├── SafeMatrixApp.kt                 # 全局 Application (含 Android 9~15+ Hidden API 豁免)
│       │   ├── MainActivity.kt                  # Jetpack Compose 主控台 (分身矩阵/应用库/防封中心)
│       │   ├── model/
│       │   │   └── CloneModels.kt               # 分身实例、一机一码档案、防封配置数据模型
│       │   ├── security/
│       │   │   ├── DeviceIdentityGenerator.kt   # 一机一码生成器 (含 Luhn 算法与 IEEE OUI 校验)
│       │   │   ├── RiskScanner.kt               # 微信/闲鱼/支付宝安全 SDK 特征雷达扫描器
│       │   │   └── AntiDetectionHook.kt         # IPackageManager 原版签名穿透与环境净化代理
│       │   └── engine/
│       │       ├── CloneRepository.kt           # 无限分身生命周期管理、一机一码洗白、桌面快捷方式
│       │       ├── StealthSandboxEngine.kt      # 隐匿盾沙盒引擎 (Context 重定向与 APK 动态装载)
│       │       ├── SystemProfileEngine.kt       # 金刚盾系统原生多用户零封号引擎
│       │       ├── nativebridge/
│       │       │   └── NativeStealthBridge.kt   # JNI 桥接与平滑降级层
│       │       ├── service/
│       │       │   └── MatrixDaemonService.kt   # 多开子进程守护与防幽灵进程强杀服务
│       │       └── stub/
│       │           ├── StubActivity.kt          # :p0~:p9 独立子进程容器 Activity 与防封实时自检面板
│       │           ├── StubContentProvider.kt   # :p0~:p9 独立子进程 Provider 占坑
│       │           └── ShortcutProxyActivity.kt # 系统桌面分身快捷图标一键直达跳板
```

---

## 三、编译与运行指南

1. 使用 **Android Studio (Ladybug / Koala 或更高版本)** 直接打开本项目目录 `/Users/wang/Google开发An`。
2. 连接安卓真机（推荐 Android 10 ~ Android 15 真机测试），点击 **Run (`app`)** 即可直接安装运行。
3. 如需开启 C++ Native 层编译（编译 `libhwui_ext_runtime.so`），可在 `gradle.properties` 中添加 `enableNativeStealth=true` 并确保已安装 Android NDK。
