package com.safematrix.cloner.runtime;

import android.os.Environment;
import java.io.File;

/**
 * 代理 Environment.UserEnvironment，在 ContextImpl 调用 getExternalFilesDirs / getExternalCacheDirs / getObbDirs 时，
 * 将传入的伪装原包名 (sOrigPkg) 自动重定向为当前分身的真实隔离包名 (sClonePkg)，
 * 并直接基于公开路径构造 File[]（彻底避免在 Android 11~15 上调用隐藏 super 方法触发 NoSuchMethodError 或返回空数组导致 NPE 闪退）。
 */
public final class LjmUserEnvironment extends Environment.UserEnvironment {

    private final int mUserId;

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
        try {
            File[] dirs = getExternalDirs();
            if (dirs != null && dirs.length > 0 && dirs[0] != null && !dirs[0].getPath().isEmpty()) {
                return dirs[0];
            }
        } catch (Throwable ignored) {
        }
        int uid = mUserId >= 0 ? mUserId : 0;
        return new File("/storage/emulated/" + uid);
    }

    @Override
    public File[] getExternalDirs() {
        try {
            File[] dirs = super.getExternalDirs();
            if (dirs != null && dirs.length > 0 && dirs[0] != null) {
                return dirs;
            }
        } catch (Throwable ignored) {
        }
        int uid = mUserId >= 0 ? mUserId : 0;
        return new File[]{new File("/storage/emulated/" + uid)};
    }

    private File[] buildAppSubDir(String topFolder, String packageName, String subFolder) {
        String mapped = mapPkg(packageName);
        if (mapped == null || mapped.isEmpty()) {
            mapped = CloneRuntimeBootstrap.getClonePackageName();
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
        return new File[]{target};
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
