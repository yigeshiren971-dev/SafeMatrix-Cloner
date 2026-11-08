package com.safematrix.cloner.engine.service

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder

/**
 * 多开进程池守护与防幽灵进程强杀保活服务
 */
class MatrixDaemonService : Service() {

    private val binder = LocalBinder()

    inner class LocalBinder : Binder() {
        fun getService(): MatrixDaemonService = this@MatrixDaemonService
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }
}
