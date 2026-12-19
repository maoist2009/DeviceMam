package com.example.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Recommend
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.policy.DeviceIdentityManager
import com.example.policy.PolicyImpactReport
import com.example.policy.PolicyProtocol
import com.example.policy.PolicyRepository
import com.example.policy.PolicySyncResult
import com.example.ui.components.PolicyAcceptanceReceiptDialog
import com.example.ui.components.PolicyConsentDialog
import com.example.ui.components.PolicyDeviceIdentityCard
import com.example.ui.components.RecommendedConfigDialog
import com.example.ui.components.StatusBadge
import com.example.ui.components.countRecommendedConfigs
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PolicyScreen(
    onNavigateToDowner: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentPolicy by PolicyRepository.currentPolicy.collectAsStateWithLifecycle()
    val trustedPubKey by PolicyRepository.trustedAdminPublicKey.collectAsStateWithLifecycle()
    val syncState by PolicyRepository.syncState.collectAsStateWithLifecycle()
    val pendingEscalation by PolicyRepository.pendingEscalation.collectAsStateWithLifecycle()
    val deviceIdentity by DeviceIdentityManager.snapshot.collectAsStateWithLifecycle()
    val orgLock by OrgPolicyLockStore.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        PolicyRepository.loadPersistedState(context)
        DeviceIdentityManager.ensureIdentity(context)
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    var clipboardText by remember { mutableStateOf("") }
    var bootstrapUrlInput by remember { mutableStateOf("") }
    var isSyncing by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var consentCandidate by remember { mutableStateOf<PolicyImpactReport?>(null) }
    var showAcceptanceReceipt by remember { mutableStateOf(false) }
    var showRecommendedConfigs by remember { mutableStateOf(false) }

    fun handleSyncOutcome(result: PolicySyncResult, openReceiptOnSuccess: Boolean = false) {
        when (result) {
            is PolicySyncResult.PendingConsent -> {
                consentCandidate = result.report
                statusMessage = result.message
                isError = result.report.hasPrivilegeEscalation
            }
            is PolicySyncResult.Success -> {
                statusMessage = result.message
                isError = false
                if (result.remoteWipeTriggered) {
                    Toast.makeText(context, "已响应远程定向指令完成清除解绑", Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(context, "配置已验签并静默应用生效", Toast.LENGTH_SHORT).show()
                    if (openReceiptOnSuccess) {
                        showAcceptanceReceipt = true
                    }
                }
            }
            is PolicySyncResult.NoChange -> {
                statusMessage = result.message
                isError = false
                Toast.makeText(context, result.message, Toast.LENGTH_SHORT).show()
            }
            is PolicySyncResult.Error -> {
                statusMessage = result.error
                isError = true
                Toast.makeText(context, result.error, Toast.LENGTH_LONG).show()
            }
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (pendingEscalation != null) {
            val esc = pendingEscalation!!
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_pending_escalation_alert"),
                    colors = CardDefaults.cardColors(containerColor = GuardianRed.copy(alpha = 0.14f)),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(imageVector = Icons.Default.Warning, contentDescription = null, tint = GuardianRed)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "提醒：管理员新策略 v${esc.policy.version} 申请调整权限",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = GuardianRed,
                            )
                        }
                        esc.escalationReasons.forEach { r ->
                            Text("• $r", fontSize = 11.sp, lineHeight = 16.sp)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { consentCandidate = esc },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_review_pending_escalation"),
                                colors = ButtonDefaults.buttonColors(containerColor = GuardianAmber),
                            ) {
                                Text("查看并决定是否同意", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    PolicyRepository.dismissPendingEscalation()
                                    onNavigateToDowner()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_reject_escalation_downer"),
                            ) {
                                Text("拒绝并去退管", fontSize = 12.sp, color = GuardianRed, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(imageVector = Icons.Default.VerifiedUser, contentDescription = null, tint = GuardianEmerald)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("当前企业管理策略", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        StatusBadge(
                            text = if (currentPolicy != null) "已生效" else "未加入",
                            isActive = currentPolicy != null,
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (currentPolicy != null) {
                        val policy = currentPolicy!!
                        val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(policy.issuedAt))

                        Text(
                            text = "组织：${policy.orgName} · 版本 v${policy.version} · 更新时间 $timeStr",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "退出管理时：${if (policy.exitWipeSideloaded) "清理非官方商店应用" else "保留个人与应用免卸载"} · 远程指令权：${if (policy.allowRemoteWipe) "管理员持有（不可本地阻断）" else "策略未开启"}",
                            fontSize = 11.sp,
                            color = if (policy.exitWipeSideloaded) GuardianAmber else GuardianEmerald,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (syncState.baseUrl.isNotBlank()) {
                                "配置内置更新源：${PolicyProtocol.buildGetPolicyUrl(syncState.baseUrl)}（状态：${syncState.lastSyncStatus}）"
                            } else {
                                "配置内置更新源：纯离线配置（无后台联网更新地址）"
                            },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { showAcceptanceReceipt = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_open_acceptance_receipt"),
                                colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
                            ) {
                                Icon(imageVector = Icons.Default.Screenshot, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("查看核验截图凭证页", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }

                            if (syncState.baseUrl.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            isSyncing = true
                                            val result = PolicyRepository.syncFromActivePolicy(context)
                                            isSyncing = false
                                            handleSyncOutcome(result)
                                        }
                                    },
                                    enabled = !isSyncing,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_check_policy_embedded_update"),
                                ) {
                                    Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(if (isSyncing) "检查中..." else "检查更新", fontSize = 12.sp)
                                }
                            }
                        }

                        val recCount = countRecommendedConfigs(policy)
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { showRecommendedConfigs = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_open_recommended_configs"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Recommend,
                                contentDescription = null,
                                tint = if (recCount > 0) GuardianCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (recCount > 0) {
                                    "💡 查看组织推荐配置 ($recCount 项 · 非强制，自愿选用)"
                                } else {
                                    "💡 查看组织推荐配置 (当前 0 项 · 含 GeoIP 智能分流)"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (recCount > 0) GuardianCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (syncState.reportEnabled && syncState.baseUrl.isNotBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        isSyncing = true
                                        val res = PolicyRepository.sendOptionalSealedReport(context)
                                        isSyncing = false
                                        res.onSuccess { msg ->
                                            statusMessage = msg
                                            isError = false
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }.onFailure { err ->
                                            statusMessage = err.message
                                            isError = true
                                            Toast.makeText(context, err.message, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                                enabled = !isSyncing,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_send_optional_post_report"),
                            ) {
                                Icon(imageVector = Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                                Text("向策略配置源发送加密确认回执 (${syncState.lastReportStatus})", fontSize = 11.sp)
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                    .padding(8.dp),
                            ) {
                                Column {
                                    Text("🛡️ 强制限制", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${orgLock.lockedRestrictions.size} 项", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                    .padding(8.dp),
                            ) {
                                Column {
                                    Text("🛡️ 强控分包", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${orgLock.lockedPackagePolicies.size} 个", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                    .padding(8.dp),
                            ) {
                                Column {
                                    Text("🛡️ 放行域名", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${policy.allowedDomains.size} 条", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = GuardianEmerald)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("banner_remote_protection_active"),
                        ) {
                            Column {
                                Text(
                                    text = "远端同步与加密指令通道：受控不可阻断",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = GuardianCyan,
                                )
                                Text(
                                    text = "受管期间无法在本地暂停远端更新或屏蔽管理员定向清除/停管指令；若需终止企业托管，请使用 Downer 执行合规退出（可选保留 DO/DA 权限）。",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        val totalLocked = orgLock.lockedRestrictions.size +
                            orgLock.lockedSystemOptions.size +
                            orgLock.lockedExclavePrefs.size
                        if (totalLocked > 0) {
                            var showDetails by remember { mutableStateOf(false) }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                    .clickable { showDetails = !showDetails }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("查看技术参数明细 ($totalLocked 项)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Icon(
                                    imageVector = if (showDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (showDetails) "收起明细" else "展开明细",
                                )
                            }
                            AnimatedVisibility(visible = showDetails) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp)
                                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Text("管理员指纹: ${policy.adminFingerprint}", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = GuardianCyan)
                                    orgLock.lockedRestrictions.forEach { r ->
                                        Text("[限制] $r", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = GuardianCyan)
                                    }
                                    orgLock.lockedSystemOptions.forEach { (k, v) ->
                                        Text("[系统] $k = $v", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = GuardianCyan)
                                    }
                                    orgLock.lockedExclavePrefs.forEach { (k, v) ->
                                        Text("[Exclave] $k = $v", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = GuardianEmerald)
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "您尚未加入任何企业安全管理。请导入管理员发来的一类签名配置文件；仅在首次加入或后续权限变更时需要您确认，其余常规更新将自动静默完成。",
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("粘贴签名配置", fontSize = 12.sp) },
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("初始配置链接导入", fontSize = 12.sp) },
                )
            }
        }

        if (selectedTab == 0) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("导入管理员发送的签名配置（自动识别内嵌更新地址与权限）：", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(8.dp))

                        OutlinedTextField(
                            value = clipboardText,
                            onValueChange = { clipboardText = it },
                            placeholder = {
                                Text("-----BEGIN GUARDIAN SECURITY POLICY-----\n...", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(130.dp)
                                .testTag("input_armored_policy"),
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val clip = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
                                    if (!clip.isNullOrBlank()) {
                                        clipboardText = clip
                                        Toast.makeText(context, "已从剪贴板粘贴", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "剪贴板为空", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_paste_policy"),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                            ) {
                                Icon(imageVector = Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                                Text("粘贴")
                            }

                            Button(
                                onClick = {
                                    if (clipboardText.isBlank()) {
                                        Toast.makeText(context, "请输入配置文本", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    scope.launch {
                                        isSyncing = true
                                        val result = PolicyRepository.inspectArmoredText(context, clipboardText)
                                        isSyncing = false
                                        handleSyncOutcome(result)
                                    }
                                },
                                enabled = !isSyncing,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_verify_apply_policy"),
                                colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
                            ) {
                                Icon(imageVector = Icons.Default.Key, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                                Text(if (isSyncing) "验证中..." else "验证并导入配置")
                            }
                        }
                    }
                }
            }
        } else {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("从管理员提供的初始配置链接一次性获取", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "本入口仅用于首次下载管理员签署的一类配置文件。软件不会在本地单独保存您输入的链接；是否开启后台自动更新及更新地址完全取决于该签名配置文件内部的声明。",
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        OutlinedTextField(
                            value = bootstrapUrlInput,
                            onValueChange = { bootstrapUrlInput = it },
                            label = { Text("管理员发来的配置下载链接") },
                            placeholder = { Text("https://emm.corp.example", fontSize = 11.sp) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_bootstrap_config_url"),
                            singleLine = true,
                        )

                        Button(
                            onClick = {
                                if (bootstrapUrlInput.isBlank()) {
                                    Toast.makeText(context, "请填写配置链接", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                scope.launch {
                                    isSyncing = true
                                    val result = PolicyRepository.syncFromBaseUrl(context, bootstrapUrlInput, interactive = true)
                                    isSyncing = false
                                    handleSyncOutcome(result)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_fetch_bootstrap_config"),
                            colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
                            enabled = !isSyncing,
                        ) {
                            Icon(imageVector = Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                            Text(if (isSyncing) "获取配置中..." else "获取并验证签名配置", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        item {
            PolicyDeviceIdentityCard(
                context = context,
                identity = deviceIdentity,
                trustedAdminPubKey = trustedPubKey,
                currentPolicyVersion = currentPolicy?.version ?: 0L,
                onOpenAcceptanceReceipt = if (currentPolicy != null) {
                    { showAcceptanceReceipt = true }
                } else null,
            )
        }

        if (statusMessage != null) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (isError) GuardianRed.copy(alpha = 0.15f) else GuardianEmerald.copy(alpha = 0.15f),
                            RoundedCornerShape(8.dp),
                        )
                        .padding(12.dp),
                ) {
                    Text(
                        text = statusMessage!!,
                        color = if (isError) GuardianRed else GuardianEmerald,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }

    consentCandidate?.let { report ->
        PolicyConsentDialog(
            report = report,
            onDismiss = { consentCandidate = null },
            onConfirmApply = { consentRemoteWipe ->
                val isEnrollmentReceiptPrompt = report.isFirstTrustEnrollment || report.hasPrivilegeEscalation
                consentCandidate = null
                scope.launch {
                    isSyncing = true
                    val res = PolicyRepository.commitInspectedPolicy(
                        context = context,
                        report = report,
                        consentRemoteWipe = consentRemoteWipe,
                        recordAcceptanceTimestamp = true,
                    )
                    isSyncing = false
                    handleSyncOutcome(res, openReceiptOnSuccess = isEnrollmentReceiptPrompt)
                }
            },
            onRejectAndRemediate = {
                consentCandidate = null
                PolicyRepository.dismissPendingEscalation()
                onNavigateToDowner()
            },
        )
    }

    if (showAcceptanceReceipt && currentPolicy != null) {
        PolicyAcceptanceReceiptDialog(
            context = context,
            policy = currentPolicy!!,
            syncState = syncState,
            identity = deviceIdentity,
            trustedAdminPubKey = trustedPubKey,
            onDismiss = { showAcceptanceReceipt = false },
        )
    }

    if (showRecommendedConfigs && currentPolicy != null) {
        RecommendedConfigDialog(
            policy = currentPolicy!!,
            onDismiss = { showRecommendedConfigs = false },
            onStatusFeedback = { msg, err ->
                statusMessage = msg
                isError = err
            },
        )
    }
}
