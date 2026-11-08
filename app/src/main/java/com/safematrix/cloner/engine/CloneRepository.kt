package com.safematrix.cloner.engine

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Process
import com.safematrix.cloner.engine.apkcloner.ApkCloneEngine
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
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

/**
 * 灵境矩阵 · 多开分身实例持久化仓库
 */
class CloneRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("safematrix_clones_store", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_CLONES_JSON = "key_clones_json_v1"
        private const val KEY_ANTIBAN_CONFIG = "key_antiban_config_v1"
        private const val MAX_PROCESS_SLOTS = 10

        // 国内高频应用包名直查表（即使在严格限制应用列表权限的国产 ROM 下也可直接精准穿透探测）
        private val POPULAR_TARGET_PACKAGES = listOf(
            "com.taobao.idlefish",          // 闲鱼
            "com.eg.android.AlipayGphone",  // 支付宝
            "com.tencent.mm",               // 微信
            "com.tencent.mobileqq",         // QQ
            "com.taobao.taobao",            // 淘宝
            "com.xingin.xhs",               // 小红书
            "com.ss.android.ugc.aweme",     // 抖音
            "com.xunmeng.pinduoduo",        // 拼多多
            "com.jingdong.app.mall",        // 京东
            "com.sankuai.meituan",          // 美团
            "com.smile.gifmaker",           // 快手
            "tv.danmaku.bili",              // 哔哩哔哩
            "com.sina.weibo",               // 微博
            "com.tencent.wework",           // 企业微信
            "com.alibaba.android.rimet",    // 钉钉
            "com.zhihu.android",            // 知乎
            "com.autonavi.minimap",         // 高德地图
            "com.baidu.netdisk",            // 百度网盘
            "com.netease.cloudmusic",       // 网易云音乐
            "com.tencent.qqmusic",          // QQ音乐
            "com.dragon.read",              // 番茄免费小说
            "com.ss.android.article.news",  // 今日头条
            "com.wuba",                     // 58同城
            "com.shizhuang.duapp",          // 得物
            "me.ele"                        // 饿了么
        )
    }

    /**
     * 四通道全兼容扫描当前设备上所有已安装应用
     * 彻底解决国产 ROM (MIUI/HyperOS/ColorOS/OriginOS/HarmonyOS) 及 Android 11~15 下应用列表返回 0 的问题
     */
    fun scanInstalledApps(currentClones: List<CloneInstance>): List<InstalledAppInfo> {
        val pm = context.packageManager
        val cloneCountMap = currentClones.groupingBy { it.packageName }.eachCount()

        val discoveredApps = LinkedHashMap<String, ApplicationInfo>()
        val launcherPackages = HashSet<String>()

        // 通道 1：使用官方 LauncherApps 服务扫描所有桌面可启动应用（Android 11+ 最稳通道）
        try {
            val launcherApps = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            val profiles = launcherApps?.profiles ?: listOf(Process.myUserHandle())
            for (profile in profiles) {
                val activities = launcherApps?.getActivityList(null, profile).orEmpty()
                for (act in activities) {
                    val appInfo = act.applicationInfo
                    if (appInfo != null && appInfo.packageName != context.packageName) {
                        discoveredApps[appInfo.packageName] = appInfo
                        launcherPackages.add(appInfo.packageName)
                    }
                }
            }
        } catch (_: Throwable) {
        }

        // 通道 2：通过 Intent.ACTION_MAIN + CATEGORY_LAUNCHER 查询所有带桌面入口的 Activity
        try {
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val listDefault = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(mainIntent, 0)
            }
            val listAll = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    mainIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
            }
            for (resolveInfo in (listDefault + listAll)) {
                val appInfo = resolveInfo.activityInfo?.applicationInfo ?: continue
                if (appInfo.packageName != context.packageName) {
                    discoveredApps[appInfo.packageName] = appInfo
                    launcherPackages.add(appInfo.packageName)
                }
            }
        } catch (_: Throwable) {
        }

        // 通道 3：通过 getInstalledApplications / getInstalledPackages 补充扫描
        try {
            val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
            for (appInfo in apps) {
                if (appInfo.packageName != context.packageName) {
                    discoveredApps.putIfAbsent(appInfo.packageName, appInfo)
                }
            }
        } catch (_: Throwable) {
        }

        // 通道 4：通过 pm list packages -3 与重点国民应用包名精准直查兜底
        try {
            val candidateNames = HashSet<String>(POPULAR_TARGET_PACKAGES)
            try {
                val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", "pm list packages -3 2>/dev/null"))
                BufferedReader(InputStreamReader(proc.inputStream)).useLines { lines ->
                    lines.forEach { line ->
                        val pkg = line.removePrefix("package:").trim()
                        if (pkg.isNotEmpty()) candidateNames.add(pkg)
                    }
                }
            } catch (_: Throwable) {
            }

            for (pkgName in candidateNames) {
                if (pkgName == context.packageName || discoveredApps.containsKey(pkgName)) continue
                try {
                    val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getApplicationInfo(pkgName, PackageManager.ApplicationInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getApplicationInfo(pkgName, 0)
                    }
                    discoveredApps[pkgName] = appInfo
                    launcherPackages.add(pkgName)
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }

        val result = mutableListOf<InstalledAppInfo>()

        for ((pkgName, appInfo) in discoveredApps) {
            if (pkgName == context.packageName) continue
            // 排除由灵境矩阵生成的独立分身包（*.ljm1, *.ljm2 等），避免分身包重复出现在源应用列表中
            if (ApkCloneEngine.isLingJingClonePackage(pkgName)) continue
            // 排除纯无界面的系统底层覆盖层组件
            if (pkgName.startsWith("com.android.internal.") ||
                pkgName.startsWith("android.auto_generated_")
            ) {
                continue
            }

            val isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSystemApp = (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val isHighFreq = RiskScanner.isHighFrequencyApp(pkgName) || POPULAR_TARGET_PACKAGES.contains(pkgName)
            val isLauncherVisible = launcherPackages.contains(pkgName) || pm.getLaunchIntentForPackage(pkgName) != null

            // 保留所有第三方应用、所有带桌面图标的应用、更新过的系统应用及重点应用
            if (isSystemApp && !isUpdatedSystemApp && !isHighFreq && !isLauncherVisible) {
                continue
            }

            val appName = try {
                pm.getApplicationLabel(appInfo).toString()
            } catch (_: Exception) {
                pkgName
            }

            // 如果应用名与包名完全一样且属于纯系统底层无图标组件，跳过
            if (isSystemApp && !isUpdatedSystemApp && !isHighFreq && appName == pkgName) {
                continue
            }

            val icon: Drawable? = try {
                pm.getApplicationIcon(appInfo)
            } catch (_: Exception) {
                null
            }

            var versionName = "1.0"
            var versionCode = 1L
            try {
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkgName, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkgName, 0)
                }
                versionName = pkgInfo.versionName ?: "1.0"
                versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgInfo.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode.toLong()
                }
            } catch (_: Throwable) {
            }

            val (riskLevel, detectedSdks) = RiskScanner.analyzePackageRisk(
                packageName = pkgName,
                nativeLibDir = appInfo.nativeLibraryDir
            )

            result.add(
                InstalledAppInfo(
                    packageName = pkgName,
                    appName = appName,
                    versionName = versionName,
                    versionCode = versionCode,
                    sourceApkPath = appInfo.sourceDir ?: "",
                    nativeLibDir = appInfo.nativeLibraryDir ?: "",
                    icon = icon,
                    isHighFrequencyTarget = isHighFreq || !isSystemApp,
                    riskLevel = riskLevel,
                    detectedSecuritySdks = detectedSdks,
                    cloneCount = cloneCountMap[pkgName] ?: 0
                )
            )
        }

        // 排序规则：重点高频应用（闲鱼/支付宝/微信/QQ等）置顶 -> 用户安装的第三方应用优先 -> 已创建分身多的优先 -> 按名称排序
        return result.sortedWith(
            compareByDescending<InstalledAppInfo> { RiskScanner.isHighFrequencyApp(it.packageName) }
                .thenByDescending { POPULAR_TARGET_PACKAGES.contains(it.packageName) }
                .thenByDescending { it.cloneCount }
                .thenByDescending { it.isHighFrequencyTarget }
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
     * 为指定应用创建 1 个或批量创建 N 个多开分身实例（不限个数）
     */
    fun createCloneInstances(
        app: InstalledAppInfo,
        count: Int = 1,
        customTagPrefix: String = "",
        engineMode: EngineMode = EngineMode.STEALTH_SANDBOX
    ): List<CloneInstance> {
        val existing = loadCloneInstances().toMutableList()
        val samePkgClones = existing.filter { it.packageName == app.packageName }
        var nextIndex = (samePkgClones.maxOfOrNull { it.instanceIndex } ?: 0) + 1

        val newlyCreated = mutableListOf<CloneInstance>()
        val safeCount = count.coerceIn(1, 50)

        for (n in 0 until safeCount) {
            val index = nextIndex++
            val cloneId = "${app.packageName}#$index"

            val processSlot = (existing.size + n) % MAX_PROCESS_SLOTS

            val isolatedDir = File(
                context.filesDir,
                ".sys_rt_env/u_$index/${app.packageName}"
            )
            StealthSandboxEngine.ensureIsolatedDirectories(isolatedDir.absolutePath)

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
     * 若该分身对应的独立隔离包 (<origPkg>.ljm<index>) 已安装，直接唤醒该独立包；
     * 否则进入独立分身容器进行一键激活或隔离运行，绝不直接调用未隔离的原宿主应用。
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

        if (ApkCloneEngine.isCloneInstalled(context, instance)) {
            return ApkCloneEngine.launchInstalledClone(context, instance)
        }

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
     * 重置指定分身的独立环境与缓存数据
     */
    fun resetDeviceIdentityAndClearData(cloneId: String): CloneInstance? {
        val list = loadCloneInstances().toMutableList()
        val idx = list.indexOfFirst { it.id == cloneId }
        if (idx == -1) return null

        val old = list[idx]
        val dataDir = File(old.dataDirPath)
        if (dataDir.exists()) {
            dataDir.deleteRecursively()
        }
        StealthSandboxEngine.ensureIsolatedDirectories(old.dataDirPath)

        // 同步清理已缓存的分身安装包以便重新生成全新证书与身份
        val clonePkg = ApkCloneEngine.getClonePackageName(old.packageName, old.instanceIndex)
        File(context.cacheDir, "clones_apk/${clonePkg}.apk").delete()
        File(context.cacheDir, "clones_apk/${clonePkg}_unsigned.apk").delete()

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
     * 修改分身自定义名称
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
     * 强行停止指定分身的进程
     */
    fun forceStopClone(instance: CloneInstance) {
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val targetProcName = "${context.packageName}:p${instance.assignedProcessSlot}"
            am?.runningAppProcesses?.forEach { proc ->
                if (proc.processName == targetProcName) {
                    Process.killProcess(proc.pid)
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
     * 删除指定分身并清理数据目录（如已安装独立分身包则同步唤起卸载）
     */
    fun deleteCloneInstance(cloneId: String) {
        val list = loadCloneInstances().toMutableList()
        val target = list.find { it.id == cloneId }
        if (target != null) {
            forceStopClone(target)
            File(target.dataDirPath).deleteRecursively()
            val clonePkg = ApkCloneEngine.getClonePackageName(target.packageName, target.instanceIndex)
            File(context.cacheDir, "clones_apk/${clonePkg}.apk").delete()
            File(context.cacheDir, "clones_apk/${clonePkg}_unsigned.apk").delete()
            if (ApkCloneEngine.isCloneInstalled(context, target)) {
                ApkCloneEngine.requestUninstallClonePackage(context, target)
            }
            list.removeAll { it.id == cloneId }
            saveCloneInstances(list)
        }
    }

    /**
     * 为指定分身在手机系统桌面创建独立快捷方式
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
                        .setLongLabel(instance.customLabel)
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
                    return Result.success("已发送桌面快捷方式：[${instance.customLabel}]")
                }
            }
            Result.failure(IllegalStateException("请检查系统桌面快捷方式权限"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * 读取默认配置（防封策略在底层静默全开，无需暴露到 UI）
     */
    fun loadAntiBanConfig(): AntiBanConfig {
        val raw = prefs.getString(KEY_ANTIBAN_CONFIG, null) ?: return AntiBanConfig()
        return try {
            val obj = JSONObject(raw)
            AntiBanConfig(
                preferredEngine = EngineMode.valueOf(
                    obj.optString("preferredEngine", EngineMode.STEALTH_SANDBOX.name)
                ),
                enableSignatureSpoof = true,
                enableDeviceIdIsolation = true,
                enableMapsAndStackClean = true,
                enableHideAdbAndRoot = true,
                enableWifiBssidPerturbation = true,
                enablePhantomProcessGuard = true
            )
        } catch (e: Exception) {
            AntiBanConfig()
        }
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
