package com.safematrix.cloner.engine.apkcloner

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import com.safematrix.cloner.model.CloneInstance
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 灵境矩阵 · 独立包名分身编译与安装引擎 (ApkCloneEngine v1.5.0)
 *
 * 核心原理（彻底解决多开分身共用同一账号/互相顶号、「手机网络不太顺畅」及「提示需要清除缓存/闪退」问题）：
 * 1. 每个分身实例 (#1, #2, #3...) 拥有全系统唯一的独立包名 `<origPkg>.ljm<index>`。
 * 2. 安装后由 Android Linux 内核分配完全独立的 UID (`u0_aXXX`) 与物理隔离数据目录 `/data/user/0/<origPkg>.ljm<index>`，
 *    使每个分身的 SQLite 数据库、SharedPreferences、MMKV、WebView Cookie 与登录 Token 100% 物理隔离。
 * 3. 自动注入 `ljm_runtime_hook.dex` 无感签名与目录自愈模块，并同步对齐 `resources.arsc` 包名与原版官方签名证书 (`origSigHex`)，
 *    保持分身 `sourceDir` 与 `Context.getPackageName()` 100% 内部自洽，彻底消除 SafeMode「需要清除缓存」弹窗与「手机网络不太顺畅」报错。
 */
object ApkCloneEngine {

    private const val ENGINE_PATCH_VERSION = 112
    private const val RUNTIME_HOOK_ASSET_NAME = "ljm_runtime_hook.dex"
    private const val CLONE_CONFIG_ENTRY_NAME = "assets/ljm_clone_config.properties"

    private val CLONE_PKG_REGEX = Regex(".*\\.ljm\\d+$")
    private val DEX_NAME_REGEX = Regex("^classes(\\d*)\\.dex$")

    /**
     * 根据原始包名与分身序号计算该分身的独立包名
     */
    fun getClonePackageName(origPackageName: String, instanceIndex: Int): String {
        return "${origPackageName}.ljm${instanceIndex}"
    }

    /**
     * 判断某个包名是否为灵境矩阵生成的独立分身包
     */
    fun isLingJingClonePackage(packageName: String): Boolean {
        return CLONE_PKG_REGEX.matches(packageName)
    }

    /**
     * 检查指定分身的独立隔离包是否已安装到手机系统，且已包含最新 v1.4.0 网络与登录修复补丁
     */
    fun isCloneInstalled(context: Context, instance: CloneInstance): Boolean {
        val clonePkg = getClonePackageName(instance.packageName, instance.instanceIndex)
        return isPackageInstalledAndUpToDate(context, clonePkg)
    }

    fun isPackageInstalled(context: Context, pkgName: String): Boolean {
        val pm = context.packageManager
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkgName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkgName, 0)
            }
            true
        } catch (_: Throwable) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(pkgName, PackageManager.ApplicationInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(pkgName, 0)
                }
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    /**
     * 检查已安装的分身包是否已包含最新的运行时签名自愈引擎（若为旧版分身则自动触发无缝覆盖升级）
     */
    private fun isPackageInstalledAndUpToDate(context: Context, clonePkg: String): Boolean {
        val pm = context.packageManager
        return try {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(clonePkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(clonePkg, 0)
            }
            // 优先通过 PackageManager.getResourcesForApplication 读取 assets 配置，兼容 Android 14/15 APK 路径访问限制
            try {
                val res = pm.getResourcesForApplication(appInfo)
                res.assets.open("ljm_clone_config.properties").use { stream ->
                    val props = Properties()
                    props.load(stream)
                    val ver = props.getProperty("engineVersion", "0").toIntOrNull() ?: 0
                    return ver >= ENGINE_PATCH_VERSION
                }
            } catch (_: Throwable) {
            }

            val apkPath = appInfo.sourceDir ?: return false
            val apkFile = File(apkPath)
            if (!apkFile.exists()) return false
            ZipFile(apkFile).use { zip ->
                val configEntry = zip.getEntry(CLONE_CONFIG_ENTRY_NAME) ?: return false
                val props = Properties()
                zip.getInputStream(configEntry).use { props.load(it) }
                val ver = props.getProperty("engineVersion", "0").toIntOrNull() ?: 0
                ver >= ENGINE_PATCH_VERSION
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 直接启动已安装的独立分身包（绝不启动原版宿主应用，彻底保证账号隔离）
     */
    @Suppress("DEPRECATION")
    fun launchInstalledClone(context: Context, instance: CloneInstance): Result<String> {
        val clonePkg = getClonePackageName(instance.packageName, instance.instanceIndex)
        val pm = context.packageManager

        return try {
            val launchIntent = pm.getLaunchIntentForPackage(clonePkg) ?: run {
                val queryLauncher = Intent(Intent.ACTION_MAIN, null).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    setPackage(clonePkg)
                }
                val resolve = pm.queryIntentActivities(queryLauncher, 0).firstOrNull()
                    ?: pm.queryIntentActivities(queryLauncher, PackageManager.MATCH_ALL).firstOrNull()
                resolve?.let {
                    Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_LAUNCHER)
                        setClassName(clonePkg, it.activityInfo.name)
                    }
                }
            } ?: run {
                val queryInfo = Intent(Intent.ACTION_MAIN, null).apply {
                    addCategory(Intent.CATEGORY_INFO)
                    setPackage(clonePkg)
                }
                val resolve = pm.queryIntentActivities(queryInfo, 0).firstOrNull()
                resolve?.let {
                    Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_INFO)
                        setClassName(clonePkg, it.activityInfo.name)
                    }
                }
            } ?: run {
                // 从已安装分身包的 assets/ljm_clone_config.properties 读取编译期记录的真实 Launcher Activity 类名
                val configuredLauncher = readConfiguredLauncherActivity(pm, clonePkg)
                if (configuredLauncher.isNotEmpty()) {
                    Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_LAUNCHER)
                        setClassName(clonePkg, configuredLauncher)
                    }
                } else {
                    null
                }
            } ?: run {
                // 从原版宿主包查询真正的 Launcher Activity 类名，并映射到分身包名（避免误取第一个内部 SDK Activity 导致黑屏）
                val origLaunch = pm.getLaunchIntentForPackage(instance.packageName)
                val origComp = origLaunch?.component
                if (origComp != null && origComp.className.isNotEmpty()) {
                    Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_LAUNCHER)
                        setClassName(clonePkg, origComp.className)
                    }
                } else {
                    null
                }
            } ?: run {
                // 使用系统 cmd package resolve-activity 兜底解析（规避部分 ROM 对宿主查询分身包的过滤）
                val resolvedComp = resolveLauncherViaShell(clonePkg)
                if (resolvedComp != null) {
                    Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_LAUNCHER)
                        component = resolvedComp
                    }
                } else {
                    null
                }
            }

            if (launchIntent != null) {
                launchIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                )
                context.startActivity(launchIntent)
                Result.success("已启动独立分身：${instance.customLabel}")
            } else {
                Result.failure(IllegalStateException("未找到分身启动入口：$clonePkg"))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun readConfiguredLauncherActivity(pm: PackageManager, clonePkg: String): String {
        try {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(clonePkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(clonePkg, 0)
            }
            try {
                val res = pm.getResourcesForApplication(appInfo)
                res.assets.open("ljm_clone_config.properties").use { stream ->
                    val props = Properties()
                    props.load(stream)
                    val act = props.getProperty("launcherActivity", "").trim()
                    if (act.isNotEmpty()) return act
                }
            } catch (_: Throwable) {
            }
            val apkPath = appInfo.sourceDir ?: return ""
            val apkFile = File(apkPath)
            if (apkFile.exists()) {
                ZipFile(apkFile).use { zip ->
                    val entry = zip.getEntry(CLONE_CONFIG_ENTRY_NAME) ?: return ""
                    val props = Properties()
                    zip.getInputStream(entry).use { props.load(it) }
                    return props.getProperty("launcherActivity", "").trim()
                }
            }
        } catch (_: Throwable) {
        }
        return ""
    }

    private fun resolveLauncherViaShell(clonePkg: String): android.content.ComponentName? {
        return try {
            val proc = Runtime.getRuntime().exec(
                arrayOf(
                    "sh",
                    "-c",
                    "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER $clonePkg"
                )
            )
            val lines = proc.inputStream.bufferedReader().readLines()
            proc.waitFor()
            val compLine = lines.lastOrNull { it.contains("/") && !it.startsWith("priority=") }?.trim()
            if (!compLine.isNullOrEmpty()) {
                android.content.ComponentName.unflattenFromString(compLine)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 为指定分身实例构建并签名独立 APK 安装包
     */
    fun buildSignedCloneApk(
        context: Context,
        instance: CloneInstance,
        onProgress: ((String) -> Unit)? = null
    ): Result<File> {
        return try {
            val pm = context.packageManager
            val origPkg = instance.packageName
            val clonePkg = getClonePackageName(origPkg, instance.instanceIndex)
            val cloneSuffix = "ljm${instance.instanceIndex}"

            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(origPkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(origPkg, 0)
            }

            val baseApkFile = File(appInfo.sourceDir)
            if (!baseApkFile.exists()) {
                return Result.failure(IllegalStateException("无法读取源应用安装包：${appInfo.sourceDir}"))
            }

            val outDir = File(context.cacheDir, "clones_apk").apply { mkdirs() }
            // 清理旧版本引擎生成的缓存 APK
            File(outDir, "${clonePkg}.apk").delete()
            for (oldVer in 104..108) {
                File(outDir, "${clonePkg}_v${oldVer}.apk").delete()
                File(outDir, "${clonePkg}_v${oldVer}_unsigned.apk").delete()
            }
            val unsignedApkFile = File(outDir, "${clonePkg}_v${ENGINE_PATCH_VERSION}_unsigned.apk")
            val signedApkFile = File(outDir, "${clonePkg}_v${ENGINE_PATCH_VERSION}.apk")

            // 如果当前引擎版本已生成过且非空，直接复用以加快速度
            if (signedApkFile.exists() && signedApkFile.length() > 1024 * 100) {
                return Result.success(signedApkFile)
            }

            onProgress?.invoke("正在解析「${instance.appName}」组件结构与官方签名特征...")

            val origResources = try {
                pm.getResourcesForApplication(appInfo)
            } catch (_: Throwable) {
                null
            }

            val knownProviderAuthorities = extractKnownProviderAuthorities(pm, origPkg)
            val origSigHex = extractOriginalSignaturesHex(pm, origPkg, baseApkFile)

            // 收集 base.apk 以及所有 split APKs（如 split_config.arm64_v8a.apk）
            val sourceApks = mutableListOf(baseApkFile)
            appInfo.splitSourceDirs?.forEach { splitPath ->
                val f = File(splitPath)
                if (f.exists() && f.name.endsWith(".apk")) {
                    sourceApks.add(f)
                }
            }

            if (unsignedApkFile.exists()) unsignedApkFile.delete()
            if (signedApkFile.exists()) signedApkFile.delete()

            // 1. 生成重写包名、组件、权限并注入运行时登录修复引擎的未签名 APK
            buildPatchedUnsignedApk(
                context = context,
                sourceApks = sourceApks,
                baseApkPath = baseApkFile.absolutePath,
                origNativeLibDir = appInfo.nativeLibraryDir.orEmpty(),
                unsignedOutFile = unsignedApkFile,
                origPkg = origPkg,
                newPkg = clonePkg,
                cloneLabel = instance.customLabel,
                cloneSuffix = cloneSuffix,
                instanceIndex = instance.instanceIndex,
                origSigHex = origSigHex,
                origResources = origResources,
                knownProviderAuthorities = knownProviderAuthorities,
                onProgress = onProgress
            )

            // 2. 获取该分身专属的持久化 RSA-2048 密钥与证书
            onProgress?.invoke("正在为「${instance.customLabel}」注入专属独立设备证书与 V2/V3 签名...")
            val creds = CloneKeyManager.getOrCreateCredentials(
                context = context,
                cloneId = instance.id,
                clonePackageName = clonePkg,
                instanceIndex = instance.instanceIndex
            )

            val signerConfig = ApkSigner.SignerConfig.Builder(
                "CERT",
                creds.privateKey,
                listOf(creds.certificate)
            ).build()

            // 统一启用 V1 + V2 + V3 完整重签名，确保 JarFile / JarVerifier 校验 META-INF/MANIFEST.MF 摘要 100% 合法，
            // 杜绝因残留旧 MANIFEST.MF 触发 SecurityException: SHA-256 digest error for AndroidManifest.xml 导致卡在启动页。
            ApkSigner.Builder(listOf(signerConfig))
                .setInputApk(unsignedApkFile)
                .setOutputApk(signedApkFile)
                .setMinSdkVersion(26)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .build()
                .sign()

            unsignedApkFile.delete()
            Result.success(signedApkFile)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * 提取宿主原版 APK 的真实官方签名证书（Hex 编码），供分身运行时安全网关校验使用
     */
    @Suppress("DEPRECATION")
    private fun extractOriginalSignaturesHex(
        pm: PackageManager,
        origPkg: String,
        baseApkFile: File
    ): String {
        val hexSet = LinkedHashSet<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val flags = PackageManager.GET_SIGNING_CERTIFICATES
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(origPkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
                } else {
                    pm.getPackageInfo(origPkg, flags)
                }
                pkgInfo.signingInfo?.let { si ->
                    si.apkContentsSigners?.forEach { sig ->
                        val hex = sig.toCharsString()
                        if (!hex.isNullOrBlank()) hexSet.add(hex)
                    }
                    si.signingCertificateHistory?.forEach { sig ->
                        val hex = sig.toCharsString()
                        if (!hex.isNullOrBlank()) hexSet.add(hex)
                    }
                }
            } catch (_: Throwable) {
            }
        }
        try {
            val flags = PackageManager.GET_SIGNATURES
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(origPkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageInfo(origPkg, flags)
            }
            pkgInfo.signatures?.forEach { sig ->
                val hex = sig.toCharsString()
                if (!hex.isNullOrBlank()) hexSet.add(hex)
            }
        } catch (_: Throwable) {
        }
        if (hexSet.isEmpty() && baseApkFile.exists()) {
            try {
                val verifyResult = ApkVerifier.Builder(baseApkFile).build().verify()
                verifyResult.signerCertificates?.forEach { cert ->
                    val encoded = cert.encoded
                    if (encoded != null && encoded.isNotEmpty()) {
                        val sb = StringBuilder(encoded.size * 2)
                        for (b in encoded) {
                            sb.append("%02x".format(b))
                        }
                        hexSet.add(sb.toString())
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return hexSet.joinToString(",")
    }

    private fun generateVirtualAndroidId(origPkg: String, instanceIndex: Int): String {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val digest = md.digest("LJM_ANDROID_ID_${origPkg}_#${instanceIndex}".toByteArray(Charsets.UTF_8))
            digest.take(8).joinToString("") { "%02x".format(it) }
        } catch (_: Throwable) {
            "8a9b0c1d2e3f40%02d".format(instanceIndex % 100)
        }
    }

    /**
     * 检查当前是否已获得「安装未知应用」权限
     */
    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    /**
     * 跳转到系统的「允许安装未知应用」授权页面
     */
    fun openManageUnknownAppSourcesIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * 调起系统安装器安装独立分身 APK
     */
    fun requestInstallCloneApk(context: Context, apkFile: File): Result<Unit> {
        return try {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * 调起系统卸载器卸载指定分身的独立 APK
     */
    fun requestUninstallClonePackage(context: Context, instance: CloneInstance) {
        val clonePkg = getClonePackageName(instance.packageName, instance.instanceIndex)
        if (!isPackageInstalled(context, clonePkg)) return
        try {
            val intent = Intent(Intent.ACTION_DELETE).apply {
                data = Uri.parse("package:$clonePkg")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    @Suppress("DEPRECATION")
    private fun extractKnownProviderAuthorities(pm: PackageManager, origPkg: String): Map<String, String> {
        val result = HashMap<String, String>()
        try {
            val flags = PackageManager.GET_PROVIDERS or PackageManager.MATCH_DISABLED_COMPONENTS
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(origPkg, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                pm.getPackageInfo(origPkg, flags)
            }
            pkgInfo?.providers?.forEach { pi ->
                val clsName = pi?.name?.trim().orEmpty()
                val auth = pi?.authority?.trim().orEmpty()
                if (clsName.isNotEmpty() && auth.isNotEmpty()) {
                    result[clsName] = auth
                }
            }
        } catch (_: Throwable) {
        }
        return result
    }

    private fun buildPatchedUnsignedApk(
        context: Context,
        sourceApks: List<File>,
        baseApkPath: String,
        origNativeLibDir: String,
        unsignedOutFile: File,
        origPkg: String,
        newPkg: String,
        cloneLabel: String,
        cloneSuffix: String,
        instanceIndex: Int,
        origSigHex: String,
        origResources: android.content.res.Resources?,
        knownProviderAuthorities: Map<String, String>,
        onProgress: ((String) -> Unit)?
    ) {
        val writtenEntries = HashSet<String>()
        val buffer = ByteArray(64 * 1024)
        var maxDexIndex = 0
        var manifestPatchResult: AxmlManifestPatcher.ManifestPatchResult? = null

        FileOutputStream(unsignedOutFile).use { fos ->
            val countingOut = CountingOutputStream(BufferedOutputStream(fos, 128 * 1024))
            ZipOutputStream(countingOut).use { zos ->
                // 使用最快压缩级别以极大提升大体积 APK 打包速度
                zos.setLevel(Deflater.BEST_SPEED)

                sourceApks.forEachIndexed { apkIdx, apkFile ->
                    val isBaseApk = (apkIdx == 0)
                    ZipFile(apkFile).use { zip ->
                        val entries = zip.entries()
                        while (entries.hasMoreElements()) {
                            val entry = entries.nextElement()
                            var name = entry.name

                            // 跳过旧配置文件与所有源 APK 的旧 META-INF 签名块（由 ApkSigner 重新生成完整合法的 V1/V2/V3 签名）
                            if (name == CLONE_CONFIG_ENTRY_NAME || isSignatureMetadataEntry(name)) {
                                continue
                            }

                            // Split APK 中的 AndroidManifest.xml 和 resources.arsc 不覆盖 base.apk
                            if (!isBaseApk && (name == "AndroidManifest.xml" || name == "resources.arsc")) {
                                continue
                            }

                            // 处理主包与 Split APK 中的 classes*.dex 连续编号
                            val dexMatch = DEX_NAME_REGEX.matchEntire(name)
                            if (dexMatch != null) {
                                if (isBaseApk) {
                                    val idxStr = dexMatch.groupValues[1]
                                    val idx = if (idxStr.isEmpty()) 1 else (idxStr.toIntOrNull() ?: 1)
                                    if (idx > maxDexIndex) maxDexIndex = idx
                                } else {
                                    maxDexIndex += 1
                                    name = if (maxDexIndex == 1) "classes.dex" else "classes${maxDexIndex}.dex"
                                }
                            }

                            if (!writtenEntries.add(name)) {
                                continue
                            }

                            when (name) {
                                "AndroidManifest.xml" -> {
                                    onProgress?.invoke("正在重写独立包名清单与启动桥接 ($newPkg)...")
                                    val rawManifest = zip.getInputStream(entry).use { it.readBytes() }
                                    val patchRes = AxmlManifestPatcher.patchManifest(
                                        rawAxml = rawManifest,
                                        expectedOrigPkg = origPkg,
                                        newPkg = newPkg,
                                        cloneLabel = cloneLabel,
                                        cloneSuffix = cloneSuffix,
                                        origResources = origResources,
                                        knownProviderAuthorities = knownProviderAuthorities
                                    )
                                    manifestPatchResult = patchRes
                                    val newEntry = ZipEntry(name).apply {
                                        method = ZipEntry.DEFLATED
                                    }
                                    zos.putNextEntry(newEntry)
                                    zos.write(patchRes.manifestBytes)
                                    zos.closeEntry()
                                }

                                "resources.arsc" -> {
                                    // 保持 resources.arsc 的原版包名 origPkg 不变，与运行时还原后的 Context.getPackageName() == origPkg 100% 匹配，
                                    // 确保 getResources().getIdentifier("yw_1222", "drawable", pkg) 100% 精准命中！
                                    onProgress?.invoke("正在写入原生资源表并执行 4 字节对齐...")
                                    val rawArsc = zip.getInputStream(entry).use { it.readBytes() }
                                    writeAlignedStoredEntry(
                                        zos = zos,
                                        countingOut = countingOut,
                                        entryName = name,
                                        data = rawArsc,
                                        alignment = 4
                                    )
                                }

                                else -> {
                                    // 对源 APK 中原本以 ZipEntry.STORED（未压缩）存储的 assets/** 与 res/** 文件（如 yw_1222、启动页音视频、Flutter/Web 资源），
                                    // 严格保持 STORED + 4 字节对齐，确保 AssetManager.openFd() / Resources.openRawResourceFd() 100% 可用！
                                    val keepStored = !entry.isDirectory &&
                                        entry.method == ZipEntry.STORED &&
                                        !name.startsWith("lib/") &&
                                        dexMatch == null &&
                                        entry.size in 0..(64L * 1024 * 1024)

                                    if (keepStored) {
                                        val rawData = zip.getInputStream(entry).use { it.readBytes() }
                                        writeAlignedStoredEntry(
                                            zos = zos,
                                            countingOut = countingOut,
                                            entryName = name,
                                            data = rawData,
                                            alignment = 4
                                        )
                                    } else {
                                        val newEntry = ZipEntry(name).apply {
                                            method = ZipEntry.DEFLATED
                                        }
                                        zos.putNextEntry(newEntry)
                                        BufferedInputStream(zip.getInputStream(entry)).use { input ->
                                            var read: Int
                                            while (input.read(buffer).also { read = it } != -1) {
                                                zos.write(buffer, 0, read)
                                            }
                                        }
                                        zos.closeEntry()
                                    }
                                }
                            }
                        }
                    }
                }

                // 补齐源应用独立 nativeLibraryDir 下可能未包含在 APK 内的 .so 动态库
                if (origNativeLibDir.isNotBlank()) {
                    try {
                        val libDir = File(origNativeLibDir)
                        if (libDir.exists() && libDir.isDirectory) {
                            val abiFolder = when {
                                origNativeLibDir.contains("arm64") || origNativeLibDir.endsWith("/arm64") -> "arm64-v8a"
                                origNativeLibDir.contains("x86_64") -> "x86_64"
                                origNativeLibDir.contains("x86") -> "x86"
                                else -> "armeabi-v7a"
                            }
                            val alreadyHasSoByName = HashSet<String>()
                            for (w in writtenEntries) {
                                if (w.startsWith("lib/") && w.endsWith(".so")) {
                                    alreadyHasSoByName.add(w.substringAfterLast('/'))
                                }
                            }
                            libDir.listFiles()?.forEach { soFile ->
                                if (soFile.isFile && soFile.name.endsWith(".so") && !alreadyHasSoByName.contains(soFile.name)) {
                                    val entryName = "lib/$abiFolder/${soFile.name}"
                                    if (writtenEntries.add(entryName)) {
                                        val soEntry = ZipEntry(entryName).apply {
                                            method = ZipEntry.DEFLATED
                                        }
                                        zos.putNextEntry(soEntry)
                                        soFile.inputStream().buffered().use { input ->
                                            var read: Int
                                            while (input.read(buffer).also { read = it } != -1) {
                                                zos.write(buffer, 0, read)
                                            }
                                        }
                                        zos.closeEntry()
                                    }
                                }
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }

                // 注入运行时签名与缓存自愈引擎 DEX（置于首个连续未占用的 classes<N>.dex 槽位，确保 ART 100% 加载）
                onProgress?.invoke("正在注入登录签名与缓存自愈引擎...")
                val hookDexBytes = context.assets.open(RUNTIME_HOOK_ASSET_NAME).use { it.readBytes() }
                var hookDexIndex = 1
                while (writtenEntries.contains(if (hookDexIndex == 1) "classes.dex" else "classes${hookDexIndex}.dex")) {
                    hookDexIndex += 1
                }
                val hookDexEntryName = if (hookDexIndex == 1) "classes.dex" else "classes${hookDexIndex}.dex"
                if (writtenEntries.add(hookDexEntryName)) {
                    val dexEntry = ZipEntry(hookDexEntryName).apply {
                        method = ZipEntry.DEFLATED
                    }
                    zos.putNextEntry(dexEntry)
                    zos.write(hookDexBytes)
                    zos.closeEntry()
                }

                // 写入当前分身运行时配置文件 assets/ljm_clone_config.properties
                val detectedOrigPkg = manifestPatchResult?.detectedOrigPkg?.ifBlank { origPkg } ?: origPkg
                val origFactory = manifestPatchResult?.origAppComponentFactory.orEmpty()
                val launcherAct = manifestPatchResult?.launcherActivityName.orEmpty()
                val authMapStr = manifestPatchResult?.authorityMap
                    ?.entries
                    ?.joinToString("||") { "${it.key}=${it.value}" }
                    .orEmpty()
                val permMapStr = manifestPatchResult?.permissionMap
                    ?.entries
                    ?.joinToString("||") { "${it.key}=${it.value}" }
                    .orEmpty()

                val configProps = Properties().apply {
                    setProperty("engineVersion", ENGINE_PATCH_VERSION.toString())
                    setProperty("origPkg", detectedOrigPkg)
                    setProperty("clonePkg", newPkg)
                    setProperty("cloneSuffix", cloneSuffix)
                    setProperty("cloneIndex", instanceIndex.toString())
                    setProperty("origSigHex", origSigHex)
                    setProperty("origSourceDir", baseApkPath)
                    setProperty("origNativeLibDir", origNativeLibDir)
                    setProperty("origAppComponentFactory", origFactory)
                    setProperty("launcherActivity", launcherAct)
                    setProperty("virtualAndroidId", generateVirtualAndroidId(detectedOrigPkg, instanceIndex))
                    setProperty("authorityMap", authMapStr)
                    setProperty("permissionMap", permMapStr)
                }

                val configBytes = ByteArrayOutputStream().use { bos ->
                    configProps.store(bos, "LingJingMatrix Runtime Config")
                    bos.toByteArray()
                }

                if (writtenEntries.add(CLONE_CONFIG_ENTRY_NAME)) {
                    val cfgEntry = ZipEntry(CLONE_CONFIG_ENTRY_NAME).apply {
                        method = ZipEntry.DEFLATED
                    }
                    zos.putNextEntry(cfgEntry)
                    zos.write(configBytes)
                    zos.closeEntry()
                }
            }
        }
    }

    /**
     * 以 ZipEntry.STORED（未压缩）方式写入并严格按指定字节数（如 4 字节）对齐数据区起始偏移量，
     * 满足 Android 11+ (targetSdk >= 30) 对 resources.arsc 的强制校验要求。
     */
    private fun writeAlignedStoredEntry(
        zos: ZipOutputStream,
        countingOut: CountingOutputStream,
        entryName: String,
        data: ByteArray,
        alignment: Int
    ) {
        zos.flush()
        val headerStartOffset = countingOut.bytesWritten
        val nameBytesLen = entryName.toByteArray(Charsets.UTF_8).size
        // ZIP Local File Header 固定长度 = 30 字节
        val unpaddedDataOffset = headerStartOffset + 30L + nameBytesLen
        val remainder = (unpaddedDataOffset % alignment).toInt()
        val padLen = if (remainder == 0) 0 else (alignment - remainder)

        val crc = CRC32().apply { update(data) }.value
        val storedEntry = ZipEntry(entryName).apply {
            method = ZipEntry.STORED
            size = data.size.toLong()
            compressedSize = data.size.toLong()
            this.crc = crc
            if (padLen > 0) {
                extra = ByteArray(padLen)
            }
        }
        zos.putNextEntry(storedEntry)
        zos.write(data)
        zos.closeEntry()
        zos.flush()
    }

    private fun isSignatureMetadataEntry(name: String): Boolean {
        if (!name.startsWith("META-INF/")) return false
        val upper = name.uppercase()
        return upper == "META-INF/MANIFEST.MF" ||
            upper.endsWith(".SF") ||
            upper.endsWith(".RSA") ||
            upper.endsWith(".DSA") ||
            upper.endsWith(".EC") ||
            upper.startsWith("META-INF/SIG-") ||
            upper.startsWith("META-INF/STAMP-CERT")
    }

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            bytesWritten += 1
        }

        override fun write(b: ByteArray) {
            out.write(b)
            bytesWritten += b.size
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            bytesWritten += len
        }
    }
}
