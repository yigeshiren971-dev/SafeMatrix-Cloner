package com.safematrix.cloner

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.safematrix.cloner.engine.CloneRepository
import com.safematrix.cloner.engine.SystemProfileEngine
import com.safematrix.cloner.model.AntiBanConfig
import com.safematrix.cloner.model.CloneInstance
import com.safematrix.cloner.model.EngineMode
import com.safematrix.cloner.model.InstalledAppInfo
import com.safematrix.cloner.model.RiskLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val repository = CloneRepository(applicationContext)

        setContent {
            val safeMatrixTheme = darkColorScheme(
                primary = Color(0xFF10B981),
                secondary = Color(0xFF38BDF8),
                tertiary = Color(0xFFA78BFA),
                background = Color(0xFF0B0F19),
                surface = Color(0xFF131B2E)
            )

            MaterialTheme(colorScheme = safeMatrixTheme) {
                SafeMatrixMainApp(repository = repository)
            }
        }
    }
}

@Composable
fun SafeMatrixMainApp(repository: CloneRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var currentTab by remember { mutableIntStateOf(0) }
    var clones by remember { mutableStateOf(repository.loadCloneInstances()) }
    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var antiBanConfig by remember { mutableStateOf(repository.loadAntiBanConfig()) }
    var isScanningApps by remember { mutableStateOf(true) }

    // 弹窗状态
    var appToCloneDialog by remember { mutableStateOf<InstalledAppInfo?>(null) }
    var selectedCloneForIdentity by remember { mutableStateOf<CloneInstance?>(null) }
    var selectedCloneForRename by remember { mutableStateOf<CloneInstance?>(null) }

    fun refreshAll() {
        scope.launch {
            isScanningApps = true
            val loadedClones = withContext(Dispatchers.IO) {
                repository.loadCloneInstances()
            }
            clones = loadedClones
            val scanned = withContext(Dispatchers.IO) {
                repository.scanInstalledApps(loadedClones)
            }
            installedApps = scanned
            isScanningApps = false
        }
    }

    LaunchedEffect(Unit) {
        refreshAll()
    }

    val iconMap = remember(installedApps) {
        installedApps.associate { it.packageName to it.icon }
    }

    Scaffold(
        containerColor = Color(0xFF0B0F19),
        floatingActionButton = {
            if (currentTab == 0) {
                FloatingActionButton(
                    onClick = { currentTab = 1 },
                    containerColor = Color(0xFF10B981),
                    contentColor = Color.White
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(imageVector = Icons.Default.Add, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = "添加多开分身", fontWeight = FontWeight.Bold)
                    }
                }
            }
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
                    label = { Text("多开分身 (${clones.size})") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color(0xFF10B981),
                        selectedTextColor = Color(0xFF10B981),
                        indicatorColor = Color(0xFF10B981).copy(alpha = 0.15f),
                        unselectedIconColor = Color(0xFF64748B),
                        unselectedTextColor = Color(0xFF64748B)
                    )
                )
                NavigationBarItem(
                    selected = currentTab == 1,
                    onClick = { currentTab = 1 },
                    icon = { Icon(Icons.Default.Apps, contentDescription = null) },
                    label = { Text("应用库·无限开") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color(0xFF38BDF8),
                        selectedTextColor = Color(0xFF38BDF8),
                        indicatorColor = Color(0xFF38BDF8).copy(alpha = 0.15f),
                        unselectedIconColor = Color(0xFF64748B),
                        unselectedTextColor = Color(0xFF64748B)
                    )
                )
                NavigationBarItem(
                    selected = currentTab == 2,
                    onClick = { currentTab = 2 },
                    icon = { Icon(Icons.Default.Security, contentDescription = null) },
                    label = { Text("防封安全中心") },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color(0xFFA78BFA),
                        selectedTextColor = Color(0xFFA78BFA),
                        indicatorColor = Color(0xFFA78BFA).copy(alpha = 0.15f),
                        unselectedIconColor = Color(0xFF64748B),
                        unselectedTextColor = Color(0xFF64748B)
                    )
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentTab) {
                0 -> CloneMatrixScreen(
                    clones = clones,
                    iconMap = iconMap,
                    antiBanConfig = antiBanConfig,
                    onLaunchClone = { instance ->
                        val res = repository.launchClone(instance)
                        clones = repository.loadCloneInstances()
                        res.onSuccess { msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            Toast.makeText(context, "启动失败: ${err.message}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onQuickAddOneMore = { pkgName ->
                        val targetApp = installedApps.find { it.packageName == pkgName }
                        if (targetApp != null) {
                            val created = repository.createCloneInstances(
                                app = targetApp,
                                count = 1,
                                customTagPrefix = "",
                                engineMode = antiBanConfig.preferredEngine
                            )
                            refreshAll()
                            Toast.makeText(
                                context,
                                "已秒级创建 ${created.firstOrNull()?.customLabel} (已自动绑定独立一机一码指纹)",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            currentTab = 1
                        }
                    },
                    onShowIdentityDialog = { selectedCloneForIdentity = it },
                    onRenameClone = { selectedCloneForRename = it },
                    onCreateShortcut = { instance ->
                        val res = repository.createDesktopShortcut(instance, iconMap[instance.packageName])
                        res.onSuccess {
                            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                        }.onFailure {
                            Toast.makeText(context, it.message, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDeleteClone = { instance ->
                        repository.deleteCloneInstance(instance.id)
                        refreshAll()
                        Toast.makeText(context, "已销毁分身 [${instance.customLabel}] 及其沙盒数据", Toast.LENGTH_SHORT).show()
                    },
                    onGoToAppLibrary = { currentTab = 1 }
                )

                1 -> InstalledAppLibraryScreen(
                    installedApps = installedApps,
                    isScanning = isScanningApps,
                    onRefresh = { refreshAll() },
                    onSelectAppToClone = { appToCloneDialog = it }
                )

                2 -> AntiBanSecurityCenterScreen(
                    config = antiBanConfig,
                    onUpdateConfig = { newConfig ->
                        antiBanConfig = newConfig
                        repository.saveAntiBanConfig(newConfig)
                    }
                )
            }
        }
    }

    // 1. 无限多开批量创建弹窗
    appToCloneDialog?.let { targetApp ->
        CreateClonesBatchDialog(
            app = targetApp,
            defaultEngine = antiBanConfig.preferredEngine,
            onDismiss = { appToCloneDialog = null },
            onConfirmCreate = { count, customTag, chosenEngine ->
                val createdList = repository.createCloneInstances(
                    app = targetApp,
                    count = count,
                    customTagPrefix = customTag,
                    engineMode = chosenEngine
                )
                appToCloneDialog = null
                refreshAll()
                currentTab = 0
                Toast.makeText(
                    context,
                    "成功为 [${targetApp.appName}] 新增 ${createdList.size} 个防封独立分身！",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }

    // 2. 一机一码设备指纹详情与一键洗白弹窗
    selectedCloneForIdentity?.let { instance ->
        DeviceIdentityDetailDialog(
            instance = instance,
            onDismiss = { selectedCloneForIdentity = null },
            onResetIdentity = {
                val updated = repository.resetDeviceIdentityAndClearData(instance.id)
                selectedCloneForIdentity = updated
                refreshAll()
                Toast.makeText(
                    context,
                    "已为 [${instance.customLabel}] 洗白并生成全新一机一码硬件指纹！",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }

    // 3. 修改分身名称与切换防封引擎弹窗
    selectedCloneForRename?.let { instance ->
        EditCloneMetaDialog(
            instance = instance,
            onDismiss = { selectedCloneForRename = null },
            onSave = { newLabel, newEngine ->
                repository.updateCloneMeta(instance.id, newLabel, newEngine)
                selectedCloneForRename = null
                refreshAll()
                Toast.makeText(context, "分身配置已更新", Toast.LENGTH_SHORT).show()
            }
        )
    }
}

@Composable
private fun CloneMatrixScreen(
    clones: List<CloneInstance>,
    iconMap: Map<String, Drawable?>,
    antiBanConfig: AntiBanConfig,
    onLaunchClone: (CloneInstance) -> Unit,
    onQuickAddOneMore: (String) -> Unit,
    onShowIdentityDialog: (CloneInstance) -> Unit,
    onRenameClone: (CloneInstance) -> Unit,
    onCreateShortcut: (CloneInstance) -> Unit,
    onDeleteClone: (CloneInstance) -> Unit,
    onGoToAppLibrary: () -> Unit
) {
    val grouped = remember(clones) {
        clones.groupBy { it.packageName }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 顶部防封护盾总览卡片
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF131C31)),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(Color(0xFF10B981).copy(alpha = 0.18f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.VerifiedUser,
                                    contentDescription = null,
                                    tint = Color(0xFF10B981)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = "灵境双引擎防封护盾 · 运行中",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    text = "当前默认：${antiBanConfig.preferredEngine.title}",
                                    color = Color(0xFF34D399),
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SecurityStatPill(
                            title = "已创建分身",
                            value = "${clones.size} 个",
                            color = Color(0xFF38BDF8),
                            modifier = Modifier.weight(1f)
                        )
                        SecurityStatPill(
                            title = "一机一码隔离",
                            value = "100% 独立",
                            color = Color(0xFF10B981),
                            modifier = Modifier.weight(1f)
                        )
                        SecurityStatPill(
                            title = "原版签名穿透",
                            value = if (antiBanConfig.enableSignatureSpoof) "已锁定" else "关闭",
                            color = Color(0xFFA78BFA),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        if (clones.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF131B2E)),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(52.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "尚未创建多开分身",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "支持闲鱼、支付宝、微信、QQ 等任意已安装 APP 无限个数多开。\n每个分身自动分配独立进程 (:p0~:p9) 与合规一机一码设备指纹，严防同机关联封号。",
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Button(
                            onClick = onGoToAppLibrary,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("立即选择已安装 APP 创建分身", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else {
            grouped.forEach { (pkgName, pkgClones) ->
                val sample = pkgClones.first()
                item(key = "header_$pkgName") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppIconImage(drawable = iconMap[pkgName], sizeDp = 28)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "${sample.appName} (已开 ${pkgClones.size} 个分身)",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }

                        // 一键无限再开一个按钮
                        AssistChip(
                            onClick = { onQuickAddOneMore(pkgName) },
                            label = {
                                Text(
                                    text = "+ 再开一个 (#${(pkgClones.maxOfOrNull { it.instanceIndex } ?: 0) + 1})",
                                    color = Color(0xFF10B981),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = Color(0xFF10B981).copy(alpha = 0.12f)
                            ),
                            border = null
                        )
                    }
                }

                items(items = pkgClones, key = { it.id }) { clone ->
                    CloneInstanceCard(
                        instance = clone,
                        icon = iconMap[clone.packageName],
                        onLaunch = { onLaunchClone(clone) },
                        onShowIdentity = { onShowIdentityDialog(clone) },
                        onRename = { onRenameClone(clone) },
                        onShortcut = { onCreateShortcut(clone) },
                        onDelete = { onDeleteClone(clone) }
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(72.dp))
            }
        }
    }
}

@Composable
private fun CloneInstanceCard(
    instance: CloneInstance,
    icon: Drawable?,
    onLaunch: () -> Unit,
    onShowIdentity: () -> Unit,
    onRename: () -> Unit,
    onShortcut: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF151E32)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        AppIconImage(drawable = icon, sizeDp = 46)
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .background(Color(0xFF10B981), CircleShape)
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = "#${instance.instanceIndex}",
                                color = Color.Black,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Text(
                            text = instance.customLabel,
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val badgeColor = if (instance.engineMode == EngineMode.SYSTEM_NATIVE_PROFILE) {
                                Color(0xFFF59E0B)
                            } else {
                                Color(0xFF38BDF8)
                            }
                            Text(
                                text = instance.engineMode.badge,
                                color = badgeColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .background(badgeColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )

                            Text(
                                text = "独立进程 :p${instance.assignedProcessSlot}",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }

                Button(
                    onClick = onLaunch,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = "启动", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 一机一码设备指纹摘要条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0E1525))
                    .clickable { onShowIdentity() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Fingerprint,
                        contentDescription = null,
                        tint = Color(0xFF34D399),
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "一机一码 AID: ${instance.deviceIdentity.androidId.take(10)}.. | BSSID: ${instance.deviceIdentity.wifiBssid}",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Text(
                    text = "详情/洗白 >",
                    color = Color(0xFF38BDF8),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 底部快捷工具栏
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onShowIdentity,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Default.Fingerprint, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("设备码隔离", fontSize = 12.sp)
                }

                TextButton(
                    onClick = onShortcut,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("桌面图标", fontSize = 12.sp)
                }

                TextButton(
                    onClick = onRename,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("改名/引擎", fontSize = 12.sp)
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "删除分身",
                        tint = Color(0xFFEF4444),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun InstalledAppLibraryScreen(
    installedApps: List<InstalledAppInfo>,
    isScanning: Boolean,
    onRefresh: () -> Unit,
    onSelectAppToClone: (InstalledAppInfo) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }

    val filteredApps = remember(installedApps, searchQuery) {
        if (searchQuery.isBlank()) {
            installedApps
        } else {
            val q = searchQuery.trim().lowercase()
            installedApps.filter {
                it.appName.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "本机已安装应用库 (${installedApps.size})",
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "选择任意 APP 可一次连开 1 ~ 20 个独立防封分身，同一应用不限多开次数",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
            }
            IconButton(onClick = onRefresh) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "刷新应用列表",
                    tint = Color(0xFF38BDF8)
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("搜索已安装应用（如：闲鱼、微信、支付宝、QQ...）", fontSize = 13.sp) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = Color(0xFF131B2E),
                unfocusedContainerColor = Color(0xFF131B2E),
                focusedBorderColor = Color(0xFF38BDF8),
                unfocusedBorderColor = Color(0xFF1E293B),
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White
            )
        )

        Spacer(modifier = Modifier.height(12.dp))

        if (isScanning) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color(0xFF10B981))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("正在扫描已安装应用及内嵌风控 SDK 特征...", color = Color(0xFF94A3B8), fontSize = 13.sp)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(items = filteredApps, key = { it.packageName }) { app ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF151E32)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AppIconImage(drawable = app.icon, sizeDp = 46)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = app.appName,
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp
                                        )
                                        if (app.cloneCount > 0) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "已开 ${app.cloneCount} 个",
                                                color = Color(0xFF10B981),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier
                                                    .background(
                                                        Color(0xFF10B981).copy(alpha = 0.15f),
                                                        RoundedCornerShape(6.dp)
                                                    )
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = app.packageName,
                                        color = Color(0xFF64748B),
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    val riskColor = when (app.riskLevel) {
                                        RiskLevel.EXTREME -> Color(0xFFF59E0B)
                                        RiskLevel.HIGH -> Color(0xFF38BDF8)
                                        RiskLevel.NORMAL -> Color(0xFF94A3B8)
                                    }
                                    Text(
                                        text = "${app.riskLevel.label} · ${app.detectedSecuritySdks.firstOrNull() ?: ""}",
                                        color = riskColor,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Button(
                                onClick = { onSelectAppToClone(app) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8)),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    tint = Color(0xFF0F172A),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (app.cloneCount == 0) "多开" else "继续加开",
                                    color = Color(0xFF0F172A),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AntiBanSecurityCenterScreen(
    config: AntiBanConfig,
    onUpdateConfig: (AntiBanConfig) -> Unit
) {
    val context = LocalContext.current
    val zeroBanScript = remember {
        SystemProfileEngine.buildZeroBanProvisionCommand("com.taobao.idlefish", 1)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "防封安全中心 · 双引擎与反检测矩阵",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "针对闲鱼、支付宝、微信、QQ 的安全 SDK 检测逻辑，提供全链路特征隐匿与系统级容器隔离",
                color = Color(0xFF94A3B8),
                fontSize = 12.sp
            )
        }

        // 双引擎模式切换卡片
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151E32)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "默认多开引擎选择",
                        color = Color(0xFF38BDF8),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    EngineMode.entries.forEach { mode ->
                        val isSelected = config.preferredEngine == mode
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) Color(0xFF10B981).copy(alpha = 0.14f) else Color(0xFF0E1525))
                                .border(
                                    width = 1.dp,
                                    color = if (isSelected) Color(0xFF10B981) else Color(0xFF1E293B),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    onUpdateConfig(config.copy(preferredEngine = mode))
                                }
                                .padding(12.dp)
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = mode.title,
                                        color = if (isSelected) Color(0xFF10B981) else Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp
                                    )
                                    Text(
                                        text = if (isSelected) "当前选中" else mode.badge,
                                        color = if (isSelected) Color(0xFF10B981) else Color(0xFF94A3B8),
                                        fontSize = 11.sp
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = mode.description,
                                    color = Color(0xFF94A3B8),
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // 6 大防封护盾实时开关
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151E32)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "六大核心防封护盾策略",
                        color = Color(0xFF10B981),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    ShieldSwitchRow(
                        title = "1. 官方原版 V2/V3 签名穿透保护",
                        subtitle = "拦截 PackageManager 签名自检，100% 返回真机上正版 APK 的官方证书，严防因重签名导致微信/支付宝秒封",
                        checked = config.enableSignatureSpoof,
                        onCheckedChange = { onUpdateConfig(config.copy(enableSignatureSpoof = it)) }
                    )
                    ShieldSwitchRow(
                        title = "2. 一机一码持久化硬件指纹隔离",
                        subtitle = "每个分身绑定独立且符合 Luhn/IEEE OUI 校验的 ANDROID_ID、MediaDrm ID、OAID、序列号，防同设备连坐封号",
                        checked = config.enableDeviceIdIsolation,
                        onCheckedChange = { onUpdateConfig(config.copy(enableDeviceIdIsolation = it)) }
                    )
                    ShieldSwitchRow(
                        title = "3. /proc/self/maps 与调用栈去特征清洗",
                        subtitle = "通过 Native prctl 伪装进程名并过滤包含多开宿主的异常调用栈，对抗阿里无线保镖与腾讯图灵盾内存扫描",
                        checked = config.enableMapsAndStackClean,
                        onCheckedChange = { onUpdateConfig(config.copy(enableMapsAndStackClean = it)) }
                    )
                    ShieldSwitchRow(
                        title = "4. 隐藏 ADB 调试、开发者选项与敏感应用列表",
                        subtitle = "将 ADB_ENABLED 伪装为 0，并对分身隐藏手机内安装的其它多开器/Magisk/Hook 工具包名",
                        checked = config.enableHideAdbAndRoot,
                        onCheckedChange = { onUpdateConfig(config.copy(enableHideAdbAndRoot = it)) }
                    )
                    ShieldSwitchRow(
                        title = "5. Wi-Fi BSSID 路由器节点微扰防关联",
                        subtitle = "为不同分身分配不同的合规家用路由器 BSSID，防止 5 个闲鱼/微信号在同一毫秒上报完全相同的 AP 节点触发群控风控",
                        checked = config.enableWifiBssidPerturbation,
                        onCheckedChange = { onUpdateConfig(config.copy(enableWifiBssidPerturbation = it)) }
                    )
                    ShieldSwitchRow(
                        title = "6. Android 12+ 幽灵进程 (PhantomProcess) 防强杀",
                        subtitle = "维持多开子进程池前台关联优先级，防止开启超过 10 个分身时被高版本安卓系统后台强杀",
                        checked = config.enablePhantomProcessGuard,
                        onCheckedChange = { onUpdateConfig(config.copy(enablePhantomProcessGuard = it)) }
                    )
                }
            }
        }

        // 金刚盾系统级零封号 ADB / Shizuku 增强脚本卡片
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151E32)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Terminal,
                            contentDescription = null,
                            tint = Color(0xFFF59E0B),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "金刚盾 · 系统多用户零封号增强命令 (支持无线调试/ADB)",
                            color = Color(0xFFF59E0B),
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "如需在绝对零 Hook 的系统原生 zygote 容器中无限多开微信/闲鱼/支付宝，并彻底解除 Android 12~15 的 32 个子进程上限，可在无线调试或电脑 ADB 中执行：",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF090D16))
                            .padding(10.dp)
                    ) {
                        Text(
                            text = zeroBanScript,
                            color = Color(0xFF34D399),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("SafeMatrixZeroBanCmd", zeroBanScript))
                            Toast.makeText(context, "已复制金刚盾系统级防封增强命令", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("一键复制系统级零封号 & 解除进程上限指令", color = Color.White)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateClonesBatchDialog(
    app: InstalledAppInfo,
    defaultEngine: EngineMode,
    onDismiss: () -> Unit,
    onConfirmCreate: (count: Int, customTag: String, engineMode: EngineMode) -> Unit
) {
    var batchCount by remember { mutableIntStateOf(1) }
    var customTag by remember { mutableStateOf("") }
    var selectedEngine by remember { mutableStateOf(defaultEngine) }

    val quickCounts = listOf(1, 2, 3, 5, 10)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151E32),
        titleContentColor = Color.White,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIconImage(drawable = app.icon, sizeDp = 36)
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(text = "多开 [${app.appName}]", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "当前已有 ${app.cloneCount} 个分身 · 支持无限叠加创建",
                        color = Color(0xFF34D399),
                        fontSize = 12.sp
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = app.riskLevel.protectionAdvice,
                    color = Color(0xFFFBBF24),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFFF59E0B).copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                        .padding(8.dp)
                )

                Text(text = "本次连续创建分身个数：", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickCounts.forEach { num ->
                        FilterChip(
                            selected = batchCount == num,
                            onClick = { batchCount = num },
                            label = { Text("+${num}个") }
                        )
                    }
                }

                OutlinedTextField(
                    value = customTag,
                    onValueChange = { customTag = it },
                    label = { Text("自定义标签备注 (选填，如：工作号、数码小店)", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )

                Text(text = "选择防封隔离引擎：", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                EngineMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (selectedEngine == mode) Color(0xFF10B981).copy(alpha = 0.15f)
                                else Color(0xFF0E1525)
                            )
                            .clickable { selectedEngine = mode }
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (selectedEngine == mode) "● ${mode.title}" else "○ ${mode.title}",
                            color = if (selectedEngine == mode) Color(0xFF10B981) else Color(0xFFCBD5E1),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmCreate(batchCount, customTag.trim(), selectedEngine) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
            ) {
                Text("立即创建 $batchCount 个独立分身", fontWeight = FontWeight.Bold)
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
private fun DeviceIdentityDetailDialog(
    instance: CloneInstance,
    onDismiss: () -> Unit,
    onResetIdentity: () -> Unit
) {
    val id = instance.deviceIdentity
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151E32),
        titleContentColor = Color.White,
        title = {
            Column {
                Text(text = "一机一码防封档案 · ${instance.customLabel}", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = "该分身专属硬件指纹已持久化锁定，与本机及其它分身完全隔离",
                    color = Color(0xFF34D399),
                    fontSize = 11.sp
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                IdentityItem("独立 ANDROID_ID", id.androidId)
                IdentityItem("MediaDrm 硬件版权ID (防闲鱼/支付宝穿透)", id.mediaDrmId.take(28) + "...")
                IdentityItem("合规 Luhn 15位识别码", id.imeiSimulator)
                IdentityItem("独立序列号 (Build.SERIAL)", id.serialNumber)
                IdentityItem("虚拟网卡 MAC (IEEE OUI 合规)", id.wifiMacAddress)
                IdentityItem("防同网关联 BSSID / SSID", "${id.wifiBssid} (${id.wifiSsid})")
                IdentityItem("虚拟匿名标识 (OAID)", id.oaid)
                IdentityItem("独立沙盒路径", instance.dataDirPath)
            }
        },
        confirmButton = {
            Button(
                onClick = onResetIdentity,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B))
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("一键洗白换新机 (重置指纹并清缓存)", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = Color(0xFFCBD5E1))
            }
        }
    )
}

@Composable
private fun EditCloneMetaDialog(
    instance: CloneInstance,
    onDismiss: () -> Unit,
    onSave: (String, EngineMode) -> Unit
) {
    var label by remember { mutableStateOf(instance.customLabel) }
    var engine by remember { mutableStateOf(instance.engineMode) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF151E32),
        titleContentColor = Color.White,
        title = { Text("配置分身 · #${instance.instanceIndex}", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("分身显示名称") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )

                Text("切换该分身的防封运行引擎：", color = Color.White, fontSize = 13.sp)
                EngineMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (engine == mode) Color(0xFF10B981).copy(alpha = 0.15f)
                                else Color(0xFF0E1525)
                            )
                            .clickable { engine = mode }
                            .padding(8.dp)
                    ) {
                        Text(
                            text = if (engine == mode) "● ${mode.title}" else "○ ${mode.title}",
                            color = if (engine == mode) Color(0xFF10B981) else Color(0xFFCBD5E1),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(label.trim(), engine) },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981))
            ) {
                Text("保存设置")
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
private fun IdentityItem(label: String, value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0E1525), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(text = label, color = Color(0xFF64748B), fontSize = 10.sp)
        Text(
            text = value,
            color = Color(0xFFE2E8F0),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun SecurityStatPill(
    title: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(Color(0xFF0B1120), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = value, color = color, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text(text = title, color = Color(0xFF94A3B8), fontSize = 11.sp)
    }
}

@Composable
private fun ShieldSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Spacer(modifier = Modifier.height(2.dp))
                Text(text = subtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = Color(0xFF10B981)
                )
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(top = 8.dp),
            color = Color(0xFF1E293B)
        )
    }
}

@Composable
private fun AppIconImage(drawable: Drawable?, sizeDp: Int) {
    val bitmap = remember(drawable) {
        if (drawable == null) null else {
            val w = drawable.intrinsicWidth.coerceAtLeast(96)
            val h = drawable.intrinsicHeight.coerceAtLeast(96)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            bmp.asImageBitmap()
        }
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(RoundedCornerShape((sizeDp / 4).dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(sizeDp.dp)
                .background(Color(0xFF1E293B), RoundedCornerShape((sizeDp / 4).dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Apps,
                contentDescription = null,
                tint = Color(0xFF38BDF8),
                modifier = Modifier.size((sizeDp * 0.6f).dp)
            )
        }
    }
}
