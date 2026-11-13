package com.safematrix.cloner.runtime;

import android.content.pm.ApplicationInfo;
import android.os.Process;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Run under app_process against the built runtime DEX; no installed app state is accessed. */
public final class RuntimeMetadataRegression {
    public static final class LoadedApkFixture {
        public String mPackageName = "example.app.ljm1";
        public String mAppDir = "/clone/base.apk";
        public String mResDir = "/clone/base.apk";
        public ApplicationInfo mApplicationInfo;
    }
    static void set(String name, String value) throws Exception {
        Field f = CloneRuntimeBootstrap.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(null, value);
    }
    static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }
    public static void main(String[] args) throws Exception {
        set("sOrigPkg", "example.app");
        set("sClonePkg", "example.app.ljm1");
        Method patch = CloneRuntimeBootstrap.class.getDeclaredMethod("patchLoadedApk", Object.class);
        patch.setAccessible(true);
        for (String existing : new String[]{"/original/base.apk", "/clone/base.apk"}) {
            LoadedApkFixture apk = new LoadedApkFixture();
            ApplicationInfo ai = new ApplicationInfo();
            ai.packageName = "example.app.ljm1";
            ai.uid = Process.myUid();
            ai.sourceDir = existing;
            ai.dataDir = "/data/user/10/example.app.ljm1";
            ai.nativeLibraryDir = "/clone/lib/arm64";
            ai.appComponentFactory = "com.safematrix.cloner.runtime.LjmAppComponentFactory";
            apk.mApplicationInfo = ai;
            set("sReadableOrigApkPath", "/original/base.apk");
            patch.invoke(null, apk);
            check("/original/base.apk".equals(apk.mAppDir), "code path must sync even if metadata already mapped");
            check(apk.mAppDir.equals(apk.mApplicationInfo.sourceDir), "code and metadata paths agree");
            check("/clone/base.apk".equals(apk.mResDir), "resource path remains clone");
            check("/data/user/10/example.app.ljm1".equals(apk.mApplicationInfo.dataDir), "multi-user storage preserved");
            check("/clone/lib/arm64".equals(apk.mApplicationInfo.nativeLibraryDir), "native library path preserved");
            check("com.safematrix.cloner.runtime.LjmAppComponentFactory".equals(apk.mApplicationInfo.appComponentFactory), "runtime factory preserved");
        }
        LoadedApkFixture missing = new LoadedApkFixture();
        missing.mApplicationInfo = new ApplicationInfo();
        missing.mApplicationInfo.packageName = "example.app.ljm1";
        missing.mApplicationInfo.uid = Process.myUid();
        missing.mApplicationInfo.sourceDir = "/clone/base.apk";
        set("sReadableOrigApkPath", "");
        patch.invoke(null, missing);
        check("/clone/base.apk".equals(missing.mAppDir), "missing original keeps clone path");
        System.out.println("PASS: metadata convergence, sandbox, resources, factory and missing-original fallback");
    }
}
