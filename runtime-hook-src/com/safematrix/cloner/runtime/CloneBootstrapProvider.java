package com.safematrix.cloner.runtime;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.net.Uri;

/**
 * 灵境矩阵 · 兼容性引导 ContentProvider（用于 Android 8.0/8.1 或备用早期注入）
 */
public class CloneBootstrapProvider extends ContentProvider {

    static {
        CloneRuntimeBootstrap.earlyInit();
    }

    @Override
    public void attachInfo(Context context, ProviderInfo info) {
        if (context != null) {
            CloneRuntimeBootstrap.ensureInstalled(context.getClassLoader());
        }
        super.attachInfo(context, info);
    }

    @Override
    public boolean onCreate() {
        Context ctx = getContext();
        if (ctx != null) {
            CloneRuntimeBootstrap.ensureInstalled(ctx.getClassLoader());
        }
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
