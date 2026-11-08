package com.safematrix.cloner.runtime;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.AppComponentFactory;
import android.app.Application;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.os.Build;

/**
 * 灵境矩阵 · 零侵入运行时启动拦截器 (LjmAppComponentFactory)
 *
 * 在分身进程启动的最早期（早于 Application.attachBaseContext、ContentProvider.onCreate 及任何第三方安全 SDK 初始化）：
 * 1. 解锁 Android 9~15 Hidden API 反射限制并完成 {@code Environment.sCurrentUser} 外部存储路径透明重定向；
 * 2. 拦截 {@code IPackageManager} / {@code IActivityManager} / {@code ServiceManager}，注入宿主官方正版签名证书；
 * 3. 在 {@code instantiateApplication} 前置钩子（{@code ContextImpl.createAppContext} 已完成赋权后）
 *    第一时间将包名与进程名恢复为原包名，彻底杜绝闪屏页卡死、「手机网络不太顺畅」及「需要清除缓存」问题。
 */
@TargetApi(Build.VERSION_CODES.P)
public class LjmAppComponentFactory extends AppComponentFactory {

    private volatile AppComponentFactory mOrigFactory;
    private volatile boolean mOrigFactoryResolved = false;

    static {
        CloneRuntimeBootstrap.earlyInit();
    }

    public LjmAppComponentFactory() {
        super();
        CloneRuntimeBootstrap.earlyInit();
    }

    private AppComponentFactory getOrigFactory(ClassLoader cl) {
        if (mOrigFactoryResolved) {
            return mOrigFactory;
        }
        synchronized (this) {
            if (mOrigFactoryResolved) {
                return mOrigFactory;
            }
            String origName = CloneRuntimeBootstrap.getOrigAppComponentFactoryName();
            if (origName != null && !origName.isEmpty()
                    && !origName.equals(LjmAppComponentFactory.class.getName())) {
                try {
                    Class<?> clazz = Class.forName(origName, false, cl);
                    Object instance = clazz.getDeclaredConstructor().newInstance();
                    if (instance instanceof AppComponentFactory) {
                        mOrigFactory = (AppComponentFactory) instance;
                    }
                } catch (Throwable ignored) {
                }
            }
            mOrigFactoryResolved = true;
            return mOrigFactory;
        }
    }

    @Override
    public ClassLoader instantiateClassLoader(ClassLoader cl, ApplicationInfo aInfo) {
        CloneRuntimeBootstrap.onClassLoaderReady(cl, aInfo);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            AppComponentFactory orig = getOrigFactory(cl);
            if (orig != null) {
                try {
                    ClassLoader res = orig.instantiateClassLoader(cl, aInfo);
                    CloneRuntimeBootstrap.onClassLoaderReady(res, aInfo);
                    return res;
                } catch (Throwable ignored) {
                }
            }
            ClassLoader res = super.instantiateClassLoader(cl, aInfo);
            CloneRuntimeBootstrap.onClassLoaderReady(res, aInfo);
            return res;
        }
        return cl;
    }

    @Override
    public Application instantiateApplication(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        CloneRuntimeBootstrap.onBeforeApplicationInstantiate(cl);
        AppComponentFactory orig = getOrigFactory(cl);
        Application app = null;
        if (orig != null) {
            try {
                app = orig.instantiateApplication(cl, className);
            } catch (Throwable ignored) {
            }
        }
        if (app == null) {
            app = super.instantiateApplication(cl, className);
        }
        CloneRuntimeBootstrap.onApplicationInstantiated(app);
        return app;
    }

    @Override
    public Activity instantiateActivity(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        CloneRuntimeBootstrap.onBeforeComponentInstantiate(intent);
        AppComponentFactory orig = getOrigFactory(cl);
        Activity activity = null;
        if (orig != null) {
            try {
                activity = orig.instantiateActivity(cl, className, intent);
            } catch (Throwable ignored) {
            }
        }
        if (activity == null) {
            activity = super.instantiateActivity(cl, className, intent);
        }
        CloneRuntimeBootstrap.onActivityInstantiated(activity, intent);
        return activity;
    }

    @Override
    public BroadcastReceiver instantiateReceiver(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        CloneRuntimeBootstrap.onBeforeComponentInstantiate(intent);
        AppComponentFactory orig = getOrigFactory(cl);
        BroadcastReceiver receiver = null;
        if (orig != null) {
            try {
                receiver = orig.instantiateReceiver(cl, className, intent);
            } catch (Throwable ignored) {
            }
        }
        if (receiver == null) {
            receiver = super.instantiateReceiver(cl, className, intent);
        }
        CloneRuntimeBootstrap.onReceiverInstantiated(receiver, intent);
        return receiver;
    }

    @Override
    public Service instantiateService(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        CloneRuntimeBootstrap.onBeforeComponentInstantiate(intent);
        AppComponentFactory orig = getOrigFactory(cl);
        Service service = null;
        if (orig != null) {
            try {
                service = orig.instantiateService(cl, className, intent);
            } catch (Throwable ignored) {
            }
        }
        if (service == null) {
            service = super.instantiateService(cl, className, intent);
        }
        CloneRuntimeBootstrap.onServiceInstantiated(service, intent);
        return service;
    }

    @Override
    public ContentProvider instantiateProvider(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        CloneRuntimeBootstrap.onProviderInstantiated(className);
        AppComponentFactory orig = getOrigFactory(cl);
        if (orig != null) {
            try {
                return orig.instantiateProvider(cl, className);
            } catch (Throwable ignored) {
            }
        }
        return super.instantiateProvider(cl, className);
    }
}
