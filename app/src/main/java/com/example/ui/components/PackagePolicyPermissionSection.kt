package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianRed
import com.workguard.orgpolicy.OrgAppTrafficMode
import com.workguard.orgpolicy.OrgPackagePolicy
import com.workguard.orgpolicy.OrgPolicyLockStore

internal val COMMON_DANGEROUS_PERMISSIONS = listOf(
    "通知" to "android.permission.POST_NOTIFICATIONS",
    "相机" to "android.permission.CAMERA",
    "麦克风" to "android.permission.RECORD_AUDIO",
    "精确定位" to "android.permission.ACCESS_FINE_LOCATION",
    "后台定位" to "android.permission.ACCESS_BACKGROUND_LOCATION",
    "通讯录" to "android.permission.READ_CONTACTS",
    "电话状态" to "android.permission.READ_PHONE_STATE",
)

internal fun permissionShortLabel(permission: String): String =
    COMMON_DANGEROUS_PERMISSIONS.firstOrNull { it.second == permission }?.first
        ?: permission.substringAfterLast('.')

internal fun trafficModeDisplayLabel(mode: OrgAppTrafficMode): String = when (mode) {
    OrgAppTrafficMode.NONE -> "不干预"
    OrgAppTrafficMode.VPN_PROXY -> "VPN 必代理"
    OrgAppTrafficMode.VPN_BYPASS -> "VPN 绕过直连"
    OrgAppTrafficMode.ROUTE_PROXY -> "UID 置顶代理"
    OrgAppTrafficMode.ROUTE_DIRECT -> "UID 置顶直连"
    OrgAppTrafficMode.ROUTE_BLOCK -> "UID 置顶阻断"
}

@Composable
internal fun PackagePermissionGrantsSection(
    packageName: String,
    isEnforcedTier: Boolean,
    permissionGrants: Map<String, Int>,
    enforcedPermissionGrants: Map<String, Int>,
    onPermissionGrantsChanged: (Map<String, Int>) -> Unit,
) {
    var customPermInput by remember(packageName, isEnforcedTier) { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = if (isEnforcedTier) {
                "🛡️ 运行时权限强制锁死 (OwnDroid / DPM Permission Grants)"
            } else {
                "💡 运行时权限推荐模板 (不自动强改 · 供员工自愿应用)"
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (isEnforcedTier) GuardianAmber else GuardianCyan,
        )
        Text(
            text = if (isEnforcedTier) {
                "选定的权限将由 Device Owner 强制授权/拒绝/重设默认，且在 OwnDroid 权限管理页只读锁定。"
            } else {
                "未锁死权限仅放入推荐配置；若「🛡️ 强制基线」已锁定同名权限，此推荐项将被自动覆盖忽略。"
            },
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            COMMON_DANGEROUS_PERMISSIONS.forEach { (label, perm) ->
                val active = permissionGrants.containsKey(perm)
                FilterChip(
                    selected = active,
                    onClick = {
                        val next = permissionGrants.toMutableMap()
                        if (active) {
                            next.remove(perm)
                        } else {
                            next[perm] = OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED
                        }
                        onPermissionGrantsChanged(next)
                    },
                    label = { Text("+ $label", fontSize = 10.sp) },
                    modifier = Modifier.heightIn(min = 40.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(
                value = customPermInput,
                onValueChange = { customPermInput = it },
                placeholder = { Text("自定义权限，如 android.permission.CAMERA", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    val clean = customPermInput.trim()
                    if (clean.isEmpty()) return@Button
                    val normalized = if ('.' in clean) clean else "android.permission.$clean"
                    val next = permissionGrants.toMutableMap()
                    next.putIfAbsent(normalized, OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED)
                    onPermissionGrantsChanged(next)
                    customPermInput = ""
                },
                modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isEnforcedTier) GuardianAmber else GuardianCyan,
                ),
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "添加权限管控",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.background,
                )
            }
        }

        permissionGrants.entries.forEach { (perm, state) ->
            val shadowedState = if (!isEnforcedTier) enforcedPermissionGrants[perm] else null
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = permissionShortLabel(perm),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = perm,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = GuardianCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = {
                            onPermissionGrantsChanged(permissionGrants - perm)
                        },
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "移除该权限规则",
                            tint = GuardianRed,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
                if (shadowedState != null) {
                    val enforcedLabel = when (shadowedState) {
                        OrgPolicyLockStore.PERMISSION_GRANT_STATE_GRANTED -> "强制自动授权"
                        OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED -> "强制始终拒绝"
                        else -> "强制系统默认"
                    }
                    Text(
                        text = "⚠️ 已被「🛡️ 强制基线」设为【$enforcedLabel】，此推荐项不会生效",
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
                    val options = listOf(
                        "默认(0)" to OrgPolicyLockStore.PERMISSION_GRANT_STATE_DEFAULT,
                        (if (isEnforcedTier) "🛡️ 强制授权(1)" else "💡 建议授权(1)") to OrgPolicyLockStore.PERMISSION_GRANT_STATE_GRANTED,
                        (if (isEnforcedTier) "🛡️ 强制拒绝(2)" else "💡 建议拒绝(2)") to OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED,
                    )
                    options.forEach { (title, valInt) ->
                        FilterChip(
                            selected = state == valInt,
                            onClick = {
                                val next = permissionGrants.toMutableMap()
                                next[perm] = valInt
                                onPermissionGrantsChanged(next)
                            },
                            label = { Text(title, fontSize = 10.sp) },
                            modifier = Modifier.heightIn(min = 40.dp),
                        )
                    }
                }
            }
        }
    }
}

internal fun summarizeTierCompact(policy: OrgPackagePolicy?): String {
    if (policy == null) return ""
    return buildList {
        if (policy.suspend == true) add("挂起")
        if (policy.suspend == false) add("解挂")
        if (policy.hide == true) add("隐藏")
        if (policy.hide == false) add("显标")
        if (policy.blockNetworkOnDisableFail) add("失败断网")
        if (policy.blockUninstall == true) add("禁卸载")
        if (policy.disableUserControl == true) add("禁强停")
        if (policy.disableMeteredData == true) add("禁流量")
        if (policy.keepAfterUninstall == true) add("留数据")
        if (policy.blockInstall) add("禁安装")
        if (policy.protectKeepAlive) add("保活保护")
        if (policy.permissionGrants.isNotEmpty()) add("权限${policy.permissionGrants.size}")
        if (policy.trafficMode != OrgAppTrafficMode.NONE) add(trafficModeDisplayLabel(policy.trafficMode))
    }.ifEmpty { listOf("不干预") }.joinToString("·")
}
