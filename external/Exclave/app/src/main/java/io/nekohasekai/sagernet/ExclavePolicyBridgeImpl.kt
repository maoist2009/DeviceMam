package io.nekohasekai.sagernet

import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.os.Parcel
import android.os.Parcelable
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.workguard.orgpolicy.ExclaveBackupSummary
import com.workguard.orgpolicy.ExclaveControllerBridge
import com.workguard.orgpolicy.ExclaveStagingCapture
import com.workguard.orgpolicy.OrgAppTrafficMode
import com.workguard.orgpolicy.OrgConfigItem
import com.workguard.orgpolicy.OrgConfigValueType
import com.workguard.orgpolicy.OrgPackagePolicy
import com.workguard.orgpolicy.OrgPolicyLockStore
import com.workguard.orgpolicy.OrgStagingSession
import io.nekohasekai.sagernet.database.AssetEntity
import io.nekohasekai.sagernet.database.DataStore
import io.nekohasekai.sagernet.database.GroupManager
import io.nekohasekai.sagernet.database.ParcelizeBridge
import io.nekohasekai.sagernet.database.ProfileManager
import io.nekohasekai.sagernet.database.ProxyEntity
import io.nekohasekai.sagernet.database.ProxyGroup
import io.nekohasekai.sagernet.database.RuleEntity
import io.nekohasekai.sagernet.database.SagerDatabase
import io.nekohasekai.sagernet.database.SubscriptionBean
import io.nekohasekai.sagernet.database.preference.KeyValuePair
import io.nekohasekai.sagernet.database.preference.PublicDatabase
import io.nekohasekai.sagernet.group.GroupUpdater
import io.nekohasekai.sagernet.ktx.applyDefaultValues
import io.nekohasekai.sagernet.ktx.contains
import io.nekohasekai.sagernet.ktx.getInt
import io.nekohasekai.sagernet.ktx.getStringArray
import io.nekohasekai.sagernet.ktx.parseJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import kotlin.io.encoding.Base64

object ExclavePolicyBridgeImpl : ExclaveControllerBridge {
    const val ORG_GROUP_PREFIX = OrgPolicyLockStore.ORG_LOCKED_GROUP_PREFIX
    const val ORG_FALLBACK_GROUP_PREFIX = "${ORG_GROUP_PREFIX}Fallback-"
    const val ORG_RULE_PREFIX = OrgPolicyLockStore.ORG_LOCKED_RULE_PREFIX
    const val ORG_FALLBACK_RULE_PREFIX = OrgPolicyLockStore.ORG_FALLBACK_RULE_PREFIX
    const val ORG_RULE_BLOCKLIST = OrgPolicyLockStore.ORG_BLOCKLIST_RULE_NAME
    const val ORG_RULE_ALLOWLIST = OrgPolicyLockStore.ORG_ALLOWLIST_RULE_NAME
    const val ORG_RULE_BLOCK_ALL = OrgPolicyLockStore.ORG_BLOCK_FALLBACK_RULE_NAME
    const val ORG_RULE_APP_BLOCK = OrgPolicyLockStore.ORG_APP_BLOCK_RULE_NAME
    const val ORG_RULE_DISABLE_FAIL_BLOCK = OrgPolicyLockStore.ORG_DISABLE_FAIL_BLOCK_RULE_NAME
    const val ORG_RULE_APP_PROXY = OrgPolicyLockStore.ORG_APP_PROXY_RULE_NAME
    const val ORG_RULE_APP_DIRECT = OrgPolicyLockStore.ORG_APP_DIRECT_RULE_NAME
    const val ORG_REC_PREFIX = OrgPolicyLockStore.ORG_REC_RULE_PREFIX
    const val ORG_REC_DOMAINS = OrgPolicyLockStore.ORG_REC_DOMAINS_RULE_NAME
    const val ORG_REC_GEOSITE_CN = OrgPolicyLockStore.ORG_REC_GEOSITE_CN_RULE_NAME
    const val ORG_REC_GEOIP_CN = OrgPolicyLockStore.ORG_REC_GEOIP_CN_RULE_NAME
    const val ORG_REC_GEOIP_PRIVATE = OrgPolicyLockStore.ORG_REC_GEOIP_PRIVATE_RULE_NAME
    const val ORG_REC_IP_FALLBACK = "${ORG_REC_PREFIX}推荐 IP 分流"
    const val ORG_REC_APP_BLOCK = OrgPolicyLockStore.ORG_REC_APP_BLOCK_RULE_NAME
    const val ORG_REC_APP_PROXY = OrgPolicyLockStore.ORG_REC_APP_PROXY_RULE_NAME
    const val ORG_REC_APP_DIRECT = OrgPolicyLockStore.ORG_REC_APP_DIRECT_RULE_NAME
    const val USER_NET_BLOCK_RULE = OrgPolicyLockStore.USER_NET_BLOCK_RULE_NAME

    fun normalizeExclaveDomainRule(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        val lower = text.lowercase()
        return when {
            lower.startsWith("domain:") -> "domain:${text.substringAfter(':').trim()}"
            lower.startsWith("full:") -> "full:${text.substringAfter(':').trim()}"
            lower.startsWith("regexp:") -> "regexp:${text.substringAfter(':').trim()}"
            lower.startsWith("geosite:") -> "geosite:${text.substringAfter(':').trim()}"
            lower.startsWith("domain_suffix:") -> "domain:${text.substringAfter(':').trim()}"
            lower.startsWith("domain_regex:") -> "regexp:${text.substringAfter(':').trim()}"
            lower.startsWith("domain_keyword:") -> text.substringAfter(':').trim()
            text.startsWith("*.") -> {
                val suffix = text.removePrefix("*.").trim()
                if (suffix.isEmpty()) "" else "domain:$suffix"
            }
            else -> "domain:$text"
        }.takeIf { !it.endsWith(":") } ?: ""
    }

    private val SCALAR_TOP_ORG_RULE_NAMES = setOf(
        ORG_RULE_BLOCKLIST,
        ORG_RULE_ALLOWLIST,
        ORG_RULE_APP_BLOCK,
        ORG_RULE_DISABLE_FAIL_BLOCK,
        ORG_RULE_APP_PROXY,
        ORG_RULE_APP_DIRECT,
    )

    private val SCALAR_BOTTOM_ORG_RULE_NAMES = setOf(
        ORG_RULE_BLOCK_ALL,
    )

    private val SCALAR_REC_ORG_RULE_NAMES = setOf(
        ORG_REC_DOMAINS,
        ORG_REC_IP_FALLBACK,
        ORG_REC_GEOSITE_CN,
        ORG_REC_GEOIP_CN,
        ORG_REC_GEOIP_PRIVATE,
        ORG_REC_APP_BLOCK,
        ORG_REC_APP_PROXY,
        ORG_REC_APP_DIRECT,
    )

    suspend fun enforceOrgRulePriorityOrder() {
        val lockState = OrgPolicyLockStore.reloadFromDisk()
        val hasOrgRules = lockState.activePolicyId.isNotBlank() &&
            (lockState.lockedExclaveRuleNames.isNotEmpty() ||
                lockState.lockedTopRuleNames.isNotEmpty() ||
                lockState.lockedFallbackRuleNames.isNotEmpty() ||
                lockState.recommendedRuleNames.isNotEmpty() ||
                lockState.blocklistDomains.isNotEmpty() ||
                lockState.allowlistDomains.isNotEmpty() ||
                lockState.enforceBlockNonWhitelist)
        val hasNetBlockRules = OrgPolicyLockStore.getEffectiveLockedFallbackNetworkBlockPackages(lockState).isNotEmpty() ||
            OrgPolicyLockStore.getEffectiveUserNetworkBlockedPackages(lockState).isNotEmpty()
        if (!hasOrgRules && !hasNetBlockRules) return

        val rules = SagerDatabase.rulesDao.allRules()
        if (rules.isEmpty()) return

        val topOrg = rules
            .filter { OrgPolicyLockStore.isOrgTopPriorityRule(it.name) }
            .sortedWith(
                compareBy<RuleEntity>(
                    { OrgPolicyLockStore.orgTopRulePriority(it.name) },
                    { it.userOrder },
                    { it.id },
                )
            )
        val bottomOrg = rules.filter { OrgPolicyLockStore.isOrgBottomFallbackRule(it.name) }
        val userRules = rules
            .filterNot {
                OrgPolicyLockStore.isOrgTopPriorityRule(it.name) ||
                    OrgPolicyLockStore.isOrgBottomFallbackRule(it.name)
            }
            .sortedWith(
                compareBy<RuleEntity>(
                    { if (it.name == USER_NET_BLOCK_RULE) -1 else 0 },
                    { it.userOrder },
                    { it.id },
                )
            )

        val changed = mutableListOf<RuleEntity>()
        topOrg.forEachIndexed { idx, r ->
            val desiredOrder = if (r.name == ORG_RULE_BLOCKLIST) {
                -2_000_000L
            } else {
                -1_000_000L + idx
            }
            if (r.userOrder != desiredOrder || !r.enabled) {
                r.userOrder = desiredOrder
                r.enabled = true
                changed += r
            }
        }
        userRules.forEachIndexed { idx, r ->
            val desiredOrder = if (r.name == USER_NET_BLOCK_RULE) 0L else (idx + 1).toLong()
            if (r.userOrder != desiredOrder || (r.name == USER_NET_BLOCK_RULE && !r.enabled)) {
                r.userOrder = desiredOrder
                if (r.name == USER_NET_BLOCK_RULE) r.enabled = true
                changed += r
            }
        }
        bottomOrg.forEachIndexed { idx, r ->
            val desiredOrder = 1_000_000_000L + idx
            if (r.userOrder != desiredOrder || !r.enabled) {
                r.userOrder = desiredOrder
                r.enabled = true
                changed += r
            }
        }
        if (changed.isNotEmpty()) {
            SagerDatabase.rulesDao.updateRules(changed)
        }
    }

    override suspend fun syncOrgSubscriptionAndRules(
        subscriptionName: String,
        subscriptionUrl: String,
        allowlistDomains: List<String>,
        bypassPackages: List<String>,
        enforceBlockNonWhitelist: Boolean,
        enforcedPrefs: Map<String, String>,
        blocklistDomains: List<String>,
        lockSelectedProxyToOrgGroup: Boolean,
        packagePolicies: List<OrgPackagePolicy>,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            DataStore.initGlobal()
            val targetGroupName = "$ORG_GROUP_PREFIX${subscriptionName.ifBlank { "Corporate" }}"
            val existingGroups = SagerDatabase.groupDao.allGroups()
            var orgGroup = existingGroups.firstOrNull {
                val n = it.name.orEmpty()
                n == targetGroupName || n.startsWith(ORG_GROUP_PREFIX)
            }

            if (subscriptionUrl.isNotBlank()) {
                if (orgGroup == null) {
                    val sub = SubscriptionBean().applyDefaultValues().apply {
                        type = SubscriptionType.RAW
                        link = subscriptionUrl
                        deduplication = true
                        updateWhenConnectedOnly = false
                        autoUpdate = true
                        autoUpdateDelay = 60
                    }
                    orgGroup = GroupManager.createGroup(
                        ProxyGroup(
                            name = targetGroupName,
                            type = GroupType.SUBSCRIPTION,
                            subscription = sub,
                        )
                    )
                } else {
                    orgGroup.name = targetGroupName
                    orgGroup.type = GroupType.SUBSCRIPTION
                    val sub = (orgGroup.subscription ?: SubscriptionBean()).applyDefaultValues().apply {
                        type = SubscriptionType.RAW
                        link = subscriptionUrl
                        deduplication = true
                        updateWhenConnectedOnly = false
                        autoUpdate = true
                        autoUpdateDelay = 60
                    }
                    orgGroup.subscription = sub
                    GroupManager.updateGroup(orgGroup)
                }
            }

            var updateOk = true
            if (orgGroup != null && subscriptionUrl.isNotBlank()) {
                updateOk = GroupUpdater.executeUpdate(orgGroup, byUser = false)
            }

            val nodes = if (orgGroup != null) SagerDatabase.proxyDao.getByGroup(orgGroup.id) else emptyList()
            val allOrgNodes = existingGroups
                .filter {
                    val n = it.name.orEmpty()
                    n == targetGroupName || n.startsWith(ORG_GROUP_PREFIX) ||
                        OrgPolicyLockStore.isExclaveGroupLockedByOrg(it.name, it.subscription?.link)
                }
                .flatMap { SagerDatabase.proxyDao.getByGroup(it.id) }
            val effectiveOrgNodes = (nodes + allOrgNodes).distinctBy { it.id }
            if (effectiveOrgNodes.isNotEmpty()) {
                val selectedExists = DataStore.selectedProxy > 0L &&
                    SagerDatabase.proxyDao.getById(DataStore.selectedProxy) != null
                val selectedInOrg = effectiveOrgNodes.any { it.id == DataStore.selectedProxy }
                if (!selectedExists || (lockSelectedProxyToOrgGroup && !selectedInOrg)) {
                    DataStore.selectedProxy = (nodes.firstOrNull() ?: effectiveOrgNodes.first()).id
                    DataStore.selectedGroup = (orgGroup?.id ?: effectiveOrgNodes.first().groupId)
                }
            }

            val lockedPolicies = packagePolicies.filter { it.lockManagement }

            val cleanBlocked = blocklistDomains.map(::normalizeExclaveDomainRule).filter { it.isNotEmpty() }.distinct()
            val cleanDomains = allowlistDomains.map(::normalizeExclaveDomainRule).filter { it.isNotEmpty() }.distinct()

            val cleanAppBlockPkgs = lockedPolicies
                .filter { it.trafficMode == OrgAppTrafficMode.ROUTE_BLOCK }
                .map { it.packageName.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val cleanAppProxyPkgs = lockedPolicies
                .filter { it.trafficMode == OrgAppTrafficMode.ROUTE_PROXY }
                .map { it.packageName.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val cleanAppDirectPkgs = lockedPolicies
                .filter { it.trafficMode == OrgAppTrafficMode.ROUTE_DIRECT }
                .map { it.packageName.trim() }
                .filter { it.isNotEmpty() }
                .distinct()

            val cleanVpnProxyPkgs = lockedPolicies
                .filter { it.trafficMode == OrgAppTrafficMode.VPN_PROXY }
                .map { it.packageName.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val cleanVpnBypassPkgs = buildSet {
                bypassPackages.map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(it) }
                lockedPolicies
                    .filter { it.trafficMode == OrgAppTrafficMode.VPN_BYPASS }
                    .map { it.packageName.trim() }
                    .filter { it.isNotEmpty() }
                    .forEach { add(it) }
            }.filterNot { it in cleanVpnProxyPkgs }.distinct()

            val preLockState = OrgPolicyLockStore.reloadFromDisk()
            val lockedFallbackNetBlockPkgs = OrgPolicyLockStore.getEffectiveLockedFallbackNetworkBlockPackages(preLockState)
            val userNetBlockPkgs = OrgPolicyLockStore.getEffectiveUserNetworkBlockedPackages(preLockState)

            DataStore.serviceMode = Key.MODE_VPN
            val hasAnyAppRouting = cleanAppBlockPkgs.isNotEmpty() || cleanAppProxyPkgs.isNotEmpty() || cleanAppDirectPkgs.isNotEmpty()
            if (cleanDomains.isNotEmpty() || cleanBlocked.isNotEmpty() || enforceBlockNonWhitelist ||
                hasAnyAppRouting ||
                lockedFallbackNetBlockPkgs.isNotEmpty() || userNetBlockPkgs.isNotEmpty() ||
                preLockState.lockedExclaveRuleNames.isNotEmpty()
            ) {
                DataStore.routeMode = RouteMode.RULE
            }

            val previousBypass = if (DataStore.proxyApps || DataStore.individual.isNotBlank()) DataStore.bypass else null
            val effectiveLockedVpnBypass = when {
                cleanVpnProxyPkgs.isNotEmpty() -> false
                cleanVpnBypassPkgs.isNotEmpty() -> true
                else -> OrgPolicyLockStore.getLockedVpnBypassMode(preLockState)
            }
            if (effectiveLockedVpnBypass != null) {
                DataStore.proxyApps = true
                DataStore.bypass = effectiveLockedVpnBypass
                val merged = (OrgPolicyLockStore.mergeVpnIndividualPackages(
                    existingIndividual = DataStore.individual,
                    effectiveBypass = effectiveLockedVpnBypass,
                    previousBypass = previousBypass,
                ) + (if (effectiveLockedVpnBypass) cleanVpnBypassPkgs else cleanVpnProxyPkgs))
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                DataStore.individual = merged.joinToString("\n")
            }

            val appliedPrefsCount = if (enforcedPrefs.isNotEmpty()) {
                applyOrgGlobalPreferences(enforcedPrefs).getOrDefault(0)
            } else {
                0
            }

            val liveRules = SagerDatabase.rulesDao.allRules()
            val preservedTopBackupRules = liveRules.mapNotNull { r ->
                val n = r.name
                if (n !in SCALAR_TOP_ORG_RULE_NAMES && n !in SCALAR_BOTTOM_ORG_RULE_NAMES &&
                    (n in preLockState.lockedTopRuleNames ||
                        (n.startsWith(ORG_RULE_PREFIX) && !n.startsWith(ORG_FALLBACK_RULE_PREFIX)))
                ) n else null
            }
            val preservedFallbackBackupRules = liveRules.mapNotNull { r ->
                val n = r.name
                if (n !in SCALAR_TOP_ORG_RULE_NAMES && n !in SCALAR_BOTTOM_ORG_RULE_NAMES &&
                    n !in preservedTopBackupRules &&
                    (n in preLockState.lockedFallbackRuleNames || n.startsWith(ORG_FALLBACK_RULE_PREFIX))
                ) n else null
            }
            val topRuleNames = buildSet {
                addAll(preservedTopBackupRules)
                if (cleanBlocked.isNotEmpty()) add(ORG_RULE_BLOCKLIST)
                if (cleanDomains.isNotEmpty()) add(ORG_RULE_ALLOWLIST)
                if (cleanAppBlockPkgs.isNotEmpty()) add(ORG_RULE_APP_BLOCK)
                if (lockedFallbackNetBlockPkgs.isNotEmpty()) add(ORG_RULE_DISABLE_FAIL_BLOCK)
                if (cleanAppProxyPkgs.isNotEmpty()) add(ORG_RULE_APP_PROXY)
                if (cleanAppDirectPkgs.isNotEmpty()) add(ORG_RULE_APP_DIRECT)
            }
            val fallbackRuleNames = buildSet {
                addAll(preservedFallbackBackupRules)
                if (enforceBlockNonWhitelist) add(ORG_RULE_BLOCK_ALL)
            }.filterNot { it in topRuleNames }.toSet()
            val lockedRuleNames = topRuleNames + fallbackRuleNames
            val lockedGroupNames = buildSet {
                if (orgGroup != null && (subscriptionUrl.isNotBlank() || nodes.isNotEmpty())) {
                    add(orgGroup.name ?: targetGroupName)
                }
                existingGroups
                    .mapNotNull { it.name?.takeIf { n -> n.startsWith(ORG_GROUP_PREFIX) || n.startsWith(ORG_FALLBACK_GROUP_PREFIX) } }
                    .forEach { add(it) }
            }
            OrgPolicyLockStore.updateExclaveLocks(
                groupNames = lockedGroupNames,
                ruleNames = lockedRuleNames,
                topRuleNames = topRuleNames,
                fallbackRuleNames = fallbackRuleNames,
                recRuleNames = preLockState.recommendedRuleNames,
                replaceTop = true,
                replaceFallback = true,
            )

            // Replace ONLY enforced org scalar rules & user net-block mirror; never clobber user personal or manually imported [推荐] rules
            val scalarNamesToReplace = setOf(
                ORG_RULE_BLOCKLIST,
                ORG_RULE_ALLOWLIST,
                ORG_RULE_BLOCK_ALL,
                ORG_RULE_APP_BLOCK,
                ORG_RULE_DISABLE_FAIL_BLOCK,
                ORG_RULE_APP_PROXY,
                ORG_RULE_APP_DIRECT,
                USER_NET_BLOCK_RULE,
            )
            val existingScalarRules = SagerDatabase.rulesDao.allRules().filter { it.name in scalarNamesToReplace }
            if (existingScalarRules.isNotEmpty()) {
                ProfileManager.deleteRules(existingScalarRules)
            }

            if (cleanBlocked.isNotEmpty()) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = ORG_RULE_BLOCKLIST,
                        enabled = true,
                        domains = cleanBlocked.joinToString("\n"),
                        outbound = -2L,
                    ).apply { userOrder = -2_000_000L },
                    post = true
                )
            }

            if (cleanAppBlockPkgs.isNotEmpty()) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = ORG_RULE_APP_BLOCK,
                        enabled = true,
                        packages = cleanAppBlockPkgs,
                        outbound = -2L,
                    ).apply { userOrder = -1_800_000L },
                    post = true
                )
            }

            if (lockedFallbackNetBlockPkgs.isNotEmpty()) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = ORG_RULE_DISABLE_FAIL_BLOCK,
                        enabled = true,
                        packages = lockedFallbackNetBlockPkgs.toList(),
                        outbound = -2L,
                    ).apply { userOrder = -1_750_000L },
                    post = true
                )
            }

            if (cleanDomains.isNotEmpty()) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = ORG_RULE_ALLOWLIST,
                        enabled = true,
                        domains = cleanDomains.joinToString("\n"),
                        outbound = 0L,
                    ).apply { userOrder = -1_600_000L },
                    post = true
                )
            }

            if (cleanAppProxyPkgs.isNotEmpty()) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = ORG_RULE_APP_PROXY,
                        enabled = true,
                        packages = cleanAppProxyPkgs,
                        outbound = 0L,
                    ).apply { userOrder = -1_400_000L },
                    post = true
                )
            }

            if (cleanAppDirectPkgs.isNotEmpty()) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = ORG_RULE_APP_DIRECT,
                        enabled = true,
                        packages = cleanAppDirectPkgs,
                        outbound = -1L,
                    ).apply { userOrder = -1_200_000L },
                    post = true
                )
            }

            if (userNetBlockPkgs.isNotEmpty()) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = USER_NET_BLOCK_RULE,
                        enabled = true,
                        packages = userNetBlockPkgs.toList(),
                        outbound = -2L,
                    ).apply { userOrder = 0L },
                    post = true
                )
            }

            if (enforceBlockNonWhitelist) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = ORG_RULE_BLOCK_ALL,
                        enabled = true,
                        port = "1-65535",
                        outbound = -2L,
                    ).apply { userOrder = 1_000_000_000L },
                    post = true
                )
            }

            enforceOrgRulePriorityOrder()

            if (isTunnelRunning()) {
                SagerNet.reloadService()
            }

            val nodeCount = if (orgGroup != null) SagerDatabase.proxyDao.countByGroup(orgGroup.id) else 0L
            "group=${orgGroup?.name ?: "none"}, nodes=$nodeCount, lockNode=$lockSelectedProxyToOrgGroup, subUpdated=$updateOk, block=${cleanBlocked.size}, allow=${cleanDomains.size}, netBlock=${lockedFallbackNetBlockPkgs.size + userNetBlockPkgs.size}, appRules=${cleanAppBlockPkgs.size + cleanAppProxyPkgs.size + cleanAppDirectPkgs.size}, prefs=$appliedPrefsCount"
        }
    }

    override suspend fun applyManualRecommendedExclaveItems(
        recommendedDomains: List<String>,
        recommendedPrefs: Map<String, String>,
        packagePolicies: List<OrgPackagePolicy>,
        backupJson: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            DataStore.initGlobal()
            val notes = mutableListOf<String>()
            val lockState = OrgPolicyLockStore.reloadFromDisk()

            if (backupJson.isNotBlank()) {
                val backupDetail = importConfigBackupJson(
                    backupJson = backupJson,
                    restoreProfiles = true,
                    restoreRules = true,
                    restoreSettings = true,
                    mergeWithPersonal = true,
                    lockMergedItems = false,
                    targetSlot = 1,
                ).getOrThrow()
                notes += backupDetail
            }

            if (recommendedPrefs.isNotEmpty()) {
                val unlockedPrefs = recommendedPrefs.filterKeys { !OrgPolicyLockStore.isExclavePrefLockedByOrg(it) }
                if (unlockedPrefs.isNotEmpty()) {
                    val count = applyOrgGlobalPreferences(unlockedPrefs).getOrDefault(0)
                    notes += "已写入 Exclave 参数 $count 项"
                }
            }

            val cleanRecEntries = recommendedDomains.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val recDomainEntries = cleanRecEntries
                .filterNot { it.startsWith("geoip:", ignoreCase = true) }
                .map(::normalizeExclaveDomainRule)
                .filter { it.isNotEmpty() }
                .distinct()
            val recIpEntries = cleanRecEntries.filter { it.startsWith("geoip:", ignoreCase = true) }
            if (cleanRecEntries.isNotEmpty()) {
                DataStore.routeMode = RouteMode.RULE
                val existingDomainRules = SagerDatabase.rulesDao.allRules().filter {
                    it.name == ORG_REC_DOMAINS || it.name == ORG_REC_IP_FALLBACK
                }
                if (existingDomainRules.isNotEmpty()) {
                    ProfileManager.deleteRules(existingDomainRules)
                }
                if (recDomainEntries.isNotEmpty()) {
                    ProfileManager.createRule(
                        RuleEntity(
                            name = ORG_REC_DOMAINS,
                            enabled = true,
                            domains = recDomainEntries.joinToString("\n"),
                            outbound = 0L,
                        ).apply { userOrder = 10L },
                        post = true,
                    )
                }
                if (recIpEntries.isNotEmpty()) {
                    ProfileManager.createRule(
                        RuleEntity(
                            name = ORG_REC_IP_FALLBACK,
                            enabled = true,
                            ip = recIpEntries.joinToString("\n"),
                            outbound = 0L,
                        ).apply { userOrder = 11L },
                        post = true,
                    )
                }
                notes += "已导入推荐分流条目 ${cleanRecEntries.size} 条"
            }

            if (packagePolicies.isNotEmpty()) {
                val targetPkgs = packagePolicies.map { it.packageName.trim() }.filter { it.isNotEmpty() }.toSet()
                val recBlockAdd = packagePolicies.filter { it.trafficMode == OrgAppTrafficMode.ROUTE_BLOCK }.map { it.packageName.trim() }.filter { it.isNotEmpty() }
                val recProxyAdd = packagePolicies.filter { it.trafficMode == OrgAppTrafficMode.ROUTE_PROXY }.map { it.packageName.trim() }.filter { it.isNotEmpty() }
                val recDirectAdd = packagePolicies.filter { it.trafficMode == OrgAppTrafficMode.ROUTE_DIRECT }.map { it.packageName.trim() }.filter { it.isNotEmpty() }

                val allRules = SagerDatabase.rulesDao.allRules()
                suspend fun mergeScalarRecRule(ruleName: String, toAdd: List<String>, outboundVal: Long, order: Long) {
                    val existing = allRules.filter { it.name == ruleName }
                    val kept = existing.flatMap { it.packages }.filter { it.isNotBlank() && it !in targetPkgs }
                    val nextList = (kept + toAdd).distinct()
                    if (existing.isNotEmpty()) {
                        ProfileManager.deleteRules(existing)
                    }
                    if (nextList.isNotEmpty()) {
                        ProfileManager.createRule(
                            RuleEntity(
                                name = ruleName,
                                enabled = true,
                                packages = nextList,
                                outbound = outboundVal,
                            ).apply { userOrder = order },
                            post = true,
                        )
                    }
                }

                val hasRouteChanges = recBlockAdd.isNotEmpty() || recProxyAdd.isNotEmpty() || recDirectAdd.isNotEmpty() ||
                    packagePolicies.any { it.trafficMode == OrgAppTrafficMode.NONE }
                if (hasRouteChanges) {
                    DataStore.routeMode = RouteMode.RULE
                    mergeScalarRecRule(ORG_REC_APP_BLOCK, recBlockAdd, -2L, 12L)
                    mergeScalarRecRule(ORG_REC_APP_PROXY, recProxyAdd, 0L, 13L)
                    mergeScalarRecRule(ORG_REC_APP_DIRECT, recDirectAdd, -1L, 14L)
                    notes += "已合并推荐应用路由（代理${recProxyAdd.size} / 直连${recDirectAdd.size} / 阻断${recBlockAdd.size}）"
                }

                val recVpnProxyAdd = packagePolicies.filter { it.trafficMode == OrgAppTrafficMode.VPN_PROXY }.map { it.packageName.trim() }.filter { it.isNotEmpty() }
                val recVpnBypassAdd = packagePolicies.filter { it.trafficMode == OrgAppTrafficMode.VPN_BYPASS }.map { it.packageName.trim() }.filter { it.isNotEmpty() }
                if (recVpnProxyAdd.isNotEmpty() || recVpnBypassAdd.isNotEmpty()) {
                    val lockedBypass = OrgPolicyLockStore.getLockedVpnBypassMode(lockState)
                    val targetBypass = when {
                        lockedBypass != null -> lockedBypass
                        recVpnProxyAdd.isNotEmpty() -> false
                        else -> true
                    }
                    val pkgsToAdd = if (targetBypass) recVpnBypassAdd else recVpnProxyAdd
                    if (pkgsToAdd.isNotEmpty()) {
                        val prevBypass = if (DataStore.proxyApps || DataStore.individual.isNotBlank()) DataStore.bypass else null
                        DataStore.proxyApps = true
                        DataStore.bypass = targetBypass
                        val existingInd = if (prevBypass != null && prevBypass != targetBypass) {
                            emptyList()
                        } else {
                            DataStore.individual.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
                        }
                        DataStore.individual = (existingInd + pkgsToAdd).distinct().joinToString("\n")
                        notes += "已加入 VPN ${if (targetBypass) "绕过" else "代理"}列表 ${pkgsToAdd.size} 个应用"
                    }
                    val skippedConflict = if (targetBypass) recVpnProxyAdd.size else recVpnBypassAdd.size
                    if (skippedConflict > 0) {
                        notes += "已跳过 $skippedConflict 个与当前锁定 VPN 模式冲突的分流项"
                    }
                }
            }

            enforceOrgRulePriorityOrder()
            if (isTunnelRunning()) {
                SagerNet.reloadService()
            }
            notes.ifEmpty { listOf("未检测到可导入的 Exclave 推荐项") }.joinToString(" · ")
        }
    }

    override suspend fun removeManualRecommendedExclaveItems(
        removeDomains: Boolean,
        removeAppRules: Boolean,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            DataStore.initGlobal()
            val notes = mutableListOf<String>()
            val allRules = SagerDatabase.rulesDao.allRules()
            if (removeDomains) {
                val existing = allRules.filter { it.name == ORG_REC_DOMAINS || it.name == ORG_REC_IP_FALLBACK }
                if (existing.isNotEmpty()) {
                    ProfileManager.deleteRules(existing)
                    notes += "已从 Exclave 移除推荐分流规则 ($ORG_REC_DOMAINS)"
                }
            }
            if (removeAppRules) {
                val appRules = allRules.filter {
                    it.name == ORG_REC_APP_BLOCK || it.name == ORG_REC_APP_PROXY || it.name == ORG_REC_APP_DIRECT
                }
                if (appRules.isNotEmpty()) {
                    ProfileManager.deleteRules(appRules)
                    notes += "已清除推荐应用路由规则"
                }
            }
            enforceOrgRulePriorityOrder()
            if (isTunnelRunning()) {
                SagerNet.reloadService()
            }
            notes.ifEmpty { listOf("未在规则库中发现已导入的推荐项") }.joinToString(" · ")
        }
    }

    override suspend fun isRecommendedDomainRuleActive(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            DataStore.initGlobal()
            SagerDatabase.rulesDao.allRules().any { it.name == ORG_REC_DOMAINS || it.name == ORG_REC_IP_FALLBACK }
        }.getOrDefault(false)
    }

    override suspend fun applyRecommendedGeoSplitPreset(
        bypassGeositeCn: Boolean,
        bypassGeoipCn: Boolean,
        bypassPrivateIp: Boolean,
        enableTrafficSniffing: Boolean,
        enableDnsRouting: Boolean,
        domainStrategy: String,
        outboundDomainStrategyForDirect: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            DataStore.initGlobal()
            val geoRuleNames = setOf(ORG_REC_GEOSITE_CN, ORG_REC_GEOIP_CN, ORG_REC_GEOIP_PRIVATE)
            val existingGeo = SagerDatabase.rulesDao.allRules().filter { it.name in geoRuleNames }
            if (existingGeo.isNotEmpty()) {
                ProfileManager.deleteRules(existingGeo)
            }

            val created = mutableListOf<String>()
            if (bypassGeositeCn) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = ORG_REC_GEOSITE_CN,
                        enabled = true,
                        domains = "geosite:cn",
                        outbound = -1L,
                    ).apply { userOrder = 20L },
                    post = true,
                )
                created += "geosite:cn 直连"
            }
            if (bypassGeoipCn) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = ORG_REC_GEOIP_CN,
                        enabled = true,
                        ip = "geoip:cn",
                        outbound = -1L,
                    ).apply { userOrder = 21L },
                    post = true,
                )
                created += "geoip:cn 直连"
            }
            if (bypassPrivateIp) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = ORG_REC_GEOIP_PRIVATE,
                        enabled = true,
                        ip = "geoip:private",
                        outbound = -1L,
                    ).apply { userOrder = 22L },
                    post = true,
                )
                created += "geoip:private 直连"
            }

            if (created.isNotEmpty() && !OrgPolicyLockStore.isExclavePrefLockedByOrg(Key.ROUTE_MODE)) {
                DataStore.routeMode = RouteMode.RULE
            }
            if (!OrgPolicyLockStore.isExclavePrefLockedByOrg(Key.TRAFFIC_SNIFFING)) {
                DataStore.trafficSniffing = enableTrafficSniffing
            }
            if (!OrgPolicyLockStore.isExclavePrefLockedByOrg(Key.ENABLE_DNS_ROUTING)) {
                DataStore.enableDnsRouting = enableDnsRouting
            }
            if (!OrgPolicyLockStore.isExclavePrefLockedByOrg(Key.BYPASS_LAN)) {
                DataStore.bypassLan = bypassPrivateIp
            }
            if (domainStrategy.isNotBlank() && !OrgPolicyLockStore.isExclavePrefLockedByOrg(Key.DOMAIN_STRATEGY)) {
                DataStore.domainStrategy = domainStrategy
            }
            if (outboundDomainStrategyForDirect.isNotBlank() &&
                !OrgPolicyLockStore.isExclavePrefLockedByOrg(Key.OUTBOUND_DOMAIN_STRATEGY_FOR_DIRECT)
            ) {
                DataStore.outboundDomainStrategyForDirect = outboundDomainStrategyForDirect
            }

            enforceOrgRulePriorityOrder()
            if (isTunnelRunning()) {
                SagerNet.reloadService()
            }

            val rulePart = if (created.isEmpty()) "已关闭推荐直连规则" else created.joinToString(" + ")
            "$rulePart · 域名策略=$domainStrategy · 嗅探=${DataStore.trafficSniffing} · DNS路由=${DataStore.enableDnsRouting}（组织监控阻断仍在最顶层）"
        }
    }

    override suspend fun removeRecommendedGeoSplit(): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            DataStore.initGlobal()
            val geoRuleNames = setOf(ORG_REC_GEOSITE_CN, ORG_REC_GEOIP_CN, ORG_REC_GEOIP_PRIVATE)
            val existingGeo = SagerDatabase.rulesDao.allRules().filter { it.name in geoRuleNames }
            if (existingGeo.isNotEmpty()) {
                ProfileManager.deleteRules(existingGeo)
            }
            enforceOrgRulePriorityOrder()
            if (isTunnelRunning()) {
                SagerNet.reloadService()
            }
            if (existingGeo.isNotEmpty()) {
                "已移除 ${existingGeo.size} 条 [推荐] GeoIP/GeoSite 分流规则"
            } else {
                "当前未启用 [推荐] GeoIP/GeoSite 分流规则"
            }
        }
    }

    override suspend fun isRecommendedGeoSplitActive(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            DataStore.initGlobal()
            val geoRuleNames = setOf(ORG_REC_GEOSITE_CN, ORG_REC_GEOIP_CN, ORG_REC_GEOIP_PRIVATE)
            SagerDatabase.rulesDao.allRules().any { it.enabled && it.name in geoRuleNames }
        }.getOrDefault(false)
    }

    override suspend fun syncNetworkBlockRules(): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            DataStore.initGlobal()
            val lockState = OrgPolicyLockStore.reloadFromDisk()
            val lockedPkgs = OrgPolicyLockStore.getEffectiveLockedFallbackNetworkBlockPackages(lockState)
            val userPkgs = OrgPolicyLockStore.getEffectiveUserNetworkBlockedPackages(lockState)

            val oldRules = SagerDatabase.rulesDao.allRules().filter {
                it.name == ORG_RULE_DISABLE_FAIL_BLOCK || it.name == USER_NET_BLOCK_RULE
            }
            if (oldRules.isNotEmpty()) {
                ProfileManager.deleteRules(oldRules)
            }

            if (lockedPkgs.isNotEmpty()) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = ORG_RULE_DISABLE_FAIL_BLOCK,
                        enabled = true,
                        packages = lockedPkgs.toList(),
                        outbound = -2L,
                    ).apply { userOrder = -1_750_000L },
                    post = true
                )
            }
            if (userPkgs.isNotEmpty()) {
                ProfileManager.createRule(
                    RuleEntity(
                        name = USER_NET_BLOCK_RULE,
                        enabled = true,
                        packages = userPkgs.toList(),
                        outbound = -2L,
                    ).apply { userOrder = 0L },
                    post = true
                )
            }

            if (lockedPkgs.isNotEmpty() || userPkgs.isNotEmpty()) {
                DataStore.routeMode = RouteMode.RULE
            }
            enforceOrgRulePriorityOrder()
            if (isTunnelRunning()) {
                SagerNet.reloadService()
            }
            (lockedPkgs + userPkgs).distinct().size
        }
    }

    private fun readAttrString(res: Resources, parser: XmlResourceParser, name: String): String {
        for (i in 0 until parser.attributeCount) {
            if (parser.getAttributeName(i) == name) {
                val resId = parser.getAttributeResourceValue(i, 0)
                return if (resId != 0) {
                    runCatching { res.getString(resId) }.getOrDefault("")
                } else {
                    parser.getAttributeValue(i).orEmpty()
                }
            }
        }
        return ""
    }

    private fun readAttrStringArray(res: Resources, parser: XmlResourceParser, name: String): List<String> {
        for (i in 0 until parser.attributeCount) {
            if (parser.getAttributeName(i) == name) {
                val resId = parser.getAttributeResourceValue(i, 0)
                if (resId != 0) {
                    return runCatching { res.getStringArray(resId).toList() }.getOrDefault(emptyList())
                }
            }
        }
        return emptyList()
    }

    override fun enumerateGlobalPreferences(): List<OrgConfigItem> = runCatching {
        DataStore.initGlobal()
        val res = SagerNet.application.resources
        val items = mutableListOf<OrgConfigItem>()
        res.getXml(R.xml.global_preferences).use { parser ->
            var currentCategoryTitle = res.getString(R.string.general_settings)
            var categoryIdx = 0
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    val tag = parser.name.orEmpty()
                    if (tag == "PreferenceCategory") {
                        categoryIdx++
                        val catTitle = readAttrString(res, parser, "title")
                        if (catTitle.isNotBlank()) {
                            currentCategoryTitle = catTitle
                        }
                    } else if (!tag.endsWith("ColorPickerPreference") && tag != "PreferenceScreen") {
                        val key = readAttrString(res, parser, "key")
                        if (key.isNotBlank()) {
                            val title = readAttrString(res, parser, "title").ifBlank { key }
                            val summary = readAttrString(res, parser, "summary")
                            val defaultVal = readAttrString(res, parser, "defaultValue")
                            val entries = readAttrStringArray(res, parser, "entries")
                            val entryValues = readAttrStringArray(res, parser, "entryValues")
                            val type = when {
                                tag.endsWith("SwitchPreference") -> OrgConfigValueType.BOOLEAN
                                entryValues.isNotEmpty() -> OrgConfigValueType.CHOICE
                                else -> OrgConfigValueType.STRING
                            }
                            val liveValue = when (type) {
                                OrgConfigValueType.BOOLEAN -> DataStore.configurationStore.getBoolean(
                                    key,
                                    defaultVal.toBooleanStrictOrNull() ?: false
                                ).toString()
                                OrgConfigValueType.CHOICE,
                                OrgConfigValueType.STRING -> DataStore.configurationStore.getString(
                                    key,
                                    defaultVal
                                ) ?: defaultVal
                            }
                            items += OrgConfigItem(
                                module = "exclave",
                                key = key,
                                categoryKey = "exclave_cat_$categoryIdx",
                                categoryTitle = currentCategoryTitle,
                                title = title,
                                summary = summary,
                                type = type,
                                defaultValue = defaultVal,
                                currentValue = liveValue,
                                choiceLabels = entries,
                                choiceValues = entryValues,
                                supported = true,
                            )
                        }
                    }
                }
                eventType = parser.next()
            }
        }
        items
    }.getOrDefault(emptyList())

    override fun applyOrgGlobalPreferences(prefs: Map<String, String>): Result<Int> = runCatching {
        if (prefs.isEmpty()) return@runCatching 0
        DataStore.initGlobal()
        val typeByKey = enumerateGlobalPreferences().associate { it.key to it.type }
        var applied = 0
        for ((key, rawValue) in prefs) {
            if (key.isBlank()) continue
            when (typeByKey[key]) {
                OrgConfigValueType.BOOLEAN -> {
                    val boolVal = rawValue.equals("true", ignoreCase = true) || rawValue == "1"
                    DataStore.configurationStore.putBoolean(key, boolVal)
                }
                OrgConfigValueType.CHOICE,
                OrgConfigValueType.STRING,
                null -> {
                    DataStore.configurationStore.putString(key, rawValue)
                }
            }
            applied++
        }
        applied
    }

    override fun captureCurrentGlobalPrefs(): Map<String, String> = runCatching {
        DataStore.initGlobal()
        val map = linkedMapOf<String, String>()
        enumerateGlobalPreferences().forEach { item ->
            map[item.key] = item.currentValue
        }
        map[Key.PROXY_APPS] = DataStore.proxyApps.toString()
        map[Key.BYPASS_MODE] = DataStore.bypass.toString()
        map[Key.INDIVIDUAL] = DataStore.individual
        map
    }.getOrDefault(emptyMap())

    override fun restoreGlobalPrefsSnapshot(snapshot: Map<String, String>) {
        if (snapshot.isEmpty()) return
        runCatching {
            DataStore.initGlobal()
            val regularPrefs = snapshot.filterKeys {
                it != Key.PROXY_APPS && it != Key.BYPASS_MODE && it != Key.INDIVIDUAL
            }
            if (regularPrefs.isNotEmpty()) {
                applyOrgGlobalPreferences(regularPrefs)
            }
            snapshot[Key.PROXY_APPS]?.let { DataStore.proxyApps = it.equals("true", ignoreCase = true) || it == "1" }
            snapshot[Key.BYPASS_MODE]?.let { DataStore.bypass = it.equals("true", ignoreCase = true) || it == "1" }
            snapshot[Key.INDIVIDUAL]?.let { DataStore.individual = it }
        }
    }

    override suspend fun exportDiffStagingCapture(
        baselinePrefs: Map<String, String>,
        restoreBaselinePrefs: Boolean,
    ): Result<ExclaveStagingCapture> = withContext(Dispatchers.IO) {
        runCatching {
            val currentPrefs = captureCurrentGlobalPrefs()
            val diffPrefs = linkedMapOf<String, String>()
            currentPrefs.forEach { (key, value) ->
                if (key == Key.INDIVIDUAL) return@forEach
                val baseVal = baselinePrefs[key]
                if (baseVal != value) {
                    diffPrefs[key] = value
                }
            }
            OrgStagingSession.exclavePrefs.value.forEach { (k, v) ->
                if (k != Key.INDIVIDUAL) {
                    val baseVal = baselinePrefs[k]
                    if (baseVal != v) diffPrefs[k] = v
                }
            }

            val currentIndividuals = currentPrefs[Key.INDIVIDUAL].orEmpty()
                .split('\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val baseIndividuals = baselinePrefs[Key.INDIVIDUAL].orEmpty()
                .split('\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val proxyAppsNow = (currentPrefs[Key.PROXY_APPS]?.equals("true", ignoreCase = true) == true)
            val bypassNow = (currentPrefs[Key.BYPASS_MODE]?.equals("true", ignoreCase = true) == true)
            val vpnModeChanged = currentPrefs[Key.PROXY_APPS] != baselinePrefs[Key.PROXY_APPS] ||
                currentPrefs[Key.BYPASS_MODE] != baselinePrefs[Key.BYPASS_MODE] ||
                currentIndividuals != baseIndividuals
            val capturedVpnMode = if (vpnModeChanged && proxyAppsNow && currentIndividuals.isNotEmpty()) bypassNow else null
            val capturedVpnPkgs = if (capturedVpnMode != null) currentIndividuals else emptyList()
            if (capturedVpnMode != null) {
                diffPrefs.remove(Key.PROXY_APPS)
                diffPrefs.remove(Key.BYPASS_MODE)
            }

            val backupJson = exportConfigBackupJson(
                includeProfiles = true,
                includeRules = true,
                includeSettings = false,
            ).getOrDefault("")

            if (restoreBaselinePrefs && baselinePrefs.isNotEmpty()) {
                restoreGlobalPrefsSnapshot(baselinePrefs)
            }

            val summary = buildString {
                append("Diff 录制：变更参数 ${diffPrefs.size} 项")
                if (capturedVpnPkgs.isNotEmpty()) {
                    append(" · 分应用VPN(${if (capturedVpnMode == true) "绕过" else "仅代理"}) ${capturedVpnPkgs.size} 个")
                }
                if (restoreBaselinePrefs && baselinePrefs.isNotEmpty()) {
                    append(" · 已还原管理员本机设置")
                }
            }
            ExclaveStagingCapture(
                backupJson = backupJson,
                changedPrefs = diffPrefs,
                vpnMode = capturedVpnMode,
                vpnPackages = capturedVpnPkgs.toSet(),
                summary = summary,
            )
        }
    }

    private fun Parcelable.toBase64ParcelStr(): String {
        val parcel = Parcel.obtain()
        writeToParcel(parcel, 0)
        return try {
            Base64.encode(parcel.marshall())
        } finally {
            parcel.recycle()
        }
    }

    private inline fun <T> unparcelBase64(encoded: String, creator: (Parcel) -> T): T {
        val data = Base64.decode(encoded)
        val parcel = Parcel.obtain()
        return try {
            parcel.unmarshall(data, 0, data.size)
            parcel.setDataPosition(0)
            creator(parcel)
        } finally {
            parcel.recycle()
        }
    }

    override suspend fun exportConfigBackupJson(
        includeProfiles: Boolean,
        includeRules: Boolean,
        includeSettings: Boolean,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            DataStore.initGlobal()
            val out = JsonObject()
            out.addProperty("version", 1)
            if (includeProfiles) {
                out.add("profiles", JsonArray().apply {
                    SagerDatabase.proxyDao.getAll().forEach { add(it.toBase64ParcelStr()) }
                })
                out.add("groups", JsonArray().apply {
                    SagerDatabase.groupDao.allGroups().forEach { add(it.toBase64ParcelStr()) }
                })
            }
            if (includeRules) {
                out.add("rules", JsonArray().apply {
                    SagerDatabase.rulesDao.allRules().forEach { add(it.toBase64ParcelStr()) }
                })
                out.add("assets", JsonArray().apply {
                    SagerDatabase.assetDao.getAll().forEach { add(it.toBase64ParcelStr()) }
                })
            }
            if (includeSettings) {
                out.add("settings", JsonArray().apply {
                    PublicDatabase.kvPairDao.all().forEach { add(it.toBase64ParcelStr()) }
                })
            }
            GsonBuilder().setPrettyPrinting().create().toJson(out)
        }
    }

    override fun inspectConfigBackupJson(backupJson: String): ExclaveBackupSummary {
        if (backupJson.isBlank()) {
            return ExclaveBackupSummary(valid = false, errorMessage = "备份内容为空")
        }
        return runCatching {
            val content = parseJson(backupJson).asJsonObject
            val version = content.getInt("version") ?: 0
            if (version != 1) {
                return ExclaveBackupSummary(
                    valid = false,
                    version = version,
                    errorMessage = "不支持的 Exclave 备份版本: $version",
                )
            }
            val rawRules = content.getStringArray("rules").orEmpty()
            val ruleNames = rawRules.mapIndexed { idx, encoded ->
                runCatching {
                    unparcelBase64(encoded) { ParcelizeBridge.createRule(it) }.name.trim()
                }.getOrNull().orEmpty().ifBlank { "Rule-${idx + 1}" }
            }
            ExclaveBackupSummary(
                valid = true,
                version = version,
                profileCount = content.getStringArray("profiles")?.size ?: 0,
                groupCount = content.getStringArray("groups")?.size ?: 0,
                ruleCount = rawRules.size,
                assetCount = content.getStringArray("assets")?.size ?: 0,
                settingCount = content.getStringArray("settings")?.size ?: 0,
                ruleNames = ruleNames,
            )
        }.getOrElse { err ->
            ExclaveBackupSummary(valid = false, errorMessage = err.message ?: "无效的 Exclave JSON 备份")
        }
    }

    override fun filterBackupJsonRules(
        backupJson: String,
        includedRuleNames: Set<String>,
        includeProfiles: Boolean,
    ): Result<String> = runCatching {
        val content = parseJson(backupJson).asJsonObject
        val version = content.getInt("version") ?: 0
        require(version == 1) { "不支持的 Exclave 备份版本: $version" }
        val rawRules = content.getStringArray("rules").orEmpty()
        val filteredArray = JsonArray()
        rawRules.forEachIndexed { idx, encoded ->
            val name = runCatching {
                unparcelBase64(encoded) { ParcelizeBridge.createRule(it) }.name.trim()
            }.getOrNull().orEmpty().ifBlank { "Rule-${idx + 1}" }
            if (name in includedRuleNames) {
                filteredArray.add(encoded)
            }
        }
        content.add("rules", filteredArray)
        if (!includeProfiles) {
            content.remove("profiles")
            content.remove("groups")
        }
        GsonBuilder().setPrettyPrinting().create().toJson(content)
    }

    override suspend fun clearSlotBackupRules(targetSlot: Int): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            DataStore.initGlobal()
            val curLock = OrgPolicyLockStore.reloadFromDisk()
            val allRules = SagerDatabase.rulesDao.allRules()
            var removedCount = 0

            when (targetSlot) {
                0 -> {
                    val toDelete = allRules.filter { r ->
                        val n = r.name
                        n !in SCALAR_TOP_ORG_RULE_NAMES &&
                            n !in SCALAR_BOTTOM_ORG_RULE_NAMES &&
                            n !in SCALAR_REC_ORG_RULE_NAMES &&
                            (n in curLock.lockedTopRuleNames ||
                                (n.startsWith(ORG_RULE_PREFIX) && !n.startsWith(ORG_FALLBACK_RULE_PREFIX)))
                    }
                    if (toDelete.isNotEmpty()) {
                        SagerDatabase.rulesDao.deleteRules(toDelete)
                        removedCount = toDelete.size
                    }
                    val subGroupName = if (curLock.subscriptionName.isNotBlank()) "$ORG_GROUP_PREFIX${curLock.subscriptionName}" else ""
                    val groupsToDelete = SagerDatabase.groupDao.allGroups().filter { g ->
                        val n = g.name.orEmpty()
                        val isSubGroup = (curLock.subscriptionUrl.isNotBlank() && g.subscription?.link == curLock.subscriptionUrl) ||
                            (subGroupName.isNotBlank() && n == subGroupName)
                        !isSubGroup &&
                            !n.startsWith(ORG_FALLBACK_GROUP_PREFIX) &&
                            (n.startsWith(ORG_GROUP_PREFIX) || n in curLock.lockedExclaveGroupNames)
                    }
                    if (groupsToDelete.isNotEmpty()) {
                        groupsToDelete.forEach { SagerDatabase.proxyDao.deleteByGroup(it.id) }
                        SagerDatabase.groupDao.deleteGroup(groupsToDelete)
                    }
                    val remainingScalarTop = curLock.lockedTopRuleNames.filter { it in SCALAR_TOP_ORG_RULE_NAMES }.toSet()
                    val deletedGroupNames = groupsToDelete.mapNotNull { it.name }.toSet()
                    OrgPolicyLockStore.updateExclaveLocks(
                        groupNames = curLock.lockedExclaveGroupNames - deletedGroupNames,
                        ruleNames = remainingScalarTop + curLock.lockedFallbackRuleNames,
                        topRuleNames = remainingScalarTop,
                        fallbackRuleNames = curLock.lockedFallbackRuleNames,
                        recRuleNames = curLock.recommendedRuleNames,
                        replaceTop = true,
                    )
                }
                2 -> {
                    val toDelete = allRules.filter { r ->
                        val n = r.name
                        n !in SCALAR_BOTTOM_ORG_RULE_NAMES &&
                            n !in SCALAR_TOP_ORG_RULE_NAMES &&
                            n !in SCALAR_REC_ORG_RULE_NAMES &&
                            (n in curLock.lockedFallbackRuleNames || n.startsWith(ORG_FALLBACK_RULE_PREFIX))
                    }
                    if (toDelete.isNotEmpty()) {
                        SagerDatabase.rulesDao.deleteRules(toDelete)
                        removedCount = toDelete.size
                    }
                    val groupsToDelete = SagerDatabase.groupDao.allGroups().filter { g ->
                        g.name.orEmpty().startsWith(ORG_FALLBACK_GROUP_PREFIX)
                    }
                    if (groupsToDelete.isNotEmpty()) {
                        groupsToDelete.forEach { SagerDatabase.proxyDao.deleteByGroup(it.id) }
                        SagerDatabase.groupDao.deleteGroup(groupsToDelete)
                    }
                    val remainingScalarBottom = curLock.lockedFallbackRuleNames.filter { it in SCALAR_BOTTOM_ORG_RULE_NAMES }.toSet()
                    val deletedGroupNames = groupsToDelete.mapNotNull { it.name }.toSet()
                    OrgPolicyLockStore.updateExclaveLocks(
                        groupNames = curLock.lockedExclaveGroupNames - deletedGroupNames,
                        ruleNames = curLock.lockedTopRuleNames + remainingScalarBottom,
                        topRuleNames = curLock.lockedTopRuleNames,
                        fallbackRuleNames = remainingScalarBottom,
                        recRuleNames = curLock.recommendedRuleNames,
                        replaceFallback = true,
                    )
                }
                1 -> {
                    val toDelete = allRules.filter { r ->
                        val n = r.name
                        n !in SCALAR_REC_ORG_RULE_NAMES &&
                            n !in SCALAR_TOP_ORG_RULE_NAMES &&
                            n !in SCALAR_BOTTOM_ORG_RULE_NAMES &&
                            (n in curLock.recommendedRuleNames || n.startsWith(ORG_REC_PREFIX))
                    }
                    if (toDelete.isNotEmpty()) {
                        SagerDatabase.rulesDao.deleteRules(toDelete)
                        removedCount = toDelete.size
                    }
                    val remainingScalarRec = curLock.recommendedRuleNames.filter { it in SCALAR_REC_ORG_RULE_NAMES }.toSet()
                    OrgPolicyLockStore.updateExclaveLocks(
                        groupNames = curLock.lockedExclaveGroupNames,
                        ruleNames = curLock.lockedExclaveRuleNames,
                        topRuleNames = curLock.lockedTopRuleNames,
                        fallbackRuleNames = curLock.lockedFallbackRuleNames,
                        recRuleNames = remainingScalarRec,
                        replaceRec = true,
                    )
                }
            }
            if (removedCount > 0) {
                enforceOrgRulePriorityOrder()
            }
            removedCount
        }
    }

    private fun isOrgGroupEntity(group: ProxyGroup): Boolean {
        return OrgPolicyLockStore.isExclaveGroupLockedByOrg(group.name, group.subscription?.link) ||
            group.name.orEmpty().startsWith(ORG_GROUP_PREFIX)
    }

    private suspend fun insertGroupsAndProfilesSafely(
        groups: List<ProxyGroup>,
        profiles: List<ProxyEntity>,
        mapGroupName: (String) -> String,
        fallbackGroupName: String,
        onGroupCreatedName: ((String) -> Unit)? = null,
    ): Pair<Map<Long, Long>, Map<Long, Long>> {
        val groupIdMap = mutableMapOf<Long, Long>()
        val insertedGroups = mutableListOf<ProxyGroup>()
        groups.forEach { g ->
            val oldId = g.id
            val finalName = mapGroupName(g.name.orEmpty())
            onGroupCreatedName?.invoke(finalName)
            val inserted = GroupManager.createGroup(
                g.apply {
                    id = 0L
                    name = finalName
                }
            )
            if (oldId > 0L) {
                groupIdMap[oldId] = inserted.id
            }
            insertedGroups += inserted
        }

        val fallbackGroupId = groupIdMap.values.firstOrNull() ?: if (profiles.isNotEmpty()) {
            onGroupCreatedName?.invoke(fallbackGroupName)
            GroupManager.createGroup(
                ProxyGroup(name = fallbackGroupName, type = GroupType.BASIC)
            ).id
        } else {
            0L
        }

        val profileIdMap = mutableMapOf<Long, Long>()
        val insertedProfiles = mutableListOf<ProxyEntity>()
        profiles.forEach { p ->
            val oldPid = p.id
            val targetGid = groupIdMap[p.groupId] ?: fallbackGroupId
            p.id = 0L
            p.groupId = targetGid
            val newPid = SagerDatabase.proxyDao.addProxy(p)
            p.id = newPid
            if (oldPid > 0L) {
                profileIdMap[oldPid] = newPid
            }
            insertedProfiles += p
        }

        val updatedProfiles = mutableListOf<ProxyEntity>()
        insertedProfiles.forEach { p ->
            var changed = false
            if (p.type == ProxyEntity.TYPE_CHAIN && p.chainBean != null) {
                val cb = p.chainBean!!
                val remapped = cb.proxies.mapNotNull { old ->
                    profileIdMap[old] ?: old.takeIf { SagerDatabase.proxyDao.getById(it) != null }
                }
                if (remapped != cb.proxies) {
                    cb.proxies = remapped
                    changed = true
                }
            }
            if (p.type == ProxyEntity.TYPE_BALANCER && p.balancerBean != null) {
                val bb = p.balancerBean!!
                if (bb.type == io.nekohasekai.sagernet.fmt.internal.BalancerBean.TYPE_LIST) {
                    val remapped = bb.proxies.mapNotNull { old ->
                        profileIdMap[old] ?: old.takeIf { SagerDatabase.proxyDao.getById(it) != null }
                    }
                    if (remapped != bb.proxies) {
                        bb.proxies = remapped
                        changed = true
                    }
                } else if (bb.type == io.nekohasekai.sagernet.fmt.internal.BalancerBean.TYPE_GROUP) {
                    val mappedGid = groupIdMap[bb.groupId]
                    if (mappedGid != null && mappedGid != bb.groupId) {
                        bb.groupId = mappedGid
                        changed = true
                    }
                }
            }
            if (changed) {
                updatedProfiles += p
            }
        }
        if (updatedProfiles.isNotEmpty()) {
            SagerDatabase.proxyDao.updateProxy(updatedProfiles)
        }

        insertedGroups.forEach { g ->
            var changed = false
            if (g.frontProxy > 0L) {
                g.frontProxy = profileIdMap[g.frontProxy] ?: -1L
                changed = true
            }
            if (g.landingProxy > 0L) {
                g.landingProxy = profileIdMap[g.landingProxy] ?: -1L
                changed = true
            }
            if (changed) {
                GroupManager.updateGroup(g, reconfigureUpdater = false)
            }
        }

        return groupIdMap to profileIdMap
    }

    private fun mergeAssetsSafely(assets: List<AssetEntity>?) {
        if (assets.isNullOrEmpty()) return
        assets.forEach { asset ->
            if (asset.name.isBlank()) return@forEach
            asset.id = 0L
            SagerDatabase.assetDao.create(asset)
        }
    }

    private fun mergeSettingsSafely(
        settings: List<KeyValuePair>?,
        skipLockedPrefs: Boolean,
        skipSelectionKeys: Boolean,
    ) {
        if (settings.isNullOrEmpty()) return
        val lockState = OrgPolicyLockStore.reloadFromDisk()
        val lockedBypassMode = OrgPolicyLockStore.getLockedVpnBypassMode(lockState)
        val selectionKeys = setOf(
            Key.PROFILE_ID,
            Key.PROFILE_CURRENT,
            Key.PROFILE_STARTED,
            Key.PROFILE_GROUP,
        )
        settings.forEach { kv ->
            if (kv.key.isBlank()) return@forEach
            if (skipSelectionKeys && kv.key in selectionKeys) return@forEach
            if (skipLockedPrefs && OrgPolicyLockStore.isExclavePrefLockedByOrg(kv.key)) return@forEach
            if (skipLockedPrefs && kv.key == Key.INDIVIDUAL && lockedBypassMode != null) {
                val merged = OrgPolicyLockStore.mergeVpnIndividualPackages(
                    existingIndividual = kv.string.orEmpty(),
                    effectiveBypass = lockedBypassMode,
                    previousBypass = lockedBypassMode,
                    state = lockState,
                )
                PublicDatabase.kvPairDao.put(KeyValuePair(Key.INDIVIDUAL).put(merged.joinToString("\n")))
                return@forEach
            }
            PublicDatabase.kvPairDao.put(kv)
        }
    }

    private fun remapRulesSafely(
        rules: List<RuleEntity>,
        profileIdMap: Map<Long, Long>,
    ): List<RuleEntity> {
        return rules.map { r ->
            r.apply {
                id = 0L
                if (outbound > 0L) {
                    outbound = profileIdMap[outbound]
                        ?: outbound.takeIf { SagerDatabase.proxyDao.getById(it) != null }
                        ?: 0L
                }
            }
        }
    }

    private fun enforcePostImportOrgState() {
        DataStore.initGlobal()
        val orgLock = OrgPolicyLockStore.reloadFromDisk()

        val allProxies = SagerDatabase.proxyDao.getAll()
        val orgGroupIds = SagerDatabase.groupDao.allGroups()
            .filter { OrgPolicyLockStore.isExclaveGroupLockedByOrg(it.name, it.subscription?.link) }
            .map { it.id }
            .toSet()

        if (OrgPolicyLockStore.shouldLockSelectedProxyToOrgGroup() && orgGroupIds.isNotEmpty()) {
            val orgProxies = allProxies.filter { it.groupId in orgGroupIds }
            if (orgProxies.isNotEmpty() && orgProxies.none { it.id == DataStore.selectedProxy }) {
                DataStore.selectedProxy = orgProxies.first().id
                DataStore.selectedGroup = orgProxies.first().groupId
            }
        } else if (allProxies.isNotEmpty() && allProxies.none { it.id == DataStore.selectedProxy }) {
            DataStore.selectedProxy = allProxies.first().id
            DataStore.selectedGroup = allProxies.first().groupId
        }

        if (orgLock.activePolicyId.isNotBlank()) {
            if (orgLock.lockedExclavePrefs.isNotEmpty()) {
                applyOrgGlobalPreferences(orgLock.lockedExclavePrefs)
            }
            val lockedBypass = OrgPolicyLockStore.getLockedVpnBypassMode(orgLock)
            if (lockedBypass != null) {
                DataStore.proxyApps = true
                DataStore.bypass = lockedBypass
                val merged = OrgPolicyLockStore.mergeVpnIndividualPackages(
                    existingIndividual = DataStore.individual,
                    effectiveBypass = lockedBypass,
                    previousBypass = lockedBypass,
                    state = orgLock,
                )
                DataStore.individual = merged.joinToString("\n")
            }
            if (OrgPolicyLockStore.shouldEnforceTrafficSniffing(orgLock)) {
                DataStore.trafficSniffing = true
            }
            if (orgLock.lockedExclaveRuleNames.isNotEmpty() ||
                orgLock.blocklistDomains.isNotEmpty() ||
                orgLock.allowlistDomains.isNotEmpty() ||
                orgLock.enforceBlockNonWhitelist
            ) {
                DataStore.routeMode = RouteMode.RULE
            }
        }
    }

    suspend fun restoreBackupPreservingOrg(
        decodedProfiles: List<ProxyEntity>?,
        decodedGroups: List<ProxyGroup>?,
        decodedRules: List<RuleEntity>?,
        decodedAssets: List<AssetEntity>?,
        decodedSettings: List<KeyValuePair>?,
        preserveExistingOrgItems: Boolean = ExclaveOrgHooks.hasActiveOrgPolicy(),
    ): String {
        var restoredProfileCount = 0
        var restoredGroupCount = 0
        var restoredRuleCount = 0
        var profileIdMap: Map<Long, Long> = emptyMap()

        if (!preserveExistingOrgItems) {
            if (decodedProfiles != null || decodedGroups != null) {
                SagerDatabase.proxyDao.reset()
                SagerDatabase.groupDao.reset()
                val groups = decodedGroups.orEmpty()
                val profiles = decodedProfiles.orEmpty()
                val (_, pMap) = insertGroupsAndProfilesSafely(
                    groups = groups,
                    profiles = profiles,
                    mapGroupName = { it.ifBlank { "默认分组" } },
                    fallbackGroupName = "导入分组",
                )
                profileIdMap = pMap
                restoredGroupCount = groups.size
                restoredProfileCount = profiles.size
            }
            if (decodedRules != null) {
                SagerDatabase.rulesDao.reset()
                val safeRules = remapRulesSafely(decodedRules, profileIdMap)
                if (safeRules.isNotEmpty()) {
                    SagerDatabase.rulesDao.insert(safeRules)
                }
                restoredRuleCount = safeRules.size
            }
            if (decodedAssets != null) {
                SagerDatabase.assetDao.reset()
                mergeAssetsSafely(decodedAssets)
            }
            if (decodedSettings != null) {
                PublicDatabase.kvPairDao.reset()
                mergeSettingsSafely(decodedSettings, skipLockedPrefs = false, skipSelectionKeys = false)
            }
        } else {
            if (decodedProfiles != null || decodedGroups != null) {
                val existingGroups = SagerDatabase.groupDao.allGroups()
                val existingOrgGroups = existingGroups.filter { isOrgGroupEntity(it) }
                val existingOrgGroupIds = existingOrgGroups.map { it.id }.toSet()
                val existingPersonalGroups = existingGroups.filterNot { isOrgGroupEntity(it) }

                val personalProfiles = SagerDatabase.proxyDao.getAll().filterNot { it.groupId in existingOrgGroupIds }
                if (personalProfiles.isNotEmpty()) {
                    SagerDatabase.proxyDao.deleteProxy(personalProfiles)
                }
                if (existingPersonalGroups.isNotEmpty()) {
                    SagerDatabase.groupDao.deleteGroup(existingPersonalGroups)
                }

                val backupOrgGroupIds = decodedGroups.orEmpty().filter { isOrgGroupEntity(it) }.map { it.id }.toSet()
                val safeGroups = decodedGroups.orEmpty().filterNot { isOrgGroupEntity(it) }
                val safeProfiles = decodedProfiles.orEmpty().filterNot { it.groupId in backupOrgGroupIds }

                val (_, pMap) = insertGroupsAndProfilesSafely(
                    groups = safeGroups,
                    profiles = safeProfiles,
                    mapGroupName = { ExclaveOrgHooks.sanitizePersonalGroupName(it) ?: "个人分组" },
                    fallbackGroupName = "个人导入分组",
                )
                profileIdMap = pMap
                restoredGroupCount = safeGroups.size
                restoredProfileCount = safeProfiles.size
            }

            if (decodedRules != null) {
                val rulesToDelete = SagerDatabase.rulesDao.allRules().filterNot {
                    OrgPolicyLockStore.isExclaveRuleLockedByOrg(it.name) || it.name == USER_NET_BLOCK_RULE
                }
                if (rulesToDelete.isNotEmpty()) {
                    SagerDatabase.rulesDao.deleteRules(rulesToDelete)
                }
                val filteredRules = decodedRules.filterNot {
                    OrgPolicyLockStore.isReservedOrgRuleName(it.name) ||
                        OrgPolicyLockStore.isExclaveRuleLockedByOrg(it.name) ||
                        it.name == USER_NET_BLOCK_RULE
                }
                val safeRules = remapRulesSafely(filteredRules, profileIdMap)
                if (safeRules.isNotEmpty()) {
                    SagerDatabase.rulesDao.insert(safeRules)
                }
                restoredRuleCount = safeRules.size
            }

            if (decodedAssets != null) {
                mergeAssetsSafely(decodedAssets)
            }
            if (decodedSettings != null) {
                mergeSettingsSafely(decodedSettings, skipLockedPrefs = true, skipSelectionKeys = true)
            }
        }

        enforcePostImportOrgState()
        if (OrgPolicyLockStore.reloadFromDisk().activePolicyId.isNotBlank()) {
            enforceOrgRulePriorityOrder()
        }
        return buildString {
            append(if (preserveExistingOrgItems) "已导入个人配置并保留组织锁定策略：" else "已恢复 ")
            append("节点 $restoredProfileCount 个 · 分组 $restoredGroupCount 个 · 路由 $restoredRuleCount 条")
        }
    }

    override suspend fun importConfigBackupJson(
        backupJson: String,
        restoreProfiles: Boolean,
        restoreRules: Boolean,
        restoreSettings: Boolean,
        mergeWithPersonal: Boolean,
        lockMergedItems: Boolean,
        targetSlot: Int,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val content = parseJson(backupJson).asJsonObject
            val version = content.getInt("version")
            require(version == 1) { "无效的 Exclave 备份文件版本: $version" }

            val decodedProfiles = if (restoreProfiles && content.contains("profiles")) {
                content.getStringArray("profiles").orEmpty().map { encoded ->
                    unparcelBase64(encoded) { ProxyEntity.CREATOR.createFromParcel(it) }
                }
            } else null

            val decodedGroups = if (restoreProfiles && content.contains("groups")) {
                content.getStringArray("groups").orEmpty().map { encoded ->
                    unparcelBase64(encoded) { ProxyGroup.CREATOR.createFromParcel(it) }
                }
            } else null

            val decodedRules = if (restoreRules && content.contains("rules")) {
                content.getStringArray("rules").orEmpty().map { encoded ->
                    unparcelBase64(encoded) { ParcelizeBridge.createRule(it) }
                }
            } else null

            val decodedAssets = if (restoreRules && content.contains("assets")) {
                content.getStringArray("assets").orEmpty().map { encoded ->
                    unparcelBase64(encoded) { ParcelizeBridge.createAsset(it) }
                }
            } else null

            val decodedSettings = if (restoreSettings && content.contains("settings")) {
                content.getStringArray("settings").orEmpty().map { encoded ->
                    unparcelBase64(encoded) { KeyValuePair.CREATOR.createFromParcel(it) }
                }
            } else null

            val wasRunning = isTunnelRunning()
            if (wasRunning) {
                SagerNet.stopService()
            }

            val isSlotLocked = (mergeWithPersonal && lockMergedItems) || (targetSlot == 0 || targetSlot == 2)
            val isSlotRecommended = (mergeWithPersonal && !lockMergedItems) || (targetSlot == 1)

            val orgGroupNamesFromBackup = mutableSetOf<String>()
            val orgTopRuleNamesFromBackup = mutableSetOf<String>()
            val orgFallbackRuleNamesFromBackup = mutableSetOf<String>()
            val orgRecRuleNamesFromBackup = mutableSetOf<String>()

            val preLock = OrgPolicyLockStore.reloadFromDisk()
            if (isSlotLocked) {
                val isFallbackTarget = (targetSlot == 2)
                var profileIdMap: Map<Long, Long> = emptyMap()
                if (decodedGroups != null || decodedProfiles != null) {
                    val existingSlotGroups = SagerDatabase.groupDao.allGroups().filter { g ->
                        val n = g.name.orEmpty()
                        if (isFallbackTarget) {
                            n.startsWith(ORG_FALLBACK_GROUP_PREFIX)
                        } else {
                            !n.startsWith(ORG_FALLBACK_GROUP_PREFIX) && isOrgGroupEntity(g)
                        }
                    }
                    if (existingSlotGroups.isNotEmpty()) {
                        existingSlotGroups.forEach { SagerDatabase.proxyDao.deleteByGroup(it.id) }
                        SagerDatabase.groupDao.deleteGroup(existingSlotGroups)
                    }
                    val (_, pMap) = insertGroupsAndProfilesSafely(
                        groups = decodedGroups.orEmpty(),
                        profiles = decodedProfiles.orEmpty(),
                        mapGroupName = { raw ->
                            val clean = raw
                                .removePrefix(ORG_FALLBACK_GROUP_PREFIX)
                                .removePrefix(ORG_GROUP_PREFIX)
                                .ifBlank { if (isFallbackTarget) "Fallback" else "Corporate" }
                            if (isFallbackTarget) "$ORG_FALLBACK_GROUP_PREFIX$clean" else "$ORG_GROUP_PREFIX$clean"
                        },
                        fallbackGroupName = if (isFallbackTarget) "${ORG_FALLBACK_GROUP_PREFIX}Nodes" else "${ORG_GROUP_PREFIX}Nodes",
                        onGroupCreatedName = { orgGroupNamesFromBackup += it },
                    )
                    profileIdMap = pMap
                }

                if (decodedRules != null) {
                    val preparedRules = mutableListOf<RuleEntity>()
                    val seenNamesInBatch = mutableSetOf<String>()
                    decodedRules.forEachIndexed { idx, r ->
                        val rawName = r.name.trim()
                        val normalized = when {
                            isFallbackTarget -> {
                                val stripped = rawName
                                    .removePrefix(ORG_RULE_PREFIX)
                                    .removePrefix(ORG_REC_PREFIX)
                                    .trim()
                                stripped.ifBlank { "FallbackRule-${idx + 1}" }
                            }
                            else -> {
                                val stripped = rawName
                                    .removePrefix(ORG_FALLBACK_RULE_PREFIX)
                                    .removePrefix(ORG_REC_PREFIX)
                                    .trim()
                                stripped.ifBlank { "TopRule-${idx + 1}" }
                            }
                        }
                        if (normalized == USER_NET_BLOCK_RULE) return@forEachIndexed
                        if (isFallbackTarget && (normalized in SCALAR_TOP_ORG_RULE_NAMES || normalized in preLock.lockedTopRuleNames)) {
                            return@forEachIndexed
                        }
                        if (!isFallbackTarget && normalized in SCALAR_BOTTOM_ORG_RULE_NAMES) {
                            return@forEachIndexed
                        }
                        if (!seenNamesInBatch.add(normalized)) return@forEachIndexed
                        if (isFallbackTarget) {
                            orgFallbackRuleNamesFromBackup += normalized
                        } else {
                            orgTopRuleNamesFromBackup += normalized
                        }
                        r.apply {
                            name = normalized
                            enabled = true
                        }
                        preparedRules += r
                    }

                    val incomingNameSet = if (isFallbackTarget) orgFallbackRuleNamesFromBackup else orgTopRuleNamesFromBackup
                    val oldSlotRules = SagerDatabase.rulesDao.allRules().filter { existing ->
                        val n = existing.name
                        val matchesOldSlot = if (isFallbackTarget) {
                            n !in SCALAR_BOTTOM_ORG_RULE_NAMES &&
                                (n in preLock.lockedFallbackRuleNames || n.startsWith(ORG_FALLBACK_RULE_PREFIX))
                        } else {
                            n !in SCALAR_TOP_ORG_RULE_NAMES &&
                                (n in preLock.lockedTopRuleNames ||
                                    (n.startsWith(ORG_RULE_PREFIX) && !n.startsWith(ORG_FALLBACK_RULE_PREFIX)))
                        }
                        val matchesIncomingDuplicate = n in incomingNameSet &&
                            n != USER_NET_BLOCK_RULE &&
                            n !in SCALAR_TOP_ORG_RULE_NAMES &&
                            n !in SCALAR_BOTTOM_ORG_RULE_NAMES
                        matchesOldSlot || matchesIncomingDuplicate
                    }
                    if (oldSlotRules.isNotEmpty()) {
                        SagerDatabase.rulesDao.deleteRules(oldSlotRules)
                    }

                    val importedOrgRules = remapRulesSafely(
                        rules = preparedRules,
                        profileIdMap = profileIdMap,
                    )
                    if (importedOrgRules.isNotEmpty()) {
                        SagerDatabase.rulesDao.insert(importedOrgRules)
                    }
                }

                mergeAssetsSafely(decodedAssets)
                mergeSettingsSafely(decodedSettings, skipLockedPrefs = false, skipSelectionKeys = true)

                val keptOtherGroups = preLock.lockedExclaveGroupNames.filter { g ->
                    if (isFallbackTarget) !g.startsWith(ORG_FALLBACK_GROUP_PREFIX)
                    else g.startsWith(ORG_FALLBACK_GROUP_PREFIX) ||
                        (preLock.subscriptionName.isNotBlank() && g == "$ORG_GROUP_PREFIX${preLock.subscriptionName}")
                }.toSet()
                val nextGroupNames = keptOtherGroups + orgGroupNamesFromBackup

                if (isFallbackTarget) {
                    val activeScalarBottom = preLock.lockedFallbackRuleNames.filter { it in SCALAR_BOTTOM_ORG_RULE_NAMES }.toSet()
                    val nextFallback = activeScalarBottom + orgFallbackRuleNamesFromBackup
                    OrgPolicyLockStore.updateExclaveLocks(
                        groupNames = nextGroupNames,
                        ruleNames = preLock.lockedTopRuleNames + nextFallback,
                        topRuleNames = preLock.lockedTopRuleNames,
                        fallbackRuleNames = nextFallback,
                        recRuleNames = preLock.recommendedRuleNames,
                        replaceFallback = true,
                    )
                } else {
                    val activeScalarTop = preLock.lockedTopRuleNames.filter { it in SCALAR_TOP_ORG_RULE_NAMES }.toSet()
                    val nextTop = activeScalarTop + orgTopRuleNamesFromBackup
                    OrgPolicyLockStore.updateExclaveLocks(
                        groupNames = nextGroupNames,
                        ruleNames = nextTop + preLock.lockedFallbackRuleNames,
                        topRuleNames = nextTop,
                        fallbackRuleNames = preLock.lockedFallbackRuleNames,
                        recRuleNames = preLock.recommendedRuleNames,
                        replaceTop = true,
                    )
                }
            } else if (isSlotRecommended) {
                var profileIdMap: Map<Long, Long> = emptyMap()
                if (decodedGroups != null || decodedProfiles != null) {
                    val existingRecGroups = SagerDatabase.groupDao.allGroups().filter {
                        val n = it.name.orEmpty()
                        n.startsWith(ORG_REC_PREFIX) && !OrgPolicyLockStore.isExclaveGroupLockedByOrg(n, it.subscription?.link)
                    }
                    if (existingRecGroups.isNotEmpty()) {
                        existingRecGroups.forEach { SagerDatabase.proxyDao.deleteByGroup(it.id) }
                        SagerDatabase.groupDao.deleteGroup(existingRecGroups)
                    }

                    val safeGroups = decodedGroups.orEmpty().filterNot { isOrgGroupEntity(it) }
                    val backupOrgGroupIds = decodedGroups.orEmpty().filter { isOrgGroupEntity(it) }.map { it.id }.toSet()
                    val safeProfiles = decodedProfiles.orEmpty().filterNot { it.groupId in backupOrgGroupIds }

                    val (_, pMap) = insertGroupsAndProfilesSafely(
                        groups = safeGroups,
                        profiles = safeProfiles,
                        mapGroupName = { raw ->
                            val origName = raw.removePrefix(ORG_GROUP_PREFIX).removePrefix(ORG_FALLBACK_GROUP_PREFIX).ifBlank { "Recommended" }
                            if (origName.startsWith(ORG_REC_PREFIX)) origName else "$ORG_REC_PREFIX$origName"
                        },
                        fallbackGroupName = "${ORG_REC_PREFIX}Nodes",
                    )
                    profileIdMap = pMap
                }

                if (decodedRules != null) {
                    val preparedRecRules = mutableListOf<RuleEntity>()
                    val seenRecNames = mutableSetOf<String>()
                    decodedRules.forEachIndexed { idx, r ->
                        val rawName = r.name
                            .removePrefix(ORG_RULE_PREFIX)
                            .removePrefix(ORG_FALLBACK_RULE_PREFIX)
                            .trim()
                            .ifBlank { "RecRule-${idx + 1}" }
                        if (rawName == USER_NET_BLOCK_RULE ||
                            rawName in SCALAR_TOP_ORG_RULE_NAMES ||
                            rawName in SCALAR_BOTTOM_ORG_RULE_NAMES ||
                            rawName in SCALAR_REC_ORG_RULE_NAMES ||
                            rawName in preLock.lockedTopRuleNames ||
                            rawName in preLock.lockedFallbackRuleNames ||
                            OrgPolicyLockStore.isReservedOrgRuleName(rawName) ||
                            OrgPolicyLockStore.isExclaveRuleLockedByOrg(rawName)
                        ) {
                            return@forEachIndexed
                        }
                        if (!seenRecNames.add(rawName)) return@forEachIndexed
                        orgRecRuleNamesFromBackup += rawName
                        r.apply { name = rawName }
                        preparedRecRules += r
                    }

                    val oldRecRules = SagerDatabase.rulesDao.allRules().filter { existing ->
                        val n = existing.name
                        val matchesOldRec = n !in SCALAR_REC_ORG_RULE_NAMES &&
                            n !in SCALAR_TOP_ORG_RULE_NAMES &&
                            n !in SCALAR_BOTTOM_ORG_RULE_NAMES &&
                            (n in preLock.recommendedRuleNames || n.startsWith(ORG_REC_PREFIX))
                        val matchesDuplicatePersonal = n in orgRecRuleNamesFromBackup &&
                            !OrgPolicyLockStore.isExclaveRuleLockedByOrg(n) &&
                            n != USER_NET_BLOCK_RULE
                        matchesOldRec || matchesDuplicatePersonal
                    }
                    if (oldRecRules.isNotEmpty()) {
                        SagerDatabase.rulesDao.deleteRules(oldRecRules)
                    }

                    val importedRecRules = remapRulesSafely(
                        rules = preparedRecRules,
                        profileIdMap = profileIdMap,
                    )
                    if (importedRecRules.isNotEmpty()) {
                        SagerDatabase.rulesDao.insert(importedRecRules)
                    }
                }

                mergeAssetsSafely(decodedAssets)
                mergeSettingsSafely(decodedSettings, skipLockedPrefs = true, skipSelectionKeys = true)

                val activeScalarRec = preLock.recommendedRuleNames.filter { it in SCALAR_REC_ORG_RULE_NAMES }.toSet()
                OrgPolicyLockStore.updateExclaveLocks(
                    groupNames = preLock.lockedExclaveGroupNames,
                    ruleNames = preLock.lockedExclaveRuleNames,
                    topRuleNames = preLock.lockedTopRuleNames,
                    fallbackRuleNames = preLock.lockedFallbackRuleNames,
                    recRuleNames = activeScalarRec + orgRecRuleNamesFromBackup,
                    replaceRec = true,
                )
            } else {
                val preserveOrg = preLock.activePolicyId.isNotBlank()
                return@runCatching restoreBackupPreservingOrg(
                    decodedProfiles = decodedProfiles,
                    decodedGroups = decodedGroups,
                    decodedRules = decodedRules,
                    decodedAssets = decodedAssets,
                    decodedSettings = decodedSettings,
                    preserveExistingOrgItems = preserveOrg,
                )
            }

            enforcePostImportOrgState()
            if (OrgPolicyLockStore.reloadFromDisk().activePolicyId.isNotBlank()) {
                enforceOrgRulePriorityOrder()
            }

            val effectiveRuleCount = orgTopRuleNamesFromBackup.size + orgFallbackRuleNamesFromBackup.size + orgRecRuleNamesFromBackup.size
            buildString {
                append("已增量叠加配置并保留个人配置：")
                append("节点 ${decodedProfiles?.size ?: 0} 个 · ")
                append("分组 ${decodedGroups?.size ?: 0} 个 · ")
                append("路由 $effectiveRuleCount 条 · ")
                append("全局参数 ${decodedSettings?.size ?: 0} 项")
            }
        }
    }

    override fun startTunnel(): Result<Unit> = runCatching {
        check(ExclaveNativeCore.isAvailable) {
            "Exclave Go 原生内核 (libgojni.so) 未打包到当前构建中，当前仅支持订阅与策略规则同步"
        }
        val orgGroups = SagerDatabase.groupDao.allGroups()
            .filter { OrgPolicyLockStore.isExclaveGroupLockedByOrg(it.name, it.subscription?.link) }
        if (OrgPolicyLockStore.shouldLockSelectedProxyToOrgGroup() && orgGroups.isNotEmpty()) {
            val orgProfiles = orgGroups.flatMap { SagerDatabase.proxyDao.getByGroup(it.id) }
            if (orgProfiles.isNotEmpty() && orgProfiles.none { it.id == DataStore.selectedProxy }) {
                DataStore.selectedProxy = orgProfiles.first().id
            }
        }
        if (DataStore.selectedProxy <= 0L) {
            val firstOrg = orgGroups.firstOrNull()
            val fallbackNode = firstOrg?.let { SagerDatabase.proxyDao.getByGroup(it.id).firstOrNull() }
                ?: SagerDatabase.proxyDao.getAll().firstOrNull()
            if (fallbackNode != null) {
                DataStore.selectedProxy = fallbackNode.id
            }
        }
        check(DataStore.selectedProxy > 0L) { "尚未导入或同步可用代理节点，无法启动隧道" }
        DataStore.serviceMode = Key.MODE_VPN
        SagerNet.startService()
    }

    override fun reloadTunnel(): Result<Unit> = runCatching {
        SagerNet.reloadService()
    }

    override fun stopTunnel(): Result<Unit> = runCatching {
        SagerNet.stopService()
    }

    override fun isTunnelRunning(): Boolean =
        SagerNet.started && DataStore.startedProfile > 0L

    override fun currentNodeSummary(): String =
        SagerNet.currentProfile?.displayName() ?: "未选择节点"

    override fun clearOrgManagedRoutingAndStop(): Result<Unit> = runCatching {
        if (isTunnelRunning()) {
            SagerNet.stopService()
        }
        val orgRules = SagerDatabase.rulesDao.allRules().filter {
            OrgPolicyLockStore.isExclaveRuleLockedByOrg(it.name) ||
                it.name in SCALAR_TOP_ORG_RULE_NAMES ||
                it.name in SCALAR_BOTTOM_ORG_RULE_NAMES ||
                it.name.startsWith(ORG_RULE_PREFIX) ||
                it.name.startsWith(ORG_FALLBACK_RULE_PREFIX)
        }
        if (orgRules.isNotEmpty()) {
            SagerDatabase.rulesDao.deleteRules(orgRules)
        }
        val orgGroups = SagerDatabase.groupDao.allGroups().filter {
            OrgPolicyLockStore.isExclaveGroupLockedByOrg(it.name, it.subscription?.link) ||
                it.name.orEmpty().startsWith(ORG_GROUP_PREFIX) ||
                it.name.orEmpty().startsWith(ORG_FALLBACK_GROUP_PREFIX)
        }
        if (orgGroups.isNotEmpty()) {
            orgGroups.forEach { SagerDatabase.proxyDao.deleteByGroup(it.id) }
            SagerDatabase.groupDao.deleteGroup(orgGroups)
        }
        DataStore.proxyApps = false
        DataStore.individual = ""
        OrgPolicyLockStore.updateExclaveLocks(
            groupNames = emptySet(),
            ruleNames = emptySet(),
            topRuleNames = emptySet(),
            fallbackRuleNames = emptySet(),
            recRuleNames = emptySet(),
            replaceTop = true,
            replaceFallback = true,
            replaceRec = true,
        )
    }
}
