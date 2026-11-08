package com.safematrix.cloner.engine.nativebridge

import android.util.Log

/**
 * Native C++ 隐匿盾桥接层 (Native Stealth & IO Redirect Bridge)
 *
 * 注意：故意将 so 库命名为 "hwui_ext_runtime"（伪装成系统图形渲染扩展库），
 * 绝不使用 "libvirtual.so"、"libblackbox.so"、"libxposed.so" 等会被微信/闲鱼直接拉黑的特征名！
 */
object NativeStealthBridge {

    private const val TAG = "SafeMatrix-Native"
    private var isNativeLoaded = false

    init {
        try {
            System.loadLibrary("hwui_ext_runtime")
            isNativeLoaded = true
            Log.i(TAG, "Native 隐匿加速层 (libhwui_ext_runtime.so) 加载成功")
        } catch (t: Throwable) {
            isNativeLoaded = false
            Log.i(TAG, "当前采用 JVM 纯净反射隔离层运行 (无需 NDK 依赖)")
        }
    }

    fun isNativeEngineReady(): Boolean = isNativeLoaded

    /**
     * 向 Native 层注册分身独立文件路径重定向规则与反检测配置
     */
    fun activateNativeIsolation(
        targetPackage: String,
        instanceIndex: Int,
        virtualDataDir: String,
        spoofedAndroidId: String,
        spoofedSerial: String
    ) {
        if (!isNativeLoaded) return
        try {
            nativeInitSandboxEnv(
                targetPackage,
                instanceIndex,
                virtualDataDir,
                spoofedAndroidId,
                spoofedSerial
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Native 隔离初始化异常: ${t.message}")
        }
    }

    /**
     * 对 /proc/self/maps 行内容执行脱敏过滤（移除多开宿主与 Hook 痕迹）
     */
    fun filterProcMapsLine(line: String): String? {
        if (line.contains("com.safematrix.cloner") ||
            line.contains("libhwui_ext_runtime") ||
            line.contains("xposed") ||
            line.contains("frida")
        ) {
            return null
        }
        return line
    }

    @JvmStatic
    private external fun nativeInitSandboxEnv(
        targetPackage: String,
        instanceIndex: Int,
        virtualDataDir: String,
        spoofedAndroidId: String,
        spoofedSerial: String
    ): Int
}
