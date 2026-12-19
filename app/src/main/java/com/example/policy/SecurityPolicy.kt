package com.example.policy

import android.os.UserManager
import com.workguard.orgpolicy.OrgAppTrafficMode
import com.workguard.orgpolicy.OrgGovernancePolicy
import com.workguard.orgpolicy.OrgPackagePolicy
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class SecurityPolicy(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val version: Long,
    val issuedAt: Long,
    val nonce: String = UUID.randomUUID().toString(),
    val adminFingerprint: String,
    val telemetryBlacklist: List<String>,
    val allowedApps: List<String>,
    val allowedDomains: List<String>,
    val blockedDomains: List<String> = emptyList(),
    val disallowUnknownSources: Boolean = true,
    val enforceAlwaysOnVpn: Boolean = true,
    val exitWipeSideloaded: Boolean = true,
    val orgName: String = "企业安全工作区",
    val subscriptionName: String = "企业专网订阅",
    val subscriptionUrl: String = "",
    val policySyncBaseUrl: String = "",
    val syncIntervalMinutes: Int = 60,
    val reportEndpointEnabled: Boolean = false,
    val allowRemoteWipe: Boolean = true,
    val sealedDirectives: List<String> = emptyList(),
    val enforceBlockNonWhitelist: Boolean = false,
    val allowThirdPartySideload: Boolean = true,
    val blockedPackages: List<String> = emptyList(),
    val enforcedRestrictions: List<String> = emptyList(),
    val enforcedSystemOptions: Map<String, Boolean> = emptyMap(),
    val enforcedExclavePrefs: Map<String, String> = emptyMap(),
    val lockedProtectedPackages: List<String> = emptyList(),
    val bypassPackages: List<String> = emptyList(),
    val packagePolicies: List<OrgPackagePolicy> = emptyList(),
    val exclaveBackupJson: String = "",
    val lockSelectedProxyToOrgGroup: Boolean = false,
    val recommendedDomains: List<String> = emptyList(),
    val recommendedRestrictions: List<String> = emptyList(),
    val recommendedSystemOptions: Map<String, Boolean> = emptyMap(),
    val recommendedExclavePrefs: Map<String, String> = emptyMap(),
    val recommendedExclaveBackupJson: String = "",
    val fallbackExclaveBackupJson: String = "",
    val lockedTopRuleNames: List<String> = emptyList(),
    val lockedFallbackRuleNames: List<String> = emptyList(),
    val recommendedRuleNames: List<String> = emptyList(),
) {
    fun effectiveRestrictions(): List<String> = buildList {
        addAll(enforcedRestrictions)
        if (disallowUnknownSources) {
            add(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
            add(UserManager.DISALLOW_INSTALL_APPS)
        }
    }.filter { it.isNotBlank() }.distinct()

    fun toOrgGovernancePolicy(signatureBase64: String = ""): OrgGovernancePolicy {
        return OrgGovernancePolicy(
            policyId = "pol-${version}-${adminFingerprint.take(12)}",
            orgName = orgName,
            version = version,
            issuedAtEpochSec = issuedAt / 1000L,
            signatureBase64 = signatureBase64,
            subscriptionName = subscriptionName,
            subscriptionUrl = subscriptionUrl,
            lockSelectedProxyToOrgGroup = lockSelectedProxyToOrgGroup,
            blocklistDomains = blockedDomains,
            allowlistDomains = allowedDomains,
            recommendedDomains = recommendedDomains,
            bypassPackages = bypassPackages.ifEmpty { allowedApps },
            enforceBlockNonWhitelist = enforceBlockNonWhitelist,
            alwaysOnVpnLockdown = enforceAlwaysOnVpn,
            enforcedRestrictions = effectiveRestrictions(),
            enforcedSystemOptions = enforcedSystemOptions,
            enforcedExclavePrefs = enforcedExclavePrefs,
            recommendedRestrictions = recommendedRestrictions,
            recommendedSystemOptions = recommendedSystemOptions,
            recommendedExclavePrefs = recommendedExclavePrefs,
            lockedProtectedPackages = lockedProtectedPackages,
            blockedPackages = blockedPackages,
            telemetryBlacklist = telemetryBlacklist,
            packagePolicies = packagePolicies,
            allowThirdPartySideload = allowThirdPartySideload,
            exitWipeSideloaded = exitWipeSideloaded,
            exclaveBackupJson = exclaveBackupJson,
            recommendedExclaveBackupJson = recommendedExclaveBackupJson,
            fallbackExclaveBackupJson = fallbackExclaveBackupJson,
            lockedTopRuleNames = lockedTopRuleNames,
            lockedFallbackRuleNames = lockedFallbackRuleNames,
            recommendedRuleNames = recommendedRuleNames,
        )
    }

    fun toJsonString(): String {
        val json = JSONObject()
        json.put("schemaVersion", schemaVersion)
        json.put("version", version)
        json.put("issuedAt", issuedAt)
        json.put("nonce", nonce)
        json.put("adminFingerprint", adminFingerprint)
        json.put("orgName", orgName)
        json.put("subscriptionName", subscriptionName)
        json.put("subscriptionUrl", subscriptionUrl)
        json.put("policySyncBaseUrl", policySyncBaseUrl)
        json.put("syncIntervalMinutes", syncIntervalMinutes)
        json.put("reportEndpointEnabled", reportEndpointEnabled)
        json.put("allowRemoteWipe", allowRemoteWipe)

        fun putStringList(key: String, list: List<String>) {
            val arr = JSONArray()
            list.forEach { arr.put(it) }
            json.put(key, arr)
        }

        putStringList("sealedDirectives", sealedDirectives)
        putStringList("telemetryBlacklist", telemetryBlacklist)
        putStringList("allowedApps", allowedApps)
        putStringList("allowedDomains", allowedDomains)
        putStringList("blockedDomains", blockedDomains)
        putStringList("blockedPackages", blockedPackages)
        putStringList("enforcedRestrictions", enforcedRestrictions)
        putStringList("lockedProtectedPackages", lockedProtectedPackages)
        putStringList("bypassPackages", bypassPackages)
        if (recommendedDomains.isNotEmpty()) putStringList("recommendedDomains", recommendedDomains)
        if (recommendedRestrictions.isNotEmpty()) putStringList("recommendedRestrictions", recommendedRestrictions)

        val pkgArr = JSONArray()
        packagePolicies.forEach { p ->
            val obj = JSONObject()
            obj.put("packageName", p.packageName)
            p.suspend?.let { obj.put("suspend", it) }
            p.hide?.let { obj.put("hide", it) }
            p.blockUninstall?.let { obj.put("blockUninstall", it) }
            p.disableUserControl?.let { obj.put("disableUserControl", it) }
            p.disableMeteredData?.let { obj.put("disableMeteredData", it) }
            p.keepAfterUninstall?.let { obj.put("keepAfterUninstall", it) }
            obj.put("blockInstall", p.blockInstall)
            obj.put("protectKeepAlive", p.protectKeepAlive)
            obj.put("lockManagement", p.lockManagement)
            obj.put("trafficMode", p.trafficMode.name)
            if (p.blockNetworkOnDisableFail) obj.put("blockNetworkOnDisableFail", true)
            if (p.permissionGrants.isNotEmpty()) {
                val permObj = JSONObject()
                p.permissionGrants.forEach { (perm, state) ->
                    val cleanPerm = perm.trim()
                    if (cleanPerm.isNotEmpty() && state in 0..2) {
                        permObj.put(cleanPerm, state)
                    }
                }
                if (permObj.length() > 0) obj.put("permissionGrants", permObj)
            }
            pkgArr.put(obj)
        }
        json.put("packagePolicies", pkgArr)

        val sysObj = JSONObject()
        enforcedSystemOptions.forEach { (k, v) -> sysObj.put(k, v) }
        json.put("enforcedSystemOptions", sysObj)

        val exclaveObj = JSONObject()
        enforcedExclavePrefs.forEach { (k, v) -> exclaveObj.put(k, v) }
        json.put("enforcedExclavePrefs", exclaveObj)

        if (recommendedSystemOptions.isNotEmpty()) {
            val recSysObj = JSONObject()
            recommendedSystemOptions.forEach { (k, v) -> recSysObj.put(k, v) }
            json.put("recommendedSystemOptions", recSysObj)
        }
        if (recommendedExclavePrefs.isNotEmpty()) {
            val recExObj = JSONObject()
            recommendedExclavePrefs.forEach { (k, v) -> recExObj.put(k, v) }
            json.put("recommendedExclavePrefs", recExObj)
        }

        json.put("disallowUnknownSources", disallowUnknownSources)
        json.put("enforceAlwaysOnVpn", enforceAlwaysOnVpn)
        json.put("exitWipeSideloaded", exitWipeSideloaded)
        json.put("enforceBlockNonWhitelist", enforceBlockNonWhitelist)
        json.put("allowThirdPartySideload", allowThirdPartySideload)
        json.put("lockSelectedProxyToOrgGroup", lockSelectedProxyToOrgGroup)
        if (exclaveBackupJson.isNotBlank()) {
            json.put("exclaveBackupJson", exclaveBackupJson)
        }
        if (recommendedExclaveBackupJson.isNotBlank()) {
            json.put("recommendedExclaveBackupJson", recommendedExclaveBackupJson)
        }
        if (fallbackExclaveBackupJson.isNotBlank()) {
            json.put("fallbackExclaveBackupJson", fallbackExclaveBackupJson)
        }
        putStringList("lockedTopRuleNames", lockedTopRuleNames)
        putStringList("lockedFallbackRuleNames", lockedFallbackRuleNames)
        putStringList("recommendedRuleNames", recommendedRuleNames)
        return json.toString(2)
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 2

        fun fromJson(jsonStr: String): SecurityPolicy {
            val json = JSONObject(jsonStr)
            fun optStringList(key: String): List<String> {
                val arr = json.optJSONArray(key) ?: return emptyList()
                return List(arr.length()) { idx -> arr.optString(idx, "") }.filter { it.isNotBlank() }
            }
            fun optBooleanMap(key: String): Map<String, Boolean> {
                val obj = json.optJSONObject(key) ?: return emptyMap()
                val out = linkedMapOf<String, Boolean>()
                obj.keys().forEach { k -> out[k] = obj.optBoolean(k, false) }
                return out
            }
            fun optStringMap(key: String): Map<String, String> {
                val obj = json.optJSONObject(key) ?: return emptyMap()
                val out = linkedMapOf<String, String>()
                obj.keys().forEach { k -> out[k] = obj.optString(k, "") }
                return out
            }
            fun JSONObject.optNullableBoolean(key: String): Boolean? {
                return if (has(key) && !isNull(key)) optBoolean(key) else null
            }
            fun optPackagePolicies(): List<OrgPackagePolicy> {
                val arr = json.optJSONArray("packagePolicies") ?: return emptyList()
                return buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val pkg = obj.optString("packageName", "").trim()
                        if (pkg.isEmpty()) continue
                        val trafficMode = runCatching {
                            OrgAppTrafficMode.valueOf(obj.optString("trafficMode", OrgAppTrafficMode.NONE.name))
                        }.getOrDefault(OrgAppTrafficMode.NONE)
                        val permObj = obj.optJSONObject("permissionGrants")
                        val permGrants = if (permObj != null) {
                            buildMap {
                                permObj.keys().forEach { permKey ->
                                    val cleanPerm = permKey.trim()
                                    val grantState = permObj.optInt(permKey, -1)
                                    if (cleanPerm.isNotEmpty() && grantState in 0..2) {
                                        put(cleanPerm, grantState)
                                    }
                                }
                            }
                        } else emptyMap()
                        add(
                            OrgPackagePolicy(
                                packageName = pkg,
                                suspend = obj.optNullableBoolean("suspend"),
                                hide = obj.optNullableBoolean("hide"),
                                blockUninstall = obj.optNullableBoolean("blockUninstall"),
                                disableUserControl = obj.optNullableBoolean("disableUserControl"),
                                disableMeteredData = obj.optNullableBoolean("disableMeteredData"),
                                keepAfterUninstall = obj.optNullableBoolean("keepAfterUninstall"),
                                blockInstall = obj.optBoolean("blockInstall", false),
                                protectKeepAlive = obj.optBoolean("protectKeepAlive", false),
                                lockManagement = obj.optBoolean("lockManagement", true),
                                trafficMode = trafficMode,
                                blockNetworkOnDisableFail = obj.optBoolean("blockNetworkOnDisableFail", false),
                                permissionGrants = permGrants,
                            )
                        )
                    }
                }
            }

            return SecurityPolicy(
                schemaVersion = json.optInt("schemaVersion", CURRENT_SCHEMA_VERSION),
                version = json.optLong("version", 1L),
                issuedAt = json.optLong("issuedAt", System.currentTimeMillis()),
                nonce = json.optString("nonce", ""),
                adminFingerprint = json.optString("adminFingerprint", "UNKNOWN"),
                telemetryBlacklist = optStringList("telemetryBlacklist"),
                allowedApps = optStringList("allowedApps"),
                allowedDomains = optStringList("allowedDomains"),
                blockedDomains = optStringList("blockedDomains"),
                disallowUnknownSources = json.optBoolean("disallowUnknownSources", true),
                enforceAlwaysOnVpn = json.optBoolean("enforceAlwaysOnVpn", true),
                exitWipeSideloaded = json.optBoolean("exitWipeSideloaded", true),
                orgName = json.optString("orgName", "企业安全工作区"),
                subscriptionName = json.optString("subscriptionName", "企业专网订阅"),
                subscriptionUrl = json.optString("subscriptionUrl", ""),
                policySyncBaseUrl = json.optString("policySyncBaseUrl", ""),
                syncIntervalMinutes = json.optInt("syncIntervalMinutes", 60).coerceIn(15, 1440),
                reportEndpointEnabled = json.optBoolean("reportEndpointEnabled", false),
                allowRemoteWipe = json.optBoolean("allowRemoteWipe", true),
                sealedDirectives = optStringList("sealedDirectives"),
                enforceBlockNonWhitelist = json.optBoolean("enforceBlockNonWhitelist", false),
                allowThirdPartySideload = json.optBoolean("allowThirdPartySideload", true),
                blockedPackages = optStringList("blockedPackages"),
                enforcedRestrictions = optStringList("enforcedRestrictions"),
                enforcedSystemOptions = optBooleanMap("enforcedSystemOptions"),
                enforcedExclavePrefs = optStringMap("enforcedExclavePrefs"),
                lockedProtectedPackages = optStringList("lockedProtectedPackages"),
                bypassPackages = optStringList("bypassPackages"),
                packagePolicies = optPackagePolicies(),
                exclaveBackupJson = json.optString("exclaveBackupJson", ""),
                lockSelectedProxyToOrgGroup = json.optBoolean("lockSelectedProxyToOrgGroup", false),
                recommendedDomains = optStringList("recommendedDomains"),
                recommendedRestrictions = optStringList("recommendedRestrictions"),
                recommendedSystemOptions = optBooleanMap("recommendedSystemOptions"),
                recommendedExclavePrefs = optStringMap("recommendedExclavePrefs"),
                recommendedExclaveBackupJson = json.optString("recommendedExclaveBackupJson", ""),
                fallbackExclaveBackupJson = json.optString("fallbackExclaveBackupJson", ""),
                lockedTopRuleNames = optStringList("lockedTopRuleNames"),
                lockedFallbackRuleNames = optStringList("lockedFallbackRuleNames"),
                recommendedRuleNames = optStringList("recommendedRuleNames"),
            )
        }

        private val DOMAIN_RULE_PREFIXES = listOf(
            "domain:",
            "full:",
            "domain_suffix:",
            "domain_keyword:",
            "geosite:",
        )

        fun sanitizeDomainRule(raw: String): String {
            var text = raw.trim()
            if (text.isEmpty()) return ""
            if (text.startsWith("domain_regex:", ignoreCase = true)) {
                val pattern = text.substringAfter(":").trim()
                return if (pattern.isEmpty()) "" else "domain_regex:$pattern"
            }

            var prefix = ""
            for (p in DOMAIN_RULE_PREFIXES) {
                if (text.startsWith(p, ignoreCase = true)) {
                    prefix = p
                    text = text.substring(p.length).trim()
                    break
                }
            }

            val lower = text.lowercase()
            if (lower.startsWith("https://")) {
                text = text.substring(8)
            } else if (lower.startsWith("http://")) {
                text = text.substring(7)
            }

            val wildcardPrefix = if (text.startsWith("*.")) "*." else ""
            if (wildcardPrefix.isNotEmpty()) {
                text = text.substring(2)
            }

            val cutIdx = text.indexOfAny(charArrayOf('/', '?', '#'))
            if (cutIdx >= 0) {
                text = text.substring(0, cutIdx)
            }

            val atIdx = text.lastIndexOf('@')
            if (atIdx >= 0) {
                text = text.substring(atIdx + 1)
            }

            if (text.startsWith("[")) {
                val closeBracket = text.indexOf(']')
                if (closeBracket > 0) {
                    text = text.substring(0, closeBracket + 1)
                }
            } else {
                val colonIdx = text.lastIndexOf(':')
                if (colonIdx > 0 && text.substring(colonIdx + 1).all { it.isDigit() }) {
                    text = text.substring(0, colonIdx)
                }
            }

            text = text.trim().trimEnd('.').lowercase()
            if (text.isEmpty()) return ""
            return "$prefix$wildcardPrefix$text"
        }

        fun parseDomainRules(rawText: String): List<String> =
            rawText.split('\n', ',', ';')
                .map { sanitizeDomainRule(it) }
                .filter { it.isNotEmpty() }
                .distinct()
    }
}

data class SignedPolicyEnvelope(
    val payloadJson: String,
    val signatureBase64: String,
    val adminPublicKeyBase64: String
)

/**
 * Plaintext payload sealed under Admin Public Key via ECIES so intermediate
 * servers/transporters cannot learn device identity or fingerprint.
 */
@Serializable
data class DeviceEnrollmentPayload(
    val schemaVersion: Int = SecurityPolicy.CURRENT_SCHEMA_VERSION,
    val deviceId: String,
    val devicePublicKey: String,
    val deviceFingerprint: String,
    val deviceAlias: String,
    val createdAt: Long,
    val nonce: String,
    val policyVersion: Long = 0L,
    val isDeviceOwner: Boolean = false,
    val fingerprintSalt: String = "",
    val saltedHwFingerprint: String = "",
    val hardwareSecurityLevel: String = "SOFTWARE_FALLBACK",
    val hardwareKeyFingerprint: String = "",
    val hardwarePublicKey: String = "",
    val hardwareBindingSignature: String = "",
    val acceptedAtEpochMs: Long = 0L,
)

/**
 * Record stored on the Admin side after decrypting a Sealed Device Enrollment Card.
 */
@Serializable
data class EnrolledDeviceRecord(
    val deviceId: String,
    val devicePublicKey: String,
    val deviceFingerprint: String,
    val deviceAlias: String,
    val enrolledAt: Long,
    val markedForRemoteWipe: Boolean = false,
    val wipeSideloadedOnCommand: Boolean = true,
    val keepDeviceOwnerOnCommand: Boolean = false,
    val wipeReason: String = "组织安全清算与解绑指令",
    val fingerprintSalt: String = "",
    val saltedHwFingerprint: String = "",
    val hardwareSecurityLevel: String = "SOFTWARE_FALLBACK",
    val hardwareKeyFingerprint: String = "",
    val hardwareBindingVerified: Boolean = false,
    val acceptedAtEpochMs: Long = 0L,
)

enum class DirectiveAction {
    REMOTE_WIPE_CLEAN_EXIT,
}

/**
 * Targeted directive encrypted strictly under a specific device's EC P-256 public key.
 * Neither network relays nor other managed devices can determine which device is targeted.
 */
@Serializable
data class RemoteWipeDirective(
    val schemaVersion: Int = SecurityPolicy.CURRENT_SCHEMA_VERSION,
    val targetDeviceId: String,
    val action: DirectiveAction = DirectiveAction.REMOTE_WIPE_CLEAN_EXIT,
    val wipeSideloaded: Boolean = true,
    val keepDeviceOwner: Boolean = false,
    val directiveNonce: String,
    val issuedAt: Long,
    val adminFingerprint: String,
    val reason: String = "管理员远程定向安全清除",
)
