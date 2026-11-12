package com.safematrix.cloner.runtime;

import android.accounts.Account;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.ServiceConnection;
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
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Looper;
import android.os.Message;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.PersistableBundle;
import android.os.Process;
import android.provider.Settings;
import android.view.Window;
import android.view.WindowManager;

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
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 灵境矩阵 · 独立分身运行时全链路伪装与自愈引擎 (v1.9.10)
 *
 * 核心设计（「对内原包名 sOrigPkg + 对外分身包名 sClonePkg」双视图零冲突架构）：
 * 1. 应用层视图（Context.getPackageName / ApplicationInfo.packageName / PackageInfo.packageName /
 *    Activity.getComponentName / Application.getProcessName / ActivityManager.getRunningAppProcesses / resources.arsc）：
 *    统一呈现为宿主原版包名 `sOrigPkg`（如 `com.taobao.idlefish`），使阿里无线保镖 (`libsgmain.so` + `yw_1222.jpg`)、
 *    MTOP 网关签名 (`x-sign` / `wua`)、Atlas/Nav 路由框架、腾讯安全组件及进程判断 100% 校验通过。
 * 2. 系统 IPC 视图（ContextImpl.mBasePackageName / mOpPackageName / mAttributionSource /
 *    mExternalCacheDirs / mExternalFilesDirs / IPackageManager / IActivityManager / IActivityTaskManager /
 *    IAccountManager / IAppOpsService / IStorageManager）：
 *    精准重写为分身真实包名 `sClonePkg`（如 `com.taobao.idlefish.ljm1`），绝不二次污染已带 `.ljm` 后缀的标识符，
 *    彻底解决启动页跳转被拦截、Scoped Storage 外部缓存目录权限拒绝、以及宿主与分身隐式 Intent 路由冲突问题。
 * 3. 官方签名注入与目录自愈：
 *    自动注入原版 X.509 签名证书 (`sOrigSignatures` & `sOrigSigningInfo`)，保留物理隔离沙盒目录结构并自动清除
 *    SafeMode 异常标记，彻底杜绝「需要清除缓存」弹窗与「手机网络不太顺畅」报错。
 */
public final class CloneRuntimeBootstrap {

    private static final String CONFIG_ASSET_PATH = "assets/ljm_clone_config.properties";
    private static final String HEAL_MARKER_FILE = ".ljm_v119_healed";
    private static final String IDLEFISH_PACKAGE = "com.taobao.idlefish";
    // ActivityManager.INTENT_SENDER_ACTIVITY (hidden SDK constant).
    private static final int INTENT_SENDER_ACTIVITY = 2;

    private static final AtomicBoolean sHiddenApiBypassed = new AtomicBoolean(false);
    private static final AtomicBoolean sEarlyInited = new AtomicBoolean(false);
    private static final AtomicBoolean sConfigLoaded = new AtomicBoolean(false);
    private static final AtomicBoolean sInstalled = new AtomicBoolean(false);
    private static final AtomicBoolean sStorageHealed = new AtomicBoolean(false);
    private static final AtomicBoolean sCreatorHooked = new AtomicBoolean(false);
    private static final AtomicBoolean sHandlerHooked = new AtomicBoolean(false);
    private static final AtomicBoolean sInstrumentationHooked = new AtomicBoolean(false);
    private static final Set<Application> sLifecycleRegisteredApps =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Application, Boolean>()));
    private static final Set<Context> sServiceHookedContexts =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Context, Boolean>()));
    private static final ConcurrentHashMap<String, Field> sFieldCache = new ConcurrentHashMap<>(256);
    private static final ConcurrentHashMap<String, Boolean> sImplicitIntentCache = new ConcurrentHashMap<>(64);
    private static final ConcurrentHashMap<String, IBinder> sHookedServiceBinders = new ConcurrentHashMap<>(16);
    private static final Set<ClassLoader> sSecurityHookedClassLoaders =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<ClassLoader, Boolean>()));
    private static volatile Object sCachedActivityThread = null;
    private static volatile Object sCachedLoadedApk = null;
    private static volatile Field sCachedLoadedApkPkgField = null;
    private static volatile Method sSetProviderAuthorities;
    private static volatile Field sNfcAdapterServiceField;

    private static final String HEALTH_SERVICE_PACKAGE = "com.sec.android.app.shealth";
    private static final String HEALTH_SERVICE_DESCRIPTOR = "com.samsung.android.sdk.healthdata.IHealth";

    private static volatile String sOrigPkg = "";
    private static volatile String sClonePkg = "";
    private static volatile String sCloneSuffix = "";
    private static volatile String sOrigSigHex = "";
    private static volatile String sOrigSourceDir = "";
    private static volatile String sReadableOrigApkPath = "";
    private static volatile String sOrigNativeLibDir = "";
    private static volatile String sOrigAppComponentFactory = "";
    private static volatile String sVirtualAndroidId = "";
    private static volatile String sAppDataDir = "";
    private static volatile String sDeviceProtectedDataDir = "";
    private static volatile String sAppSourceDir = "";

    private static volatile Signature[] sOrigSignatures = null;
    private static volatile Object sOrigSigningInfo = null;
    private static volatile Object sRawPackageManager = null;
    private static volatile Object sHookedPackageManager = null;
    private static volatile Object sPmStubProxyWithHookedBinder = null;

    private static final Map<String, String> sOrigToCloneAuthority = new HashMap<>();
    private static final Map<String, String> sCloneToOrigAuthority = new HashMap<>();
    private static final Map<String, String> sOrigToClonePermission = new HashMap<>();
    private static final Map<String, String> sCloneToOrigPermission = new HashMap<>();
    private static final Map<ProviderInfo, String> sProviderCloneAuthorityMap =
            Collections.synchronizedMap(new WeakHashMap<ProviderInfo, String>());
    private static final Set<ContentProvider> sBridgedProviders =
            Collections.newSetFromMap(new WeakHashMap<ContentProvider, Boolean>());
    private static final Set<Context> sKnownContexts =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Context, Boolean>()));

    private static final ThreadLocal<Boolean> sInIntentResolution = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    private CloneRuntimeBootstrap() {
    }

    private static final class HiddenApiStub {
        @SuppressWarnings("unused")
        public static Object stubA() {
            return null;
        }

        @SuppressWarnings("unused")
        public static Object stubB() {
            return null;
        }

        @SuppressWarnings("unused")
        public void stubInstance(String[] args) {
        }
    }

    /**
     * 安全豁免 Android 9 ~ 16+ (API 28 ~ 36+) 的 Hidden API 反射限制。
     * 1. Android 9 ~ 14 优先尝试元反射；
     * 2. Android 15 / 16 (API 35 / 36+) 当元反射被 ART 拦截时，通过白名单内的 sun.misc.Unsafe 与公开 API
     *    MethodHandles.lookup().unreflect 纯整数比对定位 ArtMethod 偏移并读取精确方法数（杜绝越界 SIGSEGV），
     *    调用 VMRuntime.setHiddenApiExemptions(new String[]{"L"}) 全量豁免。
     */
    private static void bypassHiddenApiRestrictions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        if (!sHiddenApiBypassed.compareAndSet(false, true)) return;
        try {
            Method forName = Class.class.getDeclaredMethod("forName", String.class);
            Method getDeclaredMethod = Class.class.getDeclaredMethod(
                    "getDeclaredMethod", String.class, Class[].class);
            Class<?> vmRuntimeClass = (Class<?>) forName.invoke(null, "dalvik.system.VMRuntime");
            Method getRuntime = (Method) getDeclaredMethod.invoke(
                    vmRuntimeClass, "getRuntime", new Class[0]);
            Method setExemptions = (Method) getDeclaredMethod.invoke(
                    vmRuntimeClass, "setHiddenApiExemptions", new Class[]{String[].class});
            getRuntime.setAccessible(true);
            setExemptions.setAccessible(true);
            Object vmRuntime = getRuntime.invoke(null);
            setExemptions.invoke(vmRuntime, new Object[]{new String[]{"L"}});
            return;
        } catch (Throwable ignored) {
        }

        try {
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            Field theUnsafeField = unsafeClass.getDeclaredField("theUnsafe");
            theUnsafeField.setAccessible(true);
            Object unsafe = theUnsafeField.get(null);
            if (unsafe == null) return;

            Method getLong = unsafeClass.getDeclaredMethod("getLong", Object.class, long.class);
            Method putLong = unsafeClass.getDeclaredMethod("putLong", Object.class, long.class, long.class);
            Method getIntAddr = unsafeClass.getDeclaredMethod("getInt", long.class);
            getLong.setAccessible(true);
            putLong.setAccessible(true);
            getIntAddr.setAccessible(true);

            Method mA = HiddenApiStub.class.getDeclaredMethod("stubA");
            Method mB = HiddenApiStub.class.getDeclaredMethod("stubB");
            Method mInst = HiddenApiStub.class.getDeclaredMethod("stubInstance", String[].class);
            mA.setAccessible(true);
            mB.setAccessible(true);
            mInst.setAccessible(true);

            Object lookup = java.lang.invoke.MethodHandles.lookup();
            Method unreflect = lookup.getClass().getDeclaredMethod("unreflect", Method.class);
            Object mhA = unreflect.invoke(lookup, mA);
            Object mhB = unreflect.invoke(lookup, mB);

            long artMethodOffset = -1;
            long addrA = 0;
            long addrB = 0;
            long artMethodSize = 0;

            for (long offM = 8; offM <= 64 && artMethodOffset == -1; offM += 4) {
                long candA = (Long) getLong.invoke(unsafe, mA, offM);
                long candB = (Long) getLong.invoke(unsafe, mB, offM);
                if (candA == 0 || candB == 0 || candA == candB) continue;
                long diff = Math.abs(candB - candA);
                if (diff < 16 || diff > 128) continue;
                for (long offMH = 8; offMH <= 64; offMH += 4) {
                    long mhCandA = (Long) getLong.invoke(unsafe, mhA, offMH);
                    long mhCandB = (Long) getLong.invoke(unsafe, mhB, offMH);
                    if (candA == mhCandA && candB == mhCandB) {
                        artMethodOffset = offM;
                        addrA = candA;
                        addrB = candB;
                        artMethodSize = diff;
                        break;
                    }
                }
            }
            if (artMethodOffset < 0 || artMethodSize <= 0) return;

            long addrInst = (Long) getLong.invoke(unsafe, mInst, artMethodOffset);
            long minStub = Math.min(addrA, addrB);
            long methodsOffset = -1;
            long headerBias = -1;
            for (long offC = 24; offC <= 160; offC += 4) {
                long ptr = (Long) getLong.invoke(unsafe, HiddenApiStub.class, offC);
                if (ptr != 0 && minStub > ptr && (minStub - ptr) < 8 * artMethodSize) {
                    int stubCount = (Integer) getIntAddr.invoke(unsafe, ptr);
                    if (stubCount >= 2 && stubCount <= 16) {
                        methodsOffset = offC;
                        headerBias = (minStub - ptr) % artMethodSize;
                        break;
                    }
                }
            }
            if (methodsOffset < 0 || headerBias < 0) return;

            Class<?> vmRuntimeClass = Class.forName("dalvik.system.VMRuntime");
            long vmMethodsPtr = (Long) getLong.invoke(unsafe, vmRuntimeClass, methodsOffset);
            if (vmMethodsPtr == 0) return;

            int vmMethodCount = (Integer) getIntAddr.invoke(unsafe, vmMethodsPtr);
            if (vmMethodCount <= 0 || vmMethodCount > 128) return;

            long getRuntimeAddr = 0;
            long setExemptionsAddr = 0;
            try {
                for (int i = 0; i < vmMethodCount; i++) {
                    long entryAddr = vmMethodsPtr + headerBias + (long) i * artMethodSize;
                    putLong.invoke(unsafe, mA, artMethodOffset, entryAddr);
                    String name = mA.getName();
                    if ("getRuntime".equals(name) && mA.getParameterTypes().length == 0) {
                        getRuntimeAddr = entryAddr;
                    } else if ("setHiddenApiExemptions".equals(name)
                            && mA.getParameterTypes().length == 1) {
                        setExemptionsAddr = entryAddr;
                    }
                    if (getRuntimeAddr != 0 && setExemptionsAddr != 0) {
                        break;
                    }
                }
                if (getRuntimeAddr != 0 && setExemptionsAddr != 0) {
                    putLong.invoke(unsafe, mA, artMethodOffset, getRuntimeAddr);
                    Object runtime = mA.invoke(null);
                    if (runtime != null) {
                        putLong.invoke(unsafe, mInst, artMethodOffset, setExemptionsAddr);
                        mInst.invoke(runtime, new Object[]{new String[]{"L"}});
                    }
                }
            } finally {
                putLong.invoke(unsafe, mA, artMethodOffset, addrA);
                putLong.invoke(unsafe, mB, artMethodOffset, addrB);
                if (addrInst != 0) {
                    putLong.invoke(unsafe, mInst, artMethodOffset, addrInst);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static void earlyInit() {
        bypassHiddenApiRestrictions();
        if (sEarlyInited.compareAndSet(false, true)) {
            try {
                loadConfigFromClassLoader(CloneRuntimeBootstrap.class.getClassLoader());
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 在 LoadedApk.makeApplicationInner 的第一步 (getClassLoader -> instantiateClassLoader) 触发。
     * 注意：此时 ContextImpl.createAppContext(mActivityThread, loadedApk) 尚未执行！
     * 保持 LoadedApk.mPackageName 为分身真实包名 sClonePkg，让系统原生创建出 AttributionSource=sClonePkg 的 appContext；
     * 但立即将 mBoundApplication.processName 与 /proc/self/cmdline (Process.setArgV0) 伪装为 sOrigPkg，
     * 确保任何类的静态代码块 <clinit> 判断当前是否为主进程时 100% 识别为主进程！
     */
    public static void onClassLoaderReady(ClassLoader cl, ApplicationInfo aInfo) {
        try {
            bypassHiddenApiRestrictions();
            if (aInfo != null) {
                if (aInfo.dataDir != null && !aInfo.dataDir.isEmpty()) {
                    sAppDataDir = aInfo.dataDir;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                        && aInfo.deviceProtectedDataDir != null
                        && !aInfo.deviceProtectedDataDir.isEmpty()) {
                    sDeviceProtectedDataDir = aInfo.deviceProtectedDataDir;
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
            ensureNativeLibraryDirs(cl, aInfo);
            ensureSystemHooksInstalled();
            healDataDirectoriesAndLegacyState();
            if (aInfo != null) {
                patchApplicationInfo(aInfo);
                patchApplicationInfoApkMetadata(aInfo);
            }
            Object activityThread = getActivityThread();
            if (activityThread != null) {
                spoofProcessNameEarly(activityThread);
                registerDualPackageKeysFromBoundApp(activityThread);
                installActivityThreadHandlerObserver(activityThread);
                fixAllKnownContextsAttribution(activityThread);
            }
            installAppSpecificSecurityHooks(cl);
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void ensureNativeLibraryDirs(ClassLoader cl, ApplicationInfo aInfo) {
        if (cl == null) return;
        try {
            Field pathListField = findField(cl.getClass(), "pathList");
            if (pathListField == null) return;
            Object pathList = pathListField.get(cl);
            if (pathList == null) return;

            Field nativeDirsField = findField(pathList.getClass(), "nativeLibraryDirectories");
            if (nativeDirsField != null) {
                Object dirsObj = nativeDirsField.get(pathList);
                if (dirsObj instanceof List) {
                    List<File> dirs = (List<File>) dirsObj;
                    if (aInfo != null && aInfo.nativeLibraryDir != null && !aInfo.nativeLibraryDir.isEmpty()) {
                        File cloneLibDir = new File(aInfo.nativeLibraryDir);
                        if (cloneLibDir.exists() && !dirs.contains(cloneLibDir)) {
                            dirs.add(0, cloneLibDir);
                        }
                    }
                    if (sOrigNativeLibDir != null && !sOrigNativeLibDir.isEmpty()) {
                        File origLibDir = new File(sOrigNativeLibDir);
                        if (origLibDir.exists() && origLibDir.canRead() && !dirs.contains(origLibDir)) {
                            dirs.add(origLibDir);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void spoofProcessNameEarly(Object activityThread) {
        if (activityThread == null) return;
        try {
            Field boundField = findField(activityThread.getClass(), "mBoundApplication");
            if (boundField != null) {
                Object boundApp = boundField.get(activityThread);
                if (boundApp != null) {
                    Field procField = findField(boundApp.getClass(), "processName");
                    String mappedProcessName = sOrigPkg;
                    if (procField != null) {
                        Object curProcObj = procField.get(boundApp);
                        if (curProcObj instanceof String) {
                            mappedProcessName = mapCloneProcessToOrig((String) curProcObj);
                            procField.set(boundApp, mappedProcessName);
                        }
                    }
                    try {
                        Method setArgV0 = Process.class.getDeclaredMethod("setArgV0", String.class);
                        setArgV0.setAccessible(true);
                        setArgV0.invoke(null, mappedProcessName);
                    } catch (Throwable ignored) {
                    }
                    Field appInfoField = findField(boundApp.getClass(), "appInfo");
                    if (appInfoField != null) {
                        ApplicationInfo appInfo = (ApplicationInfo) appInfoField.get(boundApp);
                        if (appInfo != null) {
                            patchApplicationInfo(appInfo);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static void ensureInstalled(ClassLoader cl) {
        try {
            bypassHiddenApiRestrictions();
            loadConfigFromClassLoader(cl);
            if (!isConfigured()) {
                return;
            }
            healDataDirectoriesAndLegacyState();
            ensureSystemHooksInstalled();
            Object activityThread = getActivityThread();
            if (activityThread != null) {
                fixAllKnownContextsAttribution(activityThread);
                applyAppLayerPackageIdentity(activityThread);
                installActivityThreadHandlerObserver(activityThread);
                fixAllKnownContextsAttribution(activityThread);
            }
            installAppSpecificSecurityHooks(cl);
        } catch (Throwable ignored) {
        }
    }

    public static void onBeforeApplicationInstantiate(ClassLoader cl) {
        installBeforeApplication(cl, null);
    }

    /**
     * 在 ContextImpl.createAppContext 刚刚完成、Application.attachBaseContext 尚未执行前触发。
     */
    public static void installBeforeApplication(ClassLoader cl, String appClassName) {
        try {
            ensureInstalled(cl);
            if (!isConfigured()) {
                return;
            }
            Object activityThread = getActivityThread();
            if (activityThread != null) {
                fixAllKnownContextsAttribution(activityThread);
                applyAppLayerPackageIdentity(activityThread);
                installActivityThreadHandlerObserver(activityThread);
                fixAllKnownContextsAttribution(activityThread);
            }
            registerLocalProviderAliases();
        } catch (Throwable ignored) {
        }
    }

    public static void onApplicationInstantiated(final Application app) {
        if (app == null) return;
        try {
            sKnownContexts.add(app);
            installAppSpecificSecurityHooks(app.getClassLoader());
            registerActivityLifecycleIfNeeded(app);
            Context base = null;
            try {
                base = app.getBaseContext();
            } catch (Throwable ignored) {
            }
            if (base != null) {
                sKnownContexts.add(base);
                fixContextAttribution(base);
                ensureContextPackageManagerHooked(base);
                hookContextSystemServices(base);
            }
            fixAllKnownContextsAttribution();
            // 由于 LjmAppComponentFactory.instantiateApplication 返回后 Instrumentation.newApplication 才会调用 app.attach(context)，
            // 等当前应用绑定消息（含 attachBaseContext / onCreate）结束后再检查 Instrumentation，
            // 让应用自己的启动框架先接管原生 Instrumentation。
            try {
                Looper mainLooper = Looper.getMainLooper();
                if (mainLooper != null) {
                    new Handler(mainLooper).postAtFrontOfQueue(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                installAppSpecificSecurityHooks(app.getClassLoader());
                                registerActivityLifecycleIfNeeded(app);
                                fixContextAttribution(app);
                                ensureContextPackageManagerHooked(app);
                                hookContextSystemServices(app);
                                fixAllKnownContextsAttribution();
                                registerLocalProviderAliases();
                                hookWindowSession();
                                installInstrumentationHook(getActivityThread());
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onBeforeComponentInstantiate(Intent intent) {
        try {
            Object at = getActivityThread();
            if (at != null) {
                setLoadedApkPackageName(at, sOrigPkg);
            }
            if (!sInstalled.get()) {
                ensureInstalled(CloneRuntimeBootstrap.class.getClassLoader());
            }
            if (intent != null) {
                restoreIntentToOrigInPlace(intent);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onBeforeActivityInstantiate(ClassLoader cl, String className, Intent intent) {
        try {
            Object at = getActivityThread();
            if (at != null) {
                // createBaseContextForActivity 已经执行完毕并生成了 AttributionSource(sClonePkg) 的 ContextImpl，
                // 立即在 Activity.<init> / Activity.attach / onCreate 之前将 LoadedApk.mPackageName 恢复为 sOrigPkg！
                setLoadedApkPackageName(at, sOrigPkg);
            }
            if (!sInstalled.get()) {
                ensureInstalled(cl);
            }
            hookWindowSession();
            hookSettingsProviderCaches();
            if (intent != null) {
                restoreIntentToOrigInPlace(intent);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onActivityInstantiated(final Activity activity, final Intent intent) {
        if (activity == null) return;
        try {
            Object at = getActivityThread();
            if (at != null) {
                setLoadedApkPackageName(at, sOrigPkg);
            }
            sKnownContexts.add(activity);
            if (intent != null) {
                restoreIntentToOrigInPlace(intent);
            }
            Application app = getCurrentApplication();
            if (app != null) {
                registerActivityLifecycleIfNeeded(app);
            }
            patchActivityIdentity(activity);
            try {
                Looper mainLooper = Looper.getMainLooper();
                if (mainLooper != null) {
                    new Handler(mainLooper).postAtFrontOfQueue(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                patchActivityIdentity(activity);
                                hookWindowSession();
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onServiceInstantiated(final android.app.Service service, final Intent intent) {
        if (service == null) return;
        try {
            Object at = getActivityThread();
            if (at != null) {
                setLoadedApkPackageName(at, sOrigPkg);
            }
            sKnownContexts.add(service);
            if (intent != null) {
                restoreIntentToOrigInPlace(intent);
            }
            fixContextAttribution(service);
            ensureContextPackageManagerHooked(service);
            hookContextSystemServices(service);
            try {
                Looper mainLooper = Looper.getMainLooper();
                if (mainLooper != null) {
                    new Handler(mainLooper).postAtFrontOfQueue(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                Object curAt = getActivityThread();
                                if (curAt != null) {
                                    setLoadedApkPackageName(curAt, sOrigPkg);
                                }
                                fixContextAttribution(service);
                                ensureContextPackageManagerHooked(service);
                                hookContextSystemServices(service);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onReceiverInstantiated(final android.content.BroadcastReceiver receiver, final Intent intent) {
        try {
            Object at = getActivityThread();
            if (at != null) {
                setLoadedApkPackageName(at, sOrigPkg);
            }
            if (intent != null) {
                restoreIntentToOrigInPlace(intent);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onBeforeProviderInstantiate(ClassLoader cl, String className) {
        try {
            ensureInstalled(cl);
            fixAllKnownContextsAttribution();
            registerLocalProviderAliases();
        } catch (Throwable ignored) {
        }
    }

    public static void onProviderInstantiated(String className) {
        try {
            earlyInit();
            fixAllKnownContextsAttribution();
            registerLocalProviderAliases();
        } catch (Throwable ignored) {
        }
    }

    public static void onProviderInstantiated(android.content.ContentProvider provider) {
        try {
            if (provider != null) {
                Context ctx = provider.getContext();
                if (ctx != null) {
                    fixContextAttribution(ctx);
                    ensureContextPackageManagerHooked(ctx);
                    hookContextSystemServices(ctx);
                }
            }
            fixAllKnownContextsAttribution();
            registerLocalProviderAliases();
        } catch (Throwable ignored) {
        }
    }

    public static String getOrigAppComponentFactoryName(ClassLoader cl) {
        if (!sConfigLoaded.get()) {
            loadConfigFromClassLoader(cl != null ? cl : CloneRuntimeBootstrap.class.getClassLoader());
        }
        return sOrigAppComponentFactory;
    }

    public static String getOrigAppComponentFactoryName() {
        return getOrigAppComponentFactory();
    }

    public static String getOrigAppComponentFactory() {
        if (!sConfigLoaded.get()) {
            loadConfigFromClassLoader(CloneRuntimeBootstrap.class.getClassLoader());
        }
        return sOrigAppComponentFactory;
    }

    public static String mapPackageForExternalStorage(String packageName) {
        if (packageName != null && isConfigured() && packageName.equals(sOrigPkg)) {
            return sClonePkg;
        }
        return packageName;
    }

    public static String getOrigPackageName() {
        return sOrigPkg;
    }

    public static String getClonePackageName() {
        return sClonePkg;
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
        sOrigNativeLibDir = props.getProperty("origNativeLibDir", "").trim();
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
            // 默认注册 Android 13/14+ 动态广播接收器权限映射
            String dynOrigPerm = sOrigPkg + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION";
            String dynClonePerm = sClonePkg + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION";
            if (!sOrigToClonePermission.containsKey(dynOrigPerm)) {
                sOrigToClonePermission.put(dynOrigPerm, dynClonePerm);
                sCloneToOrigPermission.put(dynClonePerm, dynOrigPerm);
            }
            sConfigLoaded.set(true);
        }
    }

    private static void ensureSystemHooksInstalled() {
        if (!isConfigured()) return;
        if (sInstalled.compareAndSet(false, true)) {
            cacheRuntimeIdentityMembers();
            resolveReadableOriginalApkPath();
            captureRawPackageManager();
            initSignatures();
            disablePackageManagerCaches();
            enableCleartextNetworkPolicy();
            hookEnvironmentUserEnvironment();
            hookPackageInfoCreator();
            hookPackageManager();
            linkProviderWaitAliases();
            hookActivityManagerAndTaskManager();
            hookCommonSystemServices();
            hookSettingsProviderCaches();
            hookWindowSession();
            spoofVirtualAndroidId();
        } else {
            hookEnvironmentUserEnvironment();
            hookPackageInfoCreator();
            hookPackageManager();
            hookActivityManagerAndTaskManager();
            hookCommonSystemServices();
            hookSettingsProviderCaches();
            hookWindowSession();
        }
    }

    private static void resolveReadableOriginalApkPath() {
        // 签名与渠道校验组件（如无线保镖、小红书 libtiny.so / PackerNg / VasDolly、Walle 等）
        // 会按 ApplicationInfo.sourceDir / getPackageCodePath() 读取 APK 本身，统一指向可读的原版 APK。
        if (sOrigSourceDir.isEmpty()) return;
        try {
            File original = new File(sOrigSourceDir);
            if (!sOrigSourceDir.equals(sAppSourceDir) && original.isFile() && original.canRead()) {
                sReadableOrigApkPath = sOrigSourceDir;
            }
        } catch (SecurityException ignored) {
        }
    }

    private static void cacheRuntimeIdentityMembers() {
        // 某些应用的 native SDK 会在启动中更新 Hidden API 豁免范围；在加载应用代码前缓存这些句柄。
        try {
            Class<?> context = Class.forName("android.app.ContextImpl");
            findField(context, "mBasePackageName");
            findField(context, "mOpPackageName");
            findField(context, "mContentResolver");
            if (Build.VERSION.SDK_INT >= 31) {
                findField(context, "mAttributionSource");
                Class<?> source = Class.forName("android.content.AttributionSource");
                findField(source, "mAttributionSourceState");
                findField(Class.forName("android.content.AttributionSourceState"), "packageName");
            }
        } catch (Throwable ignored) {
        }
        if (sOrigToCloneAuthority.isEmpty()) return;
        try {
            Class<?> record = Class.forName("android.app.ActivityThread$ProviderClientRecord");
            findField(record, "mLocalProvider");
            findField(record, "mNames");
            Class<?> key = Class.forName("android.app.ActivityThread$ProviderKey");
            findField(key, "authority");
            findField(key, "userId");
            Method method = ContentProvider.class.getDeclaredMethod("setAuthorities", String.class);
            method.setAccessible(true);
            sSetProviderAuthorities = method;
            findField(ContentProvider.class, "mTransport");
            findField(Class.forName("android.content.ContentProvider$Transport"), "mInterface");
        } catch (Throwable ignored) {
        }
    }

    /**
     * 替换 Environment.sCurrentUser 为 LjmUserEnvironment，
     * 解决 ContextImpl.getExternalFilesDir(String type) (type != null 时不走 mExternalFilesDirs 缓存，
     * 而是每次直接调用 Environment.buildExternalStorageAppFilesDirs(getPackageName()))
     * 因 getPackageName()==sOrigPkg 触发 Scoped Storage EACCES 并返回 null 导致启动页崩溃/卡死的问题！
     */
    private static void hookEnvironmentUserEnvironment() {
        try {
            Field userField = findField(Environment.class, "sCurrentUser");
            if (userField == null) return;
            Object curUser = userField.get(null);
            if (curUser instanceof LjmUserEnvironment) {
                return;
            }
            int userId = Process.myUid() / 100000;
            userField.set(null, new LjmUserEnvironment(userId));
        } catch (Throwable ignored) {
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
     * 确保存储目录结构完整，清理 SafeMode 崩溃标记，并在首次升级到 v107 时清理旧版残留的异常缓存。
     */
    private static void healDataDirectoriesAndLegacyState() {
        if (!sStorageHealed.compareAndSet(false, true)) {
            return;
        }
        try {
            String dataDirPath = sAppDataDir;
            String deDataDirPath = sDeviceProtectedDataDir;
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
                                if (ai != null) {
                                    if (ai.dataDir != null) {
                                        dataDirPath = ai.dataDir;
                                    }
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
                                            && ai.deviceProtectedDataDir != null) {
                                        deDataDirPath = ai.deviceProtectedDataDir;
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (dataDirPath == null || dataDirPath.isEmpty()) {
                dataDirPath = "/data/user/0/" + sClonePkg;
            }
            if (deDataDirPath == null || deDataDirPath.isEmpty()) {
                deDataDirPath = "/data/user_de/0/" + sClonePkg;
            }

            File dataDir = new File(dataDirPath);
            if (!dataDir.exists()) {
                dataDir.mkdirs();
            }

            // 1. 确保内部沙盒与 DeviceProtected 沙盒的所有核心子目录 100% 存在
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

            File deDataDir = new File(deDataDirPath);
            if (deDataDir.exists() || deDataDir.mkdirs()) {
                for (String sub : new String[]{"cache", "code_cache", "files", "shared_prefs", "databases"}) {
                    File d = new File(deDataDir, sub);
                    if (!d.exists()) {
                        d.mkdirs();
                    }
                }
                cleanSafeModeAndCrashMarkers(new File(deDataDir, "shared_prefs"));
                cleanSafeModeAndCrashMarkers(new File(deDataDir, "files"));
            }

            // 2. 预创建当前分身专属的外部存储沙盒目录 (/storage/emulated/0/Android/data/<sClonePkg>/...)
            ensureCloneExternalDirsCreated();

            // 3. 每次启动清理会导致闲鱼/淘宝弹出「需要清除缓存」的 SafeMode / Crash 计数文件
            cleanSafeModeAndCrashMarkers(new File(dataDir, "shared_prefs"));
            cleanSafeModeAndCrashMarkers(new File(dataDir, "files"));

            // 4. 首次运行当前引擎时，清理旧版留下的无线保镖与 MTOP 失败缓存
            File marker = new File(dataDir, HEAL_MARKER_FILE);
            if (!marker.exists()) {
                try {
                    new File(dataDir, ".ljm_v105_healed").delete();
                    new File(dataDir, ".ljm_v106_healed").delete();
                    new File(dataDir, ".ljm_v107_healed").delete();
                    new File(dataDir, ".ljm_v108_healed").delete();
                    new File(dataDir, ".ljm_v109_healed").delete();
                    new File(dataDir, ".ljm_v110_healed").delete();
                    new File(dataDir, ".ljm_v111_healed").delete();
                    new File(dataDir, ".ljm_v112_healed").delete();
                    new File(dataDir, ".ljm_v113_healed").delete();
                    new File(dataDir, ".ljm_v114_healed").delete();
                    new File(dataDir, ".ljm_v115_healed").delete();
                    new File(dataDir, ".ljm_v116_healed").delete();
                    new File(dataDir, ".ljm_v117_healed").delete();
                    new File(dataDir, ".ljm_v118_healed").delete();
                } catch (Throwable ignored) {
                }
                clearDirectoryChildren(new File(dataDir, "app_SGLib"));
                clearDirectoryChildren(new File(dataDir, "cache"));
                clearDirectoryChildren(new File(dataDir, "code_cache"));
                cleanStaleSecurityGuardFiles(new File(dataDir, "files"));
                cleanStaleSecurityGuardFiles(new File(dataDir, "shared_prefs"));
                if ("com.xingin.xhs".equals(sOrigPkg)) {
                    clearDirectoryChildren(new File(dataDir, "files"));
                    clearDirectoryChildren(new File(dataDir, "shared_prefs"));
                    clearDirectoryChildren(new File(dataDir, "databases"));
                }
                try {
                    marker.createNewFile();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void ensureCloneExternalDirsCreated() {
        try {
            File extRoot = Environment.getExternalStorageDirectory();
            if (extRoot != null) {
                File appExtRoot = new File(extRoot, "Android/data/" + sClonePkg);
                File extCache = new File(appExtRoot, "cache");
                File extFiles = new File(appExtRoot, "files");
                if (!extCache.exists()) extCache.mkdirs();
                if (!extFiles.exists()) extFiles.mkdirs();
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
                    || lower.contains("rnick")
                    || lower.contains("tiny")
                    || lower.contains("shield")
                    || lower.contains("xyasf")) {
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

    private static void registerDualPackageKeysFromBoundApp(Object activityThread) {
        if (activityThread == null) return;
        try {
            Field boundField = findField(activityThread.getClass(), "mBoundApplication");
            if (boundField != null) {
                Object boundApp = boundField.get(activityThread);
                if (boundApp != null) {
                    Field infoField = findField(boundApp.getClass(), "info");
                    if (infoField != null) {
                        Object loadedApk = infoField.get(boundApp);
                        if (loadedApk != null) {
                            registerDualPackageKeys(activityThread, "mPackages", loadedApk);
                            registerDualPackageKeys(activityThread, "mResourcePackages", loadedApk);
                        }
                    }
                }
            }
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

                    // 同步设置 Process.setArgV0，使 /proc/self/cmdline 与主进程判断 100% 一致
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
                            patchApplicationInfoApkMetadata(appInfo);
                        }
                    }

                    // 3. 修复 mBoundApplication.providers，确保 installProvider 使用 Application Context 并还原为原版 Authority
                    Field providersField = findField(boundApp.getClass(), "providers");
                    if (providersField != null) {
                        Object providersObj = providersField.get(boundApp);
                        if (providersObj instanceof List) {
                            for (Object item : (List) providersObj) {
                                if (item instanceof ProviderInfo) {
                                    ProviderInfo pi = (ProviderInfo) item;
                                    pi.packageName = sOrigPkg;
                                    patchProviderInfoForInstall(pi);
                                }
                            }
                        }
                    }

                    // 4. 修复 LoadedApk (mBoundApplication.info) 的 mPackageName 与 mApplicationInfo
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
        } catch (Throwable ignored) {
        }
    }

    /**
     * 为本地安装 ContentProvider 准备 ProviderInfo：
     * 保存原始分身 cloneAuthority 以便 publishContentProviders 时向 system_server 提交合法 Authority，
     * 同时将 pi.authority 还原为纯净的 origAuthority（不拼接分号，防止 FileProvider.attachInfo 解析失败）。
     */
    private static void patchProviderInfoForInstall(ProviderInfo pi) {
        if (pi == null) return;
        try {
            if (pi.applicationInfo != null) {
                patchApplicationInfo(pi.applicationInfo);
            }
            if (pi.processName != null) {
                pi.processName = mapCloneProcessToOrig(pi.processName);
            }
            if (pi.authority != null && !pi.authority.isEmpty()) {
                if (!sProviderCloneAuthorityMap.containsKey(pi)) {
                    sProviderCloneAuthorityMap.put(pi, pi.authority);
                }
                String origAuth = mapCloneAuthorityToOrig(pi.authority);
                if (origAuth != null && !origAuth.isEmpty()) {
                    pi.authority = origAuth;
                }
            }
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
                    if (ai.uid == Process.myUid() && isSelfOrOrigPackage(ai.packageName)
                            && !sReadableOrigApkPath.isEmpty() && !sReadableOrigApkPath.equals(ai.sourceDir)) {
                        // 类加载器和 mResDir 已指向分身；让 APK 文件校验同时从元数据和 getPackageCodePath() 读取原包。
                        patchApplicationInfoApkMetadata(ai);
                        ApplicationInfo view = new ApplicationInfo(ai);
                        patchApplicationInfoApkMetadata(view);
                        appInfoField.set(loadedApk, view);
                        Field appDirField = findField(loadedApk.getClass(), "mAppDir");
                        if (appDirField != null) appDirField.set(loadedApk, sReadableOrigApkPath);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static final Set<Object> sPatchedContextObjects =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<Object, Boolean>()));

    private static void setLoadedApkPackageName(Object activityThread, String pkgName) {
        if (activityThread == null || pkgName == null || pkgName.isEmpty()) return;
        try {
            Object loadedApk = sCachedLoadedApk;
            Field pkgField = sCachedLoadedApkPkgField;
            if (loadedApk != null && pkgField != null) {
                Object cur = pkgField.get(loadedApk);
                if (!pkgName.equals(cur)) {
                    pkgField.set(loadedApk, pkgName);
                }
                return;
            }
            Field boundField = findField(activityThread.getClass(), "mBoundApplication");
            if (boundField != null) {
                Object boundApp = boundField.get(activityThread);
                if (boundApp != null) {
                    Field infoField = findField(boundApp.getClass(), "info");
                    if (infoField != null) {
                        loadedApk = infoField.get(boundApp);
                        if (loadedApk != null) {
                            pkgField = findField(loadedApk.getClass(), "mPackageName");
                            if (pkgField != null) {
                                sCachedLoadedApk = loadedApk;
                                sCachedLoadedApkPkgField = pkgField;
                                pkgField.set(loadedApk, pkgName);
                            }
                        }
                    }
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
                if (!map.containsKey(sOrigPkg) || map.get(sOrigPkg) == null) {
                    map.put(sOrigPkg, ref);
                }
                if (!map.containsKey(sClonePkg) || map.get(sClonePkg) == null) {
                    map.put(sClonePkg, ref);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 修复所有已知 ContextImpl 的 mBasePackageName / mOpPackageName / mAttributionSource 及外部存储路径为 sClonePkg，
     * 确保 Android 8.0 ~ 15 的 UID / AppOps / AttributionSource / ScopedStorage 校验 100% 通过！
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
                if (app instanceof Application) {
                    registerActivityLifecycleIfNeeded((Application) app);
                }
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
                    for (Object record : new ArrayList<>(((Map) mapObj).values())) {
                        if (record == null) continue;
                        Field actField = findField(record.getClass(), "activity");
                        if (actField != null) {
                            Object act = actField.get(record);
                            if (act instanceof Activity) {
                                patchActivityIdentity((Activity) act);
                            } else if (act instanceof Context) {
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
                    for (Object srv : new ArrayList<>(((Map) mapObj).values())) {
                        if (srv instanceof Context) {
                            fixContextAttribution((Context) srv);
                            ensureContextPackageManagerHooked((Context) srv);
                        }
                    }
                }
            }

            // 5. mAllApplications (List<Application>)
            Field allAppsField = findField(activityThread.getClass(), "mAllApplications");
            if (allAppsField != null) {
                Object listObj = allAppsField.get(activityThread);
                if (listObj instanceof List) {
                    for (Object appObj : new ArrayList<>((List) listObj)) {
                        if (appObj instanceof Application) {
                            registerActivityLifecycleIfNeeded((Application) appObj);
                        }
                        if (appObj instanceof Context) {
                            fixContextAttribution((Context) appObj);
                            ensureContextPackageManagerHooked((Context) appObj);
                        }
                    }
                }
            }

            // 6. sKnownContexts
            List<Context> snapshot;
            synchronized (sKnownContexts) {
                snapshot = new ArrayList<>(sKnownContexts);
            }
            for (Context ctx : snapshot) {
                if (ctx == null) continue;
                fixContextAttribution(ctx);
                ensureContextPackageManagerHooked(ctx);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void fixContextAttribution(Context context) {
        if (context == null || !isConfigured()) return;
        try {
            sKnownContexts.add(context);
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
            Field opPkgField = findField(ctxObj.getClass(), "mOpPackageName");
            if (sPatchedContextObjects.contains(ctxObj)) {
                boolean baseOk = (basePkgField == null) || sClonePkg.equals(basePkgField.get(ctxObj));
                boolean opOk = (opPkgField == null) || sClonePkg.equals(opPkgField.get(ctxObj));
                if (baseOk && opOk) {
                    return;
                }
            }
            if (basePkgField != null) {
                Object curVal = basePkgField.get(ctxObj);
                if (!sClonePkg.equals(curVal)) {
                    basePkgField.set(ctxObj, sClonePkg);
                }
            }
            if (opPkgField != null) {
                Object curVal = opPkgField.get(ctxObj);
                if (!sClonePkg.equals(curVal)) {
                    opPkgField.set(ctxObj, sClonePkg);
                }
            }
            if (Build.VERSION.SDK_INT >= 31) {
                Field attrField = findField(ctxObj.getClass(), "mAttributionSource");
                if (attrField != null) {
                    Object attrSource = attrField.get(ctxObj);
                    if (attrSource != null) {
                        Object sanitized = sanitizeAttributionSource(attrSource);
                        if (sanitized != attrSource) {
                            attrField.set(ctxObj, sanitized);
                        }
                    }
                }
            }
            // 修复 ContextImpl.mContentResolver (ApplicationContentResolver) 父类 ContentResolver.mPackageName 为 sClonePkg，
            // 防止 Activity/Service Context 调用 ContentResolver.query/insert/call/registerContentObserver 时因 mPackageName=sOrigPkg 触发跨 UID SecurityException！
            Field crField = findField(ctxObj.getClass(), "mContentResolver");
            if (crField != null) {
                Object crObj = crField.get(ctxObj);
                if (crObj != null) {
                    Field crPkgField = findField(ContentResolver.class, "mPackageName");
                    if (crPkgField != null) {
                        Object curCrPkg = crPkgField.get(crObj);
                        if (!sClonePkg.equals(curCrPkg)) {
                            crPkgField.set(crObj, sClonePkg);
                        }
                    }
                }
            }
            // 将 ContextImpl 内部的外部存储缓存数组绑定到分身真实目录 (/storage/emulated/0/Android/data/<sClonePkg>/...)，
            // 防止 ContextImpl.getExternalCacheDir / getExternalFilesDir 因 getPackageName()==sOrigPkg 触发 Scoped Storage EACCES 或 SecurityException！
            if ("android.app.ContextImpl".equals(ctxObj.getClass().getName())) {
                fixContextImplExternalDirs(ctxObj);
            }
            sPatchedContextObjects.add(ctxObj);
        } catch (Throwable ignored) {
        }
    }

    private static void fixContextImplExternalDirs(Object contextImpl) {
        try {
            File extRoot = Environment.getExternalStorageDirectory();
            if (extRoot == null) return;

            File appExtRoot = new File(extRoot, "Android/data/" + sClonePkg);

            Field extCacheField = findField(contextImpl.getClass(), "mExternalCacheDirs");
            if (extCacheField != null) {
                File[] cur = (File[]) extCacheField.get(contextImpl);
                if (cur == null || cur.length == 0 || (cur[0] != null && !cur[0].getAbsolutePath().contains(sClonePkg))) {
                    File cacheDir = new File(appExtRoot, "cache");
                    if (!cacheDir.exists()) cacheDir.mkdirs();
                    extCacheField.set(contextImpl, new File[]{cacheDir});
                }
            }

            Field extFilesField = findField(contextImpl.getClass(), "mExternalFilesDirs");
            if (extFilesField != null) {
                File[] cur = (File[]) extFilesField.get(contextImpl);
                if (cur == null || cur.length == 0 || (cur[0] != null && !cur[0].getAbsolutePath().contains(sClonePkg))) {
                    File filesDir = new File(appExtRoot, "files");
                    if (!filesDir.exists()) filesDir.mkdirs();
                    extFilesField.set(contextImpl, new File[]{filesDir});
                }
            }

            Field obbField = findField(contextImpl.getClass(), "mObbDirs");
            if (obbField != null) {
                File[] cur = (File[]) obbField.get(contextImpl);
                if (cur == null || cur.length == 0 || (cur[0] != null && !cur[0].getAbsolutePath().contains(sClonePkg))) {
                    File obbDir = new File(extRoot, "Android/obb/" + sClonePkg);
                    obbField.set(contextImpl, new File[]{obbDir});
                }
            }

            Field mediaField = findField(contextImpl.getClass(), "mExternalMediaDirs");
            if (mediaField != null) {
                File[] cur = (File[]) mediaField.get(contextImpl);
                if (cur == null || cur.length == 0 || (cur[0] != null && !cur[0].getAbsolutePath().contains(sClonePkg))) {
                    File mediaDir = new File(extRoot, "Android/media/" + sClonePkg);
                    mediaField.set(contextImpl, new File[]{mediaDir});
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 统一修正 Activity 的 Context Attribution（对系统为 sClonePkg）与 ComponentName / ActivityInfo / Intent（对应用内部为 sOrigPkg）
     */
    public static void patchActivityIdentity(Activity activity) {
        if (activity == null || !isConfigured()) return;
        try {
            Object at = getActivityThread();
            if (at != null) {
                setLoadedApkPackageName(at, sOrigPkg);
            }
            fixContextAttribution(activity);
            ensureContextPackageManagerHooked(activity);
            hookContextSystemServices(activity);
            hookWindowSession();

            try {
                Window window = activity.getWindow();
                if (window != null) {
                    WindowManager.LayoutParams lp = window.getAttributes();
                    if (lp != null && !sClonePkg.equals(lp.packageName)) {
                        lp.packageName = sClonePkg;
                    }
                    Context winCtx = window.getContext();
                    if (winCtx != null) {
                        fixContextAttribution(winCtx);
                    }
                }
            } catch (Throwable ignored) {
            }

            try {
                Field wmField = findField(Activity.class, "mWindowManager");
                if (wmField != null) {
                    Object wm = wmField.get(activity);
                    if (wm != null) {
                        Field ctxField = findField(wm.getClass(), "mContext");
                        if (ctxField != null) {
                            Object wmCtx = ctxField.get(wm);
                            if (wmCtx instanceof Context) {
                                fixContextAttribution((Context) wmCtx);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            Field compField = findField(Activity.class, "mComponent");
            if (compField != null) {
                Object compObj = compField.get(activity);
                if (compObj instanceof ComponentName) {
                    ComponentName cn = (ComponentName) compObj;
                    if (sClonePkg.equals(cn.getPackageName())) {
                        compField.set(activity, new ComponentName(sOrigPkg, cn.getClassName()));
                    }
                }
            }

            Field aiField = findField(Activity.class, "mActivityInfo");
            if (aiField != null) {
                Object aiObj = aiField.get(activity);
                if (aiObj instanceof ActivityInfo) {
                    patchComponentInfo((ActivityInfo) aiObj);
                }
            }

            Intent intent = activity.getIntent();
            if (intent != null) {
                restoreIntentToOrigInPlace(intent);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 原地修复或通过公开 SDK API (AttributionSource.Builder) 重建 Android 12+ (API 31+) AttributionSource，
     * 100% 保证其 packageName 为 sClonePkg 且 uid 为 Process.myUid()。
     */
    private static Object sanitizeAttributionSource(Object attrSource) {
        if (attrSource == null || Build.VERSION.SDK_INT < 31 || !isConfigured()) {
            return attrSource;
        }
        try {
            patchAttributionSourceObject(attrSource);
            if (attrSource instanceof android.content.AttributionSource) {
                android.content.AttributionSource cur = (android.content.AttributionSource) attrSource;
                if (!sClonePkg.equals(cur.getPackageName())) {
                    android.content.AttributionSource.Builder builder =
                            new android.content.AttributionSource.Builder(Process.myUid())
                                    .setPackageName(sClonePkg)
                                    .setAttributionTag(cur.getAttributionTag());
                    if (cur.getNext() != null) {
                        Object nextSanitized = sanitizeAttributionSource(cur.getNext());
                        if (nextSanitized instanceof android.content.AttributionSource) {
                            builder.setNext((android.content.AttributionSource) nextSanitized);
                        }
                    }
                    return builder.build();
                }
            }
        } catch (Throwable ignored) {
        }
        return attrSource;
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
        if (app == null || !sLifecycleRegisteredApps.add(app)) return;
        try {
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityPreCreated(Activity activity, Bundle savedInstanceState) {
                    patchActivityIdentity(activity);
                }

                @Override
                public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                    patchActivityIdentity(activity);
                }

                @Override
                public void onActivityStarted(Activity activity) {
                    patchActivityIdentity(activity);
                }

                @Override
                public void onActivityResumed(Activity activity) {
                    patchActivityIdentity(activity);
                }

                @Override
                public void onActivityPrePaused(Activity activity) {
                    // 部分系统的 NFC 适配器会在服务重连后刷新静态 Binder。
                    hookCachedNfcService();
                }

                @Override
                public void onActivityPaused(Activity activity) {
                    hookCachedNfcService();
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
     * 安全挂载轻量级 LjmInstrumentation（仅当 mInstrumentation 仍为系统原生 Instrumentation.class 时挂载，
     * 若宿主已挂载 PanguInstrumentation 等自定义子类则保持其不变），
     * 确保即使加固壳在 attachBaseContext / onCreate 中动态替换 Application，
     * 每一个 Activity 在 onCreate / onStart / onResume 前后都能 100% 完成身份与窗口修复。
     */
    private static void installInstrumentationHook(Object activityThread) {
        if (activityThread == null) return;
        try {
            Field instField = findField(activityThread.getClass(), "mInstrumentation");
            if (instField == null) return;
            Object curInst = instField.get(activityThread);
            if (curInst == null || curInst instanceof LjmInstrumentation) return;
            if (curInst.getClass() == Instrumentation.class) {
                if (sInstrumentationHooked.compareAndSet(false, true)) {
                    LjmInstrumentation wrapped = new LjmInstrumentation((Instrumentation) curInst);
                    instField.set(activityThread, wrapped);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static final class LjmInstrumentation extends Instrumentation {
        LjmInstrumentation(Instrumentation base) {
            if (base != null) {
                Field[] fields = Instrumentation.class.getDeclaredFields();
                for (Field f : fields) {
                    if (Modifier.isStatic(f.getModifiers())) continue;
                    try {
                        f.setAccessible(true);
                        f.set(this, f.get(base));
                    } catch (Throwable ignored) {
                    }
                }
            }
        }

        @Override
        public Application newApplication(ClassLoader cl, String className, Context context)
                throws InstantiationException, IllegalAccessException, ClassNotFoundException {
            try {
                if (context != null) {
                    fixContextAttribution(context);
                    ensureContextPackageManagerHooked(context);
                    hookContextSystemServices(context);
                }
                Object at = getActivityThread();
                if (at != null) {
                    applyAppLayerPackageIdentity(at);
                    fixAllKnownContextsAttribution(at);
                }
            } catch (Throwable ignored) {
            }
            Application app = super.newApplication(cl, className, context);
            try {
                onApplicationInstantiated(app);
            } catch (Throwable ignored) {
            }
            return app;
        }

        @Override
        public void callApplicationOnCreate(Application app) {
            try {
                if (app != null) {
                    onApplicationInstantiated(app);
                    fixContextAttribution(app);
                    ensureContextPackageManagerHooked(app);
                    hookContextSystemServices(app);
                }
                fixAllKnownContextsAttribution();
                registerLocalProviderAliases();
            } catch (Throwable ignored) {
            }
            super.callApplicationOnCreate(app);
            try {
                fixAllKnownContextsAttribution();
                Application curApp = getCurrentApplication();
                if (curApp != null) {
                    registerActivityLifecycleIfNeeded(curApp);
                    fixContextAttribution(curApp);
                    ensureContextPackageManagerHooked(curApp);
                    hookContextSystemServices(curApp);
                }
                registerLocalProviderAliases();
                hookWindowSession();
            } catch (Throwable ignored) {
            }
        }

        @Override
        public Activity newActivity(ClassLoader cl, String className, Intent intent)
                throws InstantiationException, IllegalAccessException, ClassNotFoundException {
            try {
                onBeforeActivityInstantiate(cl, className, intent);
            } catch (Throwable ignored) {
            }
            Activity act = super.newActivity(cl, className, intent);
            try {
                onActivityInstantiated(act, intent);
            } catch (Throwable ignored) {
            }
            return act;
        }

        @Override
        public void callActivityOnCreate(Activity activity, Bundle icicle) {
            try {
                patchActivityIdentity(activity);
            } catch (Throwable ignored) {
            }
            super.callActivityOnCreate(activity, icicle);
            try {
                patchActivityIdentity(activity);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void callActivityOnCreate(Activity activity, Bundle icicle, PersistableBundle persistentState) {
            try {
                patchActivityIdentity(activity);
            } catch (Throwable ignored) {
            }
            super.callActivityOnCreate(activity, icicle, persistentState);
            try {
                patchActivityIdentity(activity);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void callActivityOnStart(Activity activity) {
            try {
                patchActivityIdentity(activity);
            } catch (Throwable ignored) {
            }
            super.callActivityOnStart(activity);
            try {
                patchActivityIdentity(activity);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void callActivityOnResume(Activity activity) {
            try {
                patchActivityIdentity(activity);
            } catch (Throwable ignored) {
            }
            super.callActivityOnResume(activity);
            try {
                patchActivityIdentity(activity);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * 为 ActivityThread.mH 挂载轻量无侵入观察器：
     * 1. 仅在真正处理 LaunchActivityItem 的微秒级窗口内将 LoadedApk.mPackageName 临时设为 sClonePkg（使 createBaseContextForActivity
     *    原生生成 AttributionSource(sClonePkg) 的 ContextImpl），并在紧随其后的 onBeforeActivityInstantiate 中立即恢复为 sOrigPkg！
     * 2. 对所有非 Launch 消息（如 ResumeActivityItem、Service 生命周期、BroadcastReceiver、动画帧等），全程保持 LoadedApk.mPackageName = sOrigPkg，
     *    彻底杜绝闲鱼/淘宝在 UserLoginActivity.onResume / XStateService / MTOP 并发签名线程中读到 .ljm 后缀包名导致「网络不通」！
     * 3. 自动将 BIND_SERVICE / SERVICE_ARGS / CREATE_SERVICE / RECEIVER / NewIntentItem 中的 Intent 与 ComponentInfo 还原为 sOrigPkg。
     */
    private static void installActivityThreadHandlerObserver(final Object activityThread) {
        if (activityThread == null || !sHandlerHooked.compareAndSet(false, true)) return;
        try {
            Field mHField = findField(activityThread.getClass(), "mH");
            if (mHField == null) return;
            Object handlerObj = mHField.get(activityThread);
            if (!(handlerObj instanceof Handler)) return;
            final Handler mH = (Handler) handlerObj;
            Field cbField = findField(Handler.class, "mCallback");
            if (cbField == null) return;
            final Handler.Callback origCb = (Handler.Callback) cbField.get(mH);
            cbField.set(mH, new Handler.Callback() {
                @Override
                public boolean handleMessage(Message msg) {
                    boolean isLaunch = false;
                    int what = (msg != null) ? msg.what : 0;
                    try {
                        isLaunch = inspectAndPrepareHandlerMessage(msg);
                        if (isLaunch) {
                            setLoadedApkPackageName(activityThread, sClonePkg);
                            hookWindowSession();
                            hookSettingsProviderCaches();
                        } else {
                            setLoadedApkPackageName(activityThread, sOrigPkg);
                        }
                    } catch (Throwable ignored) {
                    }
                    try {
                        if (origCb != null && origCb.handleMessage(msg)) {
                            return true;
                        }
                        mH.handleMessage(msg);
                        return true;
                    } finally {
                        try {
                            setLoadedApkPackageName(activityThread, sOrigPkg);
                            if (isLaunch || what == 113 || what == 114 || what == 115 || what == 121) {
                                fixAllKnownContextsAttribution(activityThread);
                                hookSettingsProviderCaches();
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("rawtypes")
    private static boolean inspectAndPrepareHandlerMessage(Message msg) {
        if (msg == null) return false;
        int what = msg.what;
        Object obj = msg.obj;
        if (what == 100) {
            return true;
        }
        if (what == 159 && obj != null) {
            boolean hasLaunch = false;
            for (String listFieldName : new String[]{"mTransactionItems", "mActivityCallbacks"}) {
                Field listField = findField(obj.getClass(), listFieldName);
                if (listField == null) continue;
                try {
                    Object itemsObj = listField.get(obj);
                    if (itemsObj instanceof List) {
                        List items = (List) itemsObj;
                        for (int i = 0; i < items.size(); i++) {
                            Object item = items.get(i);
                            if (item == null) continue;
                            String itemCls = item.getClass().getName();
                            if (itemCls.endsWith("LaunchActivityItem")) {
                                hasLaunch = true;
                            } else {
                                Field intentField = findField(item.getClass(), "mIntent");
                                if (intentField != null) {
                                    Object intentObj = intentField.get(item);
                                    if (intentObj instanceof Intent) {
                                        restoreIntentToOrigInPlace((Intent) intentObj);
                                    }
                                }
                                Field intentsField = findField(item.getClass(), "mIntents");
                                if (intentsField != null) {
                                    Object intentsObj = intentsField.get(item);
                                    if (intentsObj instanceof List) {
                                        List intentsList = (List) intentsObj;
                                        for (int k = 0; k < intentsList.size(); k++) {
                                            Object it = intentsList.get(k);
                                            if (it instanceof Intent) {
                                                restoreIntentToOrigInPlace((Intent) it);
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            return hasLaunch;
        }
        if ((what == 113 || what == 114 || what == 115 || what == 121 || what == 122) && obj != null) {
            try {
                Field intentField = findField(obj.getClass(), "intent");
                if (intentField != null) {
                    Object intentObj = intentField.get(obj);
                    if (intentObj instanceof Intent) {
                        restoreIntentToOrigInPlace((Intent) intentObj);
                    }
                }
                Field argsField = findField(obj.getClass(), "args");
                if (argsField != null) {
                    Object argsObj = argsField.get(obj);
                    if (argsObj instanceof Intent) {
                        restoreIntentToOrigInPlace((Intent) argsObj);
                    }
                }
                Field infoField = findField(obj.getClass(), "info");
                if (infoField != null) {
                    Object infoObj = infoField.get(obj);
                    if (infoObj instanceof ComponentInfo) {
                        patchComponentInfo((ComponentInfo) infoObj);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    /**
     * 无锁、零置空地确保 ContextImpl 内部的 ApplicationPackageManager 持有我们的 IPackageManager 动态代理，
     * 彻底杜绝多线程并发调用 context.getPackageManager() 时因置 null 导致的 NullPointerException。
     */
    public static void ensureContextPackageManagerHooked(Context context) {
        if (context == null) return;
        try {
            Object proxyPm = hookPackageManager();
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
                    Object apm = pmField.get(base);
                    if (apm != null && proxyPm != null) {
                        Field mPmField = findField(apm.getClass(), "mPM");
                        if (mPmField != null) {
                            Object curPm = mPmField.get(apm);
                            if (curPm != proxyPm) {
                                mPmField.set(apm, proxyPm);
                            }
                        }
                    }
                }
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
                if (rawPm != null) {
                    PackageInfo origInfo = queryPackageInfoRaw(rawPm, sOrigPkg, PackageManager.GET_SIGNING_CERTIFICATES);
                    if (origInfo != null && origInfo.signingInfo != null) {
                        patchSigningInfoObject(origInfo.signingInfo, sOrigSignatures);
                        sOrigSigningInfo = origInfo.signingInfo;
                    }
                }
                if (sOrigSigningInfo == null && rawPm != null) {
                    PackageInfo selfInfo = queryPackageInfoRaw(rawPm, sClonePkg, PackageManager.GET_SIGNING_CERTIFICATES);
                    if (selfInfo != null && selfInfo.signingInfo != null) {
                        patchSigningInfoObject(selfInfo.signingInfo, sOrigSignatures);
                        sOrigSigningInfo = selfInfo.signingInfo;
                    }
                }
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
                    Object flagArg;
                    if (pTypes[1] == long.class) {
                        flagArg = Long.valueOf(flags);
                    } else {
                        flagArg = Integer.valueOf(flags);
                    }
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
            replaceSignatureArrayFields(signingInfo, origSigs);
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

    private static boolean hasOriginalSigningCertificate(Signature[] signatures, byte[] certificate,
                                                         int inputType) {
        try {
            if (inputType != PackageManager.CERT_INPUT_RAW_X509
                    && inputType != PackageManager.CERT_INPUT_SHA256) return false;
            MessageDigest sha256 = inputType == PackageManager.CERT_INPUT_SHA256
                    ? MessageDigest.getInstance("SHA-256") : null;
            for (Signature signature : signatures) {
                byte[] encoded = signature.toByteArray();
                if (MessageDigest.isEqual(certificate, sha256 == null ? encoded : sha256.digest(encoded))) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static boolean isAlreadyClonePrefixed(String str) {
        if (str == null || sClonePkg == null || sClonePkg.isEmpty()) return false;
        return str.equals(sClonePkg)
                || str.startsWith(sClonePkg + ".")
                || str.startsWith(sClonePkg + ":")
                || (sCloneSuffix != null && !sCloneSuffix.isEmpty() && str.endsWith("." + sCloneSuffix));
    }

    /**
     * Hook ActivityThread.sPackageManager (IPackageManager)
     */
    private static Object hookPackageManager() {
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method getPm = atClass.getDeclaredMethod("getPackageManager");
            getPm.setAccessible(true);
            Object currentPm = getPm.invoke(null);
            if (currentPm == null) {
                return sHookedPackageManager;
            }
            if (Proxy.isProxyClass(currentPm.getClass())) {
                sHookedPackageManager = currentPm;
                return currentPm;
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
            sHookedPackageManager = proxyPm;

            Field sPmField = findField(atClass, "sPackageManager");
            if (sPmField != null) {
                sPmField.set(null, proxyPm);
            }
            return proxyPm;
        } catch (Throwable ignored) {
            return sHookedPackageManager;
        }
    }

    /**
     * Hook IActivityManager 与 IActivityTaskManager 单例
     */
    private static void hookActivityManagerAndTaskManager() {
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

        // 新版 StorageManager 的卷列表查询直接从 ServiceManager 取 mount Binder。
        // ConnectivityManager 也可能在 Service.onCreate 中使用尚未修正的 Context。
        hookServiceBinder("mount", "android.os.storage.IStorageManager");
        hookServiceBinder(Context.CONNECTIVITY_SERVICE, "android.net.IConnectivityManager");
        // Autofill 的异步 startSession 会校验 Activity 组件所属 UID。组件名不匹配时系统不回传结果，
        // 导致输入框在主线程等待 5 秒；仅在 Binder 边界转换组件名，保留应用侧的原包名视图。
        hookServiceBinder("autofill", "android.view.autofill.IAutoFillManager");
        // 桌面组件同时校验 callingPackage 和 Provider 的 ComponentName；NFC 校验 ReaderMode 的调用包。
        hookServiceBinder(Context.APPWIDGET_SERVICE, "com.android.internal.appwidget.IAppWidgetService");
        if (hookServiceBinder(Context.NFC_SERVICE, "android.nfc.INfcAdapter")) {
            try {
                sNfcAdapterServiceField = findField(Class.forName("android.nfc.NfcAdapter"), "sService");
                hookCachedNfcService();
            } catch (Throwable ignored) {
            }
        }

        // 兼容在挂钩之前已经缓存了 IStorageManager 的系统版本。
        try {
            Class<?> smClass = Class.forName("android.os.storage.StorageManager");
            Field sSmField = findField(smClass, "sStorageManager");
            if (sSmField != null) {
                Object smService = sSmField.get(null);
                if (smService != null && !Proxy.isProxyClass(smService.getClass())) {
                    sSmField.set(null, wrapPackageIdentityService(sSmField.getType(), smService));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void hookCachedNfcService() {
        Field field = sNfcAdapterServiceField;
        if (field == null) return;
        try {
            Object service = field.get(null);
            if (service != null && !Proxy.isProxyClass(service.getClass())) {
                field.set(null, wrapPackageIdentityService(field.getType(), service));
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static synchronized boolean hookServiceBinder(String serviceName, String descriptor) {
        try {
            Class<?> managerClass = Class.forName("android.os.ServiceManager");
            Field cacheField = findField(managerClass, "sCache");
            if (cacheField == null) return false;
            Map<String, IBinder> cache = (Map<String, IBinder>) cacheField.get(null);
            if (cache == null) return false;
            IBinder cached = sHookedServiceBinders.get(serviceName);
            if (cached != null && Proxy.isProxyClass(cached.getClass())
                    && Proxy.getInvocationHandler(cached) instanceof ServiceBinderHandler) {
                if (!(cache instanceof SanitizedServiceCacheMap)) {
                    cacheField.set(null, new SanitizedServiceCacheMap(cache));
                }
                return true;
            }

            Method getService = managerClass.getDeclaredMethod("getService", String.class);
            getService.setAccessible(true);
            IBinder binder = (IBinder) getService.invoke(null, serviceName);
            if (binder == null) return false;
            if (Proxy.isProxyClass(binder.getClass())
                    && Proxy.getInvocationHandler(binder) instanceof ServiceBinderHandler) {
                binder = ((ServiceBinderHandler) Proxy.getInvocationHandler(binder)).binder;
            }
            IBinder binderProxy = wrapServiceBinder(binder, descriptor, managerClass.getClassLoader());
            if (binderProxy == binder) return false;
            sHookedServiceBinders.put(serviceName, binderProxy);
            // 保持 ServiceManager.sCache 的底层键值对中仅存放真实 BinderProxy，防止安全 SDK 遍历 sCache.entrySet() 检出 $Proxy。
            SanitizedServiceCacheMap updatedCache = new SanitizedServiceCacheMap(cache);
            updatedCache.putRaw(serviceName, binder);
            cacheField.set(null, updatedCache);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 保持底层 HashMap 仅存储原生 BinderProxy（任何 entrySet / values / 反射遍历均 100% 为 android.os.BinderProxy），
     * 仅在系统框架类通过 ServiceManager.getService 获取目标服务时按需返回包装后的 IBinder。
     */
    private static final class SanitizedServiceCacheMap extends HashMap<String, IBinder> {
        SanitizedServiceCacheMap(Map<String, IBinder> source) {
            super();
            if (source != null) {
                for (Map.Entry<String, IBinder> entry : source.entrySet()) {
                    IBinder val = entry.getValue();
                    if (val != null && Proxy.isProxyClass(val.getClass())
                            && Proxy.getInvocationHandler(val) instanceof ServiceBinderHandler) {
                        val = ((ServiceBinderHandler) Proxy.getInvocationHandler(val)).binder;
                    }
                    if (val != null && !Proxy.isProxyClass(val.getClass())) {
                        super.put(entry.getKey(), val);
                    }
                }
            }
        }

        void putRaw(String key, IBinder rawBinder) {
            if (rawBinder != null && !Proxy.isProxyClass(rawBinder.getClass())) {
                super.put(key, rawBinder);
            }
        }

        @Override
        public IBinder get(Object key) {
            if (key instanceof String) {
                IBinder hooked = sHookedServiceBinders.get(key);
                if (hooked != null && isFrameworkServiceLookup()) {
                    return hooked;
                }
            }
            return super.get(key);
        }
    }

    private static boolean isFrameworkServiceLookup() {
        try {
            StackTraceElement[] stack = new Throwable().getStackTrace();
            int smIndex = -1;
            int limit = Math.min(stack.length, 10);
            for (int i = 1; i < limit; i++) {
                String cls = stack[i].getClassName();
                if ("android.os.ServiceManager".equals(cls)) {
                    smIndex = i;
                } else if (smIndex >= 0) {
                    if (cls == null || cls.startsWith("java.lang.reflect.")
                            || cls.startsWith("java.lang.invoke.")) {
                        return false;
                    }
                    return cls.startsWith("android.")
                            || cls.startsWith("com.android.")
                            || cls.startsWith("androidx.");
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static IBinder wrapServiceBinder(IBinder binder, String descriptor, ClassLoader loader)
            throws ReflectiveOperationException {
        Class<?> iface = Class.forName(descriptor, false, loader);
        Class<?> stub = Class.forName(descriptor + "$Stub", false, loader);
        Method asInterface = stub.getDeclaredMethod("asInterface", IBinder.class);
        asInterface.setAccessible(true);
        Object service = asInterface.invoke(null, binder);
        if (service == null) return binder;
        Object proxy = wrapPackageIdentityService(iface, service);
        return (IBinder) Proxy.newProxyInstance(IBinder.class.getClassLoader(),
                new Class<?>[]{IBinder.class}, new ServiceBinderHandler(binder, descriptor, proxy));
    }

    /** SDK 直连的服务不经过 ServiceManager。保留系统的原始连接记录，仅包装交给 SDK 的 Binder。 */
    private static void hookHealthServiceConnection(Object[] args) {
        Object connection = null;
        boolean healthTarget = false;
        for (Object arg : args) {
            if (arg instanceof Intent) {
                Intent intent = (Intent) arg;
                ComponentName component = intent.getComponent();
                healthTarget = HEALTH_SERVICE_PACKAGE.equals(component == null
                        ? intent.getPackage() : component.getPackageName());
            } else if (arg instanceof IInterface
                    && "android.app.LoadedApk$ServiceDispatcher$InnerConnection".equals(arg.getClass().getName())) {
                connection = arg;
            }
        }
        if (!healthTarget || connection == null) return;
        try {
            Field dispatcherField = findField(connection.getClass(), "mDispatcher");
            if (dispatcherField == null) return;
            Object ref = dispatcherField.get(connection);
            Object dispatcher = ref instanceof WeakReference ? ((WeakReference<?>) ref).get() : null;
            if (dispatcher == null) return;
            Field callbackField = findField(dispatcher.getClass(), "mConnection");
            if (callbackField == null) return;
            synchronized (dispatcher) {
                Object callback = callbackField.get(dispatcher);
                if (callback instanceof ServiceConnection && !(callback instanceof HealthServiceConnection)) {
                    callbackField.set(dispatcher, new HealthServiceConnection((ServiceConnection) callback));
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static final class HealthServiceConnection implements ServiceConnection {
        private final ServiceConnection delegate;

        HealthServiceConnection(ServiceConnection delegate) {
            this.delegate = delegate;
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            IBinder service = binder;
            try {
                if (HEALTH_SERVICE_PACKAGE.equals(name.getPackageName())
                        && HEALTH_SERVICE_DESCRIPTOR.equals(binder.getInterfaceDescriptor())) {
                    service = wrapServiceBinder(binder, HEALTH_SERVICE_DESCRIPTOR,
                            delegate.getClass().getClassLoader());
                }
            } catch (Throwable ignored) {
            }
            delegate.onServiceConnected(name, service);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            delegate.onServiceDisconnected(name);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            delegate.onBindingDied(name);
        }

        @Override
        public void onNullBinding(ComponentName name) {
            delegate.onNullBinding(name);
        }
    }

    private static final class ServiceBinderHandler implements InvocationHandler {
        private final IBinder binder;
        private final String descriptor;
        private final Object service;

        ServiceBinderHandler(IBinder binder, String descriptor, Object service) {
            this.binder = binder;
            this.descriptor = descriptor;
            this.service = service;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if ("queryLocalInterface".equals(method.getName()) && descriptor.equals(args[0])) {
                return service;
            }
            return invokeService(binder, method, args);
        }
    }

    private static Object wrapPackageIdentityService(Class<?> iface, Object service) {
        final boolean healthService = HEALTH_SERVICE_DESCRIPTOR.equals(iface.getName());
        return Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface},
                (proxy, method, args) -> {
                    if (args != null) {
                        for (int i = 0; i < args.length; i++) {
                            Object arg = args[i];
                            if (sOrigPkg.equals(arg)) {
                                args[i] = sClonePkg;
                            } else if (arg instanceof ComponentName) {
                                ComponentName component = (ComponentName) arg;
                                if (sOrigPkg.equals(component.getPackageName())) {
                                    args[i] = new ComponentName(sClonePkg, component.getClassName());
                                }
                            } else if (healthService && arg instanceof Bundle
                                    && "getConnectionResult2".equals(method.getName())) {
                                // 新版 SDK 将调用包名放在请求 Bundle 中；仅修改该接口的身份字段。
                                Bundle request = (Bundle) arg;
                                if (sOrigPkg.equals(request.getString("packageName"))) {
                                    Bundle cloneRequest = new Bundle(request);
                                    cloneRequest.putString("packageName", sClonePkg);
                                    args[i] = cloneRequest;
                                }
                            } else if (Build.VERSION.SDK_INT >= 31
                                    && arg instanceof android.content.AttributionSource) {
                                android.content.AttributionSource source = (android.content.AttributionSource) arg;
                                if (source.getUid() == Process.myUid() && sOrigPkg.equals(source.getPackageName())) {
                                    args[i] = sanitizeAttributionSource(source);
                                }
                            }
                        }
                    }
                    return invokeService(service, method, args);
                });
    }

    private static Object invokeService(Object service, Method method, Object[] args) throws Throwable {
        try {
            return method.invoke(service, args);
        } catch (InvocationTargetException e) {
            throw e.getTargetException();
        }
    }

    /**
     * Hook Settings.System / Secure / Global / Config 内部缓存的 ContentProviderHolder.mContentProvider (IContentProvider)，
     * 确保任何时候（包括 PhoneWindow.<init> 早期）调用 Settings.*.getInt/getString 时，
     * 传给 IContentProvider.call(AttributionSource, ...) 的 AttributionSource 100% 被重写为 sClonePkg！
     */
    private static void hookSettingsProviderCaches() {
        String[] settingsSubClasses = new String[]{
                "android.provider.Settings$System",
                "android.provider.Settings$Secure",
                "android.provider.Settings$Global",
                "android.provider.Settings$Config"
        };
        for (String clsName : settingsSubClasses) {
            try {
                Class<?> subCls = Class.forName(clsName);
                Field cacheField = findField(subCls, "sNameValueCache");
                if (cacheField != null) {
                    Object cacheObj = cacheField.get(null);
                    if (cacheObj != null) {
                        Field phField = findField(cacheObj.getClass(), "mProviderHolder");
                        if (phField != null) {
                            Object holderObj = phField.get(cacheObj);
                            wrapSettingsContentProviderHolder(holderObj);
                        }
                    }
                }
                Field directHolderField = findField(subCls, "sProviderHolder");
                if (directHolderField != null) {
                    wrapSettingsContentProviderHolder(directHolderField.get(null));
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static void wrapSettingsContentProviderHolder(Object holderObj) {
        if (holderObj == null) return;
        try {
            Field cpField = findField(holderObj.getClass(), "mContentProvider");
            if (cpField == null) return;
            Object rawCp = cpField.get(holderObj);
            if (rawCp != null && !Proxy.isProxyClass(rawCp.getClass())) {
                Class<?> iCpClass = Class.forName("android.content.IContentProvider");
                Object proxy = Proxy.newProxyInstance(
                        iCpClass.getClassLoader(),
                        new Class<?>[]{iCpClass},
                        new GenericSystemServiceHandler(rawCp)
                );
                cpField.set(holderObj, proxy);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void wrapContentProviderHolder(Object holderResult) {
        if (holderResult == null) return;
        try {
            Field provField = findField(holderResult.getClass(), "provider");
            if (provField == null) return;
            Object rawCp = provField.get(holderResult);
            if (rawCp != null && !Proxy.isProxyClass(rawCp.getClass())) {
                Class<?> iCpClass = Class.forName("android.content.IContentProvider");
                Object proxy = Proxy.newProxyInstance(
                        iCpClass.getClassLoader(),
                        new Class<?>[]{iCpClass},
                        new GenericSystemServiceHandler(rawCp)
                );
                provField.set(holderResult, proxy);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 为指定 Context 挂载 AccountManager、AppOpsManager、StorageManager、ClipboardManager 等核心内部 IInterface 代理。
     * 通过 sServiceHookedContexts 去重，避免每次重复调用 getSystemService 与反射造成的 UI 线程卡顿。
     */
    private static void hookContextSystemServices(Context context) {
        for (int depth = 0; context instanceof ContextWrapper && depth < 10; depth++) {
            Context base = ((ContextWrapper) context).getBaseContext();
            if (base == null || base == context) return;
            context = base;
        }
        if (context instanceof ContextWrapper) return;
        if (context == null || !sServiceHookedContexts.add(context)) return;
        try {
            Object accountMgr = context.getSystemService(Context.ACCOUNT_SERVICE);
            if (accountMgr != null) {
                wrapObjectServiceField(accountMgr, "mService", true);
            }
        } catch (Throwable ignored) {
        }

        String[] serviceNames = new String[]{
                Context.APP_OPS_SERVICE,
                Context.STORAGE_SERVICE,
                Context.CLIPBOARD_SERVICE,
                Context.USER_SERVICE,
                Context.CONNECTIVITY_SERVICE,
                Context.APPWIDGET_SERVICE,
                "autofill"
        };
        for (String name : serviceNames) {
            try {
                Object mgr = context.getSystemService(name);
                if (mgr != null) {
                    wrapObjectServiceField(mgr, "mService", false);
                    wrapObjectServiceField(mgr, "sService", false);
                    wrapObjectServiceField(mgr, "mStorageManager", false);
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
     * Hook WindowManagerGlobal.sWindowSession (IWindowSession)：
     * 当启动页弹出「隐私协议」Dialog 或 PopupWindow 时，由于 context.getPackageName() 返回 sOrigPkg，
     * WindowManager.LayoutParams.packageName 会被设为 sOrigPkg，导致部分 ROM (MIUI/HyperOS/ColorOS/Android 12+)
     * 的 WindowManagerService 校验 UID 与 packageName 不匹配而拦截弹窗或导致点击无响应。
     * 此处自动将所有发往 IWindowSession 的 LayoutParams.packageName 重写为 sClonePkg。
     */
    private static void hookWindowSession() {
        try {
            Class<?> wmgClass = Class.forName("android.view.WindowManagerGlobal");
            Field wsField = findField(wmgClass, "sWindowSession");
            if (wsField == null) return;
            Object currentWs = wsField.get(null);
            if (currentWs == null) {
                try {
                    Method getWs = wmgClass.getDeclaredMethod("getWindowSession");
                    getWs.setAccessible(true);
                    currentWs = getWs.invoke(null);
                } catch (Throwable ignored) {
                }
            }
            if (currentWs == null || Proxy.isProxyClass(currentWs.getClass())) {
                return;
            }
            Class<?> iWsClass = Class.forName("android.view.IWindowSession");
            final Object rawWs = currentWs;
            Object proxyWs = Proxy.newProxyInstance(
                    iWsClass.getClassLoader(),
                    new Class<?>[]{iWsClass},
                    new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                            try {
                                if (args != null) {
                                    for (int i = 0; i < args.length; i++) {
                                        Object arg = args[i];
                                        if (arg instanceof WindowManager.LayoutParams) {
                                            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) arg;
                                            if (lp.packageName == null || sOrigPkg.equals(lp.packageName)) {
                                                lp.packageName = sClonePkg;
                                            }
                                        } else if (arg instanceof String && sOrigPkg.equals(arg)) {
                                            args[i] = sClonePkg;
                                        }
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                            try {
                                return method.invoke(rawWs, args);
                            } catch (InvocationTargetException e) {
                                throw e.getTargetException();
                            }
                        }
                    }
            );
            wsField.set(null, proxyWs);
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static void linkProviderWaitAliases() {
        if (sOrigToCloneAuthority.isEmpty()) return;
        try {
            Object thread = getActivityThread();
            if (thread == null) return;
            Field field = findField(thread.getClass(), "mGetProviderKeys");
            if (field == null) return;
            Map<Object, Object> keys = (Map<Object, Object>) field.get(thread);
            if (keys == null) return;
            Constructor<?> ctor = Class.forName("android.app.ActivityThread$ProviderKey")
                    .getDeclaredConstructor(String.class, int.class);
            ctor.setAccessible(true);
            int userId = Process.myUid() / 100000;
            synchronized (keys) {
                for (Map.Entry<String, String> pair : sOrigToCloneAuthority.entrySet()) {
                    if (pair.getKey().equals(pair.getValue())) continue;
                    Object origKey = ctor.newInstance(pair.getKey(), userId);
                    Object cloneKey = ctor.newInstance(pair.getValue(), userId);
                    Object existing = keys.get(origKey);
                    if (existing == null) existing = keys.get(cloneKey);
                    if (existing == null) existing = cloneKey;
                    // 本地以原版名称等待；系统按注册的分身名称发送发布通知。
                    keys.putIfAbsent(origKey, existing);
                    keys.putIfAbsent(cloneKey, existing);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 在 ActivityThread 本地 Provider 表中双向注册原始 Authority 与分身 Authority 别名，
     * 使应用内部硬编码 content://<origAuthority>/... 与系统重写后的 content://<cloneAuthority>/...
     * 100% 路由到当前分身自己的本地 Provider。
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void registerLocalProviderAliases() {
        if (sCloneToOrigAuthority.isEmpty() && sOrigToCloneAuthority.isEmpty()) return;
        try {
            Object activityThread = getActivityThread();
            if (activityThread == null) return;

            Field providerMapField = findField(activityThread.getClass(), "mProviderMap");
            if (providerMapField != null) {
                Map providerMap = (Map) providerMapField.get(activityThread);
                if (providerMap == null) return;
                synchronized (providerMap) {
                    Map<Object, Object> additions = new HashMap<>();
                    for (Object entryObj : providerMap.entrySet()) {
                        Map.Entry entry = (Map.Entry) entryObj;
                        Object key = entry.getKey();
                        Object val = entry.getValue();
                        if (key == null || val == null) continue;

                        bridgeLocalProviderTransport(val);

                        Field authField = findField(key.getClass(), "authority");
                        if (authField != null) {
                            Object authVal = authField.get(key);
                            if (authVal instanceof String) {
                                String authStr = (String) authVal;
                                String origAuth = sCloneToOrigAuthority.get(authStr);
                                if (origAuth != null) {
                                    Object aliasKey = cloneProviderKey(key, origAuth);
                                    if (aliasKey != null && !providerMap.containsKey(aliasKey)) {
                                        additions.put(aliasKey, val);
                                    }
                                }
                                String cloneAuth = sOrigToCloneAuthority.get(authStr);
                                if (cloneAuth != null) {
                                    Object aliasKey = cloneProviderKey(key, cloneAuth);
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

    private static void bridgeLocalProviderTransport(Object record) {
        try {
            Field localField = findField(record.getClass(), "mLocalProvider");
            if (localField == null) return;
            ContentProvider provider = (ContentProvider) localField.get(record);
            if (provider == null || sBridgedProviders.contains(provider)) return;
            Field namesField = findField(record.getClass(), "mNames");
            if (namesField == null) return;
            String[] names = (String[]) namesField.get(record);
            if (names == null) return;

            Set<String> accepted = new LinkedHashSet<>();
            Map<String, String> cloneAliases = new HashMap<>();
            for (String name : names) {
                if (name == null || name.isEmpty()) continue;
                accepted.add(name);
                String original = sCloneToOrigAuthority.getOrDefault(name, name);
                String clone = sOrigToCloneAuthority.get(original);
                if (clone != null && !clone.equals(original)) {
                    accepted.add(original);
                    accepted.add(clone);
                    cloneAliases.put(clone, original);
                }
            }
            if (!cloneAliases.isEmpty()) {
                // attachInfo 仍只接收原版 authority；在发布前更新 Transport 自己的校验表。
                Method setAuthorities = sSetProviderAuthorities;
                if (setAuthorities == null) return;
                setAuthorities.invoke(provider, android.text.TextUtils.join(";", accepted));
                wrapProviderContentInterface(provider, cloneAliases);
            }
            sBridgedProviders.add(provider);
        } catch (Throwable ignored) {
        }
    }

    private static void wrapProviderContentInterface(ContentProvider provider, Map<String, String> cloneAliases) {
        try {
            Field transportField = findField(ContentProvider.class, "mTransport");
            if (transportField == null) return;
            Object transport = transportField.get(provider);
            if (transport == null) return;
            Field interfaceField = findField(transport.getClass(), "mInterface");
            if (interfaceField == null) return;
            Object original = interfaceField.get(transport);
            Class<?> iface = interfaceField.getType();
            if (original == null || !iface.isInterface()) return;
            Object proxy = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface},
                    (instance, method, args) -> {
                        // Transport 已用真实 authority 完成系统校验；分身自己的代码仍收到原版标识。
                        if (args != null && Binder.getCallingUid() == Process.myUid()) {
                            if ("call".equals(method.getName()) && args.length > 0 && args[0] instanceof String) {
                                args[0] = cloneAliases.getOrDefault(args[0], (String) args[0]);
                            }
                            for (int i = 0; i < args.length; i++) {
                                if (args[i] instanceof Uri) {
                                    Uri uri = (Uri) args[i];
                                    String authority = cloneAliases.get(uri.getAuthority());
                                    if (authority != null) args[i] = uri.buildUpon().authority(authority).build();
                                }
                            }
                        }
                        return invokeService(original, method, args);
                    });
            interfaceField.set(transport, proxy);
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
        if (sCloneSuffix != null && !sCloneSuffix.isEmpty() && procName.endsWith("." + sCloneSuffix)) {
            return procName.substring(0, procName.length() - sCloneSuffix.length() - 1);
        }
        return procName;
    }

    private static String mapOrigProcessToClone(String procName) {
        if (procName == null || procName.isEmpty()) return procName;
        if (isAlreadyClonePrefixed(procName)) return procName;
        if (procName.equals(sOrigPkg)) return sClonePkg;
        if (procName.startsWith(sOrigPkg + ":")) {
            return sClonePkg + procName.substring(sOrigPkg.length());
        }
        return procName;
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

    private static String mapOrigAuthorityToClone(String auth) {
        if (auth == null || auth.isEmpty()) return auth;
        String direct = sOrigToCloneAuthority.get(auth);
        if (direct != null) return direct;
        if (auth.contains(";")) {
            String[] parts = auth.split(";");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) sb.append(";");
                String seg = parts[i].trim();
                String m = sOrigToCloneAuthority.get(seg);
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

    private static boolean isExternalSystemScheme(String scheme) {
        if (scheme == null) return false;
        String s = scheme.toLowerCase();
        return "http".equals(s)
                || "https".equals(s)
                || "tel".equals(s)
                || "mailto".equals(s)
                || "sms".equals(s)
                || "smsto".equals(s)
                || "mms".equals(s)
                || "mmsto".equals(s)
                || "geo".equals(s)
                || "market".equals(s)
                || "file".equals(s)
                || "content".equals(s)
                || "package".equals(s);
    }

    /**
     * 检查当前分身自身是否定义了能够响应指定隐式 Intent 的 Activity 或 Service（带内存缓存以消除重复 PM IPC 开销）
     */
    @SuppressWarnings("deprecation")
    private static boolean doesCloneHandleImplicitIntent(Intent intent) {
        if (intent == null || Boolean.TRUE.equals(sInIntentResolution.get())) return false;
        Uri data = intent.getData();
        String cacheKey = (intent.getAction() != null ? intent.getAction() : "")
                + "|" + (data != null && data.getScheme() != null ? data.getScheme() : "")
                + "|" + (data != null && data.getAuthority() != null ? data.getAuthority() : "")
                + "|" + (intent.getType() != null ? intent.getType() : "");
        Boolean cached = sImplicitIntentCache.get(cacheKey);
        if (cached != null) {
            return cached.booleanValue();
        }
        sInIntentResolution.set(Boolean.TRUE);
        try {
            Intent probe = new Intent(intent);
            probe.setPackage(sClonePkg);

            Application app = getCurrentApplication();
            if (app != null) {
                PackageManager pm = app.getPackageManager();
                if (pm != null) {
                    List<ResolveInfo> acts = pm.queryIntentActivities(probe, 0);
                    if (acts != null && !acts.isEmpty()) {
                        sImplicitIntentCache.put(cacheKey, Boolean.TRUE);
                        return true;
                    }
                    List<ResolveInfo> srvs = pm.queryIntentServices(probe, 0);
                    if (srvs != null && !srvs.isEmpty()) {
                        sImplicitIntentCache.put(cacheKey, Boolean.TRUE);
                        return true;
                    }
                    sImplicitIntentCache.put(cacheKey, Boolean.FALSE);
                    return false;
                }
            }

            // 早期阶段回退使用 sRawPackageManager 直接探测
            Object rawPm = getRawOrCurrentPackageManager();
            if (rawPm != null) {
                int userId = Process.myUid() / 100000;
                for (Method m : rawPm.getClass().getMethods()) {
                    String mName = m.getName();
                    if ("resolveIntent".equals(mName) || "resolveService".equals(mName)) {
                        Class<?>[] pTypes = m.getParameterTypes();
                        if (pTypes.length == 4 && pTypes[0] == Intent.class && pTypes[1] == String.class) {
                            Object flagArg = (pTypes[2] == long.class) ? Long.valueOf(0L) : Integer.valueOf(0);
                            Object res = m.invoke(rawPm, probe, probe.getType(), flagArg, userId);
                            if (res instanceof ResolveInfo) {
                                String resolvedPkg = extractResolveInfoPkg((ResolveInfo) res);
                                if (sClonePkg.equals(resolvedPkg)) {
                                    sImplicitIntentCache.put(cacheKey, Boolean.TRUE);
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            sInIntentResolution.set(Boolean.FALSE);
        }
        sImplicitIntentCache.put(cacheKey, Boolean.FALSE);
        return false;
    }

    /**
     * 基础 Intent 重写（仅重写显式指向 sOrigPkg 的 package / component / content Authority，不触发隐式探测递归）
     * 供 PackageManagerInvocationHandler 使用。
     */
    private static void rewriteIntentToCloneBasic(Intent intent) {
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
            Intent selector = intent.getSelector();
            String action = intent.getAction();
            if (selector == null && intent.getPackage() == null && intent.getComponent() == null
                    && action != null && !isAlreadyClonePrefixed(action)
                    && action.startsWith(sOrigPkg + ".")) {
                intent.setPackage(sClonePkg);
            }
            if (selector != null) {
                Intent selectorCopy = new Intent(selector);
                rewriteIntentToCloneBasic(selectorCopy);
                intent.setSelector(selectorCopy);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Scope Idlefish's own links to this instance without redirecting an external login provider. */
    @SuppressWarnings("deprecation")
    private static boolean scopeIdlefishActivityLink(Intent intent) {
        if (!IDLEFISH_PACKAGE.equals(sOrigPkg) || sClonePkg.isEmpty()
                || intent.getComponent() != null || intent.getPackage() != null) return false;
        // Android resolves against the selector if present. It cannot coexist with an outer package.
        Intent selector = intent.getSelector();
        Intent target = selector != null ? selector : intent;
        if (target.getComponent() != null || target.getPackage() != null || target.getSelector() != null
                || !Intent.ACTION_VIEW.equals(target.getAction())) return false;
        Uri uri = target.getData();
        if (uri == null) return false;
        String scheme = uri.getScheme();
        String host = uri.getHost();
        boolean dedicatedRoute = "fleamarket".equals(scheme) || "fleamarkets".equals(scheme)
                || "fleamarket_alipay".equals(scheme)
                || ("http".equals(scheme) && "login.taobao.com".equals(host)
                        && "/ability/proxy".equals(uri.getPath()));
        if (!dedicatedRoute) {
            if (!"http".equals(scheme) && !"https".equals(scheme)) return false;
            if (host == null || (!"goofish.com".equals(host) && !host.endsWith(".goofish.com")
                    && !"fleamarket.taobao.com".equals(host) && !"market.m.taobao.com".equals(host))) {
                return false;
            }
            // Filter on the full link (including path/categories), and only use a launchable Activity.
            // Do not reuse the generic scheme/authority cache, which also matches Services.
            Application app = getCurrentApplication();
            if (app == null) return false;
            Intent probe = new Intent(target).setPackage(sClonePkg);
            List<ResolveInfo> matches = app.getPackageManager().queryIntentActivities(probe,
                    PackageManager.MATCH_DEFAULT_ONLY);
            if (matches == null || matches.isEmpty()) return false;
        }
        target.setPackage(sClonePkg);
        return true;
    }

    private static void rewriteIntentToCloneInPlace(Intent intent, boolean activityLaunch) {
        if (intent == null) return;
        try {
            rewriteIntentToCloneBasic(intent);
            if (activityLaunch && IDLEFISH_PACKAGE.equals(sOrigPkg)) {
                IdlefishAlipayAuthRoute.rewrite(intent, sClonePkg);
            }
            Uri data = intent.getData();
            if (Intent.ACTION_CHOOSER.equals(intent.getAction())) {
                try {
                    Parcelable target = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (target instanceof Intent) {
                        Intent clonedTarget = new Intent((Intent) target);
                        rewriteIntentToCloneInPlace(clonedTarget, activityLaunch);
                        intent.putExtra(Intent.EXTRA_INTENT, clonedTarget);
                    }
                } catch (Throwable ignored) {
                }
            }
            if (activityLaunch && scopeIdlefishActivityLink(intent)) return;
            // 对于未指定 package 和 component 的内部隐式路由 Intent（如闲鱼/淘宝 Nav "fleamarket://..." 或应用自定义 Action），
            // 若当前分身自身能响应该 Intent，则将其锁定在当前分身包名 sClonePkg 内，杜绝弹出系统选择框或跳回宿主原包！
            if (intent.getPackage() == null && intent.getComponent() == null && intent.getSelector() == null) {
                String action = intent.getAction();
                String scheme = (data != null) ? data.getScheme() : null;
                if (scheme != null && !isExternalSystemScheme(scheme)) {
                    if (doesCloneHandleImplicitIntent(intent)) {
                        intent.setPackage(sClonePkg);
                    }
                } else if (action != null
                        && !action.startsWith("android.")
                        && !action.startsWith("com.android.")
                        && !action.startsWith("com.google.")
                        && !Intent.ACTION_VIEW.equals(action)
                        && !Intent.ACTION_MAIN.equals(action)
                        && !Intent.ACTION_SEND.equals(action)
                        && !Intent.ACTION_SEND_MULTIPLE.equals(action)
                        && !Intent.ACTION_CHOOSER.equals(action)) {
                    if (doesCloneHandleImplicitIntent(intent)) {
                        intent.setPackage(sClonePkg);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void restoreIntentToOrigInPlace(Intent intent) {
        if (intent == null) return;
        try {
            if (sClonePkg.equals(intent.getPackage())) {
                intent.setPackage(sOrigPkg);
            }
            ComponentName cn = intent.getComponent();
            if (cn != null && sClonePkg.equals(cn.getPackageName())) {
                intent.setComponent(new ComponentName(sOrigPkg, cn.getClassName()));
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
                patchApplicationInfoApkMetadata(pkgInfo.applicationInfo);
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
                List<ProviderInfo> filteredProviders = new ArrayList<>(pkgInfo.providers.length);
                for (ProviderInfo pi : pkgInfo.providers) {
                    if (pi == null) continue;
                    if ("com.safematrix.cloner.runtime.CloneBootstrapProvider".equals(pi.name)) {
                        continue;
                    }
                    patchComponentInfo(pi);
                    filteredProviders.add(pi);
                }
                pkgInfo.providers = filteredProviders.toArray(new ProviderInfo[0]);
            }
            if (pkgInfo.permissions != null) {
                for (android.content.pm.PermissionInfo permInfo : pkgInfo.permissions) {
                    if (permInfo == null) continue;
                    if (isSelfOrOrigPackage(permInfo.packageName)) {
                        permInfo.packageName = sOrigPkg;
                    }
                    if (permInfo.name != null) {
                        permInfo.name = mapClonePermissionToOrig(permInfo.name);
                    }
                }
            }
            if (pkgInfo.requestedPermissions != null) {
                for (int i = 0; i < pkgInfo.requestedPermissions.length; i++) {
                    String rp = pkgInfo.requestedPermissions[i];
                    if (rp != null) {
                        pkgInfo.requestedPermissions[i] = mapClonePermissionToOrig(rp);
                    }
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
                if (appInfo.nonLocalizedLabel != null) {
                    String labelStr = appInfo.nonLocalizedLabel.toString();
                    String stripped = stripCloneLabelSuffix(labelStr);
                    if (!stripped.equals(labelStr)) {
                        appInfo.nonLocalizedLabel = stripped;
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    if ("com.safematrix.cloner.runtime.LjmAppComponentFactory".equals(appInfo.appComponentFactory)) {
                        appInfo.appComponentFactory = (sOrigAppComponentFactory != null && !sOrigAppComponentFactory.isEmpty())
                                ? sOrigAppComponentFactory : null;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void patchApplicationInfoApkMetadata(ApplicationInfo info) {
        if (info == null) return;
        String originalPath = sReadableOrigApkPath;
        if (!originalPath.isEmpty() && isSelfOrOrigPackage(info.packageName)
                && info.uid == Process.myUid()) {
            info.sourceDir = originalPath;
            info.publicSourceDir = originalPath;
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
                if (compInfo.nonLocalizedLabel != null) {
                    String labelStr = compInfo.nonLocalizedLabel.toString();
                    String stripped = stripCloneLabelSuffix(labelStr);
                    if (!stripped.equals(labelStr)) {
                        compInfo.nonLocalizedLabel = stripped;
                    }
                }
                if (compInfo.applicationInfo != null) {
                    patchApplicationInfo(compInfo.applicationInfo);
                    patchApplicationInfoApkMetadata(compInfo.applicationInfo);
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

    private static String stripCloneLabelSuffix(String label) {
        if (label == null || label.length() < 3) return label;
        int hashIdx = label.lastIndexOf(" #");
        if (hashIdx > 0 && hashIdx < label.length() - 2) {
            for (int i = hashIdx + 2; i < label.length(); i++) {
                char c = label.charAt(i);
                if (c < '0' || c > '9') {
                    return label;
                }
            }
            return label.substring(0, hashIdx);
        }
        return label;
    }

    private static String mapClonePermissionToOrig(String perm) {
        if (perm == null || perm.isEmpty()) return perm;
        String mapped = sCloneToOrigPermission.get(perm);
        if (mapped != null) return mapped;
        if (perm.startsWith(sClonePkg + ".")) {
            return sOrigPkg + perm.substring(sClonePkg.length());
        }
        return perm;
    }

    /**
     * 构造真正的 android.content.pm.IPackageManager$Stub$Proxy 实例，其内部 mRemote 为自定义 Binder：
     * 1. 通过 JNI IsInstanceOf(..., IPackageManager$Stub$Proxy) 100% 校验为真；
     * 2. 当 native SDK 通过 JNI CallObjectMethod 调用其 getPackagesForUid(getuid()) 时，在 Binder.onTransact 层
     *    直接返回 new String[]{ sOrigPkg }，彻底解决底层反篡改模块绕过 Java 动态代理直连校验的问题。
     */
    private static Object getOrCreatePmStubProxyWithHookedBinder() {
        Object existing = sPmStubProxyWithHookedBinder;
        if (existing != null) return existing;
        synchronized (CloneRuntimeBootstrap.class) {
            if (sPmStubProxyWithHookedBinder != null) {
                return sPmStubProxyWithHookedBinder;
            }
            try {
                Object rawPm = sRawPackageManager;
                if (rawPm == null || Proxy.isProxyClass(rawPm.getClass()) || !(rawPm instanceof IInterface)) {
                    return null;
                }
                final IBinder rawPmBinder = ((IInterface) rawPm).asBinder();
                if (rawPmBinder == null) return null;

                Constructor<?> proxyCtor = rawPm.getClass().getDeclaredConstructor(IBinder.class);
                proxyCtor.setAccessible(true);

                final int[] capturedCode = new int[]{-1};
                IBinder probeBinder = new Binder() {
                    @Override
                    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                        capturedCode[0] = code;
                        if (reply != null) {
                            reply.writeNoException();
                            reply.writeStringArray(new String[]{sOrigPkg});
                        }
                        return true;
                    }
                };
                Object probeProxy = proxyCtor.newInstance(probeBinder);
                Method getPkgsMethod = probeProxy.getClass().getMethod("getPackagesForUid", int.class);
                getPkgsMethod.invoke(probeProxy, Process.myUid());
                final int getPackagesForUidCode = capturedCode[0];

                IBinder hookedPmBinder = new Binder() {
                    @Override
                    public IInterface queryLocalInterface(String descriptor) {
                        return null;
                    }

                    @Override
                    public String getInterfaceDescriptor() {
                        try {
                            return rawPmBinder.getInterfaceDescriptor();
                        } catch (Throwable ignored) {
                            return "android.content.pm.IPackageManager";
                        }
                    }

                    @Override
                    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                            throws android.os.RemoteException {
                        if (code == getPackagesForUidCode && getPackagesForUidCode > 0) {
                            if (reply != null) {
                                reply.writeNoException();
                                reply.writeStringArray(new String[]{sOrigPkg});
                            }
                            return true;
                        }
                        return rawPmBinder.transact(code, data, reply, flags);
                    }
                };

                Object stubProxy = proxyCtor.newInstance(hookedPmBinder);
                sPmStubProxyWithHookedBinder = stubProxy;
                return stubProxy;
            } catch (Throwable ignored) {
                return sRawPackageManager;
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static PackageInfo createSanitizedSelfPackageInfo(int flags) {
        try {
            PackageInfo rawPi = null;
            Application app = getCurrentApplication();
            if (app != null && app.getPackageManager() != null) {
                try {
                    rawPi = app.getPackageManager().getPackageInfo(sOrigPkg, flags);
                } catch (Throwable ignored) {
                }
            }
            if (rawPi == null && sRawPackageManager != null) {
                int userId = Process.myUid() / 100000;
                for (Method m : sRawPackageManager.getClass().getMethods()) {
                    if ("getPackageInfo".equals(m.getName()) && m.getParameterTypes().length == 3) {
                        Class<?> flagType = m.getParameterTypes()[1];
                        Object flagArg = (flagType == long.class) ? Long.valueOf(flags) : Integer.valueOf(flags);
                        Object res = m.invoke(sRawPackageManager, sClonePkg, flagArg, userId);
                        if (res instanceof PackageInfo) {
                            rawPi = (PackageInfo) res;
                            break;
                        }
                    }
                }
            }
            if (rawPi == null) return null;

            Parcel p = Parcel.obtain();
            PackageInfo copy;
            try {
                rawPi.writeToParcel(p, 0);
                p.setDataPosition(0);
                copy = PackageInfo.CREATOR.createFromParcel(p);
            } finally {
                p.recycle();
            }
            patchPackageInfo(copy, true);
            copy.packageName = sOrigPkg;
            if (copy.applicationInfo == null) {
                copy.applicationInfo = new ApplicationInfo();
            } else {
                copy.applicationInfo = new ApplicationInfo(copy.applicationInfo);
            }
            patchApplicationInfo(copy.applicationInfo);
            patchApplicationInfoApkMetadata(copy.applicationInfo);
            copy.applicationInfo.dataDir = "/data/user/0/" + sOrigPkg;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                copy.applicationInfo.deviceProtectedDataDir = "/data/user_de/0/" + sOrigPkg;
            }
            return copy;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * 针对特定安全 SDK（如小红书 libtiny.so / libxyasf.so）的深度环境净化：
     * 通过宿主内置的 ChangeQuickRedirect 接口与字段同步，确保 native 层比对的 IPackageManager$Stub$Proxy 类型、
     * getPackagesForUid(getuid())、PackageInfo.applicationInfo.dataDir 与原版 APK 路径 100% 一致。
     */
    private static void installAppSpecificSecurityHooks(ClassLoader cl) {
        if (cl == null || !"com.xingin.xhs".equals(sOrigPkg)) return;
        try {
            // 每次调用均尝试刷新 kmc.a 与 a.a.a.a.a.n.b 的静态状态
            try {
                Class<?> kmcClass = Class.forName("kmc.a", false, cl);
                Field aField = findField(kmcClass, "a");
                if (aField != null && aField.getType() == int.class) {
                    aField.setInt(null, 0);
                }
            } catch (Throwable ignored) {
            }
            try {
                Class<?> procUtilClass = Class.forName("a.a.a.a.a.n.b", false, cl);
                Field cField = findField(procUtilClass, "c");
                if (cField != null && cField.getType() == String.class) {
                    cField.set(null, sOrigPkg);
                }
                Field bField = findField(procUtilClass, "b");
                if (bField != null && bField.getType() == boolean.class) {
                    bField.setBoolean(null, true);
                }
            } catch (Throwable ignored) {
            }

            if (!sSecurityHookedClassLoaders.add(cl)) {
                return;
            }

            final Class<?> cqrClass = Class.forName("com.xingin.robust.ChangeQuickRedirect", false, cl);

            // 1. 挂载 com.xingin.tiny.internal.t.a
            try {
                Class<?> tClass = Class.forName("com.xingin.tiny.internal.t", false, cl);
                Field tRedirectField = findField(tClass, "a");
                if (tRedirectField != null && cqrClass.isAssignableFrom(tRedirectField.getType())) {
                    Object tRedirect = Proxy.newProxyInstance(cl, new Class<?>[]{cqrClass}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String mName = method.getName();
                            if (args == null || args.length < 2 || !(args[0] instanceof String)) {
                                return "isSupport".equals(mName) ? Boolean.FALSE : null;
                            }
                            String sig = (String) args[0];
                            Object[] params = (args[1] instanceof Object[]) ? (Object[]) args[1] : new Object[0];

                            if (sig.contains("244002")) {
                                if ("isSupport".equals(mName)) return Boolean.TRUE;
                                return "/data/user/0/" + sOrigPkg;
                            }
                            if (sig.contains("244007")) {
                                PackageInfo pi = createSanitizedSelfPackageInfo(0);
                                if ("isSupport".equals(mName)) return pi != null;
                                return pi;
                            }
                            if (sig.contains("243969")) {
                                if (params.length >= 1 && params[0] instanceof Integer) {
                                    int id = ((Integer) params[0]).intValue();
                                    if (id == 2089174599 || id == 1328331527) {
                                        Object stubProxy = getOrCreatePmStubProxyWithHookedBinder();
                                        if ("isSupport".equals(mName)) return stubProxy != null;
                                        return stubProxy;
                                    }
                                }
                                return "isSupport".equals(mName) ? Boolean.FALSE : null;
                            }
                            if (sig.contains("243971")) {
                                if (params.length >= 1 && params[0] instanceof Integer) {
                                    int id = ((Integer) params[0]).intValue();
                                    if (id == -779705295) {
                                        int flags = (params.length >= 3 && params[2] instanceof Integer)
                                                ? ((Integer) params[2]).intValue() : 0;
                                        PackageInfo pi = createSanitizedSelfPackageInfo(flags);
                                        if ("isSupport".equals(mName)) return pi != null;
                                        return pi;
                                    }
                                }
                                return "isSupport".equals(mName) ? Boolean.FALSE : null;
                            }
                            return "isSupport".equals(mName) ? Boolean.FALSE : null;
                        }
                    });
                    tRedirectField.set(null, tRedirect);
                }
            } catch (Throwable ignored) {
            }

            // 2. 挂载 com.xingin.tiny.internal.u6.i
            try {
                Class<?> u6Class = Class.forName("com.xingin.tiny.internal.u6", false, cl);
                Field u6RedirectField = findField(u6Class, "i");
                if (u6RedirectField != null && cqrClass.isAssignableFrom(u6RedirectField.getType())) {
                    Object u6Redirect = Proxy.newProxyInstance(cl, new Class<?>[]{cqrClass}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String mName = method.getName();
                            if (args == null || args.length < 2 || !(args[0] instanceof String)) {
                                return "isSupport".equals(mName) ? Boolean.FALSE : null;
                            }
                            String sig = (String) args[0];
                            if (sig.contains("244149") || sig.contains("244152")) {
                                Object stubProxy = getOrCreatePmStubProxyWithHookedBinder();
                                if ("isSupport".equals(mName)) return stubProxy != null;
                                return stubProxy;
                            }
                            return "isSupport".equals(mName) ? Boolean.FALSE : null;
                        }
                    });
                    u6RedirectField.set(null, u6Redirect);
                }
                Field jField = findField(u6Class, "j");
                if (jField != null) {
                    Object u6Instance = jField.get(null);
                    if (u6Instance != null) {
                        Object stubProxy = getOrCreatePmStubProxyWithHookedBinder();
                        if (stubProxy != null) {
                            Field aField = findField(u6Class, "a");
                            if (aField != null) aField.set(u6Instance, stubProxy);
                            Field dField = findField(u6Class, "d");
                            if (dField != null) dField.set(u6Instance, stubProxy);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            // 3. 挂载 com.xingin.u.p.c.a (多开/虚拟沙盒检测)
            try {
                Class<?> cClass = Class.forName("com.xingin.u.p.c", false, cl);
                Field cRedirectField = findField(cClass, "a");
                if (cRedirectField != null && cqrClass.isAssignableFrom(cRedirectField.getType())) {
                    Object cRedirect = Proxy.newProxyInstance(cl, new Class<?>[]{cqrClass}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            String mName = method.getName();
                            if (args != null && args.length >= 1 && args[0] instanceof String) {
                                String sig = (String) args[0];
                                if (sig.contains("148870")) {
                                    if ("isSupport".equals(mName)) return Boolean.TRUE;
                                    return Boolean.FALSE;
                                }
                            }
                            return "isSupport".equals(mName) ? Boolean.FALSE : null;
                        }
                    });
                    cRedirectField.set(null, cRedirect);
                }
            } catch (Throwable ignored) {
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

    private static String extractResolveInfoPkg(ResolveInfo ri) {
        if (ri == null) return null;
        if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
            return ri.activityInfo.packageName;
        }
        if (ri.serviceInfo != null && ri.serviceInfo.packageName != null) {
            return ri.serviceInfo.packageName;
        }
        if (ri.providerInfo != null && ri.providerInfo.packageName != null) {
            return ri.providerInfo.packageName;
        }
        return ri.resolvePackageName;
    }

    /**
     * 当 queryIntentActivities / queryIntentServices 返回的列表中包含当前分身自身 (sClonePkg) 时，
     * 过滤掉原版宿主 (sOrigPkg) 与其他分身 (.ljmX) 的重复项，防止路由框架 (如闲鱼/淘宝 Nav) 因多匹配项冲突而卡死。
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void deduplicateResolveInfoList(Object result) {
        if (result == null) return;
        try {
            List list = null;
            if (result instanceof List) {
                list = (List) result;
            } else if (result.getClass().getName().contains("ParceledListSlice")) {
                Method getListMethod = result.getClass().getMethod("getList");
                getListMethod.setAccessible(true);
                Object inner = getListMethod.invoke(result);
                if (inner instanceof List) {
                    list = (List) inner;
                }
            }
            if (list == null || list.size() <= 1) return;

            boolean hasSelfClone = false;
            for (Object item : list) {
                if (item instanceof ResolveInfo) {
                    String pkg = extractResolveInfoPkg((ResolveInfo) item);
                    if (sClonePkg.equals(pkg)) {
                        hasSelfClone = true;
                        break;
                    }
                }
            }
            if (!hasSelfClone) return;

            Iterator it = list.iterator();
            while (it.hasNext()) {
                Object item = it.next();
                if (item instanceof ResolveInfo) {
                    String pkg = extractResolveInfoPkg((ResolveInfo) item);
                    if (pkg != null && !pkg.equals(sClonePkg)) {
                        if (pkg.equals(sOrigPkg) || pkg.startsWith(sOrigPkg + ".ljm")) {
                            it.remove();
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object restorePmResultObject(Object result) {
        if (result == null) return null;
        try {
            if (result instanceof String) {
                String str = (String) result;
                if (sClonePkg.equals(str)) {
                    return sOrigPkg;
                }
                if (str.startsWith(sClonePkg + ":")) {
                    return mapCloneProcessToOrig(str);
                }
                if (sCloneToOrigAuthority.containsKey(str)) {
                    return sCloneToOrigAuthority.get(str);
                }
                if (sCloneToOrigPermission.containsKey(str)) {
                    return sCloneToOrigPermission.get(str);
                }
                return str;
            }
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
                    patchApplicationInfoApkMetadata(ai);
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
     * 2. 对隐式 resolveIntent / resolveService 优先匹配当前分身自身，消除因与原包并存导致的 ResolverActivity 冲突
     * 3. 调用后：对 queryIntent* 去重并还原为 sOrigPkg + 官方签名 sOrigSignatures
     */
    private static final class PackageManagerInvocationHandler implements InvocationHandler {
        private final Object mBase;

        PackageManagerInvocationHandler(Object base) {
            this.mBase = base;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            Intent origImplicitIntent = null;
            int intentArgIndex = -1;

            // 与 getPackageInfo 的原版签名视图保持一致；其他应用仍由系统验证。
            Signature[] signatures = sOrigSignatures;
            if (signatures != null && signatures.length > 0 && args != null && args.length == 3
                    && args[1] instanceof byte[] && args[2] instanceof Integer
                    && (("hasSigningCertificate".equals(name) && args[0] instanceof String
                            && isSelfOrOrigPackage((String) args[0]))
                        || ("hasUidSigningCertificate".equals(name) && Integer.valueOf(Process.myUid()).equals(args[0])))) {
                return hasOriginalSigningCertificate(signatures, (byte[]) args[1], (Integer) args[2]);
            }

            try {
                if (args != null) {
                    for (int i = 0; i < args.length; i++) {
                        Object arg = args[i];
                        if (arg instanceof String) {
                            String str = (String) arg;
                            if (!isAlreadyClonePrefixed(str)) {
                                if (str.equals(sOrigPkg)) {
                                    args[i] = sClonePkg;
                                } else if (sOrigToCloneAuthority.containsKey(str)) {
                                    args[i] = sOrigToCloneAuthority.get(str);
                                } else if (sOrigToClonePermission.containsKey(str)) {
                                    args[i] = sOrigToClonePermission.get(str);
                                } else if (str.startsWith(sOrigPkg + ":")) {
                                    args[i] = mapOrigProcessToClone(str);
                                }
                            }
                        } else if (arg instanceof String[]) {
                            String[] arr = (String[]) arg;
                            for (int k = 0; k < arr.length; k++) {
                                String s = arr[k];
                                if (s == null || isAlreadyClonePrefixed(s)) continue;
                                if (s.equals(sOrigPkg)) {
                                    arr[k] = sClonePkg;
                                } else if (sOrigToCloneAuthority.containsKey(s)) {
                                    arr[k] = sOrigToCloneAuthority.get(s);
                                } else if (sOrigToClonePermission.containsKey(s)) {
                                    arr[k] = sOrigToClonePermission.get(s);
                                }
                            }
                        } else if (arg instanceof ComponentName) {
                            ComponentName cn = (ComponentName) arg;
                            if (sOrigPkg.equals(cn.getPackageName())) {
                                args[i] = new ComponentName(sClonePkg, cn.getClassName());
                            }
                        } else if (arg instanceof Intent) {
                            Intent rawIntent = (Intent) arg;
                            Intent clonedIntent = new Intent(rawIntent);
                            rewriteIntentToCloneBasic(clonedIntent);
                            args[i] = clonedIntent;
                            boolean scoped = ("resolveIntent".equals(name) || "queryIntentActivities".equals(name))
                                    && scopeIdlefishActivityLink(clonedIntent);
                            if (!scoped && rawIntent.getPackage() == null && rawIntent.getComponent() == null
                                    && rawIntent.getSelector() == null) {
                                origImplicitIntent = new Intent(rawIntent);
                                intentArgIndex = i;
                            }
                        } else if (arg instanceof Intent[]) {
                            Intent[] rawArr = (Intent[]) arg;
                            Intent[] clonedArr = new Intent[rawArr.length];
                            for (int k = 0; k < rawArr.length; k++) {
                                if (rawArr[k] != null) {
                                    clonedArr[k] = new Intent(rawArr[k]);
                                    rewriteIntentToCloneBasic(clonedArr[k]);
                                }
                            }
                            args[i] = clonedArr;
                        } else if (Build.VERSION.SDK_INT >= 31 && arg != null
                                && "android.content.AttributionSource".equals(arg.getClass().getName())) {
                            args[i] = sanitizeAttributionSource(arg);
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

            // 对 resolveIntent / resolveService 的隐式 Intent，优先尝试在当前分身包名 (sClonePkg) 内解析，
            // 防止同时安装原包与分身时系统返回 com.android.internal.app.ResolverActivity 导致路由中断！
            if (("resolveIntent".equals(name) || "resolveService".equals(name))
                    && origImplicitIntent != null && intentArgIndex >= 0 && args != null) {
                try {
                    Intent currentArg = (Intent) args[intentArgIndex];
                    if (currentArg.getPackage() == null && currentArg.getComponent() == null) {
                        Intent selfIntent = new Intent(origImplicitIntent);
                        selfIntent.setPackage(sClonePkg);
                        args[intentArgIndex] = selfIntent;
                        Object selfRes = method.invoke(mBase, args);
                        if (selfRes instanceof ResolveInfo) {
                            String resolvedPkg = extractResolveInfoPkg((ResolveInfo) selfRes);
                            if (sClonePkg.equals(resolvedPkg)) {
                                return restorePmResultObject(selfRes);
                            }
                        }
                        args[intentArgIndex] = currentArg;
                    }
                } catch (Throwable ignored) {
                    args[intentArgIndex] = origImplicitIntent;
                }
            }

            Object result;
            try {
                result = method.invoke(mBase, args);
            } catch (InvocationTargetException e) {
                throw e.getTargetException();
            }

            // 关键：仅当 StorageManager / Environment 紧邻栈顶直接调用 getPackagesForUid(myUid) 执行挂载卷校验时，
            // 才保留真实的 sClonePkg；其余任何来自应用、ContentProvider 调用链或无线保镖的查询一律还原为 sOrigPkg！
            if ("getPackagesForUid".equals(name) && result instanceof String[]
                    && args != null && args.length == 1 && Integer.valueOf(Process.myUid()).equals(args[0])) {
                try {
                    StackTraceElement[] stack = new Throwable().getStackTrace();
                    int limit = Math.min(stack.length, 6);
                    for (int i = 0; i < limit; i++) {
                        String cls = stack[i].getClassName();
                        if (cls != null && (cls.startsWith("android.os.storage.")
                                || cls.startsWith("android.os.Environment"))) {
                            return result;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }

            if (name.startsWith("queryIntent")) {
                deduplicateResolveInfoList(result);
            } else if ("getInstalledPackages".equals(name) || "getInstalledApplications".equals(name)) {
                deduplicateInstalledPackagesOrApps(result);
            }

            return restorePmResultObject(result);
        }
    }

    /**
     * 在 getInstalledPackages / getInstalledApplications 返回结果还原包名前，
     * 过滤掉本机原版宿主 (sOrigPkg, uid != myUid) 与其他分身 (.ljmX)，
     * 仅保留当前分身自身 (sClonePkg, uid == myUid)，使后续还原为 sOrigPkg 后列表中仅有一条且 UID / dataDir 100% 匹配当前分身！
     */
    @SuppressWarnings({"rawtypes"})
    private static void deduplicateInstalledPackagesOrApps(Object result) {
        if (result == null) return;
        try {
            List list = null;
            if (result instanceof List) {
                list = (List) result;
            } else if (result.getClass().getName().contains("ParceledListSlice")) {
                Method getListMethod = result.getClass().getMethod("getList");
                getListMethod.setAccessible(true);
                Object inner = getListMethod.invoke(result);
                if (inner instanceof List) {
                    list = (List) inner;
                }
            }
            if (list == null || list.size() <= 1) return;

            boolean hasSelfClone = false;
            for (Object item : list) {
                String pkg = null;
                if (item instanceof PackageInfo) {
                    pkg = ((PackageInfo) item).packageName;
                } else if (item instanceof ApplicationInfo) {
                    pkg = ((ApplicationInfo) item).packageName;
                }
                if (sClonePkg.equals(pkg)) {
                    hasSelfClone = true;
                    break;
                }
            }
            if (!hasSelfClone) return;

            Iterator it = list.iterator();
            while (it.hasNext()) {
                Object item = it.next();
                String pkg = null;
                if (item instanceof PackageInfo) {
                    pkg = ((PackageInfo) item).packageName;
                } else if (item instanceof ApplicationInfo) {
                    pkg = ((ApplicationInfo) item).packageName;
                }
                if (pkg != null && !pkg.equals(sClonePkg)) {
                    if (pkg.equals(sOrigPkg) || pkg.startsWith(sOrigPkg + ".ljm")) {
                        it.remove();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("rawtypes")
    private static void sanitizeTaskInfoObject(Object taskObj) {
        if (taskObj == null) return;
        try {
            if (taskObj instanceof List) {
                for (Object item : (List) taskObj) {
                    sanitizeTaskInfoObject(item);
                }
                return;
            }
            if (taskObj.getClass().getName().contains("ParceledListSlice")) {
                Method getListMethod = taskObj.getClass().getMethod("getList");
                getListMethod.setAccessible(true);
                Object inner = getListMethod.invoke(taskObj);
                if (inner instanceof List) {
                    sanitizeTaskInfoObject(inner);
                }
                return;
            }
            for (String compFieldName : new String[]{"topActivity", "baseActivity", "origActivity", "realActivity"}) {
                Field f = findField(taskObj.getClass(), compFieldName);
                if (f != null) {
                    Object val = f.get(taskObj);
                    if (val instanceof ComponentName) {
                        ComponentName cn = (ComponentName) val;
                        if (sClonePkg.equals(cn.getPackageName())) {
                            f.set(taskObj, new ComponentName(sOrigPkg, cn.getClassName()));
                        }
                    }
                }
            }
            Field baseIntentField = findField(taskObj.getClass(), "baseIntent");
            if (baseIntentField != null) {
                Object val = baseIntentField.get(taskObj);
                if (val instanceof Intent) {
                    restoreIntentToOrigInPlace((Intent) val);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * IActivityManager & IActivityTaskManager 动态代理：
     * 1. 精准重写 startActivity / bindService / startService / broadcastIntent / getContentProvider 等 IPC 参数，
     *    严格保护已带 sClonePkg 前缀的参数不被二次篡改；
     * 2. 自动处理 publishContentProviders 与 getContentProvider 的双包名桥接；
     * 3. 自动将 getRunningAppProcesses 返回的当前应用进程名与 pkgList 还原为 sOrigPkg。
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
            boolean activityLaunch = name.startsWith("startActivity") || name.startsWith("startActivities")
                    || (name.startsWith("getIntentSender") && args != null && args.length > 0
                            && Integer.valueOf(INTENT_SENDER_ACTIVITY).equals(args[0]));
            List<ProviderInfo> publishedProvidersToRestore = null;

            try {
                if (args != null) {
                    if (name.startsWith("bindService") || name.startsWith("bindIsolatedService")) {
                        hookHealthServiceConnection(args);
                    }
                    for (int i = 0; i < args.length; i++) {
                        Object arg = args[i];
                        if (arg instanceof String) {
                            String str = (String) arg;
                            if (!isAlreadyClonePrefixed(str)) {
                                if (str.equals(sOrigPkg)) {
                                    args[i] = sClonePkg;
                                } else if (sOrigToCloneAuthority.containsKey(str)) {
                                    args[i] = sOrigToCloneAuthority.get(str);
                                } else if (sOrigToClonePermission.containsKey(str)) {
                                    args[i] = sOrigToClonePermission.get(str);
                                } else if (str.startsWith(sOrigPkg + ":")) {
                                    args[i] = mapOrigProcessToClone(str);
                                }
                            }
                        } else if (arg instanceof String[]) {
                            String[] arr = (String[]) arg;
                            for (int k = 0; k < arr.length; k++) {
                                String s = arr[k];
                                if (s == null || isAlreadyClonePrefixed(s)) continue;
                                if (s.equals(sOrigPkg)) {
                                    arr[k] = sClonePkg;
                                } else if (sOrigToCloneAuthority.containsKey(s)) {
                                    arr[k] = sOrigToCloneAuthority.get(s);
                                } else if (sOrigToClonePermission.containsKey(s)) {
                                    arr[k] = sOrigToClonePermission.get(s);
                                }
                            }
                        } else if (arg instanceof ComponentName) {
                            ComponentName cn = (ComponentName) arg;
                            if (sOrigPkg.equals(cn.getPackageName())) {
                                args[i] = new ComponentName(sClonePkg, cn.getClassName());
                            }
                        } else if (arg instanceof Intent) {
                            Intent cloned = new Intent((Intent) arg);
                            rewriteIntentToCloneInPlace(cloned, activityLaunch);
                            args[i] = cloned;
                        } else if (arg instanceof Intent[]) {
                            Intent[] rawArr = (Intent[]) arg;
                            Intent[] clonedArr = new Intent[rawArr.length];
                            for (int k = 0; k < rawArr.length; k++) {
                                if (rawArr[k] != null) {
                                    clonedArr[k] = new Intent(rawArr[k]);
                                    rewriteIntentToCloneInPlace(clonedArr[k], activityLaunch);
                                }
                            }
                            args[i] = clonedArr;
                        } else if (arg instanceof Uri) {
                            args[i] = rewriteUriAuthorityToClone((Uri) arg);
                        } else if (Build.VERSION.SDK_INT >= 31 && arg != null
                                && "android.content.AttributionSource".equals(arg.getClass().getName())) {
                            args[i] = sanitizeAttributionSource(arg);
                        }
                    }

                    // publishContentProviders: 确保发往 system_server 的 ContentProviderHolder.info 的 packageName 与 authority 为分身真实标识
                    if ("publishContentProviders".equals(name) && args.length >= 2 && args[1] instanceof List) {
                        registerLocalProviderAliases();
                        publishedProvidersToRestore = new ArrayList<>();
                        for (Object holder : (List) args[1]) {
                            if (holder == null) continue;
                            Field infoField = findField(holder.getClass(), "info");
                            if (infoField != null) {
                                Object infoObj = infoField.get(holder);
                                if (infoObj instanceof ProviderInfo) {
                                    ProviderInfo pi = (ProviderInfo) infoObj;
                                    publishedProvidersToRestore.add(pi);
                                    pi.packageName = sClonePkg;
                                    if (pi.applicationInfo != null) {
                                        pi.applicationInfo.packageName = sClonePkg;
                                    }
                                    String savedCloneAuth = sProviderCloneAuthorityMap.get(pi);
                                    if (savedCloneAuth != null && !savedCloneAuth.isEmpty()) {
                                        pi.authority = savedCloneAuth;
                                    } else if (pi.authority != null) {
                                        pi.authority = mapOrigAuthorityToClone(pi.authority);
                                    }
                                }
                            }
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
                    // 若 registerReceiver 因自定义权限或 flag 抛出 SecurityException，清除权限参数后重试一次
                    if (name.startsWith("registerReceiver") && args != null) {
                        try {
                            for (int i = 2; i < args.length; i++) {
                                if (args[i] instanceof String && !sClonePkg.equals(args[i])) {
                                    args[i] = null;
                                }
                            }
                            return method.invoke(mBase, args);
                        } catch (Throwable ignored) {
                            return null;
                        }
                    }
                    if ("getHistoricalProcessExitReasons".equals(name)) {
                        return null;
                    }
                    if (!name.startsWith("startActivity")
                            && !name.startsWith("startActivities")
                            && !name.startsWith("startService")
                            && !name.startsWith("bindService")
                            && !name.startsWith("bindIsolatedService")
                            && !name.startsWith("getContentProvider")
                            && !name.startsWith("publishContentProviders")) {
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
                }
                throw target;
            } finally {
                if (publishedProvidersToRestore != null) {
                    for (ProviderInfo pi : publishedProvidersToRestore) {
                        pi.packageName = sOrigPkg;
                        if (pi.applicationInfo != null) {
                            pi.applicationInfo.packageName = sOrigPkg;
                        }
                        if (pi.authority != null) {
                            pi.authority = mapCloneAuthorityToOrig(pi.authority);
                        }
                    }
                    registerLocalProviderAliases();
                }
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
                } else if ("getServices".equals(name) || "getRunningServices".equals(name)) {
                    if (result instanceof List) {
                        for (Object item : (List) result) {
                            if (item instanceof ActivityManager.RunningServiceInfo) {
                                ActivityManager.RunningServiceInfo rsi = (ActivityManager.RunningServiceInfo) item;
                                if (rsi.service != null && sClonePkg.equals(rsi.service.getPackageName())) {
                                    rsi.service = new ComponentName(sOrigPkg, rsi.service.getClassName());
                                }
                                if (rsi.process != null && rsi.process.startsWith(sClonePkg)) {
                                    rsi.process = mapCloneProcessToOrig(rsi.process);
                                }
                                if (sClonePkg.equals(rsi.clientPackage)) {
                                    rsi.clientPackage = sOrigPkg;
                                }
                            }
                        }
                    }
                } else if (name.startsWith("getContentProvider") && result != null) {
                    wrapContentProviderHolder(result);
                    Field infoField = findField(result.getClass(), "info");
                    if (infoField != null) {
                        Object infoObj = infoField.get(result);
                        if (infoObj instanceof ProviderInfo) {
                            patchProviderInfoForInstall((ProviderInfo) infoObj);
                        }
                    }
                } else if ("getTasks".equals(name)
                        || "getRunningTasks".equals(name)
                        || "getRecentTasks".equals(name)
                        || "getTaskInfo".equals(name)
                        || "getAppTasks".equals(name)) {
                    sanitizeTaskInfoObject(result);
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
                            args[i] = sanitizeAttributionSource(args[i]);
                        }
                    }
                }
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
     * 通用系统服务 IInterface 代理（用于 NotificationManager / ContentService / AppOpsService / StorageManager / IContentProvider 等）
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
                            if (!isAlreadyClonePrefixed(str)) {
                                if (str.equals(sOrigPkg)) {
                                    args[i] = sClonePkg;
                                } else if (sOrigToCloneAuthority.containsKey(str)) {
                                    args[i] = sOrigToCloneAuthority.get(str);
                                } else if (str.contains("/Android/data/" + sOrigPkg + "/")) {
                                    args[i] = str.replace("/Android/data/" + sOrigPkg + "/", "/Android/data/" + sClonePkg + "/");
                                } else if (str.endsWith("/Android/data/" + sOrigPkg)) {
                                    args[i] = str.substring(0, str.length() - sOrigPkg.length()) + sClonePkg;
                                } else if (str.contains("/Android/obb/" + sOrigPkg)) {
                                    args[i] = str.replace("/Android/obb/" + sOrigPkg, "/Android/obb/" + sClonePkg);
                                } else if (str.contains("/Android/media/" + sOrigPkg)) {
                                    args[i] = str.replace("/Android/media/" + sOrigPkg, "/Android/media/" + sClonePkg);
                                }
                            }
                        } else if (arg instanceof ComponentName) {
                            ComponentName cn = (ComponentName) arg;
                            if (sOrigPkg.equals(cn.getPackageName())) {
                                args[i] = new ComponentName(sClonePkg, cn.getClassName());
                            }
                        } else if (arg instanceof Intent) {
                            Intent cloned = new Intent((Intent) arg);
                            rewriteIntentToCloneInPlace(cloned, false);
                            args[i] = cloned;
                        } else if (arg instanceof Uri) {
                            args[i] = rewriteUriAuthorityToClone((Uri) arg);
                        } else if (Build.VERSION.SDK_INT >= 31 && arg != null
                                && "android.content.AttributionSource".equals(arg.getClass().getName())) {
                            args[i] = sanitizeAttributionSource(arg);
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
                    if (retType.isArray()) {
                        return java.lang.reflect.Array.newInstance(retType.getComponentType(), 0);
                    }
                    return null;
                }
                throw target;
            }
        }
    }

    private static Application getCurrentApplication() {
        try {
            Object at = getActivityThread();
            if (at != null) {
                Field initAppField = findField(at.getClass(), "mInitialApplication");
                if (initAppField != null) {
                    Object app = initAppField.get(at);
                    if (app instanceof Application) {
                        return (Application) app;
                    }
                }
            }
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method curApp = atClass.getDeclaredMethod("currentApplication");
            curApp.setAccessible(true);
            Object app = curApp.invoke(null);
            if (app instanceof Application) {
                return (Application) app;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object getActivityThread() {
        Object cached = sCachedActivityThread;
        if (cached != null) return cached;
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method m = atClass.getDeclaredMethod("currentActivityThread");
            m.setAccessible(true);
            Object at = m.invoke(null);
            if (at != null) {
                sCachedActivityThread = at;
                return at;
            }
            Field f = findField(atClass, "sCurrentActivityThread");
            Object val = f != null ? f.get(null) : null;
            if (val != null) {
                sCachedActivityThread = val;
            }
            return val;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static volatile Field sNoSuchFieldSentinel = null;

    private static Field getNoSuchFieldSentinel() {
        Field sentinel = sNoSuchFieldSentinel;
        if (sentinel == null) {
            try {
                sentinel = CloneRuntimeBootstrap.class.getDeclaredField("sNoSuchFieldSentinel");
                sNoSuchFieldSentinel = sentinel;
            } catch (Throwable ignored) {
            }
        }
        return sentinel;
    }

    private static Field findField(Class<?> cls, String name) {
        if (cls == null || name == null) return null;
        String key = cls.getName() + "#" + name;
        Field cached = sFieldCache.get(key);
        if (cached != null) {
            return (cached == sNoSuchFieldSentinel) ? null : cached;
        }
        Class<?> curr = cls;
        while (curr != null && curr != Object.class) {
            try {
                Field f = curr.getDeclaredField(name);
                f.setAccessible(true);
                sFieldCache.put(key, f);
                return f;
            } catch (NoSuchFieldException ignored) {
                curr = curr.getSuperclass();
            }
        }
        Field sentinel = getNoSuchFieldSentinel();
        if (sentinel != null) {
            sFieldCache.put(key, sentinel);
        }
        return null;
    }
}
