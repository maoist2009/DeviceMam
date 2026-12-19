package com.example.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Recommend
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.admin.DeviceControlFacade
import com.example.policy.PolicyRepository
import com.example.policy.SecurityPolicy
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed
import com.workguard.orgpolicy.ExclaveBackupSummary
import com.workguard.orgpolicy.OrgAppTrafficMode
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgConfigItem
import com.workguard.orgpolicy.OrgPackagePolicy
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun countRecommendedConfigs(policy: SecurityPolicy?): Int {
    if (policy == null) return 0
    return policy.recommendedDomains.size +
        policy.recommendedRestrictions.size +
        policy.recommendedSystemOptions.size +
        policy.recommendedExclavePrefs.size +
        policy.packagePolicies.count { !it.lockManagement } +
        if (policy.recommendedExclaveBackupJson.isNotBlank()) 1 else 0
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecommendedConfigDialog(
    policy: SecurityPolicy,
    onDismiss: () -> Unit,
    onStatusFeedback: (message: String, isError: Boolean) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val orgLock by OrgPolicyLockStore.state.collectAsStateWithLifecycle()

    var catalogMap by remember(policy.version) { mutableStateOf<Map<String, OrgConfigItem>>(emptyMap()) }
    var backupSummary by remember(policy.recommendedExclaveBackupJson) {
        mutableStateOf<ExclaveBackupSummary?>(null)
    }
    var isRecommendedDomainsActive by remember { mutableStateOf(false) }
    var isGeoSplitActive by remember { mutableStateOf(false) }
    var isApplying by remember { mutableStateOf(false) }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var feedbackError by remember { mutableStateOf(false) }

    LaunchedEffect(policy, isApplying) {
        withContext(Dispatchers.IO) {
            val doCatalog = OrgBridgeRegistry.deviceOwnerBridge?.enumerateConfigCatalog().orEmpty()
            val exCatalog = OrgBridgeRegistry.exclaveBridge?.enumerateGlobalPreferences().orEmpty()
            catalogMap = (doCatalog + exCatalog).associateBy { "${it.module}::${it.key}" }
            if (policy.recommendedExclaveBackupJson.isNotBlank()) {
                backupSummary = OrgBridgeRegistry.exclaveBridge
                    ?.inspectConfigBackupJson(policy.recommendedExclaveBackupJson)
            }
            isRecommendedDomainsActive = PolicyRepository.isRecommendedDomainsActive()
            isGeoSplitActive = PolicyRepository.isRecommendedGeoSplitActive()
        }
    }

    val recPackages = remember(policy.packagePolicies) {
        policy.packagePolicies.filter { !it.lockManagement }
    }
    val totalCount = remember(policy) { countRecommendedConfigs(policy) }

    fun runManualAction(action: suspend () -> Result<String>) {
        scope.launch {
            isApplying = true
            val res = action()
            isApplying = false
            res.onSuccess { msg ->
                feedbackMessage = msg
                feedbackError = false
                onStatusFeedback(msg, false)
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                val msg = err.message ?: "应用推荐配置失败"
                feedbackMessage = msg
                feedbackError = true
                onStatusFeedback(msg, true)
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Recommend,
                    contentDescription = null,
                    tint = GuardianCyan,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "管理员推荐配置清单 ($totalCount 项)",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("dialog_recommended_configs"),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(GuardianCyan.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = GuardianCyan,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "下列「💡 组织推荐」仅作为「${policy.orgName}」（v${policy.version}）附带的参考模板，不会在后台自动生效或覆盖您对应用与路由的自定义修改；点选应用后仍可在 OwnDroid / Exclave 中随时调整。若某单项已被「🛡️ 强制基线」锁死，该单项将自动灰显让位给强制基线。",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                if (feedbackMessage != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (feedbackError) GuardianRed.copy(alpha = 0.14f) else GuardianEmerald.copy(alpha = 0.14f),
                                RoundedCornerShape(8.dp),
                            )
                            .padding(10.dp)
                            .testTag("recommended_feedback_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (feedbackError) Icons.Default.Info else Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = if (feedbackError) GuardianRed else GuardianEmerald,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = feedbackMessage!!,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = if (feedbackError) GuardianRed else GuardianEmerald,
                        )
                    }
                }

                RecommendedSectionCard(
                    title = "Exclave GeoIP / GeoSite 智能分流推荐（可自选开关）",
                    subtitle = "独立于组织规则：推荐加入 geosite:cn + geoip:cn + geoip:private 三条直连规则，并开启 DomainStrategy=IPIfNonMatch、BypassLan、流量嗅探与 DNS 路由。管理员监控阻断仍置顶最上方优先拦截。",
                    icon = Icons.Default.Dns,
                    headerTrailing = {
                        StatusBadge(
                            text = if (isGeoSplitActive) "Geo分流已开启" else "未启用",
                            isActive = isGeoSplitActive,
                        )
                    },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                runManualAction {
                                    PolicyRepository.applyRecommendedGeoSplitManually()
                                }
                            },
                            enabled = !isApplying,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_apply_rec_geosplit"),
                        ) {
                            Text(
                                if (isGeoSplitActive) "刷新 GeoIP/DNS 推荐" else "一键应用 GeoIP/DNS 推荐",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (isGeoSplitActive) {
                            OutlinedButton(
                                onClick = {
                                    runManualAction {
                                        PolicyRepository.removeRecommendedGeoSplitManually()
                                    }
                                },
                                enabled = !isApplying,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_remove_rec_geosplit"),
                            ) {
                                Text("移除 Geo 规则", fontSize = 11.sp, color = GuardianRed, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                if (totalCount == 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                            .padding(14.dp),
                    ) {
                        Text(
                            text = "当前策略未附带额外的企业专项推荐配置项（上方 GeoIP/DNS 智能分流仍可按需选用）。",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    if (policy.recommendedDomains.isNotEmpty()) {
                        RecommendedSectionCard(
                            title = "Exclave 推荐分流域名 (${policy.recommendedDomains.size} 条)",
                            subtitle = "导入为「[推荐] 组织推荐分流」个人规则，走您当前自选节点（不锁死，可随时撤销/删改）。",
                            icon = Icons.Default.Dns,
                            headerTrailing = {
                                StatusBadge(
                                    text = if (isRecommendedDomainsActive) "已在路由中生效" else "未选用",
                                    isActive = isRecommendedDomainsActive,
                                )
                            },
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                policy.recommendedDomains.forEach { domain ->
                                    Box(
                                        modifier = Modifier
                                            .background(GuardianCyan.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = domain,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = GuardianCyan,
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        runManualAction {
                                            PolicyRepository.applyRecommendedDomainsManually(policy.recommendedDomains)
                                        }
                                    },
                                    enabled = !isApplying,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_apply_rec_domains"),
                                ) {
                                    Text(if (isRecommendedDomainsActive) "更新分流规则" else "导入为分流规则", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                                if (isRecommendedDomainsActive) {
                                    OutlinedButton(
                                        onClick = {
                                            runManualAction {
                                                PolicyRepository.removeRecommendedDomainsManually()
                                            }
                                        },
                                        enabled = !isApplying,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("btn_remove_rec_domains"),
                                    ) {
                                        Text("从 Exclave 移除", fontSize = 11.sp, color = GuardianRed, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }

                    if (policy.recommendedExclaveBackupJson.isNotBlank()) {
                        RecommendedSectionCard(
                            title = "Exclave 推荐配置快照 (.json)",
                            subtitle = if (backupSummary?.valid == true) {
                                "节点 ${backupSummary?.profileCount ?: 0} · 分组 ${backupSummary?.groupCount ?: 0} · 路由 ${backupSummary?.ruleCount ?: 0} · 资产 ${backupSummary?.assetCount ?: 0} · 参数 ${backupSummary?.settingCount ?: 0}"
                            } else {
                                "包含管理员提供的参考节点/分流快照（合并导入，保持可编辑与可删除）。"
                            },
                            icon = Icons.Default.Backup,
                        ) {
                            OutlinedButton(
                                onClick = {
                                    runManualAction {
                                        PolicyRepository.applyRecommendedBackupManually(policy.recommendedExclaveBackupJson)
                                    }
                                },
                                enabled = !isApplying,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_apply_rec_backup"),
                            ) {
                                Text("合并导入到 Exclave (不锁死)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    if (recPackages.isNotEmpty()) {
                        RecommendedSectionCard(
                            title = "💡 推荐应用分包与权限 (${recPackages.size} 个)",
                            subtitle = "按需应用单个或全部推荐应用管控/分流/权限模板；若同包下个别开关、流量或权限已被「🛡️ 强制基线」锁定，未锁字段仍可独立选用。",
                            icon = Icons.Default.Apps,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                recPackages.forEachIndexed { idx, pkg ->
                                    if (idx > 0) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                        )
                                    }
                                    val hasLockedPkg = pkg.packageName in orgLock.lockedPackagePolicies
                                    val unshadowedPkg = OrgPolicyLockStore.filterUnshadowedRecommendedPackagePolicy(pkg, orgLock)
                                    val isFullyLocked = unshadowedPkg == null
                                    val isPartiallyLocked = hasLockedPkg && unshadowedPkg != null
                                    val summaryText = buildRecommendedPackageSummary(unshadowedPkg ?: pkg)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = pkg.packageName,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = GuardianCyan,
                                            )
                                            Text(
                                                text = summaryText + when {
                                                    isFullyLocked -> "（全部推荐项已被🛡️强制基线锁定）"
                                                    isPartiallyLocked -> "（部分字段已🛡️强制锁定；仅应用以上未锁推荐项）"
                                                    else -> ""
                                                },
                                                fontSize = 10.sp,
                                                color = when {
                                                    isFullyLocked -> GuardianAmber
                                                    isPartiallyLocked -> GuardianCyan
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        OutlinedButton(
                                            onClick = {
                                                runManualAction {
                                                    PolicyRepository.applyRecommendedPackagePoliciesManually(listOf(pkg))
                                                }
                                            },
                                            enabled = !isApplying && !isFullyLocked,
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("btn_apply_rec_pkg_${pkg.packageName}"),
                                        ) {
                                            Text(if (isFullyLocked) "已锁" else "选用", fontSize = 11.sp)
                                        }
                                    }
                                }

                                if (recPackages.size > 1) {
                                    val hasAnyUnshadowed = recPackages.any {
                                        OrgPolicyLockStore.filterUnshadowedRecommendedPackagePolicy(it, orgLock) != null
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            runManualAction {
                                                PolicyRepository.applyRecommendedPackagePoliciesManually(recPackages)
                                            }
                                        },
                                        enabled = !isApplying && hasAnyUnshadowed,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("btn_apply_rec_packages_all"),
                                    ) {
                                        Text(
                                            if (hasAnyUnshadowed) "批量应用全部未锁推荐分包 (${recPackages.size} 个)" else "全部推荐分包已被强制基线锁定",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (policy.recommendedRestrictions.isNotEmpty()) {
                        RecommendedSectionCard(
                            title = "OwnDroid 推荐系统限制 (${policy.recommendedRestrictions.size} 项)",
                            subtitle = "未强制锁定，应用后仍可在 OwnDroid 用户限制页面随时取消。",
                            icon = Icons.Default.Security,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                policy.recommendedRestrictions.forEach { key ->
                                    val item = catalogMap["owndroid_restriction::$key"]
                                    val locked = key in orgLock.lockedRestrictions
                                    val isActiveOnDevice = remember(key, isApplying) {
                                        DeviceControlFacade.hasUserRestriction(context, key)
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "• ${item?.title ?: key} ($key)",
                                            fontSize = 11.sp,
                                            color = if (locked) GuardianAmber else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (locked) "[强制锁定]" else if (isActiveOnDevice) "[已开启]" else "[未开启]",
                                            fontSize = 10.sp,
                                            color = if (locked) GuardianAmber else if (isActiveOnDevice) GuardianEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedButton(
                                    onClick = {
                                        runManualAction {
                                            PolicyRepository.applyRecommendedRestrictionsManually(policy.recommendedRestrictions)
                                        }
                                    },
                                    enabled = !isApplying,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_apply_rec_restrictions"),
                                ) {
                                    Text("应用推荐系统限制", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    if (policy.recommendedSystemOptions.isNotEmpty()) {
                        RecommendedSectionCard(
                            title = "OwnDroid 推荐系统开关 (${policy.recommendedSystemOptions.size} 项)",
                            subtitle = "作为初始建议值写入系统，不会被后台同步强行改回。",
                            icon = Icons.Default.Tune,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                policy.recommendedSystemOptions.forEach { (key, value) ->
                                    val item = catalogMap["owndroid_system_option::$key"]
                                    val locked = key in orgLock.lockedSystemOptions
                                    Text(
                                        text = "• ${item?.title ?: key}: ${if (value) "开启" else "关闭"} ($key)" +
                                            if (locked) " [已被强制锁定]" else "",
                                        fontSize = 11.sp,
                                        color = if (locked) GuardianAmber else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedButton(
                                    onClick = {
                                        runManualAction {
                                            PolicyRepository.applyRecommendedSystemOptionsManually(policy.recommendedSystemOptions)
                                        }
                                    },
                                    enabled = !isApplying,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_apply_rec_sys_opts"),
                                ) {
                                    Text("应用推荐系统开关", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    if (policy.recommendedExclavePrefs.isNotEmpty()) {
                        RecommendedSectionCard(
                            title = "Exclave 推荐高级参数 (${policy.recommendedExclavePrefs.size} 项)",
                            subtitle = "写入 Exclave 设置项但不加组织锁，可随时在 Exclave 设置中更改。",
                            icon = Icons.Default.Tune,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                policy.recommendedExclavePrefs.forEach { (key, value) ->
                                    val item = catalogMap["exclave::$key"]
                                    val locked = key in orgLock.lockedExclavePrefs
                                    val displayVal = if (item != null && item.choiceValues.isNotEmpty()) {
                                        val idx = item.choiceValues.indexOf(value)
                                        if (idx >= 0) item.choiceLabels.getOrElse(idx) { value } else value
                                    } else {
                                        value
                                    }
                                    Text(
                                        text = "• ${item?.title ?: key} = $displayVal ($key)" +
                                            if (locked) " [已被强制锁定]" else "",
                                        fontSize = 11.sp,
                                        color = if (locked) GuardianAmber else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                OutlinedButton(
                                    onClick = {
                                        runManualAction {
                                            PolicyRepository.applyRecommendedExclavePrefsManually(policy.recommendedExclavePrefs)
                                        }
                                    },
                                    enabled = !isApplying,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_apply_rec_exclave_prefs"),
                                ) {
                                    Text("应用 Exclave 推荐参数", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    runManualAction {
                        PolicyRepository.applyAllRecommendedConfigsManually(policy)
                    }
                },
                enabled = totalCount > 0 && !isApplying,
                colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_apply_all_recommended"),
            ) {
                Text(if (isApplying) "应用中..." else "全部一键选用", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_close_recommended_dialog"),
            ) {
                Text("关闭")
            }
        },
    )
}

@Composable
private fun RecommendedSectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    headerTrailing: @Composable (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
            .padding(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f, fill = false)) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = GuardianCyan,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = title, fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            if (headerTrailing != null) {
                Spacer(modifier = Modifier.width(6.dp))
                headerTrailing()
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = subtitle,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(8.dp))
        content()
    }
}

private fun buildRecommendedPackageSummary(pkg: OrgPackagePolicy): String {
    val parts = mutableListOf<String>()
    if (pkg.suspend == true) parts += "挂起"
    if (pkg.suspend == false) parts += "解除挂起"
    if (pkg.hide == true) parts += "隐藏"
    if (pkg.hide == false) parts += "取消隐藏"
    if (pkg.blockUninstall == true) parts += "禁卸载"
    if (pkg.blockUninstall == false) parts += "允许卸载"
    if (pkg.disableUserControl == true) parts += "禁强停"
    if (pkg.disableUserControl == false) parts += "允许强停"
    if (pkg.disableMeteredData == true) parts += "禁流量"
    if (pkg.disableMeteredData == false) parts += "允许流量"
    if (pkg.keepAfterUninstall == true) parts += "留数据"
    if (pkg.keepAfterUninstall == false) parts += "卸载清数据"
    if (pkg.blockNetworkOnDisableFail) parts += "禁用失败自动断网"
    if (pkg.permissionGrants.isNotEmpty()) {
        val granted = pkg.permissionGrants.values.count { it == OrgPolicyLockStore.PERMISSION_GRANT_STATE_GRANTED }
        val denied = pkg.permissionGrants.values.count { it == OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED }
        val defCount = pkg.permissionGrants.values.count { it == OrgPolicyLockStore.PERMISSION_GRANT_STATE_DEFAULT }
        val permDetails = buildList {
            if (granted > 0) add("授权$granted")
            if (denied > 0) add("拒绝$denied")
            if (defCount > 0) add("默认$defCount")
        }.joinToString("/")
        parts += "权限${pkg.permissionGrants.size}项($permDetails)"
    }
    when (pkg.trafficMode) {
        OrgAppTrafficMode.VPN_PROXY -> parts += "VPN内仅代理"
        OrgAppTrafficMode.VPN_BYPASS -> parts += "VPN内绕过直连"
        OrgAppTrafficMode.ROUTE_PROXY -> parts += "UID置顶代理"
        OrgAppTrafficMode.ROUTE_DIRECT -> parts += "UID置顶直连"
        OrgAppTrafficMode.ROUTE_BLOCK -> parts += "UID置顶阻断"
        OrgAppTrafficMode.NONE -> Unit
    }
    return if (parts.isEmpty()) "无动作" else parts.joinToString(" · ")
}
