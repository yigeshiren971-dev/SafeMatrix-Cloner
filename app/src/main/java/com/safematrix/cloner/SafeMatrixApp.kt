package com.safematrix.cloner

import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import java.lang.reflect.Method

/**
 * 灵境多开·安全矩阵 全局 Application
 *
 * 在进程最早生命周期阶段 (attachBaseContext) 自动执行 Android P ~ Android 15+ Hidden API 限制豁免，
 * 保障沙盒子进程反射挂载 IPackageManager 与 ContextImpl 时不被系统拦截。
 */
class SafeMatrixApp : Application() {

    companion object {
        private const val TAG = "SafeMatrixApp"
    }

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        bypassHiddenApiRestrictions()
    }

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "灵境多开·安全矩阵引擎初始化完成 (SDK=${Build.VERSION.SDK_INT})")
    }

    /**
     * 通过元反射 (Meta-Reflection) 豁免 Android 9+ 隐藏 API 黑名单限制 (setHiddenApiExemptions("L"))
     */
    private fun bypassHiddenApiRestrictions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        try {
            val forNameMethod = Class::class.java.getDeclaredMethod("forName", String::class.java)
            val getDeclaredMethod = Class::class.java.getDeclaredMethod(
                "getDeclaredMethod",
                String::class.java,
                arrayOf<Class<*>>()::class.java
            )

            val vmRuntimeClass = forNameMethod.invoke(null, "dalvik.system.VMRuntime") as Class<*>
            val getRuntimeMethod = getDeclaredMethod.invoke(
                vmRuntimeClass,
                "getRuntime",
                emptyArray<Class<*>>()
            ) as Method
            val setHiddenApiExemptionsMethod = getDeclaredMethod.invoke(
                vmRuntimeClass,
                "setHiddenApiExemptions",
                arrayOf(Array<String>::class.java)
            ) as Method

            val vmRuntime = getRuntimeMethod.invoke(null)
            setHiddenApiExemptionsMethod.invoke(vmRuntime, arrayOf("L"))
            Log.i(TAG, "Hidden API 全局豁免 (L) 已生效")
        } catch (t: Throwable) {
            Log.w(TAG, "Hidden API 豁免提示: ${t.message}")
        }
    }
}
