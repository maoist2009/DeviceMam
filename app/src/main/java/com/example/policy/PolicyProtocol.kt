package com.example.policy

/**
 * WorkGuard Serverless / Edge Sync Protocol v2 endpoints & Informed Consent audit engine.
 *
 * Sync URLs MUST travel inside the Type-1 signed [SecurityPolicy] (`policy.policySyncBaseUrl`),
 * never as an independent client-side setting:
 * - `GET  <baseUrl>/get/all`     -> Returns signed policy envelope JSON (compatible with static hosts).
 * - `POST <baseUrl>/post/report` -> Optional client heartbeat & ECIES-sealed device card encrypted to Admin PubKey.
 */
object PolicyProtocol {
    const val SCHEMA_VERSION = SecurityPolicy.CURRENT_SCHEMA_VERSION
    const val GET_POLICY_PATH = "/get/all"
    const val POST_REPORT_PATH = "/post/report"

    fun normalizeBaseUrl(raw: String): String {
        var url = raw.trim()
        if (url.isEmpty()) return ""
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            url = "https://$url"
        }
        url = url.trimEnd('/')
        if (url.endsWith(GET_POLICY_PATH, ignoreCase = true)) {
            url = url.dropLast(GET_POLICY_PATH.length)
        } else if (url.endsWith(POST_REPORT_PATH, ignoreCase = true)) {
            url = url.dropLast(POST_REPORT_PATH.length)
        }
        return url.trimEnd('/')
    }

    fun buildGetPolicyUrl(baseUrlOrEndpoint: String): String {
        val base = normalizeBaseUrl(baseUrlOrEndpoint)
        return if (base.isEmpty()) "" else "$base$GET_POLICY_PATH"
    }

    fun buildPostReportUrl(baseUrlOrEndpoint: String): String {
        val base = normalizeBaseUrl(baseUrlOrEndpoint)
        return if (base.isEmpty()) "" else "$base$POST_REPORT_PATH"
    }
}

data class PolicyImpactReport(
    val envelope: SignedPolicyEnvelope,
    val policy: SecurityPolicy,
    val payloadHash: String,
    val adminFingerprint: String,
    val isFirstTrustEnrollment: Boolean,
    val sourceLabel: String,
    val resolvedBaseUrl: String,
    val disclosures: List<String>,
    val escalationReasons: List<String>,
    val technicalDetails: List<String> = emptyList(),
) {
    val hasPrivilegeEscalation: Boolean
        get() = escalationReasons.isNotEmpty()

    val requiresUserConfirmation: Boolean
        get() = isFirstTrustEnrollment || hasPrivilegeEscalation
}

object PolicyConsentAuditor {

    fun buildImpactReport(
        envelope: SignedPolicyEnvelope,
        policy: SecurityPolicy,
        payloadHash: String,
        adminFingerprint: String,
        currentPolicy: SecurityPolicy?,
        isFirstTrust: Boolean,
        sourceLabel: String,
    ): PolicyImpactReport {
        val resolvedBaseUrl = PolicyProtocol.normalizeBaseUrl(policy.policySyncBaseUrl)

        val unlockedPkgCount = policy.packagePolicies.count { !it.lockManagement }
        val lockedPkgCount = policy.packagePolicies.count { it.lockManagement } + policy.blockedPackages.size
        val lockedPermCount = policy.packagePolicies.filter { it.lockManagement }.sumOf { it.permissionGrants.size }
        val recPermCount = policy.packagePolicies.filter { !it.lockManagement }.sumOf { it.permissionGrants.size }

        val disclosures = buildList {
            add(
                if (resolvedBaseUrl.isNotBlank()) {
                    "联网自动更新：允许定期从组织配置内置地址获取新策略（常规修改将静默生效，涉及新权限时会再次弹窗征求您的同意）。"
                } else {
                    "联网自动更新：未开启（纯离线手工导入，软件不会后台联网拉取更新）。"
                }
            )
            add(
                if (policy.allowRemoteWipe) {
                    "远程一键清除与解除绑定：开启（不可在本地阻断；设备遗失、被收走或需紧急退管时，可信管理员可向本机发送加密定向指令强制执行清理与停止管理）。"
                } else {
                    "远程一键清除：关闭（管理员未开启远端定向清除指令）。"
                }
            )
            add(
                if (policy.exitWipeSideloaded) {
                    "退出管控时清理范围：主动解除或远程退出时，将自动卸载非官方应用商店侧载安装的应用。"
                } else {
                    "退出管控时清理范围：免卸载退出（退出管控时保留全部个人和侧载应用，仅解除组织锁定）。"
                }
            )
            if (policy.reportEndpointEnabled && resolvedBaseUrl.isNotBlank()) {
                add("设备回执上报：开启（仅使用管理员公钥加密后回传，中转服务器与外人无法查看设备身份）。")
            } else {
                add("设备回执上报：关闭（默认不主动对外上报设备信息）。")
            }
            val restrictions = policy.effectiveRestrictions()
            add(
                buildString {
                    append("日常设备与网络管理：")
                    append(if (policy.enforceAlwaysOnVpn) "强制保持企业加密通道在线" else "按需开启企业网络通道")
                    if (!policy.lockSelectedProxyToOrgGroup) append("，允许用户自由切换到个人/外区节点或追加个人规则")
                    if (policy.enforceBlockNonWhitelist) append("，且仅允许访问办公白名单网站")
                    if (!policy.allowThirdPartySideload) append("，禁止自行侧载未知来源软件")
                    if (restrictions.isNotEmpty() || lockedPkgCount > 0 || lockedPermCount > 0) {
                        append("（含 ${restrictions.size} 项🛡️强制系统限制、$lockedPkgCount 条🛡️强制应用管控")
                        if (lockedPermCount > 0) append("及 $lockedPermCount 项强制权限锁定")
                        if (unlockedPkgCount > 0 || recPermCount > 0) {
                            append("；另有 $unlockedPkgCount 条💡组织推荐应用规则（仅参考，不自动生效，可随时自主取消）")
                        }
                        append("）")
                    }
                    append("。")
                }
            )
            val recItemCount = policy.recommendedRestrictions.size + policy.recommendedSystemOptions.size + policy.recommendedExclavePrefs.size + unlockedPkgCount
            if (policy.recommendedDomains.isNotEmpty() || recItemCount > 0 || policy.recommendedExclaveBackupJson.isNotBlank()) {
                add("💡 组织推荐配置（仅参考·不会自动强改本机）：附带 ${policy.recommendedDomains.size} 条推荐分流域名及 $recItemCount 项推荐配置，您可在「安全策略」页自行决定是否启用。")
            }
        }

        val technicalDetails = buildList {
            add("组织名称：${policy.orgName}（策略版本 v${policy.version}）")
            add("管理员公钥指纹：$adminFingerprint")
            add("载荷 SHA-256：${payloadHash.take(24)}...")
            if (resolvedBaseUrl.isNotBlank()) {
                add("随配置下发更新端点：GET $resolvedBaseUrl${PolicyProtocol.GET_POLICY_PATH}（周期 ${policy.syncIntervalMinutes} 分钟）")
                if (policy.reportEndpointEnabled) {
                    add("加密回执端点：POST $resolvedBaseUrl${PolicyProtocol.POST_REPORT_PATH}")
                }
            } else {
                add("网络端点：无（policySyncBaseUrl 为空）")
            }
            val restrictions = policy.effectiveRestrictions()
            if (restrictions.isNotEmpty()) {
                add("系统限制项：${restrictions.joinToString(", ")}")
            }
            if (policy.enforcedSystemOptions.isNotEmpty()) {
                add("系统开关锁：${policy.enforcedSystemOptions.entries.joinToString { "${it.key}=${it.value}" }}")
            }
            if (policy.recommendedRestrictions.isNotEmpty() || policy.recommendedSystemOptions.isNotEmpty() || policy.recommendedExclavePrefs.isNotEmpty() || unlockedPkgCount > 0) {
                add("💡 推荐不锁死项：限制 ${policy.recommendedRestrictions.size} · 系统 ${policy.recommendedSystemOptions.size} · Exclave ${policy.recommendedExclavePrefs.size} · 分包 $unlockedPkgCount 条（含 $recPermCount 项权限）")
            }
            if (lockedPermCount > 0) {
                add("🛡️ 强制应用权限锁定：共 $lockedPermCount 项运行时权限状态由管理员锁死")
            }
            if (policy.packagePolicies.any { it.blockNetworkOnDisableFail && it.lockManagement }) {
                add("禁用失败联网兜底：已对 ${policy.packagePolicies.count { it.blockNetworkOnDisableFail && it.lockManagement }} 个包开启 Exclave UID 自动断网")
            }
            add("Exclave 放行域名 ${policy.allowedDomains.size} 条 · 阻断域名 ${policy.blockedDomains.size} 条 · 推荐域名 ${policy.recommendedDomains.size} 条")
        }

        val escalations = mutableListOf<String>()
        if (!isFirstTrust && currentPolicy != null) {
            val prevBaseUrl = PolicyProtocol.normalizeBaseUrl(currentPolicy.policySyncBaseUrl)
            if (prevBaseUrl.isBlank() && resolvedBaseUrl.isNotBlank()) {
                escalations += "新增了「联网自动更新策略」权限（此前策略不联网，新版内置了远端更新地址）"
            } else if (prevBaseUrl.isNotBlank() && resolvedBaseUrl.isNotBlank() && prevBaseUrl != resolvedBaseUrl) {
                escalations += "变更了联网自动更新策略的服务器地址（需重新确认新的配置源）"
            }
            if (!currentPolicy.reportEndpointEnabled && policy.reportEndpointEnabled && resolvedBaseUrl.isNotBlank()) {
                escalations += "新增了「向管理员回传加密设备状态」权限"
            }
            if (!currentPolicy.allowRemoteWipe && policy.allowRemoteWipe) {
                escalations += "新增了「管理员远程清除设备并解绑」权限"
            }
            if (!currentPolicy.exitWipeSideloaded && policy.exitWipeSideloaded) {
                escalations += "开启了「退出管理时自动卸载非官方商店侧载应用」（不可逆风险提升）"
            }
            if (!currentPolicy.enforceBlockNonWhitelist && policy.enforceBlockNonWhitelist) {
                escalations += "开启了「仅限访问白名单网站」（可能限制大部分日常网站访问）"
            }
            if (!currentPolicy.enforceAlwaysOnVpn && policy.enforceAlwaysOnVpn) {
                escalations += "新增了「强制全程保持加密通道开启」限制"
            }
            if (!currentPolicy.lockSelectedProxyToOrgGroup && policy.lockSelectedProxyToOrgGroup) {
                escalations += "锁定了代理节点只能使用组织线路，不再允许自由切换到个人节点"
            }
            if (currentPolicy.allowThirdPartySideload && !policy.allowThirdPartySideload) {
                escalations += "禁止了第三方/侧载应用安装权限"
            }

            val prevRestrictions = currentPolicy.effectiveRestrictions().toSet()
            val addedRestrictions = policy.effectiveRestrictions().filter { it !in prevRestrictions }
            if (addedRestrictions.isNotEmpty()) {
                escalations += "新增了 ${addedRestrictions.size} 项系统功能锁定"
            }

            val addedStricterSysOpts = policy.enforcedSystemOptions.filter { (key, valBool) ->
                val prevVal = currentPolicy.enforcedSystemOptions[key]
                prevVal == null || (!prevVal && valBool)
            }
            if (addedStricterSysOpts.isNotEmpty()) {
                escalations += "新增或收紧了 ${addedStricterSysOpts.size} 项系统安全开关锁定"
            }

            val prevBlockedPkgs = currentPolicy.blockedPackages.toSet()
            val addedBlockedPkgs = policy.blockedPackages.filter { it !in prevBlockedPkgs }
            if (addedBlockedPkgs.isNotEmpty()) {
                escalations += "新增禁止安装的软件清单（${addedBlockedPkgs.size} 个）"
            }

            val prevLockedByPkg = linkedMapOf<String, MutableMap<String, Any?>>()
            val prevLockedPermsByPkg = linkedMapOf<String, MutableMap<String, Int>>()
            currentPolicy.packagePolicies.filter { it.lockManagement }.forEach { prev ->
                val pkg = prev.packageName.trim()
                if (pkg.isEmpty()) return@forEach
                val flags = prevLockedByPkg.getOrPut(pkg) { mutableMapOf() }
                if (prev.hide == true) flags["hide"] = true
                if (prev.suspend == true) flags["suspend"] = true
                if (prev.blockUninstall == true) flags["blockUninstall"] = true
                if (prev.blockInstall) flags["blockInstall"] = true
                if (prev.permissionGrants.isNotEmpty()) {
                    val perms = prevLockedPermsByPkg.getOrPut(pkg) { mutableMapOf() }
                    prev.permissionGrants.forEach { (perm, st) ->
                        val cleanPerm = perm.trim()
                        if (cleanPerm.isNotEmpty() && st in 0..2) {
                            perms[cleanPerm] = st
                        }
                    }
                }
            }

            val addedStrictPkgs = policy.packagePolicies.filter { incoming ->
                if (!incoming.lockManagement) return@filter false
                val flags = prevLockedByPkg[incoming.packageName.trim()]
                val newHide = incoming.hide == true && flags?.get("hide") != true
                val newSuspend = incoming.suspend == true && flags?.get("suspend") != true
                val newBlockUninstall = incoming.blockUninstall == true && flags?.get("blockUninstall") != true
                val newBlockInstall = incoming.blockInstall && flags?.get("blockInstall") != true
                newHide || newSuspend || newBlockUninstall || newBlockInstall
            }.map { it.packageName.trim() }.filter { it.isNotEmpty() }.distinct()
            if (addedStrictPkgs.isNotEmpty()) {
                escalations += "对 ${addedStrictPkgs.size} 个应用新增冻结、隐藏或禁止卸载限制"
            }

            val addedPermLockPkgs = policy.packagePolicies.filter { incoming ->
                if (!incoming.lockManagement || incoming.permissionGrants.isEmpty()) return@filter false
                val prevPerms = prevLockedPermsByPkg[incoming.packageName.trim()].orEmpty()
                incoming.permissionGrants.any { (perm, state) ->
                    val cleanPerm = perm.trim()
                    cleanPerm.isNotEmpty() && state in 1..2 && prevPerms[cleanPerm] != state
                }
            }.map { it.packageName.trim() }.filter { it.isNotEmpty() }.distinct()
            if (addedPermLockPkgs.isNotEmpty()) {
                escalations += "对 ${addedPermLockPkgs.size} 个应用新增强制运行时权限锁定（自动授权或拒绝）"
            }
        }

        return PolicyImpactReport(
            envelope = envelope,
            policy = policy,
            payloadHash = payloadHash,
            adminFingerprint = adminFingerprint,
            isFirstTrustEnrollment = isFirstTrust,
            sourceLabel = sourceLabel,
            resolvedBaseUrl = resolvedBaseUrl,
            disclosures = disclosures,
            escalationReasons = escalations,
            technicalDetails = technicalDetails,
        )
    }
}
