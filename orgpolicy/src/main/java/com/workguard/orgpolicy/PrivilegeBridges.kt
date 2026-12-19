package com.workguard.orgpolicy

import android.content.Context
import android.content.IntentSender

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.WeakHashMap

/**
 * Runtime bridges registered by :owndroid-app and :exclave-app so :app and :installerx-app
 * can drive real Device Owner & Exclave operations without circular module dependencies.
 */
interface DeviceOwnerControllerBridge {
    fun isDeviceOwner(): Boolean
    fun isProfileOwner(): Boolean
    fun isPrivilegeActive(): Boolean

    fun applyOrgRestrictions(restrictions: List<String>): Result<Int>
    fun clearRestrictions(restrictions: List<String>): Result<Int>
    fun applyProtectedPackagesKeepAlive(packages: List<String>): Result<Unit>
    fun releaseProtectedPackages(packages: List<String>): Result<Unit>
    fun applyPackagePolicies(policies: List<OrgPackagePolicy>): Result<Int> = Result.success(0)
    fun applyPackagePoliciesDetailed(policies: List<OrgPackagePolicy>): Result<PackagePolicyApplyReport> =
        applyPackagePolicies(policies).map { PackagePolicyApplyReport(appliedCount = it) }
    fun setAlwaysOnVpn(vpnPackage: String?, lockdown: Boolean): Result<Unit>

    /**
     * Installs an APK / split-APK session directly using Device Owner PackageInstaller privileges
     * (USER_ACTION_NOT_REQUIRED, INSTALL_REASON_ENTERPRISE), bypassing OEM sideload gates.
     */
    fun openDeviceOwnerInstallSession(
        context: Context,
        packageNameHint: String?,
        totalSizeBytes: Long,
        isSplitOrUpdate: Boolean,
    ): Result<Int>

    fun writeSessionEntry(sessionId: Int, entryName: String, inputStreamProvider: () -> java.io.InputStream): Result<Unit>
    fun commitInstallSession(context: Context, sessionId: Int, statusReceiver: IntentSender): Result<Unit>
    fun abandonInstallSession(sessionId: Int)

    fun silentUninstallPackage(context: Context, packageName: String): Result<Unit>
    fun clearDeviceOwner(): Result<Unit>

    fun enumerateConfigCatalog(): List<OrgConfigItem> = emptyList()
    fun applySystemOptions(options: Map<String, Boolean>): Result<Int> = Result.success(0)
    fun readLivePackagePolicies(targetPackages: List<String> = emptyList()): List<OrgPackagePolicy> = emptyList()

    // OwnDroid Activation & Environment Inspection Bridge
    suspend fun activateDeviceOwnerByShizuku(
        context: Context,
        autoBypassAccountsOnLegacy: Boolean = true,
    ): BridgeActionResult = BridgeActionResult(false, -1, "", "Activation bridge unavailable")

    suspend fun activateDeviceOwnerByRoot(
        context: Context,
        autoBypassAccountsOnLegacy: Boolean = true,
    ): BridgeActionResult = BridgeActionResult(false, -1, "", "Root activation bridge unavailable")

    fun isDhizukuAvailable(context: Context): Boolean = false

    suspend fun activateDeviceOwnerByDhizuku(context: Context): BridgeActionResult =
        BridgeActionResult(false, -1, "", "Dhizuku transfer unavailable")

    suspend fun inspectActivationEnvironment(context: Context): ActivationEnvSummary =
        ActivationEnvSummary(success = false, error = "Activation bridge unavailable")

    suspend fun removeSecondaryUserViaShell(context: Context, userId: Int): BridgeActionResult =
        BridgeActionResult(false, -1, "", "Activation bridge unavailable")

    // Multi-User & Work Profile Bridge
    suspend fun createManagedUser(name: String, flags: Int = 0): Result<ManagedUserSummary> =
        Result.failure(UnsupportedOperationException("Not implemented"))

    fun listManagedUsers(): List<ManagedUserSummary> = emptyList()

    fun performManagedUserOperation(userId: Int, operation: String, isUserId: Boolean = true): Result<Boolean> =
        Result.failure(UnsupportedOperationException("Not implemented"))

    fun installExistingPackageInUser(packageName: String): Result<Boolean> =
        Result.failure(UnsupportedOperationException("Not implemented"))
}

interface ExclaveControllerBridge {
    suspend fun syncOrgSubscriptionAndRules(
        subscriptionName: String,
        subscriptionUrl: String,
        allowlistDomains: List<String>,
        bypassPackages: List<String>,
        enforceBlockNonWhitelist: Boolean,
        enforcedPrefs: Map<String, String> = emptyMap(),
        blocklistDomains: List<String> = emptyList(),
        lockSelectedProxyToOrgGroup: Boolean = false,
        packagePolicies: List<OrgPackagePolicy> = emptyList(),
    ): Result<String>

    suspend fun applyManualRecommendedExclaveItems(
        recommendedDomains: List<String> = emptyList(),
        recommendedPrefs: Map<String, String> = emptyList<Pair<String, String>>().toMap(),
        packagePolicies: List<OrgPackagePolicy> = emptyList(),
        backupJson: String = "",
    ): Result<String> = Result.success("无需更新")

    suspend fun removeManualRecommendedExclaveItems(
        removeDomains: Boolean = true,
        removeAppRules: Boolean = false,
    ): Result<String> = Result.success("已清除")

    suspend fun isRecommendedDomainRuleActive(): Boolean = false

    suspend fun applyRecommendedGeoSplitPreset(
        bypassGeositeCn: Boolean = true,
        bypassGeoipCn: Boolean = true,
        bypassPrivateIp: Boolean = true,
        enableTrafficSniffing: Boolean = true,
        enableDnsRouting: Boolean = true,
        domainStrategy: String = "IPIfNonMatch",
        outboundDomainStrategyForDirect: String = "PreferIPv4",
    ): Result<String> = Result.success("已应用 GeoIP/DNS 智能直连分流")

    suspend fun removeRecommendedGeoSplit(): Result<String> = Result.success("已清除 GeoIP 推荐规则")

    suspend fun isRecommendedGeoSplitActive(): Boolean = false

    suspend fun syncNetworkBlockRules(): Result<Int> = Result.success(0)

    fun enumerateGlobalPreferences(): List<OrgConfigItem> = emptyList()
    fun applyOrgGlobalPreferences(prefs: Map<String, String>): Result<Int> = Result.success(0)

    fun captureCurrentGlobalPrefs(): Map<String, String> = emptyMap()
    fun restoreGlobalPrefsSnapshot(snapshot: Map<String, String>) {}

    suspend fun exportDiffStagingCapture(
        baselinePrefs: Map<String, String>,
        restoreBaselinePrefs: Boolean = true,
    ): Result<ExclaveStagingCapture> = Result.failure(UnsupportedOperationException("Not implemented"))

    suspend fun exportConfigBackupJson(
        includeProfiles: Boolean = true,
        includeRules: Boolean = true,
        includeSettings: Boolean = true,
    ): Result<String> = Result.failure(UnsupportedOperationException("Not implemented"))

    suspend fun importConfigBackupJson(
        backupJson: String,
        restoreProfiles: Boolean = true,
        restoreRules: Boolean = true,
        restoreSettings: Boolean = true,
        mergeWithPersonal: Boolean = false,
        lockMergedItems: Boolean = true,
        targetSlot: Int = 0, // 0 = TOP_ENFORCED, 1 = RECOMMENDED, 2 = BOTTOM_FALLBACK
    ): Result<String> = Result.failure(UnsupportedOperationException("Not implemented"))

    fun inspectConfigBackupJson(backupJson: String): ExclaveBackupSummary =
        ExclaveBackupSummary(valid = false, errorMessage = "Not implemented")

    fun filterBackupJsonRules(
        backupJson: String,
        includedRuleNames: Set<String>,
        includeProfiles: Boolean = true,
    ): Result<String> = Result.failure(UnsupportedOperationException("Not implemented"))

    suspend fun clearSlotBackupRules(targetSlot: Int): Result<Int> = Result.success(0)

    fun startTunnel(): Result<Unit>
    fun reloadTunnel(): Result<Unit>
    fun stopTunnel(): Result<Unit>
    fun isTunnelRunning(): Boolean
    fun currentNodeSummary(): String
    fun clearOrgManagedRoutingAndStop(): Result<Unit>
}

data class AppLockStatus(
    val isConfigured: Boolean = false,
    val hasPassword: Boolean = false,
    val totpEnabled: Boolean = false,
    val biometricsAllowed: Boolean = false,
    val lockWhenLeaving: Boolean = false,
)

interface AppLockBridge {
    val status: StateFlow<AppLockStatus>
    fun refreshStatus()
    fun verifyPassword(input: String): Boolean
    fun verifyTotp(code: String): Boolean = false
}

/**
 * Coordinates AppLock state across :app, :owndroid-app, and :exclave-app Activities
 * in the same process so internal Activity switches do not trigger duplicate unlock prompts,
 * while backgrounding the whole app re-locks when lockWhenLeaving == true.
 */
object AppLockSessionTracker {
    private val activeActivities: MutableSet<Any> =
        Collections.newSetFromMap(WeakHashMap())

    private val _isLocked = MutableStateFlow(false)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    @Volatile
    private var initialCheckDone: Boolean = false

    @Synchronized
    fun onActivityStarted(activityToken: Any, bridge: AppLockBridge?) {
        activeActivities.add(activityToken)
        bridge?.refreshStatus()
        val status = bridge?.status?.value
        if (status?.isConfigured == true) {
            if (!initialCheckDone) {
                initialCheckDone = true
                _isLocked.value = true
            }
        } else {
            initialCheckDone = false
            _isLocked.value = false
        }
    }

    @Synchronized
    fun onActivityStopped(activityToken: Any, isChangingConfigurations: Boolean, bridge: AppLockBridge?) {
        activeActivities.remove(activityToken)
        if (activeActivities.isEmpty() && !isChangingConfigurations) {
            bridge?.refreshStatus()
            if (bridge?.status?.value?.isConfigured == true && bridge.status.value.lockWhenLeaving) {
                _isLocked.value = true
            }
        }
    }

    @Synchronized
    fun onUnlocked() {
        initialCheckDone = true
        _isLocked.value = false
    }

    @Synchronized
    fun lockNow(bridge: AppLockBridge?) {
        bridge?.refreshStatus()
        if (bridge?.status?.value?.isConfigured == true) {
            initialCheckDone = true
            _isLocked.value = true
        }
    }

    @Synchronized
    fun syncAfterSettingsChanged(isConfigured: Boolean) {
        if (!isConfigured) {
            initialCheckDone = false
            _isLocked.value = false
        } else {
            initialCheckDone = true
        }
    }

    @Synchronized
    fun resetForTests() {
        activeActivities.clear()
        initialCheckDone = false
        _isLocked.value = false
    }
}

object OrgBridgeRegistry {
    @Volatile
    var deviceOwnerBridge: DeviceOwnerControllerBridge? = null

    @Volatile
    var exclaveBridge: ExclaveControllerBridge? = null

    @Volatile
    var appLockBridge: AppLockBridge? = null
}
