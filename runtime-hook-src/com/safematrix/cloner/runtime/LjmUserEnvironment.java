package com.safematrix.cloner.runtime;

import android.os.Environment;
import java.io.File;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 代理 Environment.UserEnvironment，在 ContextImpl 调用 getExternalFilesDirs / getExternalCacheDirs / getObbDirs 时，
 * 将传入的伪装原包名 (sOrigPkg) 自动重定向为当前分身的真实隔离包名 (sClonePkg)，
 * 并直接基于公开路径构造 File[]（彻底避免在 Android 11~15 上调用隐藏 super 方法触发 NoSuchMethodError 或返回空数组导致 NPE 闪退）。
 * 同时缓存外部存储根目录与子目录结果，彻底消除微信/QQ启动期高频调用 Environment.getExternalStorageDirectory() 引发的 Binder IPC 与磁盘 I/O 卡顿。
 */
public final class LjmUserEnvironment extends Environment.UserEnvironment {

    private final int mUserId;
    private volatile File[] mCachedExternalDirs;
    private volatile File mCachedBaseDir;
    private final ConcurrentHashMap<String, File[]> mSubDirCache = new ConcurrentHashMap<>();

    public LjmUserEnvironment(int userId) {
        super(userId);
        this.mUserId = userId;
    }

    private static String mapPkg(String packageName) {
        String orig = CloneRuntimeBootstrap.getOrigPackageName();
        String clone = CloneRuntimeBootstrap.getClonePackageName();
        if (orig != null && !orig.isEmpty() && clone != null && !clone.isEmpty()) {
            if (orig.equals(packageName)) {
                return clone;
            }
        }
        return packageName;
    }

    private File getExternalBaseDir() {
        File cached = mCachedBaseDir;
        if (cached != null) {
            return cached;
        }
        try {
            File[] dirs = getExternalDirs();
            if (dirs != null && dirs.length > 0 && dirs[0] != null && !dirs[0].getPath().isEmpty()) {
                mCachedBaseDir = dirs[0];
                return dirs[0];
            }
        } catch (Throwable ignored) {
        }
        int uid = mUserId >= 0 ? mUserId : 0;
        File fallback = new File("/storage/emulated/" + uid);
        mCachedBaseDir = fallback;
        return fallback;
    }

    @Override
    public File[] getExternalDirs() {
        File[] cached = mCachedExternalDirs;
        if (cached != null) {
            return cached;
        }
        try {
            File[] dirs = super.getExternalDirs();
            if (dirs != null && dirs.length > 0 && dirs[0] != null) {
                mCachedExternalDirs = dirs;
                return dirs;
            }
        } catch (Throwable ignored) {
        }
        int uid = mUserId >= 0 ? mUserId : 0;
        File[] fallback = new File[]{new File("/storage/emulated/" + uid)};
        mCachedExternalDirs = fallback;
        return fallback;
    }

    private File[] buildAppSubDir(String topFolder, String packageName, String subFolder) {
        String mapped = mapPkg(packageName);
        if (mapped == null || mapped.isEmpty()) {
            mapped = CloneRuntimeBootstrap.getClonePackageName();
        }
        String cacheKey = topFolder + "|" + mapped + "|" + (subFolder != null ? subFolder : "");
        File[] cached = mSubDirCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        File base = getExternalBaseDir();
        File pkgDir = new File(new File(base, "Android/" + topFolder), mapped);
        File target = (subFolder == null || subFolder.isEmpty()) ? pkgDir : new File(pkgDir, subFolder);
        try {
            if (!target.exists()) {
                target.mkdirs();
            }
        } catch (Throwable ignored) {
        }
        File[] result = new File[]{target};
        mSubDirCache.put(cacheKey, result);
        return result;
    }

    @Override
    public File[] buildExternalStorageAppDataDirs(String packageName) {
        return buildAppSubDir("data", packageName, null);
    }

    @Override
    public File[] buildExternalStorageAppMediaDirs(String packageName) {
        return buildAppSubDir("media", packageName, null);
    }

    @Override
    public File[] buildExternalStorageAppObbDirs(String packageName) {
        return buildAppSubDir("obb", packageName, null);
    }

    @Override
    public File[] buildExternalStorageAppFilesDirs(String packageName) {
        return buildAppSubDir("data", packageName, "files");
    }

    @Override
    public File[] buildExternalStorageAppCacheDirs(String packageName) {
        return buildAppSubDir("data", packageName, "cache");
    }
}
