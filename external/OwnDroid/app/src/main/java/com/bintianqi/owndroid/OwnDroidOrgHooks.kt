package com.bintianqi.owndroid

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bintianqi.owndroid.feature.applications.AppDetailsUiState
import com.bintianqi.owndroid.feature.system.SystemOptionsStatus
import com.bintianqi.owndroid.feature.system.globalSettings
import com.bintianqi.owndroid.feature.system.secureSettings
import com.bintianqi.owndroid.utils.PrivilegeStatus
import com.workguard.orgpolicy.OrgAppTrafficMode
import com.workguard.orgpolicy.OrgLockState
import com.workguard.orgpolicy.OrgPackagePolicy
import com.workguard.orgpolicy.OrgPolicyLockStore
import com.workguard.orgpolicy.OrgStagingSession
import com.workguard.orgpolicy.StagingTarget
import com.workguard.orgpolicy.StagingTier
import kotlinx.coroutines.flow.StateFlow

/**
 * Single-point hook adapter for OwnDroid upstream merge maintainability.
 * Isolates all OrgPolicyLockStore guards and OrgStagingSession ("配置者演示模式") logic
 * away from OwnDroid core screens and ViewModels.
 */
object OwnDroidOrgHooks {
    const val PKG_FLAG_SUSPEND = OrgPolicyLockStore.PKG_FLAG_SUSPEND
    const val PKG_FLAG_HIDE = OrgPolicyLockStore.PKG_FLAG_HIDE
    const val PKG_FLAG_BLOCK_UNINSTALL = OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL
    const val PKG_FLAG_DISABLE_USER_CONTROL = OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL
    const val PKG_FLAG_DISABLE_METERED_DATA = OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA
    const val PKG_FLAG_KEEP_UNINSTALLED = OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED

    val lockState: StateFlow<OrgLockState>
        get() = OrgPolicyLockStore.state

    fun isStaging(): Boolean = OrgStagingSession.isOwnDroidStaging()

    fun isStagingRecommended(): Boolean = isStaging() && OrgStagingSession.isRecommendedTier()

    fun getStagingTierLabel(): String = OrgStagingSession.stagingTier.value.label

    fun hasActiveOrgPolicy(): Boolean {
        return !isStaging() && OrgPolicyLockStore.state.value.activePolicyId.isNotBlank()
    }

    fun effectivePrivilege(actual: PrivilegeStatus): PrivilegeStatus {
        return if (isStaging()) PrivilegeStatus(device = true) else actual
    }

    fun isRestrictionLocked(key: String): Boolean {
        return !isStaging() && OrgPolicyLockStore.isRestrictionLockedByOrg(key)
    }

    fun isRestrictionLocked(key: String, lockState: OrgLockState): Boolean {
        return !isStaging() && key in lockState.lockedRestrictions
    }

    fun isSystemOptionLocked(key: String): Boolean {
        return !isStaging() && OrgPolicyLockStore.isSystemOptionLockedByOrg(key)
    }

    fun isPackageFlagLocked(pkg: String, flag: String): Boolean {
        return !isStaging() && OrgPolicyLockStore.isPackageFlagLockedByOrg(pkg, flag)
    }

    fun isPackageActionLocked(pkg: String): Boolean {
        return !isStaging() && OrgPolicyLockStore.isPackageActionLockedByOrg(pkg)
    }

    fun isPackagePermissionLocked(pkg: String, permission: String): Boolean {
        return !isStaging() && OrgPolicyLockStore.isPackagePermissionLockedByOrg(pkg, permission)
    }

    fun isAlwaysOnVpnLocked(): Boolean {
        return !isStaging() && OrgPolicyLockStore.isAlwaysOnVpnLockedByOrg()
    }

    fun formatPermissionStateLabel(state: Int): String = when (state) {
        OrgPolicyLockStore.PERMISSION_GRANT_STATE_GRANTED -> "自动授权 (GRANTED)"
        OrgPolicyLockStore.PERMISSION_GRANT_STATE_DENIED -> "禁止授权 (DENIED)"
        else -> "系统默认/由用户决定 (DEFAULT)"
    }

    fun getPackagePermissionLockHint(pkg: String, permission: String): String? {
        if (isStaging()) return null
        val lockedState = OrgPolicyLockStore.getLockedPackagePermissionState(pkg, permission) ?: return null
        return "🛡️ 组织已强制锁定为：${formatPermissionStateLabel(lockedState)}（只读不可改）"
    }

    fun getPackagePermissionRecommendedHint(pkg: String, permission: String): String? {
        if (isStaging()) return null
        val recState = OrgPolicyLockStore.getRecommendedPackagePermissionState(pkg, permission) ?: return null
        return "💡 组织推荐：${formatPermissionStateLabel(recState)}（未锁死，可自由调整）"
    }

    fun getPackageFlagRecommendedHint(pkg: String, flag: String): String? {
        if (isStaging() || isPackageFlagLocked(pkg, flag)) return null
        val rec = OrgPolicyLockStore.getRecommendedPackagePolicy(pkg) ?: return null
        val target = when (flag) {
            OrgPolicyLockStore.PKG_FLAG_SUSPEND -> rec.suspend
            OrgPolicyLockStore.PKG_FLAG_HIDE -> rec.hide
            OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL -> rec.blockUninstall
            OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL -> rec.disableUserControl
            OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA -> rec.disableMeteredData
            OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED -> rec.keepAfterUninstall
            else -> null
        } ?: return null
        return if (target) "建议开启" else "建议关闭"
    }

    fun getPackageLockHint(pkg: String): String? {
        if (isStaging()) return null
        val lockState = OrgPolicyLockStore.state.value
        val suspendLocked = isPackageFlagLocked(pkg, OrgPolicyLockStore.PKG_FLAG_SUSPEND)
        val hideLocked = isPackageFlagLocked(pkg, OrgPolicyLockStore.PKG_FLAG_HIDE)
        val ubLocked = isPackageFlagLocked(pkg, OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL)
        val ucdLocked = isPackageFlagLocked(pkg, OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL)
        val mddLocked = isPackageFlagLocked(pkg, OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA)
        val kuLocked = isPackageFlagLocked(pkg, OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED)
        val actionLocked = isPackageActionLocked(pkg)
        val lockedPerms = lockState.lockedPackagePolicies[pkg]
            ?.takeIf { it.lockManagement }
            ?.permissionGrants
            .orEmpty()
        val trafficLocked = OrgPolicyLockStore.isPackageTrafficLockedByOrg(pkg, lockState)
        if (!suspendLocked && !hideLocked && !ubLocked && !ucdLocked && !mddLocked && !kuLocked &&
            !actionLocked && lockedPerms.isEmpty() && !trafficLocked
        ) {
            return null
        }
        val lockedItems = buildList {
            if (pkg in lockState.lockedProtectedPackages) add("防杀保活保护")
            if (suspendLocked) add("暂停状态")
            if (hideLocked) add("隐藏状态")
            if (ubLocked) add("防卸载")
            if (ucdLocked) add("禁用户控制")
            if (mddLocked) add("禁流量计费")
            if (kuLocked) add("卸载保留数据")
            if (lockedPerms.isNotEmpty()) add("${lockedPerms.size}项运行时权限")
            if (trafficLocked) add("Exclave 分流规则")
        }
        return when {
            pkg in lockState.lockedProtectedPackages ->
                "🛡️ 受组织强制保活锁定：${lockedItems.joinToString("、")} 已只读锁定，不可更改或卸载"
            pkg in lockState.lockedDisabledPackages ->
                "🛡️ 受组织强制禁用锁定：已由企业策略冻结/隐藏，不可在此恢复（未锁定的其他项仍可调整）"
            else ->
                "🛡️ 受组织强制策略锁定：${lockedItems.joinToString("、")} 已只读锁定；其余未锁项可自由修改"
        }
    }

    fun getPackageAdvisoryHint(pkg: String): String? {
        if (isStaging()) return null
        val lockState = OrgPolicyLockStore.state.value
        val netBlocked = OrgPolicyLockStore.isPackageNetworkBlocked(pkg, lockState)
        val disableFailed = pkg in lockState.disableFailedPackages
        val recPolicy = OrgPolicyLockStore.getRecommendedPackagePolicy(pkg, lockState)
        val parts = mutableListOf<String>()
        if (disableFailed && netBlocked) {
            parts += "系统禁止冻结/隐藏此组件，已自动转为 Exclave 断网拦截"
        } else if (disableFailed) {
            parts += "此前冻结/隐藏未生效，可在遥测治理中开启禁止联网兜底"
        } else if (netBlocked) {
            parts += "已通过 Exclave 路由策略禁止该应用联网"
        }
        if (recPolicy != null) {
            val recSummary = summarizePackagePolicy(recPolicy)
            parts += if (recSummary.isNotBlank()) {
                "💡 组织推荐（未锁死·不会自动强改）：推荐 $recSummary；下方未锁开关可自由调整，或前往「安全策略 → 推荐配置」一键选用"
            } else {
                "💡 策略附带此应用推荐项（未自动生效，可自由调整或前往安全策略页手动选用）"
            }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private fun summarizePackagePolicy(p: OrgPackagePolicy): String {
        val items = mutableListOf<String>()
        p.suspend?.let { items += if (it) "暂停运行" else "保持可运行" }
        p.hide?.let { items += if (it) "隐藏图标" else "保持可见" }
        p.blockUninstall?.let { items += if (it) "禁止卸载" else "允许卸载" }
        p.disableUserControl?.let { items += if (it) "禁止用户控制" else "允许用户控制" }
        p.disableMeteredData?.let { items += if (it) "禁用移动流量" else "允许移动流量" }
        p.keepAfterUninstall?.let { items += if (it) "卸载保留数据" else "卸载不保留数据" }
        when (p.trafficMode) {
            OrgAppTrafficMode.VPN_PROXY -> items += "VPN 代理分流"
            OrgAppTrafficMode.VPN_BYPASS -> items += "VPN 绕过直连"
            OrgAppTrafficMode.ROUTE_PROXY -> items += "路由代理"
            OrgAppTrafficMode.ROUTE_DIRECT -> items += "路由直连"
            OrgAppTrafficMode.ROUTE_BLOCK -> items += "路由断网阻断"
            OrgAppTrafficMode.NONE -> {}
        }
        if (p.permissionGrants.isNotEmpty()) {
            items += "${p.permissionGrants.size}项运行时权限"
        }
        return items.joinToString("、")
    }

    // --- Staging helpers ---

    fun mergeStagedRestrictions(base: Map<String, Boolean>): Map<String, Boolean> {
        if (!isStaging()) return base
        val staged = OrgStagingSession.restrictions.value
        val merged = base.toMutableMap()
        staged.forEach { merged[it] = true }
        return merged
    }

    fun recordRestrictionIfStaging(key: String, enabled: Boolean): Boolean {
        if (!isStaging()) return false
        OrgStagingSession.recordRestriction(key, enabled)
        return true
    }

    fun buildStagedSystemOptionsStatus(): SystemOptionsStatus {
        val opts = OrgStagingSession.systemOptions.value
        return SystemOptionsStatus(
            cameraDisabled = opts["sys_camera_disabled"] ?: false,
            screenCaptureDisabled = opts["sys_screen_capture_disabled"] ?: false,
            statusBarDisabled = opts["sys_status_bar_disabled"] ?: false,
            autoTimeEnabled = opts["sys_auto_time_enabled"] ?: true,
            autoTimeZoneEnabled = opts["sys_auto_time_zone_enabled"] ?: true,
            autoTimeRequired = opts["sys_auto_time_required"] ?: true,
            masterVolumeMuted = opts["sys_master_volume_muted"] ?: false,
            backupServiceEnabled = opts["sys_backup_service_enabled"] ?: false,
            btContactSharingDisabled = opts["sys_bt_contact_sharing_disabled"] ?: false,
            commonCriteriaMode = opts["sys_common_criteria_mode"] ?: false,
            usbSignalEnabled = opts["sys_usb_signal_enabled"] ?: true,
            canDisableUsbSignal = true,
            stayOnWhilePluggedIn = opts["sys_stay_on_while_plugged_in"] ?: false,
        )
    }

    fun getStagedSettingsMap(global: Boolean): Map<String, Boolean> {
        val opts = OrgStagingSession.systemOptions.value
        val defs = if (global) globalSettings else secureSettings
        return defs.associate { it.setting to (opts[it.setting] ?: false) }
    }

    fun recordSystemOptionIfStaging(key: String, value: Boolean): Boolean {
        if (!isStaging()) return false
        OrgStagingSession.recordSystemOption(key, value)
        return true
    }

    fun getStagedAppDetailsState(pkg: String): AppDetailsUiState {
        val p = OrgStagingSession.packagePolicies.value[pkg]
        return AppDetailsUiState(
            suspend = p?.suspend ?: false,
            hide = p?.hide ?: false,
            uninstallBlocked = p?.blockUninstall ?: false,
            userControlDisabled = p?.disableUserControl ?: false,
            meteredDataDisabled = p?.disableMeteredData ?: false,
            keepUninstalled = p?.keepAfterUninstall ?: false,
        )
    }

    fun getStagedPackagePermissionState(pkg: String, permission: String): Int? {
        if (!isStaging()) return null
        return OrgStagingSession.packagePolicies.value[pkg]?.permissionGrants?.get(permission)
    }

    fun recordPackagePermissionIfStaging(pkg: String, permission: String, grantState: Int): Boolean {
        if (!isStaging()) return false
        OrgStagingSession.recordPackagePermission(pkg, permission, grantState)
        return true
    }

    fun recordPackageFlagIfStaging(pkg: String, flag: String, status: Boolean): Boolean {
        if (!isStaging()) return false
        OrgStagingSession.recordPackagePolicyChange(pkg) { cur ->
            when (flag) {
                OrgPolicyLockStore.PKG_FLAG_SUSPEND -> cur.copy(suspend = status)
                OrgPolicyLockStore.PKG_FLAG_HIDE -> cur.copy(hide = status)
                OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL -> cur.copy(blockUninstall = status)
                OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL -> cur.copy(disableUserControl = status)
                OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA -> cur.copy(disableMeteredData = status)
                OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED -> cur.copy(keepAfterUninstall = status)
                else -> cur
            }
        }
        return true
    }

    fun getStagedPackagesWithFlag(flag: String): List<String> {
        return OrgStagingSession.packagePolicies.value.values.filter { p ->
            when (flag) {
                OrgPolicyLockStore.PKG_FLAG_SUSPEND -> p.suspend == true
                OrgPolicyLockStore.PKG_FLAG_HIDE -> p.hide == true
                OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL -> p.blockUninstall == true
                OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL -> p.disableUserControl == true
                OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA -> p.disableMeteredData == true
                OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED -> p.keepAfterUninstall == true
                else -> false
            }
        }.map { it.packageName }
    }

    fun recordPackagesFlagIfStaging(packages: List<String>, flag: String, status: Boolean): Boolean {
        if (!isStaging()) return false
        packages.forEach { pkg -> recordPackageFlagIfStaging(pkg, flag, status) }
        return true
    }

    fun recordAlwaysOnVpnIfStaging(lockdown: Boolean): Boolean {
        if (!isStaging()) return false
        OrgStagingSession.recordAlwaysOnVpn(lockdown)
        return true
    }

    fun getStagedAlwaysOnVpnLockdown(): Boolean {
        return OrgStagingSession.alwaysOnVpn.value ?: false
    }
}

@Composable
fun OwnDroidStagingBanner(
    onFinish: () -> Unit,
    onCancel: () -> Unit,
) {
    val target by OrgStagingSession.target.collectAsStateWithLifecycle()
    val tier by OrgStagingSession.stagingTier.collectAsStateWithLifecycle()
    val count by OrgStagingSession.recordedCount.collectAsStateWithLifecycle()
    if (target != StagingTarget.OWNDROID) return

    val containerColor = if (tier == StagingTier.ENFORCED) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = if (tier == StagingTier.ENFORCED) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth().testTag("owndroid_staging_banner"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "${tier.label} 演示录制 · 已记录 $count 项",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (tier == StagingTier.ENFORCED) {
                        "操作仅写入「强制基线」草稿，不修改本机真实 DPM；下发后将只读锁定"
                    } else {
                        "操作仅写入「组织推荐」草稿，不修改本机真实 DPM；终端可自愿选用或更改"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("owndroid_staging_cancel_btn"),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Text("取消")
                }
                Button(
                    onClick = onFinish,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("owndroid_staging_finish_btn"),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Text("完成录制")
                }
            }
        }
    }
}
