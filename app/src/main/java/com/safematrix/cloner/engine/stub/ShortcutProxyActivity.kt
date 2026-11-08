package com.safematrix.cloner.engine.stub

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import com.safematrix.cloner.engine.CloneRepository
import com.safematrix.cloner.engine.StealthSandboxEngine

/**
 * 桌面快捷方式启动跳板 Activity
 * 用户在系统桌面点击「闲鱼 #2」「微信 #3」快捷图标时，秒级路由至对应分身进程
 */
class ShortcutProxyActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val cloneId = intent?.getStringExtra(StealthSandboxEngine.EXTRA_CLONE_ID)
        if (!cloneId.isNullOrBlank()) {
            val repo = CloneRepository(this)
            val target = repo.loadCloneInstances().find { it.id == cloneId }
            if (target != null) {
                repo.launchClone(target)
            } else {
                Toast.makeText(this, "该分身实例已被移除", Toast.LENGTH_SHORT).show()
            }
        }
        finish()
    }
}
