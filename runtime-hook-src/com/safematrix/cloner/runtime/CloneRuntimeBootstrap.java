package com.safematrix.cloner.runtime;

import android.accounts.Account;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.Process;
import android.provider.Settings;

import java.io.File;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 灵境矩阵 · 独立分身运行时全链路伪装与自愈引擎 (v1.6.0)
 *
 * 核心设计（「对内原包名 sOrigPkg + 对外分身包名 sClonePkg」双视图隔离架构）：
 * 1. 应用层视图（Context.getPackageName / ApplicationInfo.packageName / PackageInfo.packageName /
 *    Application.getProcessName / ActivityManager.getRunningAppProcesses / resources.arsc）：
 *    统一呈现为宿主原版包名 `sOrigPkg`（如 `com.taobao.idlefish`），使阿里无线保镖 (`libsgmain.so` + `yw_1222.jpg`)、
 *    MTOP 网关签名 (`x-sign` / `wua`)、腾讯安全组件及组件路由 100% 校验通过，彻底消除「手机网络不太顺畅」。
 * 2. 系统 IPC 视图（ContextImpl.mBasePackageName / mOpPackageName / mAttributionSource /
 *    IPackageManager / IActivityManager / IActivityTaskManager / IAccountManager / IAppOpsService）：
 *    统一自动重写为分身真实包名 `sClonePkg`（如 `com.taobao.idlefish.ljm1`）、分身 Authority 及分身权限名，
 *    100% 通过 Android 8.0 ~ 15 系统内核 UID / AppOps / AttributionSource 校验，彻底杜绝 SecurityException 闪退。
 * 3. 官方签名注入与目录自愈：
 *    自动注入原版 X.509 签名证书 (`sOrigSignatures` & `sOrigSigningInfo`)，保留物理隔离沙盒目录结构并自动清除
 *    SafeMode 异常标记，彻底杜绝「需要清除缓存」弹窗与闪退。
 */
public final class CloneRuntimeBootstrap {

    private static final String CONFIG_ASSET_PATH = "assets/ljm_clone_config.properties";
    private static final String HEAL_MARKER_FILE = ".ljm_v106_healed";

    private static final AtomicBoolean sEarlyInited = new AtomicBoolean(false);
    private static final AtomicBoolean sConfigLoaded = new AtomicBoolean(false);
    private static final AtomicBoolean sInstalled = new AtomicBoolean(false);
    private static final AtomicBoolean sStorageHealed = new AtomicBoolean(false);
    private static final AtomicBoolean sCreatorHooked = new AtomicBoolean(false);
    private static final AtomicBoolean sAppIdentityApplied = new AtomicBoolean(false);
    private static final AtomicBoolean sLifecycleRegistered = new AtomicBoolean(false);

    private static volatile String sOrigPkg = "";
    private static volatile String sClonePkg = "";
    private static volatile String sCloneSuffix = "";
    private static volatile String sOrigSigHex = "";
    private static volatile String sOrigSourceDir = "";
    private static volatile String sOrigAppComponentFactory = "";
    private static volatile String sVirtualAndroidId = "";
    private static volatile String sAppDataDir = "";
    private static volatile String sAppSourceDir = "";

    private static volatile Signature[] sOrigSignatures = null;
    private static volatile Object sOrigSigningInfo = null;
    private static volatile Object sRawPackageManager = null;

    private static final Map<String, String> sOrigToCloneAuthority = new HashMap<>();
    private static final Map<String, String> sCloneToOrigAuthority = new HashMap<>();
    private static final Map<String, String> sOrigToClonePermission = new HashMap<>();
    private static final Map<String, String> sCloneToOrigPermission = new HashMap<>();

    private CloneRuntimeBootstrap() {
    }

    public static void earlyInit() {
        if (sEarlyInited.compareAndSet(false, true)) {
            try {
                loadConfigFromClassLoader(CloneRuntimeBootstrap.class.getClassLoader());
            } catch (Throwable ignored) {
            }
        }
    }

    public static void onClassLoaderReady(ClassLoader cl, ApplicationInfo aInfo) {
        try {
            if (aInfo != null) {
                if (aInfo.dataDir != null && !aInfo.dataDir.isEmpty()) {
                    sAppDataDir = aInfo.dataDir;
                }
                if (aInfo.sourceDir != null && !aInfo.sourceDir.isEmpty()) {
                    sAppSourceDir = aInfo.sourceDir;
                    loadConfigFromApkPath(aInfo.sourceDir);
                }
            }
            loadConfigFromClassLoader(cl);
            if (!isConfigured()) {
                return;
            }
            healDataDirectoriesAndLegacyState();
            ensureSystemHooksInstalled();
        } catch (Throwable ignored) {
        }
    }

    public static void ensureInstalled(ClassLoader cl) {
        try {
            loadConfigFromClassLoader(cl);
            if (!isConfigured()) {
                return;
            }
            healDataDirectoriesAndLegacyState();
            ensureSystemHooksInstalled();
            fixAllKnownContextsAttribution();
        } catch (Throwable ignored) {
        }
    }

    public static void installBeforeApplication(ClassLoader cl, String appClassName) {
        try {
            ensureInstalled(cl);
            if (!isConfigured()) {
                return;
            }
            Object activityThread = getActivityThread();
            if (activityThread != null) {
                // 1. 先把已创建的 ContextImpl 的 mBasePackageName / mOpPackageName / mAttributionSource 锁定为 sClonePkg
                fixAllKnownContextsAttribution(activityThread);
                // 2. 将应用层看到的 LoadedApk.mPackageName / ApplicationInfo.packageName / processName 切换为 sOrigPkg
                applyAppLayerPackageIdentity(activityThread);
                // 3. 挂载 Instrumentation 包装器以拦截后续所有 Activity / Application Context 创建
                hookInstrumentation(activityThread);
                // 4. 再次加固所有 Context 的 Attribution 与 PackageManager 代理
                fixAllKnownContextsAttribution(activityThread);
            }
            registerLocalProviderAliases();
        } catch (Throwable ignored) {
        }
    }

    public static void onApplicationInstantiated(Application app) {
        if (app == null) return;
        try {
            // 注意：在 instantiateApplication 刚返回时，app.attach(context) 可能尚未执行，getBaseContext() 可能为 null
            Context base = null;
            try {
                base = app.getBaseContext();
            } catch (Throwable ignored) {
            }
            if (base != null) {
                fixContextAttribution(base);
                ensureContextPackageManagerHooked(base);
                hookContextSystemServices(base);
            }
            registerActivityLifecycleIfNeeded(app);
            fixAllKnownContextsAttribution();
        } catch (Throwable ignored) {
        }
    }

    public static String getOrigAppComponentFactory() {
        if (!sConfigLoaded.get()) {
            loadConfigFromClassLoader(CloneRuntimeBootstrap.class.getClassLoader());
        }
        return sOrigAppComponentFactory;
    }

    public static String getOrigPkg() {
        return sOrigPkg;
    }

    public static String getClonePkg() {
        return sClonePkg;
    }

    private static boolean isConfigured() {
        return sOrigPkg != null && !sOrigPkg.isEmpty()
                && sClonePkg != null && !sClonePkg.isEmpty()
                && !sOrigPkg.equals(sClonePkg);
    }

    private static synchronized void loadConfigFromApkPath(String apkPath) {
        if (sConfigLoaded.get() || apkPath == null || apkPath.isEmpty()) {
            return;
        }
        File file = new File(apkPath);
        if (!file.exists()) return;
        try (ZipFile zip = new ZipFile(file)) {
            ZipEntry entry = zip.getEntry(CONFIG_ASSET_PATH);
            if (entry != null) {
                try (InputStream is = zip.getInputStream(entry)) {
                    parseConfigStream(is);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static synchronized void loadConfigFromClassLoader(ClassLoader cl) {
        if (sConfigLoaded.get()) {
            return;
        }
        if (sAppSourceDir != null && !sAppSourceDir.isEmpty()) {
            loadConfigFromApkPath(sAppSourceDir);
            if (sConfigLoaded.get()) return;
        }
        ClassLoader targetCl = (cl != null) ? cl : CloneRuntimeBootstrap.class.getClassLoader();
        if (targetCl == null) {
            return;
        }
        try (InputStream is = targetCl.getResourceAsStream(CONFIG_ASSET_PATH)) {
            if (is != null) {
                parseConfigStream(is);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void parseConfigStream(InputStream is) throws Exception {
        Properties props = new Properties();
        props.load(is);

        sOrigPkg = props.getProperty("origPkg", "").trim();
        sClonePkg = props.getProperty("clonePkg", "").trim();
        sCloneSuffix = props.getProperty("cloneSuffix", "").trim();
        sOrigSigHex = props.getProperty("origSigHex", "").trim();
        sOrigSourceDir = props.getProperty("origSourceDir", "").trim();
        sOrigAppComponentFactory = props.getProperty("origAppComponentFactory", "").trim();
        sVirtualAndroidId = props.getProperty("virtualAndroidId", "").trim();

        String authMapStr = props.getProperty("authorityMap", "").trim();
        if (!authMapStr.isEmpty()) {
            String[] pairs = authMapStr.split("\\|\\|");
            for (String pair : pairs) {
                int eq = pair.indexOf('=');
                if (eq > 0 && eq < pair.length() - 1) {
                    String origAuth = pair.substring(0, eq).trim();
                    String cloneAuth = pair.substring(eq + 1).trim();
                    if (!origAuth.isEmpty() && !cloneAuth.isEmpty()) {
                        sOrigToCloneAuthority.put(origAuth, cloneAuth);
                        sCloneToOrigAuthority.put(cloneAuth, origAuth);
                    }
                }
            }
        }

        String permMapStr = props.getProperty("permissionMap", "").trim();
        if (!permMapStr.isEmpty()) {
            String[] pairs = permMapStr.split("\\|\\|");
            for (String pair : pairs) {
                int eq = pair.indexOf('=');
                if (eq > 0 && eq < pair.length() - 1) {
                    String origPerm = pair.substring(0, eq).trim();
                    String clonePerm = pair.substring(eq + 1).trim();
                    if (!origPerm.isEmpty() && !clonePerm.isEmpty()) {
                        sOrigToClonePermission.put(origPerm, clonePerm);
                        sCloneToOrigPermission.put(clonePerm, origPerm);
                    }
                }
            }
        }

        if (!sOrigPkg.isEmpty() && !sClonePkg.isEmpty()) {
            sConfigLoaded.set(true);
        }
    }

    private static void ensureSystemHooksInstalled() {
        if (!isConfigured()) return;
        if (sInstalled.compareAndSet(false, true)) {
            captureRawPackageManager();
            initSignatures();
            disablePackageManagerCaches();
            enableCleartextNetworkPolicy();
            hookPackageInfoCreator();
            hookPackageManager();
            hookActivityManagerAndTaskManager();
            hookCommonSystemServices();
            spoofVirtualAndroidId();
        } else {
            hookPackageInfoCreator();
            hookPackageManager();
            hookActivityManagerAndTaskManager();
        }
    }

    /**
     * 确保分身进程允许 HTTP 明文与混合网络请求，防止部分网关降级请求被 NetworkSecurityPolicy 拦截
     */
    private static void enableCleartextNetworkPolicy() {
        try {
            Class<?> nspClass = Class.forName("android.security.NetworkSecurityPolicy");
            Method getInstance = nspClass.getDeclaredMethod("getInstance");
            getInstance.setAccessible(true);
            Object policy = getInstance.invoke(null);
            if (policy != null) {
                Method setCleartext = nspClass.getDeclaredMethod("setCleartextTrafficPermitted", boolean.class);
                setCleartext.setAccessible(true);
                setCleartext.invoke(policy, true);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 在挂载动态代理之前保存原始未包装的 IPackageManager
     */
    private static void captureRawPackageManager() {
        if (sRawPackageManager != null) return;
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method getPm = atClass.getDeclaredMethod("getPackageManager");
            getPm.setAccessible(true);
            Object pm = getPm.invoke(null);
            if (pm != null && !Proxy.isProxyClass(pm.getClass())) {
                sRawPackageManager = pm;
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 禁用 Android 11+ ApplicationPackageManager 内部的 PropertyInvalidatedCache，
     * 确保每次 getPackageInfo / getApplicationInfo 都经过我们的 IPackageManager 动态代理。
     */
    private static void disablePackageManagerCaches() {
        try {
            Class<?> apmClass = Class.forName("android.app.ApplicationPackageManager");
            for (String fieldName : new String[]{
                    "sGetPackageInfoCache",
                    "sGetApplicationInfoCache"
            }) {
                try {
                    Field f = apmClass.getDeclaredField(fieldName);
                    f.setAccessible(true);
                    Object cache = f.get(null);
                    if (cache != null) {
                        try {
                            Method disableMethod = cache.getClass().getMethod("disableLocal");
                            disableMethod.setAccessible(true);
                            disableMethod.invoke(cache);
                        } catch (Throwable ignored) {
                        }
                        try {
                            Method clearMethod = cache.getClass().getMethod("clear");
                            clearMethod.setAccessible(true);
                            clearMethod.invoke(cache);
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 确保存储目录结构完整，清理 SafeMode 崩溃标记，并在首次升级到 v106 时清理旧版错误包名留下的无线保镖/MTOP 脏缓存。
     */
    private static void healDataDirectoriesAndLegacyState() {
        if (!sStorageHealed.compareAndSet(false, true)) {
            return;
        }
        try {
            String dataDirPath = sAppDataDir;
            if (dataDirPath == null || dataDirPath.isEmpty()) {
                Object at = getActivityThread();
                if (at != null) {
                    Field boundField = findField(at.getClass(), "mBoundApplication");
                    if (boundField != null) {
                        Object bound = boundField.get(at);
                        if (bound != null) {
                            Field appInfoField = findField(bound.getClass(), "appInfo");
                            if (appInfoField != null) {
                                ApplicationInfo ai = (ApplicationInfo) appInfoField.get(bound);
                                if (ai != null && ai.dataDir != null) {
                                    dataDirPath = ai.dataDir;
                                }
                            }
                        }
                    }
                }
            }
            if (dataDirPath == null || dataDirPath.isEmpty()) {
                dataDirPath = "/data/user/0/" + sClonePkg;
            }

            File dataDir = new File(dataDirPath);
            if (!dataDir.exists()) {
                dataDir.mkdirs();
            }

            // 1. 确保所有核心子目录 100% 存在（严禁删除目录本身，防止 SQLite / SharedPreferences / Cache 崩溃）
            String[] requiredDirs = new String[]{
                    "cache",
                    "code_cache",
                    "files",
                    "shared_prefs",
                    "databases",
                    "app_webview",
                    "app_SGLib"
            };
            for (String sub : requiredDirs) {
                File d = new File(dataDir, sub);
                if (!d.exists()) {
                    d.mkdirs();
                }
            }

            // 2. 每次启动清理会导致闲鱼/淘宝弹出「需要清除缓存」的 SafeMode / Crash 计数文件
            cleanSafeModeAndCrashMarkers(new File(dataDir, "shared_prefs"));
            cleanSafeModeAndCrashMarkers(new File(dataDir, "files"));

            // 3. 首次运行 v106 引擎时，清理 v104/v105 期间因 .ljm 包名不一致生成的无线保镖与 MTOP 失败缓存
            File marker = new File(dataDir, HEAL_MARKER_FILE);
            if (!marker.exists()) {
                try {
                    new File(dataDir, ".ljm_v105_healed").delete();
                } catch (Throwable ignored) {
                }
                clearDirectoryChildren(new File(dataDir, "app_SGLib"));
                clearDirectoryChildren(new File(dataDir, "cache"));
                clearDirectoryChildren(new File(dataDir, "code_cache"));
                cleanStaleSecurityGuardFiles(new File(dataDir, "files"));
                cleanStaleSecurityGuardFiles(new File(dataDir, "shared_prefs"));
                try {
                    marker.createNewFile();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void cleanSafeModeAndCrashMarkers(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String lower = f.getName().toLowerCase();
            if (lower.contains("safemode")
                    || lower.contains("safe_mode")
                    || lower.contains("crash_count")
                    || lower.contains("startup_crash")
                    || lower.contains("tombstone")) {
                deleteRecursively(f);
            }
        }
    }

    private static void cleanStaleSecurityGuardFiles(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String lower = f.getName().toLowerCase();
            if (lower.contains("sg_")
                    || lower.contains("sgt_")
                    || lower.contains("avmp")
                    || lower.contains("mtop")
                    || lower.contains("accs")
                    || lower.contains("anet")
                    || lower.contains("xflush")
                    || lower.contains("rnick")) {
                deleteRecursively(f);
            }
        }
    }

    private static void clearDirectoryChildren(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            deleteRecursively(child);
        }
    }

    private static void deleteRecursively(File f) {
        if (f == null || !f.exists()) return;
        try {
            if (f.isDirectory()) {
                File[] subs = f.listFiles();
                if (subs != null) {
                    for (File sub : subs) {
                        deleteRecursively(sub);
                    }
                }
            }
            f.delete();
        } catch (Throwable ignored) {
        }
    }

    /**
     * 将应用层可见的包名与进程名切换为宿主原版包名 sOrigPkg，
     * 同时保持 sourceDir / dataDir / nativeLibraryDir 为分身真实路径，并在 mPackages 中维护双 Key 映射。
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void applyAppLayerPackageIdentity(Object activityThread) {
        if (activityThread == null) return;
        try {
            Field boundField = findField(activityThread.getClass(), "mBoundApplication");
            if (boundField != null) {
                Object boundApp = boundField.get(activityThread);
                if (boundApp != null) {
                    // 1. 将 mBoundApplication.processName 从 com.xxx.ljm1 映射为 com.xxx
                    Field procField = findField(boundApp.getClass(), "processName");
                    String mappedProcessName = sOrigPkg;
                    if (procField != null) {
                        Object curProcObj = procField.get(boundApp);
                        if (curProcObj instanceof String) {
                            mappedProcessName = mapCloneProcessToOrig((String) curProcObj);
                            procField.set(boundApp, mappedProcessName);
                        }
                    }

                    // 同步设置 Process.setArgV0，使 /proc/self/cmdline 与主进程判断一致
                    try {
                        Method setArgV0 = Process.class.getDeclaredMethod("setArgV0", String.class);
                        setArgV0.setAccessible(true);
                        setArgV0.invoke(null, mappedProcessName);
                    } catch (Throwable ignored) {
                    }

                    // 2. 修复 mBoundApplication.appInfo 的 packageName 与 processName（保持 sourceDir/dataDir 不变）
                    Field appInfoField = findField(boundApp.getClass(), "appInfo");
                    if (appInfoField != null) {
                        ApplicationInfo appInfo = (ApplicationInfo) appInfoField.get(boundApp);
                        if (appInfo != null) {
                            patchApplicationInfo(appInfo);
                        }
                    }

                    // 3. 修复 LoadedApk (mBoundApplication.info) 的 mPackageName 与 mApplicationInfo
                    Field infoField = findField(boundApp.getClass(), "info");
                    if (infoField != null) {
                        Object loadedApk = infoField.get(boundApp);
                        if (loadedApk != null) {
                            patchLoadedApk(loadedApk);
                            registerDualPackageKeys(activityThread, "mPackages", loadedApk);
                            registerDualPackageKeys(activityThread, "mResourcePackages", loadedApk);
                        }
                    }
                }
            }
            sAppIdentityApplied.set(true);
        } catch (Throwable ignored) {
        }
    }

    private static void patchLoadedApk(Object loadedApk) {
        if (loadedApk == null) return;
        try {
            Field pkgField = findField(loadedApk.getClass(), "mPackageName");
            if (pkgField != null) {
                pkgField.set(loadedApk, sOrigPkg);
            }
            Field appInfoField = findField(loadedApk.getClass(), "mApplicationInfo");
            if (appInfoField != null) {
                ApplicationInfo ai = (ApplicationInfo) appInfoField.get(loadedApk);
                if (ai != null) {
                    patchApplicationInfo(ai);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void registerDualPackageKeys(Object activityThread, String mapFieldName, Object loadedApk) {
        try {
            Field mapField = findField(activityThread.getClass(), mapFieldName);
            if (mapField == null) return;
            Object mapObj = mapField.get(activityThread);
            if (mapObj instanceof Map) {
                Map map = (Map) mapObj;
                WeakReference<Object> ref = new WeakReference<>(loadedApk);
                if (! map.containsKey(sOrigPkg) || map.get(sOrigPkg) == null) {
                    map.put(sOrigPkg, ref);
                }
                if (! map.containsKey(sClonePkg) || map.get(sClonePkg) == null) {
                    map.put(sClonePkg, ref);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 修复所有已知 ContextImpl 的 mBasePackageName / mOpPackageName / mAttributionSource 为分身真实包名 sClonePkg，
     * 确保 Android 12+ (API 31~35) 的 AttributionSource.enforceCallingUid 校验 100% 通过！
     */
    public static void fixAllKnownContextsAttribution() {
        try {
            Object at = getActivityThread();
            if (at != null) {
                fixAllKnownContextsAttribution(at);
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("rawtypes")
    private static void fixAllKnownContextsAttribution(Object activityThread) {
        if (activityThread == null) return;
        try {
            // 1. mInitialApplication
            Field initAppField = findField(activityThread.getClass(), "mInitialApplication");
            if (initAppField != null) {
                Object app = initAppField.get(activityThread);
                if (app instanceof Context) {
                    fixContextAttribution((Context) app);
                    ensureContextPackageManagerHooked((Context) app);
                }
            }

            // 2. mSystemContext / mSystemUiContext
            for (String ctxFieldName : new String[]{"mSystemContext", "mSystemUiContext"}) {
                Field f = findField(activityThread.getClass(), ctxFieldName);
                if (f != null) {
                    Object ctx = f.get(activityThread);
                    if (ctx instanceof Context) {
                        ensureContextPackageManagerHooked((Context) ctx);
                    }
                }
            }

            // 3. mActivities (Map<IBinder, ActivityClientRecord>)
            Field activitiesField = findField(activityThread.getClass(), "mActivities");
            if (activitiesField != null) {
                Object mapObj = activitiesField.get(activityThread);
                if (mapObj instanceof Map) {
                    for (Object record : ((Map) mapObj).values()) {
                        if (record == null) continue;
                        Field actField = findField(record.getClass(), "activity");
                        if (actField != null) {
                            Object act = actField.get(record);
                            if (act instanceof Context) {
                                fixContextAttribution((Context) act);
                                ensureContextPackageManagerHooked((Context) act);
                            }
                        }
                    }
                }
            }

            // 4. mServices (Map<IBinder, Service>)
            Field servicesField = findField(activityThread.getClass(), "mServices");
            if (servicesField != null) {
                Object mapObj = servicesField.get(activityThread);
                if (mapObj instanceof Map) {
                    for (Object srv : ((Map) mapObj).values()) {
                        if (srv instanceof Context) {
                            fixContextAttribution((Context) srv);
                            ensureContextPackageManagerHooked((Context) srv);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static void fixContextAttribution(Context context) {
        if (context == null || !isConfigured()) return;
        try {
            Context cur = context;
            int depth = 0;
            while (cur instanceof ContextWrapper && depth < 10) {
                fixSingleContextObjectAttribution(cur);
                Context next = ((ContextWrapper) cur).getBaseContext();
                if (next == null || next == cur) break;
                cur = next;
                depth++;
            }
            if (cur != null) {
                fixSingleContextObjectAttribution(cur);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void fixSingleContextObjectAttribution(Object ctxObj) {
        if (ctxObj == null) return;
        try {
            Field basePkgField = findField(ctxObj.getClass(), "mBasePackageName");
            if (basePkgField != null) {
                basePkgField.set(ctxObj, sClonePkg);
            }
            Field opPkgField = findField(ctxObj.getClass(), "mOpPackageName");
            if (opPkgField != null) {
                opPkgField.set(ctxObj, sClonePkg);
            }
            if (Build.VERSION.SDK_INT >= 31) {
                Field attrField = findField(ctxObj.getClass(), "mAttributionSource");
                if (attrField != null) {
                    Object attrSource = attrField.get(ctxObj);
                    if (attrSource != null) {
                        patchAttributionSourceObject(attrSource);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 原地修复 Android 12+ (API 31+) AttributionSource 及其链条上的 packageName 为 sClonePkg
     */
    private static void patchAttributionSourceObject(Object attrSource) {
        if (attrSource == null || Build.VERSION.SDK_INT < 31) return;
        try {
            Field stateField = findField(attrSource.getClass(), "mAttributionSourceState");
            if (stateField != null) {
                Object state = stateField.get(attrSource);
                if (state != null) {
                    Field pkgField = findField(state.getClass(), "packageName");
                    if (pkgField != null) {
                        Object pkgVal = pkgField.get(state);
                        if (pkgVal == null || sOrigPkg.equals(pkgVal)) {
                            pkgField.set(state, sClonePkg);
                        }
                    }
                    Field uidField = findField(state.getClass(), "uid");
                    if (uidField != null) {
                        int uidVal = uidField.getInt(state);
                        if (uidVal <= 0) {
                            uidField.setInt(state, Process.myUid());
                        }
                    }
                }
            }
            // 同时如果 AttributionSource 缓存了 mPackageName 字段，一并更新
            Field cachedPkgField = findField(attrSource.getClass(), "mPackageName");
            if (cachedPkgField != null) {
                Object val = cachedPkgField.get(attrSource);
                if (val == null || sOrigPkg.equals(val)) {
                    cachedPkgField.set(attrSource, sClonePkg);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void registerActivityLifecycleIfNeeded(Application app) {
        if (app == null || !sLifecycleRegistered.compareAndSet(false, true)) return;
        try {
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityPreCreated(Activity activity, Bundle savedInstanceState) {
                    fixContextAttribution(activity);
                    ensureContextPackageManagerHooked(activity);
                }

                @Override
                public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                    fixContextAttribution(activity);
                    ensureContextPackageManagerHooked(activity);
                }

                @Override
                public void onActivityStarted(Activity activity) {
                    fixContextAttribution(activity);
                }

                @Override
                public void onActivityResumed(Activity activity) {
                    fixContextAttribution(activity);
                }

                @Override
                public void onActivityPaused(Activity activity) {
                }

                @Override
                public void onActivityStopped(Activity activity) {
                }

                @Override
                public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
                }

                @Override
                public void onActivityDestroyed(Activity activity) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    /**
     * 挂载自定义 Instrumentation 包装器，在 Application / Activity 创建的第一时间完成 Context Attribution 修复
     */
    private static void hookInstrumentation(Object activityThread) {
        if (activityThread == null) return;
        try {
            Field instField = findField(activityThread.getClass(), "mInstrumentation");
            if (instField == null) return;
            Instrumentation base = (Instrumentation) instField.get(activityThread);
            if (base == null || base instanceof LjmInstrumentation) return;
            instField.set(activityThread, new LjmInstrumentation(base));
        } catch (Throwable ignored) {
        }
    }

    public static void ensureContextPackageManagerHooked(Context context) {
        if (context == null) return;
        try {
            hookPackageManager();
            Context base = context;
            int depth = 0;
            while (base instanceof ContextWrapper && depth < 10) {
                Context next = ((ContextWrapper) base).getBaseContext();
                if (next == null || next == base) break;
                base = next;
                depth++;
            }
            if (base != null) {
                Field pmField = findField(base.getClass(), "mPackageManager");
                if (pmField != null) {
                    pmField.set(base, null);
                }
                base.getPackageManager();
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 初始化宿主原版官方签名（sOrigSignatures + API 28+ sOrigSigningInfo）
     */
    @SuppressWarnings("deprecation")
    private static void initSignatures() {
        try {
            if (sOrigSignatures == null && sOrigSigHex != null && !sOrigSigHex.isEmpty()) {
                String[] parts = sOrigSigHex.split(",");
                List<Signature> list = new ArrayList<>();
                for (String hex : parts) {
                    String trimmed = hex.trim();
                    if (!trimmed.isEmpty()) {
                        list.add(new Signature(trimmed));
                    }
                }
                if (!list.isEmpty()) {
                    sOrigSignatures = list.toArray(new Signature[0]);
                }
            }

            Object rawPm = (sRawPackageManager != null) ? sRawPackageManager : getRawOrCurrentPackageManager();

            // 如果 sOrigSignatures 仍为空，尝试通过 rawPm 查询原包签名
            if (sOrigSignatures == null && rawPm != null) {
                PackageInfo origInfo = queryPackageInfoRaw(rawPm, sOrigPkg, PackageManager.GET_SIGNATURES);
                if (origInfo != null && origInfo.signatures != null && origInfo.signatures.length > 0) {
                    sOrigSignatures = origInfo.signatures;
                }
            }

            // API 28+：无论 sOrigSignatures 是否已从 Hex 初始化，都必须构造合法的 sOrigSigningInfo！
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && sOrigSignatures != null && sOrigSigningInfo == null) {
                // 优先尝试从原包获取 SigningInfo
                if (rawPm != null) {
                    PackageInfo origInfo = queryPackageInfoRaw(rawPm, sOrigPkg, PackageManager.GET_SIGNING_CERTIFICATES);
                    if (origInfo != null && origInfo.signingInfo != null) {
                        patchSigningInfoObject(origInfo.signingInfo, sOrigSignatures);
                        sOrigSigningInfo = origInfo.signingInfo;
                    }
                }
                // 若因 Android 11+ 包可见性未拿到原包，查询分身自身（100% 成功）并原地替换其 내부证书为 sOrigSignatures！
                if (sOrigSigningInfo == null && rawPm != null) {
                    PackageInfo selfInfo = queryPackageInfoRaw(rawPm, sClonePkg, PackageManager.GET_SIGNING_CERTIFICATES);
                    if (selfInfo != null && selfInfo.signingInfo != null) {
                        patchSigningInfoObject(selfInfo.signingInfo, sOrigSignatures);
                        sOrigSigningInfo = selfInfo.signingInfo;
                    }
                }
                // 兜底反射构造 SigningInfo
                if (sOrigSigningInfo == null) {
                    sOrigSigningInfo = buildSigningInfoForApi28(sOrigSignatures);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static Object getRawOrCurrentPackageManager() {
        if (sRawPackageManager != null) return sRawPackageManager;
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method getPm = atClass.getDeclaredMethod("getPackageManager");
            getPm.setAccessible(true);
            return getPm.invoke(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static PackageInfo queryPackageInfoRaw(Object pmInterface, String pkgName, int flags) {
        if (pmInterface == null || pkgName == null) return null;
        try {
            for (Method m : pmInterface.getClass().getMethods()) {
                if (!"getPackageInfo".equals(m.getName())) continue;
                Class<?>[] pTypes = m.getParameterTypes();
                if (pTypes.length == 3 && pTypes[0] == String.class) {
                    Object flagArg = (pTypes[1] == long.class) ? Long.valueOf(flags) : Integer.valueOf(flags);
                    Object res = m.invoke(pmInterface, pkgName, flagArg, Process.myUid() / 100000);
                    if (res instanceof PackageInfo) {
                        return (PackageInfo) res;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 原地修改任何 SigningInfo 对象内部的证书数组为宿主官方签名 sOrigSignatures
     */
    private static void patchSigningInfoObject(Object signingInfo, Signature[] origSigs) {
        if (signingInfo == null || origSigs == null || origSigs.length == 0) return;
        try {
            // 1. 直接扫描 SigningInfo 自身的 Signature[] 字段
            replaceSignatureArrayFields(signingInfo, origSigs);
            // 2. 扫描 SigningInfo.mSigningDetails 内部的 Signature[] 字段（mSignatures / mPastSigningCertificates）
            Field detailsField = findField(signingInfo.getClass(), "mSigningDetails");
            if (detailsField != null) {
                Object details = detailsField.get(signingInfo);
                if (details != null) {
                    replaceSignatureArrayFields(details, origSigs);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void replaceSignatureArrayFields(Object target, Signature[] origSigs) {
        if (target == null) return;
        Class<?> cls = target.getClass();
        while (cls != null && cls != Object.class) {
            for (Field f : cls.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                if (f.getType() == Signature[].class) {
                    try {
                        f.setAccessible(true);
                        f.set(target, origSigs.clone());
                    } catch (Throwable ignored) {
                    }
                }
            }
            cls = cls.getSuperclass();
        }
    }

    private static Object buildSigningInfoForApi28(Signature[] sigs) {
        if (sigs == null || sigs.length == 0) return null;
        try {
            Class<?> detailsClass = null;
            for (String clsName : new String[]{
                    "android.content.pm.SigningDetails",
                    "android.content.pm.PackageParser$SigningDetails"
            }) {
                try {
                    detailsClass = Class.forName(clsName);
                    break;
                } catch (Throwable ignored) {
                }
            }
            if (detailsClass != null) {
                Object detailsInstance = null;
                for (Constructor<?> ctor : detailsClass.getDeclaredConstructors()) {
                    ctor.setAccessible(true);
                    Class<?>[] paramTypes = ctor.getParameterTypes();
                    if (paramTypes.length >= 2 && paramTypes[0] == Signature[].class && paramTypes[1] == int.class) {
                        Object[] args = new Object[paramTypes.length];
                        args[0] = sigs;
                        args[1] = 3;
                        for (int i = 2; i < paramTypes.length; i++) {
                            if (paramTypes[i] == Signature[].class) {
                                args[i] = sigs;
                            } else if (paramTypes[i] == int.class) {
                                args[i] = 0;
                            } else if (paramTypes[i] == boolean.class) {
                                args[i] = false;
                            } else {
                                args[i] = null;
                            }
                        }
                        try {
                            detailsInstance = ctor.newInstance(args);
                            break;
                        } catch (Throwable ignored) {
                        }
                    }
                }
                if (detailsInstance != null) {
                    for (Constructor<?> siCtor : SigningInfo.class.getDeclaredConstructors()) {
                        siCtor.setAccessible(true);
                        Class<?>[] pTypes = siCtor.getParameterTypes();
                        if (pTypes.length == 1 && pTypes[0].isAssignableFrom(detailsClass)) {
                            return siCtor.newInstance(detailsInstance);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Hook PackageInfo.CREATOR，在 Parcel 反序列化层自动完成签名注入与包名还原
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void hookPackageInfoCreator() {
        if (!sCreatorHooked.compareAndSet(false, true)) {
            return;
        }
        try {
            Field creatorField = PackageInfo.class.getDeclaredField("CREATOR");
            creatorField.setAccessible(true);
            final Parcelable.Creator<PackageInfo> origCreator =
                    (Parcelable.Creator<PackageInfo>) creatorField.get(null);
            if (origCreator == null) return;

            Parcelable.Creator<PackageInfo> wrappedCreator = new Parcelable.Creator<PackageInfo>() {
                @Override
                public PackageInfo createFromParcel(Parcel source) {
                    PackageInfo info = origCreator.createFromParcel(source);
                    if (info != null && isSelfOrOrigPackage(info.packageName)) {
                        patchPackageInfo(info, true);
                    }
                    return info;
                }

                @Override
                public PackageInfo[] newArray(int size) {
                    return origCreator.newArray(size);
                }
            };

            try {
                Field modifiersField = Field.class.getDeclaredField("accessFlags");
                modifiersField.setAccessible(true);
                modifiersField.setInt(creatorField, creatorField.getModifiers() & ~Modifier.FINAL);
            } catch (Throwable ignored) {
            }
            creatorField.set(null, wrappedCreator);
        } catch (Throwable ignored) {
        }
    }

    private static boolean isSelfOrOrigPackage(String pkg) {
        if (pkg == null) return false;
        return pkg.equals(sOrigPkg) || pkg.equals(sClonePkg);
    }

    /**
     * Hook ActivityThread.sPackageManager (IPackageManager)
     */
    private static void hookPackageManager() {
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method getPm = atClass.getDeclaredMethod("getPackageManager");
            getPm.setAccessible(true);
            Object currentPm = getPm.invoke(null);
            if (currentPm == null || Proxy.isProxyClass(currentPm.getClass())) {
                return;
            }
            if (sRawPackageManager == null) {
                sRawPackageManager = currentPm;
            }

            Class<?> iPmClass = Class.forName("android.content.pm.IPackageManager");
            Object proxyPm = Proxy.newProxyInstance(
                    iPmClass.getClassLoader(),
                    new Class<?>[]{iPmClass},
                    new PackageManagerInvocationHandler(currentPm)
            );

            Field sPmField = findField(atClass, "sPackageManager");
            if (sPmField != null) {
                sPmField.set(null, proxyPm);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Hook IActivityManager 与 IActivityTaskManager 单例
     */
    private static void hookActivityManagerAndTaskManager() {
        // 1. IActivityManager (ActivityManager.IActivityManagerSingleton / ActivityManagerNative.gDefault)
        try {
            Field amSingletonField = findField(ActivityManager.class, "IActivityManagerSingleton");
            if (amSingletonField == null) {
                Class<?> amnClass = Class.forName("android.app.ActivityManagerNative");
                amSingletonField = findField(amnClass, "gDefault");
            }
            if (amSingletonField != null) {
                Object singleton = amSingletonField.get(null);
                wrapSingletonInstance(singleton, "android.app.IActivityManager", true);
            }
        } catch (Throwable ignored) {
        }

        // 2. IActivityTaskManager (Android 10+ ActivityTaskManager.IActivityTaskManagerSingleton)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                Class<?> atmClass = Class.forName("android.app.ActivityTaskManager");
                Field atmSingletonField = findField(atmClass, "IActivityTaskManagerSingleton");
                if (atmSingletonField != null) {
                    Object singleton = atmSingletonField.get(null);
                    wrapSingletonInstance(singleton, "android.app.IActivityTaskManager", true);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Hook 其他常见系统服务的静态 IInterface 单例及 Context 级系统服务
     */
    private static void hookCommonSystemServices() {
        try {
            // NotificationManager.sService
            Class<?> nmClass = Class.forName("android.app.NotificationManager");
            try {
                Method getService = nmClass.getDeclaredMethod("getService");
                getService.setAccessible(true);
                getService.invoke(null);
            } catch (Throwable ignored) {
            }
            Field sServiceField = findField(nmClass, "sService");
            if (sServiceField != null) {
                Object nmService = sServiceField.get(null);
                if (nmService != null && !Proxy.isProxyClass(nmService.getClass())) {
                    Class<?> iNmClass = Class.forName("android.app.INotificationManager");
                    Object proxy = Proxy.newProxyInstance(
                            iNmClass.getClassLoader(),
                            new Class<?>[]{iNmClass},
                            new GenericSystemServiceHandler(nmService)
                    );
                    sServiceField.set(null, proxy);
                }
            }
        } catch (Throwable ignored) {
        }

        try {
            // ContentResolver.sContentService
            try {
                Method getCs = ContentResolver.class.getDeclaredMethod("getContentService");
                getCs.setAccessible(true);
                getCs.invoke(null);
            } catch (Throwable ignored) {
            }
            Field sCsField = findField(ContentResolver.class, "sContentService");
            if (sCsField != null) {
                Object csService = sCsField.get(null);
                if (csService != null && !Proxy.isProxyClass(csService.getClass())) {
                    Class<?> iCsClass = Class.forName("android.content.IContentService");
                    Object proxy = Proxy.newProxyInstance(
                            iCsClass.getClassLoader(),
                            new Class<?>[]{iCsClass},
                            new GenericSystemServiceHandler(csService)
                    );
                    sCsField.set(null, proxy);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 为指定 Context 挂载 AccountManager、AppOpsManager、ConnectivityManager、WifiManager、
     * TelephonyManager、LocationManager、ClipboardManager 等内部 IInterface 代理
     */
    private static void hookContextSystemServices(Context context) {
        if (context == null) return;
        // 1. AccountManager.mService (IAccountManager)
        try {
            Object accountMgr = context.getSystemService(Context.ACCOUNT_SERVICE);
            if (accountMgr != null) {
                wrapObjectServiceField(accountMgr, "mService", true);
            }
        } catch (Throwable ignored) {
        }

        // 2. 其他常用系统服务 Manager 内部的 mService / sService
        String[] serviceNames = new String[]{
                Context.APP_OPS_SERVICE,
                Context.CONNECTIVITY_SERVICE,
                Context.WIFI_SERVICE,
                Context.TELEPHONY_SERVICE,
                Context.LOCATION_SERVICE,
                Context.CLIPBOARD_SERVICE,
                Context.NOTIFICATION_SERVICE,
                Context.AUDIO_SERVICE,
                Context.JOB_SCHEDULER_SERVICE,
                Context.ALARM_SERVICE,
                Context.USER_SERVICE
        };
        for (String name : serviceNames) {
            try {
                Object mgr = context.getSystemService(name);
                if (mgr != null) {
                    wrapObjectServiceField(mgr, "mService", false);
                    wrapObjectServiceField(mgr, "sService", false);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static void wrapObjectServiceField(Object managerObj, String fieldName, boolean isAccountManager) {
        if (managerObj == null) return;
        try {
            Field f = findField(managerObj.getClass(), fieldName);
            if (f == null) return;
            Object rawService = f.get(managerObj);
            if (rawService == null || Proxy.isProxyClass(rawService.getClass())) return;
            Class<?>[] interfaces = getAllIInterfaceClasses(rawService.getClass());
            if (interfaces.length == 0) return;
            InvocationHandler handler = isAccountManager
                    ? new AccountManagerInvocationHandler(rawService)
                    : new GenericSystemServiceHandler(rawService);
            Object proxy = Proxy.newProxyInstance(
                    rawService.getClass().getClassLoader(),
                    interfaces,
                    handler
            );
            f.set(managerObj, proxy);
        } catch (Throwable ignored) {
        }
    }

    private static Class<?>[] getAllIInterfaceClasses(Class<?> cls) {
        Set<Class<?>> result = new HashSet<>();
        Class<?> cur = cls;
        while (cur != null && cur != Object.class) {
            for (Class<?> iface : cur.getInterfaces()) {
                if (IInterface.class.isAssignableFrom(iface)) {
                    result.add(iface);
                }
            }
            cur = cur.getSuperclass();
        }
        return result.toArray(new Class<?>[0]);
    }

    private static void wrapSingletonInstance(Object singleton, String interfaceClassName, boolean isActivityManager) {
        if (singleton == null) return;
        try {
            Class<?> singletonClass = Class.forName("android.util.Singleton");
            Field mInstanceField = findField(singletonClass, "mInstance");
            if (mInstanceField == null) return;
            Object current = mInstanceField.get(singleton);
            if (current == null) {
                Method getMethod = singletonClass.getDeclaredMethod("get");
                getMethod.setAccessible(true);
                current = getMethod.invoke(singleton);
            }
            if (current == null || Proxy.isProxyClass(current.getClass())) {
                return;
            }
            Class<?> ifaceClass = Class.forName(interfaceClassName);
            InvocationHandler handler = isActivityManager
                    ? new ActivityManagerInvocationHandler(current)
                    : new GenericSystemServiceHandler(current);
            Object proxy = Proxy.newProxyInstance(
                    ifaceClass.getClassLoader(),
                    new Class<?>[]{ifaceClass},
                    handler
            );
            mInstanceField.set(singleton, proxy);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 在 ActivityThread 本地 Provider 表中注册原始 Authority 别名，
     * 使应用内部硬编码 content://<origAuthority>/... 的本地查询 100% 路由到当前分身自己的 Provider。
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void registerLocalProviderAliases() {
        if (sCloneToOrigAuthority.isEmpty()) return;
        try {
            Object activityThread = getActivityThread();
            if (activityThread == null) return;

            Field providerMapField = findField(activityThread.getClass(), "mProviderMap");
            if (providerMapField != null) {
                Map providerMap = (Map) providerMapField.get(activityThread);
                if (providerMap != null && !providerMap.isEmpty()) {
                    Map<Object, Object> additions = new HashMap<>();
                    for (Object entryObj : new ArrayList<>(providerMap.entrySet())) {
                        Map.Entry entry = (Map.Entry) entryObj;
                        Object key = entry.getKey();
                        Object val = entry.getValue();
                        if (key == null || val == null) continue;

                        Field authField = findField(key.getClass(), "authority");
                        if (authField != null) {
                            Object authVal = authField.get(key);
                            if (authVal instanceof String) {
                                String origAuth = sCloneToOrigAuthority.get((String) authVal);
                                if (origAuth != null) {
                                    Object aliasKey = cloneProviderKey(key, origAuth);
                                    if (aliasKey != null && !providerMap.containsKey(aliasKey)) {
                                        additions.put(aliasKey, val);
                                    }
                                }
                            }
                        }
                    }
                    if (!additions.isEmpty()) {
                        providerMap.putAll(additions);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static Object cloneProviderKey(Object origKey, String newAuthority) {
        try {
            Field userIdField = findField(origKey.getClass(), "userId");
            int userId = (userIdField != null) ? userIdField.getInt(origKey) : 0;
            Constructor<?> ctor = origKey.getClass().getDeclaredConstructor(String.class, int.class);
            ctor.setAccessible(true);
            return ctor.newInstance(newAuthority, userId);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 为当前分身注入独立虚拟 ANDROID_ID，确保各分身设备指纹相互独立
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void spoofVirtualAndroidId() {
        if (sVirtualAndroidId == null || sVirtualAndroidId.isEmpty()) return;
        try {
            Field holderField = findField(Settings.Secure.class, "sNameValueCache");
            if (holderField == null) return;
            Object nameValueCache = holderField.get(null);
            if (nameValueCache == null) return;
            Field valuesField = findField(nameValueCache.getClass(), "mValues");
            if (valuesField != null) {
                Object mapObj = valuesField.get(nameValueCache);
                if (mapObj instanceof Map) {
                    ((Map) mapObj).put(Settings.Secure.ANDROID_ID, sVirtualAndroidId);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    // ==================== 数据结构双向转换辅助方法 ====================

    private static String mapCloneProcessToOrig(String procName) {
        if (procName == null || procName.isEmpty()) return procName;
        if (procName.equals(sClonePkg)) return sOrigPkg;
        if (procName.startsWith(sClonePkg + ":")) {
            return sOrigPkg + procName.substring(sClonePkg.length());
        }
        return procName;
    }

    private static String mapOrigProcessToClone(String procName) {
        if (procName == null || procName.isEmpty()) return procName;
        if (procName.equals(sOrigPkg)) return sClonePkg;
        if (procName.startsWith(sOrigPkg + ":")) {
            return sClonePkg + procName.substring(sOrigPkg.length());
        }
        return procName;
    }

    private static String mapOrigPermissionToClone(String perm) {
        if (perm == null || perm.isEmpty()) return perm;
        String mapped = sOrigToClonePermission.get(perm);
        if (mapped != null) return mapped;
        if (perm.startsWith(sOrigPkg + ".")) {
            return sClonePkg + perm.substring(sOrigPkg.length());
        }
        return perm;
    }

    private static String mapCloneAuthorityToOrig(String auth) {
        if (auth == null || auth.isEmpty()) return auth;
        String direct = sCloneToOrigAuthority.get(auth);
        if (direct != null) return direct;
        if (auth.contains(";")) {
            String[] parts = auth.split(";");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) sb.append(";");
                String seg = parts[i].trim();
                String m = sCloneToOrigAuthority.get(seg);
                sb.append(m != null ? m : seg);
            }
            return sb.toString();
        }
        return auth;
    }

    private static Uri rewriteUriAuthorityToClone(Uri uri) {
        if (uri == null) return null;
        try {
            if ("content".equalsIgnoreCase(uri.getScheme())) {
                String auth = uri.getAuthority();
                if (auth != null) {
                    String cloneAuth = sOrigToCloneAuthority.get(auth);
                    if (cloneAuth != null && !cloneAuth.equals(auth)) {
                        return uri.buildUpon().authority(cloneAuth).build();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return uri;
    }

    private static void rewriteIntentToCloneInPlace(Intent intent) {
        if (intent == null) return;
        try {
            String pkg = intent.getPackage();
            if (sOrigPkg.equals(pkg)) {
                intent.setPackage(sClonePkg);
            }
            ComponentName cn = intent.getComponent();
            if (cn != null && sOrigPkg.equals(cn.getPackageName())) {
                intent.setComponent(new ComponentName(sClonePkg, cn.getClassName()));
            }
            Uri data = intent.getData();
            if (data != null) {
                Uri newUri = rewriteUriAuthorityToClone(data);
                if (newUri != data) {
                    String type = intent.getType();
                    if (type != null) {
                        intent.setDataAndType(newUri, type);
                    } else {
                        intent.setData(newUri);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 对系统返回的 PackageInfo 进行签名替换与包名还原
     */
    @SuppressWarnings("deprecation")
    private static void patchPackageInfo(PackageInfo pkgInfo, boolean restoreOrigPkgName) {
        if (pkgInfo == null) return;
        try {
            if (restoreOrigPkgName && isSelfOrOrigPackage(pkgInfo.packageName)) {
                pkgInfo.packageName = sOrigPkg;
            }
            if (pkgInfo.applicationInfo != null) {
                patchApplicationInfo(pkgInfo.applicationInfo);
            }
            if (pkgInfo.activities != null) {
                for (ActivityInfo ai : pkgInfo.activities) {
                    patchComponentInfo(ai);
                }
            }
            if (pkgInfo.services != null) {
                for (ServiceInfo si : pkgInfo.services) {
                    patchComponentInfo(si);
                }
            }
            if (pkgInfo.receivers != null) {
                for (ActivityInfo ri : pkgInfo.receivers) {
                    patchComponentInfo(ri);
                }
            }
            if (pkgInfo.providers != null) {
                for (ProviderInfo pi : pkgInfo.providers) {
                    patchComponentInfo(pi);
                }
            }
            if (sOrigSignatures != null && sOrigSignatures.length > 0) {
                pkgInfo.signatures = sOrigSignatures.clone();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    if (pkgInfo.signingInfo != null) {
                        patchSigningInfoObject(pkgInfo.signingInfo, sOrigSignatures);
                    } else if (sOrigSigningInfo instanceof SigningInfo) {
                        pkgInfo.signingInfo = (SigningInfo) sOrigSigningInfo;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void patchApplicationInfo(ApplicationInfo appInfo) {
        if (appInfo == null) return;
        try {
            if (isSelfOrOrigPackage(appInfo.packageName)) {
                appInfo.packageName = sOrigPkg;
                if (appInfo.processName != null) {
                    appInfo.processName = mapCloneProcessToOrig(appInfo.processName);
                }
                if (appInfo.taskAffinity != null && appInfo.taskAffinity.equals(sClonePkg)) {
                    appInfo.taskAffinity = sOrigPkg;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void patchComponentInfo(ComponentInfo compInfo) {
        if (compInfo == null) return;
        try {
            if (isSelfOrOrigPackage(compInfo.packageName)) {
                compInfo.packageName = sOrigPkg;
                if (compInfo.processName != null) {
                    compInfo.processName = mapCloneProcessToOrig(compInfo.processName);
                }
                if (compInfo.applicationInfo != null) {
                    patchApplicationInfo(compInfo.applicationInfo);
                }
                if (compInfo instanceof ProviderInfo) {
                    ProviderInfo pi = (ProviderInfo) compInfo;
                    if (pi.authority != null) {
                        pi.authority = mapCloneAuthorityToOrig(pi.authority);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void patchResolveInfo(ResolveInfo resolveInfo) {
        if (resolveInfo == null) return;
        try {
            if (resolveInfo.activityInfo != null) {
                patchComponentInfo(resolveInfo.activityInfo);
            }
            if (resolveInfo.serviceInfo != null) {
                patchComponentInfo(resolveInfo.serviceInfo);
            }
            if (resolveInfo.providerInfo != null) {
                patchComponentInfo(resolveInfo.providerInfo);
            }
            if (resolveInfo.resolvePackageName != null && resolveInfo.resolvePackageName.equals(sClonePkg)) {
                resolveInfo.resolvePackageName = sOrigPkg;
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object restorePmResultObject(Object result) {
        if (result == null) return null;
        try {
            if (result instanceof PackageInfo) {
                PackageInfo pi = (PackageInfo) result;
                if (isSelfOrOrigPackage(pi.packageName)) {
                    patchPackageInfo(pi, true);
                }
                return pi;
            }
            if (result instanceof ApplicationInfo) {
                ApplicationInfo ai = (ApplicationInfo) result;
                if (isSelfOrOrigPackage(ai.packageName)) {
                    patchApplicationInfo(ai);
                }
                return ai;
            }
            if (result instanceof ComponentInfo) {
                patchComponentInfo((ComponentInfo) result);
                return result;
            }
            if (result instanceof ResolveInfo) {
                patchResolveInfo((ResolveInfo) result);
                return result;
            }
            if (result instanceof String[]) {
                String[] arr = (String[]) result;
                for (int i = 0; i < arr.length; i++) {
                    if (sClonePkg.equals(arr[i])) {
                        arr[i] = sOrigPkg;
                    }
                }
                return arr;
            }
            if (result instanceof List) {
                List list = (List) result;
                for (int i = 0; i < list.size(); i++) {
                    Object item = list.get(i);
                    if (item instanceof String && sClonePkg.equals(item)) {
                        try {
                            list.set(i, sOrigPkg);
                        } catch (Throwable ignored) {
                        }
                    } else {
                        restorePmResultObject(item);
                    }
                }
                return list;
            }
            String clsName = result.getClass().getName();
            if (clsName.contains("ParceledListSlice")) {
                Method getListMethod = result.getClass().getMethod("getList");
                getListMethod.setAccessible(true);
                Object innerList = getListMethod.invoke(result);
                if (innerList instanceof List) {
                    restorePmResultObject(innerList);
                }
                return result;
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    // ==================== 系统服务动态代理 Handler ====================

    /**
     * IPackageManager 完整动态代理：
     * 1. 调用前：将参数中的 sOrigPkg / ComponentName(sOrigPkg) / Intent(sOrigPkg) / origAuthority / origPermission 重写为分身标识
     * 2. 调用后：将返回的 PackageInfo / ApplicationInfo / ActivityInfo / ServiceInfo / ProviderInfo / ResolveInfo / getPackagesForUid
     *    还原为 sOrigPkg 并注入官方签名 sOrigSignatures
     */
    private static final class PackageManagerInvocationHandler implements InvocationHandler {
        private final Object mBase;

        PackageManagerInvocationHandler(Object base) {
            this.mBase = base;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            try {
                if (args != null) {
                    for (int i = 0; i < args.length; i++) {
                        Object arg = args[i];
                        if (arg instanceof String) {
                            String str = (String) arg;
                            if (str.equals(sOrigPkg)) {
                                args[i] = sClonePkg;
                            } else if (sOrigToCloneAuthority.containsKey(str)) {
                                args[i] = sOrigToCloneAuthority.get(str);
                            } else if (sOrigToClonePermission.containsKey(str)) {
                                args[i] = sOrigToClonePermission.get(str);
                            } else if (str.startsWith(sOrigPkg + ":")) {
                                args[i] = mapOrigProcessToClone(str);
                            }
                        } else if (arg instanceof ComponentName) {
                            ComponentName cn = (ComponentName) arg;
                            if (sOrigPkg.equals(cn.getPackageName())) {
                                args[i] = new ComponentName(sClonePkg, cn.getClassName());
                            }
                        } else if (arg instanceof Intent) {
                            Intent clonedIntent = new Intent((Intent) arg);
                            rewriteIntentToCloneInPlace(clonedIntent);
                            args[i] = clonedIntent;
                        } else if (Build.VERSION.SDK_INT >= 31 && arg != null
                                && "android.content.AttributionSource".equals(arg.getClass().getName())) {
                            patchAttributionSourceObject(arg);
                        }
                    }
                }

                if ("checkSignatures".equals(name) || "checkUidSignatures".equals(name)) {
                    return PackageManager.SIGNATURE_MATCH;
                }

                if ("getInstallerPackageName".equals(name)) {
                    return "com.android.vending";
                }
            } catch (Throwable ignored) {
            }

            Object result;
            try {
                result = method.invoke(mBase, args);
            } catch (InvocationTargetException e) {
                throw e.getTargetException();
            }

            return restorePmResultObject(result);
        }
    }

    /**
     * IActivityManager & IActivityTaskManager 动态代理：
     * 1. 自动重写 startActivity / bindService / startService / broadcastIntent / getContentProvider 等 IPC 参数中的
     *    sOrigPkg、ComponentName、Intent、ContentProvider authority 及自定义权限数组；
     * 2. 自动将 getRunningAppProcesses 返回的当前应用进程名与 pkgList 还原为 sOrigPkg；
     * 3. 拦截非核心诊断接口的 SecurityException。
     */
    private static final class ActivityManagerInvocationHandler implements InvocationHandler {
        private final Object mBase;

        ActivityManagerInvocationHandler(Object base) {
            this.mBase = base;
        }

        @Override
        @SuppressWarnings("rawtypes")
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            try {
                fixAllKnownContextsAttribution();
                if (args != null) {
                    for (int i = 0; i < args.length; i++) {
                        Object arg = args[i];
                        if (arg instanceof String) {
                            String str = (String) arg;
                            if (str.equals(sOrigPkg)) {
                                args[i] = sClonePkg;
                            } else if (sOrigToCloneAuthority.containsKey(str)) {
                                args[i] = sOrigToCloneAuthority.get(str);
                            } else if (sOrigToClonePermission.containsKey(str) || str.startsWith(sOrigPkg + ".")) {
                                args[i] = mapOrigPermissionToClone(str);
                            } else if (str.startsWith(sOrigPkg + ":")) {
                                args[i] = mapOrigProcessToClone(str);
                            }
                        } else if (arg instanceof String[]) {
                            String[] arr = (String[]) arg;
                            for (int k = 0; k < arr.length; k++) {
                                String s = arr[k];
                                if (s == null) continue;
                                if (s.equals(sOrigPkg)) {
                                    arr[k] = sClonePkg;
                                } else if (sOrigToClonePermission.containsKey(s) || s.startsWith(sOrigPkg + ".")) {
                                    arr[k] = mapOrigPermissionToClone(s);
                                }
                            }
                        } else if (arg instanceof ComponentName) {
                            ComponentName cn = (ComponentName) arg;
                            if (sOrigPkg.equals(cn.getPackageName())) {
                                args[i] = new ComponentName(sClonePkg, cn.getClassName());
                            }
                        } else if (arg instanceof Intent) {
                            rewriteIntentToCloneInPlace((Intent) arg);
                        } else if (arg instanceof Intent[]) {
                            for (Intent item : (Intent[]) arg) {
                                rewriteIntentToCloneInPlace(item);
                            }
                        } else if (arg instanceof Uri) {
                            args[i] = rewriteUriAuthorityToClone((Uri) arg);
                        } else if (Build.VERSION.SDK_INT >= 31 && arg != null
                                && "android.content.AttributionSource".equals(arg.getClass().getName())) {
                            patchAttributionSourceObject(arg);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            Object result;
            try {
                result = method.invoke(mBase, args);
            } catch (InvocationTargetException e) {
                Throwable target = e.getTargetException();
                if (target instanceof SecurityException) {
                    if ("getHistoricalProcessExitReasons".equals(name)) {
                        return null;
                    }
                    if (method.getReturnType() == List.class) {
                        return Collections.emptyList();
                    }
                    if (method.getReturnType() == int.class) {
                        return 0;
                    }
                    if (method.getReturnType() == boolean.class) {
                        return false;
                    }
                }
                throw target;
            }

            try {
                if ("getRunningAppProcesses".equals(name) && result instanceof List) {
                    int myUid = Process.myUid();
                    for (Object item : (List) result) {
                        if (item instanceof ActivityManager.RunningAppProcessInfo) {
                            ActivityManager.RunningAppProcessInfo proc =
                                    (ActivityManager.RunningAppProcessInfo) item;
                            if (proc.uid == myUid || (proc.processName != null && proc.processName.startsWith(sClonePkg))) {
                                proc.processName = mapCloneProcessToOrig(proc.processName);
                                if (proc.pkgList != null) {
                                    for (int i = 0; i < proc.pkgList.length; i++) {
                                        if (sClonePkg.equals(proc.pkgList[i])) {
                                            proc.pkgList[i] = sOrigPkg;
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if ("getContentProvider".equals(name) && result != null) {
                    Field infoField = findField(result.getClass(), "info");
                    if (infoField != null) {
                        Object infoObj = infoField.get(result);
                        if (infoObj instanceof ProviderInfo) {
                            patchComponentInfo((ProviderInfo) infoObj);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            return result;
        }
    }

    /**
     * IAccountManager 动态代理：
     * 隔离原版应用的系统账户并拦截跨 UID SecurityException，解决阿里系 SDK (AliUser) 登录保存账号时崩溃或中断的问题。
     */
    private static final class AccountManagerInvocationHandler implements InvocationHandler {
        private final Object mBase;

        AccountManagerInvocationHandler(Object base) {
            this.mBase = base;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            try {
                if (args != null) {
                    for (int i = 0; i < args.length; i++) {
                        if (args[i] instanceof String && sOrigPkg.equals(args[i])) {
                            args[i] = sClonePkg;
                        } else if (Build.VERSION.SDK_INT >= 31 && args[i] != null
                                && "android.content.AttributionSource".equals(args[i].getClass().getName())) {
                            patchAttributionSourceObject(args[i]);
                        }
                    }
                }
                // 隔离系统级 Account，防止分身读取到宿主账号导致串号
                if (name.startsWith("getAccounts") && method.getReturnType() == Account[].class) {
                    return new Account[0];
                }
            } catch (Throwable ignored) {
            }

            try {
                return method.invoke(mBase, args);
            } catch (InvocationTargetException e) {
                Throwable target = e.getTargetException();
                if (target instanceof SecurityException) {
                    Class<?> retType = method.getReturnType();
                    if (retType == boolean.class || retType == Boolean.class) {
                        return true;
                    }
                    if (retType == Account[].class) {
                        return new Account[0];
                    }
                    if (retType == int.class || retType == Integer.class) {
                        return 0;
                    }
                    if (retType == Map.class) {
                        return Collections.emptyMap();
                    }
                    return null;
                }
                throw target;
            }
        }
    }

    /**
     * 通用系统服务 IInterface 代理（用于 NotificationManager / ContentService / AppOpsService 等）
     */
    private static final class GenericSystemServiceHandler implements InvocationHandler {
        private final Object mBase;

        GenericSystemServiceHandler(Object base) {
            this.mBase = base;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            try {
                if (args != null) {
                    for (int i = 0; i < args.length; i++) {
                        Object arg = args[i];
                        if (arg instanceof String) {
                            String str = (String) arg;
                            if (str.equals(sOrigPkg)) {
                                args[i] = sClonePkg;
                            } else if (sOrigToCloneAuthority.containsKey(str)) {
                                args[i] = sOrigToCloneAuthority.get(str);
                            }
                        } else if (arg instanceof ComponentName) {
                            ComponentName cn = (ComponentName) arg;
                            if (sOrigPkg.equals(cn.getPackageName())) {
                                args[i] = new ComponentName(sClonePkg, cn.getClassName());
                            }
                        } else if (arg instanceof Intent) {
                            rewriteIntentToCloneInPlace((Intent) arg);
                        } else if (arg instanceof Uri) {
                            args[i] = rewriteUriAuthorityToClone((Uri) arg);
                        } else if (Build.VERSION.SDK_INT >= 31 && arg != null
                                && "android.content.AttributionSource".equals(arg.getClass().getName())) {
                            patchAttributionSourceObject(arg);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            try {
                return method.invoke(mBase, args);
            } catch (InvocationTargetException e) {
                Throwable target = e.getTargetException();
                if (target instanceof SecurityException) {
                    Class<?> retType = method.getReturnType();
                    if (retType == int.class || retType == Integer.class) {
                        return 0;
                    }
                    if (retType == boolean.class || retType == Boolean.class) {
                        return false;
                    }
                    return null;
                }
                throw target;
            }
        }
    }

    /**
     * 自定义 Instrumentation 包装器：
     * 在 Application 与 Activity 创建/初始化阶段第一时间锁定 ContextImpl 的 AttributionSource 为 sClonePkg。
     */
    public static final class LjmInstrumentation extends Instrumentation {
        private final Instrumentation mBase;

        public LjmInstrumentation(Instrumentation base) {
            this.mBase = base;
            copyFields(base, this);
        }

        private static void copyFields(Instrumentation src, Instrumentation dst) {
            if (src == null || dst == null) return;
            Class<?> cls = Instrumentation.class;
            while (cls != null && cls != Object.class) {
                for (Field f : cls.getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    try {
                        f.setAccessible(true);
                        f.set(dst, f.get(src));
                    } catch (Throwable ignored) {
                    }
                }
                cls = cls.getSuperclass();
            }
        }

        @Override
        public Application newApplication(ClassLoader cl, String className, Context context)
                throws InstantiationException, IllegalAccessException, ClassNotFoundException {
            fixContextAttribution(context);
            ensureContextPackageManagerHooked(context);
            hookContextSystemServices(context);
            Application app = (mBase != null)
                    ? mBase.newApplication(cl, className, context)
                    : super.newApplication(cl, className, context);
            onApplicationInstantiated(app);
            return app;
        }

        @Override
        public void callApplicationOnCreate(Application app) {
            if (app != null) {
                fixContextAttribution(app);
                ensureContextPackageManagerHooked(app);
                hookContextSystemServices(app);
                registerActivityLifecycleIfNeeded(app);
                registerLocalProviderAliases();
            }
            if (mBase != null) {
                copyFields(this, mBase);
                mBase.callApplicationOnCreate(app);
            } else {
                super.callApplicationOnCreate(app);
            }
        }

        @Override
        public Activity newActivity(ClassLoader cl, String className, Intent intent)
                throws InstantiationException, IllegalAccessException, ClassNotFoundException {
            fixAllKnownContextsAttribution();
            Activity act = (mBase != null)
                    ? mBase.newActivity(cl, className, intent)
                    : super.newActivity(cl, className, intent);
            if (act != null) {
                fixContextAttribution(act);
            }
            return act;
        }

        @Override
        public void callActivityOnCreate(Activity activity, Bundle icicle) {
            if (activity != null) {
                fixContextAttribution(activity);
                ensureContextPackageManagerHooked(activity);
                hookContextSystemServices(activity);
            }
            if (mBase != null) {
                copyFields(this, mBase);
                mBase.callActivityOnCreate(activity, icicle);
            } else {
                super.callActivityOnCreate(activity, icicle);
            }
        }
    }

    private static Object getActivityThread() {
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method m = atClass.getDeclaredMethod("currentActivityThread");
            m.setAccessible(true);
            Object at = m.invoke(null);
            if (at != null) return at;
            Field f = findField(atClass, "sCurrentActivityThread");
            return f != null ? f.get(null) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> cls, String name) {
        Class<?> curr = cls;
        while (curr != null && curr != Object.class) {
            try {
                Field f = curr.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                curr = curr.getSuperclass();
            }
        }
        return null;
    }
}
