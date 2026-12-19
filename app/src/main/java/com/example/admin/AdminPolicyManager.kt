package com.example.admin

import android.content.Context
import android.os.UserManager
import com.example.policy.CryptoEngine
import com.example.policy.DeviceEnrollmentPayload
import com.example.policy.DeviceIdentityManager
import com.example.policy.DirectiveAction
import com.example.policy.EnrolledDeviceRecord
import com.example.policy.PolicyProtocol
import com.example.policy.RemoteWipeDirective
import com.example.policy.SecurityPolicy
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgPackagePolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.security.KeyPair
import java.util.UUID

object AdminPolicyManager {

    private const val PREF_NAME = "workguard_admin_keys"
    private const val KEY_PUB_B64 = "admin_pub_b64"
    private const val KEY_PRIV_B64 = "admin_priv_b64"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val DEFAULT_ALLOWED_APPS = listOf(
        "org.thoughtcrime.securesms",
        "com.slack",
        "com.microsoft.teams"
    )

    val DEFAULT_ALLOWED_DOMAINS = listOf(
        "*.pages.dev",
        "*.workers.dev",
        "*.github.com"
    )

    val DEFAULT_BLOCKED_TELEMETRY_DOMAINS = listOf(
        // 友盟 Umeng
        "*.umeng.com",
        "*.umengcloud.com",
        // 腾讯 Bugly / 灯塔 / 信鸽
        "*.bugly.qq.com",
        "otheve.beacon.qq.com",
        "astrategy.beacon.qq.com",
        "*.tpns.qq.com",
        // 极光 / 个推
        "*.jpush.cn",
        "*.jiguang.cn",
        "*.getui.com",
        "*.igexin.com",
        // TalkingData / 神策 / GrowingIO
        "*.talkingdata.com",
        "*.tenddata.com",
        "*.cpatrk.net",
        "*.sensorsdata.cn",
        "*.growingio.com",
        // 字节 / 穿山甲日志上报
        "log.snssdk.com",
        "mon.snssdk.com",
        "extlog.snssdk.com",
        "*.pangolin-sdk-toutiao.com",
        "*.pglstatp-toutiao.com",
        // 阿里移动分析 / Retcode
        "adash.man.aliyuncs.com",
        "adashbc.ut.taobao.com",
        "h-adashx.ut.taobao.com",
        "arms-retcode.aliyuncs.com",
        // 百度统计 / Mob 统计与推送上报
        "hm.baidu.com",
        "mobads-logs.baidu.com",
        "api.share.mob.com",
        "df.mob.com",
        // 国产手机厂商遥测与广告上报 (小米 / 华为 / OPPO / vivo)
        "data.mistat.xiaomi.com",
        "tracking.miui.com",
        "api.ad.xiaomi.com",
        "sdkconfig.ad.xiaomi.com",
        "log.ad.xiaomi.com",
        "metrics.data.hicloud.com",
        "logservice.hicloud.com",
        "metrics-drcn.dt.hicloud.com",
        "adsfs.oppomobile.com",
        "ck.ads.oppomobile.com",
        "data.ads.oppomobile.com",
        "adlog.vivo.com.cn",
        "st-sdk.vivo.com.cn",
        "adreq.vivo.com.cn",
    )

    @Volatile
    private var appContext: Context? = null

    private val _currentKeyPair = MutableStateFlow<KeyPair?>(null)
    val currentKeyPair: StateFlow<KeyPair?> = _currentKeyPair.asStateFlow()

    @Synchronized
    fun init(context: Context): KeyPair {
        val app = context.applicationContext ?: context
        appContext = app
        val prefs = app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val savedPub = prefs.getString(KEY_PUB_B64, null)
        val savedPriv = prefs.getString(KEY_PRIV_B64, null)
        if (!savedPub.isNullOrBlank() && !savedPriv.isNullOrBlank()) {
            val restored = runCatching {
                KeyPair(
                    CryptoEngine.importPublicKey(savedPub),
                    CryptoEngine.importPrivateKey(savedPriv),
                )
            }.getOrNull()
            if (restored != null) {
                _currentKeyPair.value = restored
                return restored
            }
        }
        val existingOrNew = _currentKeyPair.value ?: CryptoEngine.generateKeyPair()
        _currentKeyPair.value = existingOrNew
        saveKeyPair(app, existingOrNew)
        return existingOrNew
    }

    private fun saveKeyPair(context: Context, keyPair: KeyPair) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PUB_B64, CryptoEngine.exportPublicKey(keyPair.public))
            .putString(KEY_PRIV_B64, CryptoEngine.exportPrivateKey(keyPair.private))
            .apply()
    }

    private fun ensureKeyPair(): KeyPair {
        _currentKeyPair.value?.let { return it }
        appContext?.let { return init(it) }
        return CryptoEngine.generateKeyPair().also { _currentKeyPair.value = it }
    }

    @Synchronized
    fun regenerateKeys(context: Context? = appContext): KeyPair {
        val targetCtx = (context?.applicationContext ?: context) ?: appContext
        if (targetCtx != null) appContext = targetCtx
        val newKeys = CryptoEngine.generateKeyPair()
        _currentKeyPair.value = newKeys
        if (targetCtx != null) {
            saveKeyPair(targetCtx, newKeys)
        }
        return newKeys
    }

    internal fun clearMemoryCacheForTests() {
        _currentKeyPair.value = null
    }

    fun getPublicKeyFingerprint(): String {
        val keys = ensureKeyPair()
        return CryptoEngine.computeFingerprint(keys.public)
    }

    fun getPublicKeyBase64(): String {
        val keys = ensureKeyPair()
        return CryptoEngine.exportPublicKey(keys.public)
    }

    /**
     * Decrypts a transporter-blind Sealed Device Card (`-----BEGIN WORKGUARD SEALED DEVICE-----` or raw JSON)
     * using this Admin's private key.
     */
    fun decryptDeviceEnrollment(
        armoredOrJson: String,
        keyPairOverride: KeyPair? = null,
    ): Result<EnrolledDeviceRecord> = runCatching {
        val keys = keyPairOverride ?: ensureKeyPair()
        val parsed = CryptoEngine.parseArmoredDeviceEnrollment(armoredOrJson)
            ?: error("无法解析设备凭证：请粘贴完整的 WORKGUARD SEALED DEVICE 或 ECIES JSON")

        val plainJson = CryptoEngine.unsealWithPrivateKey(
            sealedEnvelopeJson = parsed.sealedEnvelopeJson,
            recipientPrivateKey = keys.private,
            contextInfo = CryptoEngine.CONTEXT_DEVICE_ENROLLMENT,
        )
        val payload = json.decodeFromString<DeviceEnrollmentPayload>(plainJson)
        require(payload.deviceId.isNotBlank() && payload.devicePublicKey.isNotBlank()) {
            "设备凭证载荷缺少 deviceId 或 devicePublicKey"
        }
        val devPub = CryptoEngine.importPublicKey(payload.devicePublicKey)
        val expectedDevFp = CryptoEngine.computeFingerprint(devPub)
        require(payload.deviceFingerprint == expectedDevFp) {
            "设备公钥指纹校验不匹配"
        }

        val hwBindingVerified = if (payload.hardwarePublicKey.isNotBlank() && payload.hardwareBindingSignature.isNotBlank()) {
            runCatching {
                val hwPub = CryptoEngine.importPublicKey(payload.hardwarePublicKey)
                val statement = DeviceIdentityManager.buildHardwareBindingStatement(
                    deviceId = payload.deviceId,
                    devicePublicKey = payload.devicePublicKey,
                    saltedHwFingerprint = payload.saltedHwFingerprint,
                    fingerprintSalt = payload.fingerprintSalt,
                    hardwareSecurityLevel = payload.hardwareSecurityLevel,
                )
                CryptoEngine.verify(statement, payload.hardwareBindingSignature, hwPub)
            }.getOrDefault(false)
        } else {
            false
        }

        EnrolledDeviceRecord(
            deviceId = payload.deviceId,
            devicePublicKey = payload.devicePublicKey,
            deviceFingerprint = payload.deviceFingerprint,
            deviceAlias = payload.deviceAlias,
            enrolledAt = payload.createdAt,
            fingerprintSalt = payload.fingerprintSalt,
            saltedHwFingerprint = payload.saltedHwFingerprint,
            hardwareSecurityLevel = payload.hardwareSecurityLevel,
            hardwareKeyFingerprint = payload.hardwareKeyFingerprint,
            hardwareBindingVerified = hwBindingVerified,
            acceptedAtEpochMs = payload.acceptedAtEpochMs,
        )
    }

    fun createSealedWipeDirective(
        targetDevice: EnrolledDeviceRecord,
        adminFingerprint: String = getPublicKeyFingerprint(),
        wipeSideloaded: Boolean = targetDevice.wipeSideloadedOnCommand,
        keepDeviceOwner: Boolean = targetDevice.keepDeviceOwnerOnCommand,
        reason: String = targetDevice.wipeReason,
    ): String {
        val directive = RemoteWipeDirective(
            schemaVersion = SecurityPolicy.CURRENT_SCHEMA_VERSION,
            targetDeviceId = targetDevice.deviceId,
            action = DirectiveAction.REMOTE_WIPE_CLEAN_EXIT,
            wipeSideloaded = wipeSideloaded,
            keepDeviceOwner = keepDeviceOwner,
            directiveNonce = UUID.randomUUID().toString(),
            issuedAt = System.currentTimeMillis(),
            adminFingerprint = adminFingerprint,
            reason = reason.ifBlank { "管理员远程定向安全清除" },
        )
        val devicePubKey = CryptoEngine.importPublicKey(targetDevice.devicePublicKey)
        return CryptoEngine.sealForPublicKey(
            plaintext = json.encodeToString(directive),
            recipientPublicKey = devicePubKey,
            contextInfo = CryptoEngine.CONTEXT_REMOTE_DIRECTIVE,
        )
    }

    fun signPolicy(
        version: Long = System.currentTimeMillis() / 1000,
        orgName: String = "企业安全工作区",
        subscriptionName: String = "企业零信任专线",
        subscriptionUrl: String = "",
        policySyncBaseUrl: String = "",
        syncIntervalMinutes: Int = 60,
        reportEndpointEnabled: Boolean = false,
        allowRemoteWipe: Boolean = true,
        wipeTargetDevices: List<EnrolledDeviceRecord> = emptyList(),
        telemetryBlacklist: List<String> = DeviceControlFacade.KNOWN_SURVEILLANCE_TARGETS.map { it.packageName },
        allowedApps: List<String> = DEFAULT_ALLOWED_APPS,
        allowedDomains: List<String> = DEFAULT_ALLOWED_DOMAINS,
        blockedDomains: List<String> = emptyList(),
        disallowUnknownSources: Boolean = true,
        enforceAlwaysOnVpn: Boolean = true,
        exitWipeSideloaded: Boolean = true,
        enforceBlockNonWhitelist: Boolean = false,
        allowThirdPartySideload: Boolean = true,
        blockedPackages: List<String> = emptyList(),
        enforcedRestrictions: List<String> = listOf(
            UserManager.DISALLOW_USB_FILE_TRANSFER,
            UserManager.DISALLOW_ADD_USER,
        ),
        enforcedSystemOptions: Map<String, Boolean> = emptyMap(),
        enforcedExclavePrefs: Map<String, String> = emptyMap(),
        packagePolicies: List<OrgPackagePolicy> = emptyList(),
        exclaveBackupJson: String = "",
        lockSelectedProxyToOrgGroup: Boolean = false,
        recommendedDomains: List<String> = emptyList(),
        recommendedRestrictions: List<String> = emptyList(),
        recommendedSystemOptions: Map<String, Boolean> = emptyMap(),
        recommendedExclavePrefs: Map<String, String> = emptyMap(),
        recommendedExclaveBackupJson: String = "",
        fallbackExclaveBackupJson: String = "",
        lockedTopRuleNames: List<String> = emptyList(),
        lockedFallbackRuleNames: List<String> = emptyList(),
        recommendedRuleNames: List<String> = emptyList(),
    ): Pair<SecurityPolicy, String> {
        val keys = _currentKeyPair.value ?: regenerateKeys()
        val fingerprint = CryptoEngine.computeFingerprint(keys.public)
        val normalizedPackagePolicies = normalizePackagePolicies(packagePolicies)

        val cleanAllowedDomains = allowedDomains.map(SecurityPolicy::sanitizeDomainRule).filter { it.isNotEmpty() }.distinct()
        val cleanBlockedDomains = blockedDomains.map(SecurityPolicy::sanitizeDomainRule).filter { it.isNotEmpty() }.distinct()
        val cleanRecommendedDomains = recommendedDomains.map(SecurityPolicy::sanitizeDomainRule).filter { it.isNotEmpty() }.distinct()
        val inspectedTopRules = if (exclaveBackupJson.isNotBlank()) {
            OrgBridgeRegistry.exclaveBridge?.inspectConfigBackupJson(exclaveBackupJson)?.ruleNames.orEmpty()
        } else emptyList()
        val inspectedRecRules = if (recommendedExclaveBackupJson.isNotBlank()) {
            OrgBridgeRegistry.exclaveBridge?.inspectConfigBackupJson(recommendedExclaveBackupJson)?.ruleNames.orEmpty()
        } else emptyList()
        val inspectedFallbackRules = if (fallbackExclaveBackupJson.isNotBlank()) {
            OrgBridgeRegistry.exclaveBridge?.inspectConfigBackupJson(fallbackExclaveBackupJson)?.ruleNames.orEmpty()
        } else emptyList()

        val finalLockedTopRules = (lockedTopRuleNames + inspectedTopRules)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val finalLockedFallbackRules = (lockedFallbackRuleNames + inspectedFallbackRules)
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in finalLockedTopRules }
            .distinct()
        val finalRecommendedRules = (recommendedRuleNames + inspectedRecRules)
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in finalLockedTopRules && it !in finalLockedFallbackRules }
            .distinct()

        val sealedDirectives = if (allowRemoteWipe) {
            wipeTargetDevices.map { dev ->
                createSealedWipeDirective(
                    targetDevice = dev,
                    adminFingerprint = fingerprint,
                    wipeSideloaded = dev.wipeSideloadedOnCommand,
                    keepDeviceOwner = dev.keepDeviceOwnerOnCommand,
                    reason = dev.wipeReason,
                )
            }
        } else {
            emptyList()
        }

        val policy = SecurityPolicy(
            schemaVersion = SecurityPolicy.CURRENT_SCHEMA_VERSION,
            version = version,
            issuedAt = System.currentTimeMillis(),
            nonce = UUID.randomUUID().toString(),
            adminFingerprint = fingerprint,
            telemetryBlacklist = telemetryBlacklist,
            allowedApps = allowedApps,
            allowedDomains = cleanAllowedDomains,
            blockedDomains = cleanBlockedDomains,
            disallowUnknownSources = disallowUnknownSources,
            enforceAlwaysOnVpn = enforceAlwaysOnVpn,
            exitWipeSideloaded = exitWipeSideloaded,
            orgName = orgName,
            subscriptionName = subscriptionName,
            subscriptionUrl = subscriptionUrl.trim(),
            policySyncBaseUrl = PolicyProtocol.normalizeBaseUrl(policySyncBaseUrl),
            syncIntervalMinutes = syncIntervalMinutes.coerceIn(15, 1440),
            reportEndpointEnabled = reportEndpointEnabled,
            allowRemoteWipe = allowRemoteWipe,
            sealedDirectives = sealedDirectives,
            enforceBlockNonWhitelist = enforceBlockNonWhitelist,
            allowThirdPartySideload = allowThirdPartySideload,
            blockedPackages = blockedPackages,
            enforcedRestrictions = enforcedRestrictions,
            enforcedSystemOptions = enforcedSystemOptions,
            enforcedExclavePrefs = enforcedExclavePrefs,
            packagePolicies = normalizedPackagePolicies,
            exclaveBackupJson = exclaveBackupJson,
            lockSelectedProxyToOrgGroup = lockSelectedProxyToOrgGroup,
            recommendedDomains = cleanRecommendedDomains,
            recommendedRestrictions = recommendedRestrictions.filter { it.isNotBlank() }.distinct(),
            recommendedSystemOptions = recommendedSystemOptions,
            recommendedExclavePrefs = recommendedExclavePrefs,
            recommendedExclaveBackupJson = recommendedExclaveBackupJson,
            fallbackExclaveBackupJson = fallbackExclaveBackupJson,
            lockedTopRuleNames = finalLockedTopRules,
            lockedFallbackRuleNames = finalLockedFallbackRules,
            recommendedRuleNames = finalRecommendedRules,
        )

        val payloadJson = policy.toJsonString()
        val signatureBase64 = CryptoEngine.sign(payloadJson, keys.private)
        val armoredText = CryptoEngine.createArmoredPolicyText(payloadJson, signatureBase64, keys.public)

        return Pair(policy, armoredText)
    }

    fun buildServerlessApiJson(policy: SecurityPolicy, signatureBase64: String): String {
        val keys = _currentKeyPair.value ?: return ""
        val jsonObj = JSONObject()
        jsonObj.put("schemaVersion", SecurityPolicy.CURRENT_SCHEMA_VERSION)
        jsonObj.put("payload", policy.toJsonString())
        jsonObj.put("signature", signatureBase64)
        jsonObj.put("adminPublicKey", CryptoEngine.exportPublicKey(keys.public))
        jsonObj.put("version", policy.version)
        jsonObj.put("generatedAt", System.currentTimeMillis())
        return jsonObj.toString(2)
    }

    fun buildWebAdminPortalHtml(seedPolicy: SecurityPolicy): String {
        val seedJson = seedPolicy.toJsonString()
            .replace("</", "<\\/")
            .replace("<!--", "<\\!--")
        return """<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>WorkGuard EMM 管理后台 v2 (Protocol GET/POST + ECIES 定向清算)</title>
<style>
  :root { color-scheme: dark; --bg:#0b1017; --card:#131b26; --border:#243246; --fg:#e6edf3; --muted:#8b9bb0; --accent:#10b981; --cyan:#22d3ee; --warn:#f59e0b; --red:#ef4444; }
  body { margin:0; font-family:system-ui,-apple-system,sans-serif; background:var(--bg); color:var(--fg); padding:18px; line-height:1.45; }
  .wrap { max-width:980px; margin:0 auto; display:grid; gap:14px; }
  .card { background:var(--card); border:1px solid var(--border); border-radius:14px; padding:16px; }
  h1 { font-size:20px; margin:0 0 6px; color:var(--cyan); }
  h2 { font-size:15px; margin:0 0 10px; }
  label { display:block; font-size:12px; color:var(--muted); margin:8px 0 4px; }
  input[type=text], input[type=number], textarea, select { width:100%; box-sizing:border-box; background:#090d13; color:var(--fg); border:1px solid var(--border); border-radius:8px; padding:9px 10px; font-family:ui-monospace,monospace; font-size:12px; }
  textarea { min-height:78px; resize:vertical; }
  .row { display:flex; gap:10px; flex-wrap:wrap; align-items:center; }
  .grid2 { display:grid; grid-template-columns:repeat(auto-fit,minmax(260px,1fr)); gap:10px; }
  button { border:0; border-radius:8px; padding:9px 14px; font-weight:600; cursor:pointer; background:var(--accent); color:#04150e; }
  button.sec { background:#1e293b; color:var(--fg); border:1px solid var(--border); }
  button.danger { background:var(--red); color:#fff; }
  .pkg-item { border:1px solid var(--border); border-radius:10px; padding:12px; margin-top:10px; background:#0e1520; }
  .tri { display:flex; gap:8px; flex-wrap:wrap; margin-top:6px; font-size:12px; }
  .tri select { width:auto; padding:4px 8px; }
  .mono { font-family:ui-monospace,monospace; font-size:11px; color:var(--cyan); word-break:break-all; }
</style>
</head>
<body>
<div class="wrap">
  <div class="card">
    <h1>WorkGuard 企业移动治理后台 (v2)</h1>
    <div style="font-size:12px;color:var(--muted)">支持 OwnDroid 分包管控、Exclave 配置备份、BaseURL 协议 (<code>GET /get/all</code> + 可选 <code>POST /post/report</code>) 以及对传输者不可见的 ECIES 远程定向设备清除指令。</div>
  </div>
  <div class="card">
    <h2>1. 组织签名与解密密钥 (EC P-256)</h2>
    <div class="row">
      <button onclick="genKey()">生成新密钥对</button>
      <button class="sec" onclick="exportKeyPair()">导出私钥备份</button>
      <button class="sec" onclick="importKeyPair()">导入私钥 JSON</button>
    </div>
    <div id="fp" class="mono" style="margin-top:8px">未初始化密钥</div>
  </div>
  <div class="card">
    <h2>2. 基础策略、网络协议 BaseURL 与 Exclave 订阅</h2>
    <div class="grid2">
      <div><label>组织名称</label><input id="orgName" type="text"></div>
      <div><label>Exclave 订阅分组名</label><input id="subName" type="text"></div>
    </div>
    <div class="grid2">
      <div><label>策略同步 BaseURL (例如 https://emm.corp.example)</label><input id="baseUrl" type="text" placeholder="https://emm.corp.example"></div>
      <div><label>自动检查周期 (分钟, 15~1440)</label><input id="syncInterval" type="number" value="60"></div>
    </div>
    <label>Exclave 组织订阅 URL</label><input id="subUrl" type="text" placeholder="https://sub.corp.internal/profile.txt">
    <div class="grid2">
      <div>
        <label>① 监控/禁止域名黑名单 (最高优先级置顶最上方，强制流量嗅探)</label>
        <textarea id="blockedDomains" placeholder="例如 *.tiktok.com（#1 置顶阻断，不可绕过）"></textarea>
        <button type="button" class="sec" style="margin-top:6px;padding:6px 10px;font-size:11px" onclick="appendBlockedTelemetryPreset()">+ 加入常见国内遥测/统计/厂商上报屏蔽域名</button>
      </div>
      <div><label>② 放行域名白名单 (置顶代理，优先级 #2)</label><textarea id="domains"></textarea></div>
    </div>
    <label>推荐分流域名 (不锁死，按用户自选节点转发，如 *.deepseek.com, *.proton.me)</label>
    <textarea id="recDomains" placeholder="例如 *.deepseek.com&#10;*.openai.com&#10;*.proton.me"></textarea>
    <label>禁止安装黑名单包名 (每行一个)</label><textarea id="blockedPkgs"></textarea>
    <div class="row" style="margin-top:10px">
      <label><input type="checkbox" id="disallowUnknown"> 禁止未知来源</label>
      <label><input type="checkbox" id="alwaysOnVpn"> 强制 Always-On VPN</label>
      <label><input type="checkbox" id="lockOrgGroup"> 锁定节点仅限 [ORG] 订阅分组</label>
      <label><input type="checkbox" id="blockNonWhitelist"> 截断非白名单</label>
      <label><input type="checkbox" id="allowSideload"> 允许 InstallerX 受控部署</label>
      <label><input type="checkbox" id="wipeOnExit"> 解绑自动清算</label>
      <label><input type="checkbox" id="enableReport"> 默认请求可选 POST /post/report 上报</label>
      <label><input type="checkbox" id="allowRemoteWipe"> 允许加密定向远程清除/停管（终端不可阻断）</label>
    </div>
  </div>
  <div class="card">
    <h2>3. 零知识受管设备与 ECIES 定向远程清除</h2>
    <div style="font-size:12px;color:var(--muted);margin-bottom:8px">粘贴设备导出的 <code>-----BEGIN WORKGUARD SEALED DEVICE-----</code>（或 <code>/post/report</code> 收到的 <code>sealedDeviceEnvelope</code>），仅持有当前管理员私钥可解密。定向清除指令会使用对应设备公钥进行 ECIES 加密，网络传输层与其他设备均无法窥探目标设备。</div>
    <textarea id="sealedDeviceInput" placeholder="-----BEGIN WORKGUARD SEALED DEVICE-----&#10;..."></textarea>
    <div class="row" style="margin-top:8px">
      <button onclick="decryptDeviceEnrollment()">解密并登记设备</button>
    </div>
    <div id="deviceList"></div>
  </div>
  <div class="card">
    <h2>4. OwnDroid / Exclave 分包双轨策略（🛡️ 强制基线 vs 💡 组织推荐）</h2>
    <div style="font-size:12px;color:var(--muted);margin-bottom:8px">
      • <strong style="color:var(--warn)">🛡️ 强制基线</strong>：下发后在 OwnDroid / Exclave 立即强制锁定生效，终端不可修改。<br>
      • <strong style="color:var(--cyan)">💡 组织推荐</strong>：仅放入推荐配置目录供手动选用，不自动强改；同一包名可同时各建一条强制项与一条推荐项（禁安装、防杀保活仅强制基线可用；推荐中与强制冲突的单项自动覆盖）。
    </div>
    <div class="row">
      <input id="newPkg" type="text" placeholder="输入包名，如 com.example.app" style="flex:1;min-width:200px">
      <select id="newPkgTier" style="width:auto">
        <option value="true">🛡️ 强制基线 (锁死生效)</option>
        <option value="false">💡 组织推荐 (不强改)</option>
      </select>
      <button onclick="addPkg()">+ 添加包名规则</button>
    </div>
    <div id="pkgConflictWarn" style="display:none;margin-top:10px;padding:10px;border-radius:8px;border:1px solid var(--warn);background:rgba(245,158,11,0.12);color:#fbbf24;font-size:12px"></div>
    <div id="pkgList"></div>
  </div>
  <div class="card">
    <h2>5. Exclave 三槽具体配置备份 (v1 .json)</h2>
    <label>① 顶部强制基线 (.json，只读锁定置顶，最高优先级)</label>
    <div class="row" style="margin-bottom:8px">
      <input type="file" id="exclaveFile" accept=".json,application/json" onchange="loadExclaveFile(event)">
      <button class="sec" onclick="clearExclaveBackup()">清空顶部备份</button>
    </div>
    <textarea id="exclaveBackup" placeholder="粘贴 Exclave 导出的 .json 备份内容（槽位 ① 顶部强制锁定）"></textarea>
    <label style="margin-top:12px">② 推荐 Exclave 配置备份 (.json，仅参考，终端用户可手动按需合并)</label>
    <div class="row" style="margin-bottom:8px">
      <input type="file" id="recExclaveFile" accept=".json,application/json" onchange="loadRecExclaveFile(event)">
      <button class="sec" onclick="clearRecExclaveBackup()">清空推荐备份</button>
    </div>
    <textarea id="recExclaveBackup" placeholder="可选：粘贴备用海外节点/推荐路由 JSON（槽位 ② 组织推荐）"></textarea>
    <label style="margin-top:12px">③ 底部兜底防线 (.json，只读锁定置底，接管所有未命中流量)</label>
    <div class="row" style="margin-bottom:8px">
      <input type="file" id="fallbackExclaveFile" accept=".json,application/json" onchange="loadFallbackExclaveFile(event)">
      <button class="sec" onclick="clearFallbackExclaveBackup()">清空兜底备份</button>
    </div>
    <textarea id="fallbackExclaveBackup" placeholder="可选：粘贴兜底拦截/回退规则 JSON（槽位 ③ 底部兜底，终端不可修改）"></textarea>
  </div>
  <div class="card">
    <h2>6. 签发与分发 (/get/all & Armored TXT)</h2>
    <div class="row" style="margin-bottom:10px">
      <button onclick="signAll()">签署生成 v2 策略</button>
      <button class="sec" onclick="downloadFile('all', document.getElementById('outJson').value, 'application/json')">下载 /get/all 文件</button>
      <button class="sec" onclick="copyText('outArmored')">复制 Armored 文本</button>
    </div>
    <label>Serverless /get/all JSON:</label><textarea id="outJson" readonly></textarea>
    <label>剪贴板 Armored Policy:</label><textarea id="outArmored" readonly></textarea>
  </div>
</div>
<script>
const SEED = $seedJson;
let keyPair = null;
let keyPrivJwk = null;
let pkgPolicies = Array.isArray(SEED.packagePolicies) ? SEED.packagePolicies : [];
let enrolledDevices = [];
function initForm() {
  document.getElementById('orgName').value = SEED.orgName || '企业安全工作区';
  document.getElementById('subName').value = SEED.subscriptionName || '企业零信任专线';
  document.getElementById('baseUrl').value = SEED.policySyncBaseUrl || '';
  document.getElementById('syncInterval').value = SEED.syncIntervalMinutes || 60;
  document.getElementById('subUrl').value = SEED.subscriptionUrl || '';
  document.getElementById('domains').value = (SEED.allowedDomains || []).join('\n');
  document.getElementById('blockedDomains').value = (SEED.blockedDomains || []).join('\n');
  document.getElementById('recDomains').value = (SEED.recommendedDomains || []).join('\n');
  document.getElementById('blockedPkgs').value = (SEED.blockedPackages || []).join('\n');
  document.getElementById('disallowUnknown').checked = SEED.disallowUnknownSources !== false;
  document.getElementById('alwaysOnVpn').checked = SEED.enforceAlwaysOnVpn !== false;
  document.getElementById('lockOrgGroup').checked = !!SEED.lockSelectedProxyToOrgGroup;
  document.getElementById('blockNonWhitelist').checked = !!SEED.enforceBlockNonWhitelist;
  document.getElementById('allowSideload').checked = SEED.allowThirdPartySideload !== false;
  document.getElementById('wipeOnExit').checked = SEED.exitWipeSideloaded !== false;
  document.getElementById('enableReport').checked = !!SEED.reportEndpointEnabled;
  document.getElementById('allowRemoteWipe').checked = SEED.allowRemoteWipe !== false;
  document.getElementById('exclaveBackup').value = SEED.exclaveBackupJson || '';
  document.getElementById('recExclaveBackup').value = SEED.recommendedExclaveBackupJson || '';
  document.getElementById('fallbackExclaveBackup').value = SEED.fallbackExclaveBackupJson || '';
  renderPkgs();
  renderDevices();
  genKey();
}
function triOpt(val, isLocked) {
  const onLbl = isLocked ? '🛡️ 强制开启' : '💡 建议开启';
  const offLbl = isLocked ? '🛡️ 强制关闭' : '💡 建议关闭';
  const noneLbl = isLocked ? '不干预' : '不推荐';
  return '<option value="null"'+(val===null||val===undefined?' selected':'')+'>'+noneLbl+'</option>' +
         '<option value="true"'+(val===true?' selected':'')+'>'+onLbl+'</option>' +
         '<option value="false"'+(val===false?' selected':'')+'>'+offLbl+'</option>';
}
function trafficOpt(val) {
  const m = val || 'NONE';
  return [['NONE','不干预分流'],['VPN_PROXY','VPN内仅代理'],['VPN_BYPASS','VPN内绕过直连'],['ROUTE_PROXY','UID规则置顶代理'],['ROUTE_DIRECT','UID规则置顶直连'],['ROUTE_BLOCK','UID规则置顶阻断']]
    .map(([k,v]) => '<option value="'+k+'"'+(m===k?' selected':'')+'>'+v+'</option>').join('');
}
function permStateOpt(val, isLocked) {
  const gLbl = isLocked ? '🛡️ 强制授权(1)' : '💡 建议授权(1)';
  const dLbl = isLocked ? '🛡️ 强制拒绝(2)' : '💡 建议拒绝(2)';
  return '<option value="0"'+(Number(val)===0?' selected':'')+'>系统默认(0)</option>' +
         '<option value="1"'+(Number(val)===1?' selected':'')+'>'+gLbl+'</option>' +
         '<option value="2"'+(Number(val)===2?' selected':'')+'>'+dLbl+'</option>';
}
function parseTri(v){ return v==='true'?true:(v==='false'?false:null); }
function escHtml(s){ return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/"/g,'&quot;'); }
function renderDevices() {
  const el = document.getElementById('deviceList');
  if (!enrolledDevices.length) { el.innerHTML = '<div style="font-size:11px;color:var(--muted);margin-top:8px">暂无已解密登记的设备</div>'; return; }
  el.innerHTML = enrolledDevices.map((d, i) => `
    <div class="pkg-item">
      <div class="row" style="justify-content:space-between">
        <div><strong>${'$'}{escHtml(d.deviceAlias || '受管设备')}</strong> <span class="mono">(${'$'}{escHtml(d.deviceId)})</span></div>
        <button class="danger" onclick="enrolledDevices.splice(${'$'}{i},1);renderDevices()">移除</button>
      </div>
      <div class="mono" style="margin-top:4px">设备公钥指纹: ${'$'}{escHtml(d.deviceFingerprint)}</div>
      <div class="mono" style="margin-top:2px;color:#34d399">硬件安全级: ${'$'}{escHtml(d.hardwareSecurityLevel || 'UNKNOWN')} | 硬件绑定验签: ${'$'}{d.hardwareBindingVerified ? '通过' : '未验证/软件兜底'}</div>
      <div class="mono" style="margin-top:2px">加盐不可逆指纹: ${'$'}{escHtml(d.saltedHwFingerprint || '-')} (Salt: ${'$'}{escHtml((d.fingerprintSalt || '').slice(0, 12))}...)</div>
      <div class="tri">
        <label><input type="checkbox" ${'$'}{d.markedForRemoteWipe?'checked':''} onchange="enrolledDevices[${'$'}{i}].markedForRemoteWipe=this.checked;renderDevices()"> 下发加密定向远程指令</label>
        <label><input type="checkbox" ${'$'}{d.wipeSideloadedOnCommand!==false?'checked':''} onchange="enrolledDevices[${'$'}{i}].wipeSideloadedOnCommand=this.checked"> 脱离管理时卸载侧载应用</label>
        <label><input type="checkbox" ${'$'}{d.keepDeviceOwnerOnCommand?'checked':''} onchange="enrolledDevices[${'$'}{i}].keepDeviceOwnerOnCommand=this.checked"> 停管后保留 DO/DA（省去再激活）</label>
      </div>
    </div>`).join('');
}
function addOppositeTierPkg(idx) {
  const src = pkgPolicies[idx];
  if (!src) return;
  const targetLock = !(src.lockManagement !== false);
  if (!pkgPolicies.some(p => p.packageName === src.packageName && (p.lockManagement !== false) === targetLock)) {
    pkgPolicies.push({packageName:src.packageName,suspend:null,hide:null,blockUninstall:null,disableUserControl:null,disableMeteredData:null,keepAfterUninstall:null,blockInstall:false,protectKeepAlive:false,lockManagement:targetLock,trafficMode:'NONE',blockNetworkOnDisableFail:false,permissionGrants:{}});
    renderPkgs();
  }
}
function togglePkgTier(idx, nextLocked) {
  const cur = pkgPolicies[idx];
  if (!cur) return;
  const dup = pkgPolicies.some((p, j) => j !== idx && p.packageName === cur.packageName && (p.lockManagement !== false) === nextLocked);
  if (dup) {
    alert('该包名已存在' + (nextLocked ? '强制基线' : '组织推荐') + '条目，请直接编辑对应条目。');
    renderPkgs();
    return;
  }
  cur.lockManagement = nextLocked;
  if (!nextLocked) { cur.blockInstall = false; cur.protectKeepAlive = false; }
  renderPkgs();
}
function addPermToPkg(idx) {
  const p = pkgPolicies[idx];
  if (!p) return;
  const sel = document.getElementById('permPreset_' + idx);
  const custom = document.getElementById('permCustom_' + idx);
  let perm = (custom && custom.value.trim()) || (sel && sel.value) || '';
  if (!perm) return;
  if (!perm.includes('.')) perm = 'android.permission.' + perm;
  if (!p.permissionGrants) p.permissionGrants = {};
  if (!(perm in p.permissionGrants)) p.permissionGrants[perm] = 2;
  if (custom) custom.value = '';
  renderPkgs();
}
function setPkgPermByIdx(idx, permIdx, val) {
  const p = pkgPolicies[idx];
  if (!p || !p.permissionGrants) return;
  const keys = Object.keys(p.permissionGrants);
  const perm = keys[permIdx];
  if (!perm) return;
  p.permissionGrants[perm] = parseInt(val, 10);
}
function removePermFromPkgByIdx(idx, permIdx) {
  const p = pkgPolicies[idx];
  if (!p || !p.permissionGrants) return;
  const keys = Object.keys(p.permissionGrants);
  const perm = keys[permIdx];
  if (!perm) return;
  delete p.permissionGrants[perm];
  renderPkgs();
}
function appendBlockedTelemetryPreset() {
  const preset = ${DEFAULT_BLOCKED_TELEMETRY_DOMAINS.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }};
  const ta = document.getElementById('blockedDomains');
  const existing = ta.value.split(/\r?\n|,|;/).map(sanitizeDomainRule).filter(Boolean);
  ta.value = [...new Set([...existing, ...preset])].join('\n');
}
function renderPkgs() {
  const hasProxy = pkgPolicies.some(p => p.trafficMode === 'VPN_PROXY');
  const hasBypass = pkgPolicies.some(p => p.trafficMode === 'VPN_BYPASS');
  const warnEl = document.getElementById('pkgConflictWarn');
  if (hasProxy && hasBypass) {
    warnEl.style.display = 'block';
    warnEl.textContent = '⚠ 检测到同时配置了「VPN内仅代理 (VPN_PROXY)」与「VPN内绕过直连 (VPN_BYPASS)」。';
  } else {
    warnEl.style.display = 'none';
  }
  const el = document.getElementById('pkgList');
  el.innerHTML = pkgPolicies.map((p, i) => {
    const isLocked = p.lockManagement !== false;
    const hasOpp = pkgPolicies.some((o, j) => j !== i && o.packageName === p.packageName && (o.lockManagement !== false) !== isLocked);
    const tierBadge = isLocked
      ? '<span style="background:rgba(245,158,11,0.18);color:#f59e0b;padding:2px 6px;border-radius:4px;font-size:10px;font-weight:700">🛡️ 强制基线 (只读锁定)</span>'
      : '<span style="background:rgba(34,211,238,0.18);color:#22d3ee;padding:2px 6px;border-radius:4px;font-size:10px;font-weight:700">💡 组织推荐 (可选模板)</span>';
    const permEntries = Object.entries(p.permissionGrants || {});
    const permHtml = permEntries.map(([perm, st], pIdx) =>
      '<div class="row" style="margin-top:4px;font-size:11px">' +
        '<span class="mono" style="flex:1">' + escHtml(perm) + '</span>' +
        '<select style="width:auto;padding:3px 6px" onchange="setPkgPermByIdx(' + i + ',' + pIdx + ',this.value)">' + permStateOpt(st, isLocked) + '</select>' +
        '<button class="sec" style="padding:3px 8px" onclick="removePermFromPkgByIdx(' + i + ',' + pIdx + ')">删</button>' +
      '</div>'
    ).join('');
    return `
    <div class="pkg-item" style="border-color:${'$'}{isLocked ? 'rgba(245,158,11,0.45)' : 'rgba(34,211,238,0.45)'}">
      <div class="row" style="justify-content:space-between">
        <div><strong class="mono">${'$'}{escHtml(p.packageName)}</strong> ${'$'}{tierBadge}</div>
        <div class="row">
          ${'$'}{hasOpp ? '' : '<button class="sec" onclick="addOppositeTierPkg('+i+')">'+(isLocked?'+ 附建💡推荐项':'+ 附建🛡️强制项')+'</button>'}
          <button class="danger" onclick="pkgPolicies.splice(${'$'}{i},1);renderPkgs()">删除</button>
        </div>
      </div>
      <div class="tri">
        <span>挂起:<select onchange="pkgPolicies[${'$'}{i}].suspend=parseTri(this.value)">${'$'}{triOpt(p.suspend, isLocked)}</select></span>
        <span>隐藏:<select onchange="pkgPolicies[${'$'}{i}].hide=parseTri(this.value)">${'$'}{triOpt(p.hide, isLocked)}</select></span>
        <span>禁卸载:<select onchange="pkgPolicies[${'$'}{i}].blockUninstall=parseTri(this.value)">${'$'}{triOpt(p.blockUninstall, isLocked)}</select></span>
        <span>禁强停:<select onchange="pkgPolicies[${'$'}{i}].disableUserControl=parseTri(this.value)">${'$'}{triOpt(p.disableUserControl, isLocked)}</select></span>
        <span>禁流量:<select onchange="pkgPolicies[${'$'}{i}].disableMeteredData=parseTri(this.value)">${'$'}{triOpt(p.disableMeteredData, isLocked)}</select></span>
        <span>留数据:<select onchange="pkgPolicies[${'$'}{i}].keepAfterUninstall=parseTri(this.value)">${'$'}{triOpt(p.keepAfterUninstall, isLocked)}</select></span>
        <span>Exclave分流:<select onchange="pkgPolicies[${'$'}{i}].trafficMode=this.value;renderPkgs()">${'$'}{trafficOpt(p.trafficMode)}</select></span>
        <label style="opacity:${'$'}{isLocked?1:0.5}"><input type="checkbox" ${'$'}{isLocked&&p.blockInstall?'checked':''} ${'$'}{isLocked?'':'disabled'} onchange="pkgPolicies[${'$'}{i}].blockInstall=this.checked"> ${'$'}{isLocked?'禁安装':'禁安装(仅强制)'}</label>
        <label style="opacity:${'$'}{isLocked?1:0.5}"><input type="checkbox" ${'$'}{isLocked&&p.protectKeepAlive?'checked':''} ${'$'}{isLocked?'':'disabled'} onchange="pkgPolicies[${'$'}{i}].protectKeepAlive=this.checked"> ${'$'}{isLocked?'保活保护':'保活(仅强制)'}</label>
        <label><input type="checkbox" ${'$'}{isLocked?'checked':''} onchange="togglePkgTier(${'$'}{i}, this.checked)"> 🛡️ 强制锁死(否则仅推荐)</label>
        <label><input type="checkbox" ${'$'}{p.blockNetworkOnDisableFail?'checked':''} onchange="pkgPolicies[${'$'}{i}].blockNetworkOnDisableFail=this.checked"> ${'$'}{isLocked?'禁用失败自动断网(🔒)':'禁用失败自动断网(可自解)'}</label>
      </div>
      <div style="margin-top:8px;padding-top:8px;border-top:1px dashed var(--border)">
        <div style="font-size:11px;color:var(--muted)">运行时权限 (${'$'}{isLocked?'🛡️ 强制只读':'💡 推荐模板'}):</div>
        <div class="row" style="margin-top:4px">
          <select id="permPreset_${'$'}{i}" style="width:auto">
            <option value="android.permission.POST_NOTIFICATIONS">通知 (POST_NOTIFICATIONS)</option>
            <option value="android.permission.CAMERA">相机 (CAMERA)</option>
            <option value="android.permission.RECORD_AUDIO">麦克风 (RECORD_AUDIO)</option>
            <option value="android.permission.ACCESS_FINE_LOCATION">精确定位 (ACCESS_FINE_LOCATION)</option>
            <option value="android.permission.ACCESS_BACKGROUND_LOCATION">后台定位 (ACCESS_BACKGROUND_LOCATION)</option>
            <option value="android.permission.READ_CONTACTS">通讯录 (READ_CONTACTS)</option>
            <option value="android.permission.READ_PHONE_STATE">电话状态 (READ_PHONE_STATE)</option>
          </select>
          <input id="permCustom_${'$'}{i}" type="text" placeholder="或手动输入权限名" style="flex:1;min-width:150px">
          <button class="sec" onclick="addPermToPkg(${'$'}{i})">+ 添加权限</button>
        </div>
        ${'$'}{permHtml}
      </div>
    </div>`;
  }).join('');
}
function addPkg() {
  const name = document.getElementById('newPkg').value.trim();
  const tierLocked = document.getElementById('newPkgTier').value === 'true';
  if (!name) return;
  if (!pkgPolicies.some(p => p.packageName === name && (p.lockManagement !== false) === tierLocked)) {
    pkgPolicies.push({packageName:name,suspend:null,hide:null,blockUninstall:null,disableUserControl:null,disableMeteredData:null,keepAfterUninstall:null,blockInstall:false,protectKeepAlive:false,lockManagement:tierLocked,trafficMode:'NONE',blockNetworkOnDisableFail:false,permissionGrants:{}});
  }
  document.getElementById('newPkg').value = '';
  renderPkgs();
}
function loadExclaveFile(ev) {
  const f = ev.target.files[0]; if (!f) return;
  f.text().then(t => { document.getElementById('exclaveBackup').value = t; });
}
function clearExclaveBackup(){ document.getElementById('exclaveBackup').value=''; }
function loadRecExclaveFile(ev) {
  const f = ev.target.files[0]; if (!f) return;
  f.text().then(t => { document.getElementById('recExclaveBackup').value = t; });
}
function clearRecExclaveBackup(){ document.getElementById('recExclaveBackup').value=''; }
function loadFallbackExclaveFile(ev) {
  const f = ev.target.files[0]; if (!f) return;
  f.text().then(t => { document.getElementById('fallbackExclaveBackup').value = t; });
}
function clearFallbackExclaveBackup(){ document.getElementById('fallbackExclaveBackup').value=''; }
function b64(buf){ let s=''; const a=new Uint8Array(buf); for(let i=0;i<a.length;i++) s+=String.fromCharCode(a[i]); return btoa(s); }
function unb64(str){ const bin=atob(str.replace(/\s+/g,'')); const u=new Uint8Array(bin.length); for(let i=0;i<bin.length;i++) u[i]=bin.charCodeAt(i); return u; }
function p1363ToDer(sig) {
  const u = new Uint8Array(sig), half = u.length/2;
  function intDer(arr){
    let i=0; while(i<arr.length-1 && arr[i]===0) i++;
    let sl=arr.slice(i);
    if(sl[0]>=0x80){ const n=new Uint8Array(sl.length+1); n[0]=0; n.set(sl,1); sl=n; }
    return new Uint8Array([2, sl.length, ...sl]);
  }
  const r = intDer(u.slice(0, half)), s = intDer(u.slice(half));
  return new Uint8Array([0x30, r.length + s.length, ...r, ...s]);
}
async function eciesSeal(plaintext, recipientSpkiB64, contextStr) {
  const recPub = await crypto.subtle.importKey('spki', unb64(recipientSpkiB64), {name:'ECDH', namedCurve:'P-256'}, false, []);
  const eph = await crypto.subtle.generateKey({name:'ECDH', namedCurve:'P-256'}, true, ['deriveBits']);
  const epkSpki = await crypto.subtle.exportKey('spki', eph.publicKey);
  const shared = await crypto.subtle.deriveBits({name:'ECDH', public: recPub}, eph.privateKey, 256);
  const salt = crypto.getRandomValues(new Uint8Array(16));
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const info = new TextEncoder().encode(contextStr);
  const hkdfKey = await crypto.subtle.importKey('raw', shared, 'HKDF', false, ['deriveKey']);
  const aesKey = await crypto.subtle.deriveKey({name:'HKDF', hash:'SHA-256', salt, info}, hkdfKey, {name:'AES-GCM', length:256}, false, ['encrypt']);
  const ct = await crypto.subtle.encrypt({name:'AES-GCM', iv, additionalData:info, tagLength:128}, aesKey, new TextEncoder().encode(plaintext));
  return JSON.stringify({v:2, epk:b64(epkSpki), salt:b64(salt), iv:b64(iv), ct:b64(ct)});
}
async function eciesUnseal(sealedJson, privJwk, contextStr) {
  const env = JSON.parse(sealedJson);
  const ephPub = await crypto.subtle.importKey('spki', unb64(env.epk), {name:'ECDH', namedCurve:'P-256'}, false, []);
  const ecdhPriv = await crypto.subtle.importKey('jwk', {...privJwk, key_ops:['deriveBits']}, {name:'ECDH', namedCurve:'P-256'}, false, ['deriveBits']);
  const shared = await crypto.subtle.deriveBits({name:'ECDH', public: ephPub}, ecdhPriv, 256);
  const info = new TextEncoder().encode(contextStr);
  const hkdfKey = await crypto.subtle.importKey('raw', shared, 'HKDF', false, ['deriveKey']);
  const aesKey = await crypto.subtle.deriveKey({name:'HKDF', hash:'SHA-256', salt:unb64(env.salt), info}, hkdfKey, {name:'AES-GCM', length:256}, false, ['decrypt']);
  const plain = await crypto.subtle.decrypt({name:'AES-GCM', iv:unb64(env.iv), additionalData:info, tagLength:128}, aesKey, unb64(env.ct));
  return new TextDecoder().decode(plain);
}
function derToP1363(derBuf) {
  const u = new Uint8Array(derBuf);
  if (u.length < 8 || u[0] !== 0x30) return u;
  let off = u[1] & 0x80 ? 2 + (u[1] & 0x7f) : 2;
  if (u[off++] !== 0x02) return u;
  const rLen = u[off++];
  const r = u.slice(off, off + rLen); off += rLen;
  if (u[off++] !== 0x02) return u;
  const sLen = u[off++];
  const s = u.slice(off, off + sLen);
  const out = new Uint8Array(64);
  const rClean = r.length > 32 ? r.slice(r.length - 32) : r;
  const sClean = s.length > 32 ? s.slice(s.length - 32) : s;
  out.set(rClean, 32 - rClean.length);
  out.set(sClean, 64 - sClean.length);
  return out;
}
async function decryptDeviceEnrollment() {
  try {
    const raw = document.getElementById('sealedDeviceInput').value.trim();
    if (!raw) return alert('请粘贴加密设备凭证');
    let sealedJson = raw;
    if (!raw.startsWith('{')) {
      const m = raw.match(/Sealed:\s*([A-Za-z0-9+/=]+)/);
      if (!m) return alert('未找到 Sealed 字段');
      sealedJson = new TextDecoder().decode(unb64(m[1]));
    }
    const plain = await eciesUnseal(sealedJson, keyPrivJwk, 'WorkGuard-ECIES-P256-DeviceEnroll-v2');
    const dev = JSON.parse(plain);
    let hwVerified = false;
    if (dev.hardwarePublicKey && dev.hardwareBindingSignature) {
      try {
        const hwPub = await crypto.subtle.importKey('spki', unb64(dev.hardwarePublicKey), {name:'ECDSA', namedCurve:'P-256'}, false, ['verify']);
        const msg = 'WG-HW-BIND-V2|' + dev.deviceId + '|' + dev.devicePublicKey + '|' + (dev.saltedHwFingerprint||'') + '|' + (dev.fingerprintSalt||'') + '|' + (dev.hardwareSecurityLevel||'');
        hwVerified = await crypto.subtle.verify({name:'ECDSA', hash:'SHA-256'}, hwPub, derToP1363(unb64(dev.hardwareBindingSignature)), new TextEncoder().encode(msg));
      } catch (_) { hwVerified = false; }
    }
    const existingIdx = enrolledDevices.findIndex(x => x.deviceId === dev.deviceId);
    const rec = { ...dev, hardwareBindingVerified: hwVerified, markedForRemoteWipe: false, wipeSideloadedOnCommand: true, keepDeviceOwnerOnCommand: false };
    if (existingIdx >= 0) enrolledDevices[existingIdx] = rec; else enrolledDevices.push(rec);
    document.getElementById('sealedDeviceInput').value = '';
    renderDevices();
  } catch (e) {
    alert('解密失败（请确认私钥匹配且凭证有效）: ' + e.message);
  }
}
async function updateKeyDisplay() {
  const spki = await crypto.subtle.exportKey('spki', keyPair.publicKey);
  const hash = new Uint8Array(await crypto.subtle.digest('SHA-256', spki));
  const fp = Array.from(hash).map(b => b.toString(16).toUpperCase().padStart(2,'0')).join(':');
  document.getElementById('fp').textContent = '指纹: ' + fp + ' | PubKey: ' + b64(spki);
  return { fp, pubB64: b64(spki) };
}
async function genKey() {
  keyPair = await crypto.subtle.generateKey({name:'ECDSA', namedCurve:'P-256'}, true, ['sign','verify']);
  keyPrivJwk = await crypto.subtle.exportKey('jwk', keyPair.privateKey);
  await updateKeyDisplay();
}
async function exportKeyPair() {
  downloadFile('workguard-admin-key.jwk.json', JSON.stringify(keyPrivJwk, null, 2), 'application/json');
}
function importKeyPair() {
  const txt = prompt('粘贴导出的 JWK 私钥 JSON'); if (!txt) return;
  const jwk = JSON.parse(txt);
  Promise.all([
    crypto.subtle.importKey('jwk', jwk, {name:'ECDSA', namedCurve:'P-256'}, true, ['sign']),
    crypto.subtle.importKey('jwk', {...jwk, d:undefined, key_ops:['verify']}, {name:'ECDSA', namedCurve:'P-256'}, true, ['verify'])
  ]).then(([priv, pub]) => { keyPrivJwk = jwk; keyPair = {privateKey:priv, publicKey:pub}; updateKeyDisplay(); });
}
function sanitizeDomainRule(raw) {
  let text = String(raw || '').trim();
  if (!text) return '';
  if (/^domain_regex:/i.test(text)) {
    const body = text.slice(text.indexOf(':') + 1).trim();
    return body ? 'domain_regex:' + body : '';
  }
  let prefix = '';
  for (const p of ['domain:', 'full:', 'domain_suffix:', 'domain_keyword:', 'geosite:']) {
    if (text.toLowerCase().startsWith(p)) {
      prefix = p;
      text = text.slice(p.length).trim();
      break;
    }
  }
  text = text.replace(/^https?:\/\//i, '');
  let wc = '';
  if (text.startsWith('*.')) { wc = '*.'; text = text.slice(2); }
  text = text.split(/[/?#]/)[0];
  const atIdx = text.lastIndexOf('@');
  if (atIdx >= 0) text = text.slice(atIdx + 1);
  if (text.startsWith('[')) {
    const endB = text.indexOf(']');
    if (endB > 0) text = text.slice(0, endB + 1);
  } else {
    text = text.replace(/:(\d+)${'$'}/, '');
  }
  text = text.trim().replace(/\.+${'$'}/, '').toLowerCase();
  return text ? prefix + wc + text : '';
}
async function signAll() {
  const { fp, pubB64 } = await updateKeyDisplay();
  const allowRemoteWipe = document.getElementById('allowRemoteWipe').checked;
  const sealedDirectives = [];
  if (allowRemoteWipe) {
    for (const d of enrolledDevices.filter(x => x.markedForRemoteWipe)) {
      const directive = {
        schemaVersion: 2,
        targetDeviceId: d.deviceId,
        action: 'REMOTE_WIPE_CLEAN_EXIT',
        wipeSideloaded: d.wipeSideloadedOnCommand !== false,
        keepDeviceOwner: !!d.keepDeviceOwnerOnCommand,
        directiveNonce: crypto.randomUUID ? crypto.randomUUID() : String(Math.random()),
        issuedAt: Date.now(),
        adminFingerprint: fp,
        reason: '管理员远程定向安全清除'
      };
      sealedDirectives.push(await eciesSeal(JSON.stringify(directive), d.devicePublicKey, 'WorkGuard-ECIES-P256-Directive-v2'));
    }
  }
  const payloadObj = {
    ...SEED,
    schemaVersion: 2,
    version: Math.floor(Date.now()/1000),
    issuedAt: Date.now(),
    nonce: crypto.randomUUID ? crypto.randomUUID() : String(Math.random()),
    adminFingerprint: fp,
    orgName: document.getElementById('orgName').value.trim() || '企业安全工作区',
    subscriptionName: document.getElementById('subName').value.trim() || '企业零信任专线',
    subscriptionUrl: document.getElementById('subUrl').value.trim(),
    policySyncBaseUrl: document.getElementById('baseUrl').value.trim().replace(/\/+${'$'}/,''),
    syncIntervalMinutes: Math.min(1440, Math.max(15, parseInt(document.getElementById('syncInterval').value || '60', 10))),
    reportEndpointEnabled: document.getElementById('enableReport').checked,
    allowRemoteWipe,
    sealedDirectives,
    allowedDomains: [...new Set(document.getElementById('domains').value.split(/\r?\n|,|;/).map(sanitizeDomainRule).filter(Boolean))],
    blockedDomains: [...new Set(document.getElementById('blockedDomains').value.split(/\r?\n|,|;/).map(sanitizeDomainRule).filter(Boolean))],
    recommendedDomains: [...new Set(document.getElementById('recDomains').value.split(/\r?\n|,|;/).map(sanitizeDomainRule).filter(Boolean))],
    blockedPackages: document.getElementById('blockedPkgs').value.split(/\r?\n|,/).map(s=>s.trim()).filter(Boolean),
    disallowUnknownSources: document.getElementById('disallowUnknown').checked,
    enforceAlwaysOnVpn: document.getElementById('alwaysOnVpn').checked,
    lockSelectedProxyToOrgGroup: document.getElementById('lockOrgGroup').checked,
    enforceBlockNonWhitelist: document.getElementById('blockNonWhitelist').checked,
    allowThirdPartySideload: document.getElementById('allowSideload').checked,
    exitWipeSideloaded: document.getElementById('wipeOnExit').checked,
    packagePolicies: pkgPolicies.map(p => {
      const isLocked = p.lockManagement !== false;
      return {
        ...p,
        lockManagement: isLocked,
        blockInstall: isLocked ? !!p.blockInstall : false,
        protectKeepAlive: isLocked ? !!p.protectKeepAlive : false,
        permissionGrants: p.permissionGrants || {}
      };
    }),
    exclaveBackupJson: document.getElementById('exclaveBackup').value.trim(),
    recommendedExclaveBackupJson: document.getElementById('recExclaveBackup').value.trim(),
    fallbackExclaveBackupJson: document.getElementById('fallbackExclaveBackup').value.trim()
  };
  if (!payloadObj.exclaveBackupJson) { delete payloadObj.exclaveBackupJson; delete payloadObj.lockedTopRuleNames; }
  if (!payloadObj.recommendedExclaveBackupJson) { delete payloadObj.recommendedExclaveBackupJson; delete payloadObj.recommendedRuleNames; }
  if (!payloadObj.fallbackExclaveBackupJson) { delete payloadObj.fallbackExclaveBackupJson; delete payloadObj.lockedFallbackRuleNames; }
  const payloadStr = JSON.stringify(payloadObj, null, 2);
  const rawSig = await crypto.subtle.sign({name:'ECDSA', hash:'SHA-256'}, keyPair.privateKey, new TextEncoder().encode(payloadStr));
  const derSigB64 = b64(p1363ToDer(rawSig));
  const payloadB64 = b64(new TextEncoder().encode(payloadStr));
  document.getElementById('outJson').value = JSON.stringify({
    schemaVersion: 2, payload: payloadStr, signature: derSigB64, adminPublicKey: pubB64, version: payloadObj.version, generatedAt: Date.now()
  }, null, 2);
  document.getElementById('outArmored').value = [
    '-----BEGIN GUARDIAN SECURITY POLICY-----',
    'Version: 2.0',
    'Fingerprint: ' + fp,
    'PubKey: ' + pubB64,
    'Payload: ' + payloadB64,
    'Signature: ' + derSigB64,
    '-----END GUARDIAN SECURITY POLICY-----'
  ].join('\n');
}
function downloadFile(name, content, type) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([content], {type}));
  a.download = name; a.click();
}
function copyText(id){ navigator.clipboard.writeText(document.getElementById(id).value); }
initForm();
</script>
</body>
</html>"""
    }

    fun normalizePackagePolicies(rawList: List<OrgPackagePolicy>): List<OrgPackagePolicy> {
        val merged = linkedMapOf<Pair<String, Boolean>, OrgPackagePolicy>()
        for (raw in rawList) {
            val pkg = raw.packageName.trim()
            if (pkg.isEmpty()) continue
            val isLocked = raw.lockManagement
            val cleanPerms = buildMap {
                raw.permissionGrants.forEach { (perm, state) ->
                    val cleanPerm = perm.trim()
                    if (cleanPerm.isNotEmpty() && state in 0..2) {
                        put(cleanPerm, state)
                    }
                }
            }
            val normalized = raw.copy(
                packageName = pkg,
                lockManagement = isLocked,
                blockInstall = if (isLocked) raw.blockInstall else false,
                protectKeepAlive = if (isLocked) raw.protectKeepAlive else false,
                permissionGrants = cleanPerms,
            )
            val key = pkg to isLocked
            merged[key] = com.workguard.orgpolicy.OrgPolicyLockStore.mergePackagePolicy(
                existing = merged[key],
                incoming = normalized,
                lockManagement = isLocked,
            )
        }
        return merged.values.toList()
    }
}
