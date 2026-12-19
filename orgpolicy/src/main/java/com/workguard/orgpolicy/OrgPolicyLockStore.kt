package com.workguard.orgpolicy

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Multi-process aware persistent lock store shared between :app, :owndroid-app,
 * :exclave-app, and :installerx-app. Read-only locks ensure users can still self-manage
 * device policies in OwnDroid / Exclave EXCEPT parameters mandated by active org policy.
 */
object OrgPolicyLockStore {
    const val ORG_BLOCKLIST_RULE_NAME = "OrgPolicyBlocklist"
    const val ORG_ALLOWLIST_RULE_NAME = "OrgPolicyAllowlist"
    const val ORG_BLOCK_FALLBACK_RULE_NAME = "OrgPolicyBlockNonWhitelist"
    const val ORG_APP_BLOCK_RULE_NAME = "[ORG] App-Block"
    const val ORG_DISABLE_FAIL_BLOCK_RULE_NAME = "[ORG] DisableFailed-Block"
    const val ORG_APP_PROXY_RULE_NAME = "[ORG] App-Proxy"
    const val ORG_APP_DIRECT_RULE_NAME = "[ORG] App-Direct"
    const val ORG_LOCKED_GROUP_PREFIX = "[ORG] "
    const val ORG_LOCKED_RULE_PREFIX = "[ORG] "
    const val ORG_FALLBACK_RULE_PREFIX = "[ORG-FALLBACK] "

    const val ORG_REC_RULE_PREFIX = "[推荐] "
    const val ORG_REC_DOMAINS_RULE_NAME = "[推荐] 组织推荐分流"
    const val ORG_REC_GEOSITE_CN_RULE_NAME = "[推荐] 绕过中国大陆域名 (geosite:cn)"
    const val ORG_REC_GEOIP_CN_RULE_NAME = "[推荐] 绕过中国大陆 IP (geoip:cn)"
    const val ORG_REC_GEOIP_PRIVATE_RULE_NAME = "[推荐] 绕过局域网与私有地址 (geoip:private)"
    const val ORG_REC_APP_BLOCK_RULE_NAME = "[推荐] 应用阻断"
    const val ORG_REC_APP_PROXY_RULE_NAME = "[推荐] 应用代理"
    const val ORG_REC_APP_DIRECT_RULE_NAME = "[推荐] 应用直连"
    const val USER_NET_BLOCK_RULE_NAME = "[防火墙] 禁用联网"

    const val PKG_FLAG_SUSPEND = "suspend"
    const val PKG_FLAG_HIDE = "hide"
    const val PKG_FLAG_BLOCK_UNINSTALL = "block_uninstall"
    const val PKG_FLAG_DISABLE_USER_CONTROL = "disable_user_control"
    const val PKG_FLAG_DISABLE_METERED_DATA = "disable_metered_data"
    const val PKG_FLAG_KEEP_UNINSTALLED = "keep_uninstalled"
    const val PKG_FLAG_BLOCK_INSTALL = "block_install"

    const val PERMISSION_GRANT_STATE_DEFAULT = 0
    const val PERMISSION_GRANT_STATE_GRANTED = 1
    const val PERMISSION_GRANT_STATE_DENIED = 2

    private const val EXCLAVE_KEY_ROUTE_MODE = "routeMode"
    private const val EXCLAVE_ROUTE_MODE_RULE = "0"
    private const val EXCLAVE_KEY_TRAFFIC_SNIFFING = "trafficSniffing"
    private const val EXCLAVE_KEY_PROXY_APPS = "proxyApps"
    private const val EXCLAVE_KEY_BYPASS_MODE = "bypassMode"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val _state = MutableStateFlow(OrgLockState())
    val state: StateFlow<OrgLockState> = _state.asStateFlow()

    @Volatile
    private var lockFile: File? = null

    @Synchronized
    fun init(context: Context) {
        val storageCtx = if (android.os.Build.VERSION.SDK_INT >= 24 && !context.isDeviceProtectedStorage) {
            runCatching { context.createDeviceProtectedStorageContext() }.getOrDefault(context)
        } else {
            context
        }
        val file = File(storageCtx.filesDir, "workguard_org_lock_state.json")
        lockFile = file
        reloadFromDisk()
    }

    @Synchronized
    fun reloadFromDisk(): OrgLockState {
        val file = lockFile ?: return _state.value
        val loaded = if (file.exists()) {
            runCatching {
                json.decodeFromString<OrgLockState>(file.readText())
            }.getOrNull() ?: OrgLockState()
        } else {
            OrgLockState()
        }
        _state.value = loaded
        return loaded
    }

    @Synchronized
    private fun persist(updated: OrgLockState) {
        _state.value = updated
        val file = lockFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(updated))
            if (!tmp.renameTo(file)) {
                file.writeText(json.encodeToString(updated))
                tmp.delete()
            }
        }
    }

    fun applyOrgPolicy(policy: OrgGovernancePolicy, selfPackageName: String, summary: String) {
        val current = reloadFromDisk()
        val groupNames = buildSet {
            if (policy.subscriptionName.isNotBlank()) add(policy.subscriptionName)
            if (policy.subscriptionUrl.isNotBlank()) add("${ORG_LOCKED_GROUP_PREFIX}${policy.orgName.ifBlank { "Enterprise" }}")
        }

        val protectedPkgs = (policy.lockedProtectedPackages + selfPackageName)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableSet()

        val disabledPkgs = mutableSetOf<String>()
        val lockedPkgPolicies = linkedMapOf<String, OrgPackagePolicy>()
        val recPkgPolicies = linkedMapOf<String, OrgPackagePolicy>()

        for (raw in policy.packagePolicies) {
            val pkg = raw.packageName.trim()
            if (pkg.isEmpty()) continue
            val clean = raw.copy(packageName = pkg)
            if (clean.lockManagement) {
                val merged = mergePackagePolicy(lockedPkgPolicies[pkg], clean, lockManagement = true)
                lockedPkgPolicies[pkg] = merged
                if (merged.protectKeepAlive) protectedPkgs += pkg
                if (merged.suspend == true || merged.hide == true) {
                    disabledPkgs += pkg
                }
            } else {
                recPkgPolicies[pkg] = mergePackagePolicy(recPkgPolicies[pkg], clean, lockManagement = false)
            }
        }

        for (raw in policy.telemetryBlacklist) {
            val pkg = raw.trim()
            if (pkg.isEmpty() || protectedPkgs.contains(pkg)) continue
            val existingLocked = lockedPkgPolicies[pkg]
            val explicitRec = recPkgPolicies[pkg]
            // Only keep telemetryBlacklist in recommended tier if admin didn't set a locked policy on pkg
            // and explicitly placed pkg in recommended list (without non-blacklist-only overrides)
            if (existingLocked == null && explicitRec != null &&
                (explicitRec.suspend != null || explicitRec.hide != null ||
                    (explicitRec.trafficMode == OrgAppTrafficMode.NONE && explicitRec.permissionGrants.isEmpty()))
            ) {
                recPkgPolicies[pkg] = explicitRec.copy(
                    suspend = explicitRec.suspend ?: true,
                    hide = explicitRec.hide ?: true,
                )
                continue
            }
            val next = (existingLocked ?: OrgPackagePolicy(packageName = pkg, lockManagement = true)).copy(
                packageName = pkg,
                suspend = existingLocked?.suspend ?: true,
                hide = existingLocked?.hide ?: true,
                lockManagement = true,
            )
            lockedPkgPolicies[pkg] = next
            if (next.suspend == true || next.hide == true) {
                disabledPkgs += pkg
            }
        }

        for (pkg in protectedPkgs.toList()) {
            val existing = lockedPkgPolicies[pkg]
            lockedPkgPolicies[pkg] = (existing ?: OrgPackagePolicy(packageName = pkg, lockManagement = true)).copy(
                packageName = pkg,
                suspend = existing?.suspend ?: false,
                hide = existing?.hide ?: false,
                blockUninstall = existing?.blockUninstall ?: true,
                disableUserControl = existing?.disableUserControl ?: true,
                protectKeepAlive = true,
                lockManagement = true,
            )
        }

        for (raw in policy.blockedPackages) {
            val pkg = raw.trim()
            if (pkg.isEmpty() || protectedPkgs.contains(pkg)) continue
            val existing = lockedPkgPolicies[pkg]
            lockedPkgPolicies[pkg] = (existing ?: OrgPackagePolicy(packageName = pkg, lockManagement = true)).copy(
                blockInstall = true,
                lockManagement = true,
            )
        }

        val blockedInstalls = buildSet {
            addAll(policy.blockedPackages.map { it.trim() }.filter { it.isNotEmpty() })
            lockedPkgPolicies.values.filter { it.blockInstall && it.lockManagement }.forEach { add(it.packageName) }
        }

        val lockedVpnProxy = lockedPkgPolicies.values
            .filter { it.trafficMode == OrgAppTrafficMode.VPN_PROXY }
            .map { it.packageName }
            .toSet()

        val lockedVpnBypass = buildSet {
            policy.bypassPackages.map { it.trim() }.filter { it.isNotEmpty() }.forEach { pkg ->
                val recTraffic = recPkgPolicies[pkg]?.trafficMode
                if (recTraffic != OrgAppTrafficMode.VPN_PROXY && recTraffic != OrgAppTrafficMode.VPN_BYPASS) {
                    add(pkg)
                }
            }
            lockedPkgPolicies.values
                .filter { it.trafficMode == OrgAppTrafficMode.VPN_BYPASS }
                .forEach { add(it.packageName) }
        }.filterNot { it in lockedVpnProxy }.toSet()

        // Field-level shadowing: strip individual recommended fields already enforced on the same package,
        // while preserving any unshadowed recommended flags, traffic mode, or permission grants.
        val shadowedRecPolicies = linkedMapOf<String, OrgPackagePolicy>()
        for ((pkg, rec) in recPkgPolicies) {
            val filtered = shadowRecommendedPolicy(
                rec = rec,
                locked = lockedPkgPolicies[pkg],
                protectedPkgs = protectedPkgs,
                disabledPkgs = disabledPkgs,
                lockedVpnProxy = lockedVpnProxy,
                lockedVpnBypass = lockedVpnBypass,
            )
            if (filtered != null) {
                shadowedRecPolicies[pkg] = filtered
            }
        }
        recPkgPolicies.clear()
        recPkgPolicies.putAll(shadowedRecPolicies)

        val recVpnProxy = recPkgPolicies.values
            .filter { it.trafficMode == OrgAppTrafficMode.VPN_PROXY }
            .map { it.packageName }
            .filterNot { it in lockedVpnProxy || it in lockedVpnBypass }
            .toSet()

        val recVpnBypass = recPkgPolicies.values
            .filter { it.trafficMode == OrgAppTrafficMode.VPN_BYPASS }
            .map { it.packageName }
            .filterNot { it in lockedVpnProxy || it in lockedVpnBypass || it in recVpnProxy }
            .toSet()

        val hasLockedAppBlock = lockedPkgPolicies.values.any { it.trafficMode == OrgAppTrafficMode.ROUTE_BLOCK }
        val hasLockedAppProxy = lockedPkgPolicies.values.any { it.trafficMode == OrgAppTrafficMode.ROUTE_PROXY }
        val hasLockedAppDirect = lockedPkgPolicies.values.any { it.trafficMode == OrgAppTrafficMode.ROUTE_DIRECT }

        val explicitTop = policy.lockedTopRuleNames.map { it.trim() }.filter { it.isNotEmpty() }
        val explicitFallback = policy.lockedFallbackRuleNames.map { it.trim() }.filter { it.isNotEmpty() }
        val explicitRec = policy.recommendedRuleNames.map { it.trim() }.filter { it.isNotEmpty() }

        val topRuleNames = buildSet {
            addAll(explicitTop)
            if (policy.blocklistDomains.isNotEmpty()) add(ORG_BLOCKLIST_RULE_NAME)
            if (policy.allowlistDomains.isNotEmpty()) add(ORG_ALLOWLIST_RULE_NAME)
            if (hasLockedAppBlock) add(ORG_APP_BLOCK_RULE_NAME)
            if (hasLockedAppProxy) add(ORG_APP_PROXY_RULE_NAME)
            if (hasLockedAppDirect) add(ORG_APP_DIRECT_RULE_NAME)
            if (current.networkBlockedFallbackPackages.any { pkg ->
                    pkg in disabledPkgs ||
                        lockedPkgPolicies[pkg]?.let { it.suspend == true || it.hide == true || it.blockNetworkOnDisableFail } == true
                }
            ) {
                add(ORG_DISABLE_FAIL_BLOCK_RULE_NAME)
            }
        }

        val fallbackRuleNames = buildSet {
            addAll(explicitFallback)
            if (policy.enforceBlockNonWhitelist) add(ORG_BLOCK_FALLBACK_RULE_NAME)
        }.filterNot { it in topRuleNames }.toSet()

        val recRuleNames = buildSet {
            addAll(explicitRec)
            if (policy.recommendedDomains.isNotEmpty()) add(ORG_REC_DOMAINS_RULE_NAME)
        }.filterNot { it in topRuleNames || it in fallbackRuleNames }.toSet()

        val allLockedRuleNames = topRuleNames + fallbackRuleNames

        // Only keep recommended restrictions/options that are not shadowed by locked ones
        val lockedRestSet = policy.enforcedRestrictions.toSet()
        val recRestSet = policy.recommendedRestrictions.map { it.trim() }.filter { it.isNotEmpty() && it !in lockedRestSet }.toSet()
        val recSysMap = policy.recommendedSystemOptions.filterKeys { it !in policy.enforcedSystemOptions }
        val recExclaveMap = policy.recommendedExclavePrefs.filterKeys { it !in policy.enforcedExclavePrefs }

        persist(
            current.copy(
                activePolicyId = policy.policyId,
                orgName = policy.orgName,
                policyVersion = policy.version,
                lastSyncedEpochSec = System.currentTimeMillis() / 1000L,
                subscriptionName = policy.subscriptionName,
                subscriptionUrl = policy.subscriptionUrl,
                lockSelectedProxyToOrgGroup = policy.lockSelectedProxyToOrgGroup,
                blocklistDomains = policy.blocklistDomains,
                allowlistDomains = policy.allowlistDomains,
                recommendedDomains = policy.recommendedDomains,
                enforceBlockNonWhitelist = policy.enforceBlockNonWhitelist,
                alwaysOnVpnLockdown = policy.alwaysOnVpnLockdown,
                lockedRestrictions = lockedRestSet,
                lockedSystemOptions = policy.enforcedSystemOptions,
                lockedExclavePrefs = policy.enforcedExclavePrefs,
                recommendedRestrictions = recRestSet,
                recommendedSystemOptions = recSysMap,
                recommendedExclavePrefs = recExclaveMap,
                recommendedPackagePolicies = recPkgPolicies.values.toList(),
                lockedProtectedPackages = protectedPkgs,
                lockedDisabledPackages = disabledPkgs,
                lockedPackagePolicies = lockedPkgPolicies,
                lockedVpnProxyPackages = lockedVpnProxy,
                lockedVpnBypassPackages = lockedVpnBypass,
                recommendedVpnProxyPackages = recVpnProxy,
                recommendedVpnBypassPackages = recVpnBypass,
                lockedExclaveGroupNames = groupNames,
                lockedExclaveRuleNames = allLockedRuleNames,
                lockedTopRuleNames = topRuleNames,
                lockedFallbackRuleNames = fallbackRuleNames,
                recommendedRuleNames = recRuleNames,
                blockedInstallPackages = blockedInstalls,
                allowThirdPartySideload = policy.allowThirdPartySideload,
                exitWipeSideloaded = policy.exitWipeSideloaded,
                lastSyncSummary = summary,
            )
        )
    }

    fun updateLastSyncSummary(summary: String) {
        val current = reloadFromDisk()
        persist(current.copy(lastSyncSummary = summary))
    }

    fun buildEffectivePackagePolicies(state: OrgLockState = reloadFromDisk()): List<OrgPackagePolicy> {
        return state.lockedPackagePolicies.values.filter { it.lockManagement }
    }

    fun getLockedPackagePolicy(packageName: String): OrgPackagePolicy? {
        val s = reloadFromDisk()
        if (s.activePolicyId.isBlank()) return null
        return s.lockedPackagePolicies[packageName]
    }

    fun getRecommendedPackagePolicy(
        packageName: String,
        state: OrgLockState = reloadFromDisk(),
    ): OrgPackagePolicy? {
        if (state.activePolicyId.isBlank()) return null
        val rec = state.recommendedPackagePolicies.firstOrNull { it.packageName == packageName } ?: return null
        return filterUnshadowedRecommendedPackagePolicy(rec, state)
    }

    fun filterUnshadowedRecommendedPackagePolicy(
        rec: OrgPackagePolicy,
        state: OrgLockState = reloadFromDisk(),
    ): OrgPackagePolicy? {
        if (rec.packageName.isBlank()) return null
        return shadowRecommendedPolicy(
            rec = rec,
            locked = state.lockedPackagePolicies[rec.packageName],
            protectedPkgs = state.lockedProtectedPackages,
            disabledPkgs = state.lockedDisabledPackages,
            lockedVpnProxy = state.lockedVpnProxyPackages,
            lockedVpnBypass = state.lockedVpnBypassPackages,
        )
    }

    fun mergePackagePolicy(
        existing: OrgPackagePolicy?,
        incoming: OrgPackagePolicy,
        lockManagement: Boolean,
    ): OrgPackagePolicy {
        val mergedPerms = buildMap {
            existing?.permissionGrants?.forEach { (perm, grantState) ->
                val cleanPerm = perm.trim()
                if (cleanPerm.isNotEmpty() && grantState in 0..2) put(cleanPerm, grantState)
            }
            incoming.permissionGrants.forEach { (perm, grantState) ->
                val cleanPerm = perm.trim()
                if (cleanPerm.isNotEmpty() && grantState in 0..2) put(cleanPerm, grantState)
            }
        }
        return OrgPackagePolicy(
            packageName = incoming.packageName,
            suspend = incoming.suspend ?: existing?.suspend,
            hide = incoming.hide ?: existing?.hide,
            blockUninstall = incoming.blockUninstall ?: existing?.blockUninstall,
            disableUserControl = incoming.disableUserControl ?: existing?.disableUserControl,
            disableMeteredData = incoming.disableMeteredData ?: existing?.disableMeteredData,
            keepAfterUninstall = incoming.keepAfterUninstall ?: existing?.keepAfterUninstall,
            blockInstall = if (lockManagement) (existing?.blockInstall == true || incoming.blockInstall) else false,
            protectKeepAlive = if (lockManagement) (existing?.protectKeepAlive == true || incoming.protectKeepAlive) else false,
            lockManagement = lockManagement,
            trafficMode = if (incoming.trafficMode != OrgAppTrafficMode.NONE) {
                incoming.trafficMode
            } else {
                existing?.trafficMode ?: OrgAppTrafficMode.NONE
            },
            blockNetworkOnDisableFail = (existing?.blockNetworkOnDisableFail == true) || incoming.blockNetworkOnDisableFail,
            permissionGrants = mergedPerms,
        )
    }

    private fun shadowRecommendedPolicy(
        rec: OrgPackagePolicy,
        locked: OrgPackagePolicy?,
        protectedPkgs: Set<String>,
        disabledPkgs: Set<String>,
        lockedVpnProxy: Set<String>,
        lockedVpnBypass: Set<String>,
    ): OrgPackagePolicy? {
        val pkg = rec.packageName.trim()
        if (pkg.isEmpty()) return null
        val isProtected = pkg in protectedPkgs
        val isDisabled = pkg in disabledPkgs
        val lockedActive = locked?.takeIf { it.lockManagement }

        val nextSuspend = if (isProtected || isDisabled || lockedActive?.suspend != null) null else rec.suspend
        val nextHide = if (isProtected || isDisabled || lockedActive?.hide != null) null else rec.hide
        val nextBlockUninstall = if (isProtected || lockedActive?.protectKeepAlive == true || lockedActive?.blockUninstall != null) null else rec.blockUninstall
        val nextDisableUserControl = if (isProtected || lockedActive?.protectKeepAlive == true || lockedActive?.disableUserControl != null) null else rec.disableUserControl
        val nextDisableMeteredData = if (lockedActive?.disableMeteredData != null) null else rec.disableMeteredData
        val nextKeepAfterUninstall = if (lockedActive?.keepAfterUninstall != null) null else rec.keepAfterUninstall
        val nextBlockNetOnFail = rec.blockNetworkOnDisableFail &&
            (nextSuspend == true || nextHide == true) &&
            !(lockedActive?.blockNetworkOnDisableFail == true)

        val lockedHasTraffic = lockedActive != null && lockedActive.trafficMode != OrgAppTrafficMode.NONE
        val lockedVpnTaken = pkg in lockedVpnProxy || pkg in lockedVpnBypass
        val isRecVpnMode = rec.trafficMode == OrgAppTrafficMode.VPN_PROXY || rec.trafficMode == OrgAppTrafficMode.VPN_BYPASS
        val nextTraffic = if (lockedHasTraffic || (isRecVpnMode && lockedVpnTaken)) {
            OrgAppTrafficMode.NONE
        } else {
            rec.trafficMode
        }

        val lockedPerms = lockedActive?.permissionGrants.orEmpty()
        val nextPerms = rec.permissionGrants
            .mapKeys { it.key.trim() }
            .filterKeys { it.isNotEmpty() && it !in lockedPerms }
            .filterValues { it in 0..2 }

        val filtered = OrgPackagePolicy(
            packageName = pkg,
            suspend = nextSuspend,
            hide = nextHide,
            blockUninstall = nextBlockUninstall,
            disableUserControl = nextDisableUserControl,
            disableMeteredData = nextDisableMeteredData,
            keepAfterUninstall = nextKeepAfterUninstall,
            blockInstall = false,
            protectKeepAlive = false,
            lockManagement = false,
            trafficMode = nextTraffic,
            blockNetworkOnDisableFail = nextBlockNetOnFail,
            permissionGrants = nextPerms,
        )
        return filtered.takeIf { it.hasAnyControlledBehavior(includeEnforcedOnly = false) }
    }

    fun isPackagePermissionLockedByOrg(
        packageName: String,
        permission: String,
        state: OrgLockState = reloadFromDisk(),
    ): Boolean {
        if (state.activePolicyId.isBlank()) return false
        val policy = state.lockedPackagePolicies[packageName] ?: return false
        return policy.lockManagement && policy.permissionGrants.containsKey(permission)
    }

    fun getLockedPackagePermissionState(
        packageName: String,
        permission: String,
        state: OrgLockState = reloadFromDisk(),
    ): Int? {
        if (state.activePolicyId.isBlank()) return null
        return state.lockedPackagePolicies[packageName]?.takeIf { it.lockManagement }?.permissionGrants?.get(permission)
    }

    fun getRecommendedPackagePermissionState(
        packageName: String,
        permission: String,
        state: OrgLockState = reloadFromDisk(),
    ): Int? {
        if (state.activePolicyId.isBlank()) return null
        if (isPackagePermissionLockedByOrg(packageName, permission, state)) return null
        return getRecommendedPackagePolicy(packageName, state)
            ?.permissionGrants
            ?.get(permission)
    }

    fun isPackageTrafficLockedByOrg(
        packageName: String,
        state: OrgLockState = reloadFromDisk(),
    ): Boolean {
        if (state.activePolicyId.isBlank()) return false
        if (packageName in state.lockedVpnProxyPackages || packageName in state.lockedVpnBypassPackages) return true
        val locked = state.lockedPackagePolicies[packageName] ?: return false
        return locked.lockManagement && locked.trafficMode != OrgAppTrafficMode.NONE
    }

    fun isPackageFlagLockedByOrg(packageName: String, flagKey: String): Boolean {
        val s = reloadFromDisk()
        if (s.lockedProtectedPackages.contains(packageName)) {
            if (flagKey == PKG_FLAG_SUSPEND ||
                flagKey == PKG_FLAG_HIDE ||
                flagKey == PKG_FLAG_BLOCK_UNINSTALL ||
                flagKey == PKG_FLAG_DISABLE_USER_CONTROL
            ) return true
        }
        val policy = s.lockedPackagePolicies[packageName]
        if (s.activePolicyId.isNotBlank() && policy != null) {
            if (!policy.lockManagement) return false
            val hasExplicit = when (flagKey) {
                PKG_FLAG_SUSPEND -> policy.suspend != null
                PKG_FLAG_HIDE -> policy.hide != null
                PKG_FLAG_BLOCK_UNINSTALL -> policy.blockUninstall != null || policy.protectKeepAlive
                PKG_FLAG_DISABLE_USER_CONTROL -> policy.disableUserControl != null || policy.protectKeepAlive
                PKG_FLAG_DISABLE_METERED_DATA -> policy.disableMeteredData != null
                PKG_FLAG_KEEP_UNINSTALLED -> policy.keepAfterUninstall != null
                PKG_FLAG_BLOCK_INSTALL -> policy.blockInstall
                else -> false
            }
            if (hasExplicit) return true
        }
        return when (flagKey) {
            PKG_FLAG_SUSPEND, PKG_FLAG_HIDE -> s.lockedDisabledPackages.contains(packageName)
            PKG_FLAG_BLOCK_INSTALL -> s.blockedInstallPackages.contains(packageName)
            else -> false
        }
    }

    fun isPackageActionLockedByOrg(packageName: String): Boolean {
        val s = reloadFromDisk()
        if (s.lockedProtectedPackages.contains(packageName)) return true
        val policy = s.lockedPackagePolicies[packageName] ?: return false
        return s.activePolicyId.isNotBlank() && policy.lockManagement &&
            (policy.protectKeepAlive || policy.blockUninstall == true || policy.disableUserControl == true)
    }

    fun isRestrictionLockedByOrg(restrictionKey: String): Boolean {
        return reloadFromDisk().lockedRestrictions.contains(restrictionKey)
    }

    fun isSystemOptionLockedByOrg(optionKey: String): Boolean {
        val s = reloadFromDisk()
        return s.activePolicyId.isNotBlank() && s.lockedSystemOptions.containsKey(optionKey)
    }

    fun shouldEnforceTrafficSniffing(state: OrgLockState = reloadFromDisk()): Boolean {
        return state.activePolicyId.isNotBlank() &&
            (state.blocklistDomains.isNotEmpty() || state.allowlistDomains.isNotEmpty())
    }

    fun isExclavePrefLockedByOrg(prefKey: String): Boolean {
        val s = reloadFromDisk()
        if (s.activePolicyId.isBlank()) return false
        if (prefKey == EXCLAVE_KEY_ROUTE_MODE && (s.lockedExclaveRuleNames.isNotEmpty() ||
                s.blocklistDomains.isNotEmpty() || s.allowlistDomains.isNotEmpty() || s.enforceBlockNonWhitelist)
        ) return true
        if (prefKey == EXCLAVE_KEY_TRAFFIC_SNIFFING && shouldEnforceTrafficSniffing(s)) return true
        if ((prefKey == EXCLAVE_KEY_PROXY_APPS || prefKey == EXCLAVE_KEY_BYPASS_MODE) &&
            getLockedVpnBypassMode(s) != null
        ) return true
        return s.lockedExclavePrefs.containsKey(prefKey)
    }

    fun getLockedExclavePrefValue(prefKey: String): String? {
        val s = reloadFromDisk()
        if (s.activePolicyId.isBlank()) return null
        if (prefKey == EXCLAVE_KEY_ROUTE_MODE && (s.lockedExclaveRuleNames.isNotEmpty() ||
                s.blocklistDomains.isNotEmpty() || s.allowlistDomains.isNotEmpty() || s.enforceBlockNonWhitelist)
        ) {
            return EXCLAVE_ROUTE_MODE_RULE
        }
        if (prefKey == EXCLAVE_KEY_TRAFFIC_SNIFFING && shouldEnforceTrafficSniffing(s)) {
            return "true"
        }
        val vpnBypass = getLockedVpnBypassMode(s)
        if (vpnBypass != null) {
            if (prefKey == EXCLAVE_KEY_PROXY_APPS) return "true"
            if (prefKey == EXCLAVE_KEY_BYPASS_MODE) return vpnBypass.toString()
        }
        return s.lockedExclavePrefs[prefKey]
    }

    fun isPackageControlLockedByOrg(packageName: String): Boolean {
        val s = reloadFromDisk()
        if (s.lockedProtectedPackages.contains(packageName) || s.lockedDisabledPackages.contains(packageName)) {
            return true
        }
        val policy = s.lockedPackagePolicies[packageName]
        return s.activePolicyId.isNotBlank() && policy != null && policy.lockManagement
    }

    fun isAlwaysOnVpnLockedByOrg(): Boolean {
        val s = reloadFromDisk()
        return s.activePolicyId.isNotBlank() && s.alwaysOnVpnLockdown
    }

    fun shouldLockSelectedProxyToOrgGroup(): Boolean {
        val s = reloadFromDisk()
        return s.activePolicyId.isNotBlank() && s.lockSelectedProxyToOrgGroup && s.lockedExclaveGroupNames.isNotEmpty()
    }

    /**
     * Returns locked bypass mode (`true` = VPN bypass mode, `false` = VPN allowlist/proxy mode),
     * or `null` if organization does not lock per-app VPN app mode.
     */
    fun getLockedVpnBypassMode(state: OrgLockState = reloadFromDisk()): Boolean? {
        if (state.activePolicyId.isBlank()) return null
        return when {
            state.lockedVpnProxyPackages.isNotEmpty() -> false
            state.lockedVpnBypassPackages.isNotEmpty() -> true
            else -> null
        }
    }

    fun getRecommendedVpnBypassMode(state: OrgLockState = reloadFromDisk()): Boolean? {
        if (state.activePolicyId.isBlank()) return null
        return when {
            state.recommendedVpnProxyPackages.isNotEmpty() -> false
            state.recommendedVpnBypassPackages.isNotEmpty() -> true
            else -> null
        }
    }

    fun getLockedVpnAppPackages(state: OrgLockState = reloadFromDisk()): Set<String> {
        if (state.activePolicyId.isBlank()) return emptySet()
        return when (getLockedVpnBypassMode(state)) {
            false -> state.lockedVpnProxyPackages
            true -> state.lockedVpnBypassPackages
            null -> emptySet()
        }
    }

    fun isVpnAppLockedByOrg(packageName: String): Boolean {
        val clean = packageName.trim()
        if (clean.isEmpty()) return false
        val s = reloadFromDisk()
        if (s.activePolicyId.isBlank()) return false
        return clean in s.lockedVpnProxyPackages || clean in s.lockedVpnBypassPackages
    }

    fun hasVpnModeConflict(policies: List<OrgPackagePolicy>): Boolean {
        val hasProxy = policies.any { it.trafficMode == OrgAppTrafficMode.VPN_PROXY }
        val hasBypass = policies.any { it.trafficMode == OrgAppTrafficMode.VPN_BYPASS }
        return hasProxy && hasBypass
    }

    /**
     * Preserves user's personal per-app selections in [existingIndividual] while inserting org-locked
     * packages for [effectiveBypass] (`true` = bypass VPN, `false` = proxy through VPN) and preventing
     * conflicting org packages—or personal selections from a previously inverted [previousBypass] mode—
     * from silently inverting behavior.
     */
    fun mergeVpnIndividualPackages(
        existingIndividual: String,
        effectiveBypass: Boolean,
        state: OrgLockState = reloadFromDisk(),
        previousBypass: Boolean? = null,
    ): List<String> {
        val existingList = existingIndividual.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (state.activePolicyId.isBlank()) return existingList.distinct()
        val required = if (effectiveBypass) state.lockedVpnBypassPackages else state.lockedVpnProxyPackages
        val forbidden = if (effectiveBypass) state.lockedVpnProxyPackages else state.lockedVpnBypassPackages
        val modeFlipped = previousBypass != null && previousBypass != effectiveBypass
        return buildList {
            if (!modeFlipped) {
                for (pkg in existingList) {
                    if (pkg !in forbidden) add(pkg)
                }
            }
            for (pkg in required) {
                add(pkg)
            }
        }.distinct()
    }

    fun isExclaveGroupLockedByOrg(groupName: String?, subscriptionLink: String?): Boolean {
        val s = reloadFromDisk()
        if (s.activePolicyId.isBlank()) return false
        if (!groupName.isNullOrBlank() && s.lockedExclaveGroupNames.contains(groupName)) return true
        if (!subscriptionLink.isNullOrBlank() && subscriptionLink == s.subscriptionUrl) return true
        return false
    }

    fun isReservedOrgRuleName(ruleName: String?): Boolean {
        val name = ruleName?.trim().orEmpty()
        if (name.isEmpty()) return false
        if (name == ORG_BLOCKLIST_RULE_NAME ||
            name == ORG_ALLOWLIST_RULE_NAME ||
            name == ORG_BLOCK_FALLBACK_RULE_NAME ||
            name.startsWith(ORG_LOCKED_RULE_PREFIX) ||
            name.startsWith(ORG_FALLBACK_RULE_PREFIX)
        ) {
            return true
        }
        val s = reloadFromDisk()
        return s.activePolicyId.isNotBlank() &&
            (s.lockedTopRuleNames.contains(name) || s.lockedFallbackRuleNames.contains(name))
    }

    fun getRuleTier(ruleName: String?): OrgRuleTier {
        if (ruleName.isNullOrBlank()) return OrgRuleTier.USER_CUSTOM
        if (ruleName == USER_NET_BLOCK_RULE_NAME) return OrgRuleTier.USER_CUSTOM
        val s = reloadFromDisk()
        if (s.activePolicyId.isBlank()) return OrgRuleTier.USER_CUSTOM

        // 1. 显式三槽锁定集合（最高优先级，互不重叠）
        if (s.lockedTopRuleNames.contains(ruleName)) return OrgRuleTier.TOP_ENFORCED
        if (s.lockedFallbackRuleNames.contains(ruleName)) return OrgRuleTier.BOTTOM_FALLBACK
        if (s.recommendedRuleNames.contains(ruleName)) return OrgRuleTier.RECOMMENDED

        // 2. 兼容历史固定名称与前缀判定
        if ((s.enforceBlockNonWhitelist && ruleName == ORG_BLOCK_FALLBACK_RULE_NAME) ||
            ruleName.startsWith(ORG_FALLBACK_RULE_PREFIX)
        ) {
            return OrgRuleTier.BOTTOM_FALLBACK
        }

        if (s.lockedExclaveRuleNames.contains(ruleName) ||
            ruleName.startsWith(ORG_LOCKED_RULE_PREFIX) ||
            (s.blocklistDomains.isNotEmpty() && ruleName == ORG_BLOCKLIST_RULE_NAME) ||
            (s.allowlistDomains.isNotEmpty() && ruleName == ORG_ALLOWLIST_RULE_NAME) ||
            ruleName == ORG_APP_BLOCK_RULE_NAME ||
            ruleName == ORG_DISABLE_FAIL_BLOCK_RULE_NAME ||
            ruleName == ORG_APP_PROXY_RULE_NAME ||
            ruleName == ORG_APP_DIRECT_RULE_NAME
        ) {
            return OrgRuleTier.TOP_ENFORCED
        }

        if (ruleName.startsWith(ORG_REC_RULE_PREFIX)) {
            return OrgRuleTier.RECOMMENDED
        }

        return OrgRuleTier.USER_CUSTOM
    }

    fun isExclaveRuleLockedByOrg(ruleName: String?): Boolean {
        val tier = getRuleTier(ruleName)
        return tier == OrgRuleTier.TOP_ENFORCED || tier == OrgRuleTier.BOTTOM_FALLBACK
    }

    fun isOrgTopPriorityRule(ruleName: String?): Boolean = getRuleTier(ruleName) == OrgRuleTier.TOP_ENFORCED

    fun isOrgBottomFallbackRule(ruleName: String?): Boolean = getRuleTier(ruleName) == OrgRuleTier.BOTTOM_FALLBACK

    fun isOrgRecommendedRule(ruleName: String?): Boolean = getRuleTier(ruleName) == OrgRuleTier.RECOMMENDED

    fun orgTopRulePriority(ruleName: String?): Int = when (ruleName) {
        ORG_BLOCKLIST_RULE_NAME -> 0
        ORG_APP_BLOCK_RULE_NAME -> 1
        ORG_DISABLE_FAIL_BLOCK_RULE_NAME -> 2
        ORG_ALLOWLIST_RULE_NAME -> 3
        ORG_APP_PROXY_RULE_NAME -> 4
        ORG_APP_DIRECT_RULE_NAME -> 5
        else -> 6
    }

    private fun isPackageDisableLocked(pkg: String, state: OrgLockState): Boolean {
        if (state.activePolicyId.isBlank()) return false
        if (pkg in state.lockedDisabledPackages) return true
        val locked = state.lockedPackagePolicies[pkg] ?: return false
        return locked.lockManagement && (locked.suspend == true || locked.hide == true || locked.blockNetworkOnDisableFail)
    }

    fun recordDisableOutcome(
        failedPackages: Set<String>,
        fallbackNetworkBlockPackages: Set<String>,
        clearedSuccessPackages: Set<String> = emptySet(),
    ) {
        val current = reloadFromDisk()
        val nextFailed = (current.disableFailedPackages - clearedSuccessPackages) + failedPackages
        val nextFallback = (current.networkBlockedFallbackPackages - clearedSuccessPackages) + fallbackNetworkBlockPackages
        val nextLockedRules = current.lockedExclaveRuleNames.toMutableSet()
        val hasLockedFallback = nextFallback.any { isPackageDisableLocked(it, current) }
        if (hasLockedFallback && current.activePolicyId.isNotBlank()) {
            nextLockedRules += ORG_DISABLE_FAIL_BLOCK_RULE_NAME
        } else {
            nextLockedRules -= ORG_DISABLE_FAIL_BLOCK_RULE_NAME
        }
        persist(
            current.copy(
                disableFailedPackages = nextFailed,
                networkBlockedFallbackPackages = nextFallback,
                lockedExclaveRuleNames = nextLockedRules,
            )
        )
    }

    fun setUserNetworkBlockedPackage(packageName: String, blocked: Boolean) {
        val clean = packageName.trim()
        if (clean.isEmpty()) return
        val current = reloadFromDisk()
        val nextUser = if (blocked) {
            current.userNetworkBlockedPackages + clean
        } else {
            current.userNetworkBlockedPackages - clean
        }
        persist(current.copy(userNetworkBlockedPackages = nextUser))
    }

    fun getEffectiveLockedFallbackNetworkBlockPackages(state: OrgLockState = reloadFromDisk()): Set<String> {
        return state.networkBlockedFallbackPackages.filter { pkg ->
            isPackageDisableLocked(pkg, state)
        }.toSet()
    }

    fun getEffectiveUserNetworkBlockedPackages(state: OrgLockState = reloadFromDisk()): Set<String> {
        val unlockedFallback = state.networkBlockedFallbackPackages.filter { pkg ->
            !isPackageDisableLocked(pkg, state)
        }
        return (state.userNetworkBlockedPackages + unlockedFallback).toSet()
    }

    fun isPackageNetworkBlocked(packageName: String, state: OrgLockState = reloadFromDisk()): Boolean {
        val policy = state.lockedPackagePolicies[packageName]
        return (policy?.trafficMode == OrgAppTrafficMode.ROUTE_BLOCK) ||
            (packageName in state.networkBlockedFallbackPackages) ||
            (packageName in state.userNetworkBlockedPackages)
    }

    fun isInstallBlockedByOrg(packageName: String): Boolean {
        val s = reloadFromDisk()
        if (!s.allowThirdPartySideload && s.activePolicyId.isNotBlank()) return true
        if (s.blockedInstallPackages.contains(packageName)) return true
        val p = s.lockedPackagePolicies[packageName]
        return s.activePolicyId.isNotBlank() && p != null && p.lockManagement && p.blockInstall
    }

    fun recordSideloadedPackage(packageName: String) {
        if (packageName.isBlank()) return
        val current = reloadFromDisk()
        persist(current.copy(sideloadedPackages = current.sideloadedPackages + packageName))
    }

    fun getSideloadedPackages(): Set<String> = reloadFromDisk().sideloadedPackages

    fun updateKeepAliveHeartbeat(epochSec: Long = System.currentTimeMillis() / 1000L) {
        val current = reloadFromDisk()
        persist(current.copy(keepAliveHeartbeatEpochSec = epochSec))
    }

    fun updateExclaveLocks(
        groupNames: Set<String>,
        ruleNames: Set<String>,
        topRuleNames: Set<String> = emptySet(),
        fallbackRuleNames: Set<String> = emptySet(),
        recRuleNames: Set<String> = emptySet(),
        replaceTop: Boolean = false,
        replaceFallback: Boolean = false,
        replaceRec: Boolean = false,
    ) {
        val current = reloadFromDisk()
        val cleanTopIn = topRuleNames.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val cleanFallbackIn = fallbackRuleNames.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val cleanRecIn = recRuleNames.map { it.trim() }.filter { it.isNotEmpty() }.toSet()

        val nextTop = if (replaceTop) {
            cleanTopIn
        } else {
            (current.lockedTopRuleNames + cleanTopIn) - cleanFallbackIn - cleanRecIn
        }
        val nextFallback = if (replaceFallback) {
            cleanFallbackIn - nextTop
        } else {
            (current.lockedFallbackRuleNames + cleanFallbackIn) - nextTop - cleanRecIn
        }
        val nextRec = if (replaceRec) {
            cleanRecIn - nextTop - nextFallback
        } else {
            (current.recommendedRuleNames + cleanRecIn) - nextTop - nextFallback
        }
        val cleanExtraLocked = ruleNames.map { it.trim() }.filter { it.isNotEmpty() && it !in nextRec }.toSet()
        val nextAllLocked = if (replaceTop || replaceFallback) {
            (nextTop + nextFallback).toSet()
        } else {
            (cleanExtraLocked + nextTop + nextFallback).toSet()
        }

        persist(
            current.copy(
                lockedExclaveGroupNames = groupNames,
                lockedExclaveRuleNames = nextAllLocked,
                lockedTopRuleNames = nextTop,
                lockedFallbackRuleNames = nextFallback,
                recommendedRuleNames = nextRec,
            )
        )
    }

    fun clearAllOrgLocksForDowner() {
        val current = reloadFromDisk()
        persist(
            OrgLockState(
                userNetworkBlockedPackages = current.userNetworkBlockedPackages,
                lastSyncSummary = "已通过安全退出解除全部组织策略锁定",
            )
        )
    }

    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

    fun isValidPackageName(raw: String): Boolean {
        val clean = raw.trim()
        return clean.length in 3..255 && PACKAGE_NAME_REGEX.matches(clean)
    }
}
