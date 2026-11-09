package com.safematrix.cloner.runtime;

import android.app.Activity;
import android.app.AppComponentFactory;
import android.app.Application;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.Intent;
import android.content.pm.ApplicationInfo;

/**
 * 灵境矩阵 (LingJing Matrix) 注入到分身 APK AndroidManifest.xml 的入口 AppComponentFactory。
 *
 * 执行时机（Android 9.0+ / API 28+）：
 * 1. LoadedApk.createOrUpdateClassLoaderLocked -> instantiateClassLoader (最早时机，早于 Application 构造)
 * 2. LoadedApk.makeApplication -> instantiateApplication (早于 Application.attachBaseContext & ContentProvider.onCreate)
 * 3. ActivityThread.installProvider -> instantiateProvider (早于每个 ContentProvider.attachInfo & onCreate)
 * 4. ActivityThread.performLaunchActivity -> instantiateActivity (早于 Activity.attach & Activity.onCreate)
 */
public class LjmAppComponentFactory extends AppComponentFactory {

    private volatile AppComponentFactory mOrigFactory;
    private volatile boolean mOrigFactoryEmpty;

    public LjmAppComponentFactory() {
        super();
    }

    private AppComponentFactory getOrigFactory(ClassLoader cl) {
        if (mOrigFactory != null) {
            return mOrigFactory;
        }
        if (mOrigFactoryEmpty) {
            return null;
        }
        synchronized (this) {
            if (mOrigFactory != null) {
                return mOrigFactory;
            }
            if (mOrigFactoryEmpty) {
                return null;
            }
            try {
                String origName = CloneRuntimeBootstrap.getOrigAppComponentFactoryName(cl);
                if (origName == null || origName.isEmpty()) {
                    mOrigFactoryEmpty = true;
                    return null;
                }
                if (!LjmAppComponentFactory.class.getName().equals(origName)) {
                    Class<?> clazz = Class.forName(origName, false, cl);
                    Object instance = clazz.getDeclaredConstructor().newInstance();
                    if (instance instanceof AppComponentFactory) {
                        mOrigFactory = (AppComponentFactory) instance;
                    }
                } else {
                    mOrigFactoryEmpty = true;
                }
            } catch (Throwable ignored) {
                // 不锁死 mOrigFactoryEmpty，允许加固壳在后续阶段释放新 DEX 后重试加载
            }
            return mOrigFactory;
        }
    }

    @Override
    public ClassLoader instantiateClassLoader(ClassLoader cl, ApplicationInfo aInfo) {
        ClassLoader activeCl = cl;
        try {
            CloneRuntimeBootstrap.onClassLoaderReady(cl, aInfo);
        } catch (Throwable ignored) {
        }
        AppComponentFactory orig = getOrigFactory(cl);
        if (orig != null) {
            try {
                ClassLoader customCl = orig.instantiateClassLoader(cl, aInfo);
                if (customCl != null) {
                    activeCl = customCl;
                    try {
                        CloneRuntimeBootstrap.onClassLoaderReady(activeCl, aInfo);
                    } catch (Throwable ignored) {
                    }
                }
                return activeCl;
            } catch (Throwable ignored) {
            }
        }
        return super.instantiateClassLoader(cl, aInfo);
    }

    @Override
    public Application instantiateApplication(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            CloneRuntimeBootstrap.ensureInstalled(cl);
        } catch (Throwable ignored) {
        }
        Application app = null;
        AppComponentFactory orig = getOrigFactory(cl);
        if (orig != null) {
            try {
                app = orig.instantiateApplication(cl, className);
            } catch (Throwable ignored) {
            }
        }
        if (app == null) {
            app = super.instantiateApplication(cl, className);
        }
        try {
            CloneRuntimeBootstrap.onApplicationInstantiated(app);
        } catch (Throwable ignored) {
        }
        return app;
    }

    @Override
    public Activity instantiateActivity(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            CloneRuntimeBootstrap.onBeforeActivityInstantiate(cl, className, intent);
        } catch (Throwable ignored) {
        }
        Activity activity = null;
        AppComponentFactory orig = getOrigFactory(cl);
        if (orig != null) {
            try {
                activity = orig.instantiateActivity(cl, className, intent);
            } catch (Throwable ignored) {
            }
        }
        if (activity == null) {
            activity = super.instantiateActivity(cl, className, intent);
        }
        try {
            CloneRuntimeBootstrap.onActivityInstantiated(activity, intent);
        } catch (Throwable ignored) {
        }
        return activity;
    }

    @Override
    public BroadcastReceiver instantiateReceiver(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            CloneRuntimeBootstrap.ensureInstalled(cl);
            CloneRuntimeBootstrap.onBeforeComponentInstantiate(intent);
        } catch (Throwable ignored) {
        }
        BroadcastReceiver receiver = null;
        AppComponentFactory orig = getOrigFactory(cl);
        if (orig != null) {
            try {
                receiver = orig.instantiateReceiver(cl, className, intent);
            } catch (Throwable ignored) {
            }
        }
        if (receiver == null) {
            receiver = super.instantiateReceiver(cl, className, intent);
        }
        try {
            CloneRuntimeBootstrap.onReceiverInstantiated(receiver, intent);
        } catch (Throwable ignored) {
        }
        return receiver;
    }

    @Override
    public Service instantiateService(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            CloneRuntimeBootstrap.ensureInstalled(cl);
            CloneRuntimeBootstrap.onBeforeComponentInstantiate(intent);
        } catch (Throwable ignored) {
        }
        Service service = null;
        AppComponentFactory orig = getOrigFactory(cl);
        if (orig != null) {
            try {
                service = orig.instantiateService(cl, className, intent);
            } catch (Throwable ignored) {
            }
        }
        if (service == null) {
            service = super.instantiateService(cl, className, intent);
        }
        try {
            CloneRuntimeBootstrap.onServiceInstantiated(service, intent);
        } catch (Throwable ignored) {
        }
        return service;
    }

    @Override
    public ContentProvider instantiateProvider(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            CloneRuntimeBootstrap.onBeforeProviderInstantiate(cl, className);
        } catch (Throwable ignored) {
        }
        ContentProvider provider = null;
        AppComponentFactory orig = getOrigFactory(cl);
        if (orig != null) {
            try {
                provider = orig.instantiateProvider(cl, className);
            } catch (Throwable ignored) {
            }
        }
        if (provider == null) {
            provider = super.instantiateProvider(cl, className);
        }
        try {
            CloneRuntimeBootstrap.onProviderInstantiated(provider);
        } catch (Throwable ignored) {
        }
        return provider;
    }
}
