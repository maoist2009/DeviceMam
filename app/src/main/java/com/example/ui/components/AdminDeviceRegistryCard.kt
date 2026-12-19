package com.example.ui.components

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import com.example.admin.AdminPolicyManager
import com.example.policy.EnrolledDeviceRecord
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed

@Composable
fun AdminDeviceRegistryCard(
    context: Context,
    devices: List<EnrolledDeviceRecord>,
    onDevicesChanged: (List<EnrolledDeviceRecord>) -> Unit,
) {
    var sealedInput by remember { mutableStateOf("") }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = Icons.Default.Devices, contentDescription = null, tint = GuardianCyan, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("零知识受管设备列表与 ECIES 远程定向清除", fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }

            Text(
                text = "粘贴设备发送的「WORKGUARD SEALED DEVICE」加密凭证（或 POST /post/report 密文），用本管理员私钥解密出 deviceId。签发策略时可勾选特定设备注入 ECIES 密文定向清除指令，传输层无法窥探目标。",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            OutlinedTextField(
                value = sealedInput,
                onValueChange = { sealedInput = it },
                label = { Text("粘贴加密设备凭证 (BEGIN WORKGUARD SEALED DEVICE)") },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp)
                    .testTag("input_admin_sealed_device"),
            )

            Button(
                onClick = {
                    if (sealedInput.isBlank()) {
                        Toast.makeText(context, "请粘贴加密设备凭证", Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    AdminPolicyManager.decryptDeviceEnrollment(sealedInput).onSuccess { record ->
                        val updated = devices.filterNot { it.deviceId == record.deviceId } + record
                        onDevicesChanged(updated)
                        sealedInput = ""
                        Toast.makeText(context, "已解密登记设备：${record.deviceAlias}", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(context, "解密失败: ${err.message}", Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("btn_admin_decrypt_device"),
                colors = ButtonDefaults.buttonColors(containerColor = GuardianEmerald),
            ) {
                Icon(imageVector = Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                Text("用管理员私钥解密并登记设备", fontSize = 12.sp)
            }

            if (devices.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                devices.forEach { dev ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(dev.deviceAlias, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                Text(
                                    text = "ID: ${dev.deviceId}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = GuardianCyan,
                                )
                                Text(
                                    text = "安全芯片: ${dev.hardwareSecurityLevel} · ${if (dev.hardwareBindingVerified) "硬件绑定已验签" else "软件身份凭证"}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (dev.hardwareBindingVerified) GuardianEmerald else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (dev.saltedHwFingerprint.isNotBlank()) {
                                    Text(
                                        text = "防刷屏加盐指纹(不可逆): ${dev.saltedHwFingerprint.take(26)}...",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 9.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    onDevicesChanged(devices.filterNot { it.deviceId == dev.deviceId })
                                },
                            ) {
                                Icon(imageVector = Icons.Default.DeleteForever, contentDescription = "移除设备", tint = GuardianRed)
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                            Checkbox(
                                checked = dev.markedForRemoteWipe,
                                onCheckedChange = { checked ->
                                    onDevicesChanged(devices.map { if (it.deviceId == dev.deviceId) it.copy(markedForRemoteWipe = checked) else it })
                                },
                                colors = CheckboxDefaults.colors(checkedColor = GuardianRed),
                                modifier = Modifier.testTag("chk_wipe_device_${dev.deviceId}"),
                            )
                            Text("在下次签发策略中下发加密定向远程清除指令", fontSize = 11.sp, color = if (dev.markedForRemoteWipe) GuardianRed else MaterialTheme.colorScheme.onSurface)
                        }

                        if (dev.markedForRemoteWipe) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                                Checkbox(
                                    checked = dev.wipeSideloadedOnCommand,
                                    onCheckedChange = { wipe ->
                                        onDevicesChanged(devices.map { if (it.deviceId == dev.deviceId) it.copy(wipeSideloadedOnCommand = wipe) else it })
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = GuardianRed),
                                )
                                Text("执行定向清除时同时卸载非官方商店侧载应用", fontSize = 11.sp)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                                Checkbox(
                                    checked = dev.keepDeviceOwnerOnCommand,
                                    onCheckedChange = { keepDo ->
                                        onDevicesChanged(devices.map { if (it.deviceId == dev.deviceId) it.copy(keepDeviceOwnerOnCommand = keepDo) else it })
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = GuardianCyan),
                                    modifier = Modifier.testTag("chk_keep_do_device_${dev.deviceId}"),
                                )
                                Text("停管清除后保留 Device Owner / DA 激活权限（免重激活 DO）", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
