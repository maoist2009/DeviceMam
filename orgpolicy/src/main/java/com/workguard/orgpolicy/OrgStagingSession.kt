package com.workguard.orgpolicy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class StagingTarget {
    NONE,
    OWNDROID,
    EXCLAVE,
}

enum class StagingTier(val label: String, val badgeText: String) {
    ENFORCED("🛡️ 强制基线", "强制锁定·不可篡改"),
    RECOMMENDED("💡 组织推荐", "仅推荐·自愿选用"),
}

data class StagedPolicyResult(
    val target: StagingTarget,
    val stagingTier: StagingTier = StagingTier.ENFORCED,
    val restrictions: Set<String>,
    val systemOptions: Map<String, Boolean>,
    val packagePolicies: Map<String, OrgPackagePolicy>,
    val exclavePrefs: Map<String, String>,
    val alwaysOnVpn: Boolean?,
    val exclaveBackupJson: String?,
    val summary: String,
)

/**
 * Dry-run ("配置者演示/原地录制") session shared across :app, :owndroid-app, and :exclave-app.
 * Allows an admin to walk through native OwnDroid and Exclave UIs to record org policy drafts
 * (targeting either Enforced baseline or Recommended optional config) without invoking real
 * DevicePolicyManager lockdowns or starting a real VPN tunnel on their device.
 */
object OrgStagingSession {
    private val _target = MutableStateFlow(StagingTarget.NONE)
    val target: StateFlow<StagingTarget> = _target.asStateFlow()

    private val _stagingTier = MutableStateFlow(StagingTier.ENFORCED)
    val stagingTier: StateFlow<StagingTier> = _stagingTier.asStateFlow()

    private val _restrictions = MutableStateFlow<Set<String>>(emptySet())
    val restrictions: StateFlow<Set<String>> = _restrictions.asStateFlow()

    private val _systemOptions = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val systemOptions: StateFlow<Map<String, Boolean>> = _systemOptions.asStateFlow()

    private val _packagePolicies = MutableStateFlow<Map<String, OrgPackagePolicy>>(emptyMap())
    val packagePolicies: StateFlow<Map<String, OrgPackagePolicy>> = _packagePolicies.asStateFlow()

    private val _exclavePrefs = MutableStateFlow<Map<String, String>>(emptyMap())
    val exclavePrefs: StateFlow<Map<String, String>> = _exclavePrefs.asStateFlow()

    private val _alwaysOnVpn = MutableStateFlow<Boolean?>(null)
    val alwaysOnVpn: StateFlow<Boolean?> = _alwaysOnVpn.asStateFlow()

    private val _recordedCount = MutableStateFlow(0)
    val recordedCount: StateFlow<Int> = _recordedCount.asStateFlow()

    private val _completedResult = MutableStateFlow<StagedPolicyResult?>(null)
    val completedResult: StateFlow<StagedPolicyResult?> = _completedResult.asStateFlow()

    @Volatile
    var exclaveBaselinePrefs: Map<String, String> = emptyMap()
        private set

    fun isOwnDroidStaging(): Boolean = _target.value == StagingTarget.OWNDROID

    fun isExclaveStaging(): Boolean = _target.value == StagingTarget.EXCLAVE

    fun isStaging(): Boolean = _target.value != StagingTarget.NONE

    fun isRecommendedTier(): Boolean = _stagingTier.value == StagingTier.RECOMMENDED

    private fun recomputeCount() {
        _recordedCount.value = _restrictions.value.size +
            _systemOptions.value.size +
            _packagePolicies.value.size +
            _exclavePrefs.value.size +
            if (_alwaysOnVpn.value != null) 1 else 0
    }

    @Synchronized
    fun startOwnDroidStaging(
        restrictions: Set<String>,
        systemOptions: Map<String, Boolean>,
        packagePolicies: List<OrgPackagePolicy>,
        alwaysOnVpn: Boolean,
        stagingTier: StagingTier = StagingTier.ENFORCED,
    ) {
        val isEnforced = stagingTier == StagingTier.ENFORCED
        _completedResult.value = null
        exclaveBaselinePrefs = emptyMap()
        _stagingTier.value = stagingTier
        _restrictions.value = restrictions
        _systemOptions.value = systemOptions
        _packagePolicies.value = packagePolicies
            .filter { it.lockManagement == isEnforced }
            .associate {
                it.packageName to if (isEnforced) it else it.copy(blockInstall = false, protectKeepAlive = false)
            }
        _exclavePrefs.value = emptyMap()
        _alwaysOnVpn.value = if (isEnforced) alwaysOnVpn else null
        _target.value = StagingTarget.OWNDROID
        recomputeCount()
    }

    @Synchronized
    fun startExclaveStaging(
        existingExclavePrefs: Map<String, String>,
        packagePolicies: List<OrgPackagePolicy>,
        baselinePrefs: Map<String, String>,
        stagingTier: StagingTier = StagingTier.ENFORCED,
    ) {
        val isEnforced = stagingTier == StagingTier.ENFORCED
        _completedResult.value = null
        exclaveBaselinePrefs = baselinePrefs
        _stagingTier.value = stagingTier
        _restrictions.value = emptySet()
        _systemOptions.value = emptyMap()
        _packagePolicies.value = packagePolicies
            .filter { it.lockManagement == isEnforced }
            .associate {
                it.packageName to if (isEnforced) it else it.copy(blockInstall = false, protectKeepAlive = false)
            }
        _exclavePrefs.value = existingExclavePrefs
        _alwaysOnVpn.value = null
        _target.value = StagingTarget.EXCLAVE
        recomputeCount()
    }

    @Synchronized
    fun recordRestriction(key: String, enabled: Boolean) {
        if (!isOwnDroidStaging()) return
        val cur = _restrictions.value
        _restrictions.value = if (enabled) cur + key else cur - key
        recomputeCount()
    }

    @Synchronized
    fun recordSystemOption(key: String, enabled: Boolean) {
        if (!isOwnDroidStaging()) return
        _systemOptions.value = _systemOptions.value.toMutableMap().apply {
            put(key, enabled)
        }
        recomputeCount()
    }

    @Synchronized
    fun recordPackagePolicyChange(
        packageName: String,
        transform: (OrgPackagePolicy) -> OrgPackagePolicy,
    ) {
        if (!isStaging()) return
        val clean = packageName.trim()
        if (clean.isEmpty()) return
        val isEnforced = _stagingTier.value == StagingTier.ENFORCED
        val map = _packagePolicies.value.toMutableMap()
        val existing = map[clean] ?: OrgPackagePolicy(packageName = clean, lockManagement = isEnforced)
        val transformed = transform(existing).copy(packageName = clean, lockManagement = isEnforced)
        map[clean] = if (isEnforced) {
            transformed
        } else {
            transformed.copy(blockInstall = false, protectKeepAlive = false)
        }
        _packagePolicies.value = map
        recomputeCount()
    }

    @Synchronized
    fun recordPackagePermission(packageName: String, permission: String, grantState: Int) {
        val cleanPerm = permission.trim()
        if (!isStaging() || cleanPerm.isEmpty() || grantState !in 0..2) return
        recordPackagePolicyChange(packageName) { cur ->
            val nextPerms = cur.permissionGrants.toMutableMap()
            nextPerms[cleanPerm] = grantState
            cur.copy(permissionGrants = nextPerms)
        }
    }

    @Synchronized
    fun recordAlwaysOnVpn(lockdown: Boolean) {
        if (!isOwnDroidStaging() || isRecommendedTier()) return
        _alwaysOnVpn.value = lockdown
        recomputeCount()
    }

    @Synchronized
    fun recordExclavePref(key: String, value: String) {
        if (!isExclaveStaging()) return
        _exclavePrefs.value = _exclavePrefs.value.toMutableMap().apply {
            put(key, value)
        }
        recomputeCount()
    }

    @Synchronized
    fun finishOwnDroidStaging(): StagedPolicyResult {
        val tier = _stagingTier.value
        val result = StagedPolicyResult(
            target = StagingTarget.OWNDROID,
            stagingTier = tier,
            restrictions = _restrictions.value,
            systemOptions = _systemOptions.value,
            packagePolicies = _packagePolicies.value,
            exclavePrefs = emptyMap(),
            alwaysOnVpn = _alwaysOnVpn.value,
            exclaveBackupJson = null,
            summary = "已录制 OwnDroid（${tier.label}）：限制 ${_restrictions.value.size} 项 · 系统选项 ${_systemOptions.value.size} 项 · 分包 ${_packagePolicies.value.size} 个",
        )
        _target.value = StagingTarget.NONE
        _completedResult.value = result
        return result
    }

    @Synchronized
    fun finishExclaveStaging(capture: ExclaveStagingCapture): StagedPolicyResult {
        val tier = _stagingTier.value
        val isEnforced = tier == StagingTier.ENFORCED
        val mergedPrefs = _exclavePrefs.value.toMutableMap().apply {
            putAll(capture.changedPrefs)
        }
        val map = _packagePolicies.value.toMutableMap()
        val vpnMode = capture.vpnMode
        if (vpnMode != null && capture.vpnPackages.isNotEmpty()) {
            val targetTraffic = if (vpnMode) OrgAppTrafficMode.VPN_BYPASS else OrgAppTrafficMode.VPN_PROXY
            for (pkg in capture.vpnPackages) {
                val cur = map[pkg] ?: OrgPackagePolicy(packageName = pkg, lockManagement = isEnforced)
                map[pkg] = cur.copy(trafficMode = targetTraffic, lockManagement = isEnforced)
            }
        }
        val result = StagedPolicyResult(
            target = StagingTarget.EXCLAVE,
            stagingTier = tier,
            restrictions = emptySet(),
            systemOptions = emptyMap(),
            packagePolicies = map,
            exclavePrefs = mergedPrefs,
            alwaysOnVpn = null,
            exclaveBackupJson = capture.backupJson.ifBlank { null },
            summary = capture.summary.ifBlank {
                "已录制 Exclave Diff（${tier.label}）：变更参数 ${capture.changedPrefs.size} 项 · 附带备份 ${capture.backupJson.length} 字符"
            },
        )
        _target.value = StagingTarget.NONE
        exclaveBaselinePrefs = emptyMap()
        _completedResult.value = result
        return result
    }

    @Synchronized
    fun cancelStaging() {
        _target.value = StagingTarget.NONE
        _stagingTier.value = StagingTier.ENFORCED
        exclaveBaselinePrefs = emptyMap()
        _recordedCount.value = 0
    }

    @Synchronized
    fun consumeCompletedResult(): StagedPolicyResult? {
        val res = _completedResult.value
        _completedResult.value = null
        return res
    }

    @Synchronized
    fun resetForTests() {
        _target.value = StagingTarget.NONE
        _stagingTier.value = StagingTier.ENFORCED
        exclaveBaselinePrefs = emptyMap()
        _restrictions.value = emptySet()
        _systemOptions.value = emptyMap()
        _packagePolicies.value = emptyMap()
        _exclavePrefs.value = emptyMap()
        _alwaysOnVpn.value = null
        _recordedCount.value = 0
        _completedResult.value = null
    }
}
