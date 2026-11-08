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
 * 灵境矩阵 · 独立分身进程早期启动拦截工厂 (API 28+)
 * 在目标 Application、ContentProvider、Activity 实例化之前完成官方签名注入与缓存目录自愈。
 */
@TargetApi(Build.VERSION_CODES.P)
public class LjmAppComponentFactory extends AppComponentFactory {

    private AppComponentFactory mDelegate;
    private boolean mDelegateResolved = false;

    static {
        try {
            CloneRuntimeBootstrap.earlyInit();
        } catch (Throwable ignored) {
        }
    }

    public LjmAppComponentFactory() {
        super();
        try {
            CloneRuntimeBootstrap.earlyInit();
        } catch (Throwable ignored) {
        }
    }

    private synchronized AppComponentFactory getDelegate(ClassLoader cl) {
        if (mDelegateResolved) {
            return mDelegate;
        }
        mDelegateResolved = true;
        try {
            String origFactoryName = CloneRuntimeBootstrap.getOrigAppComponentFactory();
            if (origFactoryName != null
                    && !origFactoryName.isEmpty()
                    && !origFactoryName.equals(LjmAppComponentFactory.class.getName())) {
                Class<?> cls = Class.forName(origFactoryName, false, cl);
                Object instance = cls.getDeclaredConstructor().newInstance();
                if (instance instanceof AppComponentFactory) {
                    mDelegate = (AppComponentFactory) instance;
                }
            }
        } catch (Throwable ignored) {
        }
        return mDelegate;
    }

    @Override
    public ClassLoader instantiateClassLoader(ClassLoader cl, ApplicationInfo aInfo) {
        try {
            CloneRuntimeBootstrap.onClassLoaderReady(cl, aInfo);
        } catch (Throwable ignored) {
        }
        AppComponentFactory delegate = getDelegate(cl);
        if (delegate != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ClassLoader customCl = delegate.instantiateClassLoader(cl, aInfo);
                if (customCl != null) {
                    CloneRuntimeBootstrap.onClassLoaderReady(customCl, aInfo);
                    return customCl;
                }
            } catch (Throwable ignored) {
            }
        }
        return super.instantiateClassLoader(cl, aInfo);
    }

    @Override
    public Application instantiateApplication(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            CloneRuntimeBootstrap.installBeforeApplication(cl, className);
        } catch (Throwable ignored) {
        }
        Application app = null;
        AppComponentFactory delegate = getDelegate(cl);
        if (delegate != null) {
            try {
                app = delegate.instantiateApplication(cl, className);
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
    public ContentProvider instantiateProvider(ClassLoader cl, String className)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            CloneRuntimeBootstrap.ensureInstalled(cl);
            CloneRuntimeBootstrap.registerLocalProviderAliases();
        } catch (Throwable ignored) {
        }
        AppComponentFactory delegate = getDelegate(cl);
        if (delegate != null) {
            try {
                return delegate.instantiateProvider(cl, className);
            } catch (Throwable ignored) {
            }
        }
        return super.instantiateProvider(cl, className);
    }

    @Override
    public Activity instantiateActivity(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            CloneRuntimeBootstrap.ensureInstalled(cl);
            CloneRuntimeBootstrap.registerLocalProviderAliases();
        } catch (Throwable ignored) {
        }
        AppComponentFactory delegate = getDelegate(cl);
        if (delegate != null) {
            try {
                return delegate.instantiateActivity(cl, className, intent);
            } catch (Throwable ignored) {
            }
        }
        return super.instantiateActivity(cl, className, intent);
    }

    @Override
    public BroadcastReceiver instantiateReceiver(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            CloneRuntimeBootstrap.ensureInstalled(cl);
            CloneRuntimeBootstrap.registerLocalProviderAliases();
        } catch (Throwable ignored) {
        }
        AppComponentFactory delegate = getDelegate(cl);
        if (delegate != null) {
            try {
                return delegate.instantiateReceiver(cl, className, intent);
            } catch (Throwable ignored) {
            }
        }
        return super.instantiateReceiver(cl, className, intent);
    }

    @Override
    public Service instantiateService(ClassLoader cl, String className, Intent intent)
            throws InstantiationException, IllegalAccessException, ClassNotFoundException {
        try {
            CloneRuntimeBootstrap.ensureInstalled(cl);
            CloneRuntimeBootstrap.registerLocalProviderAliases();
        } catch (Throwable ignored) {
        }
        AppComponentFactory delegate = getDelegate(cl);
        if (delegate != null) {
            try {
                return delegate.instantiateService(cl, className, intent);
            } catch (Throwable ignored) {
            }
        }
        return super.instantiateService(cl, className, intent);
    }
}
