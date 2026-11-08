package com.safematrix.cloner.runtime;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.VersionedPackage;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.Process;
import android.provider.Settings;
import android.webkit.WebView;

import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 灵境矩阵 · 独立分身运行时无感签名注入与缓存自愈引擎 (v1.5.0)
 *
 * 核心设计原则（同时解决「打开分身提示需要清除缓存/清除后闪退」与「分身登录提示手机网络不太顺畅」）：
 * 1. 保持分身进程 Context.getPackageName()、LoadedApk.mPackageName、ApplicationInfo.packageName、
 *    AttributionSource、ApplicationInfo.sourceDir 与分身真实安装环境 100% 一致：
 *    - 绝不篡改 sourceDir 为宿主未合并的 base.apk（确保 Split APK 的 Native SO、Flutter 资源、Atlas/SafeMode 100% 正常加载）；
 *    - 绝不篡改 LoadedApk.mPackageName（确保 Intent 跳转、ComponentName、AppOpsManager、PendingIntent、
 *      ActivityManager.getHistoricalProcessExitReasons 等全部匹配分身真实 Linux UID，零 SecurityException）；
 *    - 绝不用 Java Proxy 包装底层 ServiceManager IBinder（防止 JNI ibinderForJavaObject 校验崩溃）。
 * 2. 精准拦截 ActivityThread.sPackageManager (IPackageManager) 与 PackageInfo.CREATOR：
 *    - 当应用层或 Native 安全组件（如阿里 libsgmain.so / SecurityGuard / MtopSDK / 微信 / QQ）查询 PackageInfo 时，
 *      自动注入原版官方 RSA 签名证书 (GET_SIGNATURES & GET_SIGNING_CERTIFICATES)；
 *    - 配合编译期同步更新为分身包名的 resources.arsc，使 getIdentifier("yw_1222", "drawable", context.getPackageName())
 *      与签名校验 100% 匹配，彻底消除「手机网络不太顺畅」。
 * 3. 启动期自动自愈并补全 dataDir 下的 cache / code_cache / files / shared_prefs / databases 目录，
 *    自动清除旧版本遗留的 SafeMode 异常标记，彻底杜绝「提示需要清除缓存，清除缓存后闪退」。
 */
public final class CloneRuntimeBootstrap {

    private static final String CONFIG_ASSET_PATH = "assets/ljm_clone_config.properties";

    private static volatile boolean sEarlyInitialized = false;
    private static volatile boolean sFullyInstalled = false;

    private static String sOrigPkg = "";
    private static String sClonePkg = "";
    private static String sCloneSuffix = "";
    private static int sCloneIndex = 1;
    private static String sOrigSigHex = "";
    private static String sOrigAppComponentFactory = "";
    private static String sVirtualAndroidId = "";

    private static Signature[] sOrigSignatures = null;
    private static Object sOrigSigningInfo = null;
    private static Object sPackageManagerProxy = null;

    // origAuthority -> cloneAuthority
    private static final Map<String, String> sOrigToCloneAuthMap = new ConcurrentHashMap<>();
    // cloneAuthority -> origAuthority
    private static final Map<String, String> sCloneToOrigAuthMap = new ConcurrentHashMap<>();

    private CloneRuntimeBootstrap() {
    }

    public static String getOrigAppComponentFactory() {
        try {
            earlyInit();
        } catch (Throwable ignored) {
        }
        return sOrigAppComponentFactory;
    }

    public static synchronized void earlyInit() {
        if (sEarlyInitialized) {
            return;
        }
        sEarlyInitialized = true;
        try {
            exemptAllHiddenApis();
            loadCloneConfig(CloneRuntimeBootstrap.class.getClassLoader());
            initSignatures();
            hookParcelableCreators();
            hookPackageManager();
        } catch (Throwable ignored) {
        }
    }

    public static void onClassLoaderReady(ClassLoader cl, ApplicationInfo aInfo) {
        try {
            earlyInit();
            if (aInfo != null && aInfo.dataDir != null) {
                healDataDirectoriesAndLegacyState(new File(aInfo.dataDir));
            }
            if (sOrigPkg.isEmpty() && cl != null) {
                loadCloneConfig(cl);
                initSignatures();
            }
            hookPackageManager();
        } catch (Throwable ignored) {
        }
    }

    public static synchronized void installBeforeApplication(ClassLoader cl, String className) {
        try {
            earlyInit();
            if (sOrigPkg.isEmpty() && cl != null) {
                loadCloneConfig(cl);
                initSignatures();
            }
            ensureInstalled(cl);
        } catch (Throwable ignored) {
        }
    }

    public static synchronized void ensureInstalled(ClassLoader cl) {
        try {
            earlyInit();
            if (sOrigPkg.isEmpty() && cl != null) {
                loadCloneConfig(cl);
                initSignatures();
            }
            hookPackageManager();
            healBoundApplicationDirectories();
            if (sFullyInstalled) {
                return;
            }
            if (sOrigPkg.isEmpty() || sClonePkg.isEmpty()) {
                return;
            }
            sFullyInstalled = true;
            isolateDeviceIdentifiers();
            configureMultiProcessWebView();
        } catch (Throwable ignored) {
        }
    }

    public static void onApplicationInstantiated(Application app) {
        if (app == null) {
            return;
        }
        try {
            if (app.getApplicationInfo() != null && app.getApplicationInfo().dataDir != null) {
                healDataDirectoriesAndLegacyState(new File(app.getApplicationInfo().dataDir));
            }
            ensureContextPackageManagerHooked(app);
            registerLocalProviderAliases();
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                    try {
                        ensureContextPackageManagerHooked(activity);
                        registerLocalProviderAliases();
                    } catch (Throwable ignored) {
                    }
                }

                @Override
                public void onActivityStarted(Activity activity) {
                }

                @Override
                public void onActivityResumed(Activity activity) {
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
     * 1. 通过元反射豁免 Android 9.0 ~ 15 (API 28~35) 的 Hidden API 限制
     */
    private static void exemptAllHiddenApis() {
        if (Build.VERSION.SDK_INT < 28) {
            return;
        }
        try {
            Method forName = Class.class.getDeclaredMethod("forName", String.class);
            Method getDeclaredMethod = Class.class.getDeclaredMethod(
                    "getDeclaredMethod", String.class, Class[].class);
            Class<?> vmRuntimeClass = (Class<?>) forName.invoke(null, "dalvik.system.VMRuntime");
            Method getRuntime = (Method) getDeclaredMethod.invoke(
                    vmRuntimeClass, "getRuntime", new Class<?>[0]);
            Method setHiddenApiExemptions = (Method) getDeclaredMethod.invoke(
                    vmRuntimeClass, "setHiddenApiExemptions", new Class<?>[]{String[].class});
            Object vmRuntime = getRuntime.invoke(null);
            setHiddenApiExemptions.invoke(vmRuntime, new Object[]{new String[]{"L"}});
        } catch (Throwable ignored) {
        }
    }

    /**
     * 2. 加载 assets/ljm_clone_config.properties
     */
    private static void loadCloneConfig(ClassLoader cl) {
        if (!sOrigPkg.isEmpty() && !sClonePkg.isEmpty()) {
            return;
        }
        Properties props = new Properties();
        boolean loaded = false;

        if (cl != null) {
            try (InputStream is = cl.getResourceAsStream(CONFIG_ASSET_PATH)) {
                if (is != null) {
                    props.load(is);
                    loaded = true;
                }
            } catch (Throwable ignored) {
            }
        }

        if (!loaded) {
            try (InputStream is = CloneRuntimeBootstrap.class.getResourceAsStream("/" + CONFIG_ASSET_PATH)) {
                if (is != null) {
                    props.load(is);
                    loaded = true;
                }
            } catch (Throwable ignored) {
            }
        }

        if (!loaded) {
            try {
                Object activityThread = getActivityThread();
                if (activityThread != null) {
                    Object boundApp = getFieldValue(activityThread, "mBoundApplication");
                    if (boundApp != null) {
                        ApplicationInfo appInfo = (ApplicationInfo) getFieldValue(boundApp, "appInfo");
                        if (appInfo != null && appInfo.sourceDir != null) {
                            try (ZipFile zip = new ZipFile(appInfo.sourceDir)) {
                                ZipEntry entry = zip.getEntry(CONFIG_ASSET_PATH);
                                if (entry != null) {
                                    try (InputStream is = zip.getInputStream(entry)) {
                                        props.load(is);
                                        loaded = true;
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (!loaded) {
            return;
        }

        sOrigPkg = props.getProperty("origPkg", "").trim();
        sClonePkg = props.getProperty("clonePkg", "").trim();
        sCloneSuffix = props.getProperty("cloneSuffix", "ljm1").trim();
        try {
            sCloneIndex = Integer.parseInt(props.getProperty("cloneIndex", "1").trim());
        } catch (Throwable ignored) {
            sCloneIndex = 1;
        }
        sOrigSigHex = props.getProperty("origSigHex", "").trim();
        sOrigAppComponentFactory = props.getProperty("origAppComponentFactory", "").trim();
        sVirtualAndroidId = props.getProperty("virtualAndroidId", "").trim();

        String authMappingRaw = props.getProperty("authorityMap", "").trim();
        if (!authMappingRaw.isEmpty()) {
            String[] pairs = authMappingRaw.split("\\|\\|");
            for (String pair : pairs) {
                int eq = pair.indexOf('=');
                if (eq > 0 && eq < pair.length() - 1) {
                    String origAuth = pair.substring(0, eq).trim();
                    String cloneAuth = pair.substring(eq + 1).trim();
                    if (!origAuth.isEmpty() && !cloneAuth.isEmpty()) {
                        sOrigToCloneAuthMap.put(origAuth, cloneAuth);
                        sCloneToOrigAuthMap.put(cloneAuth, origAuth);
                    }
                }
            }
        }
    }

    /**
     * 3. 初始化原版应用的真实官方签名证书 (Signature[] 与 SigningInfo)
     */
    private static void initSignatures() {
        if (sOrigSignatures == null && !sOrigSigHex.isEmpty()) {
            try {
                String[] sigHexArray = sOrigSigHex.split(",");
                List<Signature> list = new ArrayList<>();
                for (String hex : sigHexArray) {
                    String trimmed = hex.trim();
                    if (!trimmed.isEmpty()) {
                        list.add(new Signature(trimmed));
                    }
                }
                if (!list.isEmpty()) {
                    sOrigSignatures = list.toArray(new Signature[0]);
                }
            } catch (Throwable ignored) {
            }
        }

        if (sOrigSignatures == null && !sOrigPkg.isEmpty()) {
            try {
                Class<?> atClass = Class.forName("android.app.ActivityThread");
                Method getPm = atClass.getDeclaredMethod("getPackageManager");
                getPm.setAccessible(true);
                Object rawPm = getPm.invoke(null);
                if (rawPm != null && !Proxy.isProxyClass(rawPm.getClass())) {
                    int userId = Process.myUid() / 100000;
                    PackageInfo livePkgInfo = invokeGetPackageInfoOnRawPm(rawPm, sOrigPkg, 64, userId);
                    if (livePkgInfo != null && livePkgInfo.signatures != null && livePkgInfo.signatures.length > 0) {
                        sOrigSignatures = livePkgInfo.signatures;
                    }
                    if (Build.VERSION.SDK_INT >= 28 && sOrigSigningInfo == null) {
                        PackageInfo liveCertInfo = invokeGetPackageInfoOnRawPm(
                                rawPm, sOrigPkg, 0x08000000, userId);
                        if (liveCertInfo != null) {
                            Object si = getFieldValue(liveCertInfo, "signingInfo");
                            if (si != null) {
                                sOrigSigningInfo = si;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (Build.VERSION.SDK_INT >= 28 && sOrigSigningInfo == null && sOrigSignatures != null) {
            sOrigSigningInfo = buildSigningInfo(sOrigSignatures);
        }
    }

    private static PackageInfo invokeGetPackageInfoOnRawPm(Object rawPm, String pkg, int flags, int userId) {
        for (Method m : rawPm.getClass().getMethods()) {
            if (!m.getName().equals("getPackageInfo")) continue;
            Class<?>[] pTypes = m.getParameterTypes();
            try {
                if (pTypes.length == 3 && pTypes[0] == String.class && pTypes[2] == int.class) {
                    if (pTypes[1] == long.class) {
                        return (PackageInfo) m.invoke(rawPm, pkg, (long) flags, userId);
                    } else if (pTypes[1] == int.class) {
                        return (PackageInfo) m.invoke(rawPm, pkg, flags, userId);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static Object buildSigningInfo(Signature[] sigs) {
        if (Build.VERSION.SDK_INT < 28 || sigs == null || sigs.length == 0) {
            return null;
        }
        String[] detailClassNames = new String[]{
                "android.content.pm.SigningDetails",
                "android.content.pm.PackageParser$SigningDetails"
        };
        for (String detailClassName : detailClassNames) {
            try {
                Class<?> signingDetailsClass = Class.forName(detailClassName);
                Object signingDetails = null;
                for (Constructor<?> c : signingDetailsClass.getDeclaredConstructors()) {
                    c.setAccessible(true);
                    Class<?>[] p = c.getParameterTypes();
                    if (p.length == 4 && p[0] == Signature[].class && p[1] == int.class) {
                        signingDetails = c.newInstance(sigs, 3, null, null);
                        break;
                    } else if (p.length == 2 && p[0] == Signature[].class && p[1] == int.class) {
                        signingDetails = c.newInstance(sigs, 3);
                        break;
                    }
                }
                if (signingDetails != null) {
                    Class<?> signingInfoClass = Class.forName("android.content.pm.SigningInfo");
                    Constructor<?> siCtor = signingInfoClass.getDeclaredConstructor(signingDetailsClass);
                    siCtor.setAccessible(true);
                    return siCtor.newInstance(signingDetails);
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /**
     * 4. Hook PackageInfo.CREATOR，仅注入官方签名证书，绝不修改 packageName 与 sourceDir
     */
    @SuppressWarnings("unchecked")
    private static void hookParcelableCreators() {
        try {
            Field pkgCreatorField = PackageInfo.class.getField("CREATOR");
            pkgCreatorField.setAccessible(true);
            final Parcelable.Creator<PackageInfo> origPkgCreator =
                    (Parcelable.Creator<PackageInfo>) pkgCreatorField.get(null);
            if (origPkgCreator != null && !(origPkgCreator instanceof PatchedPackageInfoCreator)) {
                Parcelable.Creator<PackageInfo> wrapped = new PatchedPackageInfoCreator(origPkgCreator);
                pkgCreatorField.set(null, wrapped);
                updateParcelCreatorsCache(PackageInfo.class, wrapped);
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static void updateParcelCreatorsCache(Class<?> targetClass, Parcelable.Creator<?> newCreator) {
        try {
            Field mCreatorsField = Parcel.class.getDeclaredField("mCreators");
            mCreatorsField.setAccessible(true);
            Map<ClassLoader, Map<String, Parcelable.Creator<?>>> mCreators =
                    (Map<ClassLoader, Map<String, Parcelable.Creator<?>>>) mCreatorsField.get(null);
            if (mCreators != null) {
                synchronized (mCreators) {
                    for (Map<String, Parcelable.Creator<?>> map : mCreators.values()) {
                        if (map != null && map.containsKey(targetClass.getName())) {
                            map.put(targetClass.getName(), newCreator);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static final class PatchedPackageInfoCreator implements Parcelable.Creator<PackageInfo> {
        private final Parcelable.Creator<PackageInfo> mOrig;

        PatchedPackageInfoCreator(Parcelable.Creator<PackageInfo> orig) {
            this.mOrig = orig;
        }

        @Override
        public PackageInfo createFromParcel(Parcel source) {
            PackageInfo info = mOrig.createFromParcel(source);
            patchPackageInfoSignatures(info);
            return info;
        }

        @Override
        public PackageInfo[] newArray(int size) {
            return mOrig.newArray(size);
        }
    }

    /**
     * 5. Hook ActivityThread.sPackageManager (IPackageManager)
     */
    private static void hookPackageManager() {
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method getPm = atClass.getDeclaredMethod("getPackageManager");
            getPm.setAccessible(true);
            Object rawPm = getPm.invoke(null);
            if (rawPm == null) {
                return;
            }
            if (Proxy.isProxyClass(rawPm.getClass())) {
                sPackageManagerProxy = rawPm;
                return;
            }
            Class<?> iPmInterface = Class.forName("android.content.pm.IPackageManager");
            Object proxy = Proxy.newProxyInstance(
                    iPmInterface.getClassLoader(),
                    new Class<?>[]{iPmInterface},
                    new PackageManagerInvocationHandler(rawPm)
            );
            Field sPmField = atClass.getDeclaredField("sPackageManager");
            sPmField.setAccessible(true);
            sPmField.set(null, proxy);
            sPackageManagerProxy = proxy;
        } catch (Throwable ignored) {
        }
    }

    private static void ensureContextPackageManagerHooked(Context context) {
        if (context == null) return;
        try {
            if (sPackageManagerProxy == null) {
                hookPackageManager();
            }
            if (sPackageManagerProxy == null) return;
            PackageManager pm = context.getPackageManager();
            if (pm != null) {
                Object currentPm = getFieldValue(pm, "mPM");
                if (currentPm != null && !Proxy.isProxyClass(currentPm.getClass())) {
                    setFieldValue(pm, "mPM", sPackageManagerProxy);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static final class PackageManagerInvocationHandler implements InvocationHandler {
        private final Object mBase;

        PackageManagerInvocationHandler(Object base) {
            this.mBase = base;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();

            try {
                if ("checkSignatures".equals(name) && args != null && args.length >= 2) {
                    if (isTargetPackageObj(args[0]) || isTargetPackageObj(args[1])) {
                        return PackageManager.SIGNATURE_MATCH;
                    }
                }
                if ("checkUidSignatures".equals(name) && args != null && args.length >= 2) {
                    int myUid = Process.myUid();
                    if ((args[0] instanceof Integer && (Integer) args[0] == myUid)
                            || (args[1] instanceof Integer && (Integer) args[1] == myUid)) {
                        return PackageManager.SIGNATURE_MATCH;
                    }
                }

                // 如果应用层硬编码传入 origPkg 查询包信息/安装源/UID，重定向到当前分身包 clonePkg 以防跨包可见性拦截
                if (args != null && !sOrigPkg.isEmpty() && !sClonePkg.isEmpty() && isPackageQueryMethod(name)) {
                    for (int i = 0; i < args.length; i++) {
                        Object arg = args[i];
                        if (arg instanceof String && sOrigPkg.equals(arg)) {
                            args[i] = sClonePkg;
                        } else if (Build.VERSION.SDK_INT >= 26 && arg instanceof VersionedPackage) {
                            VersionedPackage vp = (VersionedPackage) arg;
                            if (sOrigPkg.equals(vp.getPackageName())) {
                                long ver = Build.VERSION.SDK_INT >= 28
                                        ? vp.getLongVersionCode()
                                        : vp.getVersionCode();
                                args[i] = new VersionedPackage(sClonePkg, ver);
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
                throw e.getTargetException();
            }

            try {
                if (result instanceof PackageInfo) {
                    patchPackageInfoSignatures((PackageInfo) result);
                } else if ("getInstallerPackageName".equals(name)) {
                    if (result == null || ((result instanceof String) && ((String) result).isEmpty())) {
                        return "com.android.vending";
                    }
                }
            } catch (Throwable ignored) {
            }

            return result;
        }

        private boolean isPackageQueryMethod(String name) {
            return "getPackageInfo".equals(name)
                    || "getPackageInfoVersioned".equals(name)
                    || "getApplicationInfo".equals(name)
                    || "getPackageUid".equals(name)
                    || "getPackageGids".equals(name)
                    || "getInstallerPackageName".equals(name)
                    || "getInstallSourceInfo".equals(name);
        }
    }

    private static boolean isTargetPackageObj(Object obj) {
        return (obj instanceof String) && isTargetPackage((String) obj);
    }

    private static boolean isTargetPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return (!sClonePkg.isEmpty() && sClonePkg.equals(pkg))
                || (!sOrigPkg.isEmpty() && sOrigPkg.equals(pkg));
    }

    /**
     * 仅向 PackageInfo 注入原版官方签名证书 (signatures 与 signingInfo)，
     * 保持 packageName 与 applicationInfo.sourceDir 原样不变！
     */
    private static void patchPackageInfoSignatures(PackageInfo info) {
        if (info == null || !isTargetPackage(info.packageName)) {
            return;
        }
        if (sOrigSignatures == null) {
            initSignatures();
        }
        if (sOrigSignatures != null && sOrigSignatures.length > 0) {
            Signature[] copy = new Signature[sOrigSignatures.length];
            System.arraycopy(sOrigSignatures, 0, copy, 0, sOrigSignatures.length);
            info.signatures = copy;
        }
        if (Build.VERSION.SDK_INT >= 28 && sOrigSigningInfo != null) {
            setFieldValue(info, "signingInfo", sOrigSigningInfo);
        }
    }

    /**
     * 6. 修复并自愈分身数据目录结构，清理旧版本遗留的 SafeMode 崩溃标记
     *    （解决「打开分身后提示需要清除缓存，清除缓存后闪退」）
     */
    private static void healBoundApplicationDirectories() {
        try {
            Object activityThread = getActivityThread();
            if (activityThread == null) return;
            Object boundApp = getFieldValue(activityThread, "mBoundApplication");
            if (boundApp == null) return;
            ApplicationInfo appInfo = (ApplicationInfo) getFieldValue(boundApp, "appInfo");
            if (appInfo != null && appInfo.dataDir != null) {
                healDataDirectoriesAndLegacyState(new File(appInfo.dataDir));
            }
        } catch (Throwable ignored) {
        }
    }

    private static void healDataDirectoriesAndLegacyState(File dataDir) {
        if (dataDir == null) return;
        try {
            if (!dataDir.exists()) {
                dataDir.mkdirs();
            }
            // 确保 Android 标准子目录 100% 存在（修复 v1.4.0 误删目录导致的 ENOENT 缓存报错）
            File cacheDir = new File(dataDir, "cache");
            File codeCacheDir = new File(dataDir, "code_cache");
            File filesDir = new File(dataDir, "files");
            File spDir = new File(dataDir, "shared_prefs");
            File dbDir = new File(dataDir, "databases");

            if (!cacheDir.exists()) cacheDir.mkdirs();
            if (!codeCacheDir.exists()) codeCacheDir.mkdirs();
            if (!filesDir.exists()) filesDir.mkdirs();
            if (!spDir.exists()) spDir.mkdirs();
            if (!dbDir.exists()) dbDir.mkdirs();

            // 一次性清理旧版本引擎遗留的 SafeMode 计数与损坏的无线保镖缓存文件
            File markerFile = new File(filesDir, ".ljm_v105_healed");
            if (markerFile.exists()) {
                return;
            }

            File oldMarker = new File(dataDir, ".ljm_v104_clean");
            if (oldMarker.exists()) {
                oldMarker.delete();
            }

            // 仅清空 app_SGLib 内部旧文件，保留目录本身
            clearDirectoryChildren(new File(dataDir, "app_SGLib"));

            // 清理因旧版本崩溃触发的 SafeMode / CrashDefender 状态文件（保留正常登录账号数据）
            deleteCrashMarkerFiles(spDir);
            deleteCrashMarkerFiles(filesDir);
            deleteCrashMarkerFiles(cacheDir);

            markerFile.createNewFile();
        } catch (Throwable ignored) {
        }
    }

    private static void clearDirectoryChildren(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            deleteFileOrDirContents(child);
        }
    }

    private static void deleteFileOrDirContents(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File c : children) {
                    deleteFileOrDirContents(c);
                }
            }
        }
        try {
            file.delete();
        } catch (Throwable ignored) {
        }
    }

    private static void deleteCrashMarkerFiles(File dir) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            String lower = child.getName().toLowerCase(Locale.US);
            if (lower.contains("safemode")
                    || lower.contains("safe_mode")
                    || lower.contains("crash")
                    || lower.contains("tombstone")
                    || lower.contains("anr")) {
                deleteFileOrDirContents(child);
            }
        }
    }

    /**
     * 7. 在本进程的 ActivityThread.mLocalProvidersByName 与 FileProvider.sCache 中注册原版 Authority 别名
     */
    @SuppressWarnings("unchecked")
    public static void registerLocalProviderAliases() {
        if (sOrigPkg.isEmpty() || sClonePkg.isEmpty()) return;
        try {
            Object activityThread = getActivityThread();
            if (activityThread != null) {
                aliasProviderMapField(activityThread, "mLocalProvidersByName");
                aliasProviderMapField(activityThread, "mProviderMap");
            }
        } catch (Throwable ignored) {
        }

        aliasFileProviderCache("androidx.core.content.FileProvider");
        aliasFileProviderCache("android.support.v4.content.FileProvider");
    }

    @SuppressWarnings("unchecked")
    private static void aliasProviderMapField(Object activityThread, String fieldName) {
        try {
            Map<Object, Object> providerMap =
                    (Map<Object, Object>) getFieldValue(activityThread, fieldName);
            if (providerMap == null) return;
            synchronized (providerMap) {
                if (providerMap.isEmpty()) return;
                Map<Object, Object> additions = new HashMap<>();
                for (Map.Entry<Object, Object> entry : new ArrayList<>(providerMap.entrySet())) {
                    Object key = entry.getKey();
                    Object record = entry.getValue();
                    if (key == null || record == null) continue;
                    if (key instanceof String) {
                        String auth = (String) key;
                        String origAuth = mapCloneAuthToOrigAuth(auth);
                        if (origAuth != null && !providerMap.containsKey(origAuth)) {
                            additions.put(origAuth, record);
                        }
                    } else {
                        String auth = (String) getFieldValue(key, "authority");
                        Object userIdObj = getFieldValue(key, "userId");
                        if (auth != null && userIdObj instanceof Integer) {
                            String origAuth = mapCloneAuthToOrigAuth(auth);
                            if (origAuth != null) {
                                Constructor<?> ctor = key.getClass().getDeclaredConstructor(String.class, int.class);
                                ctor.setAccessible(true);
                                Object newKey = ctor.newInstance(origAuth, (Integer) userIdObj);
                                if (!providerMap.containsKey(newKey)) {
                                    additions.put(newKey, record);
                                }
                            }
                        }
                    }
                }
                if (!additions.isEmpty()) {
                    providerMap.putAll(additions);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static void aliasFileProviderCache(String className) {
        try {
            Class<?> fpClass = Class.forName(className, false, CloneRuntimeBootstrap.class.getClassLoader());
            Field sCacheField = fpClass.getDeclaredField("sCache");
            sCacheField.setAccessible(true);
            Map<String, Object> sCache = (Map<String, Object>) sCacheField.get(null);
            if (sCache != null) {
                synchronized (sCache) {
                    Map<String, Object> extra = new HashMap<>();
                    for (Map.Entry<String, Object> entry : sCache.entrySet()) {
                        String origAuth = mapCloneAuthToOrigAuth(entry.getKey());
                        if (origAuth != null && !sCache.containsKey(origAuth)) {
                            extra.put(origAuth, entry.getValue());
                        }
                    }
                    sCache.putAll(extra);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static String mapCloneAuthToOrigAuth(String auth) {
        if (auth == null) return null;
        String mapped = sCloneToOrigAuthMap.get(auth);
        if (mapped != null) return mapped;
        if (!sClonePkg.isEmpty() && auth.startsWith(sClonePkg + ".")) {
            return sOrigPkg + auth.substring(sClonePkg.length());
        }
        String suffixDot = "." + sCloneSuffix;
        if (!sCloneSuffix.isEmpty() && auth.endsWith(suffixDot)) {
            return auth.substring(0, auth.length() - suffixDot.length());
        }
        return null;
    }

    /**
     * 8. 为当前分身注入独立 ANDROID_ID 缓存，保证不同分身设备标识 100% 隔离
     */
    @SuppressWarnings("unchecked")
    private static void isolateDeviceIdentifiers() {
        if (sVirtualAndroidId.isEmpty()) return;
        try {
            Field cacheField = Settings.Secure.class.getDeclaredField("sNameValueCache");
            cacheField.setAccessible(true);
            Object nameValueCache = cacheField.get(null);
            if (nameValueCache != null) {
                Field mValuesField = nameValueCache.getClass().getDeclaredField("mValues");
                mValuesField.setAccessible(true);
                Map<String, String> mValues = (Map<String, String>) mValuesField.get(nameValueCache);
                if (mValues != null) {
                    mValues.put(Settings.Secure.ANDROID_ID, sVirtualAndroidId);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 9. Android 9+ 多进程 WebView 数据目录后缀自动隔离
     */
    private static void configureMultiProcessWebView() {
        if (Build.VERSION.SDK_INT < 28) return;
        try {
            String procName = Application.getProcessName();
            if (procName != null && procName.contains(":")) {
                String suffix = procName.replace(':', '_').replaceAll("[^a-zA-Z0-9_.]", "_");
                WebView.setDataDirectorySuffix(suffix);
            }
        } catch (Throwable ignored) {
        }
    }

    private static Object getActivityThread() {
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method currentAt = atClass.getDeclaredMethod("currentActivityThread");
            currentAt.setAccessible(true);
            Object at = currentAt.invoke(null);
            if (at != null) return at;
            Field sCurrentAt = atClass.getDeclaredField("sCurrentActivityThread");
            sCurrentAt.setAccessible(true);
            return sCurrentAt.get(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object getFieldValue(Object obj, String fieldName) {
        if (obj == null) return null;
        Class<?> curr = obj.getClass();
        while (curr != null && curr != Object.class) {
            try {
                Field f = curr.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException ignored) {
                curr = curr.getSuperclass();
            } catch (Throwable ignored) {
                break;
            }
        }
        return null;
    }

    private static void setFieldValue(Object obj, String fieldName, Object value) {
        if (obj == null) return;
        Class<?> curr = obj.getClass();
        while (curr != null && curr != Object.class) {
            try {
                Field f = curr.getDeclaredField(fieldName);
                f.setAccessible(true);
                f.set(obj, value);
                return;
            } catch (NoSuchFieldException ignored) {
                curr = curr.getSuperclass();
            } catch (Throwable ignored) {
                break;
            }
        }
    }
}
