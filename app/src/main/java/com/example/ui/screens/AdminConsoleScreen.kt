package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.admin.AdminConsoleDraft
import com.example.admin.AdminConsoleDraftStore
import com.example.admin.AdminPolicyManager
import com.example.admin.AospValidator
import com.example.policy.CryptoEngine
import com.example.policy.PolicyImpactReport
import com.example.policy.PolicyProtocol
import com.example.policy.PolicyRepository
import com.example.policy.PolicySyncResult
import com.example.policy.SecurityPolicy
import com.example.ui.components.AdminDeviceRegistryCard
import com.example.ui.components.OrgConfigCatalogEditor
import com.example.ui.components.PackagePolicyEditorCard
import com.example.ui.components.PolicyConsentDialog
import com.example.ui.components.StatusBadge
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgConfigItem
import com.workguard.orgpolicy.OrgPackagePolicy
import com.workguard.orgpolicy.OrgPolicyLockStore
import com.workguard.orgpolicy.OrgStagingSession
import com.workguard.orgpolicy.StagingTarget
import com.workguard.orgpolicy.StagingTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AdminConsoleScreen(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val envReport = remember { AospValidator.inspectEnvironment() }

    val draft by AdminConsoleDraftStore.draft.collectAsStateWithLifecycle()
    val activePolicy by PolicyRepository.currentPolicy.collectAsStateWithLifecycle()
    val adminKeyPair by AdminPolicyManager.currentKeyPair.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableStateOf(AdminConsoleTab.GATEWAY) }
    var developerOverride by remember { mutableStateOf(!envReport.isAospCompliant) }
    var auditExpanded by remember { mutableStateOf(!envReport.isAospCompliant) }
    var includeProfilesInSnapshot by remember { mutableStateOf(true) }
    var includeSettingsInSnapshot by remember { mutableStateOf(false) }
    var backupTargetSlot by remember { mutableStateOf(0) } // 0 = 顶部强制, 1 = 组织推荐, 2 = 底部兜底
    var stagingTargetTier by remember { mutableStateOf(StagingTier.ENFORCED) }

    var generatedArmoredText by remember { mutableStateOf<String?>(null) }
    var generatedServerlessJson by remember { mutableStateOf<String?>(null) }
    var lastGeneratedPolicy by remember { mutableStateOf<SecurityPolicy?>(null) }
    var lastStagingBanner by remember { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var catalog by remember { mutableStateOf<List<OrgConfigItem>>(emptyList()) }
    var localConsentCandidate by remember { mutableStateOf<PolicyImpactReport?>(null) }

    fun assignSlotBackupWithDedup(
        slot: Int,
        rawJson: String,
        includeProfiles: Boolean = true,
        actionVerb: String = "附带",
    ) {
        val bridge = OrgBridgeRegistry.exclaveBridge
        val rawSummary = bridge?.inspectConfigBackupJson(rawJson)
        if (rawSummary?.valid != true) {
            Toast.makeText(context, "无效的 Exclave 备份: ${rawSummary?.errorMessage ?: "格式错误"}", Toast.LENGTH_LONG).show()
            return
        }
        var finalJson = rawJson
        var excludedCount = 0
        AdminConsoleDraftStore.update(context) { cur ->
            val otherRuleNames = buildSet {
                if (slot != 0 && cur.exclaveBackupJson.isNotBlank()) {
                    addAll(bridge.inspectConfigBackupJson(cur.exclaveBackupJson).ruleNames)
                }
                if (slot != 1 && cur.recommendedExclaveBackupJson.isNotBlank()) {
                    addAll(bridge.inspectConfigBackupJson(cur.recommendedExclaveBackupJson).ruleNames)
                }
                if (slot != 2 && cur.fallbackExclaveBackupJson.isNotBlank()) {
                    addAll(bridge.inspectConfigBackupJson(cur.fallbackExclaveBackupJson).ruleNames)
                }
            }
            val keptNames = rawSummary.ruleNames.filterNot { it in otherRuleNames }
            excludedCount = rawSummary.ruleNames.size - keptNames.size
            if (excludedCount > 0 || !includeProfiles) {
                finalJson = bridge.filterBackupJsonRules(
                    backupJson = rawJson,
                    includedRuleNames = keptNames.toSet(),
                    includeProfiles = includeProfiles,
                ).getOrDefault(rawJson)
            }
            when (slot) {
                1 -> cur.copy(recommendedExclaveBackupJson = finalJson)
                2 -> cur.copy(fallbackExclaveBackupJson = finalJson)
                else -> cur.copy(exclaveBackupJson = finalJson)
            }
        }
        val finalSummary = bridge.inspectConfigBackupJson(finalJson)
        val slotTag = when (slot) {
            1 -> "② 组织推荐"
            2 -> "③ 底部兜底"
            else -> "① 顶部强制"
        }
        val dedupNote = if (excludedCount > 0) "（已自动去重剔除其它槽占用的 $excludedCount 条规则）" else ""
        Toast.makeText(
            context,
            "已${actionVerb} $slotTag（节点 ${finalSummary.profileCount} · 路由 ${finalSummary.ruleCount}）$dedupNote",
            Toast.LENGTH_LONG,
        ).show()
    }

    fun mergeTierPackagePolicies(
        existing: List<OrgPackagePolicy>,
        stagedList: Collection<OrgPackagePolicy>,
        tierIsEnforced: Boolean,
    ): List<OrgPackagePolicy> {
        val otherTier = existing.filter { it.lockManagement != tierIsEnforced }
        val updatedTier = stagedList.map { raw ->
            if (tierIsEnforced) {
                raw.copy(lockManagement = true)
            } else {
                raw.copy(lockManagement = false, blockInstall = false, protectKeepAlive = false)
            }
        }
        return otherTier + updatedTier
    }

    fun consumePendingStagingResult() {
        val staged = OrgStagingSession.consumeCompletedResult() ?: return
        val isEnforced = staged.stagingTier == StagingTier.ENFORCED
        when (staged.target) {
            StagingTarget.OWNDROID -> {
                AdminConsoleDraftStore.update(context) { cur ->
                    val mergedPackages = mergeTierPackagePolicies(
                        existing = cur.packagePolicies,
                        stagedList = staged.packagePolicies.values,
                        tierIsEnforced = isEnforced,
                    )
                    if (isEnforced) {
                        cur.copy(
                            selectedRestrictions = staged.restrictions,
                            selectedSystemOptions = staged.systemOptions,
                            packagePolicies = mergedPackages,
                            enforceAlwaysOnVpn = staged.alwaysOnVpn ?: cur.enforceAlwaysOnVpn,
                        )
                    } else {
                        cur.copy(
                            recommendedRestrictions = staged.restrictions - cur.selectedRestrictions,
                            recommendedSystemOptions = staged.systemOptions.filterKeys { it !in cur.selectedSystemOptions },
                            packagePolicies = mergedPackages,
                        )
                    }
                }
            }
            StagingTarget.EXCLAVE -> {
                AdminConsoleDraftStore.update(context) { cur ->
                    val mergedPackages = mergeTierPackagePolicies(
                        existing = cur.packagePolicies,
                        stagedList = staged.packagePolicies.values,
                        tierIsEnforced = isEnforced,
                    )
                    if (isEnforced) {
                        cur.copy(
                            selectedExclavePrefs = staged.exclavePrefs,
                            packagePolicies = mergedPackages,
                        )
                    } else {
                        cur.copy(
                            recommendedExclavePrefs = staged.exclavePrefs.filterKeys { it !in cur.selectedExclavePrefs },
                            packagePolicies = mergedPackages,
                        )
                    }
                }
                val backupJson = staged.exclaveBackupJson
                if (!backupJson.isNullOrBlank()) {
                    val destSlot = if (isEnforced) {
                        if (backupTargetSlot == 1) 0 else backupTargetSlot
                    } else {
                        1
                    }
                    assignSlotBackupWithDedup(
                        slot = destSlot,
                        rawJson = backupJson,
                        includeProfiles = includeProfilesInSnapshot,
                        actionVerb = "录制采集",
                    )
                }
            }
            StagingTarget.NONE -> return
        }
        lastStagingBanner = staged.summary
        Toast.makeText(context, staged.summary, Toast.LENGTH_LONG).show()
    }

    LaunchedEffect(Unit) {
        AdminPolicyManager.init(context)
        AdminConsoleDraftStore.loadIfNeeded(context)
        consumePendingStagingResult()
        val loaded = withContext(Dispatchers.IO) {
            val doItems = OrgBridgeRegistry.deviceOwnerBridge?.enumerateConfigCatalog().orEmpty()
            val exItems = OrgBridgeRegistry.exclaveBridge?.enumerateGlobalPreferences().orEmpty()
            doItems + exItems
        }
        catalog = loaded
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                consumePendingStagingResult()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun launchOwnDroidStaging() {
        val isEnforced = stagingTargetTier == StagingTier.ENFORCED
        OrgStagingSession.startOwnDroidStaging(
            restrictions = if (isEnforced) draft.selectedRestrictions else draft.recommendedRestrictions,
            systemOptions = if (isEnforced) draft.selectedSystemOptions else draft.recommendedSystemOptions,
            packagePolicies = draft.packagePolicies,
            alwaysOnVpn = draft.enforceAlwaysOnVpn,
            stagingTier = stagingTargetTier,
        )
        runCatching {
            context.startActivity(Intent(context, com.bintianqi.owndroid.MainActivity::class.java))
        }.onFailure { err ->
            OrgStagingSession.cancelStaging()
            Toast.makeText(context, "无法打开 OwnDroid 录制模式: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun launchExclaveStaging() {
        val targetTier = stagingTargetTier
        val isEnforced = targetTier == StagingTier.ENFORCED
        scope.launch {
            isBusy = true
            val baseline = withContext(Dispatchers.IO) {
                OrgBridgeRegistry.exclaveBridge?.captureCurrentGlobalPrefs().orEmpty()
            }
            isBusy = false
            OrgStagingSession.startExclaveStaging(
                existingExclavePrefs = if (isEnforced) draft.selectedExclavePrefs else draft.recommendedExclavePrefs,
                packagePolicies = draft.packagePolicies,
                baselinePrefs = baseline,
                stagingTier = targetTier,
            )
            runCatching {
                context.startActivity(Intent(context, io.nekohasekai.sagernet.ui.MainActivity::class.java))
            }.onFailure { err ->
                OrgStagingSession.cancelStaging()
                Toast.makeText(context, "无法打开 Exclave 录制模式: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val backupSummary = remember(draft.exclaveBackupJson) {
        if (draft.exclaveBackupJson.isBlank()) null
        else OrgBridgeRegistry.exclaveBridge?.inspectConfigBackupJson(draft.exclaveBackupJson)
    }
    val recBackupSummary = remember(draft.recommendedExclaveBackupJson) {
        if (draft.recommendedExclaveBackupJson.isBlank()) null
        else OrgBridgeRegistry.exclaveBridge?.inspectConfigBackupJson(draft.recommendedExclaveBackupJson)
    }
    val fallbackBackupSummary = remember(draft.fallbackExclaveBackupJson) {
        if (draft.fallbackExclaveBackupJson.isBlank()) null
        else OrgBridgeRegistry.exclaveBridge?.inspectConfigBackupJson(draft.fallbackExclaveBackupJson)
    }

    val hasVpnConflict = remember(draft.packagePolicies) {
        OrgPolicyLockStore.hasVpnModeConflict(draft.packagePolicies)
    }

    val keyFingerprint = remember(adminKeyPair) {
        val pair = adminKeyPair
        if (pair != null) CryptoEngine.computeFingerprint(pair.public)
        else AdminPolicyManager.getPublicKeyFingerprint()
    }

    val importExclaveBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val rawRes = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                        ?: error("无法读取文件")
                }
            }
            rawRes.onSuccess { raw ->
                assignSlotBackupWithDedup(
                    slot = backupTargetSlot,
                    rawJson = raw,
                    includeProfiles = true,
                    actionVerb = "导入",
                )
            }.onFailure { err ->
                Toast.makeText(context, "读取失败: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val exportWebPortalLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/html"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val seed = lastGeneratedPolicy ?: draft.toSecurityPolicy()
        scope.launch {
            val html = AdminPolicyManager.buildWebAdminPortalHtml(seed)
            val writeRes = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(html.toByteArray(Charsets.UTF_8))
                    } ?: error("无法写入 HTML 文件")
                }
            }
            writeRes.onSuccess {
                Toast.makeText(context, "已导出独立 Web 管理后台", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "导出失败: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val exportServerlessJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val content = generatedServerlessJson ?: return@rememberLauncherForActivityResult
        scope.launch {
            val writeRes = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(content.toByteArray(Charsets.UTF_8))
                    } ?: error("无法写入 JSON 文件")
                }
            }
            writeRes.onSuccess {
                Toast.makeText(context, "已保存 /get/all 静态 JSON", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(context, "保存失败: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "$label 已复制到剪贴板", Toast.LENGTH_SHORT).show()
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Persistent compact header + draft summary
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Card(
                onClick = { auditExpanded = !auditExpanded },
                modifier = Modifier.fillMaxWidth().testTag("card_admin_summary_header"),
                colors = CardDefaults.cardColors(
                    containerColor = if (envReport.isAospCompliant) {
                        MaterialTheme.colorScheme.surfaceVariant
                    } else {
                        GuardianAmber.copy(alpha = 0.12f)
                    },
                ),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(imageVector = Icons.Default.AdminPanelSettings, contentDescription = null, tint = GuardianEmerald)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = draft.orgName.ifBlank { "企业安全工作区" },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val recTotal = draft.recommendedRestrictions.size +
                                    draft.recommendedSystemOptions.size +
                                    draft.recommendedExclavePrefs.size
                                val enforcedPkgCount = draft.packagePolicies.count { it.lockManagement }
                                val recPkgCount = draft.packagePolicies.count { !it.lockManagement }
                                Text(
                                    text = "🛡️强锁 限${draft.selectedRestrictions.size}/系${draft.selectedSystemOptions.size}/Ex${draft.selectedExclavePrefs.size}/包${enforcedPkgCount} · 💡推荐 ${recTotal}项/包${recPkgCount}",
                                    fontSize = 11.sp,
                                    color = GuardianCyan,
                                )
                            }
                        }
                        StatusBadge(
                            text = if (envReport.isAospCompliant) "基线合规" else "定制ROM",
                            isActive = envReport.isAospCompliant,
                        )
                    }

                    if (hasVpnConflict) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(GuardianAmber.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(imageVector = Icons.Default.Warning, contentDescription = null, tint = GuardianAmber, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "分包存在 VPN 必代理/绕过冲突，请前往「应用分包」处理",
                                fontSize = 10.sp,
                                color = GuardianAmber,
                            )
                        }
                    }

                    if (auditExpanded) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("系统: ${envReport.romName} (${envReport.manufacturer} / ${envReport.brand})", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text("指纹: ${envReport.fingerprint}", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = envReport.riskSummary, fontSize = 11.sp, lineHeight = 15.sp)
                        if (!envReport.isAospCompliant) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("测试/演示环境开发者模式", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Switch(
                                    checked = developerOverride,
                                    onCheckedChange = { developerOverride = it },
                                    colors = SwitchDefaults.colors(checkedThumbColor = GuardianAmber),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (envReport.isAospCompliant || developerOverride) {
            TabRow(
                selectedTabIndex = selectedTab.ordinal,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = GuardianCyan,
            ) {
                AdminConsoleTab.entries.forEach { tab ->
                    Tab(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("tab_admin_${tab.name.lowercase()}"),
                        text = {
                            Text(
                                text = tab.title,
                                fontSize = 12.sp,
                                fontWeight = if (selectedTab == tab) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (selectedTab) {
                    AdminConsoleTab.GATEWAY -> {
                        item {
                            DryRunStagingCard(
                                lastStagingBanner = lastStagingBanner,
                                isBusy = isBusy,
                                stagingTier = stagingTargetTier,
                                onSelectStagingTier = { stagingTargetTier = it },
                                onStartOwnDroidStaging = { launchOwnDroidStaging() },
                                onStartExclaveStaging = { launchExclaveStaging() },
                            )
                        }
                        item {
                            AdminGatewayPolicyCard(
                                context = context,
                                draft = draft,
                                activePolicy = activePolicy,
                            )
                        }
                        item {
                            ExclaveBackupAttachCard(
                                backupSummary = backupSummary,
                                backupJsonLength = draft.exclaveBackupJson.length,
                                recBackupSummary = recBackupSummary,
                                recBackupJsonLength = draft.recommendedExclaveBackupJson.length,
                                fallbackBackupSummary = fallbackBackupSummary,
                                fallbackBackupJsonLength = draft.fallbackExclaveBackupJson.length,
                                targetSlot = backupTargetSlot,
                                onTargetSlotChanged = { nextSlot ->
                                    backupTargetSlot = nextSlot
                                    includeProfilesInSnapshot = !(nextSlot == 2 && draft.exclaveBackupJson.isNotBlank())
                                },
                                includeProfilesInSnapshot = includeProfilesInSnapshot,
                                onIncludeProfilesChanged = { includeProfilesInSnapshot = it },
                                includeSettingsInSnapshot = includeSettingsInSnapshot,
                                onIncludeSettingsChanged = { includeSettingsInSnapshot = it },
                                isBusy = isBusy,
                                onSnapshotLocalExclave = {
                                    val bridge = OrgBridgeRegistry.exclaveBridge ?: run {
                                        Toast.makeText(context, "Exclave 桥接未就绪", Toast.LENGTH_SHORT).show()
                                        return@ExclaveBackupAttachCard
                                    }
                                    val curSlot = backupTargetSlot
                                    val withProfiles = includeProfilesInSnapshot
                                    val withSettings = includeSettingsInSnapshot
                                    scope.launch {
                                        isBusy = true
                                        val res = withContext(Dispatchers.IO) {
                                            bridge.exportConfigBackupJson(
                                                includeProfiles = withProfiles,
                                                includeRules = true,
                                                includeSettings = withSettings,
                                            )
                                        }
                                        isBusy = false
                                        res.onSuccess { raw ->
                                            assignSlotBackupWithDedup(
                                                slot = curSlot,
                                                rawJson = raw,
                                                includeProfiles = withProfiles,
                                                actionVerb = "采集",
                                            )
                                        }.onFailure { err ->
                                            Toast.makeText(context, "采集失败: ${err.message}", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                                onImportJsonFile = { importExclaveBackupLauncher.launch(arrayOf("application/json", "text/*")) },
                                onRemoveRuleFromSlot = { ruleToRemove ->
                                    val bridge = OrgBridgeRegistry.exclaveBridge ?: return@ExclaveBackupAttachCard
                                    val curSlot = backupTargetSlot
                                    AdminConsoleDraftStore.update(context) { cur ->
                                        val currentJson = when (curSlot) {
                                            1 -> cur.recommendedExclaveBackupJson
                                            2 -> cur.fallbackExclaveBackupJson
                                            else -> cur.exclaveBackupJson
                                        }
                                        val sum = bridge.inspectConfigBackupJson(currentJson)
                                        val nextNames = sum.ruleNames.filterNot { it == ruleToRemove }.toSet()
                                        val hasProfiles = sum.profileCount > 0 || sum.groupCount > 0
                                        val filtered = bridge.filterBackupJsonRules(
                                            backupJson = currentJson,
                                            includedRuleNames = nextNames,
                                            includeProfiles = hasProfiles,
                                        ).getOrDefault(currentJson)
                                        when (curSlot) {
                                            1 -> cur.copy(recommendedExclaveBackupJson = filtered)
                                            2 -> cur.copy(fallbackExclaveBackupJson = filtered)
                                            else -> cur.copy(exclaveBackupJson = filtered)
                                        }
                                    }
                                    Toast.makeText(context, "已从当前槽位移除「$ruleToRemove」，现在可采入其它槽位", Toast.LENGTH_SHORT).show()
                                },
                                onClearBackup = {
                                    val curSlot = backupTargetSlot
                                    AdminConsoleDraftStore.update(context) { cur ->
                                        when (curSlot) {
                                            1 -> cur.copy(recommendedExclaveBackupJson = "")
                                            2 -> cur.copy(fallbackExclaveBackupJson = "")
                                            else -> cur.copy(exclaveBackupJson = "")
                                        }
                                    }
                                    Toast.makeText(context, "已清空当前槽位的 Exclave 备份", Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                    }

                    AdminConsoleTab.CATALOG -> {
                        item {
                            StagingTierSelectorBar(
                                stagingTier = stagingTargetTier,
                                onSelectStagingTier = { stagingTargetTier = it },
                            )
                        }
                        item {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { launchOwnDroidStaging() },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("btn_catalog_stage_owndroid"),
                                ) {
                                    Text(
                                        if (stagingTargetTier == StagingTier.ENFORCED) "OwnDroid 强锁录制" else "OwnDroid 推荐录制",
                                        fontSize = 11.sp,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { launchExclaveStaging() },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("btn_catalog_stage_exclave"),
                                ) {
                                    Text(
                                        if (stagingTargetTier == StagingTier.ENFORCED) "Exclave 强锁录制" else "Exclave 推荐录制",
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                        item {
                            OrgConfigCatalogEditor(
                                catalog = catalog,
                                selectedRestrictions = draft.selectedRestrictions,
                                onToggleRestriction = { key, checked ->
                                    AdminConsoleDraftStore.update(context) { cur ->
                                        val next = if (checked) cur.selectedRestrictions + key else cur.selectedRestrictions - key
                                        cur.copy(selectedRestrictions = next)
                                    }
                                },
                                selectedSystemOptions = draft.selectedSystemOptions,
                                onSetSystemOption = { key, value ->
                                    AdminConsoleDraftStore.update(context) { cur ->
                                        val next = cur.selectedSystemOptions.toMutableMap()
                                        if (value == null) next.remove(key) else next[key] = value
                                        cur.copy(selectedSystemOptions = next)
                                    }
                                },
                                selectedExclavePrefs = draft.selectedExclavePrefs,
                                onSetExclavePref = { key, value ->
                                    AdminConsoleDraftStore.update(context) { cur ->
                                        val next = cur.selectedExclavePrefs.toMutableMap()
                                        if (value == null) next.remove(key) else next[key] = value
                                        cur.copy(selectedExclavePrefs = next)
                                    }
                                },
                                recommendedRestrictions = draft.recommendedRestrictions,
                                onToggleRecommendedRestriction = { key, checked ->
                                    AdminConsoleDraftStore.update(context) { cur ->
                                        val next = if (checked) cur.recommendedRestrictions + key else cur.recommendedRestrictions - key
                                        cur.copy(recommendedRestrictions = next)
                                    }
                                },
                                recommendedSystemOptions = draft.recommendedSystemOptions,
                                onSetRecommendedSystemOption = { key, value ->
                                    AdminConsoleDraftStore.update(context) { cur ->
                                        val next = cur.recommendedSystemOptions.toMutableMap()
                                        if (value == null) next.remove(key) else next[key] = value
                                        cur.copy(recommendedSystemOptions = next)
                                    }
                                },
                                recommendedExclavePrefs = draft.recommendedExclavePrefs,
                                onSetRecommendedExclavePref = { key, value ->
                                    AdminConsoleDraftStore.update(context) { cur ->
                                        val next = cur.recommendedExclavePrefs.toMutableMap()
                                        if (value == null) next.remove(key) else next[key] = value
                                        cur.copy(recommendedExclavePrefs = next)
                                    }
                                },
                            )
                        }
                    }

                    AdminConsoleTab.PACKAGES -> {
                        item {
                            StagingTierSelectorBar(
                                stagingTier = stagingTargetTier,
                                onSelectStagingTier = { stagingTargetTier = it },
                            )
                        }
                        item {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val tierIsEnforced = stagingTargetTier == StagingTier.ENFORCED
                                Button(
                                    onClick = {
                                        val bridge = OrgBridgeRegistry.deviceOwnerBridge ?: run {
                                            Toast.makeText(context, "OwnDroid 桥接未就绪", Toast.LENGTH_SHORT).show()
                                            return@Button
                                        }
                                        scope.launch {
                                            isBusy = true
                                            val live = withContext(Dispatchers.IO) {
                                                val hints = (draft.packagePolicies.map { it.packageName } +
                                                    OrgPolicyLockStore.buildEffectivePackagePolicies().map { it.packageName })
                                                    .filter { it.isNotBlank() }
                                                    .distinct()
                                                bridge.readLivePackagePolicies(hints)
                                            }
                                            isBusy = false
                                            if (live.isEmpty()) {
                                                Toast.makeText(context, "本机 OwnDroid 暂无受控分包状态（或未激活 DO/DH）", Toast.LENGTH_SHORT).show()
                                            } else {
                                                AdminConsoleDraftStore.update(context) { cur ->
                                                    val merged = cur.packagePolicies
                                                        .associateBy { it.packageName to it.lockManagement }
                                                        .toMutableMap()
                                                    live.forEach { raw ->
                                                        val normalized = if (tierIsEnforced) {
                                                            raw.copy(lockManagement = true)
                                                        } else {
                                                            raw.copy(
                                                                lockManagement = false,
                                                                blockInstall = false,
                                                                protectKeepAlive = false,
                                                            )
                                                        }
                                                        merged[normalized.packageName to tierIsEnforced] = normalized
                                                    }
                                                    cur.copy(packagePolicies = merged.values.toList())
                                                }
                                                Toast.makeText(
                                                    context,
                                                    "已读取 ${live.size} 个本机 OwnDroid 分包状态（写入${stagingTargetTier.label}）",
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        }
                                    },
                                    enabled = !isBusy,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_read_live_owndroid_pkgs"),
                                    colors = ButtonDefaults.buttonColors(containerColor = GuardianCyan),
                                ) {
                                    Text(
                                        if (tierIsEnforced) "读取本机分包(🛡️强制)" else "读取本机分包(💡推荐)",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.background,
                                    )
                                }
                                OutlinedButton(
                                    onClick = { launchOwnDroidStaging() },
                                    enabled = !isBusy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Text(
                                        if (tierIsEnforced) "OwnDroid 点选(🛡️强制)" else "OwnDroid 点选(💡推荐)",
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                        item {
                            PackagePolicyEditorCard(
                                policies = draft.packagePolicies,
                                onPoliciesChanged = { nextList ->
                                    AdminConsoleDraftStore.update(context) { it.copy(packagePolicies = nextList) }
                                },
                            )
                        }
                    }

                    AdminConsoleTab.KEYS_SIGN -> {
                        item {
                            AdminDeviceRegistryCard(
                                context = context,
                                devices = draft.enrolledDevices,
                                onDevicesChanged = { updated ->
                                    AdminConsoleDraftStore.update(context) { it.copy(enrolledDevices = updated) }
                                },
                            )
                        }
                        item {
                            AdminKeysAndSignTabSection(
                                context = context,
                                draft = draft,
                                publicKeyFingerprint = keyFingerprint,
                                generatedArmoredText = generatedArmoredText,
                                generatedServerlessJson = generatedServerlessJson,
                                isBusy = isBusy,
                                onCopyPubKey = { copyToClipboard("管理员公钥", AdminPolicyManager.getPublicKeyBase64()) },
                                onRegenerateKeys = {
                                    AdminPolicyManager.regenerateKeys(context)
                                    Toast.makeText(context, "已重新生成并持久化新密钥对", Toast.LENGTH_SHORT).show()
                                },
                                onExportWebPortal = { exportWebPortalLauncher.launch("workguard-admin.html") },
                                onGenerateSignedPolicy = {
                                    val parsedDomains = SecurityPolicy.parseDomainRules(draft.allowedDomainsText)
                                    val parsedBlockedDomains = SecurityPolicy.parseDomainRules(draft.blockedDomainsText)
                                    val parsedRecommendedDomains = SecurityPolicy.parseDomainRules(draft.recommendedDomainsText)
                                    val parsedBlocked = draft.blockedPackagesText
                                        .split('\n', ',', ';')
                                        .map { it.trim() }
                                        .filter { it.isNotEmpty() }
                                        .distinct()
                                    val nextVersion = maxOf(
                                        System.currentTimeMillis() / 1000L,
                                        (activePolicy?.version ?: 0L) + 1L
                                    )
                                    val wipeTargets = draft.enrolledDevices.filter { it.markedForRemoteWipe }
                                    val (policy, armored) = AdminPolicyManager.signPolicy(
                                        version = nextVersion,
                                        orgName = draft.orgName.ifBlank { "企业安全工作区" },
                                        subscriptionName = draft.subscriptionName.ifBlank { "企业零信任专线" },
                                        subscriptionUrl = draft.subscriptionUrl,
                                        policySyncBaseUrl = draft.policySyncBaseUrl,
                                        syncIntervalMinutes = draft.syncIntervalMinutes,
                                        reportEndpointEnabled = draft.reportEndpointEnabled,
                                        allowRemoteWipe = draft.allowRemoteWipe,
                                        wipeTargetDevices = wipeTargets,
                                        telemetryBlacklist = emptyList(),
                                        allowedDomains = parsedDomains,
                                        blockedDomains = parsedBlockedDomains,
                                        disallowUnknownSources = draft.disallowSideload,
                                        enforceAlwaysOnVpn = draft.enforceAlwaysOnVpn,
                                        exitWipeSideloaded = draft.downerWipeOnExit,
                                        enforceBlockNonWhitelist = draft.blockNonWhitelist,
                                        allowThirdPartySideload = draft.allowInstallerxSideload,
                                        blockedPackages = parsedBlocked,
                                        enforcedRestrictions = draft.selectedRestrictions.toList(),
                                        enforcedSystemOptions = draft.selectedSystemOptions,
                                        enforcedExclavePrefs = draft.selectedExclavePrefs,
                                        packagePolicies = draft.packagePolicies,
                                        exclaveBackupJson = draft.exclaveBackupJson,
                                        lockSelectedProxyToOrgGroup = draft.lockSelectedProxyToOrgGroup,
                                        recommendedDomains = parsedRecommendedDomains,
                                        recommendedRestrictions = draft.recommendedRestrictions.toList(),
                                        recommendedSystemOptions = draft.recommendedSystemOptions,
                                        recommendedExclavePrefs = draft.recommendedExclavePrefs,
                                        recommendedExclaveBackupJson = draft.recommendedExclaveBackupJson,
                                        fallbackExclaveBackupJson = draft.fallbackExclaveBackupJson,
                                    )
                                    lastGeneratedPolicy = policy
                                    generatedArmoredText = armored
                                    generatedServerlessJson = AdminPolicyManager.buildServerlessApiJson(
                                        policy,
                                        CryptoEngine.sign(policy.toJsonString(), AdminPolicyManager.currentKeyPair.value!!.private),
                                    )
                                    Toast.makeText(
                                        context,
                                        "已签发策略 v${policy.version}（含 ${policy.sealedDirectives.size} 条加密定向指令）",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                                onCopyArmored = {
                                    generatedArmoredText?.let { copyToClipboard("Armored 策略文本", it) }
                                },
                                onCopyServerlessJson = {
                                    generatedServerlessJson?.let { copyToClipboard("Serverless API JSON (/get/all)", it) }
                                },
                                onSaveServerlessJson = { exportServerlessJsonLauncher.launch("all.json") },
                                onApplyGeneratedLocally = {
                                    val armored = generatedArmoredText ?: return@AdminKeysAndSignTabSection
                                    scope.launch {
                                        isBusy = true
                                        val res = PolicyRepository.inspectArmoredText(context, armored)
                                        isBusy = false
                                        when (res) {
                                            is PolicySyncResult.PendingConsent -> localConsentCandidate = res.report
                                            is PolicySyncResult.Success -> Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                                            is PolicySyncResult.NoChange -> Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                                            is PolicySyncResult.Error -> Toast.makeText(context, res.error, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    localConsentCandidate?.let { report ->
        PolicyConsentDialog(
            report = report,
            onDismiss = { localConsentCandidate = null },
            onConfirmApply = { consentRemoteWipe ->
                localConsentCandidate = null
                scope.launch {
                    isBusy = true
                    val res = PolicyRepository.commitInspectedPolicy(context, report, consentRemoteWipe)
                    isBusy = false
                    when (res) {
                        is PolicySyncResult.Success -> Toast.makeText(context, res.message, Toast.LENGTH_LONG).show()
                        is PolicySyncResult.NoChange -> Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                        is PolicySyncResult.PendingConsent -> Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                        is PolicySyncResult.Error -> Toast.makeText(context, res.error, Toast.LENGTH_LONG).show()
                    }
                }
            },
        )
    }
}

private fun AdminConsoleDraft.toSecurityPolicy(): SecurityPolicy {
    val bridge = OrgBridgeRegistry.exclaveBridge
    val topNames = if (exclaveBackupJson.isNotBlank()) {
        bridge?.inspectConfigBackupJson(exclaveBackupJson)?.ruleNames.orEmpty().distinct()
    } else emptyList()
    val fallbackNames = if (fallbackExclaveBackupJson.isNotBlank()) {
        bridge?.inspectConfigBackupJson(fallbackExclaveBackupJson)?.ruleNames.orEmpty()
            .filterNot { it in topNames }
            .distinct()
    } else emptyList()
    val recNames = if (recommendedExclaveBackupJson.isNotBlank()) {
        bridge?.inspectConfigBackupJson(recommendedExclaveBackupJson)?.ruleNames.orEmpty()
            .filterNot { it in topNames || it in fallbackNames }
            .distinct()
    } else emptyList()

    return SecurityPolicy(
        schemaVersion = SecurityPolicy.CURRENT_SCHEMA_VERSION,
        version = System.currentTimeMillis() / 1000L,
        issuedAt = System.currentTimeMillis(),
        adminFingerprint = AdminPolicyManager.getPublicKeyFingerprint(),
        telemetryBlacklist = emptyList(),
        allowedApps = AdminPolicyManager.DEFAULT_ALLOWED_APPS,
        allowedDomains = SecurityPolicy.parseDomainRules(allowedDomainsText),
        blockedDomains = SecurityPolicy.parseDomainRules(blockedDomainsText),
        disallowUnknownSources = disallowSideload,
        enforceAlwaysOnVpn = enforceAlwaysOnVpn,
        exitWipeSideloaded = downerWipeOnExit,
        orgName = orgName.ifBlank { "企业安全工作区" },
        subscriptionName = subscriptionName.ifBlank { "企业零信任专线" },
        subscriptionUrl = subscriptionUrl.trim(),
        policySyncBaseUrl = PolicyProtocol.normalizeBaseUrl(policySyncBaseUrl),
        syncIntervalMinutes = syncIntervalMinutes,
        reportEndpointEnabled = reportEndpointEnabled,
        allowRemoteWipe = allowRemoteWipe,
        enforceBlockNonWhitelist = blockNonWhitelist,
        allowThirdPartySideload = allowInstallerxSideload,
        blockedPackages = blockedPackagesText.split('\n', ',', ';').map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        enforcedRestrictions = selectedRestrictions.toList(),
        enforcedSystemOptions = selectedSystemOptions,
        enforcedExclavePrefs = selectedExclavePrefs,
        packagePolicies = packagePolicies,
        exclaveBackupJson = exclaveBackupJson,
        lockSelectedProxyToOrgGroup = lockSelectedProxyToOrgGroup,
        recommendedDomains = SecurityPolicy.parseDomainRules(recommendedDomainsText),
        recommendedRestrictions = recommendedRestrictions.toList(),
        recommendedSystemOptions = recommendedSystemOptions,
        recommendedExclavePrefs = recommendedExclavePrefs,
        recommendedExclaveBackupJson = recommendedExclaveBackupJson,
        fallbackExclaveBackupJson = fallbackExclaveBackupJson,
        lockedTopRuleNames = topNames,
        lockedFallbackRuleNames = fallbackNames,
        recommendedRuleNames = recNames,
    )
}
