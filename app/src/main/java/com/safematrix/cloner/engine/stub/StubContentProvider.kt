package com.safematrix.cloner.engine.stub

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/**
 * 独立隔离沙盒进程池 (:p0 ~ :p9) 占坑 ContentProvider
 * 用于预先初始化沙盒子进程上下文及拦截目标分身内部 ContentProvider 调用
 */
open class StubContentProvider : ContentProvider() {

    class P0 : StubContentProvider()
    class P1 : StubContentProvider()
    class P2 : StubContentProvider()
    class P3 : StubContentProvider()
    class P4 : StubContentProvider()
    class P5 : StubContentProvider()
    class P6 : StubContentProvider()
    class P7 : StubContentProvider()
    class P8 : StubContentProvider()
    class P9 : StubContentProvider()

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val reply = Bundle()
        reply.putInt("pid", android.os.Process.myPid())
        return reply
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
