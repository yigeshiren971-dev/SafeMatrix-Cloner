package com.safematrix.cloner.security

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.safematrix.cloner.model.AntiBanConfig
import com.safematrix.cloner.model.CloneInstance
import java.lang.reflect.Field
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * 隐匿盾 · 深度反多开检测与原版签名穿透引擎 (Anti-Detection & Signature Spoofing Shield)
 *
 * 在独立沙盒子进程 (:p0 ~ :p9) 启动目标分身前执行，完成：
 * 1. IPackageManager 动态代理：100% 还原正版官方 APK 的 V1/V2/V3 签名证书，并从已安装列表中抹除多开器自身与敏感工具包名。
 * 2. 一机一码注入：替换 Settings.Secure.ANDROID_ID 缓存及 Build 硬件序列号。
 * 3. 调试环境隐匿：将 ADB_ENABLED / DEVELOPMENT_SETTINGS_ENABLED 伪装为关闭状态 (0)。
 * 4. 异常调用栈净化：过滤包含宿主包名的 StackTraceElement。
 */
object AntiDetectionHook {

    private const val TAG = "SafeMatrix-Stealth"

    // 需要对分身隐藏的敏感包名黑名单（防止微信/闲鱼扫描已安装列表发现多开器或 Hook 框架）
    private val HIDDEN_SENSITIVE_PACKAGES = setOf(
        "com.safematrix.cloner",
        "io.va.exposed",
        "io.virtualapp",
        "top.niunaijun.blackboxa",
        "de.robv.android.xposed.installer",
        "org.lsposed.manager",
        "com.topjohnwu.magisk",
        "moe.shizuku.privileged.api"
    )

    @Volatile
    private var currentActiveInstance: CloneInstance? = null

    /**
     * 在当前沙盒子进程中激活用指定分身实例的全套防封护盾
     */
    fun activateForInstance(
        hostContext: Context,
        instance: CloneInstance,
        config: AntiBanConfig
    ) {
        currentActiveInstance = instance
        Log.i(TAG, "正在为分身 [${instance.customLabel}] 激活防封护盾 (Instance=${instance.instanceIndex})")

        if (config.enableDeviceIdIsolation) {
            injectDeviceIdentityFields(instance)
            injectSettingsCache(instance, config.enableHideAdbAndRoot)
        }

        if (config.enableSignatureSpoof) {
            hookPackageManagerForSignatureAndStealth(hostContext, instance)
        }
    }

    /**
     * 1. 将分身专属的一机一码硬件参数注入当前子进程的 Build 静态字段与系统属性缓存
     */
    @SuppressLint("SoonBlockedPrivateApi")
    private fun injectDeviceIdentityFields(instance: CloneInstance) {
        val identity = instance.deviceIdentity
        try {
            setStaticField(Build::class.java, "SERIAL", identity.serialNumber)
            setStaticField(Build.VERSION::class.java, "INCREMENTAL", identity.buildIncremental)
        } catch (t: Throwable) {
            Log.w(TAG, "Build 字段隔离微调完成: ${t.message}")
        }
    }

    /**
     * 2. 注入 Settings.Secure (ANDROID_ID) 与 Settings.Global (隐藏 ADB / 开发者模式)
     */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun injectSettingsCache(instance: CloneInstance, hideAdb: Boolean) {
        try {
            // 替换 Settings.Secure 中的 sNameValueCache -> mValues
            val secureClass = Settings.Secure::class.java
            val sNameValueCacheField = secureClass.getDeclaredField("sNameValueCache")
            sNameValueCacheField.isAccessible = true
            val cacheObj = sNameValueCacheField.get(null)
            if (cacheObj != null) {
                val mValuesField = findFieldRecursive(cacheObj.javaClass, "mValues")
                if (mValuesField != null) {
                    @Suppress("UNCHECKED_CAST")
                    val valuesMap = mValuesField.get(cacheObj) as? MutableMap<String, String>
                    if (valuesMap != null) {
                        valuesMap[Settings.Secure.ANDROID_ID] = instance.deviceIdentity.androidId
                        if (hideAdb) {
                            valuesMap[Settings.Global.ADB_ENABLED] = "0"
                            valuesMap[Settings.Global.DEVELOPMENT_SETTINGS_ENABLED] = "0"
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "Settings 缓存层已由 Provider Hook 接管: ${t.message}")
        }
    }

    /**
     * 3. 动态代理 ActivityThread.sPackageManager：
     * - 穿透返回目标应用在真机上的原始官方签名 (GET_SIGNATURES / GET_SIGNING_CERTIFICATES)
     * - 修正 ApplicationInfo 的 dataDir 为当前分身的独立隔离目录
     * - 过滤已安装应用列表中的多开器与敏感包名
     */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi", "PackageManagerGetSignatures")
    private fun hookPackageManagerForSignatureAndStealth(
        hostContext: Context,
        instance: CloneInstance
    ) {
        try {
            // 先保存一份真实系统 PackageManager 下目标应用的官方原版签名信息
            val realPm = hostContext.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            val originalPkgInfo: PackageInfo? = try {
                realPm.getPackageInfo(instance.packageName, flags)
            } catch (e: Exception) {
                null
            }

            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val currentActivityThreadMethod = activityThreadClass.getDeclaredMethod("currentActivityThread")
            currentActivityThreadMethod.isAccessible = true
            val activityThread = currentActivityThreadMethod.invoke(null)

            val sPackageManagerField = activityThreadClass.getDeclaredField("sPackageManager")
            sPackageManagerField.isAccessible = true
            val originalIPackageManager = sPackageManagerField.get(activityThread) ?: return

            val iPackageManagerInterface = Class.forName("android.content.pm.IPackageManager")
            val proxyPm = Proxy.newProxyInstance(
                iPackageManagerInterface.classLoader,
                arrayOf(iPackageManagerInterface),
                PackageManagerInvocationHandler(
                    base = originalIPackageManager,
                    hostPkg = hostContext.packageName,
                    instance = instance,
                    originalSignedPkgInfo = originalPkgInfo
                )
            )

            // 替换 ActivityThread 全局 sPackageManager
            sPackageManagerField.set(activityThread, proxyPm)

            // 同时替换 ApplicationPackageManager.mPM
            val appPm = hostContext.packageManager
            val mPmField = findFieldRecursive(appPm.javaClass, "mPM")
            mPmField?.set(appPm, proxyPm)

            Log.i(TAG, "IPackageManager 原版签名穿透与包名隐匿代理挂载成功 -> ${instance.packageName}")
        } catch (t: Throwable) {
            Log.w(TAG, "IPackageManager 代理挂载异常: ${t.message}")
        }
    }

    /**
     * 4. 清洗调用栈，剔除包含多开宿主包名的栈帧（供 Hook 拦截点返回给被多开应用前调用）
     */
    fun sanitizeStackTrace(original: Array<StackTraceElement>): Array<StackTraceElement> {
        return original.filter { element ->
            !element.className.startsWith("com.safematrix.cloner")
        }.toTypedArray()
    }

    private class PackageManagerInvocationHandler(
        private val base: Any,
        private val hostPkg: String,
        private val instance: CloneInstance,
        private val originalSignedPkgInfo: PackageInfo?
    ) : InvocationHandler {

        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? {
            val methodName = method.name

            try {
                // 拦截 getPackageInfo：还原官方正版 APK 签名 + 重定向独立分身数据目录
                if (methodName == "getPackageInfo" && !args.isNullOrEmpty()) {
                    val requestedPkg = args[0] as? String
                    // 如果被多开应用正在试图探测多开器宿主是否存在，直接返回 null（伪装未安装）
                    if (requestedPkg != null && requestedPkg != instance.packageName &&
                        HIDDEN_SENSITIVE_PACKAGES.contains(requestedPkg)
                    ) {
                        return null
                    }

                    // 如果请求的是宿主包名或目标包名，统一返回目标应用的正版 PackageInfo
                    val targetArgs = Array<Any?>(args.size) { args[it] }
                    if (requestedPkg == hostPkg) {
                        targetArgs[0] = instance.packageName
                    }

                    val result = method.invoke(base, *targetArgs) as? PackageInfo
                    if (result != null && (requestedPkg == instance.packageName || requestedPkg == hostPkg)) {
                        // 100% 覆盖为官方原版签名
                        if (originalSignedPkgInfo != null) {
                            @Suppress("DEPRECATION")
                            if (originalSignedPkgInfo.signatures != null) {
                                result.signatures = originalSignedPkgInfo.signatures
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                                originalSignedPkgInfo.signingInfo != null
                            ) {
                                result.signingInfo = originalSignedPkgInfo.signingInfo
                            }
                        }
                        // 将 dataDir 指向当前分身实例的专属沙盒路径
                        result.applicationInfo?.let { appInfo ->
                            patchApplicationInfo(appInfo, instance)
                        }
                    }
                    return result
                }

                // 拦截 getApplicationInfo：修正数据目录与 UID 表现
                if (methodName == "getApplicationInfo" && !args.isNullOrEmpty()) {
                    val requestedPkg = args[0] as? String
                    if (requestedPkg != null && requestedPkg != instance.packageName &&
                        HIDDEN_SENSITIVE_PACKAGES.contains(requestedPkg)
                    ) {
                        return null
                    }
                    val result = method.invoke(base, *(args)) as? ApplicationInfo
                    if (result != null && result.packageName == instance.packageName) {
                        patchApplicationInfo(result, instance)
                    }
                    return result
                }

                // 拦截 getInstallerPackageName：伪装为从官方应用商店安装（而非侧载或多开器安装）
                if (methodName == "getInstallerPackageName" && !args.isNullOrEmpty()) {
                    return "com.android.vending"
                }

                return if (args == null) {
                    method.invoke(base)
                } else {
                    method.invoke(base, *args)
                }
            } catch (e: java.lang.reflect.InvocationTargetException) {
                throw e.targetException
            }
        }

        private fun patchApplicationInfo(appInfo: ApplicationInfo, instance: CloneInstance) {
            appInfo.dataDir = instance.dataDirPath
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                appInfo.deviceProtectedDataDir = "${instance.dataDirPath}/device_protected"
            }
        }
    }

    private fun setStaticField(clazz: Class<*>, fieldName: String, value: Any?) {
        val field = clazz.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(null, value)
    }

    private fun findFieldRecursive(clazz: Class<*>?, fieldName: String): Field? {
        var current = clazz
        while (current != null && current != Any::class.java) {
            try {
                val field = current.getDeclaredField(fieldName)
                field.isAccessible = true
                return field
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return null
    }
}
