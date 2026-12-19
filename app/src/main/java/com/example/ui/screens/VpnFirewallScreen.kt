package com.example.ui.screens

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Recommend
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import com.example.policy.PolicyRepository
import com.example.ui.components.RecommendedConfigDialog
import com.example.ui.components.StatusBadge
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed
import com.workguard.orgpolicy.ExclaveBackupSummary
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VpnFirewallScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val orgLock by OrgPolicyLockStore.state.collectAsStateWithLifecycle()
    val privilege by DeviceControlFacade.privilegeState.collectAsStateWithLifecycle()
    val activePolicy by PolicyRepository.currentPolicy.collectAsStateWithLifecycle()
    val exclaveBridge = OrgBridgeRegistry.exclaveBridge

    var isRunning by remember { mutableStateOf(exclaveBridge?.isTunnelRunning() == true) }
    var nodeSummary by remember { mutableStateOf(exclaveBridge?.currentNodeSummary() ?: "未连接") }
    var isSyncingSub by remember { mutableStateOf(false) }

    var includeProfiles by remember { mutableStateOf(true) }
    var includeRules by remember { mutableStateOf(true) }
    var includeSettings by remember { mutableStateOf(true) }
    var isBusyBackup by remember { mutableStateOf(false) }
    var backupStatusNote by remember { mutableStateOf<String?>(null) }
    var pendingImportJson by remember { mutableStateOf<String?>(null) }
    var pendingImportSummary by remember { mutableStateOf<ExclaveBackupSummary?>(null) }
    var showRecommendedDialog by remember { mutableStateOf(false) }
    var isRecDomainsActive by remember { mutableStateOf(false) }
    var isGeoSplitActive by remember { mutableStateOf(false) }

    val isDo = privilege.isPrivilegeActive
    val lockedAlwaysOn = orgLock.activePolicyId.isNotBlank() && orgLock.alwaysOnVpnLockdown
    var isAlwaysOnLockdown by remember {
        mutableStateOf(if (isDo) DeviceControlFacade.getAlwaysOnVpnPackage(context) == context.packageName else false)
    }

    LaunchedEffect(activePolicy, isRunning) {
        isRecDomainsActive = PolicyRepository.isRecommendedDomainsActive()
        isGeoSplitActive = PolicyRepository.isRecommendedGeoSplitActive()
    }

    fun refreshExclaveState() {
        isRunning = exclaveBridge?.isTunnelRunning() == true
        nodeSummary = exclaveBridge?.currentNodeSummary() ?: "未初始化"
        isAlwaysOnLockdown = if (isDo) {
            DeviceControlFacade.getAlwaysOnVpnPackage(context) == context.packageName
        } else {
            false
        }
    }

    LaunchedEffect(isDo, orgLock) {
        refreshExclaveState()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                DeviceControlFacade.refreshPrivilegeState(context)
                OrgPolicyLockStore.reloadFromDisk()
                refreshExclaveState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val vpnPrepareLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            exclaveBridge?.startTunnel()?.onSuccess {
                Toast.makeText(context, "Exclave 引擎已启动", Toast.LENGTH_SHORT).show()
                refreshExclaveState()
            }?.onFailure { err ->
                Toast.makeText(context, err.message ?: "启动失败", Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(context, "用户取消了 VPN 授权", Toast.LENGTH_SHORT).show()
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val bridge = exclaveBridge ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isBusyBackup = true
            val res = withContext(Dispatchers.IO) {
                bridge.exportConfigBackupJson(
                    includeProfiles = includeProfiles,
                    includeRules = includeRules,
                    includeSettings = includeSettings,
                )
            }
            res.onSuccess { rawJson ->
                val writeRes = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { os ->
                            os.write(rawJson.toByteArray(Charsets.UTF_8))
                        } ?: error("无法打开输出文件")
                    }
                }
                writeRes.onSuccess {
                    val info = bridge.inspectConfigBackupJson(rawJson)
                    val note = "已导出备份（节点 ${info.profileCount} · 分组 ${info.groupCount} · 路由 ${info.ruleCount} · 参数 ${info.settingCount}）"
                    backupStatusNote = note
                    Toast.makeText(context, note, Toast.LENGTH_LONG).show()
                }.onFailure { err ->
                    Toast.makeText(context, "写入失败: ${err.message}", Toast.LENGTH_LONG).show()
                }
            }.onFailure { err ->
                Toast.makeText(context, "导出失败: ${err.message}", Toast.LENGTH_LONG).show()
            }
            isBusyBackup = false
        }
    }

    fun inspectCandidateBackup(rawJson: String) {
        val bridge = exclaveBridge ?: run {
            Toast.makeText(context, "Exclave 桥接未就绪", Toast.LENGTH_SHORT).show()
            return
        }
        val summary = bridge.inspectConfigBackupJson(rawJson)
        if (!summary.valid) {
            Toast.makeText(context, "无效的 Exclave 备份: ${summary.errorMessage}", Toast.LENGTH_LONG).show()
            return
        }
        pendingImportJson = rawJson
        pendingImportSummary = summary
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isBusyBackup = true
            val readRes = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { ins ->
                        ins.readBytes().toString(Charsets.UTF_8)
                    } ?: error("无法读取选定文件")
                }
            }
            isBusyBackup = false
            readRes.onSuccess { raw ->
                inspectCandidateBackup(raw)
            }.onFailure { err ->
                Toast.makeText(context, "读取失败: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun toggleTunnel() {
        val bridge = exclaveBridge ?: run {
            Toast.makeText(context, "Exclave 桥接未就绪", Toast.LENGTH_SHORT).show()
            return
        }
        if (isRunning) {
            if (lockedAlwaysOn) {
                Toast.makeText(context, "组织策略已锁定 Always-On 专网，禁止手动断开", Toast.LENGTH_SHORT).show()
                return
            }
            bridge.stopTunnel()
            isRunning = false
            Toast.makeText(context, "Exclave 专线已断开", Toast.LENGTH_SHORT).show()
        } else {
            val prepareIntent = VpnService.prepare(context)
            if (prepareIntent != null) {
                vpnPrepareLauncher.launch(prepareIntent)
            } else {
                bridge.startTunnel().onSuccess {
                    isRunning = true
                    Toast.makeText(context, "Exclave 专线已启动", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(context, err.message ?: "请先在策略同步或 Exclave 中配置订阅节点", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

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
                            Icon(imageVector = Icons.Default.Shield, contentDescription = null, tint = GuardianCyan)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Exclave 零信任专网网关", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        StatusBadge(
                            text = if (isRunning) "核心运行中" else "未连接",
                            isActive = isRunning
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "当前节点: $nodeSummary",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = GuardianCyan
                    )
                    Text(
                        text = "直接使用真实 upstream Exclave Go 引擎与 Room 路由库，支持组织订阅自动同步、[ORG] 规则只读防篡改与全量配置备份恢复。",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                .padding(10.dp)
                        ) {
                            Column {
                                Text("置顶禁访/白名单", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("禁 ${orgLock.blocklistDomains.size} / 放 ${orgLock.allowlistDomains.size}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                .padding(10.dp)
                        ) {
                            Column {
                                Text("非白名单阻断", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = if (orgLock.enforceBlockNonWhitelist) "强制截断" else "允许个人追加",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (orgLock.enforceBlockNonWhitelist) GuardianRed else GuardianEmerald
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = { toggleTunnel() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("btn_toggle_exclave_vpn"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isRunning) GuardianRed else GuardianEmerald
                        )
                    ) {
                        Icon(imageVector = Icons.Default.PowerSettingsNew, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (isRunning) (if (lockedAlwaysOn) "已锁定专网 (不可手动断开)" else "断开 Exclave 专线网关")
                            else "启动 Exclave 专线网关"
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    if (orgLock.subscriptionUrl.isBlank()) {
                                        Toast.makeText(context, "尚未配置组织订阅 URL，请先在「策略同步」导入", Toast.LENGTH_SHORT).show()
                                        return@launch
                                    }
                                    isSyncingSub = true
                                    exclaveBridge?.syncOrgSubscriptionAndRules(
                                        subscriptionName = orgLock.subscriptionName,
                                        subscriptionUrl = orgLock.subscriptionUrl,
                                        allowlistDomains = orgLock.allowlistDomains,
                                        bypassPackages = emptyList(),
                                        enforceBlockNonWhitelist = orgLock.enforceBlockNonWhitelist,
                                        enforcedPrefs = orgLock.lockedExclavePrefs,
                                        blocklistDomains = orgLock.blocklistDomains,
                                        lockSelectedProxyToOrgGroup = orgLock.lockSelectedProxyToOrgGroup,
                                        packagePolicies = OrgPolicyLockStore.buildEffectivePackagePolicies(),
                                    )?.onSuccess { msg ->
                                        Toast.makeText(context, "订阅刷新完成: $msg", Toast.LENGTH_SHORT).show()
                                    }?.onFailure { err ->
                                        Toast.makeText(context, "刷新失败: ${err.message}", Toast.LENGTH_LONG).show()
                                    }
                                    isSyncingSub = false
                                    refreshExclaveState()
                                }
                            },
                            enabled = !isSyncingSub,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_sync_org_sub")
                        ) {
                            Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (isSyncingSub) "同步中..." else "刷新组织订阅", fontSize = 12.sp)
                        }

                        Button(
                            onClick = {
                                context.startActivity(Intent(context, io.nekohasekai.sagernet.ui.MainActivity::class.java))
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_open_full_exclave"),
                            colors = ButtonDefaults.buttonColors(containerColor = GuardianCyan)
                        ) {
                            Icon(imageVector = Icons.Default.OpenInNew, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("打开完整 Exclave", fontSize = 12.sp, color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (isDo) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = if (lockedAlwaysOn) GuardianAmber else GuardianEmerald,
                                    modifier = Modifier.padding(end = 6.dp)
                                )
                                Column {
                                    Text("Device Owner 强制 Always-On 锁网", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    if (lockedAlwaysOn) {
                                        Text("组织策略强制开启（仅安全退出可解除）", fontSize = 10.sp, color = GuardianAmber)
                                    }
                                }
                            }
                            Switch(
                                checked = isAlwaysOnLockdown || lockedAlwaysOn,
                                enabled = !lockedAlwaysOn,
                                modifier = Modifier.testTag("switch_always_on_vpn"),
                                onCheckedChange = { enable ->
                                    val ok = DeviceControlFacade.setAlwaysOnVpn(
                                        context,
                                        if (enable) context.packageName else null,
                                        enable
                                    )
                                    if (ok) {
                                        isAlwaysOnLockdown = enable
                                        Toast.makeText(context, if (enable) "已锁定 Always-On 专网" else "已解除锁网", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "设置失败", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = GuardianEmerald)
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(imageVector = Icons.Default.Recommend, contentDescription = null, tint = GuardianCyan)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Exclave GeoIP / DNS 分流与推荐配置", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        StatusBadge(
                            text = if (isGeoSplitActive) "Geo分流已启用" else "未启用 Geo 分流",
                            isActive = isGeoSplitActive
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "推荐直连分流：geosite:cn + geoip:cn + geoip:private（独立规则直连），并建议开启 DomainStrategy=IPIfNonMatch、BypassLan、流量嗅探与 DNS 路由。",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "执行顺序：① 监控域名阻断(最顶) → ② 组织放行/应用 → ③ 个人与 [推荐] 分流 → ④ 非白名单兜底",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = GuardianCyan
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    PolicyRepository.applyRecommendedGeoSplitManually()
                                        .onSuccess { msg ->
                                            isGeoSplitActive = PolicyRepository.isRecommendedGeoSplitActive()
                                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                        }
                                        .onFailure { err ->
                                            Toast.makeText(context, err.message ?: "应用失败", Toast.LENGTH_LONG).show()
                                        }
                                }
                            },
                            enabled = exclaveBridge != null,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_vpn_apply_geo_split"),
                            colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
                        ) {
                            Text(if (isGeoSplitActive) "更新 Geo 分流" else "应用 GeoIP/DNS 推荐", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        if (isGeoSplitActive) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        PolicyRepository.removeRecommendedGeoSplitManually()
                                            .onSuccess { msg ->
                                                isGeoSplitActive = PolicyRepository.isRecommendedGeoSplitActive()
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                            .onFailure { err ->
                                                Toast.makeText(context, err.message ?: "移除失败", Toast.LENGTH_LONG).show()
                                            }
                                    }
                                },
                                enabled = exclaveBridge != null,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_vpn_remove_geo_split"),
                            ) {
                                Text("移除", fontSize = 11.sp, color = GuardianRed)
                            }
                        }
                    }

                    if (activePolicy != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { showRecommendedDialog = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_open_rec_network_config"),
                        ) {
                            Icon(imageVector = Icons.Default.Recommend, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            val recNote = if (activePolicy!!.recommendedDomains.isNotEmpty()) {
                                "查看并选用组织推荐清单 (含 ${activePolicy!!.recommendedDomains.size} 条分流域名" +
                                    if (isRecDomainsActive) " · 已生效)" else ")"
                            } else {
                                "打开推荐配置详情（含 GeoIP 与可自选建议）"
                            }
                            Text(recNote, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Org subscription & lock inventory
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("组织订阅与只读规则锁状态", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "锁定分组: ${orgLock.lockedExclaveGroupNames.ifEmpty { setOf("暂无") }.joinToString(", ")} · 节点锁定: ${if (orgLock.lockSelectedProxyToOrgGroup) "仅限组织节点" else "允许个人切换"}",
                        fontSize = 12.sp
                    )
                    Text(
                        text = "锁定路由: ${orgLock.lockedExclaveRuleNames.ifEmpty { setOf("暂无") }.joinToString(", ")}",
                        fontSize = 12.sp,
                        color = GuardianCyan
                    )
                    val vpnLockedCount = orgLock.lockedVpnProxyPackages.size + orgLock.lockedVpnBypassPackages.size
                    if (vpnLockedCount > 0) {
                        val modeText = if (OrgPolicyLockStore.getLockedVpnBypassMode(orgLock) == false) "必走代理" else "绕过直连"
                        Text(
                            text = "VPN 分应用锁定: $vpnLockedCount 个 ($modeText · 个人可继续追加其余应用)",
                            fontSize = 11.sp,
                            color = GuardianAmber
                        )
                    }
                    if (orgLock.subscriptionUrl.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "组织订阅源: ${orgLock.subscriptionUrl}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Concrete Exclave config backup & restore
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Backup, contentDescription = null, tint = GuardianCyan)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Exclave 具体配置备份与恢复 (v1 .json)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "完整导出/还原节点、分组、路由规则、Geo 资产列表及全局参数；导入恢复后会自动保留当前组织 [ORG] 只读锁与规则边界。",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = includeProfiles,
                            onCheckedChange = { includeProfiles = it },
                            colors = CheckboxDefaults.colors(checkedColor = GuardianEmerald)
                        )
                        Text("节点与分组", fontSize = 12.sp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Checkbox(
                            checked = includeRules,
                            onCheckedChange = { includeRules = it },
                            colors = CheckboxDefaults.colors(checkedColor = GuardianEmerald)
                        )
                        Text("路由与资产", fontSize = 12.sp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Checkbox(
                            checked = includeSettings,
                            onCheckedChange = { includeSettings = it },
                            colors = CheckboxDefaults.colors(checkedColor = GuardianEmerald)
                        )
                        Text("全局参数", fontSize = 12.sp)
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (!includeProfiles && !includeRules && !includeSettings) {
                                    Toast.makeText(context, "请至少勾选一项备份内容", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                val ts = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                                exportBackupLauncher.launch("exclave-backup-$ts.json")
                            },
                            enabled = !isBusyBackup && exclaveBridge != null,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_export_exclave_backup"),
                            colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald)
                        ) {
                            Icon(imageVector = Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("导出 .json", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = { importBackupLauncher.launch(arrayOf("application/json", "text/*")) },
                            enabled = !isBusyBackup && exclaveBridge != null,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_import_exclave_backup")
                        ) {
                            Icon(imageVector = Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("导入恢复", fontSize = 12.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val bridge = exclaveBridge ?: return@OutlinedButton
                                if (!includeProfiles && !includeRules && !includeSettings) {
                                    Toast.makeText(context, "请至少勾选一项备份内容", Toast.LENGTH_SHORT).show()
                                    return@OutlinedButton
                                }
                                scope.launch {
                                    isBusyBackup = true
                                    val res = withContext(Dispatchers.IO) {
                                        bridge.exportConfigBackupJson(
                                            includeProfiles = includeProfiles,
                                            includeRules = includeRules,
                                            includeSettings = includeSettings,
                                        )
                                    }
                                    isBusyBackup = false
                                    res.onSuccess { rawJson ->
                                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        clipboard.setPrimaryClip(ClipData.newPlainText("Exclave Backup JSON", rawJson))
                                        val info = bridge.inspectConfigBackupJson(rawJson)
                                        val note = "已复制备份到剪贴板（节点 ${info.profileCount} · 路由 ${info.ruleCount} · 参数 ${info.settingCount}）"
                                        backupStatusNote = note
                                        Toast.makeText(context, note, Toast.LENGTH_SHORT).show()
                                    }.onFailure { err ->
                                        Toast.makeText(context, "导出失败: ${err.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            enabled = !isBusyBackup && exclaveBridge != null,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_copy_exclave_backup")
                        ) {
                            Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("复制备份 JSON", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                val text = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                if (text.isBlank()) {
                                    Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                                } else {
                                    inspectCandidateBackup(text)
                                }
                            },
                            enabled = !isBusyBackup && exclaveBridge != null,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_paste_exclave_backup")
                        ) {
                            Text("从剪贴板导入", fontSize = 12.sp)
                        }
                    }

                    backupStatusNote?.let { note ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = note,
                            fontSize = 11.sp,
                            color = GuardianCyan,
                        )
                    }
                }
            }
        }

        if (orgLock.blocklistDomains.isNotEmpty()) {
            item {
                Text("① 监控/禁止域名黑名单 (${orgLock.blocklistDomains.size} · 最顶层阻断)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = GuardianRed)
            }
            items(orgLock.blocklistDomains) { domain ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(domain, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = GuardianRed)
                        Icon(imageVector = Icons.Default.Lock, contentDescription = "组织只读锁定", tint = GuardianRed, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        if (orgLock.allowlistDomains.isNotEmpty()) {
            item {
                Text("② 组织策略锁定域名白名单 (${orgLock.allowlistDomains.size})", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            items(orgLock.allowlistDomains) { domain ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(domain, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Icon(imageVector = Icons.Default.Lock, contentDescription = "组织只读锁定", tint = GuardianAmber, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }

    val summary = pendingImportSummary
    val candidateJson = pendingImportJson
    if (summary != null && candidateJson != null) {
        AlertDialog(
            onDismissRequest = {
                pendingImportJson = null
                pendingImportSummary = null
            },
            title = { Text("确认导入 Exclave 配置备份", fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "版本 v${summary.version} · 节点 ${summary.profileCount} · 分组 ${summary.groupCount} · 路由 ${summary.ruleCount} · 资产 ${summary.assetCount} · 全局参数 ${summary.settingCount}",
                        fontSize = 12.sp,
                        color = GuardianCyan,
                    )
                    Text(
                        text = "恢复会覆盖本机对应数据表，但已锁定的组织 [ORG] 规则与参数将继续保留只读强制状态。",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeProfiles, onCheckedChange = { includeProfiles = it })
                        Text("恢复节点与分组", fontSize = 12.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeRules, onCheckedChange = { includeRules = it })
                        Text("恢复路由规则与资产", fontSize = 12.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeSettings, onCheckedChange = { includeSettings = it })
                        Text("恢复全局参数设置", fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val bridge = exclaveBridge
                        val raw = candidateJson
                        val rp = includeProfiles
                        val rr = includeRules
                        val rs = includeSettings
                        pendingImportJson = null
                        pendingImportSummary = null
                        if (bridge != null) {
                            scope.launch {
                                isBusyBackup = true
                                val res = withContext(Dispatchers.IO) {
                                    bridge.importConfigBackupJson(
                                        backupJson = raw,
                                        restoreProfiles = rp,
                                        restoreRules = rr,
                                        restoreSettings = rs,
                                    )
                                }
                                isBusyBackup = false
                                res.onSuccess { msg ->
                                    backupStatusNote = msg
                                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    refreshExclaveState()
                                }.onFailure { err ->
                                    Toast.makeText(context, "导入失败: ${err.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("确认导入恢复")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        pendingImportJson = null
                        pendingImportSummary = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (showRecommendedDialog && activePolicy != null) {
        RecommendedConfigDialog(
            policy = activePolicy!!,
            onDismiss = {
                showRecommendedDialog = false
                scope.launch {
                    isRecDomainsActive = PolicyRepository.isRecommendedDomainsActive()
                    isGeoSplitActive = PolicyRepository.isRecommendedGeoSplitActive()
                }
            }
        )
    }
}
