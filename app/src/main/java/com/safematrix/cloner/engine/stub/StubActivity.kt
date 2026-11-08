package com.safematrix.cloner.engine.stub

import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.safematrix.cloner.DrawableImage
import com.safematrix.cloner.LingJingMatrixLogo
import com.safematrix.cloner.engine.CloneRepository
import com.safematrix.cloner.engine.StealthSandboxEngine
import com.safematrix.cloner.engine.apkcloner.ApkCloneEngine
import com.safematrix.cloner.model.CloneInstance
import com.safematrix.cloner.model.DeviceIdentityProfile
import com.safematrix.cloner.model.EngineMode
import com.safematrix.cloner.model.RiskLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 灵境矩阵 · 独立分身运行与自动构建容器 Activity (:p0 ~ :p9)
 *
 * 严格隔离原则：
 * 绝不直接拉起未隔离的原版宿主应用包名 (<targetPkg>)，从而彻底杜绝多分身共用同一账号与互顶下线问题。
 * 每个分身 (#1, #2, #3...) 均通过独立的 <targetPkg>.ljm<index> 隔离包运行在各自独立的 UID 与数据目录下。
 */
open class StubActivity : ComponentActivity() {

    class P0 : StubActivity()
    class P1 : StubActivity()
    class P2 : StubActivity()
    class P3 : StubActivity()
    class P4 : StubActivity()
    class P5 : StubActivity()
    class P6 : StubActivity()
    class P7 : StubActivity()
    class P8 : StubActivity()
    class P9 : StubActivity()

    companion object {
        fun getStubClassForSlot(slot: Int): Class<out StubActivity> {
            return when (slot % 10) {
                0 -> P0::class.java
                1 -> P1::class.java
                2 -> P2::class.java
                3 -> P3::class.java
                4 -> P4::class.java
                5 -> P5::class.java
                6 -> P6::class.java
                7 -> P7::class.java
                8 -> P8::class.java
                else -> P9::class.java
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val cloneId = intent.getStringExtra(StealthSandboxEngine.EXTRA_CLONE_ID) ?: "unknown#1"
        val targetPkg = intent.getStringExtra(StealthSandboxEngine.EXTRA_TARGET_PKG) ?: packageName
        val appName = intent.getStringExtra(StealthSandboxEngine.EXTRA_APP_NAME) ?: "应用分身"
        val customLabel = intent.getStringExtra(StealthSandboxEngine.EXTRA_CUSTOM_LABEL) ?: "$appName #1"
        val instanceIndex = intent.getIntExtra(StealthSandboxEngine.EXTRA_INSTANCE_INDEX, 1)
        val processSlot = intent.getIntExtra(StealthSandboxEngine.EXTRA_PROCESS_SLOT, 0)
        val dataDir = intent.getStringExtra(StealthSandboxEngine.EXTRA_DATA_DIR)
            ?: File(filesDir, ".sys_rt_env/u_$instanceIndex/$targetPkg").absolutePath

        val identity = DeviceIdentityProfile(
            androidId = intent.getStringExtra(StealthSandboxEngine.EXTRA_ANDROID_ID) ?: "a1b2c3d4e5f60718",
            serialNumber = intent.getStringExtra(StealthSandboxEngine.EXTRA_SERIAL) ?: "SN0001",
            wifiMacAddress = intent.getStringExtra(StealthSandboxEngine.EXTRA_WIFI_MAC) ?: "28:6C:07:11:22:33",
            wifiBssid = intent.getStringExtra(StealthSandboxEngine.EXTRA_WIFI_BSSID) ?: "EC:41:18:AA:BB:CC",
            wifiSsid = intent.getStringExtra(StealthSandboxEngine.EXTRA_WIFI_SSID) ?: "Xiaomi_5G",
            mediaDrmId = intent.getStringExtra(StealthSandboxEngine.EXTRA_MEDIA_DRM_ID) ?: "DRM_ID",
            oaid = intent.getStringExtra(StealthSandboxEngine.EXTRA_OAID) ?: "0000-0000",
            imeiSimulator = intent.getStringExtra(StealthSandboxEngine.EXTRA_IMEI) ?: "864062061234560",
            brandModelTag = android.os.Build.MODEL,
            buildIncremental = android.os.Build.VERSION.INCREMENTAL,
            createdAtTimestamp = System.currentTimeMillis()
        )

        val instance = CloneInstance(
            id = cloneId,
            packageName = targetPkg,
            appName = appName,
            customLabel = customLabel,
            instanceIndex = instanceIndex,
            assignedProcessSlot = processSlot,
            systemUserId = null,
            engineMode = EngineMode.STEALTH_SANDBOX,
            riskLevel = RiskLevel.EXTREME,
            deviceIdentity = identity,
            dataDirPath = dataDir,
            createdAt = System.currentTimeMillis(),
            lastLaunchedAt = System.currentTimeMillis(),
            isRunning = true
        )

        val repo = CloneRepository(this)
        val antiBanConfig = repo.loadAntiBanConfig()

        // 后台静默挂载全套隔离与防封运行时（不对用户展示任何原理细节）
        try {
            StealthSandboxEngine.initializeSandboxProcessRuntime(
                sandboxContext = this,
                instance = instance,
                config = antiBanConfig
            )
        } catch (_: Exception) {
        }

        try {
            val markerFile = File(File(dataDir, "files"), "instance_session.lock")
            markerFile.writeText("Clone=$customLabel\nPID=${Process.myPid()}\n")
        } catch (_: Exception) {
        }

        // 如果该分身的独立隔离包已安装，直接秒级拉起独立包并关闭跳板页
        if (ApkCloneEngine.isCloneInstalled(this, instance)) {
            ApkCloneEngine.launchInstalledClone(this, instance)
            finish()
            return
        }

        @Suppress("DEPRECATION")
        setTaskDescription(android.app.ActivityManager.TaskDescription(customLabel))

        setContent {
            MaterialTheme {
                CleanCloneContainerScreen(
                    instance = instance,
                    onTerminateProcess = {
                        finishAndRemoveTask()
                    }
                )
            }
        }
    }

    @Composable
    private fun CleanCloneContainerScreen(
        instance: CloneInstance,
        onTerminateProcess: () -> Unit
    ) {
        val scope = rememberCoroutineScope()
        val lifecycleOwner = LocalLifecycleOwner.current

        val appIcon = remember(instance.packageName) {
            try {
                packageManager.getApplicationIcon(instance.packageName)
            } catch (_: Exception) {
                null
            }
        }

        var isBuilding by remember { mutableStateOf(false) }
        var statusMessage by remember { mutableStateOf("正在准备独立账号运行环境...") }
        var cachedApkFile by remember { mutableStateOf<File?>(null) }
        var waitingForUnknownSourcesPermission by remember { mutableStateOf(false) }

        fun buildAndInstallClone() {
            if (isBuilding) return
            if (ApkCloneEngine.isCloneInstalled(this@StubActivity, instance)) {
                ApkCloneEngine.launchInstalledClone(this@StubActivity, instance)
                finish()
                return
            }

            scope.launch {
                isBuilding = true
                statusMessage = "正在为「${instance.customLabel}」构建独立账号隔离空间..."
                val result = withContext(Dispatchers.IO) {
                    ApkCloneEngine.buildSignedCloneApk(
                        context = this@StubActivity,
                        instance = instance,
                        onProgress = { msg ->
                            statusMessage = msg
                        }
                    )
                }
                isBuilding = false

                result.onSuccess { apkFile ->
                    cachedApkFile = apkFile
                    if (!ApkCloneEngine.canRequestPackageInstalls(this@StubActivity)) {
                        waitingForUnknownSourcesPermission = true
                        statusMessage = "请先在系统设置中开启「允许安装未知应用」权限以完成分身部署"
                        Toast.makeText(
                            this@StubActivity,
                            "请开启「允许安装应用」权限后返回，系统将自动安装独立分身",
                            Toast.LENGTH_LONG
                        ).show()
                        startActivity(ApkCloneEngine.openManageUnknownAppSourcesIntent(this@StubActivity))
                    } else {
                        statusMessage = "独立分身构建完成，请点击系统弹窗中的「安装」以激活独立账号空间"
                        ApkCloneEngine.requestInstallCloneApk(this@StubActivity, apkFile)
                    }
                }.onFailure { err ->
                    statusMessage = "分身构建失败：${err.message ?: "请重试"}"
                }
            }
        }

        // 监听返回前台事件：若用户刚刚在系统安装器中完成了分身安装，立即自动启动该独立分身
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    if (ApkCloneEngine.isCloneInstalled(this@StubActivity, instance)) {
                        ApkCloneEngine.launchInstalledClone(this@StubActivity, instance)
                        finish()
                    } else if (waitingForUnknownSourcesPermission &&
                        ApkCloneEngine.canRequestPackageInstalls(this@StubActivity)
                    ) {
                        waitingForUnknownSourcesPermission = false
                        cachedApkFile?.let { apk ->
                            statusMessage = "正在拉起系统安装器激活「${instance.customLabel}」..."
                            ApkCloneEngine.requestInstallCloneApk(this@StubActivity, apk)
                        }
                    }
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }

        LaunchedEffect(instance.id) {
            buildAndInstallClone()
        }

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF0B0F19)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // 顶部栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LingJingMatrixLogo(size = 34.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "灵境矩阵 · 独立分身空间",
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    IconButton(onClick = onTerminateProcess) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "退出分身",
                            tint = Color(0xFF94A3B8)
                        )
                    }
                }

                // 中央分身状态卡片
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF151C2C)),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box {
                            DrawableImage(
                                drawable = appIcon,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(RoundedCornerShape(16.dp))
                            )
                            Surface(
                                color = Color(0xFF10B981),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.align(Alignment.BottomEnd)
                            ) {
                                Text(
                                    text = "#${instance.instanceIndex}",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Text(
                            text = instance.customLabel,
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF10B981),
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "独立账号隔离容器 · 多开不串号",
                                color = Color(0xFF10B981),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        if (isBuilding) {
                            CircularProgressIndicator(
                                color = Color(0xFF10B981),
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(32.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = statusMessage,
                                color = Color(0xFF94A3B8),
                                fontSize = 12.sp
                            )
                        } else {
                            Text(
                                text = statusMessage,
                                color = Color(0xFFCBD5E1),
                                fontSize = 12.sp
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(
                                onClick = { buildAndInstallClone() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
                            ) {
                                Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "立即激活并启动 ${instance.customLabel}",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // 底部操作按钮
                OutlinedButton(
                    onClick = onTerminateProcess,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(text = "返回灵境矩阵", color = Color(0xFFCBD5E1))
                }
            }
        }
    }
}
