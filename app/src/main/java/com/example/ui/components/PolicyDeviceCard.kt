package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Screenshot
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import com.example.admin.DeviceControlFacade
import com.example.policy.DeviceIdentityManager
import com.example.policy.DeviceIdentitySnapshot
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald

@Composable
fun PolicyDeviceIdentityCard(
    context: Context,
    identity: DeviceIdentitySnapshot,
    trustedAdminPubKey: String?,
    currentPolicyVersion: Long,
    onOpenAcceptanceReceipt: (() -> Unit)? = null,
) {
    var targetAdminPubKey by remember(trustedAdminPubKey) {
        mutableStateOf(trustedAdminPubKey.orEmpty())
    }
    var exportedCardPreview by remember { mutableStateOf<String?>(null) }
    val isLocked = identity.isLockedByManagement || !trustedAdminPubKey.isNullOrBlank()
    val hwTierLabel = when (identity.hardwareSecurityLevel) {
        DeviceIdentityManager.HW_LEVEL_STRONGBOX -> "StrongBox 安全芯片绑定"
        DeviceIdentityManager.HW_LEVEL_TEE -> "TEE 可信执行环境绑定"
        DeviceIdentityManager.HW_LEVEL_SOFTWARE -> "KeyStore 密钥绑定"
        else -> "加盐单向指纹绑定"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(imageVector = Icons.Default.Fingerprint, contentDescription = null, tint = GuardianCyan, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("设备防伪指纹与零知识凭证", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                if (isLocked) {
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
            }

            Text(
                text = "本机使用独立密钥 + 随机盐对设备特征做不可逆摘要（$hwTierLabel），并仅用管理员公钥 ECIES 加密封装：既能防止批量伪造刷屏，又能确保管理员与中转服务器均无法反向还原设备敏感信息。",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text(
                text = "设备公钥指纹：${identity.deviceFingerprint.take(35)}...\n防刷屏加盐指纹：${identity.saltedHwFingerprint.take(35)}...",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                color = GuardianCyan,
                modifier = Modifier.testTag("txt_device_identity_fingerprint"),
            )

            if (isLocked) {
                Text(
                    text = "受控保护：接受管控期间本机指纹与密钥已锁定不可修改，仅在退出托管（Downer）后自动重置。",
                    fontSize = 10.sp,
                    color = GuardianAmber,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.testTag("txt_device_identity_locked_hint"),
                )
            }

            if (trustedAdminPubKey.isNullOrBlank()) {
                OutlinedTextField(
                    value = targetAdminPubKey,
                    onValueChange = { targetAdminPubKey = it },
                    label = { Text("目标管理员公钥 (Base64 SPKI，已受控时自动填充)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("input_target_admin_pubkey_for_device"),
                )
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val effectiveKey = trustedAdminPubKey?.takeIf { it.isNotBlank() } ?: targetAdminPubKey.trim()
                        if (effectiveKey.isBlank()) {
                            Toast.makeText(context, "请先同步策略或粘贴管理员公钥", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        DeviceIdentityManager.exportArmoredSealedEnrollment(
                            context = context,
                            adminPublicKeyBase64 = effectiveKey,
                            policyVersion = currentPolicyVersion,
                            isDeviceOwner = DeviceControlFacade.isPrivilegeActive(context),
                        ).onSuccess { armored ->
                            exportedCardPreview = armored
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("WorkGuard Sealed Device", armored))
                            Toast.makeText(context, "已生成并复制 ECIES 加密设备凭证（仅管理员可解开）", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            Toast.makeText(context, "管理员公钥格式错误: ${err.message}", Toast.LENGTH_LONG).show()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("btn_export_sealed_device_card"),
                    colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
                ) {
                    Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text("复制加密设备卡", fontSize = 11.sp)
                }

                if (isLocked && onOpenAcceptanceReceipt != null) {
                    OutlinedButton(
                        onClick = onOpenAcceptanceReceipt,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("btn_open_receipt_from_device_card"),
                    ) {
                        Icon(imageVector = Icons.Default.Screenshot, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                        Text("核验截图页", fontSize = 11.sp)
                    }
                } else {
                    OutlinedButton(
                        onClick = {
                            DeviceIdentityManager.rotateIdentity(context)
                            exportedCardPreview = null
                            Toast.makeText(context, "已轮换设备 ID、加盐指纹与硬件密钥", Toast.LENGTH_SHORT).show()
                        },
                        enabled = !isLocked,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("btn_rotate_device_identity"),
                    ) {
                        Icon(imageVector = Icons.Default.LockReset, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                        Text("轮换设备指纹", fontSize = 11.sp)
                    }
                }
            }

            if (!exportedCardPreview.isNullOrBlank()) {
                Text(
                    text = exportedCardPreview!!,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    color = GuardianCyan,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                )
            }
        }
    }
}
