package com.safematrix.cloner.model

import android.graphics.drawable.Drawable

/**
 * 多开引擎工作模式
 */
enum class EngineMode(
    val title: String,
    val badge: String,
    val description: String
) {
    /**
     * 金刚盾：系统原生多用户容器隔离模式 (System Multi-User / Profile Engine)
     * 原理：调用 Android 原生 UserManager + install-existing，0 修改 APK、0 Hook、0 注入，
     * 微信、闲鱼、支付宝、QQ 100% 原生环境运行，彻底杜绝封号。
     */
    SYSTEM_NATIVE_PROFILE(
        title = "金刚盾 · 系统原生零封号引擎",
        badge = "推荐 · 零封号",
        description = "复用安卓底层原生多用户隔离与 install-existing 零拷贝映射，官方原版签名、零 Hook 注入，专攻微信、闲鱼、支付宝、QQ 等严苛风控应用。"
    ),

    /**
     * 隐匿盾：免授权深度去特征沙盒引擎 (Stealth Virtual Sandbox Engine)
     * 原理：独立进程池 (:p0~:p9) + 一机一码设备指纹隔离 + 原始签名穿透 + 栈回溯与 Maps 痕迹清洗。
     */
    STEALTH_SANDBOX(
        title = "隐匿盾 · 免授权无限沙盒引擎",
        badge = "免配置 · 秒多开",
        description = "内置独立进程池与一机一码硬件指纹隔离层，无需外部授权即可无限新建分身，自动启用原版签名穿透与调用栈隐匿。"
    )
}

/**
 * 目标应用的风控强度评级
 */
enum class RiskLevel(
    val label: String,
    val protectionAdvice: String
) {
    EXTREME(
        label = "极高风控 (大厂核心)",
        protectionAdvice = "检测到高强度安全组件（如微信 TuringShield / 阿里无线保镖 SecurityGuard），已自动锁定「一机一码持久化指纹 + 原始签名穿透 + 调试特征抹除」。强烈建议开启金刚盾或保持各分身独立设备码。"
    ),
    HIGH(
        label = "高风控 (电商/社交)",
        protectionAdvice = "检测到设备指纹采集与加固壳特征，已自动为每个分身分配独立 ANDROID_ID、MediaDrm 标识与 Wi-Fi BSSID 扰动。"
    ),
    NORMAL(
        label = "常规风控",
        protectionAdvice = "标准沙盒隔离与独立存储目录即可安全稳定多开。"
    )
}

/**
 * 手机中已安装的应用信息
 */
data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val sourceApkPath: String,
    val nativeLibDir: String,
    val icon: Drawable?,
    val isHighFrequencyTarget: Boolean,
    val riskLevel: RiskLevel,
    val detectedSecuritySdks: List<String>,
    val cloneCount: Int = 0
)

/**
 * 一机一码：每个分身实例专属且持久化固定的模拟硬件身份档案
 * 注意：风控对抗的核心原则是「不同分身之间彼此隔离，但同一分身每次启动必须保持指纹恒定」，
 * 绝不能每次启动随机乱变，否则会被判定为频繁换机/环境异常！
 */
data class DeviceIdentityProfile(
    val androidId: String,          // 16位十六进制独立 ANDROID_ID
    val serialNumber: String,       // 独立设备序列号
    val wifiMacAddress: String,     // 符合真实 IEEE OUI 厂商前缀的 MAC 地址
    val wifiBssid: String,          // 虚拟路由器 BSSID（防同基站批量关联）
    val wifiSsid: String,           // 虚拟 Wi-Fi 名称
    val mediaDrmId: String,         // 32字节 Hex 硬件级 MediaDrm 数字版权唯一标识（闲鱼/支付宝必查项）
    val oaid: String,               // 虚拟匿名设备标识符 (OAID/AAID)
    val imeiSimulator: String,      // 符合 Luhn 校验算法的 15 位虚拟设备识别码
    val brandModelTag: String,      // 设备型号微调标签（如 Xiaomi 23127PN0CC）
    val buildIncremental: String,   // 系统构建增量版本号
    val createdAtTimestamp: Long
)

/**
 * 单个多开分身实例模型
 * 同一 packageName 可以拥有 instanceIndex = 1, 2, 3, 4... 不限个数
 */
data class CloneInstance(
    val id: String,                         // 唯一分身ID，例如 "com.taobao.idlefish#1"
    val packageName: String,                // 目标应用包名
    val appName: String,                    // 原始应用名
    val customLabel: String,                // 用户自定义分身名称，如 "闲鱼 #1 [数码店]"
    val instanceIndex: Int,                 // 分身序号：1, 2, 3, 4...（不限上限）
    val assignedProcessSlot: Int,           // 分配的独立沙盒进程槽位 (0..9 -> :p0..:p9)
    val systemUserId: Int?,                 // 若使用金刚盾系统多用户引擎，对应的系统级 UserId (如 10, 11, 12...)
    val engineMode: EngineMode,             // 该分身采用的多开防封引擎模式
    val riskLevel: RiskLevel,               // 风控等级
    val deviceIdentity: DeviceIdentityProfile, // 该分身绑定的持久化一机一码指纹
    val dataDirPath: String,                // 该分身独立的沙盒数据目录路径
    val createdAt: Long,                    // 创建时间戳
    val lastLaunchedAt: Long = 0L,          // 最近启动时间
    val isRunning: Boolean = false          // 当前进程是否运行中
)

/**
 * 全局防封护盾配置开关
 */
data class AntiBanConfig(
    val preferredEngine: EngineMode = EngineMode.STEALTH_SANDBOX,
    val enableSignatureSpoof: Boolean = true,          // 原版 V2/V3 签名穿透保护
    val enableDeviceIdIsolation: Boolean = true,       // 一机一码 ANDROID_ID & MediaDrm 隔离
    val enableMapsAndStackClean: Boolean = true,       // /proc/self/maps 与异常调用栈清洗
    val enableHideAdbAndRoot: Boolean = true,          // 抹除 ADB 调试、开发者选项与 Root 痕迹
    val enableWifiBssidPerturbation: Boolean = true,   // Wi-Fi BSSID 微扰防同网多号关联封控
    val enablePhantomProcessGuard: Boolean = true      // Android 12+ 幽灵进程防强杀保活
)
