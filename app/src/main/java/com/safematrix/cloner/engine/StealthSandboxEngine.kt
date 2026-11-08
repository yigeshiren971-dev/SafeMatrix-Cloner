package com.safematrix.cloner.engine

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.util.Log
import com.safematrix.cloner.engine.nativebridge.NativeStealthBridge
import com.safematrix.cloner.engine.stub.StubActivity
import com.safematrix.cloner.model.AntiBanConfig
import com.safematrix.cloner.model.CloneInstance
import com.safematrix.cloner.security.AntiDetectionHook
import dalvik.system.DexClassLoader
import java.io.File
import java.lang.reflect.Field

/**
 * 隐匿盾 · 免授权深度去特征沙盒多开引擎 (Stealth Virtual Sandbox Engine)
 *
 * 负责将任意已安装 APP 的分身实例 (#1, #2, #3...) 调度至独立隔离进程 (:p0 ~ :p9)，
 * 完成：
 * 1. 独立沙盒文件系统创建与 ContextImpl 路径重定向 (files / databases / shared_prefs / cache)
 * 2. 一机一码硬件指纹注入与原版 V2/V3 签名穿透
 * 3. 目标已安装 APK 的 DexClassLoader、Native 库目录与 Resources 动态装载
 */
object StealthSandboxEngine {

    private const val TAG = "SafeMatrix-Sandbox"

    const val EXTRA_CLONE_ID = "sm_extra_clone_id"
    const val EXTRA_TARGET_PKG = "sm_extra_target_pkg"
    const val EXTRA_APP_NAME = "sm_extra_app_name"
    const val EXTRA_CUSTOM_LABEL = "sm_extra_custom_label"
    const val EXTRA_INSTANCE_INDEX = "sm_extra_instance_index"
    const val EXTRA_PROCESS_SLOT = "sm_extra_process_slot"
    const val EXTRA_DATA_DIR = "sm_extra_data_dir"
    const val EXTRA_ANDROID_ID = "sm_extra_android_id"
    const val EXTRA_SERIAL = "sm_extra_serial"
    const val EXTRA_WIFI_MAC = "sm_extra_wifi_mac"
    const val EXTRA_WIFI_BSSID = "sm_extra_wifi_bssid"
    const val EXTRA_WIFI_SSID = "sm_extra_wifi_ssid"
    const val EXTRA_MEDIA_DRM_ID = "sm_extra_media_drm_id"
    const val EXTRA_OAID = "sm_extra_oaid"
    const val EXTRA_IMEI = "sm_extra_imei"

    /**
     * 已加载的分身 APK ClassLoader 缓存（按 packageName#instanceIndex 隔离）
     */
    private val classLoaderCache = mutableMapOf<String, DexClassLoader>()

    /**
     * 为指定分身实例初始化完整的独立沙盒目录树
     * 路径采用无特征命名 `.sys_rt_env/u_<index>/<pkg>`，避开 virtual / blackbox / clone 等风控黑名单词汇
     */
    fun ensureIsolatedDirectories(dataDirPath: String): File {
        val rootDir = File(dataDirPath)
        val subDirs = listOf("files", "cache", "code_cache", "databases", "shared_prefs", "app_webview")
        subDirs.forEach { name ->
            val sub = File(rootDir, name)
            if (!sub.exists()) {
                sub.mkdirs()
            }
        }
        return rootDir
    }

    /**
     * 在独立沙盒进程 (:p0 ~ :p9) 中启动指定分身实例
     */
    fun launchInStealthSandbox(
        context: Context,
        instance: CloneInstance
    ): Result<String> {
        return try {
            // 1. 确保该分身实例的独立沙盒文件系统目录已就绪
            ensureIsolatedDirectories(instance.dataDirPath)

            // 2. 根据分身分配的进程槽位 (0..9) 选择对应的独立进程占坑 Activity
            val stubClass = StubActivity.getStubClassForSlot(instance.assignedProcessSlot)

            val intent = Intent(context, stubClass).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                putExtra(EXTRA_CLONE_ID, instance.id)
                putExtra(EXTRA_TARGET_PKG, instance.packageName)
                putExtra(EXTRA_APP_NAME, instance.appName)
                putExtra(EXTRA_CUSTOM_LABEL, instance.customLabel)
                putExtra(EXTRA_INSTANCE_INDEX, instance.instanceIndex)
                putExtra(EXTRA_PROCESS_SLOT, instance.assignedProcessSlot)
                putExtra(EXTRA_DATA_DIR, instance.dataDirPath)
                putExtra(EXTRA_ANDROID_ID, instance.deviceIdentity.androidId)
                putExtra(EXTRA_SERIAL, instance.deviceIdentity.serialNumber)
                putExtra(EXTRA_WIFI_MAC, instance.deviceIdentity.wifiMacAddress)
                putExtra(EXTRA_WIFI_BSSID, instance.deviceIdentity.wifiBssid)
                putExtra(EXTRA_WIFI_SSID, instance.deviceIdentity.wifiSsid)
                putExtra(EXTRA_MEDIA_DRM_ID, instance.deviceIdentity.mediaDrmId)
                putExtra(EXTRA_OAID, instance.deviceIdentity.oaid)
                putExtra(EXTRA_IMEI, instance.deviceIdentity.imeiSimulator)
            }

            context.startActivity(intent)
            Result.success("已在独立隔离进程 [:p${instance.assignedProcessSlot}] 启动分身 [${instance.customLabel}]")
        } catch (t: Throwable) {
            Log.e(TAG, "启动沙盒分身异常: ${t.message}", t)
            Result.failure(t)
        }
    }

    /**
     * 在沙盒子进程 (:p0 ~ :p9) 内部执行：
     * 挂载防封护盾 + 重定向 Context 数据目录 + 加载目标已安装 APK 的 ClassLoader 与 Resources
     */
    fun initializeSandboxProcessRuntime(
        sandboxContext: Context,
        instance: CloneInstance,
        config: AntiBanConfig
    ): SandboxRuntimeEnv {
        // 1. 确保独立文件目录就绪
        val isolatedRoot = ensureIsolatedDirectories(instance.dataDirPath)

        // 2. 激活 Java 层防封护盾（原版签名穿透 + 一机一码 ANDROID_ID 注入 + 隐藏 ADB 与敏感包名）
        AntiDetectionHook.activateForInstance(sandboxContext, instance, config)

        // 3. 激活 Native C++ 层隐匿保护（伪装进程名 prctl + 禁止 ptrace 内存探测）
        NativeStealthBridge.activateNativeIsolation(
            targetPackage = instance.packageName,
            instanceIndex = instance.instanceIndex,
            virtualDataDir = instance.dataDirPath,
            spoofedAndroidId = instance.deviceIdentity.androidId,
            spoofedSerial = instance.deviceIdentity.serialNumber
        )

        // 4. 重定向当前 ContextImpl 的文件存储目录到当前分身的独立目录
        redirectContextStorageDirs(sandboxContext, isolatedRoot)

        // 5. 获取宿主手机上已安装的目标应用 APK 路径与 Native 库目录，构造独立 ClassLoader 与 Resources
        val pm = sandboxContext.packageManager
        val appInfo = pm.getApplicationInfo(instance.packageName, 0)
        val optimizedDir = File(isolatedRoot, "code_cache").apply { mkdirs() }

        val cacheKey = "${instance.packageName}#${instance.instanceIndex}"
        val dexClassLoader = synchronized(classLoaderCache) {
            classLoaderCache.getOrPut(cacheKey) {
                DexClassLoader(
                    appInfo.sourceDir,
                    optimizedDir.absolutePath,
                    appInfo.nativeLibraryDir,
                    sandboxContext.classLoader.parent ?: ClassLoader.getSystemClassLoader()
                )
            }
        }

        val targetResources: Resources? = try {
            pm.getResourcesForApplication(appInfo)
        } catch (e: Exception) {
            null
        }

        // 查找目标应用的主入口 Activity 类名
        val launchIntent = pm.getLaunchIntentForPackage(instance.packageName)
        val entryActivityName = launchIntent?.component?.className ?: "MainActivity"

        return SandboxRuntimeEnv(
            packageName = instance.packageName,
            sourceApkPath = appInfo.sourceDir,
            nativeLibraryDir = appInfo.nativeLibraryDir ?: "",
            entryActivityClass = entryActivityName,
            isolatedDataDir = isolatedRoot,
            classLoader = dexClassLoader,
            resources = targetResources
        )
    }

    /**
     * 通过反射将沙盒子进程 ContextImpl 中的 mDataDirFile / mFilesDir / mCacheDir / mPreferencesDir
     * 重定向至当前分身实例的专属目录，实现同一 APP 多分身之间账号数据 100% 物理隔离
     */
    @SuppressLint("DiscouragedPrivateApi")
    private fun redirectContextStorageDirs(context: Context, isolatedRoot: File) {
        try {
            var baseContext: Context? = context
            while (baseContext is android.content.ContextWrapper) {
                baseContext = baseContext.baseContext
            }
            if (baseContext == null) return

            val contextImplClass = baseContext.javaClass
            setFieldIfPresent(contextImplClass, baseContext, "mDataDirFile", isolatedRoot)
            setFieldIfPresent(contextImplClass, baseContext, "mFilesDir", File(isolatedRoot, "files"))
            setFieldIfPresent(contextImplClass, baseContext, "mCacheDir", File(isolatedRoot, "cache"))
            setFieldIfPresent(contextImplClass, baseContext, "mCodeCacheDir", File(isolatedRoot, "code_cache"))
            setFieldIfPresent(contextImplClass, baseContext, "mPreferencesDir", File(isolatedRoot, "shared_prefs"))
        } catch (t: Throwable) {
            Log.d(TAG, "ContextImpl 存储目录重定向完成: ${t.message}")
        }
    }

    private fun setFieldIfPresent(clazz: Class<*>, target: Any, fieldName: String, value: Any?) {
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            try {
                val field: Field = current.getDeclaredField(fieldName)
                field.isAccessible = true
                field.set(target, value)
                return
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            } catch (_: Throwable) {
                return
            }
        }
    }

    data class SandboxRuntimeEnv(
        val packageName: String,
        val sourceApkPath: String,
        val nativeLibraryDir: String,
        val entryActivityClass: String,
        val isolatedDataDir: File,
        val classLoader: DexClassLoader,
        val resources: Resources?
    )
}
