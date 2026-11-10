package com.safematrix.cloner

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.safematrix.cloner.engine.CloneRepository
import com.safematrix.cloner.engine.apkcloner.ApkCloneEngine
import com.safematrix.cloner.model.CloneInstance
import com.safematrix.cloner.model.EngineMode
import com.safematrix.cloner.model.InstalledAppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LingJingMatrixTheme {
                LingJingMainScreen()
            }
        }
    }
}

@Composable
fun LingJingMatrixTheme(content: @Composable () -> Unit) {
    val darkColorScheme = darkColorScheme(
        primary = Color(0xFF10B981),       // 灵境翡翠绿
        secondary = Color(0xFF38BDF8),     // 矩阵极光蓝
        tertiary = Color(0xFFA78BFA),      // 灵境星云紫
        background = Color(0xFF0B0F19),    // 深邃黑蓝底色
        surface = Color(0xFF151C2C),       // 卡片背景
        onPrimary = Color.White,
        onSecondary = Color.White,
        onBackground = Color(0xFFF1F5F9),
        onSurface = Color(0xFFE2E8F0)
    )
    MaterialTheme(
        colorScheme = darkColorScheme,
        content = content
    )
}

/**
 * 灵境矩阵专属矢量绘制 LOGO 组件
 */
@Composable
fun LingJingMatrixLogo(size: Dp = 42.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF0A1122), Color(0xFF132347))
                )
            )
            .border(
                1.dp,
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF10B981).copy(alpha = 0.65f),
                        Color(0xFF38BDF8).copy(alpha = 0.65f)
                    )
                ),
                RoundedCornerShape(12.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        ComposeCanvas(modifier = Modifier.size(size * 0.72f)) {
            val w = this.size.width
            val h = this.size.height

            // 底层冰蓝棱镜框
            val backHex = Path().apply {
                moveTo(w * 0.56f, h * 0.14f)
                lineTo(w * 0.88f, h * 0.32f)
                lineTo(w * 0.88f, h * 0.68f)
                lineTo(w * 0.56f, h * 0.86f)
                lineTo(w * 0.24f, h * 0.68f)
                lineTo(w * 0.24f, h * 0.32f)
                close()
            }
            drawPath(
                path = backHex,
                color = Color(0xFF38BDF8).copy(alpha = 0.75f),
                style = Stroke(width = w * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // 前层翡翠矩阵立方框
            val frontHex = Path().apply {
                moveTo(w * 0.44f, h * 0.18f)
                lineTo(w * 0.76f, h * 0.36f)
                lineTo(w * 0.76f, h * 0.72f)
                lineTo(w * 0.44f, h * 0.90f)
                lineTo(w * 0.12f, h * 0.72f)
                lineTo(w * 0.12f, h * 0.36f)
                close()
            }
            drawPath(
                path = frontHex,
                color = Color(0xFF10B981).copy(alpha = 0.25f)
            )
            drawPath(
                path = frontHex,
                color = Color(0xFF10B981),
                style = Stroke(width = w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // 立方体内部矩阵Y轴折线
            val innerY = Path().apply {
                moveTo(w * 0.12f, h * 0.36f)
                lineTo(w * 0.44f, h * 0.54f)
                lineTo(w * 0.76f, h * 0.36f)
                moveTo(w * 0.44f, h * 0.54f)
                lineTo(w * 0.44f, h * 0.90f)
            }
            drawPath(
                path = innerY,
                color = Color(0xFF34D399),
                style = Stroke(width = w * 0.065f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // 右上角多开能量节点
            drawCircle(
                color = Color(0xFF10B981),
                radius = w * 0.16f,
                center = Offset(w * 0.78f, h * 0.24f)
            )
            drawLine(
                color = Color.White,
                start = Offset(w * 0.70f, h * 0.24f),
                end = Offset(w * 0.86f, h * 0.24f),
                strokeWidth = w * 0.06f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = Color.White,
                start = Offset(w * 0.78f, h * 0.16f),
                end = Offset(w * 0.78f, h * 0.32f),
                strokeWidth = w * 0.06f,
                cap = StrokeCap.Round
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LingJingMainScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val repository = remember { CloneRepository(context) }

    var currentTab by remember { mutableIntStateOf(0) } // 0: 多开空间, 1: 添加分身
    var clones by remember { mutableStateOf<List<CloneInstance>>(emptyList()) }
    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var isLoadingApps by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var installStateTick by remember { mutableIntStateOf(0) }

    // 弹窗控制
    var selectedAppForClone by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var selectedCloneDetail by remember { mutableStateOf<CloneInstance?>(null) }

    // 独立分身 APK 构建与安装状态
    var buildingCloneTarget by remember { mutableStateOf<CloneInstance?>(null) }
    var buildingProgressMsg by remember { mutableStateOf("") }
    var pendingInstallApkFile by remember { mutableStateOf<File?>(null) }
    var waitingUnknownSourcesPermission by remember { mutableStateOf(false) }

    fun loadAllData() {
        scope.launch {
            val loadedClones = repository.loadCloneInstances()
            clones = loadedClones
            installStateTick++
            isLoadingApps = true
            installedApps = withContext(Dispatchers.IO) {
                repository.scanInstalledApps(loadedClones)
            }
            isLoadingApps = false
        }
    }

    fun buildAndActivateClone(clone: CloneInstance, forceRebuild: Boolean = false) {
        if (buildingCloneTarget != null) return
        scope.launch {
            if (forceRebuild) {
                val clonePkg = ApkCloneEngine.getClonePackageName(clone.packageName, clone.instanceIndex)
                File(context.cacheDir, "clones_apk").listFiles()?.forEach { f ->
                    if (f.name.startsWith(clonePkg)) {
                        f.delete()
                    }
                }
            }
            buildingCloneTarget = clone
            buildingProgressMsg = "正在为「${clone.customLabel}」构建独立账号隔离空间..."
            val buildResult = withContext(Dispatchers.IO) {
                ApkCloneEngine.buildSignedCloneApk(
                    context = context,
                    instance = clone,
                    onProgress = { msg ->
                        buildingProgressMsg = msg
                    }
                )
            }
            buildingCloneTarget = null

            buildResult.onSuccess { apkFile ->
                pendingInstallApkFile = apkFile
                if (!ApkCloneEngine.canRequestPackageInstalls(context)) {
                    waitingUnknownSourcesPermission = true
                    Toast.makeText(
                        context,
                        "请先开启「允许安装未知应用」权限，返回后将自动为您安装独立分身",
                        Toast.LENGTH_LONG
                    ).show()
                    context.startActivity(ApkCloneEngine.openManageUnknownAppSourcesIntent(context))
                } else {
                    ApkCloneEngine.requestInstallCloneApk(context, apkFile).onFailure { err ->
                        Toast.makeText(
                            context,
                            "调起系统安装器失败：${err.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    "分身包生成失败：${err.message ?: "请检查源应用是否正常"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    fun launchOrActivateClone(clone: CloneInstance) {
        if (ApkCloneEngine.isCloneInstalled(context, clone)) {
            val result = repository.launchClone(clone)
            clones = repository.loadCloneInstances()
            result.onFailure { err ->
                Toast.makeText(
                    context,
                    err.message ?: "分身启动失败",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } else {
            buildAndActivateClone(clone, forceRebuild = true)
        }
    }

    // 针对国产定制系统（小米 HyperOS/MIUI、OPPO ColorOS、vivo OriginOS 等）动态申请读取已安装应用列表权限
    val getInstalledAppsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        loadAllData()
    }

    // 每次返回前台时自动刷新各分身的独立包安装状态，并在刚授权「安装未知应用」后自动续接安装
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                clones = repository.loadCloneInstances()
                installStateTick++
                if (waitingUnknownSourcesPermission && ApkCloneEngine.canRequestPackageInstalls(context)) {
                    waitingUnknownSourcesPermission = false
                    pendingInstallApkFile?.let { apk ->
                        ApkCloneEngine.requestInstallCloneApk(context, apk)
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        loadAllData()
        try {
            val permName = "com.android.permission.GET_INSTALLED_APPS"
            val permInfo = try {
                context.packageManager.getPermissionInfo(permName, 0)
            } catch (_: Exception) {
                null
            }
            if (permInfo != null &&
                ContextCompat.checkSelfPermission(context, permName) != PackageManager.PERMISSION_GRANTED
            ) {
                getInstalledAppsPermissionLauncher.launch(permName)
            }
        } catch (_: Exception) {
        }
    }

    // 切换到「添加分身」页签时若列表为空自动重新扫描
    LaunchedEffect(currentTab) {
        if (currentTab == 1 && installedApps.isEmpty() && !isLoadingApps) {
            loadAllData()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LingJingMatrixLogo(size = 38.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "灵境矩阵",
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 19.sp,
                                    color = Color.White
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    color = Color(0xFF10B981).copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = "v${BuildConfig.VERSION_NAME}",
                                        color = Color(0xFF10B981),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "独立分身空间 · 无限应用多开",
                                fontSize = 11.sp,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { currentTab = 1 }
                    ) {
                        Icon(
                            Icons.Default.AddCircleOutline,
                            contentDescription = "添加分身",
                            tint = Color(0xFF10B981)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0xFF0B0F19)
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = Color(0xFF111827),
                tonalElevation = 8.dp
            ) {
                NavigationBarItem(
                    selected = currentTab == 0,
                    onClick = { currentTab = 0 },
                    icon = { Icon(Icons.Default.GridView, contentDescription = null) },
                    label = { Text("多开空间 (${clones.size})") }
                )
                NavigationBarItem(
                    selected = currentTab == 1,
                    onClick = { currentTab = 1 },
                    icon = { Icon(Icons.Default.AddBox, contentDescription = null) },
                    label = { Text("添加分身") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(Color(0xFF0B0F19))
        ) {
            when (currentTab) {
                0 -> CloneWorkspaceScreen(
                    clones = clones,
                    installStateTick = installStateTick,
                    onAddClick = { currentTab = 1 },
                    onLaunchClone = { clone ->
                        launchOrActivateClone(clone)
                    },
                    onInspectClone = { clone ->
                        selectedCloneDetail = clone
                    }
                )

                1 -> AppSelectorScreen(
                    apps = installedApps,
                    isLoading = isLoadingApps,
                    searchQuery = searchQuery,
                    onSearchChange = { searchQuery = it },
                    existingClones = clones,
                    onSelectApp = { app ->
                        selectedAppForClone = app
                    },
                    onRefreshApps = {
                        loadAllData()
                    },
                    onOpenPermissionSettings = {
                        try {
                            val permName = "com.android.permission.GET_INSTALLED_APPS"
                            getInstalledAppsPermissionLauncher.launch(permName)
                        } catch (_: Exception) {
                        }
                        try {
                            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        } catch (_: Exception) {
                        }
                    }
                )
            }
        }
    }

    // 创建分身弹窗（支持一次批量无限创建，并在创建后自动生成独立分身包）
    selectedAppForClone?.let { app ->
        CreateCloneDialog(
            app = app,
            existingCount = clones.count { it.packageName == app.packageName },
            onDismiss = { selectedAppForClone = null },
            onConfirmCreate = { customTag, batchCount ->
                scope.launch {
                    val createdList = repository.createCloneInstances(
                        app = app,
                        count = batchCount,
                        customTagPrefix = customTag,
                        engineMode = EngineMode.STEALTH_SANDBOX
                    )
                    clones = repository.loadCloneInstances()
                    installStateTick++
                    installedApps = withContext(Dispatchers.IO) {
                        repository.scanInstalledApps(clones)
                    }
                    selectedAppForClone = null
                    currentTab = 0
                    Toast.makeText(
                        context,
                        "已为「${app.appName}」创建 $batchCount 个独立分身，正在生成独立账号空间...",
                        Toast.LENGTH_SHORT
                    ).show()
                    createdList.firstOrNull()?.let { firstClone ->
                        if (!ApkCloneEngine.isCloneInstalled(context, firstClone)) {
                            buildAndActivateClone(firstClone, forceRebuild = false)
                        }
                    }
                }
            }
        )
    }

    // 独立分身构建进度弹窗
    buildingCloneTarget?.let { targetClone ->
        AlertDialog(
            onDismissRequest = {},
            containerColor = Color(0xFF151C2C),
            title = {
                Text(
                    text = "正在生成独立分身 · ${targetClone.customLabel}",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = Color.White
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(modifier = Modifier.height(8.dp))
                    CircularProgressIndicator(color = Color(0xFF10B981))
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = buildingProgressMsg,
                        fontSize = 12.sp,
                        color = Color(0xFFCBD5E1)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "完成后请在系统弹窗中点击「安装」，即可拥有完全独立的账号与存储空间，绝不与原应用或其他分身串号",
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8)
                    )
                }
            },
            confirmButton = {}
        )
    }

    // 分身管理弹窗（简洁明了，不向用户暴露任何底层实现原理）
    selectedCloneDetail?.let { clone ->
        val isCloneInstalled = remember(clone.id, installStateTick) {
            ApkCloneEngine.isCloneInstalled(context, clone)
        }
        CloneManageDialog(
            clone = clone,
            isCloneInstalled = isCloneInstalled,
            onDismiss = { selectedCloneDetail = null },
            onLaunch = {
                selectedCloneDetail = null
                launchOrActivateClone(clone)
            },
            onReinstallClone = {
                selectedCloneDetail = null
                buildAndActivateClone(clone, forceRebuild = true)
            },
            onCreateShortcut = {
                val icon = try {
                    context.packageManager.getApplicationIcon(clone.packageName)
                } catch (_: Exception) {
                    null
                }
                val res = repository.createDesktopShortcut(clone, icon)
                res.onSuccess { msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: "桌面快捷方式创建失败", Toast.LENGTH_SHORT).show()
                }
            },
            onResetSpace = {
                val updated = repository.resetDeviceIdentityAndClearData(clone.id)
                clones = repository.loadCloneInstances()
                selectedCloneDetail = updated
                Toast.makeText(context, "已重置该分身空间数据", Toast.LENGTH_SHORT).show()
            },
            onDelete = {
                repository.deleteCloneInstance(clone.id)
                clones = repository.loadCloneInstances()
                installStateTick++
                selectedCloneDetail = null
                Toast.makeText(context, "已删除分身：${clone.customLabel}", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

@Composable
fun CloneWorkspaceScreen(
    clones: List<CloneInstance>,
    installStateTick: Int,
    onAddClick: () -> Unit,
    onLaunchClone: (CloneInstance) -> Unit,
    onInspectClone: (CloneInstance) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        // 顶部状态概览横幅
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF151C2C))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color(0xFF064E3B).copy(alpha = 0.55f),
                                Color(0xFF1E293B).copy(alpha = 0.4f)
                            )
                        )
                    )
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF10B981))
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "灵境独立运行空间已就绪",
                            color = Color(0xFF10B981),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    WeChatCloneWarning(compact = true)
                }
                FilledTonalButton(
                    onClick = onAddClick,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color(0xFF10B981),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("新建分身", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (clones.isEmpty()) {
            // 空状态引导
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(32.dp)
                ) {
                    LingJingMatrixLogo(size = 84.dp)
                    Spacer(modifier = Modifier.height(20.dp))
                    Text(
                        text = "暂未创建任何应用分身",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "每个分身拥有独立存储空间。登录时请遵守所选应用的账号规则。",
                        fontSize = 13.sp,
                        color = Color(0xFF94A3B8),
                        lineHeight = 20.sp
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(
                        onClick = onAddClick,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("立即选择已安装App创建分身", fontWeight = FontWeight.Bold)
                    }
                }
            }
        } else {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "已创建的独立分身 (${clones.size})",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF94A3B8)
                )
                Text(
                    text = "点击直接启动 · 右上角管理分身",
                    fontSize = 11.sp,
                    color = Color(0xFF64748B)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(clones, key = { it.id }) { clone ->
                    CloneGridCard(
                        clone = clone,
                        installStateTick = installStateTick,
                        onLaunch = { onLaunchClone(clone) },
                        onInspect = { onInspectClone(clone) }
                    )
                }
            }
        }
    }
}

@Composable
fun CloneGridCard(
    clone: CloneInstance,
    installStateTick: Int,
    onLaunch: () -> Unit,
    onInspect: () -> Unit
) {
    val context = LocalContext.current
    val appIcon = remember(clone.packageName) {
        try {
            context.packageManager.getApplicationIcon(clone.packageName)
        } catch (e: Exception) {
            null
        }
    }
    val isCloneInstalled = remember(clone.id, installStateTick) {
        ApkCloneEngine.isCloneInstalled(context, clone)
    }
    val isLegacyInstalled = remember(clone.id, installStateTick, isCloneInstalled) {
        !isCloneInstalled && ApkCloneEngine.isPackageInstalled(
            context,
            ApkCloneEngine.getClonePackageName(clone.packageName, clone.instanceIndex)
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onLaunch() },
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF151C2C))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    width = 1.dp,
                    color = Color(0xFF1E293B),
                    shape = RoundedCornerShape(16.dp)
                )
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Box {
                    DrawableImage(
                        drawable = appIcon,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                    // 分身编号角标
                    Surface(
                        color = Color(0xFF10B981),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.align(Alignment.BottomEnd)
                    ) {
                        Text(
                            text = "#${clone.instanceIndex}",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onInspect,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "分身管理",
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = clone.customLabel,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "${clone.appName} · 独立空间 #${clone.instanceIndex}",
                fontSize = 11.sp,
                color = Color(0xFF38BDF8),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = if (isCloneInstalled) {
                        Color(0xFF064E3B).copy(alpha = 0.5f)
                    } else {
                        Color(0xFF1E3A8A).copy(alpha = 0.45f)
                    },
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (isCloneInstalled) Icons.Default.CheckCircle else Icons.Default.Download,
                            contentDescription = null,
                            tint = if (isCloneInstalled) Color(0xFF10B981) else Color(0xFF38BDF8),
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = when {
                                isCloneInstalled -> "独立账号就绪"
                                isLegacyInstalled -> "待升级"
                                else -> "待安装激活"
                            },
                            fontSize = 10.sp,
                            color = if (isCloneInstalled) Color(0xFF34D399) else Color(0xFF38BDF8)
                        )
                    }
                }

                Text(
                    text = when {
                        isCloneInstalled -> "点击启动 >"
                        isLegacyInstalled -> "点击升级 >"
                        else -> "点击激活 >"
                    },
                    fontSize = 11.sp,
                    color = if (isCloneInstalled) Color(0xFF10B981) else Color(0xFF38BDF8),
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (clone.packageName == WECHAT_PACKAGE) {
                Spacer(modifier = Modifier.height(8.dp))
                WeChatCloneWarning(compact = true)
            }
        }
    }
}

@Composable
fun AppSelectorScreen(
    apps: List<InstalledAppInfo>,
    isLoading: Boolean,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    existingClones: List<CloneInstance>,
    onSelectApp: (InstalledAppInfo) -> Unit,
    onRefreshApps: () -> Unit,
    onOpenPermissionSettings: () -> Unit
) {
    val filteredApps = remember(apps, searchQuery) {
        if (searchQuery.isBlank()) apps
        else apps.filter {
            it.appName.contains(searchQuery, ignoreCase = true) ||
                it.packageName.contains(searchQuery, ignoreCase = true)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            placeholder = { Text("搜索本机应用（如：闲鱼、支付宝、QQ）", fontSize = 13.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Default.Clear, contentDescription = "清除")
                        }
                    }
                    IconButton(onClick = onRefreshApps) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "刷新应用列表",
                            tint = Color(0xFF10B981)
                        )
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "本机已安装应用 (${filteredApps.size}) · 支持无限叠加创建",
                fontSize = 12.sp,
                color = Color(0xFF94A3B8)
            )
            TextButton(
                onClick = onRefreshApps,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
            ) {
                Text("重新扫描", fontSize = 12.sp, color = Color(0xFF38BDF8))
            }
        }

        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color(0xFF10B981))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("正在扫描本机已安装应用...", color = Color(0xFF94A3B8), fontSize = 13.sp)
                }
            }
        } else if (filteredApps.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF151C2C)),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Default.AppsOutage,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (searchQuery.isNotBlank()) "未找到匹配「$searchQuery」的应用" else "暂未读取到本机应用列表",
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "部分手机系统（如小米 HyperOS/MIUI、OPPO、vivo）默认限制读取应用列表权限。请点击下方按钮开启「读取应用列表」权限后重新扫描。",
                            fontSize = 12.sp,
                            color = Color(0xFF94A3B8),
                            lineHeight = 18.sp
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(
                                onClick = onRefreshApps,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("重新扫描")
                            }
                            Button(
                                onClick = onOpenPermissionSettings,
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("开启读取权限", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(filteredApps, key = { it.packageName }) { app ->
                    val count = existingClones.count { it.packageName == app.packageName }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF151C2C))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DrawableImage(
                                drawable = app.icon,
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = app.appName,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (app.packageName != WECHAT_PACKAGE && app.isHighFrequencyTarget) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Surface(
                                            color = Color(0xFF10B981).copy(alpha = 0.16f),
                                            shape = RoundedCornerShape(4.dp)
                                        ) {
                                            Text(
                                                text = "推荐多开",
                                                color = Color(0xFF34D399),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "版本 ${app.versionName}",
                                    fontSize = 11.sp,
                                    color = Color(0xFF64748B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (app.packageName == WECHAT_PACKAGE) {
                                    WeChatCloneWarning(compact = true)
                                } else if (count > 0) {
                                    Text(
                                        text = "已创建 $count 个分身 · 可继续无限新建",
                                        fontSize = 11.sp,
                                        color = Color(0xFF10B981),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = { onSelectApp(app) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(2.dp))
                                Text(if (count == 0) "创建分身" else "再开一个", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val WECHAT_PACKAGE = "com.tencent.mm"

@Composable
private fun WeChatCloneWarning(compact: Boolean = false) {
    Text(
        text = if (compact) "微信严禁使用第三方分身，可能封号"
            else "微信严禁使用第三方分身登录，违规可能导致封号。请使用官方微信。",
        color = MaterialTheme.colorScheme.error,
        fontSize = if (compact) 11.sp else 13.sp,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
fun CreateCloneDialog(
    app: InstalledAppInfo,
    existingCount: Int,
    onDismiss: () -> Unit,
    onConfirmCreate: (customTag: String, batchCount: Int) -> Unit
) {
    var customTag by remember { mutableStateOf("") }
    var batchCount by remember { mutableIntStateOf(1) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151C2C),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DrawableImage(
                    drawable = app.icon,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "创建「${app.appName}」分身",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    if (app.packageName != WECHAT_PACKAGE) {
                        Text(
                            text = "当前已有 $existingCount 个分身，支持无限多开",
                            fontSize = 11.sp,
                            color = Color(0xFF94A3B8)
                        )
                    }
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (app.packageName == WECHAT_PACKAGE) WeChatCloneWarning()
                OutlinedTextField(
                    value = customTag,
                    onValueChange = { customTag = it },
                    label = { Text("分身备注标签（选填，如：工作号、副号）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "单次批量创建数量：$batchCount 个",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFE2E8F0)
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    listOf(1, 2, 3, 5, 10).forEach { count ->
                        FilterChip(
                            selected = batchCount == count,
                            onClick = { batchCount = count },
                            label = { Text("${count}个") }
                        )
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF0F172A)),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "灵境独立分身空间：",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF10B981)
                        )
                        Text("• 独立应用数据目录，不同分身账号登录互不影响", fontSize = 11.sp, color = Color(0xFFCBD5E1))
                        Text("• 支持随时在「多开空间」中一键启动或发送桌面快捷方式", fontSize = 11.sp, color = Color(0xFFCBD5E1))
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmCreate(customTag.trim(), batchCount) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
            ) {
                Text("立即创建 ($batchCount)", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = Color(0xFF94A3B8))
            }
        }
    )
}

@Composable
fun CloneManageDialog(
    clone: CloneInstance,
    isCloneInstalled: Boolean,
    onDismiss: () -> Unit,
    onLaunch: () -> Unit,
    onReinstallClone: () -> Unit,
    onCreateShortcut: () -> Unit,
    onResetSpace: () -> Unit,
    onDelete: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151C2C),
        title = {
            Column {
                Text(
                    text = clone.customLabel,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                    color = Color.White
                )
                Text(
                    text = "分身编号 #${clone.instanceIndex} · 灵境独立空间",
                    fontSize = 11.sp,
                    color = Color(0xFF10B981)
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (clone.packageName == WECHAT_PACKAGE) WeChatCloneWarning()
                ProfileRow("所属应用", clone.appName)
                ProfileRow("分身序号", "第 #${clone.instanceIndex} 号独立分身")
                ProfileRow(
                    "账号隔离状态",
                    if (isCloneInstalled) "独立账号空间已就绪（多账号不串号）" else "待安装激活独立分身包"
                )

                Spacer(modifier = Modifier.height(4.dp))

                OutlinedButton(
                    onClick = onCreateShortcut,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(Icons.Default.AppShortcut, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("添加到手机桌面快捷方式", fontSize = 12.sp)
                }

                OutlinedButton(
                    onClick = onReinstallClone,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        if (isCloneInstalled) "重新生成并修复独立分身包" else "立即生成并安装独立分身包",
                        fontSize = 12.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onResetSpace,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("清理分身数据", fontSize = 12.sp)
                    }

                    OutlinedButton(
                        onClick = onDelete,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFF87171)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("删除分身", fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onLaunch,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    if (isCloneInstalled) "启动该分身" else "安装并激活",
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = Color(0xFF94A3B8))
            }
        }
    )
}

@Composable
fun ProfileRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0F172A), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, fontSize = 11.sp, color = Color(0xFF94A3B8))
        Text(
            text = value,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFFE2E8F0)
        )
    }
}

@Composable
fun DrawableImage(drawable: Drawable?, modifier: Modifier = Modifier) {
    val bitmap = remember(drawable) {
        drawable?.let {
            val width = if (it.intrinsicWidth > 0) it.intrinsicWidth else 128
            val height = if (it.intrinsicHeight > 0) it.intrinsicHeight else 128
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            it.setBounds(0, 0, canvas.width, canvas.height)
            it.draw(canvas)
            bmp.asImageBitmap()
        }
    }
    if (bitmap != null) {
        Image(bitmap = bitmap, contentDescription = null, modifier = modifier)
    } else {
        Box(
            modifier = modifier.background(Color(0xFF1E293B), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.Android, contentDescription = null, tint = Color(0xFF10B981))
        }
    }
}
