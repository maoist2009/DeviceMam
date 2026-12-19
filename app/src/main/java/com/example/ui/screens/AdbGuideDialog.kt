package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.admin.DeviceControlFacade
import com.example.admin.DoEnvironmentInspection
import com.example.admin.SecondaryUserInfo
import com.example.admin.ShizukuDoActivator
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed
import kotlinx.coroutines.launch

@Composable
fun AdbGuideDialog(
    onDismiss: () -> Unit,
    onActivationSuccess: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val adbCommand = "adb shell dpm set-device-owner ${context.packageName}/com.bintianqi.owndroid.Receiver"
    val privilege by DeviceControlFacade.privilegeState.collectAsStateWithLifecycle()
    val wasActiveOnOpen = remember { DeviceControlFacade.refreshPrivilegeState(context).isPrivilegeActive }

    var shizukuStatus by remember { mutableStateOf(ShizukuDoActivator.getStatus(context)) }
    val dhizukuAvailable = remember { ShizukuDoActivator.isDhizukuAvailable(context) }
    var isExecutingShizuku by remember { mutableStateOf(false) }
    var isExecutingOwnDroidAlt by remember { mutableStateOf(false) }
    var isInspecting by remember { mutableStateOf(false) }
    var inspection by remember { mutableStateOf<DoEnvironmentInspection?>(null) }
    var pendingRemoveUser by remember { mutableStateOf<SecondaryUserInfo?>(null) }
    var isRemovingUser by remember { mutableStateOf(false) }
    var executionResult by remember { mutableStateOf<String?>(null) }
    var executionError by remember { mutableStateOf<String?>(null) }
    var notifiedExternalActivation by remember { mutableStateOf(false) }

    fun refreshStatus() {
        shizukuStatus = ShizukuDoActivator.getStatus(context)
        DeviceControlFacade.refreshPrivilegeState(context)
    }

    fun openSystemSettings(action: String) {
        val launched = runCatching {
            context.startActivity(Intent(action))
            true
        }.getOrDefault(false)
        if (!launched) {
            runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                .onFailure { Toast.makeText(context, "无法打开系统设置", Toast.LENGTH_SHORT).show() }
        }
    }

    LaunchedEffect(Unit) {
        refreshStatus()
    }

    LaunchedEffect(privilege.isPrivilegeActive) {
        if (!wasActiveOnOpen && privilege.isPrivilegeActive && !notifiedExternalActivation &&
            !isExecutingShizuku && !isExecutingOwnDroidAlt
        ) {
            notifiedExternalActivation = true
            Toast.makeText(context, "检测到 Device Owner 托管已激活！", Toast.LENGTH_SHORT).show()
            onActivationSuccess()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(GuardianEmerald.copy(alpha = 0.2f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Bolt,
                        contentDescription = null,
                        tint = GuardianEmerald,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text("企业合规托管激活指引", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("支持 Shizuku 一键激活 OwnDroid / 传统 ADB 终端", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .fillMaxWidth()
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(
                                    imageVector = Icons.Default.Bolt,
                                    contentDescription = null,
                                    tint = if (shizukuStatus.isRunning) GuardianEmerald else GuardianCyan,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("方案一：直接调用 OwnDroid 激活引擎", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }

                            TextButton(
                                onClick = { refreshStatus() },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_refresh_shizuku")
                            ) {
                                Icon(imageVector = Icons.Default.Refresh, contentDescription = "刷新 Shizuku 状态", modifier = Modifier.size(14.dp), tint = GuardianCyan)
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("刷新", fontSize = 11.sp, color = GuardianCyan)
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val badgeColor = when {
                                !shizukuStatus.isInstalled -> GuardianAmber
                                !shizukuStatus.isRunning -> GuardianAmber
                                shizukuStatus.hasPermission -> GuardianEmerald
                                else -> GuardianCyan
                            }
                            val statusText = when {
                                !shizukuStatus.isInstalled -> "未检测到 Shizuku 应用"
                                !shizukuStatus.isRunning -> "Shizuku 未运行 (可通过无线调试一键启动)"
                                shizukuStatus.hasPermission -> "Shizuku 服务运行中 (v${shizukuStatus.version} · 已授权)"
                                else -> "Shizuku 运行中 (待授权)"
                            }

                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .background(badgeColor, CircleShape)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = statusText,
                                fontSize = 12.sp,
                                color = badgeColor,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        if (shizukuStatus.isRunning) {
                            if (!shizukuStatus.hasPermission) {
                                Button(
                                    onClick = {
                                        ShizukuDoActivator.requestPermission { granted ->
                                            refreshStatus()
                                            Toast.makeText(
                                                context,
                                                if (granted) "Shizuku 授权成功！" else "Shizuku 授权被拒绝",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_request_shizuku_perm"),
                                    colors = ButtonDefaults.buttonColors(containerColor = GuardianCyan)
                                ) {
                                    Text("授予企业安全 Shizuku 权限", fontWeight = FontWeight.Bold, color = Color.Black)
                                }
                            } else {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            isExecutingShizuku = true
                                            executionResult = null
                                            executionError = null
                                            val res = ShizukuDoActivator.activateDeviceOwner(context)
                                            isExecutingShizuku = false
                                            if (res.success) {
                                                val legacyNote = if (res.restoredPackages.isNotEmpty()) {
                                                    "\n已自动暂禁并恢复 ${res.restoredPackages.size} 个账号认证包: ${res.restoredPackages.joinToString()}"
                                                } else ""
                                                executionResult = "激活成功！OwnDroid Device Owner 托管已就绪。$legacyNote"
                                                Toast.makeText(context, "托管成功激活！", Toast.LENGTH_LONG).show()
                                                onActivationSuccess()
                                            } else {
                                                executionError = res.error.ifEmpty { res.output }.ifEmpty { "激活失败 (退出码 ${res.exitCode})" }
                                                isInspecting = true
                                                inspection = ShizukuDoActivator.inspectEnvironment(context)
                                                isInspecting = false
                                            }
                                        }
                                    },
                                    enabled = !isExecutingShizuku && !isInspecting,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_shizuku_activate"),
                                    colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald)
                                ) {
                                    if (isExecutingShizuku) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.Black, strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("正在调用 OwnDroid ActivationService...", color = Color.Black)
                                    } else {
                                        Icon(imageVector = Icons.Default.CheckCircle, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("立即一键激活企业托管 (免电脑)", fontWeight = FontWeight.Bold, color = Color.Black)
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            isInspecting = true
                                            inspection = ShizukuDoActivator.inspectEnvironment(context)
                                            isInspecting = false
                                        }
                                    },
                                    enabled = !isInspecting && !isExecutingShizuku,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_shizuku_preflight"),
                                ) {
                                    if (isInspecting) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("正在排查账号/分身用户/现存 Owner...", fontSize = 12.sp)
                                    } else {
                                        Text("环境预检 (检测账号与次级用户/分身)", fontSize = 12.sp)
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/guide/setup/")))
                                        }.onFailure {
                                            Toast.makeText(context, "无法打开浏览器", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_shizuku_guide")
                                ) {
                                    Icon(imageVector = Icons.Default.HelpOutline, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("教程", fontSize = 11.sp)
                                }

                                Button(
                                    onClick = {
                                        val pm = context.packageManager
                                        val launchIntent = pm.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                                        if (launchIntent != null) {
                                            context.startActivity(launchIntent)
                                        } else {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/RikkaApps/Shizuku/releases")))
                                            }.onFailure {
                                                Toast.makeText(context, "无法打开下载页面", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_open_shizuku"),
                                    colors = ButtonDefaults.buttonColors(containerColor = GuardianCyan)
                                ) {
                                    Icon(imageVector = Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.Black)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (shizukuStatus.isInstalled) "打开 Shizuku" else "下载 Shizuku", fontSize = 11.sp, color = Color.Black, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        isExecutingOwnDroidAlt = true
                                        executionResult = null
                                        executionError = null
                                        val res = ShizukuDoActivator.activateByRoot(context)
                                        isExecutingOwnDroidAlt = false
                                        if (res.success) {
                                            val legacyNote = if (res.restoredPackages.isNotEmpty()) {
                                                "\n已自动暂禁并恢复 ${res.restoredPackages.size} 个账号认证包"
                                            } else ""
                                            executionResult = "Root 激活成功！$legacyNote"
                                            Toast.makeText(context, "Root 托管激活成功！", Toast.LENGTH_LONG).show()
                                            onActivationSuccess()
                                        } else {
                                            executionError = res.error.ifEmpty { res.output }.ifEmpty { "Root 激活失败" }
                                        }
                                    }
                                },
                                enabled = !isExecutingShizuku && !isExecutingOwnDroidAlt,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_owndroid_root_activate"),
                            ) {
                                Text(if (isExecutingOwnDroidAlt) "Root 执行中..." else "Root 一键激活", fontSize = 11.sp)
                            }

                            if (dhizukuAvailable) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            isExecutingOwnDroidAlt = true
                                            executionResult = null
                                            executionError = null
                                            val res = ShizukuDoActivator.activateByDhizuku(context)
                                            isExecutingOwnDroidAlt = false
                                            if (res.success) {
                                                executionResult = "已从 Dhizuku 接收 Device Owner 权限！"
                                                Toast.makeText(context, "Dhizuku 授权接收成功！", Toast.LENGTH_LONG).show()
                                                onActivationSuccess()
                                            } else {
                                                executionError = res.error.ifEmpty { res.output }.ifEmpty { "Dhizuku 转移失败" }
                                            }
                                        }
                                    },
                                    enabled = !isExecutingShizuku && !isExecutingOwnDroidAlt,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_owndroid_dhizuku_activate"),
                                ) {
                                    Text("Dhizuku 转移接收", fontSize = 11.sp)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        OutlinedButton(
                            onClick = {
                                val intent = Intent(context, com.bintianqi.owndroid.MainActivity::class.java).apply {
                                    putExtra("extra_start_destination", "working_modes")
                                }
                                context.startActivity(intent)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_open_owndroid_working_modes"),
                        ) {
                            Icon(imageVector = Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("打开 OwnDroid 原生激活工作模式面板", fontSize = 11.sp)
                        }

                        if (executionResult != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(executionResult!!, color = GuardianEmerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        if (executionError != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(imageVector = Icons.Default.Warning, contentDescription = null, tint = GuardianRed, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(executionError!!, color = GuardianRed, fontSize = 11.sp)
                            }
                        }

                        inspection?.let { env ->
                            Spacer(modifier = Modifier.height(10.dp))
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (!env.success) {
                                    Text("环境检测失败: ${env.error}", fontSize = 11.sp, color = GuardianRed)
                                } else {
                                    val normalizedOwners = ShizukuDoActivator.normalizeOwnersRaw(env.existingOwnersRaw)
                                    val hasBlockingIssue = env.accounts.isNotEmpty() || env.secondaryUsers.isNotEmpty() ||
                                        normalizedOwners.isNotBlank()
                                    Text(
                                        text = if (hasBlockingIssue) "预检发现阻止 Device Owner 激活的条件：" else "预检通过：未发现账号或次级用户冲突",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = if (hasBlockingIssue) GuardianAmber else GuardianEmerald,
                                    )

                                    if (normalizedOwners.isNotBlank()) {
                                        Text("现存管理员/Owner: $normalizedOwners", fontSize = 11.sp, color = GuardianRed)
                                    }

                                    if (env.accounts.isNotEmpty()) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                "检测到 ${env.accounts.size} 个系统账号 (需在系统设置中手动暂时退出):",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = GuardianAmber,
                                            )
                                            env.accounts.take(6).forEach { acc ->
                                                Text("• $acc", fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                                            }
                                            OutlinedButton(
                                                onClick = { openSystemSettings(Settings.ACTION_SYNC_SETTINGS) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .testTag("btn_open_account_settings"),
                                            ) {
                                                Text("前往系统账号设置暂退账号", fontSize = 11.sp)
                                            }
                                        }
                                    }

                                    if (env.secondaryUsers.isNotEmpty()) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                "检测到 ${env.secondaryUsers.size} 个次级用户/应用分身 (会阻断 DO 激活):",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = GuardianAmber,
                                            )
                                            env.secondaryUsers.forEach { user ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        "ID=${user.id} · ${user.name}${if (user.isRunning) " [运行中]" else ""}",
                                                        fontSize = 11.sp,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    OutlinedButton(
                                                        onClick = { pendingRemoveUser = user },
                                                        enabled = !isRemovingUser,
                                                        modifier = Modifier.heightIn(min = 48.dp),
                                                    ) {
                                                        Text("移除用户", fontSize = 11.sp, color = GuardianRed)
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    val showMiuiHint = env.isMiui || (executionError?.contains("SecurityException", ignoreCase = true) == true)
                                    if (showMiuiHint) {
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(
                                                "Xiaomi/HyperOS (${env.miuiVersion.ifBlank { "MIUI" }}): 请确保在开发者选项中开启「USB 调试（安全设置）」，否则 Shizuku 调用 dpm 会触发权限拒绝。",
                                                fontSize = 11.sp,
                                                color = GuardianCyan,
                                            )
                                            OutlinedButton(
                                                onClick = { openSystemSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .testTag("btn_open_dev_options"),
                                            ) {
                                                Text("打开开发者选项", fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Spacer(modifier = Modifier.height(14.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(imageVector = Icons.Default.Terminal, contentDescription = null, tint = GuardianEmerald, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("方案二：电脑 ADB 终端配置", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "手机连接电脑并开启 USB 调试，执行以下指令激活 OwnDroid 托管组件：",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(8.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp))
                        .padding(12.dp)
                ) {
                    Text(
                        text = adbCommand,
                        color = GuardianCyan,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("ADB Command", adbCommand))
                        Toast.makeText(context, "命令已复制到剪贴板", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_copy_adb_cmd")
                ) {
                    Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                    Text("复制 ADB 配置命令", fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text("配置常见问题排查：", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "• 账号冲突：若提示「there are already some accounts」，请先暂时退出系统账号，激活后再重新登录；\n" +
                           "• 小米 / HyperOS：务必在开发者选项开启「USB 调试（安全设置）」；\n" +
                           "• 随时解绑：在「设备解绑与应用清算」可随时一键释放 Device Owner。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_close_adb_guide")
            ) {
                Text("关闭", color = GuardianEmerald, fontWeight = FontWeight.Bold)
            }
        }
    )

    pendingRemoveUser?.let { targetUser ->
        AlertDialog(
            onDismissRequest = { if (!isRemovingUser) pendingRemoveUser = null },
            title = { Text("确认移除次级用户/分身？", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "即将通过 Shizuku 执行 pm remove-user ${targetUser.id}。\n" +
                        "目标用户：「${targetUser.name}」(ID=${targetUser.id})\n\n" +
                        "移除后该分身空间或次级用户内的应用与数据将被永久清除，无法恢复。是否继续？",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                Button(
                    enabled = !isRemovingUser,
                    onClick = {
                        scope.launch {
                            isRemovingUser = true
                            val rmRes = ShizukuDoActivator.removeUser(context, targetUser.id)
                            isRemovingUser = false
                            pendingRemoveUser = null
                            if (rmRes.success) {
                                Toast.makeText(context, "已移除用户 ID=${targetUser.id}", Toast.LENGTH_SHORT).show()
                                isInspecting = true
                                inspection = ShizukuDoActivator.inspectEnvironment(context)
                                isInspecting = false
                            } else {
                                Toast.makeText(
                                    context,
                                    "移除失败: ${rmRes.error.ifBlank { rmRes.output }}",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GuardianRed),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(if (isRemovingUser) "正在移除..." else "确认移除", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isRemovingUser,
                    onClick = { pendingRemoveUser = null },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("取消")
                }
            },
        )
    }
}
