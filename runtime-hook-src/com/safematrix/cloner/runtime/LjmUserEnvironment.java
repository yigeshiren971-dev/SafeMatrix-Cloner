package com.safematrix.cloner.runtime;

import android.os.Environment;

import java.io.File;
import java.lang.reflect.Method;

/**
 * 灵境矩阵 · 外部存储路径透明重定向器 (LjmUserEnvironment)
 *
 * 继承 AOSP {@code android.os.Environment.UserEnvironment} 并接管 {@code Environment.sCurrentUser}。
 * 当分身内的业务代码、图片库（Phenix/Fresco/Glide）、AVFS 缓存或日志模块调用：
 * - {@code context.getExternalFilesDir(type)}
 * - {@code context.getExternalFilesDirs(type)}
 * - {@code context.getExternalCacheDir()}
 * - {@code context.getObbDir()}
 * - {@code context.getExternalMediaDirs()}
 * 时，{@code ContextImpl} 内部会以 {@code getPackageName()}（已被还原为原包名 {@code sOrigPkg}）
 * 调用 {@code Environment.sCurrentUser.buildExternalStorageApp*Dirs(packageName)}。
 *
 * 在 Android 10~15 (Scoped Storage / FUSE) 下，分身 UID 无权在 {@code /storage/emulated/0/Android/data/<sOrigPkg>}
 * 下创建目录，若不拦截会导致 {@code getExternalFilesDir} 返回 {@code null}，引发后台初始化线程 NPE 崩溃并永久卡在启动页。
 * 本类将传入的 {@code sOrigPkg} 自动映射为当前分身真实包名 {@code sClonePkg}，使其 100% 落在分身合法拥有的
 * {@code /storage/emulated/0/Android/data/<sClonePkg>} 目录中。
 */
public class LjmUserEnvironment extends Environment.UserEnvironment {

    private final Object mOrigDelegate;

    public LjmUserEnvironment(int userId, Object origDelegate) {
        super(userId);
        this.mOrigDelegate = origDelegate;
    }

    @Override
    public File[] buildExternalStorageAppDataDirs(String packageName) {
        String mapped = CloneRuntimeBootstrap.mapPackageForExternalStorage(packageName);
        try {
            return super.buildExternalStorageAppDataDirs(mapped);
        } catch (Throwable t) {
            return invokeFallback("buildExternalStorageAppDataDirs", mapped);
        }
    }

    @Override
    public File[] buildExternalStorageAppMediaDirs(String packageName) {
        String mapped = CloneRuntimeBootstrap.mapPackageForExternalStorage(packageName);
        try {
            return super.buildExternalStorageAppMediaDirs(mapped);
        } catch (Throwable t) {
            return invokeFallback("buildExternalStorageAppMediaDirs", mapped);
        }
    }

    @Override
    public File[] buildExternalStorageAppObbDirs(String packageName) {
        String mapped = CloneRuntimeBootstrap.mapPackageForExternalStorage(packageName);
        try {
            return super.buildExternalStorageAppObbDirs(mapped);
        } catch (Throwable t) {
            return invokeFallback("buildExternalStorageAppObbDirs", mapped);
        }
    }

    @Override
    public File[] buildExternalStorageAppFilesDirs(String packageName) {
        String mapped = CloneRuntimeBootstrap.mapPackageForExternalStorage(packageName);
        try {
            return super.buildExternalStorageAppFilesDirs(mapped);
        } catch (Throwable t) {
            return invokeFallback("buildExternalStorageAppFilesDirs", mapped);
        }
    }

    @Override
    public File[] buildExternalStorageAppCacheDirs(String packageName) {
        String mapped = CloneRuntimeBootstrap.mapPackageForExternalStorage(packageName);
        try {
            return super.buildExternalStorageAppCacheDirs(mapped);
        } catch (Throwable t) {
            return invokeFallback("buildExternalStorageAppCacheDirs", mapped);
        }
    }

    private File[] invokeFallback(String methodName, String mappedPkg) {
        if (mOrigDelegate == null) return new File[0];
        try {
            Method m = mOrigDelegate.getClass().getDeclaredMethod(methodName, String.class);
            m.setAccessible(true);
            Object res = m.invoke(mOrigDelegate, mappedPkg);
            if (res instanceof File[]) {
                return (File[]) res;
            }
        } catch (Throwable ignored) {
        }
        return new File[0];
    }
}
