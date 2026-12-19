package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.admin.DeviceControlFacade
import com.example.policy.DeviceIdentityManager
import com.example.policy.DeviceIdentitySnapshot
import com.example.policy.PolicyProtocol
import com.example.policy.PolicySyncRuntimeState
import com.example.policy.SecurityPolicy
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.workguard.orgpolicy.OrgPolicyLockStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * High-contrast, screenshot-friendly acceptance receipt page for serverless deployments.
 * Users can capture a screenshot and send it directly to their administrator over chat/email
 * to prove consent, active lock state, and immutable device identity.
 */
@Composable
fun PolicyAcceptanceReceiptDialog(
    context: Context,
    policy: SecurityPolicy,
    syncState: PolicySyncRuntimeState,
    identity: DeviceIdentitySnapshot,
    trustedAdminPubKey: String?,
    onDismiss: () -> Unit,
) {
    val isDo = DeviceControlFacade.isPrivilegeActive(context)
    val orgLock = OrgPolicyLockStore.reloadFromDisk()
    val acceptedEpoch = syncState.acceptedAtEpochMs.takeIf { it > 0L } ?: policy.issuedAt
    val acceptedTimeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(acceptedEpoch))
    val resolvedSyncUrl = PolicyProtocol.normalizeBaseUrl(policy.policySyncBaseUrl)
    val receiptCode = DeviceIdentityManager.computeAcceptanceReceiptCode(
        adminFingerprint = policy.adminFingerprint,
        policyVersion = policy.version,
        deviceFingerprint = identity.deviceFingerprint,
        saltedHwFingerprint = identity.saltedHwFingerprint,
        acceptedAtEpochMs = acceptedEpoch,
    )
    val hwTierLabel = when (identity.hardwareSecurityLevel) {
        DeviceIdentityManager.HW_LEVEL_STRONGBOX -> "StrongBox 安全芯片硬件绑定"
        DeviceIdentityManager.HW_LEVEL_TEE -> "TEE 可信执行环境硬件绑定"
        DeviceIdentityManager.HW_LEVEL_SOFTWARE -> "KeyStore 软件密钥绑定"
        else -> "加密加盐身份绑定"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .testTag("dialog_acceptance_receipt"),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "接受管控确认凭证（可直接截图发送）",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = GuardianCyan,
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("btn_close_receipt_dialog"),
                    ) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "关闭凭证页")
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.5.dp, GuardianEmerald.copy(alpha = 0.65f)),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            GuardianEmerald.copy(alpha = 0.16f),
                                            MaterialTheme.colorScheme.surface,
                                        )
                                    )
                                )
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .background(GuardianEmerald.copy(alpha = 0.2f), CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.VerifiedUser,
                                            contentDescription = null,
                                            tint = GuardianEmerald,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = "已接受企业安全管控",
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 17.sp,
                                            color = GuardianEmerald,
                                        )
                                        Text(
                                            text = "${policy.orgName} · 策略 v${policy.version}",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                StatusBadge(
                                    text = if (isDo) "DO 已激活" else "策略已锁",
                                    isActive = true,
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.background, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column {
                                        Text("确认核验码", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(
                                            text = receiptCode,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = GuardianCyan,
                                            modifier = Modifier.testTag("txt_receipt_verification_code"),
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("确认时间", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(
                                            text = acceptedTimeStr,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            Text("已授权条款清单", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = GuardianCyan)
                            ReceiptRow(
                                label = "管理者密钥指纹",
                                value = "${policy.adminFingerprint.take(26)}...",
                                monospace = true,
                            )
                            ReceiptRow(
                                label = "联网自动更新权限",
                                value = if (resolvedSyncUrl.isNotBlank()) {
                                    "已允许（配置内置地址：$resolvedSyncUrl）"
                                } else {
                                    "未开启（纯离线配置，仅手工更新）"
                                },
                            )
                            ReceiptRow(
                                label = "管理员远程清除权",
                                value = if (policy.allowRemoteWipe) {
                                    "已授权（不可本地阻断，支持加密定向指令清除/停管）"
                                } else {
                                    "未开启"
                                },
                            )
                            ReceiptRow(
                                label = "退出管理清理方式",
                                value = if (policy.exitWipeSideloaded) "卸载非官方商店侧载应用" else "免卸载退出（保留个人与侧载应用）",
                            )
                            ReceiptRow(
                                label = "锁定范围概况",
                                value = "系统限制 ${orgLock.lockedRestrictions.size} 项 · 应用管控 ${orgLock.lockedPackagePolicies.size} 个 · Always-On VPN ${if (policy.enforceAlwaysOnVpn) "已锁" else "可选"}",
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(imageVector = Icons.Default.Fingerprint, contentDescription = null, tint = GuardianCyan, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("防伪设备身份指纹", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .background(GuardianAmber.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Icon(imageVector = Icons.Default.Lock, contentDescription = null, tint = GuardianAmber, modifier = Modifier.size(11.dp))
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text("受控已锁定", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = GuardianAmber)
                                }
                            }

                            ReceiptRow(label = "安全硬件等级", value = hwTierLabel)
                            ReceiptRow(label = "设备匿名 ID", value = identity.deviceId, monospace = true)
                            ReceiptRow(label = "设备公钥指纹", value = "${identity.deviceFingerprint.take(35)}...", monospace = true)
                            ReceiptRow(
                                label = "不可逆加盐硬件指纹",
                                value = if (identity.saltedHwFingerprint.isNotBlank()) {
                                    "${identity.saltedHwFingerprint.take(35)}..."
                                } else {
                                    "生成中"
                                },
                                monospace = true,
                            )
                            Text(
                                text = "隐私说明：硬件指纹经随机盐单向哈希并与设备公钥及芯片密钥绑定，管理员可用于防刷屏核验但无法反向还原任何硬件信息。",
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            val summaryText = buildString {
                                appendLine("【WorkGuard 接受管控确认凭证】")
                                appendLine("组织：${policy.orgName} (v${policy.version})")
                                appendLine("核验码：$receiptCode")
                                appendLine("确认时间：$acceptedTimeStr")
                                appendLine("Device Owner：${if (isDo) "已激活" else "未激活"}")
                                appendLine("管理员指纹：${policy.adminFingerprint}")
                                appendLine("联网更新源：${resolvedSyncUrl.ifBlank { "离线纯手工" }}")
                                appendLine("远程清除授权：${policy.allowRemoteWipe}")
                                appendLine("退出清理规则：${if (policy.exitWipeSideloaded) "卸载侧载" else "免卸载保留"}")
                                appendLine("设备 ID：${identity.deviceId}")
                                appendLine("安全级别：$hwTierLabel")
                                appendLine("加盐指纹：${identity.saltedHwFingerprint}")
                            }
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("WorkGuard Receipt", summaryText))
                            Toast.makeText(context, "已复制文字确认凭证，可直接粘贴发送给管理员", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_copy_receipt_text"),
                    ) {
                        Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("复制文字凭证", fontSize = 12.sp)
                    }

                    Button(
                        onClick = {
                            val pub = trustedAdminPubKey?.takeIf { it.isNotBlank() }
                            if (pub == null) {
                                Toast.makeText(context, "暂无受信任管理员公钥，请先截屏发送本页", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            DeviceIdentityManager.exportArmoredSealedEnrollment(
                                context = context,
                                adminPublicKeyBase64 = pub,
                                policyVersion = policy.version,
                                isDeviceOwner = isDo,
                            ).onSuccess { armored ->
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("WorkGuard Sealed Device", armored))
                                Toast.makeText(context, "已复制加密设备登记卡（管理员可用后台解密）", Toast.LENGTH_SHORT).show()
                            }.onFailure { err ->
                                Toast.makeText(context, "生成失败: ${err.message}", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("btn_copy_sealed_card_from_receipt"),
                        colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
                    ) {
                        Icon(imageVector = Icons.Default.Shield, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("复制加密设备卡", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReceiptRow(
    label: String,
    value: String,
    monospace: Boolean = false,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = value,
            fontSize = if (monospace) 10.sp else 12.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.Medium,
            lineHeight = 16.sp,
        )
    }
}
