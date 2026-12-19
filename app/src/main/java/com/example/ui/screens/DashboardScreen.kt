package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Recommend
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.admin.DeviceControlFacade
import com.example.keepalive.KeepAliveGuardian
import com.example.policy.DeviceIdentityManager
import com.example.policy.PolicyRepository
import com.example.ui.components.PolicyAcceptanceReceiptDialog
import com.example.ui.components.RecommendedConfigDialog
import com.example.ui.components.StatusBadge
import com.example.ui.components.countRecommendedConfigs
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgPolicyLockStore

@Composable
fun DashboardScreen(
    onNavigateTo: (Int) -> Unit,
    onShowAdbGuide: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val privilege by DeviceControlFacade.privilegeState.collectAsStateWithLifecycle()
    val isDeviceOwner = privilege.isPrivilegeActive
    var exclaveRunning by remember {
        mutableStateOf(OrgBridgeRegistry.exclaveBridge?.isTunnelRunning() == true)
    }
    val activePolicy by PolicyRepository.currentPolicy.collectAsStateWithLifecycle()
    val trustedAdminPubKey by PolicyRepository.trustedAdminPublicKey.collectAsStateWithLifecycle()
    val deviceIdentity by DeviceIdentityManager.snapshot.collectAsStateWithLifecycle()
    val pendingEscalation by PolicyRepository.pendingEscalation.collectAsStateWithLifecycle()
    val syncState by PolicyRepository.syncState.collectAsStateWithLifecycle()
    val orgLock by OrgPolicyLockStore.state.collectAsStateWithLifecycle()
    val keepAlive by KeepAliveGuardian.status.collectAsStateWithLifecycle()
    var showAcceptanceReceipt by remember { mutableStateOf(false) }
    var showRecommendedConfigs by remember { mutableStateOf(false) }

    fun refreshDashboard() {
        exclaveRunning = OrgBridgeRegistry.exclaveBridge?.isTunnelRunning() == true
        KeepAliveGuardian.refreshStatus(context)
        DeviceIdentityManager.ensureIdentity(context)
    }

    LaunchedEffect(isDeviceOwner, orgLock) {
        refreshDashboard()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                DeviceControlFacade.refreshPrivilegeState(context)
                OrgPolicyLockStore.reloadFromDisk()
                refreshDashboard()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (pendingEscalation != null) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onNavigateTo(3) },
                    colors = CardDefaults.cardColors(containerColor = GuardianRed.copy(alpha = 0.16f)),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = "⚠ 检测到策略高危权限升级 v${pendingEscalation?.policy?.version}（已暂缓）",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = GuardianRed,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "点此前往「企业安全策略同步」审阅知情同意条款，或通过 Downer 执行事后违约安全撤离。",
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        } else if (syncState.lastRemoteWipeNotice.isNotBlank() && activePolicy == null) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = GuardianAmber.copy(alpha = 0.14f)),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(
                        text = syncState.lastRemoteWipeNotice,
                        fontSize = 12.sp,
                        color = GuardianAmber,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }

        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("security_posture_card"),
                colors = CardDefaults.cardColors(
                    containerColor = if (isDeviceOwner) GuardianEmerald.copy(alpha = 0.14f) else GuardianAmber.copy(alpha = 0.14f)
                ),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .background(
                                        if (isDeviceOwner) GuardianEmerald.copy(alpha = 0.2f) else GuardianAmber.copy(alpha = 0.2f),
                                        CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isDeviceOwner) Icons.Default.Security else Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = if (isDeviceOwner) GuardianEmerald else GuardianAmber
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = if (isDeviceOwner) "企业 Device Owner 托管已就绪" else "设备尚未配置企业合规托管",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp
                                )
                                Text(
                                    text = if (isDeviceOwner) {
                                        "已集成 OwnDroid / Exclave / InstallerX 真实内核与保活守护"
                                    } else {
                                        "可通过 Shizuku 免电脑或 ADB 一键激活 OwnDroid Device Owner"
                                    },
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        StatusBadge(
                            text = if (isDeviceOwner) "已托管" else "待激活",
                            isActive = isDeviceOwner
                        )
                    }

                    if (!isDeviceOwner) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Button(
                            onClick = onShowAdbGuide,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_show_adb_guide"),
                            colors = ButtonDefaults.buttonColors(containerColor = GuardianAmber)
                        ) {
                            Icon(imageVector = Icons.Default.Terminal, contentDescription = null, tint = Color.Black, modifier = Modifier.padding(end = 6.dp))
                            Text("打开 Shizuku / ADB 激活向导", fontWeight = FontWeight.Bold, color = Color.Black)
                        }
                    }
                }
            }
        }

        if (activePolicy != null) {
            item {
                ActionTile(
                    title = "接受管控确认截图凭证页",
                    description = "生成含核验码、已授权条款与不可逆防伪设备指纹的确认凭证，可截图发给无服务器的管理员核验",
                    icon = Icons.Default.Screenshot,
                    iconTint = GuardianEmerald,
                    badge = "核验截图",
                    onClick = { showAcceptanceReceipt = true },
                )
            }
            val recCount = countRecommendedConfigs(activePolicy)
            if (recCount > 0) {
                item {
                    ActionTile(
                        title = "查看管理员推荐配置 ($recCount 项)",
                        description = "仅作参考展示，不自动覆写本机设置；可随时查看并手动选用推荐分流域名、节点或开关",
                        icon = Icons.Default.Recommend,
                        iconTint = GuardianCyan,
                        badge = "手动选用",
                        modifier = Modifier.testTag("tile_open_recommended_configs"),
                        onClick = { showRecommendedConfigs = true },
                    )
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DashboardMetricCard(
                    title = "Exclave 专网引擎",
                    status = if (exclaveRunning) "已连接防护" else "未连接",
                    detail = "已锁白名单 ${orgLock.allowlistDomains.size} 条",
                    icon = Icons.Default.VpnLock,
                    accentColor = if (exclaveRunning) GuardianEmerald else GuardianAmber,
                    modifier = Modifier.weight(1f),
                    onClick = { onNavigateTo(2) }
                )

                DashboardMetricCard(
                    title = "保活与政策锁",
                    status = if (keepAlive.isForegroundGuardianRunning) "FGS 守护中" else "WorkManager 就绪",
                    detail = "OwnDroid 锁 ${orgLock.lockedRestrictions.size} 项",
                    icon = Icons.Default.Security,
                    accentColor = GuardianCyan,
                    modifier = Modifier.weight(1f),
                    onClick = { onNavigateTo(6) }
                )
            }
        }

        item {
            Text("企业合规管控与安全治理", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

        item {
            ActionTile(
                title = "Exclave 零信任专网控制台",
                description = "自动同步组织订阅与 [ORG] 路由锁，支持跳转完整 Exclave 管理节点与分流",
                icon = Icons.Default.VpnLock,
                iconTint = GuardianCyan,
                badge = if (exclaveRunning) "运行中" else "未启动",
                onClick = { onNavigateTo(2) }
            )
        }

        item {
            ActionTile(
                title = "OwnDroid 设备自主管控 (完整面板)",
                description = "开放完整 OwnDroid 管理能力，组织下发限制自动只读锁定与防绕过保护",
                icon = Icons.Default.Security,
                iconTint = GuardianEmerald,
                badge = "${orgLock.lockedRestrictions.size} 项已锁",
                onClick = { onNavigateTo(6) }
            )
        }

        item {
            ActionTile(
                title = "InstallerX DO 特权安装器",
                description = "使用 Device Owner PackageInstaller 直通安装 APK / APKS / XAPK，绕过侧载限制并追踪",
                icon = Icons.Default.InstallMobile,
                iconTint = GuardianCyan,
                badge = "${orgLock.sideloadedPackages.size} 个追踪",
                onClick = { onNavigateTo(7) }
            )
        }

        item {
            ActionTile(
                title = "后台非合规进程休眠管理",
                description = "对厂商高能耗统计与录屏守护进程执行挂起 (Suspend) 与隐藏 (Hide)",
                icon = Icons.Default.Block,
                iconTint = GuardianRed,
                badge = "${DeviceControlFacade.KNOWN_SURVEILLANCE_TARGETS.size} 项基线",
                onClick = { onNavigateTo(1) }
            )
        }

        item {
            ActionTile(
                title = "企业安全策略同步",
                description = "Armored 文本 / Serverless (/get/all) 验签同步，一键联动三引擎配置与策略锁",
                icon = Icons.Default.Policy,
                iconTint = GuardianEmerald,
                badge = if (activePolicy != null) "v${activePolicy?.version}" else "未同步",
                onClick = { onNavigateTo(3) }
            )
        }

        item {
            ActionTile(
                title = "设备解绑与侧载清算 (Downer)",
                description = "自愿退出托管，自动清退组织订阅与非商店侧载包后释放 Device Owner",
                icon = Icons.Default.DeleteSweep,
                iconTint = GuardianAmber,
                onClick = { onNavigateTo(4) }
            )
        }

        item {
            ActionTile(
                title = "IT 安全管理员控制台",
                description = "基于原生 AOSP / 类原生系统正向基线校验，签发统一企业策略",
                icon = Icons.Default.AdminPanelSettings,
                iconTint = MaterialTheme.colorScheme.secondary,
                onClick = { onNavigateTo(5) }
            )
        }

        item {
            ActionTile(
                title = "直达 Exclave 客户端界面",
                description = "打开 Exclave 原生主页查看全部节点延迟与详细流量统计",
                icon = Icons.Default.VpnLock,
                iconTint = GuardianEmerald,
                badge = "原生入口",
                onClick = {
                    context.startActivity(Intent(context, io.nekohasekai.sagernet.ui.MainActivity::class.java))
                }
            )
        }
    }

    if (showAcceptanceReceipt && activePolicy != null) {
        PolicyAcceptanceReceiptDialog(
            context = context,
            policy = activePolicy!!,
            syncState = syncState,
            identity = deviceIdentity,
            trustedAdminPubKey = trustedAdminPubKey,
            onDismiss = { showAcceptanceReceipt = false },
        )
    }

    if (showRecommendedConfigs && activePolicy != null) {
        RecommendedConfigDialog(
            policy = activePolicy!!,
            onDismiss = { showRecommendedConfigs = false },
        )
    }
}

@Composable
fun DashboardMetricCard(
    title: String,
    status: String,
    detail: String,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable { onClick() },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .background(accentColor.copy(alpha = 0.15f), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(title, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(status, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(modifier = Modifier.height(2.dp))
            Text(detail, fontSize = 10.sp, color = accentColor)
        }
    }
}

@Composable
fun ActionTile(
    title: String,
    description: String,
    icon: ImageVector,
    iconTint: Color,
    badge: String? = null,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { onClick() },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(iconTint.copy(alpha = 0.15f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = iconTint)
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = title, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.weight(1f, fill = false))
                    if (badge != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .background(iconTint.copy(alpha = 0.15f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(text = badge, color = iconTint, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
