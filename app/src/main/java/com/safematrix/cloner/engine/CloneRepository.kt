package com.safematrix.cloner.engine

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import com.safematrix.cloner.engine.stub.ShortcutProxyActivity
import com.safematrix.cloner.model.AntiBanConfig
import com.safematrix.cloner.model.CloneInstance
import com.safematrix.cloner.model.DeviceIdentityProfile
import com.safematrix.cloner.model.EngineMode
import com.safematrix.cloner.model.InstalledAppInfo
import com.safematrix.cloner.model.RiskLevel
import com.safematrix.cloner.security.DeviceIdentityGenerator
import com.safematrix.cloner.security.RiskScanner
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 多开分身实例与防封配置持久化仓库 (Clone Instance & Anti-Ban Repository)
 *
 * 支持：
 * - 扫描手机全部已安装应用（智能识别微信、闲鱼、支付宝、QQ 等高频应用与风控 SDK）
 * - 同一应用不限个数创建分身 (#1, #2, #3, #4... 无上限)
 * - 每个分身独立持久化「一机一码」硬件指纹与独立存储空间
 * - 支持一键洗白重置设备码、清理单分身数据、创建独立桌面快捷方式
 */
class CloneRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("safematrix_clones_store", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_CLONES_JSON = "key_clones_json_v1"
        private const val KEY_ANTIBAN_CONFIG = "key_antiban_config_v1"
        private const val MAX_PROCESS_SLOTS = 10 // 对应 AndroidManifest 中预置的 :p0 ~ :p9 独立进程池
    }

    /**
     * 扫描当前设备上所有可多开的已安装应用
     */
    fun scanInstalledApps(currentClones: List<CloneInstance>): List<InstalledAppInfo> {
        val pm = context.packageManager
        val cloneCountMap = currentClones.groupingBy { it.packageName }.eachCount()

        val packages = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledPackages(0)
            }
        } catch (e: Exception) {
            emptyList()
        }

        val result = mutableListOf<InstalledAppInfo>()

        for (pkgInfo in packages) {
            val appInfo = pkgInfo.applicationInfo ?: continue
            val pkgName = pkgInfo.packageName

            // 排除多开宿主自身
            if (pkgName == context.packageName) continue

            val isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSystemApp = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val isHighFreq = RiskScanner.isHighFrequencyApp(pkgName)

            // 仅保留用户安装的第三方应用、更新过的系统应用、或重点多开目标应用
            if (isSystemApp && !isUpdatedSystemApp && !isHighFreq) {
                continue
            }

            // 必须具有可启动的主入口 Activity
            if (pm.getLaunchIntentForPackage(pkgName) == null && !isHighFreq) {
                continue
            }

            val appName = try {
                pm.getApplicationLabel(appInfo).toString()
            } catch (e: Exception) {
                pkgName
            }

            val icon: Drawable? = try {
                pm.getApplicationIcon(appInfo)
            } catch (e: Exception) {
                null
            }

            val (riskLevel, detectedSdks) = RiskScanner.analyzePackageRisk(
                packageName = pkgName,
                nativeLibDir = appInfo.nativeLibraryDir
            )

            val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }

            result.add(
                InstalledAppInfo(
                    packageName = pkgName,
                    appName = appName,
                    versionName = pkgInfo.versionName ?: "1.0",
                    versionCode = versionCode,
                    sourceApkPath = appInfo.sourceDir ?: "",
                    nativeLibDir = appInfo.nativeLibraryDir ?: "",
                    icon = icon,
                    isHighFrequencyTarget = isHighFreq,
                    riskLevel = riskLevel,
                    detectedSecuritySdks = detectedSdks,
                    cloneCount = cloneCountMap[pkgName] ?: 0
                )
            )
        }

        // 排序规则：重点应用（微信/闲鱼/支付宝/QQ等）优先 -> 已创建分身数多的优先 -> 按名称排序
        return result.sortedWith(
            compareByDescending<InstalledAppInfo> { it.isHighFrequencyTarget }
                .thenByDescending { it.cloneCount }
                .thenByDescending { it.riskLevel.ordinal == 0 }
                .thenBy { it.appName }
        )
    }

    /**
     * 加载所有已创建的分身实例列表
     */
    fun loadCloneInstances(): List<CloneInstance> {
        val rawJson = prefs.getString(KEY_CLONES_JSON, null) ?: return emptyList()
        return try {
            val array = JSONArray(rawJson)
            val list = mutableListOf<CloneInstance>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(parseCloneFromJson(obj))
            }
            list.sortedWith(compareBy({ it.packageName }, { it.instanceIndex }))
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * 为指定应用创建 1 个或批量创建 N 个多开分身实例（不限个数！）
     * @param app 目标已安装应用
     * @param count 本次连续创建的分身个数（例如一次连开 3 个闲鱼）
     * @param customTagPrefix 自定义后缀或备注（如 "工作号"、"闲置店"）
     * @param engineMode 选用的防封引擎模式
     */
    fun createCloneInstances(
        app: InstalledAppInfo,
        count: Int = 1,
        customTagPrefix: String = "",
        engineMode: EngineMode
    ): List<CloneInstance> {
        val existing = loadCloneInstances().toMutableList()
        val samePkgClones = existing.filter { it.packageName == app.packageName }
        var nextIndex = (samePkgClones.maxOfOrNull { it.instanceIndex } ?: 0) + 1

        val newlyCreated = mutableListOf<CloneInstance>()
        val safeCount = count.coerceIn(1, 50)

        for (n in 0 until safeCount) {
            val index = nextIndex++
            val cloneId = "${app.packageName}#$index"

            // 动态分配独立沙盒进程槽位 (:p0 ~ :p9 循环负载均衡)
            val processSlot = (existing.size + n) % MAX_PROCESS_SLOTS

            // 生成无特征的独立沙盒存储目录 (.sys_rt_env/u_<index>/<packageName>)
            val isolatedDir = File(
                context.filesDir,
                ".sys_rt_env/u_$index/${app.packageName}"
            )
            StealthSandboxEngine.ensureIsolatedDirectories(isolatedDir.absolutePath)

            // 生成一机一码持久化设备指纹档案
            val deviceIdentity = DeviceIdentityGenerator.generateProfile(
                packageName = app.packageName,
                instanceIndex = index,
                salt = System.nanoTime() + n
            )

            val label = if (customTagPrefix.isNotBlank()) {
                if (safeCount > 1) {
                    "${app.appName} #$index [$customTagPrefix-${n + 1}]"
                } else {
                    "${app.appName} #$index [$customTagPrefix]"
                }
            } else {
                "${app.appName} #$index"
            }

            val instance = CloneInstance(
                id = cloneId,
                packageName = app.packageName,
                appName = app.appName,
                customLabel = label,
                instanceIndex = index,
                assignedProcessSlot = processSlot,
                systemUserId = if (engineMode == EngineMode.SYSTEM_NATIVE_PROFILE) (10 + index) else null,
                engineMode = engineMode,
                riskLevel = app.riskLevel,
                deviceIdentity = deviceIdentity,
                dataDirPath = isolatedDir.absolutePath,
                createdAt = System.currentTimeMillis(),
                lastLaunchedAt = 0L,
                isRunning = false
            )

            existing.add(instance)
            newlyCreated.add(instance)
        }

        saveCloneInstances(existing)
        return newlyCreated
    }

    /**
     * 启动指定的多开分身实例
     */
    fun launchClone(instance: CloneInstance): Result<String> {
        val all = loadCloneInstances().map {
            if (it.id == instance.id) {
                it.copy(lastLaunchedAt = System.currentTimeMillis(), isRunning = true)
            } else {
                it
            }
        }
        saveCloneInstances(all)

        return when (instance.engineMode) {
            EngineMode.SYSTEM_NATIVE_PROFILE -> {
                SystemProfileEngine.launchInSystemProfile(context, instance)
            }
            EngineMode.STEALTH_SANDBOX -> {
                StealthSandboxEngine.launchInStealthSandbox(context, instance)
            }
        }
    }

    /**
     * 一键洗白 / 重置指定分身的「一机一码」硬件指纹并清空旧登录缓存（相当于为该分身换了一台新手机）
     */
    fun resetDeviceIdentityAndClearData(cloneId: String): CloneInstance? {
        val list = loadCloneInstances().toMutableList()
        val idx = list.indexOfFirst { it.id == cloneId }
        if (idx == -1) return null

        val old = list[idx]
        // 清理该分身实例目录下的缓存与旧设备记录
        val dataDir = File(old.dataDirPath)
        if (dataDir.exists()) {
            dataDir.deleteRecursively()
        }
        StealthSandboxEngine.ensureIsolatedDirectories(old.dataDirPath)

        // 生成全新的合规一机一码硬件身份
        val newIdentity = DeviceIdentityGenerator.generateProfile(
            packageName = old.packageName,
            instanceIndex = old.instanceIndex,
            salt = System.nanoTime()
        )

        val updated = old.copy(
            deviceIdentity = newIdentity,
            isRunning = false
        )
        list[idx] = updated
        saveCloneInstances(list)
        return updated
    }

    /**
     * 修改分身自定义名称或切换该分身的防封引擎模式
     */
    fun updateCloneMeta(cloneId: String, newLabel: String, newEngineMode: EngineMode) {
        val list = loadCloneInstances().map {
            if (it.id == cloneId) {
                it.copy(
                    customLabel = newLabel.ifBlank { "${it.appName} #${it.instanceIndex}" },
                    engineMode = newEngineMode,
                    systemUserId = if (newEngineMode == EngineMode.SYSTEM_NATIVE_PROFILE) (10 + it.instanceIndex) else null
                )
            } else {
                it
            }
        }
        saveCloneInstances(list)
    }

    /**
     * 强行停止指定分身的独立沙盒进程 (:p0 ~ :p9)
     */
    fun forceStopClone(instance: CloneInstance) {
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val targetProcName = "${context.packageName}:p${instance.assignedProcessSlot}"
            am?.runningAppProcesses?.forEach { proc ->
                if (proc.processName == targetProcName) {
                    android.os.Process.killProcess(proc.pid)
                }
            }
        } catch (_: Exception) {
        }
        val list = loadCloneInstances().map {
            if (it.id == instance.id) it.copy(isRunning = false) else it
        }
        saveCloneInstances(list)
    }

    /**
     * 删除指定分身并彻底销毁其沙盒数据目录
     */
    fun deleteCloneInstance(cloneId: String) {
        val list = loadCloneInstances().toMutableList()
        val target = list.find { it.id == cloneId }
        if (target != null) {
            forceStopClone(target)
            File(target.dataDirPath).deleteRecursively()
            list.removeAll { it.id == cloneId }
            saveCloneInstances(list)
        }
    }

    /**
     * 为指定分身在手机系统桌面创建独立快捷方式（如 "闲鱼 #2"）
     */
    fun createDesktopShortcut(instance: CloneInstance, appIcon: Drawable?): Result<String> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val shortcutManager = context.getSystemService(ShortcutManager::class.java)
                if (shortcutManager != null && shortcutManager.isRequestPinShortcutSupported) {
                    val launchIntent = Intent(context, ShortcutProxyActivity::class.java).apply {
                        action = "com.safematrix.cloner.ACTION_LAUNCH_CLONE"
                        putExtra(StealthSandboxEngine.EXTRA_CLONE_ID, instance.id)
                    }

                    val iconBitmap = drawableToBitmap(appIcon)
                    val icon = if (iconBitmap != null) {
                        Icon.createWithBitmap(iconBitmap)
                    } else {
                        Icon.createWithResource(context, android.R.drawable.sym_def_app_icon)
                    }

                    val pinShortcutInfo = ShortcutInfo.Builder(context, "shortcut_${instance.id}")
                        .setShortLabel(instance.customLabel)
                        .setLongLabel("启动多开分身: ${instance.customLabel}")
                        .setIcon(icon)
                        .setIntent(launchIntent)
                        .build()

                    val pinnedShortcutCallbackIntent = shortcutManager.createShortcutResultIntent(pinShortcutInfo)
                    val successCallback = PendingIntent.getBroadcast(
                        context,
                        instance.id.hashCode(),
                        pinnedShortcutCallbackIntent,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )

                    shortcutManager.requestPinShortcut(pinShortcutInfo, successCallback.intentSender)
                    return Result.success("已发送桌面快捷方式创建请求：[${instance.customLabel}]")
                }
            }
            Result.failure(IllegalStateException("当前系统桌面不支持动态固定快捷方式，请检查桌面权限"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 读取与保存全局防封安全配置
     */
    fun loadAntiBanConfig(): AntiBanConfig {
        val raw = prefs.getString(KEY_ANTIBAN_CONFIG, null) ?: return AntiBanConfig()
        return try {
            val obj = JSONObject(raw)
            AntiBanConfig(
                preferredEngine = EngineMode.valueOf(
                    obj.optString("preferredEngine", EngineMode.STEALTH_SANDBOX.name)
                ),
                enableSignatureSpoof = obj.optBoolean("enableSignatureSpoof", true),
                enableDeviceIdIsolation = obj.optBoolean("enableDeviceIdIsolation", true),
                enableMapsAndStackClean = obj.optBoolean("enableMapsAndStackClean", true),
                enableHideAdbAndRoot = obj.optBoolean("enableHideAdbAndRoot", true),
                enableWifiBssidPerturbation = obj.optBoolean("enableWifiBssidPerturbation", true),
                enablePhantomProcessGuard = obj.optBoolean("enablePhantomProcessGuard", true)
            )
        } catch (e: Exception) {
            AntiBanConfig()
        }
    }

    fun saveAntiBanConfig(config: AntiBanConfig) {
        val obj = JSONObject().apply {
            put("preferredEngine", config.preferredEngine.name)
            put("enableSignatureSpoof", config.enableSignatureSpoof)
            put("enableDeviceIdIsolation", config.enableDeviceIdIsolation)
            put("enableMapsAndStackClean", config.enableMapsAndStackClean)
            put("enableHideAdbAndRoot", config.enableHideAdbAndRoot)
            put("enableWifiBssidPerturbation", config.enableWifiBssidPerturbation)
            put("enablePhantomProcessGuard", config.enablePhantomProcessGuard)
        }
        prefs.edit().putString(KEY_ANTIBAN_CONFIG, obj.toString()).apply()
    }

    private fun saveCloneInstances(list: List<CloneInstance>) {
        val array = JSONArray()
        list.forEach { item ->
            array.put(serializeCloneToJson(item))
        }
        prefs.edit().putString(KEY_CLONES_JSON, array.toString()).apply()
    }

    private fun serializeCloneToJson(c: CloneInstance): JSONObject {
        val idObj = JSONObject().apply {
            put("androidId", c.deviceIdentity.androidId)
            put("serialNumber", c.deviceIdentity.serialNumber)
            put("wifiMacAddress", c.deviceIdentity.wifiMacAddress)
            put("wifiBssid", c.deviceIdentity.wifiBssid)
            put("wifiSsid", c.deviceIdentity.wifiSsid)
            put("mediaDrmId", c.deviceIdentity.mediaDrmId)
            put("oaid", c.deviceIdentity.oaid)
            put("imeiSimulator", c.deviceIdentity.imeiSimulator)
            put("brandModelTag", c.deviceIdentity.brandModelTag)
            put("buildIncremental", c.deviceIdentity.buildIncremental)
            put("createdAtTimestamp", c.deviceIdentity.createdAtTimestamp)
        }
        return JSONObject().apply {
            put("id", c.id)
            put("packageName", c.packageName)
            put("appName", c.appName)
            put("customLabel", c.customLabel)
            put("instanceIndex", c.instanceIndex)
            put("assignedProcessSlot", c.assignedProcessSlot)
            if (c.systemUserId != null) put("systemUserId", c.systemUserId)
            put("engineMode", c.engineMode.name)
            put("riskLevel", c.riskLevel.name)
            put("deviceIdentity", idObj)
            put("dataDirPath", c.dataDirPath)
            put("createdAt", c.createdAt)
            put("lastLaunchedAt", c.lastLaunchedAt)
            put("isRunning", c.isRunning)
        }
    }

    private fun parseCloneFromJson(obj: JSONObject): CloneInstance {
        val idObj = obj.getJSONObject("deviceIdentity")
        val identity = DeviceIdentityProfile(
            androidId = idObj.optString("androidId"),
            serialNumber = idObj.optString("serialNumber"),
            wifiMacAddress = idObj.optString("wifiMacAddress"),
            wifiBssid = idObj.optString("wifiBssid"),
            wifiSsid = idObj.optString("wifiSsid"),
            mediaDrmId = idObj.optString("mediaDrmId"),
            oaid = idObj.optString("oaid"),
            imeiSimulator = idObj.optString("imeiSimulator"),
            brandModelTag = idObj.optString("brandModelTag"),
            buildIncremental = idObj.optString("buildIncremental"),
            createdAtTimestamp = idObj.optLong("createdAtTimestamp")
        )
        return CloneInstance(
            id = obj.getString("id"),
            packageName = obj.getString("packageName"),
            appName = obj.getString("appName"),
            customLabel = obj.getString("customLabel"),
            instanceIndex = obj.getInt("instanceIndex"),
            assignedProcessSlot = obj.optInt("assignedProcessSlot", 0),
            systemUserId = if (obj.has("systemUserId")) obj.getInt("systemUserId") else null,
            engineMode = EngineMode.valueOf(obj.optString("engineMode", EngineMode.STEALTH_SANDBOX.name)),
            riskLevel = RiskLevel.valueOf(obj.optString("riskLevel", RiskLevel.NORMAL.name)),
            deviceIdentity = identity,
            dataDirPath = obj.getString("dataDirPath"),
            createdAt = obj.optLong("createdAt"),
            lastLaunchedAt = obj.optLong("lastLaunchedAt"),
            isRunning = obj.optBoolean("isRunning", false)
        )
    }

    private fun drawableToBitmap(drawable: Drawable?): Bitmap? {
        if (drawable == null) return null
        val width = drawable.intrinsicWidth.coerceAtLeast(96)
        val height = drawable.intrinsicHeight.coerceAtLeast(96)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        return bitmap
    }
}
