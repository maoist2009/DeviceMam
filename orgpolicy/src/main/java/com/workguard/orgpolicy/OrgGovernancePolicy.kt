package com.workguard.orgpolicy

import kotlinx.serialization.Serializable

@Serializable
enum class OrgConfigValueType {
    BOOLEAN,
    CHOICE,
    STRING,
}

@Serializable
data class OrgConfigItem(
    val module: String,
    val key: String,
    val categoryKey: String,
    val categoryTitle: String,
    val title: String,
    val summary: String = "",
    val type: OrgConfigValueType = OrgConfigValueType.BOOLEAN,
    val defaultValue: String = "",
    val currentValue: String = "",
    val choiceLabels: List<String> = emptyList(),
    val choiceValues: List<String> = emptyList(),
    val supported: Boolean = true,
)

@Serializable
enum class OrgAppTrafficMode {
    NONE,
    VPN_PROXY,
    VPN_BYPASS,
    ROUTE_PROXY,
    ROUTE_DIRECT,
    ROUTE_BLOCK,
}

@Serializable
data class OrgPackagePolicy(
    val packageName: String,
    val suspend: Boolean? = null,
    val hide: Boolean? = null,
    val blockUninstall: Boolean? = null,
    val disableUserControl: Boolean? = null,
    val disableMeteredData: Boolean? = null,
    val keepAfterUninstall: Boolean? = null,
    val blockInstall: Boolean = false,
    val protectKeepAlive: Boolean = false,
    val lockManagement: Boolean = true,
    val trafficMode: OrgAppTrafficMode = OrgAppTrafficMode.NONE,
    val blockNetworkOnDisableFail: Boolean = false,
    val permissionGrants: Map<String, Int> = emptyMap(),
) {
    fun hasAnyDpmBehavior(includeEnforcedOnly: Boolean = true): Boolean =
        suspend != null ||
            hide != null ||
            blockUninstall != null ||
            disableUserControl != null ||
            disableMeteredData != null ||
            keepAfterUninstall != null ||
            permissionGrants.isNotEmpty() ||
            (includeEnforcedOnly && (blockInstall || protectKeepAlive))

    fun hasAnyControlledBehavior(includeEnforcedOnly: Boolean = true): Boolean =
        hasAnyDpmBehavior(includeEnforcedOnly) ||
            trafficMode != OrgAppTrafficMode.NONE ||
            (blockNetworkOnDisableFail && (suspend == true || hide == true))
}

@Serializable
data class PackagePolicyApplyReport(
    val appliedCount: Int = 0,
    val succeededPackages: Set<String> = emptySet(),
    val failedSuspendPackages: Set<String> = emptySet(),
    val failedHidePackages: Set<String> = emptySet(),
    val networkFallbackAppliedPackages: Set<String> = emptySet(),
)

@Serializable
data class ManagedUserSummary(
    val userId: Int,
    val serialNumber: Long = -1L,
    val name: String = "",
    val isRunning: Boolean = false,
    val isManagedProfile: Boolean = false,
)

@Serializable
data class ActivationEnvSummary(
    val success: Boolean = false,
    val accounts: List<String> = emptyList(),
    val secondaryUsers: List<ManagedUserSummary> = emptyList(),
    val existingOwnersRaw: String = "",
    val miuiVersion: String = "",
    val isMiui: Boolean = false,
    val userSetupComplete: String = "",
    val deviceProvisioned: String = "",
    val error: String = "",
)

@Serializable
data class BridgeActionResult(
    val success: Boolean,
    val exitCode: Int = 0,
    val output: String = "",
    val error: String = "",
    val disabledPackages: List<String> = emptyList(),
    val restoredPackages: List<String> = emptyList(),
    val remainingAccounts: List<String> = emptyList(),
)

@Serializable
data class OrgGovernancePolicy(
    val policyId: String = "",
    val orgName: String = "",
    val version: Long = 1L,
    val issuedAtEpochSec: Long = 0L,
    val expiresAtEpochSec: Long = 0L,
    val signatureBase64: String = "",
    val subscriptionName: String = "Org Enterprise Gateway",
    val subscriptionUrl: String = "",
    val lockSelectedProxyToOrgGroup: Boolean = false,
    val blocklistDomains: List<String> = emptyList(),
    val allowlistDomains: List<String> = emptyList(),
    val recommendedDomains: List<String> = emptyList(),
    val bypassPackages: List<String> = emptyList(),
    val enforceBlockNonWhitelist: Boolean = false,
    val alwaysOnVpnLockdown: Boolean = true,
    val enforcedRestrictions: List<String> = emptyList(),
    val enforcedSystemOptions: Map<String, Boolean> = emptyMap(),
    val enforcedExclavePrefs: Map<String, String> = emptyMap(),
    val recommendedRestrictions: List<String> = emptyList(),
    val recommendedSystemOptions: Map<String, Boolean> = emptyMap(),
    val recommendedExclavePrefs: Map<String, String> = emptyMap(),
    val lockedProtectedPackages: List<String> = emptyList(),
    val blockedPackages: List<String> = emptyList(),
    val telemetryBlacklist: List<String> = emptyList(),
    val packagePolicies: List<OrgPackagePolicy> = emptyList(),
    val allowThirdPartySideload: Boolean = true,
    val maxOfflineGraceHours: Int = 72,
    val requireAospForAdminConsole: Boolean = true,
    val exitWipeSideloaded: Boolean = true,
    val exclaveBackupJson: String = "",
    val recommendedExclaveBackupJson: String = "",
    val fallbackExclaveBackupJson: String = "",
    val lockedTopRuleNames: List<String> = emptyList(),
    val lockedFallbackRuleNames: List<String> = emptyList(),
    val recommendedRuleNames: List<String> = emptyList(),
)

@Serializable
enum class OrgRuleTier {
    TOP_ENFORCED,     // 槽位 1：顶部强管控基线（监控/违规阻断、核心放行）
    RECOMMENDED,      // 槽位 2：组织推荐分流（国内直连、常用AI、备用节点）
    BOTTOM_FALLBACK,  // 槽位 3：底部安全兜底（非白名单截断、未命中流量黑洞）
    USER_CUSTOM,      // 终端自主配置个人规则
}

@Serializable
data class ExclaveBackupSummary(
    val valid: Boolean = false,
    val version: Int = 0,
    val profileCount: Int = 0,
    val groupCount: Int = 0,
    val ruleCount: Int = 0,
    val assetCount: Int = 0,
    val settingCount: Int = 0,
    val ruleNames: List<String> = emptyList(),
    val errorMessage: String = "",
)

@Serializable
data class ExclaveStagingCapture(
    val backupJson: String = "",
    val changedPrefs: Map<String, String> = emptyMap(),
    val vpnMode: Boolean? = null, // true = bypass, false = proxy-only, null = disabled/unchanged
    val vpnPackages: Set<String> = emptySet(),
    val summary: String = "",
)

@Serializable
data class OrgLockState(
    val activePolicyId: String = "",
    val orgName: String = "",
    val policyVersion: Long = 0L,
    val lastSyncedEpochSec: Long = 0L,
    val subscriptionName: String = "",
    val subscriptionUrl: String = "",
    val lockSelectedProxyToOrgGroup: Boolean = false,
    val blocklistDomains: List<String> = emptyList(),
    val allowlistDomains: List<String> = emptyList(),
    val recommendedDomains: List<String> = emptyList(),
    val enforceBlockNonWhitelist: Boolean = false,
    val alwaysOnVpnLockdown: Boolean = false,
    val lockedRestrictions: Set<String> = emptySet(),
    val lockedSystemOptions: Map<String, Boolean> = emptyMap(),
    val lockedExclavePrefs: Map<String, String> = emptyMap(),
    val recommendedRestrictions: Set<String> = emptySet(),
    val recommendedSystemOptions: Map<String, Boolean> = emptyMap(),
    val recommendedExclavePrefs: Map<String, String> = emptyMap(),
    val recommendedPackagePolicies: List<OrgPackagePolicy> = emptyList(),
    val lockedProtectedPackages: Set<String> = emptySet(),
    val lockedDisabledPackages: Set<String> = emptySet(),
    val lockedPackagePolicies: Map<String, OrgPackagePolicy> = emptyMap(),
    val lockedVpnProxyPackages: Set<String> = emptySet(),
    val lockedVpnBypassPackages: Set<String> = emptySet(),
    val recommendedVpnProxyPackages: Set<String> = emptySet(),
    val recommendedVpnBypassPackages: Set<String> = emptySet(),
    val lockedExclaveGroupNames: Set<String> = emptySet(),
    val lockedExclaveRuleNames: Set<String> = emptySet(),
    val lockedTopRuleNames: Set<String> = emptySet(),
    val lockedFallbackRuleNames: Set<String> = emptySet(),
    val recommendedRuleNames: Set<String> = emptySet(),
    val blockedInstallPackages: Set<String> = emptySet(),
    val disableFailedPackages: Set<String> = emptySet(),
    val networkBlockedFallbackPackages: Set<String> = emptySet(),
    val userNetworkBlockedPackages: Set<String> = emptySet(),
    val allowThirdPartySideload: Boolean = true,
    val exitWipeSideloaded: Boolean = true,
    val sideloadedPackages: Set<String> = emptySet(),
    val keepAliveHeartbeatEpochSec: Long = 0L,
    val lastSyncSummary: String = "",
)
