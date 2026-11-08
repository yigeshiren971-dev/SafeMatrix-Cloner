package com.safematrix.cloner.engine.apkcloner

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.android.apksig.ApkSigner
import com.safematrix.cloner.model.CloneInstance
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 灵境矩阵 · 独立包名分身编译与安装引擎 (ApkCloneEngine)
 *
 * 核心原理（彻底解决多开分身共用同一账号/互相顶号问题）：
 * 1. 每个分身实例 (#1, #2, #3...) 拥有全系统唯一的独立包名 `<origPkg>.ljm<index>`。
 * 2. 安装后由 Android Linux 内核分配完全独立的 UID (`u0_aXXX`) 与物理隔离数据目录 `/data/user/0/<origPkg>.ljm<index>`，
 *    使每个分身的 SQLite 数据库、SharedPreferences、MMKV、WebView Cookie 与登录 Token 100% 物理隔离。
 * 3. 每个分身使用 `CloneKeyManager` 派生的独立 RSA-2048 证书进行 V1+V2+V3 签名，
 *    使 Android 8.0~15 系统底层自动为每个分身分配完全独立的硬件 `ANDROID_ID` (SSAID) 与 `MediaDrm` 标识，
 *    彻底杜绝多账号同设备关联与互顶下线。
 */
object ApkCloneEngine {

    private val CLONE_PKG_REGEX = Regex(".*\\.ljm\\d+$")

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
     * 检查指定分身的独立隔离包是否已安装到手机系统
     */
    fun isCloneInstalled(context: Context, instance: CloneInstance): Boolean {
        val clonePkg = getClonePackageName(instance.packageName, instance.instanceIndex)
        return isPackageInstalled(context, clonePkg)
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
     * 直接启动已安装的独立分身包（绝不启动原版宿主应用，彻底保证账号隔离）
     */
    fun launchInstalledClone(context: Context, instance: CloneInstance): Result<String> {
        val clonePkg = getClonePackageName(instance.packageName, instance.instanceIndex)
        val pm = context.packageManager

        return try {
            val launchIntent = pm.getLaunchIntentForPackage(clonePkg) ?: run {
                val query = Intent(Intent.ACTION_MAIN, null).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    setPackage(clonePkg)
                }
                val resolve = pm.queryIntentActivities(query, 0).firstOrNull()
                resolve?.let {
                    Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_LAUNCHER)
                        setClassName(it.activityInfo.packageName, it.activityInfo.name)
                    }
                }
            } ?: run {
                // 若该应用未声明 CATEGORY_LAUNCHER，则查找第一个导出的 Activity
                val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        clonePkg,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(clonePkg, PackageManager.GET_ACTIVITIES)
                }
                val firstAct = pkgInfo.activities?.firstOrNull()
                firstAct?.let {
                    Intent().apply {
                        setClassName(clonePkg, it.name)
                    }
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
            val unsignedApkFile = File(outDir, "${clonePkg}_unsigned.apk")
            val signedApkFile = File(outDir, "${clonePkg}.apk")

            // 如果之前已生成过且非空，直接复用以加快速度
            if (signedApkFile.exists() && signedApkFile.length() > 1024 * 100) {
                return Result.success(signedApkFile)
            }

            onProgress?.invoke("正在解析「${instance.appName}」组件结构与独立存储清单...")

            val origResources = try {
                pm.getResourcesForApplication(appInfo)
            } catch (_: Throwable) {
                null
            }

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

            // 1. 生成重写包名、组件、权限与资源的未签名 APK
            buildPatchedUnsignedApk(
                sourceApks = sourceApks,
                unsignedOutFile = unsignedApkFile,
                origPkg = origPkg,
                newPkg = clonePkg,
                cloneLabel = instance.customLabel,
                cloneSuffix = cloneSuffix,
                origResources = origResources,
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

    private fun buildPatchedUnsignedApk(
        sourceApks: List<File>,
        unsignedOutFile: File,
        origPkg: String,
        newPkg: String,
        cloneLabel: String,
        cloneSuffix: String,
        origResources: android.content.res.Resources?,
        onProgress: ((String) -> Unit)?
    ) {
        val writtenEntries = HashSet<String>()
        val buffer = ByteArray(64 * 1024)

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
                            val name = entry.name

                            // 跳过原 APK 签名块文件
                            if (isSignatureMetadataEntry(name)) continue

                            // Split APK 中的 AndroidManifest.xml 和 resources.arsc 不覆盖 base.apk
                            if (!isBaseApk && (name == "AndroidManifest.xml" || name == "resources.arsc")) {
                                continue
                            }

                            if (!writtenEntries.add(name)) {
                                continue
                            }

                            when (name) {
                                "AndroidManifest.xml" -> {
                                    onProgress?.invoke("正在重写独立包名清单 ($newPkg)...")
                                    val rawManifest = zip.getInputStream(entry).use { it.readBytes() }
                                    val patchedManifest = AxmlManifestPatcher.patchManifest(
                                        rawAxml = rawManifest,
                                        expectedOrigPkg = origPkg,
                                        newPkg = newPkg,
                                        cloneLabel = cloneLabel,
                                        cloneSuffix = cloneSuffix,
                                        origResources = origResources
                                    )
                                    val newEntry = ZipEntry(name).apply {
                                        method = ZipEntry.DEFLATED
                                    }
                                    zos.putNextEntry(newEntry)
                                    zos.write(patchedManifest)
                                    zos.closeEntry()
                                }

                                "resources.arsc" -> {
                                    onProgress?.invoke("正在同步独立资源表并执行 4 字节对齐...")
                                    val rawArsc = zip.getInputStream(entry).use { it.readBytes() }
                                    val patchedArsc = ArscPackagePatcher.patchArscPackageName(
                                        rawArsc = rawArsc,
                                        origPkg = origPkg,
                                        newPkg = newPkg
                                    )
                                    writeAlignedStoredEntry(
                                        zos = zos,
                                        countingOut = countingOut,
                                        entryName = name,
                                        data = patchedArsc,
                                        alignment = 4
                                    )
                                }

                                else -> {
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
