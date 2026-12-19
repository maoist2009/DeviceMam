package com.example.ui.components

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.admin.DeviceControlFacade
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed
import com.workguard.orgpolicy.OrgAppTrafficMode
import com.workguard.orgpolicy.OrgPackagePolicy
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class InstalledAppChoice(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
)

private data class PackageDualTierGroup(
    val packageName: String,
    val enforced: OrgPackagePolicy? = null,
    val recommended: OrgPackagePolicy? = null,
)

private enum class PackagePolicyListFilter(val label: String) {
    ALL("全部应用"),
    LOCKED_ONLY("含🛡️强制锁定"),
    RECOMMENDED_ONLY("含💡推荐参考"),
    VPN_PER_APP("VPN 分流"),
    UID_ROUTING("UID 路由"),
    OWNDROID_MANAGED("OwnDroid 受控/权限"),
}

private fun buildDualTierGroups(policies: List<OrgPackagePolicy>): List<PackageDualTierGroup> {
    val map = linkedMapOf<String, PackageDualTierGroup>()
    for (raw in policies) {
        val pkg = raw.packageName.trim()
        if (pkg.isEmpty()) continue
        val clean = if (raw.lockManagement) {
            raw.copy(packageName = pkg)
        } else {
            raw.copy(packageName = pkg, blockInstall = false, protectKeepAlive = false)
        }
        val prev = map[pkg] ?: PackageDualTierGroup(packageName = pkg)
        map[pkg] = if (clean.lockManagement) {
            prev.copy(enforced = clean)
        } else {
            prev.copy(recommended = clean)
        }
    }
    return map.values.toList()
}

private fun upsertTierPolicy(
    policies: List<OrgPackagePolicy>,
    policy: OrgPackagePolicy,
): List<OrgPackagePolicy> {
    val cleanPkg = policy.packageName.trim()
    if (cleanPkg.isEmpty()) return policies
    val normalized = if (policy.lockManagement) {
        policy.copy(packageName = cleanPkg)
    } else {
        policy.copy(packageName = cleanPkg, blockInstall = false, protectKeepAlive = false)
    }
    val idx = policies.indexOfFirst {
        it.packageName == cleanPkg && it.lockManagement == normalized.lockManagement
    }
    return if (idx >= 0) {
        policies.toMutableList().apply { set(idx, normalized) }
    } else {
        policies + normalized
    }
}

@Composable
fun PackagePolicyEditorCard(
    policies: List<OrgPackagePolicy>,
    onPoliciesChanged: (List<OrgPackagePolicy>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var newPackageInput by remember { mutableStateOf("") }
    var packageInputError by remember { mutableStateOf<String?>(null) }
    var addDefaultEnforced by remember { mutableStateOf(true) }
    var filterQuery by remember { mutableStateOf("") }
    var listFilter by remember { mutableStateOf(PackagePolicyListFilter.ALL) }
    var showAppPicker by remember { mutableStateOf(false) }
    var appLabels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var expandedPackages by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var activeTierByPackage by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }

    LaunchedEffect(Unit) {
        appLabels = withContext(Dispatchers.IO) {
            runCatching {
                val pm = context.packageManager
                val raw = if (Build.VERSION.SDK_INT >= 33) {
                    pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_UNINSTALLED_PACKAGES.toLong()))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstalledApplications(PackageManager.GET_UNINSTALLED_PACKAGES)
                }
                raw.associate { info ->
                    info.packageName to runCatching { pm.getApplicationLabel(info).toString() }
                        .getOrDefault(info.packageName)
                }
            }.getOrDefault(emptyMap())
        }
    }

    val groups = remember(policies) { buildDualTierGroups(policies) }

    val hasVpnConflict = remember(policies) {
        OrgPolicyLockStore.hasVpnModeConflict(policies)
    }

    val filteredGroups = remember(groups, filterQuery, listFilter, appLabels) {
        val q = filterQuery.trim().lowercase()
        groups.filter { g ->
            val items = listOfNotNull(g.enforced, g.recommended)
            val categoryOk = when (listFilter) {
                PackagePolicyListFilter.ALL -> true
                PackagePolicyListFilter.LOCKED_ONLY -> g.enforced != null
                PackagePolicyListFilter.RECOMMENDED_ONLY -> g.recommended != null
                PackagePolicyListFilter.VPN_PER_APP -> items.any {
                    it.trafficMode == OrgAppTrafficMode.VPN_PROXY ||
                        it.trafficMode == OrgAppTrafficMode.VPN_BYPASS
                }
                PackagePolicyListFilter.UID_ROUTING -> items.any {
                    it.trafficMode == OrgAppTrafficMode.ROUTE_PROXY ||
                        it.trafficMode == OrgAppTrafficMode.ROUTE_DIRECT ||
                        it.trafficMode == OrgAppTrafficMode.ROUTE_BLOCK
                }
                PackagePolicyListFilter.OWNDROID_MANAGED -> items.any {
                    it.hasAnyDpmBehavior(includeEnforcedOnly = true)
                }
            }
            val label = appLabels[g.packageName]?.lowercase().orEmpty()
            val queryOk = q.isEmpty() ||
                g.packageName.lowercase().contains(q) ||
                label.contains(q)
            categoryOk && queryOk
        }
    }

    fun upsertPolicy(policy: OrgPackagePolicy) {
        onPoliciesChanged(upsertTierPolicy(policies, policy))
    }

    fun removeTier(pkg: String, lockManagement: Boolean) {
        onPoliciesChanged(policies.filterNot { it.packageName == pkg && it.lockManagement == lockManagement })
    }

    fun removeAllTiers(pkg: String) {
        onPoliciesChanged(policies.filterNot { it.packageName == pkg })
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            val enforcedRuleCount = policies.count { it.lockManagement }
            val recRuleCount = policies.count { !it.lockManagement }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "统一包名双轨策略 (OwnDroid + Exclave + 权限)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                    )
                    Text(
                        text = "${groups.size} 个应用 · 🛡️ 强制基线 $enforcedRuleCount 条 · 💡 组织推荐 $recRuleCount 条",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusBadge(
                    text = if (filteredGroups.size != groups.size) {
                        "显示 ${filteredGroups.size}/${groups.size}"
                    } else {
                        "${groups.size} 应用"
                    },
                    isActive = groups.isNotEmpty(),
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = "双轨规则说明（防止混淆 · 同包可并存）：",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "• 🛡️ 强制基线：下发后在 OwnDroid / Exclave 立即强制生效，对应开关/权限只读锁定。",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = GuardianAmber,
                )
                Text(
                    text = "• 💡 组织推荐：仅进入「推荐配置」供员工自愿点选，不会自动强改；同包下的强制单项自动覆盖推荐冲突单项，「禁安装」与「防杀保活」仅强制基线可用。",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = GuardianCyan,
                )
            }

            if (hasVpnConflict) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(GuardianAmber.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                        .padding(10.dp)
                        .testTag("banner_vpn_mode_conflict"),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "分流模式冲突告警",
                        tint = GuardianAmber,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "模式冲突警告：检测到同时配置了「VPN 必代理」与「VPN 绕过直连」。由于 Android VpnService 全局仅支持单一放行或绕过集合，下发时将由「VPN 必代理」优先锁定；需要混合分流请改用「UID 置顶代理 / UID 置顶直连」。",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = GuardianAmber,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(GuardianCyan.copy(alpha = 0.09f), RoundedCornerShape(10.dp))
                    .padding(10.dp)
                    .testTag("banner_work_profile_vpn_hint"),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = "多用户与工作资料提示",
                    tint = GuardianCyan,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "多用户 / 工作资料说明：Android VpnService 按用户空间隔离，主用户分流不会穿透工作资料 (Work Profile)。如需管控工作资料内的应用流量，请在工作资料内部也安装并启用 Exclave。",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        var next = policies
                        DeviceControlFacade.KNOWN_SURVEILLANCE_TARGETS.forEach { target ->
                            next = upsertTierPolicy(
                                next,
                                OrgPackagePolicy(
                                    packageName = target.packageName,
                                    suspend = true,
                                    hide = true,
                                    blockUninstall = false,
                                    disableUserControl = false,
                                    lockManagement = true,
                                    blockNetworkOnDisableFail = true,
                                ),
                            )
                        }
                        onPoliciesChanged(next)
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_preset_freeze_telemetry"),
                ) {
                    Text("🛡️ 预设：国产遥测(+失败断网)", fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = {
                        var next = policies
                        listOf(context.packageName, "moe.shizuku.privileged.api").forEach { pkg ->
                            next = upsertTierPolicy(
                                next,
                                OrgPackagePolicy(
                                    packageName = pkg,
                                    suspend = false,
                                    hide = false,
                                    blockUninstall = true,
                                    disableUserControl = true,
                                    protectKeepAlive = true,
                                    lockManagement = true,
                                ),
                            )
                        }
                        onPoliciesChanged(next)
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_preset_protect_keepalive"),
                ) {
                    Text("🛡️ 预设：核心防杀保活", fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = {
                        var next = policies
                        val officeApps = listOf(
                            "com.alibaba.android.rimet",
                            "com.tencent.wework",
                            "com.ss.android.lark",
                            "com.microsoft.teams",
                        )
                        officeApps.forEach { pkg ->
                            if (next.none { it.packageName == pkg && !it.lockManagement }) {
                                next = upsertTierPolicy(
                                    next,
                                    OrgPackagePolicy(
                                        packageName = pkg,
                                        lockManagement = false,
                                        trafficMode = OrgAppTrafficMode.NONE,
                                    ),
                                )
                            }
                        }
                        onPoliciesChanged(next)
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_preset_recommend_office"),
                ) {
                    Text("💡 预设：协同办公推荐(钉钉/企微/飞书)", fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = {
                        var next = policies
                        val foreignTools = listOf(
                            "com.openai.chatgpt" to OrgAppTrafficMode.ROUTE_PROXY,
                            "com.deepseek.chat" to OrgAppTrafficMode.ROUTE_PROXY,
                            "ch.protonmail.android" to OrgAppTrafficMode.ROUTE_PROXY,
                            "com.google.android.gm" to OrgAppTrafficMode.ROUTE_PROXY,
                        )
                        foreignTools.forEach { (pkg, mode) ->
                            next = upsertTierPolicy(
                                next,
                                OrgPackagePolicy(
                                    packageName = pkg,
                                    lockManagement = false,
                                    trafficMode = mode,
                                ),
                            )
                        }
                        onPoliciesChanged(next)
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_preset_foreign_ai_tools"),
                ) {
                    Text("💡 预设：外区AI与邮件推荐(ChatGPT/DeepSeek/Proton)", fontSize = 11.sp)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("新增默认层级:", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilterChip(
                    selected = addDefaultEnforced,
                    onClick = { addDefaultEnforced = true },
                    label = { Text("🛡️ 强制基线(锁死)", fontSize = 10.sp) },
                    modifier = Modifier.heightIn(min = 40.dp).testTag("chip_add_pkg_tier_enforced"),
                )
                FilterChip(
                    selected = !addDefaultEnforced,
                    onClick = { addDefaultEnforced = false },
                    label = { Text("💡 组织推荐(不锁死)", fontSize = 10.sp) },
                    modifier = Modifier.heightIn(min = 40.dp).testTag("chip_add_pkg_tier_recommended"),
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = newPackageInput,
                    onValueChange = {
                        newPackageInput = it
                        packageInputError = null
                    },
                    placeholder = { Text("输入目标包名，如 com.example.app", fontSize = 12.sp) },
                    isError = packageInputError != null,
                    supportingText = packageInputError?.let { errMsg ->
                        { Text(errMsg, fontSize = 10.sp, color = GuardianRed) }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("input_pkg_policy_name"),
                )
                OutlinedButton(
                    onClick = { showAppPicker = true },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_pick_installed_pkg"),
                ) {
                    Icon(imageVector = Icons.Default.Apps, contentDescription = "选择已安装应用", modifier = Modifier.size(16.dp))
                }
                Button(
                    onClick = {
                        val clean = newPackageInput.trim()
                        if (!OrgPolicyLockStore.isValidPackageName(clean)) {
                            packageInputError = "包名格式无效，请填写如 com.example.app（至少两段、无空格）"
                            return@Button
                        }
                        packageInputError = null
                        upsertPolicy(OrgPackagePolicy(packageName = clean, lockManagement = addDefaultEnforced))
                        expandedPackages = expandedPackages + (clean to true)
                        activeTierByPackage = activeTierByPackage + (clean to addDefaultEnforced)
                        newPackageInput = ""
                    },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("btn_add_pkg_policy"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (addDefaultEnforced) GuardianEmerald else GuardianCyan,
                    ),
                ) {
                    Icon(imageVector = Icons.Default.Add, contentDescription = "添加包策略", modifier = Modifier.size(16.dp))
                }
            }

            if (groups.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    leadingIcon = { Icon(imageVector = Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (filterQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { filterQuery = "" },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(imageVector = Icons.Default.Clear, contentDescription = "清除搜索")
                            }
                        }
                    },
                    placeholder = { Text("按包名或已安装应用名筛选已有策略...", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_pkg_policy_filter"),
                )

                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PackagePolicyListFilter.entries.forEach { f ->
                        FilterChip(
                            selected = listFilter == f,
                            onClick = { listFilter = f },
                            label = { Text(f.label, fontSize = 11.sp) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("chip_pkg_filter_${f.name.lowercase()}"),
                        )
                    }
                    if (filteredGroups.size > 1) {
                        val defaultExpanded = groups.size <= 6
                        val allExpanded = filteredGroups.all { expandedPackages[it.packageName] ?: defaultExpanded }
                        TextButton(
                            onClick = {
                                val nextVal = !allExpanded
                                expandedPackages = expandedPackages + filteredGroups.associate { it.packageName to nextVal }
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("btn_toggle_expand_all_pkgs"),
                        ) {
                            Text(if (allExpanded) "全部收起" else "全部展开", fontSize = 11.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                if (filteredGroups.isEmpty()) {
                    Text(
                        text = "没有匹配「${filterQuery.ifBlank { listFilter.label }}」的包策略",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    val defaultExpanded = groups.size <= 6
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        filteredGroups.forEach { group ->
                            val isExpanded = expandedPackages[group.packageName] ?: defaultExpanded
                            val defaultTier = group.enforced != null
                            val activeIsEnforced = activeTierByPackage[group.packageName] ?: defaultTier
                            SinglePackagePolicyItem(
                                group = group,
                                appLabel = appLabels[group.packageName],
                                expanded = isExpanded,
                                activeIsEnforced = activeIsEnforced,
                                onSelectTier = { nextEnforced ->
                                    activeTierByPackage = activeTierByPackage + (group.packageName to nextEnforced)
                                    if (!isExpanded) {
                                        expandedPackages = expandedPackages + (group.packageName to true)
                                    }
                                },
                                onToggleExpand = {
                                    expandedPackages = expandedPackages + (group.packageName to !isExpanded)
                                },
                                onUpsertPolicy = { upsertPolicy(it) },
                                onRemoveTier = { tierLock -> removeTier(group.packageName, tierLock) },
                                onRemoveAll = {
                                    expandedPackages = expandedPackages - group.packageName
                                    activeTierByPackage = activeTierByPackage - group.packageName
                                    removeAllTiers(group.packageName)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAppPicker) {
        InstalledPackagePickerDialog(
            onDismiss = { showAppPicker = false },
            onSelect = { pkg ->
                showAppPicker = false
                packageInputError = null
                upsertPolicy(OrgPackagePolicy(packageName = pkg, lockManagement = addDefaultEnforced))
                expandedPackages = expandedPackages + (pkg to true)
                activeTierByPackage = activeTierByPackage + (pkg to addDefaultEnforced)
            },
        )
    }
}

@Composable
private fun SinglePackagePolicyItem(
    group: PackageDualTierGroup,
    appLabel: String?,
    expanded: Boolean,
    activeIsEnforced: Boolean,
    onSelectTier: (Boolean) -> Unit,
    onToggleExpand: () -> Unit,
    onUpsertPolicy: (OrgPackagePolicy) -> Unit,
    onRemoveTier: (Boolean) -> Unit,
    onRemoveAll: () -> Unit,
) {
    val activePolicy = (if (activeIsEnforced) group.enforced else group.recommended)
        ?: OrgPackagePolicy(packageName = group.packageName, lockManagement = activeIsEnforced)

    val combinedSummary = remember(group) {
        buildList {
            if (group.enforced != null) add("🛡️ ${summarizeTierCompact(group.enforced)}")
            if (group.recommended != null) add("💡 ${summarizeTierCompact(group.recommended)}")
        }.ifEmpty { listOf("不干预") }.joinToString(" | ")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .padding(12.dp)
            .testTag("pkg_policy_item_${group.packageName}"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(onClick = onToggleExpand),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (!appLabel.isNullOrBlank() && appLabel != group.packageName) {
                    Text(
                        text = appLabel,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = group.packageName,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = GuardianCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (group.enforced != null) {
                        TierPill(text = "🛡️强制", isEnforced = true)
                    }
                    if (group.recommended != null) {
                        TierPill(text = "💡推荐", isEnforced = false)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = if (group.enforced != null) GuardianAmber else GuardianCyan,
                        modifier = Modifier.size(12.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (expanded) {
                            if (activeIsEnforced) {
                                "正在编辑 🛡️ 强制基线（只读锁定·不可改）"
                            } else {
                                "正在编辑 💡 组织推荐（不强改·可选用）"
                            }
                        } else {
                            combinedSummary
                        },
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onToggleExpand,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (expanded) "收起包策略详情" else "展开包策略详情",
                    )
                }
                IconButton(
                    onClick = onRemoveAll,
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(imageVector = Icons.Default.Delete, contentDescription = "移除包策略", tint = GuardianRed)
                }
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = activeIsEnforced,
                        onClick = { onSelectTier(true) },
                        label = {
                            Text(
                                if (group.enforced != null) "🛡️ 强制基线项(已设)" else "🛡️ 强制基线项(+添加)",
                                fontSize = 11.sp,
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .testTag("chip_pkg_tier_enforced_${group.packageName}"),
                    )
                    FilterChip(
                        selected = !activeIsEnforced,
                        onClick = { onSelectTier(false) },
                        label = {
                            Text(
                                if (group.recommended != null) "💡 组织推荐项(已设)" else "💡 组织推荐项(+添加)",
                                fontSize = 11.sp,
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 44.dp)
                            .testTag("chip_pkg_tier_recommended_${group.packageName}"),
                    )
                }

                val activeExists = if (activeIsEnforced) group.enforced != null else group.recommended != null
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (activeIsEnforced) GuardianAmber.copy(alpha = 0.10f) else GuardianCyan.copy(alpha = 0.10f),
                            RoundedCornerShape(8.dp),
                        )
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (activeIsEnforced) {
                            "🛡️ 强制基线：下发后在 OwnDroid / Exclave 立即强制锁定且只读，终端不可更改。"
                        } else {
                            "💡 组织推荐：不会自动改变用户应用，仅收入推荐清单；已被「🛡️ 强制基线」锁定的单项将自动覆盖推荐。"
                        },
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = if (activeIsEnforced) GuardianAmber else GuardianCyan,
                        modifier = Modifier.weight(1f),
                    )
                    if (activeExists && group.enforced != null && group.recommended != null) {
                        TextButton(
                            onClick = { onRemoveTier(activeIsEnforced) },
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            Text("清空此层", fontSize = 10.sp, color = GuardianRed)
                        }
                    }
                }

                val enforcedOverlay = if (!activeIsEnforced) group.enforced else null
                val suspendShadow = when {
                    enforcedOverlay?.protectKeepAlive == true -> "已纳入强制保活保护"
                    enforcedOverlay?.suspend != null -> if (enforcedOverlay.suspend == true) "已强制开启挂起" else "已强制解除挂起"
                    else -> null
                }
                val hideShadow = when {
                    enforcedOverlay?.protectKeepAlive == true -> "已纳入强制保活保护"
                    enforcedOverlay?.hide != null -> if (enforcedOverlay.hide == true) "已强制隐藏" else "已强制显示"
                    else -> null
                }
                val blockUninstallShadow = when {
                    enforcedOverlay?.protectKeepAlive == true -> "已由保活保护强制禁卸载"
                    enforcedOverlay?.blockUninstall != null -> if (enforcedOverlay.blockUninstall == true) "已强制禁卸载" else "已强制允许卸载"
                    else -> null
                }
                val disableControlShadow = when {
                    enforcedOverlay?.protectKeepAlive == true -> "已由保活保护强制禁强停"
                    enforcedOverlay?.disableUserControl != null -> if (enforcedOverlay.disableUserControl == true) "已强制禁强停" else "已强制允许强停"
                    else -> null
                }
                val meteredShadow = enforcedOverlay?.disableMeteredData?.let {
                    if (it) "已强制禁用蜂窝流量" else "已强制允许蜂窝流量"
                }
                val keepAfterUninstallShadow = enforcedOverlay?.keepAfterUninstall?.let {
                    if (it) "已强制卸载保留数据" else "已强制卸载清理数据"
                }

                TriStateFlagRow(
                    label = "挂起禁用 (Suspend)",
                    value = activePolicy.suspend,
                    isEnforcedTier = activeIsEnforced,
                    shadowedReason = suspendShadow,
                ) {
                    onUpsertPolicy(activePolicy.copy(suspend = it, lockManagement = activeIsEnforced))
                }
                TriStateFlagRow(
                    label = "隐藏图标 (Hide)",
                    value = activePolicy.hide,
                    isEnforcedTier = activeIsEnforced,
                    shadowedReason = hideShadow,
                ) {
                    onUpsertPolicy(activePolicy.copy(hide = it, lockManagement = activeIsEnforced))
                }
                TriStateFlagRow(
                    label = "禁止卸载 (Block Uninstall)",
                    value = activePolicy.blockUninstall,
                    isEnforcedTier = activeIsEnforced,
                    shadowedReason = blockUninstallShadow,
                ) {
                    onUpsertPolicy(activePolicy.copy(blockUninstall = it, lockManagement = activeIsEnforced))
                }
                TriStateFlagRow(
                    label = "禁止用户强停/清数据 (Disable User Control)",
                    value = activePolicy.disableUserControl,
                    isEnforcedTier = activeIsEnforced,
                    shadowedReason = disableControlShadow,
                ) {
                    onUpsertPolicy(activePolicy.copy(disableUserControl = it, lockManagement = activeIsEnforced))
                }
                TriStateFlagRow(
                    label = "禁止蜂窝移动流量 (Disable Metered Data)",
                    value = activePolicy.disableMeteredData,
                    isEnforcedTier = activeIsEnforced,
                    shadowedReason = meteredShadow,
                ) {
                    onUpsertPolicy(activePolicy.copy(disableMeteredData = it, lockManagement = activeIsEnforced))
                }
                TriStateFlagRow(
                    label = "卸载后保留数据 (Keep Uninstalled)",
                    value = activePolicy.keepAfterUninstall,
                    isEnforcedTier = activeIsEnforced,
                    shadowedReason = keepAfterUninstallShadow,
                ) {
                    onUpsertPolicy(activePolicy.copy(keepAfterUninstall = it, lockManagement = activeIsEnforced))
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = activePolicy.blockNetworkOnDisableFail,
                        onClick = {
                            onUpsertPolicy(
                                activePolicy.copy(
                                    blockNetworkOnDisableFail = !activePolicy.blockNetworkOnDisableFail,
                                    lockManagement = activeIsEnforced,
                                ),
                            )
                        },
                        label = {
                            Text(
                                if (activeIsEnforced) "禁用失败自动断网(🔒锁定)" else "禁用失败自动断网(可自解)",
                                fontSize = 11.sp,
                            )
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("chip_block_net_on_fail_${group.packageName}"),
                    )
                    FilterChip(
                        selected = activeIsEnforced && activePolicy.blockInstall,
                        enabled = activeIsEnforced,
                        onClick = {
                            onUpsertPolicy(
                                activePolicy.copy(
                                    blockInstall = !activePolicy.blockInstall,
                                    lockManagement = true,
                                ),
                            )
                        },
                        label = {
                            Text(
                                if (activeIsEnforced) "InstallerX 禁止安装" else "禁止安装(仅🛡️强制可用)",
                                fontSize = 11.sp,
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                    FilterChip(
                        selected = activeIsEnforced && activePolicy.protectKeepAlive,
                        enabled = activeIsEnforced,
                        onClick = {
                            onUpsertPolicy(
                                activePolicy.copy(
                                    protectKeepAlive = !activePolicy.protectKeepAlive,
                                    lockManagement = true,
                                ),
                            )
                        },
                        label = {
                            Text(
                                if (activeIsEnforced) "纳入防杀保活保护" else "防杀保活(仅🛡️强制可用)",
                                fontSize = 11.sp,
                            )
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (activeIsEnforced) {
                            "🛡️ Exclave 强制应用分流 / UID 置顶路由"
                        } else {
                            "💡 Exclave 推荐应用分流 / UID 路由"
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (enforcedOverlay != null && enforcedOverlay.trafficMode != OrgAppTrafficMode.NONE) {
                        Text(
                            text = "⚠️ 已被「🛡️ 强制基线」设为【${trafficModeDisplayLabel(enforcedOverlay.trafficMode)}】，此推荐分流将被覆盖",
                            fontSize = 10.sp,
                            color = GuardianAmber,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val modes = listOf(
                            "不干预" to OrgAppTrafficMode.NONE,
                            "VPN 必代理" to OrgAppTrafficMode.VPN_PROXY,
                            "VPN 绕过直连" to OrgAppTrafficMode.VPN_BYPASS,
                            "UID 置顶代理" to OrgAppTrafficMode.ROUTE_PROXY,
                            "UID 置顶直连" to OrgAppTrafficMode.ROUTE_DIRECT,
                            "UID 置顶阻断" to OrgAppTrafficMode.ROUTE_BLOCK,
                        )
                        modes.forEach { (title, modeVal) ->
                            FilterChip(
                                selected = activePolicy.trafficMode == modeVal,
                                onClick = {
                                    onUpsertPolicy(
                                        activePolicy.copy(
                                            trafficMode = modeVal,
                                            lockManagement = activeIsEnforced,
                                        ),
                                    )
                                },
                                label = { Text(title, fontSize = 11.sp) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }

                PackagePermissionGrantsSection(
                    packageName = group.packageName,
                    isEnforcedTier = activeIsEnforced,
                    permissionGrants = activePolicy.permissionGrants,
                    enforcedPermissionGrants = group.enforced?.permissionGrants.orEmpty(),
                    onPermissionGrantsChanged = { nextPerms ->
                        onUpsertPolicy(
                            activePolicy.copy(
                                permissionGrants = nextPerms,
                                lockManagement = activeIsEnforced,
                            ),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun TierPill(text: String, isEnforced: Boolean) {
    Box(
        modifier = Modifier
            .background(
                if (isEnforced) GuardianAmber.copy(alpha = 0.16f) else GuardianCyan.copy(alpha = 0.16f),
                RoundedCornerShape(4.dp),
            )
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(
            text = text,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            color = if (isEnforced) GuardianAmber else GuardianCyan,
        )
    }
}

@Composable
private fun TriStateFlagRow(
    label: String,
    value: Boolean?,
    isEnforcedTier: Boolean,
    shadowedReason: String? = null,
    onValueChange: (Boolean?) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        if (!shadowedReason.isNullOrBlank()) {
            Text(
                text = "⚠️ $shadowedReason（强制基线优先，此推荐项将被覆盖）",
                fontSize = 10.sp,
                color = GuardianAmber,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val options = if (isEnforcedTier) {
                listOf<Pair<String, Boolean?>>(
                    "不干预" to null,
                    "🛡️ 强制开启" to true,
                    "🛡️ 强制关闭" to false,
                )
            } else {
                listOf<Pair<String, Boolean?>>(
                    "不推荐" to null,
                    "💡 建议开启" to true,
                    "💡 建议关闭" to false,
                )
            }
            options.forEach { (title, optionVal) ->
                FilterChip(
                    selected = value == optionVal,
                    onClick = { onValueChange(optionVal) },
                    label = { Text(title, fontSize = 11.sp) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}

@Composable
private fun InstalledPackagePickerDialog(
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<InstalledAppChoice>>(emptyList()) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val raw = if (Build.VERSION.SDK_INT >= 33) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_UNINSTALLED_PACKAGES.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(PackageManager.GET_UNINSTALLED_PACKAGES)
            }
            raw.map { info ->
                InstalledAppChoice(
                    packageName = info.packageName,
                    label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(info.packageName),
                    isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                )
            }.sortedWith(compareBy<InstalledAppChoice> { it.isSystem }.thenBy { it.label.lowercase() })
        }
    }

    val filtered = remember(apps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) apps
        else apps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择目标应用包名", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    leadingIcon = { Icon(imageVector = Icons.Default.Search, contentDescription = null) },
                    placeholder = { Text("搜索应用名或包名...", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(filtered, key = { it.packageName }) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onSelect(item.packageName) }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    item.packageName,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = GuardianCyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (item.isSystem) {
                                Text("系统", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("取消")
            }
        },
    )
}
