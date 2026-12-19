package com.example.ui.screens

import android.content.Intent
import android.os.UserManager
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Recommend
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Usb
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
import com.example.policy.PolicyRepository
import com.example.ui.components.RecommendedConfigDialog
import com.example.ui.components.StatusBadge
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed
import com.workguard.orgpolicy.AppLockSessionTracker
import com.workguard.orgpolicy.AppLockStatus
import com.workguard.orgpolicy.ManagedUserSummary
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun OwnDroidControlScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val orgLock by OrgPolicyLockStore.state.collectAsStateWithLifecycle()
    val keepAlive by KeepAliveGuardian.status.collectAsStateWithLifecycle()
    val activePolicy by PolicyRepository.currentPolicy.collectAsStateWithLifecycle()
    val appLockBridge = OrgBridgeRegistry.appLockBridge
    val doBridge = OrgBridgeRegistry.deviceOwnerBridge
    val appLockStatus by (appLockBridge?.status?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(AppLockStatus()) })
    val privilege by DeviceControlFacade.privilegeState.collectAsStateWithLifecycle()
    val isDeviceOwner = privilege.isDeviceOwner
    val isProfileOwner = privilege.isProfileOwner
    val isPrivilegeActive = privilege.isPrivilegeActive

    var showRecommendedDialog by remember { mutableStateOf(false) }
    var managedUsers by remember { mutableStateOf<List<ManagedUserSummary>>(emptyList()) }
    var newManagedUserName by remember { mutableStateOf("企业托管空间") }
    var isMultiUserBusy by remember { mutableStateOf(false) }

    var cameraDisabled by remember { mutableStateOf(DeviceControlFacade.getCameraDisabled(context)) }
    var screenCaptureDisabled by remember { mutableStateOf(DeviceControlFacade.getScreenCaptureDisabled(context)) }
    var disallowUnknownSources by remember {
        mutableStateOf(DeviceControlFacade.hasUserRestriction(context, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES))
    }
    var disallowUsbTransfer by remember {
        mutableStateOf(DeviceControlFacade.hasUserRestriction(context, UserManager.DISALLOW_USB_FILE_TRANSFER))
    }
    var disallowBluetoothSharing by remember {
        mutableStateOf(DeviceControlFacade.hasUserRestriction(context, UserManager.DISALLOW_BLUETOOTH_SHARING))
    }
    var disallowAddUser by remember {
        mutableStateOf(DeviceControlFacade.hasUserRestriction(context, UserManager.DISALLOW_ADD_USER))
    }

    fun reloadManagedUsers() {
        managedUsers = if (isDeviceOwner) {
            doBridge?.listManagedUsers().orEmpty()
        } else {
            emptyList()
        }
    }

    fun refreshControlSnapshot() {
        cameraDisabled = DeviceControlFacade.getCameraDisabled(context)
        screenCaptureDisabled = DeviceControlFacade.getScreenCaptureDisabled(context)
        disallowUnknownSources = DeviceControlFacade.hasUserRestriction(context, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
        disallowUsbTransfer = DeviceControlFacade.hasUserRestriction(context, UserManager.DISALLOW_USB_FILE_TRANSFER)
        disallowBluetoothSharing = DeviceControlFacade.hasUserRestriction(context, UserManager.DISALLOW_BLUETOOTH_SHARING)
        disallowAddUser = DeviceControlFacade.hasUserRestriction(context, UserManager.DISALLOW_ADD_USER)
        KeepAliveGuardian.refreshStatus(context)
        appLockBridge?.refreshStatus()
        reloadManagedUsers()
    }

    LaunchedEffect(isDeviceOwner, isProfileOwner, orgLock) {
        refreshControlSnapshot()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                DeviceControlFacade.refreshPrivilegeState(context)
                OrgPolicyLockStore.reloadFromDisk()
                refreshControlSnapshot()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun isLocked(key: String): Boolean = orgLock.lockedRestrictions.contains(key)
    fun isRecommended(key: String): Boolean = activePolicy?.recommendedRestrictions?.contains(key) == true

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (activePolicy != null && (activePolicy!!.recommendedRestrictions.isNotEmpty() || activePolicy!!.recommendedSystemOptions.isNotEmpty())) {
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
                                Text("组织推荐系统参数配置 (不锁死)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                            StatusBadge(text = "可选参考", isActive = true)
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "管理员推荐了 ${activePolicy!!.recommendedRestrictions.size} 项限制与 ${activePolicy!!.recommendedSystemOptions.size} 项系统参数。这些项目未被强制锁定，您可以点击查阅、按需选用或在下方单独切换。",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { showRecommendedDialog = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_open_rec_owndroid_config"),
                        ) {
                            Icon(imageVector = Icons.Default.Recommend, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("查看组织推荐配置清单", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("owndroid_header_card"),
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
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .background(GuardianCyan.copy(alpha = 0.2f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(imageVector = Icons.Default.Shield, contentDescription = null, tint = GuardianCyan, modifier = Modifier.size(20.dp))
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text("OwnDroid 设备自主管控中心", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                Text("真实集成 OwnDroid 源码与只读策略锁", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        StatusBadge(
                            text = when {
                                isDeviceOwner -> "Device Owner 生效"
                                isProfileOwner -> "工作资料 PO 生效"
                                else -> "未托管"
                            },
                            isActive = isPrivilegeActive
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "开放完整 OwnDroid 管控面板（含 LockTask Kiosk、Keyguard、密码重置、FRP 与危险功能开关等）；组织策略下发项自动只读锁定且在策略生效期间拦截绕过监管的擦除/移交操作。",
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            val intent = Intent(context, com.bintianqi.owndroid.MainActivity::class.java)
                            context.startActivity(intent)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("btn_open_full_owndroid"),
                        colors = ButtonDefaults.buttonColors(containerColor = GuardianCyan)
                    ) {
                        Icon(imageVector = Icons.Default.OpenInNew, contentDescription = null, tint = Color.Black)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("打开完整 OwnDroid 控制面板 (含策略锁)", fontWeight = FontWeight.Bold, color = Color.Black)
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(context, com.bintianqi.owndroid.MainActivity::class.java).apply {
                                        putExtra("extra_start_destination", "lock_task_mode")
                                    }
                                    context.startActivity(intent)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_owndroid_lock_task")
                            ) {
                                Text("LockTask / Kiosk", fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(context, com.bintianqi.owndroid.MainActivity::class.java).apply {
                                        putExtra("extra_start_destination", "password")
                                    }
                                    context.startActivity(intent)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_owndroid_password")
                            ) {
                                Text("密码与锁屏控制", fontSize = 11.sp)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(context, com.bintianqi.owndroid.MainActivity::class.java).apply {
                                        putExtra("extra_start_destination", "system_options")
                                    }
                                    context.startActivity(intent)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_owndroid_system_options")
                            ) {
                                Text("系统策略开关", fontSize = 11.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(context, com.bintianqi.owndroid.MainActivity::class.java).apply {
                                        putExtra("extra_start_destination", "security_logging")
                                    }
                                    context.startActivity(intent)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_owndroid_security_log")
                            ) {
                                Text("安全审计日志", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // Keep-Alive Hardening Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(imageVector = Icons.Default.BatteryChargingFull, contentDescription = null, tint = GuardianEmerald)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("DO 多层防杀保活守护", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        StatusBadge(
                            text = if (keepAlive.isForegroundGuardianRunning) "守护运行中" else "待启动",
                            isActive = keepAlive.isForegroundGuardianRunning
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "锁定软件包数: ${keepAlive.protectedPackages.size} · 电池白名单: ${if (keepAlive.isBatteryOptimizationExempt) "已豁免" else "未豁免"} · Always-On VPN: ${if (keepAlive.isAlwaysOnVpnActive) "已锁定" else "未锁定"}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                KeepAliveGuardian.startKeepAliveService(context)
                                KeepAliveGuardian.ensureGovernanceCompliance(context)
                                Toast.makeText(context, "已执行 DO 保活加固与心跳校准", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_enforce_keepalive"),
                            colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald)
                        ) {
                            Text("立即保活加固", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        if (!keepAlive.isBatteryOptimizationExempt) {
                            OutlinedButton(
                                onClick = { KeepAliveGuardian.requestBatteryOptimizationExemption(context) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_battery_whitelist")
                            ) {
                                Text("申请电池豁免", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        // Global AppLock Card (shared with OwnDroid AppLock credentials)
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(imageVector = Icons.Default.Lock, contentDescription = null, tint = GuardianCyan)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("全局应用锁 (OwnDroid AppLock)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        StatusBadge(
                            text = if (appLockStatus.isConfigured) "已保护" else "未配置",
                            isActive = appLockStatus.isConfigured
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    val detailText = if (appLockStatus.isConfigured) {
                        val factors = buildList {
                            if (appLockStatus.hasPassword) add("密码")
                            if (appLockStatus.totpEnabled) add("TOTP")
                            if (appLockStatus.biometricsAllowed) add("生物识别")
                        }.joinToString(" + ")
                        "验证方式: $factors · 离开重锁: ${if (appLockStatus.lockWhenLeaving) "开启" else "仅启动"}（覆盖 WorkGuard 全应用）"
                    } else {
                        "统一复用 OwnDroid 应用锁凭据保护整个 WorkGuard 与 OwnDroid 管控面板。"
                    }
                    Text(
                        text = detailText,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val intent = Intent(context, com.bintianqi.owndroid.MainActivity::class.java).apply {
                                    putExtra("extra_start_destination", "app_lock_settings")
                                }
                                context.startActivity(intent)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_open_applock_settings"),
                            colors = ButtonDefaults.buttonColors(containerColor = GuardianCyan)
                        ) {
                            Text(
                                if (appLockStatus.isConfigured) "管理应用锁设置" else "配置全局应用锁",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.Black
                            )
                        }
                        if (appLockStatus.isConfigured) {
                            OutlinedButton(
                                onClick = { AppLockSessionTracker.lockNow(appLockBridge) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_lock_app_now")
                            ) {
                                Text("立即锁定", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        // Multi-User & Work Profile Collaborative Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("owndroid_multiuser_card"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(14.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(imageVector = Icons.Default.Group, contentDescription = null, tint = GuardianCyan)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("多用户与工作资料协同 (OwnDroid)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        StatusBadge(
                            text = if (isDeviceOwner) "${managedUsers.size} 个次级用户" else if (isProfileOwner) "当前在工作资料内" else "需特权",
                            isActive = isPrivilegeActive
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (isProfileOwner && !isDeviceOwner) {
                            "当前处于工作资料 (Profile Owner) 独立命名空间：工作资料内需单独配置 Exclave VPN 及其应用分流/禁包规则，与主用户策略各自独立生效。"
                        } else {
                            "Device Owner 仅直接控制当前主用户空间的应用策略与 VPN 锁网；如需隔离工作资料/多用户，可通过 OwnDroid 创建并托管次级用户或在工作资料内独立配置本应用。"
                        },
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    if (isDeviceOwner && !isLocked(UserManager.DISALLOW_ADD_USER)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = newManagedUserName,
                                onValueChange = { newManagedUserName = it },
                                label = { Text("新建托管用户名称", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    val bridge = doBridge ?: return@Button
                                    scope.launch {
                                        isMultiUserBusy = true
                                        val res = bridge.createManagedUser(newManagedUserName)
                                        isMultiUserBusy = false
                                        res.onSuccess { created ->
                                            Toast.makeText(context, "已创建托管用户 #${created.userId}", Toast.LENGTH_SHORT).show()
                                            reloadManagedUsers()
                                        }.onFailure { err ->
                                            Toast.makeText(context, "创建失败: ${err.message}", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                                enabled = !isMultiUserBusy,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("btn_create_managed_user"),
                                colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald)
                            ) {
                                Text("创建", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    if (isDeviceOwner && managedUsers.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            managedUsers.forEach { u ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                        .padding(8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${u.name} (ID=${u.userId})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            if (u.isRunning) "运行中 · Serial=${u.serialNumber}" else "已停止 · Serial=${u.serialNumber}",
                                            fontSize = 10.sp,
                                            color = if (u.isRunning) GuardianEmerald else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    val op = if (u.isRunning) "stop" else "start"
                                                    val res = withContext(Dispatchers.IO) {
                                                        doBridge?.performManagedUserOperation(u.userId, op, isUserId = true)
                                                    }
                                                    reloadManagedUsers()
                                                    Toast.makeText(
                                                        context,
                                                        if (res?.getOrDefault(false) == true) "操作成功" else "操作失败或系统限制",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text(if (u.isRunning) "停止" else "启动", fontSize = 11.sp)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) {
                                                        doBridge?.performManagedUserOperation(u.userId, "switch", isUserId = true)
                                                    }
                                                    if (res?.getOrDefault(false) != true) {
                                                        Toast.makeText(context, "切换失败", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("切换", fontSize = 11.sp)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) {
                                                        doBridge?.performManagedUserOperation(u.userId, "delete", isUserId = true)
                                                    }
                                                    reloadManagedUsers()
                                                    Toast.makeText(
                                                        context,
                                                        if (res?.getOrDefault(false) == true) "已移除用户 #${u.userId}" else "移除失败",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("删", fontSize = 11.sp, color = GuardianRed)
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(context, com.bintianqi.owndroid.MainActivity::class.java).apply {
                                    putExtra("extra_start_destination", "users")
                                }
                                context.startActivity(intent)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_open_owndroid_users"),
                        ) {
                            Text("OwnDroid 多用户面板", fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(context, com.bintianqi.owndroid.MainActivity::class.java).apply {
                                    putExtra("extra_start_destination", "work_profile")
                                }
                                context.startActivity(intent)
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_open_owndroid_work_profile"),
                        ) {
                            Text("OwnDroid 工作资料", fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        item {
            Text("硬件接口与系统限制开关", fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }

        item {
            val recommended = isRecommended("disallow_camera")
            OwnDroidToggleCard(
                title = "禁用全系统摄像头",
                description = "阻止前/后置相机启动，防止未授权后台偷拍",
                icon = Icons.Default.CameraAlt,
                iconTint = GuardianRed,
                checked = cameraDisabled,
                enabled = isPrivilegeActive,
                lockedByOrg = false,
                recommendedByOrg = recommended,
                testTag = "switch_camera_disabled",
                onCheckedChange = { checked ->
                    if (DeviceControlFacade.setCameraDisabled(context, checked)) {
                        cameraDisabled = checked
                    } else {
                        Toast.makeText(context, "操作失败：需要 Device Owner 特权", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }

        item {
            val recommended = isRecommended("disallow_screen_capture")
            OwnDroidToggleCard(
                title = "防截屏与录屏保护",
                description = "全系统禁止截图与录屏数据导出",
                icon = Icons.Default.Screenshot,
                iconTint = GuardianAmber,
                checked = screenCaptureDisabled,
                enabled = isPrivilegeActive,
                lockedByOrg = false,
                recommendedByOrg = recommended,
                testTag = "switch_screencap_disabled",
                onCheckedChange = { checked ->
                    if (DeviceControlFacade.setScreenCaptureDisabled(context, checked)) {
                        screenCaptureDisabled = checked
                    } else {
                        Toast.makeText(context, "操作失败：需要 Device Owner 特权", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }

        item {
            val locked = isLocked(UserManager.DISALLOW_USB_FILE_TRANSFER)
            val recommended = isRecommended(UserManager.DISALLOW_USB_FILE_TRANSFER)
            OwnDroidToggleCard(
                title = "USB 物理数据传输防护",
                description = "仅允许充电，阻断 MTP/PTP 文件导出通道",
                icon = Icons.Default.Usb,
                iconTint = GuardianCyan,
                checked = disallowUsbTransfer || locked,
                enabled = isPrivilegeActive && !locked,
                lockedByOrg = locked,
                recommendedByOrg = recommended,
                testTag = "switch_usb_transfer",
                onCheckedChange = { checked ->
                    if (DeviceControlFacade.setUserRestriction(context, UserManager.DISALLOW_USB_FILE_TRANSFER, checked)) {
                        disallowUsbTransfer = checked
                    }
                }
            )
        }

        item {
            val locked = isLocked(UserManager.DISALLOW_BLUETOOTH_SHARING)
            val recommended = isRecommended(UserManager.DISALLOW_BLUETOOTH_SHARING)
            OwnDroidToggleCard(
                title = "阻断蓝牙文件外发与共享",
                description = "禁止通过蓝牙旁路导出文件",
                icon = Icons.Default.BluetoothDisabled,
                iconTint = MaterialTheme.colorScheme.secondary,
                checked = disallowBluetoothSharing || locked,
                enabled = isPrivilegeActive && !locked,
                lockedByOrg = locked,
                recommendedByOrg = recommended,
                testTag = "switch_bluetooth_share",
                onCheckedChange = { checked ->
                    if (DeviceControlFacade.setUserRestriction(context, UserManager.DISALLOW_BLUETOOTH_SHARING, checked)) {
                        disallowBluetoothSharing = checked
                    }
                }
            )
        }

        item {
            val locked = isLocked(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
            val recommended = isRecommended(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
            OwnDroidToggleCard(
                title = "禁止系统未知来源侧载",
                description = "第三方常规安装器将被拦截；合规内部包可通过 InstallerX DO 通道部署",
                icon = Icons.Default.InstallMobile,
                iconTint = GuardianEmerald,
                checked = disallowUnknownSources || locked,
                enabled = isPrivilegeActive && !locked,
                lockedByOrg = locked,
                recommendedByOrg = recommended,
                testTag = "switch_unknown_sources",
                onCheckedChange = { checked ->
                    if (DeviceControlFacade.setUserRestriction(context, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, checked)) {
                        disallowUnknownSources = checked
                    }
                }
            )
        }

        item {
            val locked = isLocked(UserManager.DISALLOW_ADD_USER)
            val recommended = isRecommended(UserManager.DISALLOW_ADD_USER)
            OwnDroidToggleCard(
                title = "禁止创建次级多用户与分身",
                description = "防止通过访客空间或双开绕过设备策略",
                icon = Icons.Default.Block,
                iconTint = GuardianAmber,
                checked = disallowAddUser || locked,
                enabled = isPrivilegeActive && !locked,
                lockedByOrg = locked,
                recommendedByOrg = recommended,
                testTag = "switch_add_user",
                onCheckedChange = { checked ->
                    if (DeviceControlFacade.setUserRestriction(context, UserManager.DISALLOW_ADD_USER, checked)) {
                        disallowAddUser = checked
                    }
                }
            )
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Security, contentDescription = null, tint = GuardianEmerald)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("OwnDroid 源码集成安全隔离声明", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "• 已开放完整 OwnDroid 管理能力（含 LockTask、Keyguard、ResetPassword/Token、FRP、WipeData 等；可在 OwnDroid「设置 → 选项 → 显示危险功能」按需显隐）；\n" +
                               "• 组织同步下发的策略限制与系统开关在 OwnDroid 原生界面呈现只读锁态，不可篡改；激活组织策略期间自动拦截会绕过监管的擦除/移交；\n" +
                               "• 可在「设备解绑与应用清算」界面随时主动安全退出。",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showRecommendedDialog && activePolicy != null) {
        RecommendedConfigDialog(
            policy = activePolicy!!,
            onDismiss = {
                showRecommendedDialog = false
                refreshControlSnapshot()
            }
        )
    }
}

@Composable
fun OwnDroidToggleCard(
    title: String,
    description: String,
    icon: ImageVector,
    iconTint: Color,
    checked: Boolean,
    enabled: Boolean,
    lockedByOrg: Boolean,
    recommendedByOrg: Boolean = false,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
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
                    .size(38.dp)
                    .background(iconTint.copy(alpha = 0.15f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = title, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    if (lockedByOrg) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(imageVector = Icons.Default.Lock, contentDescription = "组织策略锁定", tint = GuardianAmber, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("组织锁定", fontSize = 10.sp, color = GuardianAmber, fontWeight = FontWeight.Bold)
                    } else if (recommendedByOrg) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(imageVector = Icons.Default.Recommend, contentDescription = "组织推荐项", tint = GuardianCyan, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("组织推荐项", fontSize = 10.sp, color = GuardianCyan, fontWeight = FontWeight.Bold)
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

            Spacer(modifier = Modifier.width(8.dp))

            Switch(
                checked = checked,
                enabled = enabled,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.testTag(testTag),
                colors = SwitchDefaults.colors(
                    checkedThumbColor = GuardianEmerald,
                    checkedTrackColor = GuardianEmerald.copy(alpha = 0.5f)
                )
            )
        }
    }
}
