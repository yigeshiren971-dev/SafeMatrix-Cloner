package com.safematrix.cloner.security

import com.safematrix.cloner.model.RiskLevel
import java.io.File

/**
 * 大厂安全组件与反多开风控特征扫描器 (Anti-Ban Risk Scanner)
 *
 * 自动识别微信、QQ、支付宝、闲鱼等高敏应用及其内置的 Native 风控 SDK，
 * 为多开引擎自动配置最优防封护盾策略。
 */
object RiskScanner {

    /**
     * 用户点名及国内最常见的高频多开应用白名单与风控映射
     */
    private val HIGH_RISK_PACKAGES = mapOf(
        "com.tencent.mm" to Pair(
            RiskLevel.EXTREME,
            listOf("腾讯图灵盾 (TuringShield)", "微信安全加固 (libwechatnormsg.so)", "原版 V2/V3 签名强校验")
        ),
        "com.tencent.mobileqq" to Pair(
            RiskLevel.EXTREME,
            listOf("腾讯安全中心 (QSec)", "MSF 设备指纹绑定", "调用栈完整性校验")
        ),
        "com.eg.android.AlipayGphone" to Pair(
            RiskLevel.EXTREME,
            listOf("蚂蚁金服无线保镖 (APSecuritySDK)", "Native SVC 系统调用检测", "MediaDrm 硬件指纹核验")
        ),
        "com.taobao.idlefish" to Pair(
            RiskLevel.EXTREME,
            listOf("阿里聚安全无线保镖 (libsgmain.so)", "闲鱼多账号同机关联风控", "MediaDrm & OAID 穿透检测")
        ),
        "com.taobao.taobao" to Pair(
            RiskLevel.EXTREME,
            listOf("阿里无线保镖 (SecurityGuard)", "MTOP 签名环境因子校验")
        ),
        "com.xingin.xhs" to Pair(
            RiskLevel.HIGH,
            listOf("小红书数美设备指纹 (Shumei)", "多账号同 ANDROID_ID 限流检测")
        ),
        "com.ss.android.ugc.aweme" to Pair(
            RiskLevel.HIGH,
            listOf("字节安全防护 (libmetasec_ml.so)", "MSSDK 设备环境认证")
        ),
        "com.xunmeng.pinduoduo" to Pair(
            RiskLevel.HIGH,
            listOf("拼多多风控组件 (libpdd_secure.so)", "多开沙盒路径特征扫描")
        )
    )

    /**
     * Native .so 库特征字典（用于扫描未知第三方应用是否内嵌了商业反多开/风控 SDK）
     */
    private val NATIVE_SDK_SIGNATURES = mapOf(
        "libsgmain" to "阿里无线保镖 (Alibaba SecurityGuard)",
        "libsgsecuritybody" to "阿里人机与环境风控",
        "libwechatnormsg" to "微信环境安全检测 (WeChat NorMsg)",
        "libtersafe" to "腾讯安全反外挂 (TerSafe)",
        "libtup" to "腾讯协议安全组件",
        "libmsaoaidsec" to "MSA 移动安全联盟 OAID 检测",
        "libsmanti" to "数美天网设备指纹 (Shumei)",
        "libtongdun" to "同盾设备指纹风控 (TongDun)",
        "libdexhelper" to "梆梆企业级加固壳",
        "libjiagu" to "360 加固保防护",
        "libexec" to "爱加密安全壳"
    )

    /**
     * 判断是否为重点推荐优先展示的高频多开应用
     */
    fun isHighFrequencyApp(packageName: String): Boolean {
        return HIGH_RISK_PACKAGES.containsKey(packageName)
    }

    /**
     * 综合评估指定已安装应用的风控等级与内嵌安全 SDK
     */
    fun analyzePackageRisk(packageName: String, nativeLibDir: String?): Pair<RiskLevel, List<String>> {
        val detectedSdks = mutableListOf<String>()

        // 1. 匹配已知大厂核心应用库
        val preset = HIGH_RISK_PACKAGES[packageName]
        if (preset != null) {
            detectedSdks.addAll(preset.second)
        }

        // 2. 扫描应用 nativeLibraryDir 下的真实 .so 特征
        if (!nativeLibDir.isNullOrBlank()) {
            val dir = File(nativeLibDir)
            if (dir.exists() && dir.isDirectory) {
                val files = dir.listFiles()
                files?.forEach { soFile ->
                    val fileName = soFile.name.lowercase()
                    NATIVE_SDK_SIGNATURES.forEach { (sigPrefix, sdkDesc) ->
                        if (fileName.contains(sigPrefix) && !detectedSdks.contains(sdkDesc)) {
                            detectedSdks.add(sdkDesc)
                        }
                    }
                }
            }
        }

        // 3. 确定最终风控等级
        val finalRiskLevel = when {
            preset != null -> preset.first
            detectedSdks.size >= 2 -> RiskLevel.EXTREME
            detectedSdks.isNotEmpty() -> RiskLevel.HIGH
            else -> RiskLevel.NORMAL
        }

        if (detectedSdks.isEmpty()) {
            detectedSdks.add("标准 Android 签名与沙盒校验")
        }

        return Pair(finalRiskLevel, detectedSdks)
    }
}
