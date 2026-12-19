package com.example.ui.screens

import android.content.Context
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.admin.AdminConsoleDraft
import com.example.admin.AdminConsoleDraftStore
import com.example.admin.AdminPolicyManager
import com.example.policy.SecurityPolicy
import com.example.ui.components.StatusBadge
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed
import com.workguard.orgpolicy.ExclaveBackupSummary
import com.workguard.orgpolicy.StagingTier

enum class AdminConsoleTab(val title: String) {
    GATEWAY("基础与网关"),
    CATALOG("参数目录"),
    PACKAGES("应用分包"),
    KEYS_SIGN("密钥与签发"),
}

@Composable
fun StagingTierSelectorBar(
    stagingTier: StagingTier,
    onSelectStagingTier: (StagingTier) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StagingTier.entries.forEach { tier ->
                val selected = stagingTier == tier
                FilterChip(
                    selected = selected,
                    onClick = { onSelectStagingTier(tier) },
                    label = {
                        Text(
                            text = "${tier.label} (${if (tier == StagingTier.ENFORCED) "锁死生效" else "不自动强改"})",
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .testTag(
                            if (tier == StagingTier.ENFORCED) "chip_staging_tier_enforced"
                            else "chip_staging_tier_recommended"
                        ),
                )
            }
        }
        Text(
            text = if (stagingTier == StagingTier.ENFORCED) {
                "当前录制/读取写入「🛡️ 强制基线」：下发后强制锁定生效，终端不可修改。"
            } else {
                "当前录制/读取写入「💡 组织推荐」：仅加入推荐清单（含 Exclave 槽位 ②），绝不强改设备或覆盖强锁项。"
            },
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = if (stagingTier == StagingTier.ENFORCED) GuardianAmber else GuardianCyan,
        )
    }
}

@Composable
fun DryRunStagingCard(
    lastStagingBanner: String?,
    isBusy: Boolean,
    stagingTier: StagingTier = StagingTier.ENFORCED,
    onSelectStagingTier: (StagingTier) -> Unit = {},
    onStartOwnDroidStaging: () -> Unit,
    onStartExclaveStaging: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = null,
                    tint = GuardianAmber,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("配置者演示模式 · 原地录制 (不改本机/不启VPN)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "先选定要录制的策略层级（强制基线 vs 组织推荐），再进入原生 OwnDroid 或 Exclave 界面点选。退出录制即回传 Diff 草稿，不依赖本机 DO 激活也不启动代理隧道。",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
            StagingTierSelectorBar(
                stagingTier = stagingTier,
                onSelectStagingTier = onSelectStagingTier,
            )
            if (!lastStagingBanner.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "最近录制：$lastStagingBanner",
                    fontSize = 11.sp,
                    color = GuardianEmerald,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.testTag("txt_last_staging_summary"),
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onStartOwnDroidStaging,
                    enabled = !isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_stage_owndroid_dry_run"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (stagingTier == StagingTier.ENFORCED) GuardianAmber else GuardianCyan,
                    ),
                ) {
                    Text(
                        text = if (stagingTier == StagingTier.ENFORCED) "OwnDroid 强锁录制" else "OwnDroid 推荐录制",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.background,
                    )
                }
                Button(
                    onClick = onStartExclaveStaging,
                    enabled = !isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_stage_exclave_dry_run"),
                    colors = ButtonDefaults.buttonColors(containerColor = GuardianCyan),
                ) {
                    Text(
                        text = if (stagingTier == StagingTier.ENFORCED) "Exclave 强锁 Diff" else "Exclave 推荐 Diff",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.background,
                    )
                }
            }
        }
    }
}

@Composable
fun AdminGatewayPolicyCard(
    context: Context,
    draft: AdminConsoleDraft,
    activePolicy: SecurityPolicy?,
) {
    var showResetDraftConfirm by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("企业统一策略编排 (自动草稿持久化)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Spacer(modifier = Modifier.height(10.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        AdminConsoleDraftStore.update(context) { cur ->
                            cur.copy(
                                disallowSideload = true,
                                enforceAlwaysOnVpn = true,
                                blockNonWhitelist = true,
                                allowInstallerxSideload = false,
                                downerWipeOnExit = true,
                            )
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_preset_zero_trust"),
                ) {
                    Text("零信任全阻断", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { showResetDraftConfirm = true },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_preset_reset_default"),
                ) {
                    Text("标准办公并重置", fontSize = 11.sp)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = {
                    val pol = activePolicy
                    if (pol == null) {
                        Toast.makeText(context, "本机尚未应用过组织策略", Toast.LENGTH_SHORT).show()
                        return@OutlinedButton
                    }
                    AdminConsoleDraftStore.update(context) { cur ->
                        AdminConsoleDraft(
                            orgName = pol.orgName,
                            subscriptionName = pol.subscriptionName,
                            subscriptionUrl = pol.subscriptionUrl,
                            policySyncBaseUrl = pol.policySyncBaseUrl,
                            syncIntervalMinutes = pol.syncIntervalMinutes,
                            reportEndpointEnabled = pol.reportEndpointEnabled,
                            allowRemoteWipe = pol.allowRemoteWipe,
                            enrolledDevices = cur.enrolledDevices,
                            allowedDomainsText = pol.allowedDomains.joinToString("\n"),
                            blockedDomainsText = pol.blockedDomains.joinToString("\n"),
                            blockedPackagesText = pol.blockedPackages.joinToString("\n"),
                            disallowSideload = pol.disallowUnknownSources,
                            enforceAlwaysOnVpn = pol.enforceAlwaysOnVpn,
                            blockNonWhitelist = pol.enforceBlockNonWhitelist,
                            allowInstallerxSideload = pol.allowThirdPartySideload,
                            downerWipeOnExit = pol.exitWipeSideloaded,
                            selectedRestrictions = pol.enforcedRestrictions.toSet(),
                            selectedSystemOptions = pol.enforcedSystemOptions,
                            selectedExclavePrefs = pol.enforcedExclavePrefs,
                            packagePolicies = pol.packagePolicies,
                            exclaveBackupJson = pol.exclaveBackupJson,
                            lockSelectedProxyToOrgGroup = pol.lockSelectedProxyToOrgGroup,
                            recommendedDomainsText = pol.recommendedDomains.joinToString("\n"),
                            recommendedRestrictions = pol.recommendedRestrictions.toSet(),
                            recommendedSystemOptions = pol.recommendedSystemOptions,
                            recommendedExclavePrefs = pol.recommendedExclavePrefs,
                            recommendedExclaveBackupJson = pol.recommendedExclaveBackupJson,
                            fallbackExclaveBackupJson = pol.fallbackExclaveBackupJson,
                        )
                    }
                    Toast.makeText(context, "已从当前生效策略 v${pol.version} 加载", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("btn_load_active_policy"),
            ) {
                Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("从当前生效策略加载为草稿", fontSize = 12.sp)
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = draft.orgName,
                onValueChange = { v -> AdminConsoleDraftStore.update(context) { it.copy(orgName = v) } },
                label = { Text("组织名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("input_org_name"),
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = draft.subscriptionName,
                onValueChange = { v -> AdminConsoleDraftStore.update(context) { it.copy(subscriptionName = v) } },
                label = { Text("Exclave 订阅分组名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("input_subscription_name"),
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = draft.subscriptionUrl,
                onValueChange = { v -> AdminConsoleDraftStore.update(context) { it.copy(subscriptionUrl = v) } },
                label = { Text("Exclave 组织代理订阅链接 (可选)") },
                placeholder = { Text("https://sub.corp.internal/profile.txt", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("input_subscription_url"),
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = draft.policySyncBaseUrl,
                onValueChange = { v -> AdminConsoleDraftStore.update(context) { it.copy(policySyncBaseUrl = v) } },
                label = { Text("随一类配置下发的更新源 BaseURL（留空则纯离线不联网）") },
                placeholder = { Text("https://emm.corp.example（终端无独立 URL 设置）", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("input_policy_sync_base_url"),
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = draft.blockedDomainsText,
                onValueChange = { v -> AdminConsoleDraftStore.update(context) { it.copy(blockedDomainsText = v) } },
                label = { Text("① Exclave 监控/禁止域名黑名单 (最顶层强制阻断 · 锁死流量嗅探)") },
                placeholder = { Text("例如 *.tiktok.com（优先级 #1 置顶最上方；即便后续启用 GeoIP 推荐直连也绝不放行）", fontSize = 11.sp) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp)
                    .testTag("input_blocked_domains"),
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    AdminConsoleDraftStore.update(context) { cur ->
                        val merged = (
                            SecurityPolicy.parseDomainRules(cur.blockedDomainsText) +
                                AdminPolicyManager.DEFAULT_BLOCKED_TELEMETRY_DOMAINS
                            ).distinct()
                        cur.copy(blockedDomainsText = merged.joinToString("\n"))
                    }
                    Toast.makeText(
                        context,
                        "已加入 ${AdminPolicyManager.DEFAULT_BLOCKED_TELEMETRY_DOMAINS.size} 条国内常见遥测/日志/厂商广告上报屏蔽域名",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("btn_preset_blocked_telemetry_domains"),
            ) {
                Text("🛡️ 加入常见国内遥测/统计/厂商上报屏蔽域名 (${AdminPolicyManager.DEFAULT_BLOCKED_TELEMETRY_DOMAINS.size}条)", fontSize = 11.sp)
            }
            Spacer(modifier = Modifier.height(6.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GuardianRed.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
            ) {
                Text(
                    text = "规则优先级栈：① 监控阻断(最顶) → ② 组织放行(代理) → ③ 组织应用分流 → ④ 个人/[推荐] GeoIP与域名 → ⑤ 非白名单兜底(最底)",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = draft.allowedDomainsText,
                onValueChange = { v -> AdminConsoleDraftStore.update(context) { it.copy(allowedDomainsText = v) } },
                label = { Text("② Exclave 放行域名白名单 (置顶代理，自动剥离 URL 协议/路径)") },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp)
                    .testTag("input_allowed_domains"),
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = draft.recommendedDomainsText,
                onValueChange = { v -> AdminConsoleDraftStore.update(context) { it.copy(recommendedDomainsText = v) } },
                label = { Text("Exclave 组织推荐分流域名（仅作为参考清单，不自动生效）") },
                placeholder = { Text("例如 *.deepseek.com, *.proton.me（终端用户可在策略页手动查看并导入到 [推荐] 规则）", fontSize = 11.sp) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp)
                    .testTag("input_recommended_domains"),
            )
            Spacer(modifier = Modifier.height(6.dp))
            OutlinedButton(
                onClick = {
                    val presetDomains = listOf(
                        "*.deepseek.com",
                        "*.openai.com",
                        "*.chatgpt.com",
                        "*.proton.me",
                        "*.github.com",
                    )
                    AdminConsoleDraftStore.update(context) { cur ->
                        val merged = (SecurityPolicy.parseDomainRules(cur.recommendedDomainsText) + presetDomains).distinct()
                        cur.copy(recommendedDomainsText = merged.joinToString("\n"))
                    }
                    Toast.makeText(context, "已填入推荐海外 AI / 邮箱分流域名模板（不锁死）", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("btn_preset_recommended_domains"),
            ) {
                Text("加入推荐海外注册模板 (DeepSeek / OpenAI / Proton / GitHub)", fontSize = 11.sp)
            }
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = draft.blockedPackagesText,
                onValueChange = { v -> AdminConsoleDraftStore.update(context) { it.copy(blockedPackagesText = v) } },
                label = { Text("InstallerX 禁止安装/黑名单包名 (每行或逗号分隔)") },
                placeholder = { Text("com.example.blocked", fontSize = 11.sp) },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                Checkbox(
                    checked = draft.disallowSideload,
                    onCheckedChange = { c -> AdminConsoleDraftStore.update(context) { it.copy(disallowSideload = c) } },
                    colors = CheckboxDefaults.colors(checkedColor = GuardianEmerald),
                )
                Text("禁止系统未知来源安装并在 OwnDroid 只读锁定", fontSize = 12.sp)
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                Checkbox(
                    checked = draft.enforceAlwaysOnVpn,
                    onCheckedChange = { c -> AdminConsoleDraftStore.update(context) { it.copy(enforceAlwaysOnVpn = c) } },
                    colors = CheckboxDefaults.colors(checkedColor = GuardianEmerald),
                )
                Text("强制 Always-On Exclave 零信任网关锁网", fontSize = 12.sp)
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                Checkbox(
                    checked = draft.blockNonWhitelist,
                    onCheckedChange = { c -> AdminConsoleDraftStore.update(context) { it.copy(blockNonWhitelist = c) } },
                    colors = CheckboxDefaults.colors(checkedColor = GuardianEmerald),
                )
                Text("在 Exclave 中插入全阻断兜底规则 (非白名单即截断)", fontSize = 12.sp)
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                Checkbox(
                    checked = draft.lockSelectedProxyToOrgGroup,
                    onCheckedChange = { c -> AdminConsoleDraftStore.update(context) { it.copy(lockSelectedProxyToOrgGroup = c) } },
                    colors = CheckboxDefaults.colors(checkedColor = GuardianEmerald),
                    modifier = Modifier.testTag("chk_lock_selected_proxy_org_group"),
                )
                Text("锁定节点选择仅限 [ORG] 组织分组（不勾则允许切到个人节点）", fontSize = 12.sp)
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                Checkbox(
                    checked = draft.allowInstallerxSideload,
                    onCheckedChange = { c -> AdminConsoleDraftStore.update(context) { it.copy(allowInstallerxSideload = c) } },
                    colors = CheckboxDefaults.colors(checkedColor = GuardianEmerald),
                )
                Text("允许经 InstallerX DO 受控通道部署内部 APK（退出自动清算）", fontSize = 12.sp)
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                Checkbox(
                    checked = draft.downerWipeOnExit,
                    onCheckedChange = { c -> AdminConsoleDraftStore.update(context) { it.copy(downerWipeOnExit = c) } },
                    colors = CheckboxDefaults.colors(checkedColor = GuardianEmerald),
                )
                Text("解绑退出时强制执行 Downer 深度清算（不勾则保留应用释放 DO）", fontSize = 12.sp)
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                Checkbox(
                    checked = draft.reportEndpointEnabled,
                    onCheckedChange = { c -> AdminConsoleDraftStore.update(context) { it.copy(reportEndpointEnabled = c) } },
                    colors = CheckboxDefaults.colors(checkedColor = GuardianCyan),
                )
                Text("建议终端启用可选 POST /post/report（ECIES 盲化封装状态上报）", fontSize = 12.sp)
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                Checkbox(
                    checked = draft.allowRemoteWipe,
                    onCheckedChange = { c -> AdminConsoleDraftStore.update(context) { it.copy(allowRemoteWipe = c) } },
                    colors = CheckboxDefaults.colors(checkedColor = GuardianAmber),
                )
                Text("启用加密定向远程清除/停管指令权（终端不可本地阻断）", fontSize = 12.sp)
            }
        }
    }

    if (showResetDraftConfirm) {
        AlertDialog(
            onDismissRequest = { showResetDraftConfirm = false },
            title = { Text("确认重置管理员草稿？", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "此操作将把网关参数、目录选项、Exclave 偏好、分包策略与附带快照全部恢复为默认办公模板，尚未签署的修改将丢失。",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetDraftConfirm = false
                        AdminConsoleDraftStore.update(context) { AdminConsoleDraft() }
                        Toast.makeText(context, "已重置为标准办公默认草稿", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("btn_confirm_reset_draft"),
                    colors = ButtonDefaults.buttonColors(containerColor = GuardianAmber),
                ) {
                    Text("确认重置", color = MaterialTheme.colorScheme.background, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showResetDraftConfirm = false },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text("取消")
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExclaveBackupAttachCard(
    backupSummary: ExclaveBackupSummary?,
    backupJsonLength: Int,
    recBackupSummary: ExclaveBackupSummary?,
    recBackupJsonLength: Int,
    fallbackBackupSummary: ExclaveBackupSummary?,
    fallbackBackupJsonLength: Int,
    targetSlot: Int, // 0 = 顶部强制, 1 = 组织推荐, 2 = 底部兜底
    onTargetSlotChanged: (Int) -> Unit,
    includeProfilesInSnapshot: Boolean,
    onIncludeProfilesChanged: (Boolean) -> Unit,
    includeSettingsInSnapshot: Boolean,
    onIncludeSettingsChanged: (Boolean) -> Unit,
    isBusy: Boolean,
    onSnapshotLocalExclave: () -> Unit,
    onImportJsonFile: () -> Unit,
    onRemoveRuleFromSlot: (String) -> Unit,
    onClearBackup: () -> Unit,
) {
    val activeSummary = when (targetSlot) {
        1 -> recBackupSummary
        2 -> fallbackBackupSummary
        else -> backupSummary
    }
    val activeLength = when (targetSlot) {
        1 -> recBackupJsonLength
        2 -> fallbackBackupJsonLength
        else -> backupJsonLength
    }
    val otherSlotOccupiedRules = remember(targetSlot, backupSummary, recBackupSummary, fallbackBackupSummary) {
        buildList {
            if (targetSlot != 0) addAll(backupSummary?.ruleNames.orEmpty())
            if (targetSlot != 1) addAll(recBackupSummary?.ruleNames.orEmpty())
            if (targetSlot != 2) addAll(fallbackBackupSummary?.ruleNames.orEmpty())
        }.distinct()
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(imageVector = Icons.Default.Backup, contentDescription = null, tint = GuardianCyan)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Exclave 路由三槽快照采集与附带", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                StatusBadge(
                    text = if (activeSummary?.valid == true) "已附带" else "未附带",
                    isActive = activeSummary?.valid == true,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = targetSlot == 0,
                    onClick = { onTargetSlotChanged(0) },
                    label = {
                        Text(
                            if (backupJsonLength > 0) "① 顶部强制(${backupSummary?.ruleCount ?: 0})" else "① 顶部强制",
                            fontSize = 10.sp,
                        )
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp).testTag("chip_backup_slot_locked"),
                )
                FilterChip(
                    selected = targetSlot == 1,
                    onClick = { onTargetSlotChanged(1) },
                    label = {
                        Text(
                            if (recBackupJsonLength > 0) "② 组织推荐(${recBackupSummary?.ruleCount ?: 0})" else "② 组织推荐",
                            fontSize = 10.sp,
                        )
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp).testTag("chip_backup_slot_recommended"),
                )
                FilterChip(
                    selected = targetSlot == 2,
                    onClick = { onTargetSlotChanged(2) },
                    label = {
                        Text(
                            if (fallbackBackupJsonLength > 0) "③ 底部兜底(${fallbackBackupSummary?.ruleCount ?: 0})" else "③ 底部兜底",
                            fontSize = 10.sp,
                        )
                    },
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp).testTag("chip_backup_slot_fallback"),
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (activeSummary?.valid == true) {
                    "备份 v${activeSummary.version}：节点 ${activeSummary.profileCount} · 分组 ${activeSummary.groupCount} · 路由 ${activeSummary.ruleCount} · 资产 ${activeSummary.assetCount} · 参数 ${activeSummary.settingCount}（$activeLength 字符）"
                } else when (targetSlot) {
                    1 -> "可选槽位 ②【组织推荐】：将常用分流（国内直连/办公AI）或备用节点打包进推荐清单，供终端按需选用，不破坏日常配置。"
                    2 -> "可选槽位 ③【底部兜底】：将未命中流量兜底规则打包锁定至最底端（如非白名单全拦截/防逃逸黑洞），彻底封死未知流量。"
                    else -> "可选槽位 ①【顶部强制】：将监控阻断/核心放行/专用代理规则打包至最顶端，终端强制只读生效，最高优先级。"
                },
                fontSize = 11.sp,
                color = if (activeSummary?.valid == true) GuardianCyan else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (activeSummary?.valid == true && activeSummary.ruleNames.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "本槽位包含路由（点选标签可从本槽剔除，避免与其它槽重复）：",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    activeSummary.ruleNames.forEach { ruleName ->
                        FilterChip(
                            selected = true,
                            onClick = { onRemoveRuleFromSlot(ruleName) },
                            label = { Text("✓ $ruleName", fontSize = 10.sp) },
                            modifier = Modifier.heightIn(min = 36.dp),
                        )
                    }
                }
            }
            if (otherSlotOccupiedRules.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "已归属其它槽位（重采/导入将自动去重跳过）：${otherSlotOccupiedRules.joinToString(", ")}",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "快照包含节点与分组（槽位③纯规则兜底建议关闭以免重复）",
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Switch(
                    checked = includeProfilesInSnapshot,
                    onCheckedChange = onIncludeProfilesChanged,
                    colors = SwitchDefaults.colors(checkedThumbColor = GuardianCyan),
                    modifier = Modifier.testTag("switch_exclave_snapshot_profiles"),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "快照包含全局参数（关闭则仅打包路由/节点，配合 Diff 更轻）",
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Switch(
                    checked = includeSettingsInSnapshot,
                    onCheckedChange = onIncludeSettingsChanged,
                    colors = SwitchDefaults.colors(checkedThumbColor = GuardianCyan),
                    modifier = Modifier.testTag("switch_exclave_snapshot_settings"),
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onSnapshotLocalExclave,
                    enabled = !isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_snapshot_exclave_to_policy"),
                    colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
                ) {
                    Text(
                        when {
                            includeSettingsInSnapshot -> "全量采集本机"
                            includeProfilesInSnapshot -> "采集节点+规则"
                            else -> "仅采集路由规则"
                        },
                        fontSize = 11.sp,
                    )
                }
                OutlinedButton(
                    onClick = onImportJsonFile,
                    enabled = !isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_attach_exclave_file"),
                ) {
                    Icon(imageVector = Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("导入 .json", fontSize = 11.sp)
                }
                if (activeLength > 0) {
                    OutlinedButton(
                        onClick = onClearBackup,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("btn_clear_exclave_backup"),
                    ) {
                        Text("清空", fontSize = 11.sp, color = GuardianRed)
                    }
                }
            }
        }
    }
}

@Composable
fun PolicyDraftAuditCard(
    draft: AdminConsoleDraft,
    modifier: Modifier = Modifier,
) {
    val allowedDomains = remember(draft.allowedDomainsText) { SecurityPolicy.parseDomainRules(draft.allowedDomainsText) }
    val blockedDomains = remember(draft.blockedDomainsText) { SecurityPolicy.parseDomainRules(draft.blockedDomainsText) }
    val recDomains = remember(draft.recommendedDomainsText) { SecurityPolicy.parseDomainRules(draft.recommendedDomainsText) }
    val lockedPkgs = remember(draft.packagePolicies) { draft.packagePolicies.filter { it.lockManagement } }
    val recPkgs = remember(draft.packagePolicies) { draft.packagePolicies.filter { !it.lockManagement } }
    val lockedPermCount = remember(lockedPkgs) { lockedPkgs.sumOf { it.permissionGrants.size } }
    val recPermCount = remember(recPkgs) { recPkgs.sumOf { it.permissionGrants.size } }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(imageVector = Icons.Default.Security, contentDescription = null, tint = GuardianCyan)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("策略发布审计 · 🛡️ 强制基线 vs 💡 组织推荐", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                StatusBadge(text = "草稿就绪", isActive = true)
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "发布签发前复核：强制基线在终端立即锁定且只读；组织推荐仅进入「推荐配置」目录，同一应用若同时有强制与推荐项，推荐中的冲突单项会自动让位给强制基线。",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(10.dp))

            // 1. 强制基线 (Enforced Baseline)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GuardianAmber.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                    .padding(10.dp),
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("🛡️ 强制基线 (下发即生效·OwnDroid/Exclave 只读锁定)", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = GuardianAmber)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "• 常驻 VPN: ${if (draft.enforceAlwaysOnVpn) "强制保持" else "未锁定"} | 未知来源安装: ${if (draft.disallowSideload) "禁用" else "允许"}\n" +
                                "• 流量规则栈: ① ${blockedDomains.size} 监控阻断(最顶) / ② ${allowedDomains.size} 放行 / ⑤ ${if (draft.blockNonWhitelist) "严格白名单兜底" else "允许个人与推荐分流"}\n" +
                                "• 强制限制/选项: ${draft.selectedRestrictions.size} 项限制 · ${draft.selectedSystemOptions.size} 项系统参数 · ${draft.selectedExclavePrefs.size} 项网络参数\n" +
                                "• 强制锁定分包: ${lockedPkgs.size} 条规则（含 ${lockedPermCount} 项权限锁）(${lockedPkgs.joinToString(", ") { it.packageName.substringAfterLast('.') }.ifEmpty { "无" }})\n" +
                                "• Exclave 强制快照: 槽位①顶部 ${if (draft.exclaveBackupJson.isNotEmpty()) "已附带" else "无"} / 槽位③底部兜底 ${if (draft.fallbackExclaveBackupJson.isNotEmpty()) "已附带" else "无"}",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 2. 推荐参考 (Recommended Catalog)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GuardianCyan.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                    .padding(10.dp),
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("💡 组织推荐 (仅参考模板·不自动强改·随时可撤回)", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = GuardianCyan)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "• 推荐分流域名: ${recDomains.size} 个 (${recDomains.take(3).joinToString(", ").ifEmpty { "无" }}${if (recDomains.size > 3) " 等" else ""})\n" +
                                "• 推荐系统/选项: ${draft.recommendedRestrictions.size} 项限制建议 · ${draft.recommendedSystemOptions.size} 项系统建议 · ${draft.recommendedExclavePrefs.size} 项 Exclave 参数\n" +
                                "• 推荐参考分包: ${recPkgs.size} 条规则（含 ${recPermCount} 项权限建议）(${recPkgs.joinToString(", ") { it.packageName.substringAfterLast('.') }.ifEmpty { "无" }})\n" +
                                "• Exclave 推荐快照(槽位②): ${if (draft.recommendedExclaveBackupJson.isNotEmpty()) "已附带推荐快照(供手动导入)" else "无"}",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
fun AdminKeysAndSignTabSection(
    context: Context,
    draft: AdminConsoleDraft,
    publicKeyFingerprint: String,
    generatedArmoredText: String?,
    generatedServerlessJson: String?,
    isBusy: Boolean,
    onCopyPubKey: () -> Unit,
    onRegenerateKeys: () -> Unit,
    onExportWebPortal: () -> Unit,
    onGenerateSignedPolicy: () -> Unit,
    onCopyArmored: () -> Unit,
    onCopyServerlessJson: () -> Unit,
    onSaveServerlessJson: () -> Unit,
    onApplyGeneratedLocally: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PolicyDraftAuditCard(draft = draft)

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(12.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(imageVector = Icons.Default.Key, contentDescription = null, tint = GuardianCyan)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("IT 管理员数字签名密钥 (ECDSA secp256r1)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "密钥已持久化至本机安全存储，重启应用后指纹不变，已下发终端可继续校验通过。",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text("公钥指纹:", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    text = publicKeyFingerprint,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = GuardianCyan,
                    modifier = Modifier.testTag("txt_admin_key_fingerprint"),
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onCopyPubKey,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_copy_admin_pubkey"),
                    ) {
                        Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                        Text("复制公钥", fontSize = 11.sp)
                    }

                    OutlinedButton(
                        onClick = onRegenerateKeys,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_regen_admin_keys"),
                    ) {
                        Icon(imageVector = Icons.Default.LockReset, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                        Text("重置密钥", fontSize = 11.sp)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedButton(
                    onClick = onExportWebPortal,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_export_web_admin_portal"),
                ) {
                    Icon(imageVector = Icons.Default.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("导出独立 Web 管理后台 (workguard-admin.html)", fontSize = 12.sp)
                }
            }
        }

        Button(
            onClick = onGenerateSignedPolicy,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("btn_generate_signed_policy"),
            colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
        ) {
            Icon(imageVector = Icons.Default.Security, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
            Text("生成并签署统一合规策略", fontWeight = FontWeight.Bold)
        }

        if (generatedArmoredText != null) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(12.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("已签名策略 (Armored 文本)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Button(
                            onClick = onCopyArmored,
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
                        ) {
                            Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                            Text("复制", fontSize = 11.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                    ) {
                        Text(
                            text = generatedArmoredText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = GuardianCyan,
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (generatedServerlessJson != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onCopyServerlessJson,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) {
                                Text("复制 /get/all", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = onSaveServerlessJson,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) {
                                Icon(imageVector = Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("保存 /get/all", fontSize = 12.sp)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    Button(
                        onClick = onApplyGeneratedLocally,
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("btn_apply_generated_policy_locally"),
                        colors = ButtonDefaults.buttonColors(containerColor = GuardianCyan),
                    ) {
                        Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.background)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("在本机立即验签并应用该策略", color = MaterialTheme.colorScheme.background, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
