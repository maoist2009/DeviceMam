package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import com.example.admin.TelemetryStatus
import com.example.ui.components.RiskBadge
import com.example.ui.components.StatusBadge
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed
import com.workguard.orgpolicy.OrgAppTrafficMode
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.launch

@Composable
fun TelemetryScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val orgLock by OrgPolicyLockStore.state.collectAsStateWithLifecycle()
    val privilege by DeviceControlFacade.privilegeState.collectAsStateWithLifecycle()
    var telemetryList by remember { mutableStateOf<List<TelemetryStatus>>(emptyList()) }
    var customPackageInput by remember { mutableStateOf("") }
    var isOperating by remember { mutableStateOf(false) }
    var autoFallbackNetworkBlock by remember { mutableStateOf(true) }

    fun refreshAudit() {
        telemetryList = DeviceControlFacade.auditTelemetry(context)
    }

    LaunchedEffect(privilege.isPrivilegeActive, orgLock) {
        refreshAudit()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                DeviceControlFacade.refreshPrivilegeState(context)
                OrgPolicyLockStore.reloadFromDisk()
                refreshAudit()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val installedCount = telemetryList.count { it.isInstalled || it.isUninstalledKeepApk }
    val neutralizedCount = telemetryList.count {
        (it.isInstalled && (it.isSuspended || it.isHidden)) || it.isUninstalledKeepApk
    }
    val networkBlockedCount = telemetryList.count { it.isNetworkBlocked }
    val activeThreatCount = telemetryList.count { it.isInstalled && !(it.isSuspended || it.isHidden || it.isNetworkBlocked) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(imageVector = Icons.Default.Security, contentDescription = null, tint = GuardianEmerald)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("企业后台服务与能耗合规治理", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        IconButton(
                            onClick = { refreshAudit() },
                            modifier = Modifier.testTag("btn_refresh_telemetry")
                        ) {
                            Icon(imageVector = Icons.Default.Refresh, contentDescription = "刷新审计状态")
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "覆盖主流国行厂商与运营商自注册/运维组件（SystemHelper/RegService/OLC 等），通过 OwnDroid Device Owner 执行挂起、隐藏与高危运行时权限剥夺；被系统拒绝时自动降级为 Exclave 静默断网黑洞。",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                .padding(10.dp)
                        ) {
                            Column {
                                Text("已安装", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("$installedCount 个", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                .padding(10.dp)
                        ) {
                            Column {
                                Text("已休眠/禁网", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    "$neutralizedCount / $networkBlockedCount",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = GuardianEmerald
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
                                Text("待治理", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    "$activeThreatCount 个",
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (activeThreatCount > 0) GuardianRed else GuardianEmerald
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("禁用失败时自动禁止联网", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "若系统拒绝挂起或隐藏，自动写入 Exclave UID 阻断与限流策略",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = autoFallbackNetworkBlock,
                            onCheckedChange = { autoFallbackNetworkBlock = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = GuardianCyan),
                            modifier = Modifier.testTag("switch_auto_fallback_netblock"),
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Button(
                        onClick = {
                            if (!DeviceControlFacade.isPrivilegeActive(context) && !autoFallbackNetworkBlock) {
                                Toast.makeText(context, "请先激活 Device Owner / Profile Owner 特权", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            scope.launch {
                                isOperating = true
                                val outcome = DeviceControlFacade.neutralizeAll(
                                    context = context,
                                    targets = telemetryList,
                                    blockNetworkOnFail = autoFallbackNetworkBlock,
                                )
                                refreshAudit()
                                isOperating = false
                                Toast.makeText(
                                    context,
                                    "已休眠/隐藏 ${outcome.succeededPackages.size} 个 · 剥夺权限 ${outcome.revokedPermissionPackages.size} 个 · 失败转断网 ${outcome.networkFallbackPackages.size} 个",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("btn_neutralize_all_telemetry"),
                        colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
                        enabled = !isOperating
                    ) {
                        Icon(imageVector = Icons.Default.Block, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("一键全量挂起休眠（失败自动断网）", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("添加自定义需休眠或禁止联网包名", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customPackageInput,
                        onValueChange = { customPackageInput = it },
                        placeholder = { Text("例如 com.miui.voiceassist", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_custom_suspend_pkg")
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                val pkg = customPackageInput.trim()
                                if (!OrgPolicyLockStore.isValidPackageName(pkg)) {
                                    Toast.makeText(context, "请输入完整有效包名", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                if (!DeviceControlFacade.isPrivilegeActive(context) && !autoFallbackNetworkBlock) {
                                    Toast.makeText(context, "需要 Device Owner 权限", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                scope.launch {
                                    isOperating = true
                                    val outcome = DeviceControlFacade.neutralizePackage(
                                        context = context,
                                        packageName = pkg,
                                        blockNetworkOnFail = autoFallbackNetworkBlock,
                                    )
                                    customPackageInput = ""
                                    refreshAudit()
                                    isOperating = false
                                    val permNote = if (pkg in outcome.revokedPermissionPackages) "（已剥夺敏感权限）" else ""
                                    val msg = when {
                                        pkg in outcome.succeededPackages -> "已休眠并隐藏: $pkg$permNote"
                                        pkg in outcome.networkFallbackPackages -> "禁用被系统拒绝，已转为 Exclave 禁止联网: $pkg$permNote"
                                        else -> "禁用 $pkg 失败"
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_custom_suspend_pkg"),
                            colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
                            enabled = !isOperating,
                        ) {
                            Text("休眠 (失败断网)", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                val pkg = customPackageInput.trim()
                                if (!OrgPolicyLockStore.isValidPackageName(pkg)) {
                                    Toast.makeText(context, "请输入完整有效包名", Toast.LENGTH_SHORT).show()
                                    return@OutlinedButton
                                }
                                scope.launch {
                                    isOperating = true
                                    DeviceControlFacade.setPackageNetworkBlocked(context, pkg, true)
                                    customPackageInput = ""
                                    refreshAudit()
                                    isOperating = false
                                    Toast.makeText(context, "已加入禁止联网防火墙: $pkg", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_custom_netblock_pkg"),
                            enabled = !isOperating,
                        ) {
                            Icon(imageVector = Icons.Default.WifiOff, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                            Text("仅禁联网", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        item {
            Text("厂商系统底层后台与广告/快应用清单 (${telemetryList.size})", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }

        items(telemetryList, key = { it.target.packageName }) { item ->
            val pkg = item.target.packageName
            val pkgPolicy = orgLock.lockedPackagePolicies[pkg]
            val recPolicy = OrgPolicyLockStore.getRecommendedPackagePolicy(pkg, orgLock)
            val lockedByOrg = orgLock.activePolicyId.isNotBlank() && (
                OrgPolicyLockStore.isPackageFlagLockedByOrg(pkg, OrgPolicyLockStore.PKG_FLAG_SUSPEND) ||
                    OrgPolicyLockStore.isPackageFlagLockedByOrg(pkg, OrgPolicyLockStore.PKG_FLAG_HIDE)
                )
            val isRecommendedByOrg = orgLock.activePolicyId.isNotBlank() &&
                recPolicy != null &&
                (recPolicy.suspend != null || recPolicy.hide != null || recPolicy.trafficMode == OrgAppTrafficMode.ROUTE_BLOCK)
            val netBlockedLockedByOrg = orgLock.activePolicyId.isNotBlank() && (
                (pkgPolicy?.lockManagement != false && pkgPolicy?.trafficMode == OrgAppTrafficMode.ROUTE_BLOCK) ||
                    pkg in OrgPolicyLockStore.getEffectiveLockedFallbackNetworkBlockPackages(orgLock)
                )

            TelemetryItemCard(
                status = item,
                privilegeActive = privilege.isPrivilegeActive,
                lockedByOrg = lockedByOrg,
                isRecommendedByOrg = isRecommendedByOrg,
                netBlockedLockedByOrg = netBlockedLockedByOrg,
                onNeutralize = {
                    if (!DeviceControlFacade.isPrivilegeActive(context) && !autoFallbackNetworkBlock) {
                        Toast.makeText(context, "需要 Device Owner 权限", Toast.LENGTH_SHORT).show()
                        return@TelemetryItemCard
                    }
                    scope.launch {
                        val outcome = DeviceControlFacade.neutralizePackage(
                            context = context,
                            packageName = pkg,
                            blockNetworkOnFail = autoFallbackNetworkBlock,
                        )
                        refreshAudit()
                        val permNote = if (pkg in outcome.revokedPermissionPackages) "并剥夺敏感权限" else ""
                        val msg = when {
                            pkg in outcome.succeededPackages -> "已阻断 ${item.target.label}$permNote"
                            pkg in outcome.networkFallbackPackages -> "系统拒绝禁用 ${item.target.label}，已自动禁止联网$permNote"
                            else -> "无法禁用 ${item.target.label}"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
                onRestore = {
                    scope.launch {
                        val ok = DeviceControlFacade.restoreTarget(context, pkg)
                        refreshAudit()
                        Toast.makeText(
                            context,
                            if (ok) "已解除 ${item.target.label}" else "受组织策略锁定，无法解除 ${item.target.label}",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                onToggleNetworkBlock = {
                    scope.launch {
                        val targetBlock = !item.isNetworkBlocked
                        val ok = DeviceControlFacade.setPackageNetworkBlocked(context, pkg, targetBlock)
                        refreshAudit()
                        val msg = when {
                            !ok -> "受组织策略锁定，无法解除 ${item.target.label} 联网阻断"
                            targetBlock -> "已通过 Exclave 禁止 ${item.target.label} 联网"
                            else -> "已允许 ${item.target.label} 恢复联网"
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                },
                onRevokePermissions = {
                    if (!DeviceControlFacade.isPrivilegeActive(context)) {
                        Toast.makeText(context, "需要 Device Owner 权限才能剥夺运行时权限", Toast.LENGTH_SHORT).show()
                        return@TelemetryItemCard
                    }
                    scope.launch {
                        val revoked = DeviceControlFacade.revokeSensitivePermissions(context, pkg)
                        refreshAudit()
                        Toast.makeText(
                            context,
                            if (revoked > 0) "已通过 DO 剥夺 ${item.target.label} 的 $revoked 项敏感权限" else "未发现可进一步剥夺的敏感权限",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TelemetryItemCard(
    status: TelemetryStatus,
    privilegeActive: Boolean = false,
    lockedByOrg: Boolean = false,
    isRecommendedByOrg: Boolean = false,
    netBlockedLockedByOrg: Boolean = false,
    onNeutralize: () -> Unit,
    onRestore: () -> Unit,
    onToggleNetworkBlock: () -> Unit,
    onRevokePermissions: () -> Unit = {},
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(status.target.label, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Spacer(modifier = Modifier.width(6.dp))
                        RiskBadge(status.target.riskLevel)
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = status.target.packageName,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val partitionSuffix = if (status.partitionLabel.isNotBlank()) " · /${status.partitionLabel}" else ""
                    Text(
                        text = "适配厂商: ${status.target.vendor}$partitionSuffix",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    when {
                        status.isUninstalledKeepApk ->
                            StatusBadge(text = if (status.isNetworkBlocked) "已用户卸载·禁网" else "已仅用户卸载", isActive = true)
                        status.isInstalled && status.isHidden ->
                            StatusBadge(text = if (status.isNetworkBlocked) "已隐藏·禁网" else "已隐藏阻断", isActive = true)
                        status.isInstalled && status.isSuspended ->
                            StatusBadge(text = if (status.isNetworkBlocked) "已挂起·禁网" else "已挂起休眠", isActive = true)
                        status.isDisableFailed && status.isNetworkBlocked ->
                            StatusBadge(text = "禁用失败·已断网", isActive = true)
                        status.isNetworkBlocked ->
                            StatusBadge(text = "已禁联网", isActive = true)
                        status.isDisableFailed ->
                            StatusBadge(text = "禁用失败", isActive = false)
                        status.isInstalled ->
                            StatusBadge(text = "活跃监控", isActive = false)
                        else ->
                            Text(
                                text = "未发现",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(4.dp)
                            )
                    }
                    if (lockedByOrg) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(imageVector = Icons.Default.Lock, contentDescription = "组织策略锁定", tint = GuardianAmber, modifier = Modifier.width(12.dp))
                            Spacer(modifier = Modifier.width(2.dp))
                            Text("🛡️ 强制只读", fontSize = 10.sp, color = GuardianAmber, fontWeight = FontWeight.Bold)
                        }
                    } else if (isRecommendedByOrg) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("💡 组织推荐(可改)", fontSize = 10.sp, color = GuardianCyan, fontWeight = FontWeight.Medium)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = status.target.description,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (status.grantedSensitivePermissions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                val preview = status.grantedSensitivePermissions
                    .take(4)
                    .joinToString(", ") { it.substringAfterLast('.') }
                val more = if (status.grantedSensitivePermissions.size > 4) " 等" else ""
                Text(
                    text = "⚠️ 已授权敏感权限 (${status.grantedSensitivePermissions.size}): $preview$more",
                    fontSize = 11.sp,
                    color = GuardianAmber,
                    fontWeight = FontWeight.Medium,
                )
            } else if (status.deniedSensitivePermissions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "🔒 已通过 DO 剥夺 ${status.deniedSensitivePermissions.size} 项敏感权限",
                    fontSize = 11.sp,
                    color = GuardianEmerald,
                    fontWeight = FontWeight.Medium,
                )
            }

            if (status.isInstalled || status.isNetworkBlocked || status.isDisableFailed || status.isUninstalledKeepApk) {
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (status.grantedSensitivePermissions.isNotEmpty() && privilegeActive) {
                        OutlinedButton(
                            onClick = onRevokePermissions,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("btn_revoke_perms_${status.target.packageName}"),
                        ) {
                            Text("剥夺敏感权限", fontSize = 12.sp)
                        }
                    }

                    OutlinedButton(
                        onClick = onToggleNetworkBlock,
                        enabled = !netBlockedLockedByOrg,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("btn_netblock_${status.target.packageName}"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.WifiOff,
                            contentDescription = null,
                            tint = if (status.isNetworkBlocked) GuardianAmber else GuardianCyan,
                            modifier = Modifier.padding(end = 4.dp),
                        )
                        Text(
                            text = when {
                                netBlockedLockedByOrg -> "禁止联网(🛡️只读)"
                                status.isNetworkBlocked -> "恢复联网"
                                else -> "禁止联网"
                            },
                            fontSize = 12.sp,
                        )
                    }

                    if (status.isInstalled) {
                        if (status.isSuspended || status.isHidden) {
                            OutlinedButton(
                                onClick = onRestore,
                                enabled = !lockedByOrg,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text(if (lockedByOrg) "🛡️ 只读不可恢复" else "恢复组件", fontSize = 12.sp)
                            }
                        } else {
                            Button(
                                onClick = onNeutralize,
                                enabled = !lockedByOrg,
                                modifier = Modifier.heightIn(min = 48.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = GuardianRed)
                            ) {
                                Icon(imageVector = Icons.Default.VisibilityOff, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                                Text(if (lockedByOrg) "🛡️ 组织策略保留" else "立即挂起并隐藏", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
