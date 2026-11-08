package com.safematrix.cloner.runtime;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.content.ComponentName;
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
import android.view.WindowManager;
import android.webkit.WebView;

import java.io.File;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 灵境矩阵 · 独立分身运行时环境自愈与签名/包名协同引擎
 *
 * 解决分身登录提示「手机网络不太顺畅」及安全 SDK 校验失败的核心机制：
 * 1. 解锁 Android 9~15 Hidden API 反射限制。
 * 2. 注入原版宿主官方签名证书 (GET_SIGNATURES / GET_SIGNING_CERTIFICATES) 与原版 base.apk 路径，
 *    使阿里聚安全 (SecurityGuard / libsgmain.so / yw_1222.jpg)、MtopSDK、微信、QQ 等 V1/V2/V3 签名校验 100% 通过。
 * 3. 对应用层与 JNI 暴露原版包名 (origPkg)，同时通过全局 Binder / ServiceManager 动态代理
 *    在向 system_server 发起 IPC 调用时自动转换为分身真实包名 (clonePkg)，彻底杜绝 SecurityException。
 * 4. 自动映射本进程 ContentProvider 与 FileProvider 的双包名 Authority 别名，保证内部组件通信零感知。
 * 5. 为每个分身槽位固化独立的虚拟 ANDROID_ID，实现多开账号 100% 独立不串号。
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
    private static String sOrigSourceDir = "";
    private static boolean sOrigSourceDirReadable = false;
    private static String sOrigAppComponentFactory = "";
    private static String sVirtualAndroidId = "";

    private static Signature[] sOrigSignatures = null;
    private static Object sOrigSigningInfo = null;

    // origAuthority -> cloneAuthority
    private static final Map<String, String> sOrigToCloneAuthMap = new ConcurrentHashMap<>();
    // cloneAuthority -> origAuthority
    private static final Map<String, String> sCloneToOrigAuthMap = new ConcurrentHashMap<>();

    private static final Map<Class<?>, List<Field>> sParcelableFieldCache = new ConcurrentHashMap<>();

    private CloneRuntimeBootstrap() {
    }

    public static String getOrigAppComponentFactory() {
        earlyInit();
        return sOrigAppComponentFactory;
    }

    public static synchronized void earlyInit() {
        if (sEarlyInitialized) {
            return;
        }
        sEarlyInitialized = true;
        exemptAllHiddenApis();
        loadCloneConfig(CloneRuntimeBootstrap.class.getClassLoader());
        initSignaturesAndSourceDir();
        hookParcelableCreators();
        hookServiceManagerAndSingletons();
    }

    public static void onClassLoaderReady(ClassLoader cl, ApplicationInfo aInfo) {
        earlyInit();
        if (sOrigPkg.isEmpty() && cl != null) {
            loadCloneConfig(cl);
            initSignaturesAndSourceDir();
        }
    }

    public static synchronized void installBeforeApplication(ClassLoader cl, String className) {
        earlyInit();
        if (sOrigPkg.isEmpty() && cl != null) {
            loadCloneConfig(cl);
            initSignaturesAndSourceDir();
        }
        ensureInstalled(cl);
    }

    public static synchronized void ensureInstalled(ClassLoader cl) {
        earlyInit();
        if (sFullyInstalled) {
            return;
        }
        if (sOrigPkg.isEmpty() && cl != null) {
            loadCloneConfig(cl);
            initSignaturesAndSourceDir();
        }
        if (sOrigPkg.isEmpty() || sClonePkg.isEmpty()) {
            return;
        }
        sFullyInstalled = true;
        hookServiceManagerAndSingletons();
        patchActivityThreadAndBoundApplication();
        isolateDeviceIdentifiers();
        configureMultiProcessWebView();
    }

    public static void onApplicationInstantiated(Application app) {
        if (app == null) {
            return;
        }
        try {
            fixContextPackageFields(app);
            app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                    fixContextPackageFields(activity);
                    registerLocalProviderAliases();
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
            // 从当前 BoundApplication 的 APK 文件直接读取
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
        sOrigSourceDir = props.getProperty("origSourceDir", "").trim();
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
     * 3. 初始化原版应用的真实签名证书与真实 APK 路径（供 V1/V2/V3 签名校验使用）
     */
    private static void initSignaturesAndSourceDir() {
        // 先尝试从配置中的 hex 恢复原版证书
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

        // 再尝试实时向系统查询宿主原版 APK 的最新路径与签名（防止原版应用更新后路径变化）
        if (!sOrigPkg.isEmpty()) {
            try {
                Class<?> atClass = Class.forName("android.app.ActivityThread");
                Method getPm = atClass.getDeclaredMethod("getPackageManager");
                getPm.setAccessible(true);
                Object rawPm = getPm.invoke(null);
                if (rawPm != null && !Proxy.isProxyClass(rawPm.getClass())) {
                    int userId = Process.myUid() / 100000;
                    PackageInfo livePkgInfo = invokeGetPackageInfoOnRawPm(rawPm, sOrigPkg, 64, userId);
                    if (livePkgInfo != null) {
                        if (livePkgInfo.signatures != null && livePkgInfo.signatures.length > 0) {
                            sOrigSignatures = livePkgInfo.signatures;
                        }
                        if (livePkgInfo.applicationInfo != null
                                && livePkgInfo.applicationInfo.sourceDir != null) {
                            File f = new File(livePkgInfo.applicationInfo.sourceDir);
                            if (f.exists() && f.canRead()) {
                                sOrigSourceDir = f.getAbsolutePath();
                            }
                        }
                    }
                    if (Build.VERSION.SDK_INT >= 28) {
                        PackageInfo liveCertInfo = invokeGetPackageInfoOnRawPm(
                                rawPm, sOrigPkg, 0x08000000, userId);
                        if (liveCertInfo != null && liveCertInfo.signingInfo != null) {
                            sOrigSigningInfo = liveCertInfo.signingInfo;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (!sOrigSourceDir.isEmpty()) {
            try {
                File f = new File(sOrigSourceDir);
                sOrigSourceDirReadable = f.exists() && f.canRead() && f.length() > 1024;
            } catch (Throwable ignored) {
                sOrigSourceDirReadable = false;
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
        try {
            // Android 9 ~ 15 SigningDetails 内部结构反射构造
            Class<?> signingDetailsClass = Class.forName("android.content.pm.PackageParser$SigningDetails");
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
                Constructor<SigningInfo> siCtor = SigningInfo.class.getDeclaredConstructor(signingDetailsClass);
                siCtor.setAccessible(true);
                return siCtor.newInstance(signingDetails);
            }
        } catch (Throwable ignored) {
        }
        try {
            Class<?> signingDetailsClass = Class.forName("android.content.pm.SigningDetails");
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
                Constructor<SigningInfo> siCtor = SigningInfo.class.getDeclaredConstructor(signingDetailsClass);
                siCtor.setAccessible(true);
                return siCtor.newInstance(signingDetails);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 4. Hook PackageInfo.CREATOR 与 ApplicationInfo.CREATOR，
     *    即使安全 SDK 直接调用 IBinder.transact 反序列化 Parcel 也能拿到原版签名与包名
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

        try {
            Field appCreatorField = ApplicationInfo.class.getField("CREATOR");
            appCreatorField.setAccessible(true);
            final Parcelable.Creator<ApplicationInfo> origAppCreator =
                    (Parcelable.Creator<ApplicationInfo>) appCreatorField.get(null);
            if (origAppCreator != null && !(origAppCreator instanceof PatchedApplicationInfoCreator)) {
                Parcelable.Creator<ApplicationInfo> wrapped = new PatchedApplicationInfoCreator(origAppCreator);
                appCreatorField.set(null, wrapped);
                updateParcelCreatorsCache(ApplicationInfo.class, wrapped);
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static void updateParcelCreatorsCache(Class<?> cls, Parcelable.Creator<?> creator) {
        try {
            Field mCreatorsField = Parcel.class.getDeclaredField("mCreators");
            mCreatorsField.setAccessible(true);
            Map<ClassLoader, Map<String, Parcelable.Creator<?>>> mCreators =
                    (Map<ClassLoader, Map<String, Parcelable.Creator<?>>>) mCreatorsField.get(null);
            if (mCreators != null) {
                synchronized (mCreators) {
                    for (Map<String, Parcelable.Creator<?>> map : mCreators.values()) {
                        if (map != null) {
                            map.put(cls.getName(), creator);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static final class PatchedPackageInfoCreator implements Parcelable.Creator<PackageInfo> {
        private final Parcelable.Creator<PackageInfo> mBase;

        PatchedPackageInfoCreator(Parcelable.Creator<PackageInfo> base) {
            mBase = base;
        }

        @Override
        public PackageInfo createFromParcel(Parcel source) {
            PackageInfo info = mBase.createFromParcel(source);
            patchPackageInfoIfNeeded(info);
            return info;
        }

        @Override
        public PackageInfo[] newArray(int size) {
            return mBase.newArray(size);
        }
    }

    private static final class PatchedApplicationInfoCreator implements Parcelable.Creator<ApplicationInfo> {
        private final Parcelable.Creator<ApplicationInfo> mBase;

        PatchedApplicationInfoCreator(Parcelable.Creator<ApplicationInfo> base) {
            mBase = base;
        }

        @Override
        public ApplicationInfo createFromParcel(Parcel source) {
            ApplicationInfo info = mBase.createFromParcel(source);
            patchApplicationInfoIfNeeded(info);
            return info;
        }

        @Override
        public ApplicationInfo[] newArray(int size) {
            return mBase.newArray(size);
        }
    }

    /**
     * 5. Hook ServiceManager 与各大系统服务 Singleton
     */
    @SuppressWarnings("unchecked")
    private static void hookServiceManagerAndSingletons() {
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            Method getIServiceManager = smClass.getDeclaredMethod("getIServiceManager");
            getIServiceManager.setAccessible(true);
            final Object realSm = getIServiceManager.invoke(null);

            Field sSmField = smClass.getDeclaredField("sServiceManager");
            sSmField.setAccessible(true);
            if (realSm != null && !Proxy.isProxyClass(realSm.getClass())) {
                Class<?> ismClass = Class.forName("android.os.IServiceManager");
                Object proxiedSm = Proxy.newProxyInstance(
                        ismClass.getClassLoader(),
                        new Class<?>[]{ismClass},
                        new InvocationHandler() {
                            @Override
                            public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                                Object result;
                                try {
                                    result = method.invoke(realSm, args);
                                } catch (InvocationTargetException e) {
                                    throw e.getTargetException();
                                }
                                String mName = method.getName();
                                if ((mName.equals("getService") || mName.equals("checkService"))
                                        && result instanceof IBinder
                                        && args != null && args.length > 0 && args[0] instanceof String) {
                                    String serviceName = (String) args[0];
                                    return wrapServiceBinder(serviceName, (IBinder) result);
                                }
                                return result;
                            }
                        }
                );
                sSmField.set(null, proxiedSm);
            }

            // 包装 ServiceManager.sCache 中已缓存的 IBinder
            Field sCacheField = smClass.getDeclaredField("sCache");
            sCacheField.setAccessible(true);
            Map<String, IBinder> sCache = (Map<String, IBinder>) sCacheField.get(null);
            if (sCache != null) {
                for (Map.Entry<String, IBinder> entry : new ArrayList<>(sCache.entrySet())) {
                    String name = entry.getKey();
                    IBinder binder = entry.getValue();
                    if (binder != null) {
                        sCache.put(name, wrapServiceBinder(name, binder));
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // 包装 ActivityThread.sPackageManager
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Method getPm = atClass.getDeclaredMethod("getPackageManager");
            getPm.setAccessible(true);
            Object rawPm = getPm.invoke(null);
            if (rawPm instanceof IInterface) {
                Object wrappedPm = wrapIInterface((IInterface) rawPm, "package");
                Field sPmField = atClass.getDeclaredField("sPackageManager");
                sPmField.setAccessible(true);
                sPmField.set(null, wrappedPm);
            }
        } catch (Throwable ignored) {
        }

        // 包装 ActivityManager.IActivityManagerSingleton
        try {
            Class<?> amClass = Class.forName("android.app.ActivityManager");
            Field singletonField = amClass.getDeclaredField("IActivityManagerSingleton");
            singletonField.setAccessible(true);
            Object singleton = singletonField.get(null);
            wrapSingletonInstance(singleton, "activity");
        } catch (Throwable ignored) {
        }

        // 包装 ActivityTaskManager.IActivityTaskManagerSingleton (Android 10+)
        try {
            Class<?> atmClass = Class.forName("android.app.ActivityTaskManager");
            Field singletonField = atmClass.getDeclaredField("IActivityTaskManagerSingleton");
            singletonField.setAccessible(true);
            Object singleton = singletonField.get(null);
            wrapSingletonInstance(singleton, "activity_task");
        } catch (Throwable ignored) {
        }

        // 包装 WindowManagerGlobal
        try {
            Class<?> wmgClass = Class.forName("android.view.WindowManagerGlobal");
            Method getWms = wmgClass.getDeclaredMethod("getWindowManagerService");
            getWms.setAccessible(true);
            Object wms = getWms.invoke(null);
            if (wms instanceof IInterface) {
                Field wmsField = wmgClass.getDeclaredField("sWindowManagerService");
                wmsField.setAccessible(true);
                wmsField.set(null, wrapIInterface((IInterface) wms, "window"));
            }
        } catch (Throwable ignored) {
        }
    }

    private static void wrapSingletonInstance(Object singleton, String serviceName) {
        if (singleton == null) return;
        try {
            Class<?> singletonClass = Class.forName("android.util.Singleton");
            Method getMethod = singletonClass.getDeclaredMethod("get");
            getMethod.setAccessible(true);
            Object instance = getMethod.invoke(singleton);
            if (instance instanceof IInterface) {
                Field mInstanceField = singletonClass.getDeclaredField("mInstance");
                mInstanceField.setAccessible(true);
                mInstanceField.set(singleton, wrapIInterface((IInterface) instance, serviceName));
            }
        } catch (Throwable ignored) {
        }
    }

    private static IBinder wrapServiceBinder(final String serviceName, final IBinder realBinder) {
        if (realBinder == null || Proxy.isProxyClass(realBinder.getClass())) {
            return realBinder;
        }
        final Map<String, IInterface> localProxyCache = new ConcurrentHashMap<>();
        return (IBinder) Proxy.newProxyInstance(
                IBinder.class.getClassLoader(),
                new Class<?>[]{IBinder.class},
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                        if ("queryLocalInterface".equals(method.getName())
                                && args != null && args.length == 1 && args[0] instanceof String) {
                            String descriptor = (String) args[0];
                            IInterface cached = localProxyCache.get(descriptor);
                            if (cached != null) {
                                return cached;
                            }
                            IInterface wrapped = createSystemServiceProxy(serviceName, descriptor, realBinder);
                            if (wrapped != null) {
                                localProxyCache.put(descriptor, wrapped);
                                return wrapped;
                            }
                        }
                        try {
                            return method.invoke(realBinder, args);
                        } catch (InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    }
                }
        );
    }

    private static IInterface createSystemServiceProxy(
            String serviceName,
            String descriptor,
            IBinder realBinder
    ) {
        try {
            IInterface realLocal = realBinder.queryLocalInterface(descriptor);
            if (realLocal != null) {
                return wrapIInterface(realLocal, serviceName);
            }

            IInterface realRemote = null;
            if ("android.content.IContentProvider".equals(descriptor)) {
                Class<?> cpnClass = Class.forName("android.content.ContentProviderNative");
                Method asInterface = cpnClass.getDeclaredMethod("asInterface", IBinder.class);
                asInterface.setAccessible(true);
                realRemote = (IInterface) asInterface.invoke(null, realBinder);
            } else {
                Class<?> stubClass = findClassSafe(descriptor + "$Stub");
                if (stubClass != null) {
                    Method asInterface = stubClass.getDeclaredMethod("asInterface", IBinder.class);
                    asInterface.setAccessible(true);
                    realRemote = (IInterface) asInterface.invoke(null, realBinder);
                }
            }
            if (realRemote != null) {
                return wrapIInterface(realRemote, serviceName);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static IInterface wrapIInterface(final IInterface realInterface, final String serviceName) {
        if (realInterface == null || Proxy.isProxyClass(realInterface.getClass())) {
            return realInterface;
        }
        List<Class<?>> interfaces = getAllInterfaces(realInterface.getClass());
        if (!interfaces.contains(IInterface.class)) {
            interfaces.add(IInterface.class);
        }
        ClassLoader cl = realInterface.getClass().getClassLoader();
        if (cl == null) {
            cl = CloneRuntimeBootstrap.class.getClassLoader();
        }
        return (IInterface) Proxy.newProxyInstance(
                cl,
                interfaces.toArray(new Class<?>[0]),
                new SystemServiceInvocationHandler(realInterface, serviceName)
        );
    }

    private static List<Class<?>> getAllInterfaces(Class<?> cls) {
        List<Class<?>> result = new ArrayList<>();
        Class<?> current = cls;
        while (current != null && current != Object.class) {
            for (Class<?> ifc : current.getInterfaces()) {
                if (!result.contains(ifc)) {
                    result.add(ifc);
                }
            }
            current = current.getSuperclass();
        }
        return result;
    }

    private static Class<?> findClassSafe(String name) {
        try {
            return Class.forName(name);
        } catch (Throwable ignored) {
        }
        try {
            ClassLoader cl = Thread.currentThread().getContextClassLoader();
            if (cl != null) {
                return Class.forName(name, false, cl);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 全局系统服务 IPC 代理处理器：
     * - 发送给 system_server 前：将参数中的 origPkg 自动转换为 clonePkg
     * - 从 system_server 返回后：将 PackageInfo / ApplicationInfo / ComponentInfo 还原为 origPkg 并注入官方签名
     */
    private static final class SystemServiceInvocationHandler implements InvocationHandler {
        private final IInterface mRealService;
        private final String mServiceName;

        SystemServiceInvocationHandler(IInterface realService, String serviceName) {
            mRealService = realService;
            mServiceName = serviceName != null ? serviceName : "";
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String methodName = method.getName();
            if ("asBinder".equals(methodName)) {
                return mRealService.asBinder();
            }

            if ("publishContentProviders".equals(methodName)) {
                registerLocalProviderAliases();
            }

            // 特殊处理签名比对方法
            if ("checkSignatures".equals(methodName) || "checkUidSignatures".equals(methodName)) {
                return PackageManager.SIGNATURE_MATCH;
            }

            if (args != null && !sOrigPkg.isEmpty() && !sClonePkg.isEmpty()) {
                sanitizeArgsArray(methodName, args);
            }

            Object result;
            try {
                result = method.invoke(mRealService, args);
            } catch (InvocationTargetException e) {
                throw e.getTargetException();
            }

            return patchResultFromSystemServer(methodName, result);
        }

        private void sanitizeArgsArray(String methodName, Object[] args) {
            for (int i = 0; i < args.length; i++) {
                args[i] = sanitizeSingleArg(methodName, args[i]);
            }
        }

        @SuppressWarnings("unchecked")
        private Object sanitizeSingleArg(String methodName, Object arg) {
            if (arg == null) {
                return null;
            }
            if (arg instanceof String) {
                String str = (String) arg;
                if (str.equals(sOrigPkg)) {
                    return sClonePkg;
                }
                String mappedAuth = sOrigToCloneAuthMap.get(str);
                if (mappedAuth != null) {
                    return mappedAuth;
                }
                if ((methodName.contains("Provider") || methodName.contains("provider"))
                        && str.startsWith(sOrigPkg + ".")) {
                    return sClonePkg + str.substring(sOrigPkg.length());
                }
                return str;
            }

            if (arg instanceof String[]) {
                String[] arr = (String[]) arg;
                for (int i = 0; i < arr.length; i++) {
                    if (sOrigPkg.equals(arr[i])) {
                        arr[i] = sClonePkg;
                    }
                }
                return arr;
            }

            if (arg instanceof ComponentName) {
                ComponentName cn = (ComponentName) arg;
                if (sOrigPkg.equals(cn.getPackageName())) {
                    return new ComponentName(sClonePkg, cn.getClassName());
                }
                return cn;
            }

            if (arg instanceof Intent) {
                sanitizeIntent((Intent) arg);
                return arg;
            }

            if (arg instanceof Intent[]) {
                for (Intent intent : (Intent[]) arg) {
                    sanitizeIntent(intent);
                }
                return arg;
            }

            if (arg instanceof Uri) {
                return sanitizeUri((Uri) arg);
            }

            if (arg instanceof Uri[]) {
                Uri[] uris = (Uri[]) arg;
                for (int i = 0; i < uris.length; i++) {
                    uris[i] = sanitizeUri(uris[i]);
                }
                return uris;
            }

            if (arg instanceof WindowManager.LayoutParams) {
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) arg;
                if (sOrigPkg.equals(lp.packageName)) {
                    lp.packageName = sClonePkg;
                }
                return lp;
            }

            String clsName = arg.getClass().getName();
            if ("android.content.AttributionSource".equals(clsName)) {
                sanitizeAttributionSource(arg);
                return arg;
            }

            if ("android.app.ContentProviderHolder".equals(clsName)) {
                sanitizeContentProviderHolderForPublish(arg);
                return arg;
            }

            if (arg instanceof List<?>) {
                List<Object> list = (List<Object>) arg;
                for (int i = 0; i < list.size(); i++) {
                    Object item = list.get(i);
                    if (item != null) {
                        sanitizeSingleArg(methodName, item);
                    }
                }
                return arg;
            }

            if (arg instanceof Parcelable && !(arg instanceof Bundle)) {
                sanitizeGenericParcelable(arg);
            }

            return arg;
        }
    }

    private static void sanitizeIntent(Intent intent) {
        if (intent == null) return;
        try {
            ComponentName cn = intent.getComponent();
            if (cn != null && sOrigPkg.equals(cn.getPackageName())) {
                intent.setComponent(new ComponentName(sClonePkg, cn.getClassName()));
            }
            if (sOrigPkg.equals(intent.getPackage())) {
                intent.setPackage(sClonePkg);
            }
            Uri data = intent.getData();
            if (data != null) {
                Uri newUri = sanitizeUri(data);
                if (newUri != data) {
                    intent.setDataAndType(newUri, intent.getType());
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static Uri sanitizeUri(Uri uri) {
        if (uri == null) return null;
        try {
            if ("content".equals(uri.getScheme())) {
                String auth = uri.getAuthority();
                if (auth != null) {
                    String mapped = sOrigToCloneAuthMap.get(auth);
                    if (mapped == null && auth.startsWith(sOrigPkg + ".")) {
                        mapped = sClonePkg + auth.substring(sOrigPkg.length());
                    }
                    if (mapped != null && !mapped.equals(auth)) {
                        return uri.buildUpon().authority(mapped).build();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return uri;
    }

    private static void sanitizeAttributionSource(Object attrSource) {
        if (attrSource == null) return;
        try {
            Object state = getFieldValue(attrSource, "mAttributionSourceState");
            if (state != null) {
                Object pkg = getFieldValue(state, "packageName");
                if (sOrigPkg.equals(pkg)) {
                    setFieldValue(state, "packageName", sClonePkg);
                }
                Object nextArr = getFieldValue(state, "next");
                if (nextArr instanceof Object[]) {
                    for (Object nextState : (Object[]) nextArr) {
                        if (nextState != null && sOrigPkg.equals(getFieldValue(nextState, "packageName"))) {
                            setFieldValue(nextState, "packageName", sClonePkg);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void sanitizeContentProviderHolderForPublish(Object holder) {
        if (holder == null) return;
        try {
            ProviderInfo info = (ProviderInfo) getFieldValue(holder, "info");
            if (info != null) {
                if (sOrigPkg.equals(info.packageName)) {
                    info.packageName = sClonePkg;
                }
                if (info.applicationInfo != null && sOrigPkg.equals(info.applicationInfo.packageName)) {
                    info.applicationInfo.packageName = sClonePkg;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void sanitizeGenericParcelable(Object parcelable) {
        if (parcelable == null) return;
        Class<?> cls = parcelable.getClass();
        List<Field> fields = sParcelableFieldCache.get(cls);
        if (fields == null) {
            fields = new ArrayList<>();
            Class<?> curr = cls;
            while (curr != null && curr != Object.class) {
                for (Field f : curr.getDeclaredFields()) {
                    Class<?> t = f.getType();
                    String fName = f.getName();
                    if (t == ComponentName.class
                            || "android.content.AttributionSource".equals(t.getName())
                            || (t == String.class && isPackageNameFieldName(fName))
                            || (t == String[].class && "mNames".equals(fName))) {
                        f.setAccessible(true);
                        fields.add(f);
                    }
                }
                curr = curr.getSuperclass();
            }
            sParcelableFieldCache.put(cls, fields);
        }

        for (Field f : fields) {
            try {
                Object val = f.get(parcelable);
                if (val == null) continue;
                if (val instanceof String) {
                    if (sOrigPkg.equals(val)) {
                        f.set(parcelable, sClonePkg);
                    }
                } else if (val instanceof ComponentName) {
                    ComponentName cn = (ComponentName) val;
                    if (sOrigPkg.equals(cn.getPackageName())) {
                        f.set(parcelable, new ComponentName(sClonePkg, cn.getClassName()));
                    }
                } else if ("android.content.AttributionSource".equals(val.getClass().getName())) {
                    sanitizeAttributionSource(val);
                } else if (val instanceof String[]) {
                    String[] arr = (String[]) val;
                    for (int i = 0; i < arr.length; i++) {
                        if (sOrigPkg.equals(arr[i])) {
                            arr[i] = sClonePkg;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean isPackageNameFieldName(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase();
        return lower.contains("packagename")
                || lower.contains("callingpkg")
                || lower.contains("callingpackage")
                || lower.contains("oppkg")
                || lower.equals("pkg")
                || lower.equals("mpkg");
    }

    /**
     * 对 system_server 返回的结果进行还原与签名注入
     */
    private static Object patchResultFromSystemServer(String methodName, Object result) {
        if (result == null) {
            return null;
        }
        try {
            if (result instanceof PackageInfo) {
                patchPackageInfoIfNeeded((PackageInfo) result);
                return result;
            }
            if (result instanceof ApplicationInfo) {
                patchApplicationInfoIfNeeded((ApplicationInfo) result);
                return result;
            }
            if (result instanceof ComponentInfo) {
                patchComponentInfoIfNeeded((ComponentInfo) result);
                return result;
            }
            if (result instanceof ResolveInfo) {
                patchResolveInfoIfNeeded((ResolveInfo) result);
                return result;
            }
            if (result instanceof ActivityManager.RunningAppProcessInfo) {
                patchRunningAppProcessInfo((ActivityManager.RunningAppProcessInfo) result);
                return result;
            }
            if (result instanceof ActivityManager.RunningTaskInfo) {
                patchRunningTaskInfo((ActivityManager.RunningTaskInfo) result);
                return result;
            }
            if (result instanceof ActivityManager.RecentTaskInfo) {
                patchRecentTaskInfo((ActivityManager.RecentTaskInfo) result);
                return result;
            }
            if (result instanceof String[] && "getPackagesForUid".equals(methodName)) {
                String[] pkgs = (String[]) result;
                for (int i = 0; i < pkgs.length; i++) {
                    if (sClonePkg.equals(pkgs[i])) {
                        pkgs[i] = sOrigPkg;
                    }
                }
                return pkgs;
            }
            if ("getNameForUid".equals(methodName) && result instanceof String) {
                String name = (String) result;
                if (sClonePkg.equals(name)) {
                    return sOrigPkg;
                }
                if (name.startsWith(sClonePkg + ":")) {
                    return sOrigPkg + name.substring(sClonePkg.length());
                }
            }
            if ("getInstallerPackageName".equals(methodName) && result instanceof String) {
                String installer = (String) result;
                if (installer.isEmpty() || installer.contains("safematrix")) {
                    return "com.android.vending";
                }
            }

            String clsName = result.getClass().getName();
            if ("android.app.ContentProviderHolder".equals(clsName)) {
                Object provider = getFieldValue(result, "provider");
                if (provider instanceof IInterface && !Proxy.isProxyClass(provider.getClass())) {
                    setFieldValue(result, "provider", wrapIInterface((IInterface) provider, "content_provider"));
                }
                ProviderInfo cpi = (ProviderInfo) getFieldValue(result, "info");
                if (cpi != null) {
                    patchComponentInfoIfNeeded(cpi);
                }
                return result;
            }

            if ("android.content.pm.ParceledListSlice".equals(clsName)) {
                Method getList = result.getClass().getMethod("getList");
                Object listObj = getList.invoke(result);
                if (listObj instanceof List<?>) {
                    for (Object item : (List<?>) listObj) {
                        patchResultFromSystemServer(methodName, item);
                    }
                }
                return result;
            }

            if (result instanceof List<?>) {
                for (Object item : (List<?>) result) {
                    patchResultFromSystemServer(methodName, item);
                }
                return result;
            }

            if (result instanceof IInterface && !Proxy.isProxyClass(result.getClass())) {
                return wrapIInterface((IInterface) result, methodName);
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    private static void patchPackageInfoIfNeeded(PackageInfo info) {
        if (info == null || sOrigPkg.isEmpty()) return;
        if (sClonePkg.equals(info.packageName) || sOrigPkg.equals(info.packageName)) {
            info.packageName = sOrigPkg;
            if (sOrigSignatures != null && sOrigSignatures.length > 0) {
                info.signatures = sOrigSignatures.clone();
            }
            if (Build.VERSION.SDK_INT >= 28 && sOrigSigningInfo != null) {
                info.signingInfo = (SigningInfo) sOrigSigningInfo;
            }
            if (info.applicationInfo != null) {
                patchApplicationInfoIfNeeded(info.applicationInfo);
            }
            if (info.activities != null) {
                for (ActivityInfo ai : info.activities) patchComponentInfoIfNeeded(ai);
            }
            if (info.services != null) {
                for (ServiceInfo si : info.services) patchComponentInfoIfNeeded(si);
            }
            if (info.receivers != null) {
                for (ActivityInfo ri : info.receivers) patchComponentInfoIfNeeded(ri);
            }
            if (info.providers != null) {
                for (ProviderInfo pi : info.providers) patchComponentInfoIfNeeded(pi);
            }
        }
    }

    private static void patchApplicationInfoIfNeeded(ApplicationInfo appInfo) {
        if (appInfo == null || sOrigPkg.isEmpty()) return;
        if (sClonePkg.equals(appInfo.packageName) || sOrigPkg.equals(appInfo.packageName)) {
            appInfo.packageName = sOrigPkg;
            if (sOrigSourceDirReadable && !sOrigSourceDir.isEmpty() && sFullyInstalled) {
                appInfo.sourceDir = sOrigSourceDir;
                appInfo.publicSourceDir = sOrigSourceDir;
            }
            if (appInfo.processName != null && appInfo.processName.startsWith(sClonePkg)) {
                appInfo.processName = sOrigPkg + appInfo.processName.substring(sClonePkg.length());
            }
        }
    }

    private static void patchComponentInfoIfNeeded(ComponentInfo compInfo) {
        if (compInfo == null || sOrigPkg.isEmpty()) return;
        if (sClonePkg.equals(compInfo.packageName) || sOrigPkg.equals(compInfo.packageName)) {
            compInfo.packageName = sOrigPkg;
            if (compInfo.applicationInfo != null) {
                patchApplicationInfoIfNeeded(compInfo.applicationInfo);
            }
            if (compInfo.processName != null && compInfo.processName.startsWith(sClonePkg)) {
                compInfo.processName = sOrigPkg + compInfo.processName.substring(sClonePkg.length());
            }
        }
    }

    private static void patchResolveInfoIfNeeded(ResolveInfo resolveInfo) {
        if (resolveInfo == null) return;
        if (resolveInfo.activityInfo != null) patchComponentInfoIfNeeded(resolveInfo.activityInfo);
        if (resolveInfo.serviceInfo != null) patchComponentInfoIfNeeded(resolveInfo.serviceInfo);
        if (resolveInfo.providerInfo != null) patchComponentInfoIfNeeded(resolveInfo.providerInfo);
    }

    private static void patchRunningAppProcessInfo(ActivityManager.RunningAppProcessInfo info) {
        if (info == null || sOrigPkg.isEmpty()) return;
        if (info.processName != null && info.processName.startsWith(sClonePkg)) {
            info.processName = sOrigPkg + info.processName.substring(sClonePkg.length());
        }
        if (info.pkgList != null) {
            for (int i = 0; i < info.pkgList.length; i++) {
                if (sClonePkg.equals(info.pkgList[i])) {
                    info.pkgList[i] = sOrigPkg;
                }
            }
        }
    }

    private static void patchRunningTaskInfo(ActivityManager.RunningTaskInfo info) {
        if (info == null || sOrigPkg.isEmpty()) return;
        if (info.baseActivity != null && sClonePkg.equals(info.baseActivity.getPackageName())) {
            info.baseActivity = new ComponentName(sOrigPkg, info.baseActivity.getClassName());
        }
        if (info.topActivity != null && sClonePkg.equals(info.topActivity.getPackageName())) {
            info.topActivity = new ComponentName(sOrigPkg, info.topActivity.getClassName());
        }
    }

    private static void patchRecentTaskInfo(ActivityManager.RecentTaskInfo info) {
        if (info == null || sOrigPkg.isEmpty()) return;
        if (info.baseActivity != null && sClonePkg.equals(info.baseActivity.getPackageName())) {
            info.baseActivity = new ComponentName(sOrigPkg, info.baseActivity.getClassName());
        }
        if (info.topActivity != null && sClonePkg.equals(info.topActivity.getPackageName())) {
            info.topActivity = new ComponentName(sOrigPkg, info.topActivity.getClassName());
        }
        if (info.origActivity != null && sClonePkg.equals(info.origActivity.getPackageName())) {
            info.origActivity = new ComponentName(sOrigPkg, info.origActivity.getClassName());
        }
        Object realAct = getFieldValue(info, "realActivity");
        if (realAct instanceof ComponentName) {
            ComponentName cn = (ComponentName) realAct;
            if (sClonePkg.equals(cn.getPackageName())) {
                setFieldValue(info, "realActivity", new ComponentName(sOrigPkg, cn.getClassName()));
            }
        }
    }

    /**
     * 6. 修正 ActivityThread、mBoundApplication 与 LoadedApk 中的包名与原版 APK 签名路径
     */
    @SuppressWarnings("unchecked")
    private static void patchActivityThreadAndBoundApplication() {
        try {
            Object activityThread = getActivityThread();
            if (activityThread == null) return;

            Object boundApp = getFieldValue(activityThread, "mBoundApplication");
            if (boundApp != null) {
                ApplicationInfo appInfo = (ApplicationInfo) getFieldValue(boundApp, "appInfo");
                if (appInfo != null) {
                    if (appInfo.dataDir != null) {
                        cleanLegacyCorruptedSecurityCacheIfNeeded(appInfo.dataDir);
                    }
                    appInfo.packageName = sOrigPkg;
                    if (sOrigSourceDirReadable && !sOrigSourceDir.isEmpty()) {
                        appInfo.sourceDir = sOrigSourceDir;
                        appInfo.publicSourceDir = sOrigSourceDir;
                    }
                    if (appInfo.processName != null && appInfo.processName.startsWith(sClonePkg)) {
                        appInfo.processName = sOrigPkg + appInfo.processName.substring(sClonePkg.length());
                    }
                }

                String procName = (String) getFieldValue(boundApp, "processName");
                if (procName != null && procName.startsWith(sClonePkg)) {
                    String newProcName = sOrigPkg + procName.substring(sClonePkg.length());
                    setFieldValue(boundApp, "processName", newProcName);
                    try {
                        Method setArgV0 = Process.class.getDeclaredMethod("setArgV0", String.class);
                        setArgV0.setAccessible(true);
                        setArgV0.invoke(null, newProcName);
                    } catch (Throwable ignored) {
                    }
                }

                Object loadedApk = getFieldValue(boundApp, "info");
                if (loadedApk != null) {
                    patchLoadedApk(loadedApk);
                }

                List<ProviderInfo> providers = (List<ProviderInfo>) getFieldValue(boundApp, "providers");
                if (providers != null) {
                    for (ProviderInfo cpi : providers) {
                        if (cpi != null) {
                            cpi.packageName = sOrigPkg;
                            if (cpi.applicationInfo != null) {
                                cpi.applicationInfo.packageName = sOrigPkg;
                            }
                        }
                    }
                }
            }

            // 在 ActivityThread.mPackages 中同时注册 origPkg 和 clonePkg
            Map<String, WeakReference<?>> mPackages =
                    (Map<String, WeakReference<?>>) getFieldValue(activityThread, "mPackages");
            if (mPackages != null) {
                WeakReference<?> ref = mPackages.get(sClonePkg);
                if (ref != null && ref.get() != null) {
                    patchLoadedApk(ref.get());
                    mPackages.put(sOrigPkg, ref);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 当旧版分身（v1.2/v1.3）覆盖升级到 v1.4.0 时，首次启动自动清理旧版因签名/资源包名不一致而残留的错误安全缓存，
     * 并在完成后写入持久化标记，后续启动不再清理以 100% 保留已登录账号状态。
     */
    private static void cleanLegacyCorruptedSecurityCacheIfNeeded(String dataDirPath) {
        if (dataDirPath == null || dataDirPath.isEmpty()) return;
        try {
            File dataDir = new File(dataDirPath);
            if (!dataDir.exists() || !dataDir.isDirectory()) return;
            File marker = new File(dataDir, ".ljm_v104_netfix_done");
            if (marker.exists()) {
                return;
            }
            String[] staleDirs = new String[]{
                    "app_SGLib",
                    "app_accs",
                    "cache",
                    "code_cache",
                    "files",
                    "shared_prefs",
                    "databases",
                    "app_webview"
            };
            for (String dirName : staleDirs) {
                File sub = new File(dataDir, dirName);
                if (sub.exists()) {
                    deleteRecursively(sub);
                }
            }
            marker.createNewFile();
        } catch (Throwable ignored) {
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        try {
            file.delete();
        } catch (Throwable ignored) {
        }
    }

    private static void patchLoadedApk(Object loadedApk) {
        if (loadedApk == null) return;
        try {
            setFieldValue(loadedApk, "mPackageName", sOrigPkg);
            // 将 mAppDir 指向真实签名的原版 base.apk（供 context.getPackageCodePath() 的 V2/V3 签名校验使用），
            // 同时保留 mResDir 指向当前分身 APK（保证 Resources / AssetManager 100% 正常读取）
            if (sOrigSourceDirReadable && !sOrigSourceDir.isEmpty()) {
                setFieldValue(loadedApk, "mAppDir", sOrigSourceDir);
            }
            ApplicationInfo aInfo = (ApplicationInfo) getFieldValue(loadedApk, "mApplicationInfo");
            if (aInfo != null) {
                aInfo.packageName = sOrigPkg;
                if (sOrigSourceDirReadable && !sOrigSourceDir.isEmpty()) {
                    aInfo.sourceDir = sOrigSourceDir;
                    aInfo.publicSourceDir = sOrigSourceDir;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 确保 ContextImpl 的 mBasePackageName / mOpPackageName / mAttributionSource 保持为 clonePkg，
     * 而 getPackageName() (来自 LoadedApk.mPackageName) 返回 origPkg。
     */
    private static void fixContextPackageFields(Context context) {
        Context current = context;
        while (current instanceof ContextWrapper) {
            current = ((ContextWrapper) current).getBaseContext();
        }
        if (current == null) return;
        try {
            setFieldValue(current, "mBasePackageName", sClonePkg);
            setFieldValue(current, "mOpPackageName", sClonePkg);
            if (Build.VERSION.SDK_INT >= 31) {
                Object attrSource = getFieldValue(current, "mAttributionSource");
                if (attrSource != null) {
                    sanitizeAttributionSource(attrSource);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 7. 在本进程的 ActivityThread.mLocalProvidersByName 与 FileProvider.sCache 中注册原版 Authority 别名
     */
    @SuppressWarnings("unchecked")
    public static void registerLocalProviderAliases() {
        try {
            Object activityThread = getActivityThread();
            if (activityThread != null) {
                Map<Object, Object> localProviders =
                        (Map<Object, Object>) getFieldValue(activityThread, "mLocalProvidersByName");
                if (localProviders != null && !localProviders.isEmpty()) {
                    Map<Object, Object> additions = new HashMap<>();
                    for (Map.Entry<Object, Object> entry : new ArrayList<>(localProviders.entrySet())) {
                        Object key = entry.getKey();
                        Object record = entry.getValue();
                        if (key == null || record == null) continue;
                        if (key instanceof String) {
                            String auth = (String) key;
                            String origAuth = mapCloneAuthToOrigAuth(auth);
                            if (origAuth != null && !localProviders.containsKey(origAuth)) {
                                additions.put(origAuth, record);
                            }
                        } else {
                            // Android 7.0+ ProviderKey(String authority, int userId)
                            String auth = (String) getFieldValue(key, "authority");
                            Object userIdObj = getFieldValue(key, "userId");
                            if (auth != null && userIdObj instanceof Integer) {
                                String origAuth = mapCloneAuthToOrigAuth(auth);
                                if (origAuth != null) {
                                    Constructor<?> ctor = key.getClass().getDeclaredConstructor(String.class, int.class);
                                    ctor.setAccessible(true);
                                    Object newKey = ctor.newInstance(origAuth, (Integer) userIdObj);
                                    if (!localProviders.containsKey(newKey)) {
                                        additions.put(newKey, record);
                                    }
                                }
                            }
                        }
                    }
                    if (!additions.isEmpty()) {
                        localProviders.putAll(additions);
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // 同步 FileProvider.sCache 别名
        aliasFileProviderCache("androidx.core.content.FileProvider");
        aliasFileProviderCache("android.support.v4.content.FileProvider");
    }

    @SuppressWarnings("unchecked")
    private static void aliasFileProviderCache(String className) {
        try {
            Class<?> fpClass = findClassSafe(className);
            if (fpClass == null) return;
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
