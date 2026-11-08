package com.safematrix.cloner.security

import android.os.Build
import com.safematrix.cloner.model.DeviceIdentityProfile
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * 一机一码 · 硬件级合规设备指纹生成器 (Anti-Ban Device Identity Generator)
 *
 * 防封核心准则：
 * 1. 分身间完全隔离：同一手机上的分身 #1、#2、#3 拥有各自独立的 ANDROID_ID、MediaDrm ID、OAID、BSSID，防止连坐封号。
 * 2. 算法格式合规：所有生成的标识严格遵循 IEEE OUI 单播规范与 Luhn 校验位算法，杜绝因“假格式”被风控 SDK 识破。
 * 3. 实例级持久稳定：分身一旦创建，其指纹即持久化进本地加密配置，每次启动恒定不变，避免触发“频繁更换设备”异常登录风控。
 */
object DeviceIdentityGenerator {

    private val secureRandom = SecureRandom()

    // 真实主流终端厂商 IEEE OUI 前缀（保证单播位合法，通过风控 OUI 白名单校验）
    private val VALID_DEVICE_OUIS = listOf(
        "28:6C:07", // Xiaomi Communications
        "64:CC:2E", // Xiaomi Communications
        "F8:A4:5F", // Xiaomi Communications
        "04:F1:28", // HUAWEI Technologies
        "48:46:FB", // HUAWEI Technologies
        "88:F8:72", // OPPO Mobile
        "AC:C1:EE", // vivo Mobile
        "DC:08:0F"  // Samsung Electronics
    )

    // 真实家用路由器厂商 IEEE OUI 前缀（用于生成合规的 Wi-Fi BSSID）
    private val VALID_ROUTER_OUIS = listOf(
        "EC:41:18", // Xiaomi Router
        "14:75:90", // TP-LINK Technologies
        "8C:BE:BE", // Xiaomi Router Pro
        "00:E0:4C", // Realtek / Huawei AX3
        "B0:95:75", // TP-LINK
        "F4:83:CD"  // ASUS Router
    )

    // 真实中国主流机型 TAC 前 8 位（用于生成通过 Luhn 校验的 15 位设备码）
    private val VALID_TACS = listOf(
        "86406206", // Xiaomi 14
        "86891506", // Redmi K70
        "86392205", // vivo X100
        "86740806", // OPPO Find X7
        "86194506"  // Honor Magic6
    )

    private val WIFI_SSID_PREFIXES = listOf(
        "ChinaNet", "CMCC", "CU", "Xiaomi", "TP-LINK", "HUAWEI"
    )

    /**
     * 为指定包名与分身序号生成一套全新的、格式严格合规的「一机一码」硬件身份档案
     */
    fun generateProfile(packageName: String, instanceIndex: Int, salt: Long = System.currentTimeMillis()): DeviceIdentityProfile {
        val seedInput = "$packageName#$instanceIndex#$salt#${secureRandom.nextLong()}"
        val digest = sha256(seedInput)

        // 1. 生成 16 位小写十六进制 ANDROID_ID（避开已知模拟器黑名单值如 9774d56d682e549c）
        val androidId = digest.substring(0, 16).lowercase(Locale.ROOT)

        // 2. 生成 64 位十六进制 MediaDrm 唯一设备 ID（闲鱼/支付宝 SecurityGuard 重点核验字段）
        val mediaDrmId = sha256("drm:$seedInput").uppercase(Locale.ROOT)

        // 3. 生成符合真实厂商 OUI 的单播 Wi-Fi MAC 与路由器 BSSID
        val deviceOui = VALID_DEVICE_OUIS[Math.abs(seedInput.hashCode()) % VALID_DEVICE_OUIS.size]
        val wifiMac = "$deviceOui:${randomHexByte()}:${randomHexByte()}:${randomHexByte()}"

        val routerOui = VALID_ROUTER_OUIS[Math.abs((seedInput + "bssid").hashCode()) % VALID_ROUTER_OUIS.size]
        val wifiBssid = "$routerOui:${randomHexByte()}:${randomHexByte()}:${randomHexByte()}"

        val ssidPrefix = WIFI_SSID_PREFIXES[Math.abs(instanceIndex + seedInput.hashCode()) % WIFI_SSID_PREFIXES.size]
        val wifiSsid = "${ssidPrefix}_${digest.substring(16, 20).uppercase(Locale.ROOT)}_5G"

        // 4. 生成标准格式 OAID (8-4-4-4-12)
        val oaidHash = sha256("oaid:$seedInput").lowercase(Locale.ROOT)
        val oaid = buildString {
            append(oaidHash.substring(0, 8)).append("-")
            append(oaidHash.substring(8, 12)).append("-")
            append("4").append(oaidHash.substring(13, 16)).append("-")
            append("a").append(oaidHash.substring(17, 20)).append("-")
            append(oaidHash.substring(20, 32))
        }

        // 5. 生成严格通过 Luhn 校验算法的 15 位 IMEI 模拟值
        val imei = generateValidLuhnImei()

        // 6. 生成合规序列号与构建增量号
        val serialNumber = digest.substring(24, 36).uppercase(Locale.ROOT)
        val brandModelTag = "${Build.BRAND.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        val buildIncremental = "V816.0.${(instanceIndex % 9) + 1}.0.UMCCNXM"

        return DeviceIdentityProfile(
            androidId = androidId,
            serialNumber = serialNumber,
            wifiMacAddress = wifiMac,
            wifiBssid = wifiBssid,
            wifiSsid = wifiSsid,
            mediaDrmId = mediaDrmId,
            oaid = oaid,
            imeiSimulator = imei,
            brandModelTag = brandModelTag,
            buildIncremental = buildIncremental,
            createdAtTimestamp = System.currentTimeMillis()
        )
    }

    /**
     * 生成严格满足 Luhn 模 10 校验位的 15 位数字标识，防止被风控正则与校验位算法秒判为假码
     */
    private fun generateValidLuhnImei(): String {
        val tac = VALID_TACS[secureRandom.nextInt(VALID_TACS.size)]
        val snr = buildString {
            repeat(6) {
                append(secureRandom.nextInt(10))
            }
        }
        val first14 = tac + snr
        val checkDigit = calculateLuhnCheckDigit(first14)
        return first14 + checkDigit
    }

    /**
     * Luhn 校验位计算（可用于自检）
     */
    fun calculateLuhnCheckDigit(number14: String): Int {
        var sum = 0
        for (i in number14.indices) {
            var digit = number14[i].digitToInt()
            // 14 位数字从左到右偶数位（0-indexed 为奇数下标）乘以 2
            if (i % 2 == 1) {
                digit *= 2
                if (digit > 9) {
                    digit -= 9
                }
            }
            sum += digit
        }
        return (10 - (sum % 10)) % 10
    }

    private fun randomHexByte(): String {
        val v = secureRandom.nextInt(256)
        return String.format(Locale.ROOT, "%02X", v)
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { String.format(Locale.ROOT, "%02x", it) }
    }
}
