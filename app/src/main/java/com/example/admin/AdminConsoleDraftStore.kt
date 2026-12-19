package com.example.admin

import android.content.Context
import com.example.policy.EnrolledDeviceRecord
import com.workguard.orgpolicy.OrgPackagePolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class AdminConsoleDraft(
    val orgName: String = "企业安全工作区",
    val subscriptionName: String = "企业零信任专线",
    val subscriptionUrl: String = "",
    val policySyncBaseUrl: String = "",
    val syncIntervalMinutes: Int = 60,
    val reportEndpointEnabled: Boolean = false,
    val allowRemoteWipe: Boolean = true,
    val enrolledDevices: List<EnrolledDeviceRecord> = emptyList(),
    val allowedDomainsText: String = AdminPolicyManager.DEFAULT_ALLOWED_DOMAINS.joinToString("\n"),
    val blockedDomainsText: String = "",
    val blockedPackagesText: String = "",
    val disallowSideload: Boolean = true,
    val enforceAlwaysOnVpn: Boolean = true,
    val blockNonWhitelist: Boolean = false,
    val allowInstallerxSideload: Boolean = true,
    val downerWipeOnExit: Boolean = true,
    val selectedRestrictions: Set<String> = emptySet(),
    val selectedSystemOptions: Map<String, Boolean> = emptyMap(),
    val selectedExclavePrefs: Map<String, String> = emptyMap(),
    val packagePolicies: List<OrgPackagePolicy> = emptyList(),
    val exclaveBackupJson: String = "",
    val lockSelectedProxyToOrgGroup: Boolean = false,
    val recommendedDomainsText: String = "",
    val recommendedRestrictions: Set<String> = emptySet(),
    val recommendedSystemOptions: Map<String, Boolean> = emptyMap(),
    val recommendedExclavePrefs: Map<String, String> = emptyMap(),
    val recommendedExclaveBackupJson: String = "",
    val fallbackExclaveBackupJson: String = "",
)

object AdminConsoleDraftStore {
    private const val PREFS_NAME = "workguard_admin_draft"
    private const val KEY_DRAFT_JSON = "draft_json"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _draft = MutableStateFlow(AdminConsoleDraft())
    val draft: StateFlow<AdminConsoleDraft> = _draft.asStateFlow()

    @Volatile
    private var loadedFromPrefs = false

    fun loadIfNeeded(context: Context) {
        if (loadedFromPrefs) return
        synchronized(this) {
            if (loadedFromPrefs) return
            val raw = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_DRAFT_JSON, null)
            if (!raw.isNullOrBlank()) {
                runCatching { json.decodeFromString<AdminConsoleDraft>(raw) }
                    .onSuccess { _draft.value = it }
            }
            loadedFromPrefs = true
        }
    }

    fun update(context: Context, transform: (AdminConsoleDraft) -> AdminConsoleDraft) {
        val next = transform(_draft.value)
        _draft.value = next
        loadedFromPrefs = true
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_DRAFT_JSON, json.encodeToString(next))
                .apply()
        }
    }
}
