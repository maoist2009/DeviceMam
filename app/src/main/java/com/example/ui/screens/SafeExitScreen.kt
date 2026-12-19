package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.example.downer.AuditApp
import com.example.downer.DownerCleaner
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.launch

@Composable
fun SafeExitScreen(
    onExitCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var auditedApps by remember { mutableStateOf<List<AuditApp>>(emptyList()) }
    var showConfirmDialog by remember { mutableStateOf(false) }
    var pendingKeepDeviceOwner by remember { mutableStateOf(false) }
    var isExecutingExit by remember { mutableStateOf(false) }
    var currentProgressText by remember { mutableStateOf("") }
    var currentProgressValue by remember { mutableFloatStateOf(0f) }

    val orgLock by OrgPolicyLockStore.state.collectAsStateWithLifecycle()
    val privilege by DeviceControlFacade.privilegeState.collectAsStateWithLifecycle()
    val hasOrgPolicy = DownerCleaner.hasActiveOrgPolicy(orgLock)
    val shouldWipeOnExit = DownerCleaner.shouldWipeSideloadedOnExit(orgLock)
    val isDo = privilege.isPrivilegeActive

    fun refreshAudit() {
        OrgPolicyLockStore.reloadFromDisk()
        auditedApps = DownerCleaner.auditApps(context)
    }

    LaunchedEffect(isDo, orgLock) {
        refreshAudit()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                DeviceControlFacade.refreshPrivilegeState(context)
                refreshAudit()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val sideloadedApps = auditedApps.filter { it.isSideloaded }
    val storeApps = auditedApps.filter { !it.isSideloaded }
    val accentColor = if (shouldWipeOnExit) GuardianRed else GuardianEmerald

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    text = "事后违约自救与主权保障：若原本受信任的管理员后期突然强推高危权限升级（如擅自开启退出清算），本地将拦截静默生效；本页严格按您最后一次知情确认的条款执行解除与清算。",
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = accentColor.copy(alpha = 0.12f)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (shouldWipeOnExit) Icons.Default.Warning else Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = accentColor
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                shouldWipeOnExit -> "设备自主解绑与应用合规清算 (Downer)"
                                !hasOrgPolicy -> "设备自主解除托管 (未接受管控 · 免卸载)"
                                else -> "设备自主解绑 (组织策略免清算 · 保留应用)"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = accentColor,
                            modifier = Modifier.testTag("txt_downer_header_mode"),
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = when {
                            shouldWipeOnExit ->
                                "当前已应用组织策略且开启退出清算：注销 Device Owner 前，系统将停止保活与 Exclave 组织专网、清除 [ORG] 策略锁，并静默卸载下方待清算的侧载应用。"
                            !hasOrgPolicy ->
                                "当前设备尚未接受或应用任何组织管控策略。解除 Device Owner 托管时将跳过应用清算步骤，直接清理权限并完整保留所有个人与侧载应用。"
                            else ->
                                "当前组织策略已关闭退出清算（exitWipeSideloaded = false）：解除托管时仅停止保活与组织网关、清除策略锁并释放 Device Owner，不卸载任何已安装应用。"
                        },
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                .padding(10.dp)
                        ) {
                            Column {
                                Text(
                                    text = if (shouldWipeOnExit) "待清算侧载应用" else "第三方/侧载应用 (保留)",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = if (shouldWipeOnExit) "${sideloadedApps.size} 个" else "${sideloadedApps.size} 个 · 免卸载",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (shouldWipeOnExit) GuardianRed else GuardianCyan
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                .padding(10.dp)
                        ) {
                            Column {
                                Text("官方商店认证", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${storeApps.size} 个", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = GuardianEmerald)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    if (hasOrgPolicy && isDo) {
                        Button(
                            onClick = {
                                pendingKeepDeviceOwner = true
                                showConfirmDialog = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_downer_stop_manage_keep_do"),
                            colors = ButtonDefaults.buttonColors(containerColor = GuardianCyan),
                            enabled = !isExecutingExit,
                        ) {
                            Icon(imageVector = Icons.Default.VerifiedUser, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (shouldWipeOnExit) {
                                    "清算侧载并停止管理（保留 DO/DA 免再激活）"
                                } else {
                                    "停止企业管理但保留 DO/DA（保留应用）"
                                },
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.background,
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedButton(
                            onClick = {
                                pendingKeepDeviceOwner = false
                                showConfirmDialog = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_downer_execute_exit"),
                            enabled = !isExecutingExit,
                        ) {
                            Icon(
                                imageVector = if (shouldWipeOnExit) Icons.Default.DeleteForever else Icons.Default.LockOpen,
                                contentDescription = null,
                                tint = accentColor,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (shouldWipeOnExit) {
                                    "清算所有侧载应用并注销 DO 彻底解绑"
                                } else {
                                    "解除企业托管并注销 DO（保留所有应用）"
                                },
                                fontWeight = FontWeight.Bold,
                                color = accentColor,
                            )
                        }
                    } else {
                        Button(
                            onClick = {
                                pendingKeepDeviceOwner = false
                                showConfirmDialog = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_downer_execute_exit"),
                            colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                            enabled = !isExecutingExit && (isDo || hasOrgPolicy),
                        ) {
                            Icon(
                                imageVector = if (shouldWipeOnExit) Icons.Default.DeleteForever else Icons.Default.LockOpen,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when {
                                    hasOrgPolicy && shouldWipeOnExit -> "清算侧载并停止企业管理"
                                    hasOrgPolicy -> "停止企业管理（保留应用）"
                                    !isDo -> "当前非 Device Owner 状态"
                                    else -> "直接解除 Device Owner / DA 托管（不卸载应用）"
                                },
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("已安装第三方应用审计清单 (${auditedApps.size})", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                IconButton(
                    onClick = { refreshAudit() },
                    modifier = Modifier.testTag("btn_refresh_downer_audit")
                ) {
                    Icon(imageVector = Icons.Default.Refresh, contentDescription = "刷新审计列表")
                }
            }
        }

        items(auditedApps, key = { it.packageName }) { app ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.appName, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(app.packageName, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("安装来源: ${app.installerPackage ?: "未知"}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    val (badgeText, badgeColor) = when {
                        !app.isSideloaded -> "官方 · 保留" to GuardianEmerald
                        shouldWipeOnExit -> "待清算" to GuardianRed
                        else -> "侧载 · 保留" to GuardianCyan
                    }
                    Box(
                        modifier = Modifier
                            .background(badgeColor.copy(alpha = 0.15f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(badgeText, color = badgeColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = {
                Text(
                    text = when {
                        pendingKeepDeviceOwner && shouldWipeOnExit -> "确认清算侧载并停止管理（保留 DO/DA）？"
                        pendingKeepDeviceOwner -> "确认停止企业管理并保留 DO/DA 权限？"
                        shouldWipeOnExit -> "确认执行企业设备合规解绑并注销 DO？"
                        else -> "确认直接解除 Device Owner 托管？"
                    },
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = when {
                        pendingKeepDeviceOwner && shouldWipeOnExit ->
                            "此操作不可逆。\n\n即使保留 Device Owner，系统仍会按组织退出条款强制静默卸载 ${sideloadedApps.size} 个非官方商店侧载应用，清空全部 [ORG] 策略锁、保活、Always-On VPN 与企业网络规则，仅保留 Device Owner / DA 激活权限（省去后续重新激活 DO）。"
                        pendingKeepDeviceOwner ->
                            "系统将停止企业管控并清空全部 [ORG] 策略锁、保活、Always-On VPN 与系统限制，完整保留所有已安装应用，同时保留 Device Owner / DA 激活权限（省去后续重新激活 DO）。"
                        shouldWipeOnExit ->
                            "此操作不可逆。\n\n系统将静默卸载 ${sideloadedApps.size} 个非官方商店侧载应用，清空 Exclave 组织订阅规则与 OwnDroid 策略锁，并释放 Device Owner 托管权限。"
                        !hasOrgPolicy ->
                            "当前未接受组织管控策略。\n\n系统将直接清理残余限制并释放 Device Owner 托管权限，不会卸载任何个人或侧载应用（0 个卸载）。"
                        else ->
                            "组织策略允许免清算退出。\n\n系统将停用保活与组织专网并释放 Device Owner 托管权限，保留全部已安装应用（0 个卸载）。"
                    },
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        isExecutingExit = true
                        scope.launch {
                            val result = DownerCleaner.executeCleanExit(
                                context = context,
                                keepDeviceOwner = pendingKeepDeviceOwner,
                            ) { current, total, pkg ->
                                currentProgressValue = if (total > 0) current.toFloat() / total else 1f
                                currentProgressText = if (shouldWipeOnExit && total > 0) {
                                    "正在清算卸载 ($current/$total): $pkg"
                                } else if (pendingKeepDeviceOwner) {
                                    "正在停止管理并保留 DO/DA：$pkg"
                                } else {
                                    "正在释放管控权限：$pkg"
                                }
                            }
                            isExecutingExit = false
                            Toast.makeText(context, result.summaryMessage, Toast.LENGTH_LONG).show()
                            refreshAudit()
                            onExitCompleted()
                        }
                    },
                    modifier = Modifier.testTag("btn_confirm_downer_exit"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (pendingKeepDeviceOwner && !shouldWipeOnExit) GuardianCyan else accentColor,
                    )
                ) {
                    Text(
                        text = when {
                            pendingKeepDeviceOwner && shouldWipeOnExit -> "确认清算并保留 DO"
                            pendingKeepDeviceOwner -> "确认停管并保留 DO"
                            shouldWipeOnExit -> "确认解绑并清算"
                            else -> "确认直接解除"
                        },
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (isExecutingExit) {
        AlertDialog(
            onDismissRequest = {},
            title = {
                Text(
                    text = when {
                        shouldWipeOnExit -> "正在执行安全清算事务"
                        pendingKeepDeviceOwner -> "正在停止企业管控（保留 DO/DA）"
                        else -> "正在解除 Device Owner 托管"
                    },
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(currentProgressText, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { currentProgressValue },
                        modifier = Modifier.fillMaxWidth(),
                        color = accentColor
                    )
                }
            },
            confirmButton = {}
        )
    }
}
