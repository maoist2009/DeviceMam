package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.example.policy.PolicyImpactReport
import com.example.ui.theme.GuardianAmber
import com.example.ui.theme.GuardianCyan
import com.example.ui.theme.GuardianEmerald
import com.example.ui.theme.GuardianRed

@Composable
fun PolicyConsentDialog(
    report: PolicyImpactReport,
    onDismiss: () -> Unit,
    onConfirmApply: (consentRemoteWipe: Boolean) -> Unit,
    onRejectAndRemediate: (() -> Unit)? = null,
) {
    var acknowledgedTerms by remember(report) { mutableStateOf(false) }
    var showTechnicalDetails by remember(report) { mutableStateOf(false) }

    val accent = when {
        report.hasPrivilegeEscalation -> GuardianRed
        report.isFirstTrustEnrollment -> GuardianAmber
        else -> GuardianEmerald
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (report.hasPrivilegeEscalation) Icons.Default.Warning else Icons.Default.Security,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        report.hasPrivilegeEscalation -> "新策略申请变更权限 · 请确认"
                        report.isFirstTrustEnrollment -> "首次接受企业管理 · 请确认权限"
                        else -> "企业配置确认"
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = if (report.isFirstTrustEnrollment) {
                        "您将把本设备接入「${report.policy.orgName}」（v${report.policy.version}）进行工作管理。以后只要权限不变，常规规则调整将自动静默生效。"
                    } else {
                        "「${report.policy.orgName}」（v${report.policy.version}）这次更新新增或调整了重要管理权限，因此需要您再次确认。"
                    },
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                if (report.hasPrivilegeEscalation) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GuardianRed.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "本次新增或变更的权限：",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = GuardianRed,
                        )
                        report.escalationReasons.forEach { reason ->
                            Text("• $reason", fontSize = 11.sp, lineHeight = 16.sp, color = GuardianRed)
                        }
                        Text(
                            text = "安全自由保障：如果您不认可管理员突然追加的新权限，可直接拒绝本次更新，并按原约定通过 Downer 安全退出托管。",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("生效后管理员将拥有以下权限：", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    report.disclosures.forEach { line ->
                        Text("• $line", fontSize = 11.sp, lineHeight = 16.sp)
                    }
                }

                if (report.policy.allowRemoteWipe) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(GuardianAmber.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                            .padding(10.dp)
                            .testTag("box_mandatory_remote_wipe_notice"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = GuardianAmber,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "不可阻断条款：本策略授予管理员加密定向远程清除与停管权（含设备遗失、被收走或异常失联情形），接受管理期间无法在本地单方面拦截该指令。",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = acknowledgedTerms,
                        onCheckedChange = { acknowledgedTerms = it },
                        colors = CheckboxDefaults.colors(checkedColor = GuardianEmerald),
                        modifier = Modifier.testTag("chk_consent_acknowledge_terms"),
                    )
                    Text(
                        text = "我已了解上述管理权限与退出清理规则，并信任该「${report.policy.orgName}」管理员（接受期间本机防伪指纹将自动锁定）。",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(top = 8.dp, end = 6.dp),
                    )
                }

                if (report.technicalDetails.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                            .clickable { showTechnicalDetails = !showTechnicalDetails }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "查看技术参数与密钥指纹（给专业人员核对）",
                            fontSize = 11.sp,
                            color = GuardianCyan,
                        )
                        Icon(
                            imageVector = if (showTechnicalDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = "展开或收起技术详情",
                            tint = GuardianCyan,
                        )
                    }

                    AnimatedVisibility(visible = showTechnicalDetails) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            report.technicalDetails.forEach { detail ->
                                Text(
                                    text = detail,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmApply(report.policy.allowRemoteWipe) },
                enabled = acknowledgedTerms,
                colors = ButtonDefaults.buttonColors(containerColor = accent),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("btn_confirm_policy_consent"),
            ) {
                Text("同意并应用", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (report.hasPrivilegeEscalation && onRejectAndRemediate != null) {
                    OutlinedButton(
                        onClick = onRejectAndRemediate,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text("拒绝并去退管", color = GuardianRed, fontSize = 12.sp)
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("btn_cancel_policy_consent"),
                ) {
                    Text("取消")
                }
            }
        },
    )
}
