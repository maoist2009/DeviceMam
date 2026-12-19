package com.example.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
import com.example.ui.components.StatusBadge
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed
import com.workguard.orgpolicy.OrgPolicyLockStore

@Composable
fun AppInstallerScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val orgLock by OrgPolicyLockStore.state.collectAsStateWithLifecycle()
    val privilege by DeviceControlFacade.privilegeState.collectAsStateWithLifecycle()
    val isDo = privilege.isDeviceOwner

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                DeviceControlFacade.refreshPrivilegeState(context)
                OrgPolicyLockStore.reloadFromDisk()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pickApkLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val intent = Intent(context, com.rosan.installer.ui.activity.InstallerActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(intent)
            }.onFailure { err ->
                Toast.makeText(context, "无法拉起 InstallerX: ${err.message}", Toast.LENGTH_LONG).show()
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
                            Icon(imageVector = Icons.Default.InstallMobile, contentDescription = null, tint = GuardianEmerald)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("InstallerX 特权部署引擎", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        StatusBadge(
                            text = if (isDo) "DO 直通模式" else "标准模式",
                            isActive = isDo
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = if (isDo) {
                            "已连接 OwnDroid Device Owner PackageInstaller 通道。支持直接静默部署企业签名 APK / APKS / APKM / XAPK 包，绕过 OEM 侧载限制并自动纳入 Downer 退出清算追踪。"
                        } else {
                            "尚未激活 Device Owner，可改用 Shizuku / Root / 标准系统安装器模式部署；激活 DO 后可实现零弹窗合规直装。"
                        },
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Button(
                        onClick = {
                            if (orgLock.activePolicyId.isNotBlank() && !orgLock.allowThirdPartySideload) {
                                Toast.makeText(context, "当前组织策略已全局禁止第三方包安装", Toast.LENGTH_LONG).show()
                                return@Button
                            }
                            pickApkLauncher.launch(
                                arrayOf(
                                    "application/vnd.android.package-archive",
                                    "application/zip",
                                    "application/octet-stream",
                                    "*/*"
                                )
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("btn_pick_apk_installerx"),
                        colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald)
                    ) {
                        Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("选择 APK / APKS / XAPK 并通过 InstallerX 安装", fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(context, com.rosan.installer.ui.activity.SettingsActivity::class.java))
                            }.onFailure { err ->
                                Toast.makeText(context, "无法打开 InstallerX 设置: ${err.message}", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("btn_open_installerx_settings")
                    ) {
                        Icon(imageVector = Icons.Default.Settings, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                        Text("打开完整 InstallerX 配置界面")
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(imageVector = Icons.Default.OpenInNew, contentDescription = null)
                    }
                }
            }
        }

        // Org Sideload Policy Status Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Lock, contentDescription = null, tint = GuardianAmber)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("组织安装策略约束", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "• 允许授权侧载: ${if (orgLock.allowThirdPartySideload) "允许 (安装记录将进 Downer 清单)" else "禁止 (已全面阻断)"}",
                        fontSize = 12.sp,
                        color = if (orgLock.allowThirdPartySideload) GuardianEmerald else GuardianRed
                    )
                    Text(
                        text = "• 组织黑名单封锁包数: ${orgLock.blockedInstallPackages.size} 个",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "• 已追踪待清算侧载应用: ${orgLock.sideloadedPackages.size} 款",
                        fontSize = 12.sp,
                        color = GuardianCyan
                    )
                }
            }
        }

        item {
            Text(
                text = "已部署侧载包追踪列表 (Downer 退出时将自动清算)",
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
        }

        if (orgLock.sideloadedPackages.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "暂无经 InstallerX DO 通道部署的第三方安装包记录",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(orgLock.sideloadedPackages.toList()) { pkg ->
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
                        Text(pkg, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text("Downer 受控", fontSize = 10.sp, color = GuardianAmber, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
