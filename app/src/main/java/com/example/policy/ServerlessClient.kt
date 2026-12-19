package com.example.policy

import android.content.Context
import android.util.Log
import com.example.admin.DeviceControlFacade
import com.example.downer.DownerCleaner
import com.example.keepalive.KeepAliveGuardian
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgPackagePolicy
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

sealed class PolicySyncResult {
    data class Success(
        val policy: SecurityPolicy,
        val message: String,
        val remoteWipeTriggered: Boolean = false,
    ) : PolicySyncResult()

    data class NoChange(
        val policy: SecurityPolicy,
        val message: String,
        val remoteWipeTriggered: Boolean = false,
    ) : PolicySyncResult()

    data class PendingConsent(
        val report: PolicyImpactReport,
        val message: String,
    ) : PolicySyncResult()

    data class Error(val error: String) : PolicySyncResult()
}

data class PolicySyncRuntimeState(
    val baseUrl: String = "",
    val autoSyncEnabled: Boolean = true,
    val reportEnabled: Boolean = false,
    val remoteWipeConsented: Boolean = true,
    val acceptedAtEpochMs: Long = 0L,
    val lastSyncEpochMs: Long = 0L,
    val lastSyncStatus: String = "尚未执行远端同步",
    val lastReportStatus: String = "未启用远端上报",
    val lastRemoteWipeNotice: String = "",
)

object PolicyRepository {

    private const val TAG = "WorkGuard_Policy"
    private const val PREFS_NAME = "workguard_policy_prefs"
    private const val KEY_POLICY_JSON = "last_policy_json"
    private const val KEY_ADMIN_PUBKEY = "trusted_admin_pubkey"
    private const val KEY_LAST_VERSION = "last_policy_version"
    private const val KEY_LAST_ISSUED_AT = "last_policy_issued_at"
    private const val KEY_LAST_PAYLOAD_HASH = "last_applied_payload_hash"
    private const val KEY_AUTO_SYNC = "policy_auto_sync_enabled"
    private const val KEY_REMOTE_WIPE_CONSENTED = "policy_remote_wipe_consented"
    private const val KEY_ACCEPTED_AT_EPOCH = "policy_accepted_at_epoch_ms"
    private const val KEY_LAST_SYNC_EPOCH = "policy_last_sync_epoch_ms"
    private const val KEY_LAST_SYNC_STATUS = "policy_last_sync_status"
    private const val KEY_LAST_REPORT_STATUS = "policy_last_report_status"
    private const val KEY_LAST_WIPE_NOTICE = "policy_last_remote_wipe_notice"
    private const val MAX_TRACKED_NONCES = 128

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val _currentPolicy = MutableStateFlow<SecurityPolicy?>(null)
    val currentPolicy: StateFlow<SecurityPolicy?> = _currentPolicy.asStateFlow()

    private val _trustedAdminPublicKey = MutableStateFlow<String?>(null)
    val trustedAdminPublicKey: StateFlow<String?> = _trustedAdminPublicKey.asStateFlow()

    private val _syncState = MutableStateFlow(PolicySyncRuntimeState())
    val syncState: StateFlow<PolicySyncRuntimeState> = _syncState.asStateFlow()

    private val _pendingEscalation = MutableStateFlow<PolicyImpactReport?>(null)
    val pendingEscalation: StateFlow<PolicyImpactReport?> = _pendingEscalation.asStateFlow()

    fun loadPersistedState(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val pub = prefs.getString(KEY_ADMIN_PUBKEY, null)
        if (!pub.isNullOrBlank()) {
            _trustedAdminPublicKey.value = pub
        }
        var loadedPolicy: SecurityPolicy? = null
        val json = prefs.getString(KEY_POLICY_JSON, null)
        if (!json.isNullOrBlank()) {
            runCatching { SecurityPolicy.fromJson(json) }.onSuccess {
                loadedPolicy = it
                _currentPolicy.value = it
            }
        }
        val embeddedBaseUrl = PolicyProtocol.normalizeBaseUrl(loadedPolicy?.policySyncBaseUrl.orEmpty())
        val embeddedReportEnabled = (loadedPolicy?.reportEndpointEnabled == true) && embeddedBaseUrl.isNotBlank()
        _syncState.value = PolicySyncRuntimeState(
            baseUrl = embeddedBaseUrl,
            autoSyncEnabled = true,
            reportEnabled = embeddedReportEnabled,
            remoteWipeConsented = loadedPolicy?.allowRemoteWipe ?: prefs.getBoolean(KEY_REMOTE_WIPE_CONSENTED, true),
            acceptedAtEpochMs = prefs.getLong(KEY_ACCEPTED_AT_EPOCH, 0L),
            lastSyncEpochMs = prefs.getLong(KEY_LAST_SYNC_EPOCH, 0L),
            lastSyncStatus = prefs.getString(KEY_LAST_SYNC_STATUS, "尚未执行远端同步").orEmpty(),
            lastReportStatus = prefs.getString(KEY_LAST_REPORT_STATUS, "未启用远端上报").orEmpty(),
            lastRemoteWipeNotice = prefs.getString(KEY_LAST_WIPE_NOTICE, "").orEmpty(),
        )
        DeviceIdentityManager.ensureIdentity(context)
    }

    fun setTrustedAdminPublicKey(context: Context, pubKeyBase64: String) {
        _trustedAdminPublicKey.value = pubKeyBase64
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ADMIN_PUBKEY, pubKeyBase64)
            .apply()
    }

    fun dismissPendingEscalation() {
        _pendingEscalation.value = null
    }

    fun clearPersistedPolicyOnExit(context: Context, recordReason: String? = null) {
        _currentPolicy.value = null
        _trustedAdminPublicKey.value = null
        _pendingEscalation.value = null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val notice = recordReason?.takeIf { it.isNotBlank() } ?: ""
        val nextSync = _syncState.value.copy(
            baseUrl = "",
            reportEnabled = false,
            acceptedAtEpochMs = 0L,
            lastRemoteWipeNotice = notice.ifBlank { _syncState.value.lastRemoteWipeNotice },
            lastSyncStatus = if (notice.isNotBlank()) "已执行远程指令退出：$notice" else "已解除托管",
        )
        _syncState.value = nextSync
        prefs.edit()
            .remove(KEY_POLICY_JSON)
            .remove(KEY_ADMIN_PUBKEY)
            .remove(KEY_LAST_VERSION)
            .remove(KEY_LAST_ISSUED_AT)
            .remove(KEY_LAST_PAYLOAD_HASH)
            .remove(KEY_ACCEPTED_AT_EPOCH)
            .putString(KEY_LAST_SYNC_STATUS, nextSync.lastSyncStatus)
            .apply {
                if (notice.isNotBlank()) putString(KEY_LAST_WIPE_NOTICE, notice)
            }
            .apply()
        DeviceIdentityManager.ensureIdentity(context)
    }

    private fun saveSyncStatus(
        context: Context,
        status: String,
        reportStatus: String? = null,
        epochMs: Long = System.currentTimeMillis(),
    ) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val next = _syncState.value.copy(
            lastSyncEpochMs = epochMs,
            lastSyncStatus = status,
            lastReportStatus = reportStatus ?: _syncState.value.lastReportStatus,
        )
        _syncState.value = next
        prefs.edit()
            .putLong(KEY_LAST_SYNC_EPOCH, epochMs)
            .putString(KEY_LAST_SYNC_STATUS, status)
            .apply {
                if (reportStatus != null) putString(KEY_LAST_REPORT_STATUS, reportStatus)
            }
            .apply()
    }

    private sealed class VerifiedParseResult {
        data class Unchanged(
            val policy: SecurityPolicy,
            val adminFingerprint: String,
        ) : VerifiedParseResult()

        data class Ready(val report: PolicyImpactReport) : VerifiedParseResult()
        data class Invalid(val error: String) : VerifiedParseResult()
    }

    private fun verifyEnvelopeCandidate(
        context: Context,
        envelope: SignedPolicyEnvelope,
        sourceLabel: String,
        treatSameHashAsNoChange: Boolean,
    ): VerifiedParseResult {
        val pubKey = try {
            CryptoEngine.importPublicKey(envelope.adminPublicKeyBase64)
        } catch (e: Exception) {
            return VerifiedParseResult.Invalid("无效的管理员公钥格式: ${e.message}")
        }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val trustedPub = _trustedAdminPublicKey.value ?: prefs.getString(KEY_ADMIN_PUBKEY, null)
        val orgLockState = OrgPolicyLockStore.reloadFromDisk()
        val isOrgActive = orgLockState.activePolicyId.isNotBlank() || _currentPolicy.value != null

        // 1. Public key pinning when org policy is active
        if (isOrgActive && !trustedPub.isNullOrBlank()) {
            if (envelope.adminPublicKeyBase64.trim() != trustedPub.trim()) {
                return VerifiedParseResult.Invalid(
                    "安全策略被拒绝：公钥不匹配！检测到未授权的管理员密钥替换尝试，已被防劫持机制拦截。"
                )
            }
        }

        // 2. Cryptographic signature verification
        val isValidSig = CryptoEngine.verify(envelope.payloadJson, envelope.signatureBase64, pubKey)
        if (!isValidSig) {
            return VerifiedParseResult.Invalid("签名校验失败！政策内容已被篡改或公钥与签名不匹配。")
        }

        // 3. Deserialization & schema check
        val policy = try {
            SecurityPolicy.fromJson(envelope.payloadJson)
        } catch (e: Exception) {
            return VerifiedParseResult.Invalid("政策数据解析错误: ${e.message}")
        }
        if (policy.schemaVersion < SecurityPolicy.CURRENT_SCHEMA_VERSION) {
            return VerifiedParseResult.Invalid(
                "安全策略被拒绝：协议版本 v${policy.schemaVersion} 低于要求的 v${SecurityPolicy.CURRENT_SCHEMA_VERSION}。"
            )
        }

        // 4. Verify admin fingerprint matches public key
        val computedFp = CryptoEngine.computeFingerprint(pubKey)
        if (policy.adminFingerprint.isNotBlank() &&
            policy.adminFingerprint != "UNKNOWN" &&
            policy.adminFingerprint != computedFp
        ) {
            return VerifiedParseResult.Invalid(
                "安全策略被拒绝：声明的管理员指纹 (${policy.adminFingerprint}) 与实际公钥指纹 ($computedFp) 不一致。"
            )
        }

        val fpTag = computedFp.replace(":", "").take(24)
        val payloadHash = CryptoEngine.computeSha256(envelope.payloadJson.toByteArray(Charsets.UTF_8))
        val lastAppliedHash = prefs.getString(KEY_LAST_PAYLOAD_HASH, null)

        // 5. Payload digest check: idempotent NoChange for network polling vs anti-replay error on manual re-import
        if (isOrgActive && lastAppliedHash != null && payloadHash == lastAppliedHash) {
            return if (treatSameHashAsNoChange) {
                VerifiedParseResult.Unchanged(policy, computedFp)
            } else {
                VerifiedParseResult.Invalid(
                    "安全策略被拒绝：检测到策略重放！该策略载荷摘要与当前生效策略完全一致，已拒绝重放。"
                )
            }
        }

        // 6. Per-key-fingerprint & active anti-downgrade watermark
        val activeVersion = _currentPolicy.value?.version
            ?: orgLockState.policyVersion.takeIf { it > 0L }
            ?: prefs.getLong(KEY_LAST_VERSION, 0L)
        val fpMaxVersion = prefs.getLong("wm_ver_$fpTag", 0L)
        val effectiveMinVersion = if (isOrgActive) maxOf(activeVersion, fpMaxVersion) else fpMaxVersion
        if (effectiveMinVersion > 0L && policy.version <= effectiveMinVersion) {
            return VerifiedParseResult.Invalid(
                "安全策略被拒绝：检测到降级攻击！新策略版本 (v${policy.version}) 必须严格高于历史最高版本 (v$effectiveMinVersion)。"
            )
        }

        // 7. Strict timestamp anti-rollback check
        val activeIssuedAt = _currentPolicy.value?.issuedAt
            ?: (orgLockState.lastSyncedEpochSec * 1000L).takeIf { it > 0L }
            ?: prefs.getLong(KEY_LAST_ISSUED_AT, 0L)
        val fpMaxIssuedAt = prefs.getLong("wm_iat_$fpTag", 0L)
        val effectiveMinIssuedAt = if (isOrgActive) maxOf(activeIssuedAt, fpMaxIssuedAt) else fpMaxIssuedAt
        if (effectiveMinIssuedAt > 0L && policy.issuedAt <= effectiveMinIssuedAt) {
            return VerifiedParseResult.Invalid(
                "安全策略被拒绝：检测到时间戳回滚！新策略签发时间戳 (${policy.issuedAt}) 必须严格晚于历史签发时间 ($effectiveMinIssuedAt)。"
            )
        }

        // 8. Clock skew safeguard (24h future tolerance)
        val now = System.currentTimeMillis()
        if (policy.issuedAt > now + 86_400_000L) {
            return VerifiedParseResult.Invalid(
                "安全策略被拒绝：新策略签发时间超前设备时钟超过24小时，时间戳异常。"
            )
        }

        // 9. Policy nonce replay check per admin key fingerprint
        if (policy.nonce.isNotBlank()) {
            val seenNonces = prefs.getStringSet("wm_nonces_$fpTag", emptySet()).orEmpty()
            if (policy.nonce in seenNonces) {
                return VerifiedParseResult.Invalid(
                    "安全策略被拒绝：检测到重复策略 Nonce (${policy.nonce})，已阻止重放。"
                )
            }
        }

        val report = PolicyConsentAuditor.buildImpactReport(
            envelope = envelope,
            policy = policy,
            payloadHash = payloadHash,
            adminFingerprint = computedFp,
            currentPolicy = _currentPolicy.value,
            isFirstTrust = !isOrgActive || trustedPub.isNullOrBlank(),
            sourceLabel = sourceLabel,
        )
        return VerifiedParseResult.Ready(report)
    }

    /**
     * Inspects & verifies an Armored text policy:
     * - First enrollment OR any permission escalation -> returns [PolicySyncResult.PendingConsent] for user confirmation.
     * - Routine non-escalating update under already trusted admin -> applies silently and returns [PolicySyncResult.Success].
     */
    suspend fun inspectArmoredText(
        context: Context,
        armoredText: String,
    ): PolicySyncResult = withContext(Dispatchers.IO) {
        val envelope = CryptoEngine.parseArmoredPolicyText(armoredText)
            ?: return@withContext PolicySyncResult.Error("无法解析格式：请确保包含完整的 BEGIN/END GUARDIAN SECURITY POLICY 标头")

        when (
            val res = verifyEnvelopeCandidate(
                context = context,
                envelope = envelope,
                sourceLabel = "剪贴板配置导入",
                treatSameHashAsNoChange = false,
            )
        ) {
            is VerifiedParseResult.Ready -> {
                val report = res.report
                if (report.requiresUserConfirmation) {
                    val promptMsg = if (report.isFirstTrustEnrollment) {
                        "已完成验签，首次接受管控请确认权限条款"
                    } else {
                        "检测到策略新增或变更了敏感权限 (${report.escalationReasons.size} 项)，请确认"
                    }
                    PolicySyncResult.PendingConsent(report, promptMsg)
                } else {
                    commitInspectedPolicy(
                        context = context,
                        report = report,
                        consentRemoteWipe = _syncState.value.remoteWipeConsented && report.policy.allowRemoteWipe,
                        recordAcceptanceTimestamp = false,
                    )
                }
            }
            is VerifiedParseResult.Unchanged -> PolicySyncResult.NoChange(res.policy, "策略已是最新版本 v${res.policy.version}")
            is VerifiedParseResult.Invalid -> PolicySyncResult.Error(res.error)
        }
    }

    /**
     * Commits an already-inspected [PolicyImpactReport].
     * Network sync URL and report enablement come strictly from inside [report.policy].
     */
    suspend fun commitInspectedPolicy(
        context: Context,
        report: PolicyImpactReport,
        consentRemoteWipe: Boolean,
        recordAcceptanceTimestamp: Boolean = true,
    ): PolicySyncResult = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val fpTag = report.adminFingerprint.replace(":", "").take(24)

        setTrustedAdminPublicKey(context, report.envelope.adminPublicKeyBase64)
        val seenNonces = prefs.getStringSet("wm_nonces_$fpTag", emptySet()).orEmpty().toMutableList()
        if (report.policy.nonce.isNotBlank() && report.policy.nonce !in seenNonces) {
            seenNonces.add(report.policy.nonce)
        }
        val trimmedNonces = if (seenNonces.size > MAX_TRACKED_NONCES) seenNonces.takeLast(MAX_TRACKED_NONCES) else seenNonces

        val embeddedBaseUrl = PolicyProtocol.normalizeBaseUrl(report.policy.policySyncBaseUrl)
        val embeddedReportEnabled = report.policy.reportEndpointEnabled && embeddedBaseUrl.isNotBlank()
        val prevAcceptedAt = _syncState.value.acceptedAtEpochMs.takeIf { it > 0L }
            ?: prefs.getLong(KEY_ACCEPTED_AT_EPOCH, 0L)
        val effectiveAcceptedAt = if (recordAcceptanceTimestamp || prevAcceptedAt <= 0L) {
            System.currentTimeMillis()
        } else {
            prevAcceptedAt
        }

        val effectiveRemoteWipeConsent = report.policy.allowRemoteWipe || consentRemoteWipe

        prefs.edit()
            .putLong(KEY_LAST_VERSION, report.policy.version)
            .putLong(KEY_LAST_ISSUED_AT, report.policy.issuedAt)
            .putString(KEY_LAST_PAYLOAD_HASH, report.payloadHash)
            .putLong("wm_ver_$fpTag", report.policy.version)
            .putLong("wm_iat_$fpTag", report.policy.issuedAt)
            .putStringSet("wm_nonces_$fpTag", trimmedNonces.toSet())
            .putBoolean(KEY_REMOTE_WIPE_CONSENTED, effectiveRemoteWipeConsent)
            .putLong(KEY_ACCEPTED_AT_EPOCH, effectiveAcceptedAt)
            .apply()

        _pendingEscalation.value = null
        _syncState.value = _syncState.value.copy(
            baseUrl = embeddedBaseUrl,
            reportEnabled = embeddedReportEnabled,
            remoteWipeConsented = effectiveRemoteWipeConsent,
            acceptedAtEpochMs = effectiveAcceptedAt,
        )

        val summary = applyPolicy(context, report.policy, report.envelope.signatureBase64)
        DeviceIdentityManager.ensureIdentity(context)
        saveSyncStatus(context, "已生效 v${report.policy.version}（${report.sourceLabel}）")

        val wipeTriggered = processTargetedDirectives(
            context = context,
            policy = report.policy,
            adminFingerprint = report.adminFingerprint,
        )

        if (!wipeTriggered && embeddedReportEnabled && embeddedBaseUrl.isNotBlank()) {
            sendOptionalSealedReport(context, embeddedBaseUrl)
        }

        PolicySyncResult.Success(
            policy = report.policy,
            message = if (wipeTriggered) "$summary · 已命中针对本机的远程定向清除指令并执行安全解绑" else summary,
            remoteWipeTriggered = wipeTriggered,
        )
    }

    /**
     * Direct 1-step import helper (used by automated tests or non-interactive harnesses).
     */
    suspend fun importFromArmoredText(
        context: Context,
        armoredText: String,
    ): PolicySyncResult = withContext(Dispatchers.IO) {
        when (val inspected = inspectArmoredText(context, armoredText)) {
            is PolicySyncResult.PendingConsent -> commitInspectedPolicy(
                context = context,
                report = inspected.report,
                consentRemoteWipe = inspected.report.policy.allowRemoteWipe,
            )
            else -> inspected
        }
    }

    private data class HttpResponseSnapshot(
        val code: Int,
        val body: String,
    )

    private fun executeHttpGet(url: String): HttpResponseSnapshot {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "WorkGuard-EMM/2.0 (Android DPC Client)")
                .build()
            httpClient.newCall(request).execute().use { resp ->
                HttpResponseSnapshot(resp.code, resp.body.string())
            }
        } catch (_: LinkageError) {
            val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "WorkGuard-EMM/2.0 (Android DPC Client)")
            }
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                HttpResponseSnapshot(code, text)
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun executeHttpPostJson(url: String, jsonBody: String): Int {
        return try {
            val request = Request.Builder()
                .url(url)
                .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
                .header("User-Agent", "WorkGuard-EMM/2.0 (Android DPC Client)")
                .build()
            httpClient.newCall(request).execute().use { it.code }
        } catch (_: LinkageError) {
            val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("User-Agent", "WorkGuard-EMM/2.0 (Android DPC Client)")
            }
            try {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * Pulls `GET <baseUrl>/get/all`.
     * Confirmation (`PendingConsent`) is required ONLY for:
     * 1) first-time enrollment (`isFirstTrustEnrollment`), OR
     * 2) permission/capability changes (`hasPrivilegeEscalation`, including network sync URL enable/change or wipe rights).
     * Routine non-escalating updates apply silently in BOTH foreground and background sync.
     */
    suspend fun syncFromBaseUrl(
        context: Context,
        baseUrlInput: String,
        interactive: Boolean = true,
    ): PolicySyncResult = withContext(Dispatchers.IO) {
        val normalizedBase = PolicyProtocol.normalizeBaseUrl(baseUrlInput)
        if (normalizedBase.isEmpty()) {
            return@withContext PolicySyncResult.Error("配置更新链接无效，请提供完整地址（例如 https://emm.corp.example）")
        }
        val getUrl = PolicyProtocol.buildGetPolicyUrl(normalizedBase)

        try {
            val response = executeHttpGet(getUrl)
            if (response.code !in 200..299) {
                val err = "GET $getUrl 请求失败: 状态码 ${response.code}"
                saveSyncStatus(context, err)
                return@withContext PolicySyncResult.Error(err)
            }

            val body = response.body
            if (body.isBlank()) {
                val err = "服务端 ($getUrl) 返回内容为空"
                saveSyncStatus(context, err)
                return@withContext PolicySyncResult.Error(err)
            }

            val root = JSONObject(body)
            val payloadStr = root.optString("payload", "")
            val signature = root.optString("signature", "")
            val pubKeyBase64 = root.optString("adminPublicKey", _trustedAdminPublicKey.value ?: "")

            if (payloadStr.isEmpty() || signature.isEmpty() || pubKeyBase64.isEmpty()) {
                val err = "协议数据缺失：缺少 payload、signature 或 adminPublicKey"
                saveSyncStatus(context, err)
                return@withContext PolicySyncResult.Error(err)
            }

            val envelope = SignedPolicyEnvelope(
                payloadJson = payloadStr,
                signatureBase64 = signature,
                adminPublicKeyBase64 = pubKeyBase64,
            )

            when (
                val parsed = verifyEnvelopeCandidate(
                    context = context,
                    envelope = envelope,
                    sourceLabel = "网络策略源 GET $getUrl",
                    treatSameHashAsNoChange = true,
                )
            ) {
                is VerifiedParseResult.Invalid -> {
                    saveSyncStatus(context, parsed.error)
                    PolicySyncResult.Error(parsed.error)
                }
                is VerifiedParseResult.Unchanged -> {
                    val wipeTriggered = processTargetedDirectives(
                        context = context,
                        policy = parsed.policy,
                        adminFingerprint = parsed.adminFingerprint,
                    )
                    val msg = if (wipeTriggered) {
                        "已命中远程定向清除指令并执行安全解绑 (v${parsed.policy.version})"
                    } else {
                        "策略已是最新 v${parsed.policy.version}（无变更）"
                    }
                    saveSyncStatus(context, msg)
                    val embeddedBase = PolicyProtocol.normalizeBaseUrl(parsed.policy.policySyncBaseUrl)
                    if (!wipeTriggered && parsed.policy.reportEndpointEnabled && embeddedBase.isNotBlank()) {
                        sendOptionalSealedReport(context, embeddedBase)
                    }
                    PolicySyncResult.NoChange(parsed.policy, msg, wipeTriggered)
                }
                is VerifiedParseResult.Ready -> {
                    if (parsed.report.isFirstTrustEnrollment) {
                        if (interactive) {
                            saveSyncStatus(context, "已拉取初始配置 v${parsed.report.policy.version}，等待用户确认")
                            PolicySyncResult.PendingConsent(parsed.report, "已完成验签，首次接受管控请确认权限条款")
                        } else {
                            PolicySyncResult.Error("后台拒绝未确认的首次组织信任绑定")
                        }
                    } else {
                        // Trusted admin's targeted directive cannot be locally blocked while managed
                        val wipeTriggered = processTargetedDirectives(
                            context = context,
                            policy = parsed.report.policy,
                            adminFingerprint = parsed.report.adminFingerprint,
                        )
                        if (wipeTriggered) {
                            saveSyncStatus(context, "已执行管理员远程定向清算退出指令 (v${parsed.report.policy.version})")
                            return@withContext PolicySyncResult.Success(
                                policy = parsed.report.policy,
                                message = "已响应加密定向指令完成远程清除解绑",
                                remoteWipeTriggered = true,
                            )
                        }

                        if (parsed.report.hasPrivilegeEscalation) {
                            _pendingEscalation.value = parsed.report
                            val msg = "检测到敏感权限变更 (${parsed.report.escalationReasons.size} 项)，已暂停静默应用，等待用户确认"
                            saveSyncStatus(context, msg)
                            PolicySyncResult.PendingConsent(parsed.report, msg)
                        } else {
                            // Routine non-escalating update applies silently regardless of interactive/background
                            commitInspectedPolicy(
                                context = context,
                                report = parsed.report,
                                consentRemoteWipe = _syncState.value.remoteWipeConsented && parsed.report.policy.allowRemoteWipe,
                                recordAcceptanceTimestamp = false,
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error syncing policy from $getUrl", e)
            val err = "连接同步失败 ($getUrl): ${e.message}"
            saveSyncStatus(context, err)
            PolicySyncResult.Error(err)
        }
    }

    /**
     * Checks updates strictly from the [SecurityPolicy.policySyncBaseUrl] embedded inside the active signed policy.
     */
    suspend fun syncFromActivePolicy(context: Context): PolicySyncResult {
        val activeBase = PolicyProtocol.normalizeBaseUrl(_currentPolicy.value?.policySyncBaseUrl.orEmpty())
        if (activeBase.isBlank()) {
            return PolicySyncResult.Error("当前生效配置未指定联网更新地址（处于纯离线导入模式）")
        }
        return syncFromBaseUrl(context, activeBase, interactive = true)
    }

    /**
     * Programmatic direct fetch without two-step dialog (used in tests).
     */
    suspend fun fetchFromServerless(
        context: Context,
        serverlessDomain: String,
    ): PolicySyncResult = withContext(Dispatchers.IO) {
        when (val res = syncFromBaseUrl(context, serverlessDomain, interactive = true)) {
            is PolicySyncResult.PendingConsent -> commitInspectedPolicy(
                context = context,
                report = res.report,
                consentRemoteWipe = res.report.policy.allowRemoteWipe,
            )
            else -> res
        }
    }

    suspend fun backgroundSyncIfConfigured(context: Context): PolicySyncResult? = withContext(Dispatchers.IO) {
        loadPersistedState(context)
        val activeBase = PolicyProtocol.normalizeBaseUrl(_currentPolicy.value?.policySyncBaseUrl.orEmpty())
        if (activeBase.isBlank()) {
            return@withContext null
        }
        val lock = OrgPolicyLockStore.reloadFromDisk()
        if (lock.activePolicyId.isBlank() || _trustedAdminPublicKey.value.isNullOrBlank()) {
            return@withContext null
        }
        syncFromBaseUrl(context, activeBase, interactive = false)
    }

    /**
     * Optional `POST <baseUrl>/post/report`:
     * Sends an ECIES-encrypted device card & compliance heartbeat sealed under trusted Admin Public Key.
     * Any intermediate proxy/relay only sees ephemeral ciphertext and cannot identify the device.
     */
    suspend fun sendOptionalSealedReport(
        context: Context,
        baseUrlOverride: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        val base = PolicyProtocol.normalizeBaseUrl(
            baseUrlOverride ?: _currentPolicy.value?.policySyncBaseUrl.orEmpty()
        )
        if (base.isBlank()) {
            return@withContext Result.failure(IllegalStateException("当前策略未随配置下发上报端点 URL"))
        }
        val adminPub = _trustedAdminPublicKey.value
        if (adminPub.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("尚未信任管理员公钥，无法进行端到端加密上报"))
        }

        val currentVersion = _currentPolicy.value?.version ?: 0L
        val isDo = DeviceControlFacade.isPrivilegeActive(context)
        val sealedPair = DeviceIdentityManager.exportSealedEnrollmentJson(
            context = context,
            adminPublicKeyBase64 = adminPub,
            policyVersion = currentVersion,
            isDeviceOwner = isDo,
        ).getOrElse { return@withContext Result.failure(it) }

        val (sealedJson, adminFp) = sealedPair
        val postBody = JSONObject().apply {
            put("schemaVersion", PolicyProtocol.SCHEMA_VERSION)
            put("reportTimestamp", System.currentTimeMillis())
            put("policyVersion", currentVersion)
            put("adminFingerprint", adminFp)
            put("sealedDeviceEnvelope", sealedJson)
        }.toString()

        val postUrl = PolicyProtocol.buildPostReportUrl(base)

        runCatching {
            val code = executeHttpPostJson(postUrl, postBody)
            if (code in 200..299) {
                val msg = "已向 $postUrl 完成 ECIES 匿名加密上报 (HTTP $code)"
                saveSyncStatus(context, _syncState.value.lastSyncStatus, reportStatus = msg)
                msg
            } else {
                val msg = "可选 POST 上报端点 ($postUrl) 返回 HTTP $code（纯静态主机可忽略）"
                saveSyncStatus(context, _syncState.value.lastSyncStatus, reportStatus = msg)
                error(msg)
            }
        }.onFailure { err ->
            val msg = "可选 POST 上报未送达 ($postUrl): ${err.message}"
            saveSyncStatus(context, _syncState.value.lastSyncStatus, reportStatus = msg)
        }
    }

    private suspend fun processTargetedDirectives(
        context: Context,
        policy: SecurityPolicy,
        adminFingerprint: String,
    ): Boolean {
        if (!policy.allowRemoteWipe || policy.sealedDirectives.isEmpty()) return false

        for (sealedDirective in policy.sealedDirectives) {
            val directive = DeviceIdentityManager.tryDecryptDirectiveForThisDevice(
                context = context,
                sealedDirectiveJson = sealedDirective,
                expectedAdminFingerprint = adminFingerprint,
            ) ?: continue

            if (directive.action == DirectiveAction.REMOTE_WIPE_CLEAN_EXIT) {
                DeviceIdentityManager.markDirectiveNonceConsumed(context, directive.directiveNonce)
                Log.w(
                    TAG,
                    "Executed targeted remote directive (${directive.directiveNonce}, keepDO=${directive.keepDeviceOwner}, wipe=${directive.wipeSideloaded}): ${directive.reason}"
                )
                DownerCleaner.executeCleanExit(
                    context = context,
                    forceWipeSideloadedOverride = directive.wipeSideloaded,
                    keepDeviceOwner = directive.keepDeviceOwner,
                    exitReason = "管理员远程定向清除: ${directive.reason}",
                    onProgress = { _, _, _ -> },
                )
                return true
            }
        }
        return false
    }

    suspend fun applyPolicy(
        context: Context,
        policy: SecurityPolicy,
        signatureBase64: String = "",
    ): String = withContext(Dispatchers.IO) {
        _currentPolicy.value = policy
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_POLICY_JSON, policy.toJsonString())
            .apply()

        val gov = policy.toOrgGovernancePolicy(signatureBase64)
        val doBridge = OrgBridgeRegistry.deviceOwnerBridge
        val exclaveBridge = OrgBridgeRegistry.exclaveBridge

        val notes = mutableListOf<String>()

        OrgPolicyLockStore.applyOrgPolicy(
            policy = gov,
            selfPackageName = context.packageName,
            summary = "已同步 ${policy.orgName} v${policy.version}"
        )

        if (doBridge?.isPrivilegeActive() == true) {
            val effectivePkgPolicies = OrgPolicyLockStore.buildEffectivePackagePolicies()
            if (effectivePkgPolicies.isNotEmpty()) {
                val report = doBridge.applyPackagePoliciesDetailed(effectivePkgPolicies).getOrNull()
                if (report != null) {
                    val failedAll = report.failedSuspendPackages + report.failedHidePackages
                    val clearedSuccess = report.succeededPackages - failedAll
                    OrgPolicyLockStore.recordDisableOutcome(
                        failedPackages = failedAll,
                        fallbackNetworkBlockPackages = report.networkFallbackAppliedPackages,
                        clearedSuccessPackages = clearedSuccess,
                    )
                    notes += buildString {
                        append("强制分包策略 ${report.appliedCount} 项")
                        if (report.networkFallbackAppliedPackages.isNotEmpty()) {
                            append("（禁用失败转断网 ${report.networkFallbackAppliedPackages.size} 个）")
                        }
                    }
                }
            }
            val restrictions = policy.effectiveRestrictions()
            if (restrictions.isNotEmpty()) {
                val applied = doBridge.applyOrgRestrictions(restrictions).getOrDefault(0)
                notes += "OwnDroid 锁定 $applied 项限制"
            }
            if (policy.enforcedSystemOptions.isNotEmpty()) {
                val appliedOpts = doBridge.applySystemOptions(policy.enforcedSystemOptions).getOrDefault(0)
                notes += "系统选项锁定 $appliedOpts 项"
            }
            doBridge.applyProtectedPackagesKeepAlive(gov.lockedProtectedPackages + context.packageName)
        } else {
            notes += "未激活 Device Owner（仅应用规则锁定与 Exclave 强制配置）"
        }

        if (exclaveBridge != null) {
            if (policy.exclaveBackupJson.isNotBlank()) {
                exclaveBridge.importConfigBackupJson(
                    backupJson = policy.exclaveBackupJson,
                    mergeWithPersonal = true,
                    lockMergedItems = true,
                    targetSlot = 0,
                )
                    .onSuccess { detail -> notes += "Exclave 顶部强制基线 ($detail)" }
                    .onFailure { err -> notes += "Exclave 顶部基线异常: ${err.message}" }
            } else {
                exclaveBridge.clearSlotBackupRules(0)
            }
            if (policy.fallbackExclaveBackupJson.isNotBlank()) {
                exclaveBridge.importConfigBackupJson(
                    backupJson = policy.fallbackExclaveBackupJson,
                    mergeWithPersonal = true,
                    lockMergedItems = true,
                    targetSlot = 2,
                )
                    .onSuccess { detail -> notes += "Exclave 底部兜底防线 ($detail)" }
                    .onFailure { err -> notes += "Exclave 底部兜底异常: ${err.message}" }
            } else {
                exclaveBridge.clearSlotBackupRules(2)
            }
            val syncRes = exclaveBridge.syncOrgSubscriptionAndRules(
                subscriptionName = policy.subscriptionName,
                subscriptionUrl = policy.subscriptionUrl,
                allowlistDomains = policy.allowedDomains,
                bypassPackages = gov.bypassPackages,
                enforceBlockNonWhitelist = policy.enforceBlockNonWhitelist,
                enforcedPrefs = policy.enforcedExclavePrefs,
                blocklistDomains = policy.blockedDomains,
                lockSelectedProxyToOrgGroup = policy.lockSelectedProxyToOrgGroup,
                packagePolicies = OrgPolicyLockStore.buildEffectivePackagePolicies(),
            )
            syncRes.onSuccess { detail ->
                notes += "Exclave ($detail)"
            }.onFailure { err ->
                notes += "Exclave 同步异常: ${err.message}"
            }
        }

        if (policy.enforceAlwaysOnVpn && doBridge?.isPrivilegeActive() == true) {
            doBridge.setAlwaysOnVpn(context.packageName, true)
            exclaveBridge?.startTunnel()
            notes += "Always-On VPN 已锁定"
        }

        KeepAliveGuardian.schedulePeriodicKeepAlive(context)
        KeepAliveGuardian.startKeepAliveService(context)
        KeepAliveGuardian.ensureGovernanceCompliance(context)

        val recPkgCount = policy.packagePolicies.count { !it.lockManagement }
        val recCount = policy.recommendedDomains.size +
            policy.recommendedRestrictions.size +
            policy.recommendedSystemOptions.size +
            policy.recommendedExclavePrefs.size +
            recPkgCount +
            if (policy.recommendedExclaveBackupJson.isNotBlank()) 1 else 0
        if (recCount > 0) {
            notes += "含推荐清单 ${recCount} 项（待手动选用）"
        }

        val summary = "策略 v${policy.version} 验签生效：${notes.joinToString(" · ")}"
        OrgPolicyLockStore.updateLastSyncSummary(summary)
        summary
    }

    suspend fun applyRecommendedDomainsManually(
        domains: List<String>,
    ): Result<String> = withContext(Dispatchers.IO) {
        val bridge = OrgBridgeRegistry.exclaveBridge
            ?: return@withContext Result.failure(IllegalStateException("Exclave 桥接未就绪"))
        val clean = domains.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("没有可导入的推荐分流域名"))
        }
        bridge.applyManualRecommendedExclaveItems(recommendedDomains = clean)
    }

    suspend fun removeRecommendedDomainsManually(): Result<String> = withContext(Dispatchers.IO) {
        val bridge = OrgBridgeRegistry.exclaveBridge
            ?: return@withContext Result.failure(IllegalStateException("Exclave 桥接未就绪"))
        bridge.removeManualRecommendedExclaveItems(removeDomains = true, removeAppRules = false)
    }

    suspend fun isRecommendedDomainsActive(): Boolean = withContext(Dispatchers.IO) {
        OrgBridgeRegistry.exclaveBridge?.isRecommendedDomainRuleActive() == true
    }

    suspend fun applyRecommendedGeoSplitManually(
        bypassGeositeCn: Boolean = true,
        bypassGeoipCn: Boolean = true,
        bypassPrivateIp: Boolean = true,
        enableTrafficSniffing: Boolean = true,
        enableDnsRouting: Boolean = true,
        domainStrategy: String = "IPIfNonMatch",
        outboundDomainStrategyForDirect: String = "PreferIPv4",
    ): Result<String> = withContext(Dispatchers.IO) {
        val bridge = OrgBridgeRegistry.exclaveBridge
            ?: return@withContext Result.failure(IllegalStateException("Exclave 桥接未就绪"))
        bridge.applyRecommendedGeoSplitPreset(
            bypassGeositeCn = bypassGeositeCn,
            bypassGeoipCn = bypassGeoipCn,
            bypassPrivateIp = bypassPrivateIp,
            enableTrafficSniffing = enableTrafficSniffing,
            enableDnsRouting = enableDnsRouting,
            domainStrategy = domainStrategy,
            outboundDomainStrategyForDirect = outboundDomainStrategyForDirect,
        )
    }

    suspend fun removeRecommendedGeoSplitManually(): Result<String> = withContext(Dispatchers.IO) {
        val bridge = OrgBridgeRegistry.exclaveBridge
            ?: return@withContext Result.failure(IllegalStateException("Exclave 桥接未就绪"))
        bridge.removeRecommendedGeoSplit()
    }

    suspend fun isRecommendedGeoSplitActive(): Boolean = withContext(Dispatchers.IO) {
        OrgBridgeRegistry.exclaveBridge?.isRecommendedGeoSplitActive() == true
    }

    suspend fun applyRecommendedBackupManually(
        backupJson: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        val bridge = OrgBridgeRegistry.exclaveBridge
            ?: return@withContext Result.failure(IllegalStateException("Exclave 桥接未就绪"))
        if (backupJson.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("策略未附带推荐 Exclave 快照"))
        }
        bridge.applyManualRecommendedExclaveItems(backupJson = backupJson)
    }

    suspend fun applyRecommendedExclavePrefsManually(
        prefs: Map<String, String>,
    ): Result<String> = withContext(Dispatchers.IO) {
        val bridge = OrgBridgeRegistry.exclaveBridge
            ?: return@withContext Result.failure(IllegalStateException("Exclave 桥接未就绪"))
        val unlocked = prefs.filterKeys { !OrgPolicyLockStore.isExclavePrefLockedByOrg(it) }
        if (unlocked.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("没有可应用的非锁定 Exclave 参数"))
        }
        bridge.applyManualRecommendedExclaveItems(recommendedPrefs = unlocked)
    }

    suspend fun applyRecommendedRestrictionsManually(
        restrictions: List<String>,
    ): Result<String> = withContext(Dispatchers.IO) {
        val bridge = OrgBridgeRegistry.deviceOwnerBridge
        if (bridge?.isPrivilegeActive() != true) {
            return@withContext Result.failure(IllegalStateException("需先激活 Device Owner / Dhizuku 才能应用系统限制"))
        }
        val unlocked = restrictions.map { it.trim() }
            .filter { it.isNotEmpty() && !OrgPolicyLockStore.isRestrictionLockedByOrg(it) }
            .distinct()
        if (unlocked.isEmpty()) {
            return@withContext Result.success("推荐系统限制均已处理或处于锁定期")
        }
        bridge.applyOrgRestrictions(unlocked).map { count ->
            "已手动应用 $count 项推荐系统限制（未锁死，可在 OwnDroid 随时取消）"
        }
    }

    suspend fun applyRecommendedSystemOptionsManually(
        options: Map<String, Boolean>,
    ): Result<String> = withContext(Dispatchers.IO) {
        val bridge = OrgBridgeRegistry.deviceOwnerBridge
        if (bridge?.isPrivilegeActive() != true) {
            return@withContext Result.failure(IllegalStateException("需先激活 Device Owner / Dhizuku 才能应用系统开关"))
        }
        val unlocked = options.filterKeys { !OrgPolicyLockStore.isSystemOptionLockedByOrg(it) }
        if (unlocked.isEmpty()) {
            return@withContext Result.success("推荐系统开关均已被强制项覆盖")
        }
        bridge.applySystemOptions(unlocked).map { count ->
            "已手动应用 $count 项推荐系统开关（未锁死，可在 OwnDroid 随时修改）"
        }
    }

    suspend fun applyRecommendedPackagePoliciesManually(
        policies: List<OrgPackagePolicy>,
    ): Result<String> = withContext(Dispatchers.IO) {
        val lockState = OrgPolicyLockStore.reloadFromDisk()
        val cleanPolicies = policies
            .filter { !it.lockManagement }
            .mapNotNull { raw ->
                OrgPolicyLockStore.filterUnshadowedRecommendedPackagePolicy(
                    rec = raw.copy(packageName = raw.packageName.trim()),
                    state = lockState,
                )
            }
        if (cleanPolicies.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("所选推荐分包项均已被🛡️强制基线接管，或没有可应用项"))
        }
        val notes = mutableListOf<String>()
        val doBridge = OrgBridgeRegistry.deviceOwnerBridge
        val exclaveBridge = OrgBridgeRegistry.exclaveBridge

        val hasDpmFlags = cleanPolicies.any {
            it.suspend != null || it.hide != null || it.blockUninstall != null ||
                it.disableUserControl != null || it.disableMeteredData != null ||
                it.keepAfterUninstall != null || it.permissionGrants.isNotEmpty()
        }
        if (hasDpmFlags) {
            if (doBridge?.isPrivilegeActive() == true) {
                val report = doBridge.applyPackagePoliciesDetailed(cleanPolicies).getOrNull()
                if (report != null) {
                    val failedAll = report.failedSuspendPackages + report.failedHidePackages
                    val clearedSuccess = report.succeededPackages - failedAll
                    if (failedAll.isNotEmpty() || report.networkFallbackAppliedPackages.isNotEmpty() || clearedSuccess.isNotEmpty()) {
                        OrgPolicyLockStore.recordDisableOutcome(
                            failedPackages = failedAll,
                            fallbackNetworkBlockPackages = report.networkFallbackAppliedPackages,
                            clearedSuccessPackages = clearedSuccess,
                        )
                        if (report.networkFallbackAppliedPackages.isNotEmpty() || clearedSuccess.isNotEmpty()) {
                            exclaveBridge?.syncNetworkBlockRules()
                        }
                    }
                    notes += buildString {
                        append("OwnDroid 分包 ${report.appliedCount} 项（含权限/开关，未锁死可改）")
                        if (report.networkFallbackAppliedPackages.isNotEmpty()) {
                            append("（禁用失败转断网 ${report.networkFallbackAppliedPackages.size} 个）")
                        }
                    }
                }
            } else {
                notes += "未激活 DO（跳过 OwnDroid 开关与权限）"
            }
        }

        val hasExclaveTraffic = cleanPolicies.any { it.trafficMode != com.workguard.orgpolicy.OrgAppTrafficMode.NONE }
        if (hasExclaveTraffic && exclaveBridge != null) {
            exclaveBridge.applyManualRecommendedExclaveItems(packagePolicies = cleanPolicies)
                .onSuccess { notes += it }
                .onFailure { notes += "Exclave 应用路由异常: ${it.message}" }
        }

        Result.success(notes.ifEmpty { listOf("已应用分包推荐（未锁死，可随时撤销）") }.joinToString(" · "))
    }

    suspend fun applyAllRecommendedConfigsManually(
        policy: SecurityPolicy,
    ): Result<String> = withContext(Dispatchers.IO) {
        val notes = mutableListOf<String>()
        if (policy.recommendedRestrictions.isNotEmpty()) {
            applyRecommendedRestrictionsManually(policy.recommendedRestrictions)
                .onSuccess { notes += it }
                .onFailure { notes += it.message ?: "限制跳过" }
        }
        if (policy.recommendedSystemOptions.isNotEmpty()) {
            applyRecommendedSystemOptionsManually(policy.recommendedSystemOptions)
                .onSuccess { notes += it }
                .onFailure { notes += it.message ?: "系统开关跳过" }
        }
        val recPkgs = policy.packagePolicies.filter { !it.lockManagement }
        if (recPkgs.isNotEmpty()) {
            applyRecommendedPackagePoliciesManually(recPkgs)
                .onSuccess { notes += it }
                .onFailure { notes += it.message ?: "分包推荐跳过" }
        }
        val exclaveBridge = OrgBridgeRegistry.exclaveBridge
        if (exclaveBridge != null && (
                policy.recommendedDomains.isNotEmpty() ||
                    policy.recommendedExclavePrefs.isNotEmpty() ||
                    policy.recommendedExclaveBackupJson.isNotBlank()
                )
        ) {
            exclaveBridge.applyManualRecommendedExclaveItems(
                recommendedDomains = policy.recommendedDomains,
                recommendedPrefs = policy.recommendedExclavePrefs.filterKeys { !OrgPolicyLockStore.isExclavePrefLockedByOrg(it) },
                backupJson = policy.recommendedExclaveBackupJson,
            )
                .onSuccess { notes += it }
                .onFailure { notes += "Exclave 推荐异常: ${it.message}" }
        }
        if (notes.isEmpty()) {
            Result.failure(IllegalArgumentException("当前策略未包含可应用的推荐配置"))
        } else {
            Result.success(notes.joinToString("；"))
        }
    }
}
