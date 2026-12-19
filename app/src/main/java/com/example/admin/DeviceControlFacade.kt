package com.example.admin

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import com.bintianqi.owndroid.OwnDroidInitializer
import com.bintianqi.owndroid.Receiver
import com.bintianqi.owndroid.utils.getPrivilegeStatus
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

enum class RiskLevel {
    CRITICAL,
    HIGH,
    MEDIUM
}

data class TelemetryTarget(
    val packageName: String,
    val vendor: String,
    val label: String,
    val description: String,
    val riskLevel: RiskLevel
)

data class TelemetryStatus(
    val target: TelemetryTarget,
    val isInstalled: Boolean,
    val isSuspended: Boolean,
    val isHidden: Boolean,
    val isDisableFailed: Boolean = false,
    val isNetworkBlocked: Boolean = false,
    val isUninstalledKeepApk: Boolean = false,
    val partitionLabel: String = "",
    val grantedSensitivePermissions: List<String> = emptyList(),
    val deniedSensitivePermissions: List<String> = emptyList(),
)

data class TelemetryNeutralizeOutcome(
    val succeededPackages: Set<String> = emptySet(),
    val failedPackages: Set<String> = emptySet(),
    val networkFallbackPackages: Set<String> = emptySet(),
    val revokedPermissionPackages: Set<String> = emptySet(),
)

data class DevicePrivilegeSnapshot(
    val isDeviceOwner: Boolean = false,
    val isProfileOwner: Boolean = false,
    val isDhizuku: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuGranted: Boolean = false,
    val lastUpdatedMs: Long = 0L,
) {
    val isPrivilegeActive: Boolean get() = isDeviceOwner || isProfileOwner
}

/**
 * Facade in :app that routes all privileged Device Policy operations through
 * OwnDroid's real PrivilegeHelper / OrgBridgeRegistry while enforcing OrgPolicyLockStore locks.
 */
object DeviceControlFacade {

    private val _privilegeState = MutableStateFlow(DevicePrivilegeSnapshot())
    val privilegeState: StateFlow<DevicePrivilegeSnapshot> = _privilegeState.asStateFlow()

    val SENSITIVE_TELEMETRY_PERMISSIONS = listOf(
        android.Manifest.permission.READ_PHONE_STATE,
        android.Manifest.permission.ACCESS_FINE_LOCATION,
        android.Manifest.permission.ACCESS_COARSE_LOCATION,
        android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        android.Manifest.permission.SEND_SMS,
        android.Manifest.permission.READ_SMS,
        android.Manifest.permission.RECEIVE_SMS,
        android.Manifest.permission.READ_CALL_LOG,
        android.Manifest.permission.READ_CONTACTS,
        android.Manifest.permission.RECORD_AUDIO,
        android.Manifest.permission.CAMERA,
        android.Manifest.permission.GET_ACCOUNTS,
    )

    val KNOWN_SURVEILLANCE_TARGETS = listOf(
        TelemetryTarget(
            packageName = "com.mobiletools.systemhelper",
            vendor = "中国联通 / 多厂商国行",
            label = "运营商终端监测助手 (SystemHelper)",
            description = "国行 Xiaomi/OPPO/vivo/三星 等预装运营商运维与网络质量收集组件，采集设备/SIM标识、基站位置及应用流量，建议休眠隐藏或剥权断网",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.xiaomi.registration",
            vendor = "Xiaomi / HyperOS",
            label = "小米电信自注册服务 (registration)",
            description = "国行小米/红米预装中国电信入网自动注册与设备信息回传组件，执行挂起隐藏或断网隔离",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.oplus.olc",
            vendor = "OPPO / OnePlus / realme",
            label = "ColorOS 在线日志诊断守护 (OLC)",
            description = "位于 system_ext 的系统保护级日志收集服务，纯 Shizuku 常遇 USER_RESTRICTED 拒绝卸载，需 Device Owner 隐藏剥权或 Exclave 断网兜底",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.coloros.regservice",
            vendor = "OPPO / ColorOS",
            label = "ColorOS 运营商自注册服务 (RegService)",
            description = "ColorOS / realme UI 预置入网自注册与终端信息上报守护服务，执行冻结与断网管控",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.vivo.devicereg",
            vendor = "vivo / OriginOS",
            label = "vivo 受保护设备自注册模块 (devicereg)",
            description = "OriginOS 系统保护级运营商终端自注册组件，纯 Shell 身份常被拦截，需 Device Owner 治理或 Exclave 断网",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.huawei.regservice",
            vendor = "Huawei / Honor",
            label = "华为移动终端管理遥测 (HwCmccDm)",
            description = "国行华为/荣耀预装中国移动终端管理与状态上报组件 (HwCmccDm.apk)，执行休眠隐藏或剥权断网",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.huawei.android.UEInfoCheck",
            vendor = "Huawei / Honor",
            label = "华为双网终端信息检查 (UEInfoCheck)",
            description = "电信与联通双实现终端信息采集检查组件，涉及设备标识与状态收集，建议冻结并剥夺敏感权限",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.huawei.android.AutoRegSms",
            vendor = "Huawei / Honor",
            label = "华为电信短信自注册 (ChnTelecomAutoReg)",
            description = "中国电信终端短信自动注册上报模块，建议禁用或剥夺短信与手机状态权限",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.miui.systemhelper",
            vendor = "Xiaomi / HyperOS",
            label = "系统辅助与能耗服务 (miui.systemhelper)",
            description = "底层异常唤醒与未认证数据通道组件，存在数据泄露与高耗电隐患，企业合规策略强制挂起",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.miui.analytics",
            vendor = "Xiaomi / HyperOS",
            label = "系统日志与统计分析守护 (analytics)",
            description = "常驻收集应用开启记录与设备画像指标，不符合企业保密安全基线，执行休眠",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.miui.screenrecorder",
            vendor = "Xiaomi / HyperOS",
            label = "系统屏幕录制底层服务 (screenrecorder)",
            description = "防范企业核心协同文档、商业数据或认证凭据遭系统后台调用录制，执行禁用隐藏",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.miui.securityadd",
            vendor = "Xiaomi / HyperOS",
            label = "扩展分析插件 (securityadd)",
            description = "系统安全中心后台行为审查与日志聚合扩展，存在非受控外发隐患，策略性挂起",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.miui.guardprovider",
            vendor = "Xiaomi / HyperOS",
            label = "组件特征扫描服务 (guardprovider)",
            description = "自动提取企业内部应用签名哈希并静默上传，触发企业数据防泄漏阻断策略",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.miui.catcherpatch",
            vendor = "Xiaomi / HyperOS",
            label = "运行环境追踪组件 (catcherpatch)",
            description = "异常捕获与设备指纹上报进程，执行能耗优化休眠",
            riskLevel = RiskLevel.MEDIUM
        ),
        TelemetryTarget(
            packageName = "com.coloros.athena",
            vendor = "OPPO / ColorOS",
            label = "用户行为学习进程 (Athena)",
            description = "ColorOS 常驻行为画像收集与调度服务，不符合企业最小权限原则，执行冻结",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.heytap.mcs",
            vendor = "OPPO / OnePlus",
            label = "外部推送通道中间件 (MCS)",
            description = "防范外部厂商服务常驻截获企业即时通知流与设备唯一标识，执行策略休眠",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.oplus.cosa",
            vendor = "OPPO / ColorOS",
            label = "场景分析引擎 (COSA)",
            description = "网络调度与后台活跃度深度监控组件，实施合规休眠",
            riskLevel = RiskLevel.MEDIUM
        ),
        TelemetryTarget(
            packageName = "com.vivo.daemonService",
            vendor = "vivo / OriginOS",
            label = "后台常驻守护服务 (daemonService)",
            description = "vivo 底层事件采集与非受控网络连接守护进程，依据企业策略挂起",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.vivo.pem",
            vendor = "vivo / OriginOS",
            label = "敏感事件监控器 (PEM)",
            description = "全系统敏感接口访问捕获组件，触发企业隐私数据防泄漏合规隔离",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.huawei.powergenie",
            vendor = "Huawei / HarmonyOS",
            label = "资源管理与行为调节 (PowerGenie)",
            description = "强行干涉企业协同软件保活与网络通信状态，执行策略性挂起",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.miui.systemAdSolution",
            vendor = "Xiaomi / HyperOS",
            label = "系统商业广告引擎 (systemAdSolution)",
            description = "常驻拉取系统广告素材并上报设备广告画像，建议禁用或断网",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.miui.msa.global",
            vendor = "Xiaomi / HyperOS",
            label = "系统广告分发代理 (MSA)",
            description = "MIUI / HyperOS 广告调度守护服务，执行挂起与断网隔离",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.miui.daemon",
            vendor = "Xiaomi / HyperOS",
            label = "系统诊断与遥测守护 (miui.daemon)",
            description = "底层诊断统计常驻组件，收集并定期回传系统运行日志，部分机型禁删可降级断网",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.xiaomi.joyose",
            vendor = "Xiaomi / HyperOS",
            label = "场景与云控同步服务 (Joyose)",
            description = "系统性能云控及应用行为调度插件，存在静默策略下发，建议禁用或阻断联网",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.miui.hybrid",
            vendor = "Xiaomi / HyperOS",
            label = "小米快应用运行平台 (Hybrid)",
            description = "免安装快应用分发框架，存在静默拉起与外链跳转风险，建议挂起或断网",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.miui.bugreport",
            vendor = "Xiaomi / HyperOS",
            label = "系统问题反馈上传 (BugReport)",
            description = "系统错误日志与诊断包外发组件，企业合规基线建议关闭外发联网",
            riskLevel = RiskLevel.MEDIUM
        ),
        TelemetryTarget(
            packageName = "com.heytap.ads",
            vendor = "OPPO / OnePlus / Realme",
            label = "欢太广告聚合服务 (heytap.ads)",
            description = "ColorOS / RealmeUI 商业广告与归因追踪组件，执行策略隔离",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.nearme.statistics.rom",
            vendor = "OPPO / ColorOS",
            label = "系统 ROM 统计遥测 (nearme.statistics)",
            description = "长期静默采集应用使用频率与系统事件，符合禁用及断网兜底基线",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.nearme.instant.platform",
            vendor = "OPPO / ColorOS",
            label = "OPPO 快应用平台 (Instant)",
            description = "免安装应用运行宿主，防范未经审批的小程序绕过安全管控",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.vivo.abe",
            vendor = "vivo / OriginOS",
            label = "应用行为评估引擎 (vivo ABE)",
            description = "常驻行为检测与调度上报守护进程，触发企业隐私合规策略",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.vivo.hybrid",
            vendor = "vivo / OriginOS",
            label = "vivo 快应用引擎 (Hybrid)",
            description = "vivo 免安装快应用服务组件，建议挂起或阻断联网通道",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.huawei.hiview",
            vendor = "Huawei / Honor",
            label = "HiView 系统遥测收集引擎",
            description = "底层运行诊断与遥测采集进程，若系统拒绝隐藏则启用 Exclave UID 断网",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.huawei.bd",
            vendor = "Huawei / Honor",
            label = "华为大数据上报通道 (BD/HiAnalytics)",
            description = "设备运行行为与设备画像遥测上传服务，企业保密场景禁止外连",
            riskLevel = RiskLevel.CRITICAL
        ),
        TelemetryTarget(
            packageName = "com.huawei.fastapp",
            vendor = "Huawei / Honor",
            label = "华为快应用中心 (FastApp)",
            description = "免安装应用运行时框架，存在非受控外部下载与跳转渠道风险",
            riskLevel = RiskLevel.MEDIUM
        ),
        TelemetryTarget(
            packageName = "com.meizu.statsrpk",
            vendor = "Meizu / Flyme",
            label = "Flyme 数据统计分析引擎 (statsrpk)",
            description = "魅族设备行为埋点与诊断数据上报服务，执行休眠或断网隔离",
            riskLevel = RiskLevel.HIGH
        ),
        TelemetryTarget(
            packageName = "com.meizu.advertisement",
            vendor = "Meizu / Flyme",
            label = "Flyme 广告推送服务 (advertisement)",
            description = "Flyme 商业广告物料拉取与归因组件，建议休眠并禁止联网",
            riskLevel = RiskLevel.MEDIUM
        )
    )

    fun adminComponent(context: Context): ComponentName =
        ComponentName(context.packageName, Receiver::class.java.name)

    fun isDeviceOwner(context: Context): Boolean {
        OrgBridgeRegistry.deviceOwnerBridge?.let { return it.isDeviceOwner() }
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        return runCatching { dpm?.isDeviceOwnerApp(context.packageName) == true }.getOrDefault(false)
    }

    fun isProfileOwner(context: Context): Boolean {
        OrgBridgeRegistry.deviceOwnerBridge?.let { return it.isProfileOwner() }
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        return runCatching { dpm?.isProfileOwnerApp(context.packageName) == true }.getOrDefault(false)
    }

    fun isPrivilegeActive(context: Context): Boolean = isDeviceOwner(context) || isProfileOwner(context)

    fun refreshPrivilegeState(context: Context, syncOwnDroid: Boolean = true): DevicePrivilegeSnapshot {
        if (syncOwnDroid) {
            runCatching {
                val c = OwnDroidInitializer.getContainer(context)
                val ph = c.privilegeHelper
                ph.safeDpmCall {
                    c.privilegeState.value = getPrivilegeStatus(dpm, dar, ph.dhizuku)
                }
            }
        }
        val ownStatus = runCatching { OwnDroidInitializer.getContainer(context).privilegeState.value }.getOrNull()
        val isDo = ownStatus?.device == true || isDeviceOwner(context)
        val isPo = ownStatus?.profile == true || isProfileOwner(context)
        val isDhizuku = ownStatus?.dhizuku == true
        val shizukuRunning = runCatching { ShizukuDoActivator.isShizukuRunning() }.getOrDefault(false)
        val shizukuGranted = if (shizukuRunning) {
            runCatching { ShizukuDoActivator.hasPermission() }.getOrDefault(false)
        } else {
            false
        }
        val snapshot = DevicePrivilegeSnapshot(
            isDeviceOwner = isDo,
            isProfileOwner = isPo,
            isDhizuku = isDhizuku,
            shizukuRunning = shizukuRunning,
            shizukuGranted = shizukuGranted,
            lastUpdatedMs = System.currentTimeMillis(),
        )
        _privilegeState.value = snapshot
        return snapshot
    }

    fun refreshOwnDroidPrivilegeState(context: Context) {
        refreshPrivilegeState(context)
    }

    fun setPackagesSuspended(context: Context, packages: List<String>, suspend: Boolean): List<String> {
        if (!isPrivilegeActive(context) || packages.isEmpty()) return packages
        val allowed = packages.filter { pkg ->
            if (OrgPolicyLockStore.isPackageFlagLockedByOrg(pkg, OrgPolicyLockStore.PKG_FLAG_SUSPEND)) {
                OrgPolicyLockStore.getLockedPackagePolicy(pkg)?.suspend == suspend
            } else {
                true
            }
        }
        val blocked = packages.filterNot { it in allowed }
        if (allowed.isEmpty()) return blocked
        var failed: List<String> = allowed
        runCatching {
            val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
            ph.safeDpmCall {
                if (Build.VERSION.SDK_INT >= 24) {
                    failed = dpm.setPackagesSuspended(dar, allowed.toTypedArray(), suspend).toList()
                }
            }
        }
        return (blocked + failed).distinct()
    }

    fun isPackageSuspended(context: Context, packageName: String): Boolean {
        if (!isPrivilegeActive(context) || Build.VERSION.SDK_INT < 24) return false
        return runCatching {
            val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
            ph.dpm.isPackageSuspended(ph.dar, packageName)
        }.getOrDefault(false)
    }

    fun setApplicationHidden(context: Context, packageName: String, hidden: Boolean): Boolean {
        if (!isPrivilegeActive(context)) return false
        if (OrgPolicyLockStore.isPackageFlagLockedByOrg(packageName, OrgPolicyLockStore.PKG_FLAG_HIDE)) {
            val lockedHide = OrgPolicyLockStore.getLockedPackagePolicy(packageName)?.hide
            if (lockedHide != hidden) return false
        }
        var success = false
        runCatching {
            val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
            ph.safeDpmCall {
                success = dpm.setApplicationHidden(dar, packageName, hidden)
            }
        }
        return success
    }

    fun isPackageHidden(context: Context, packageName: String): Boolean {
        if (!isPrivilegeActive(context)) return false
        return runCatching {
            val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
            ph.dpm.isApplicationHidden(ph.dar, packageName)
        }.getOrDefault(false)
    }

    fun setAlwaysOnVpn(context: Context, vpnPackage: String?, lockdown: Boolean): Boolean {
        if (!lockdown && OrgPolicyLockStore.isAlwaysOnVpnLockedByOrg()) {
            return false
        }
        val bridge = OrgBridgeRegistry.deviceOwnerBridge
        if (bridge != null) {
            return bridge.setAlwaysOnVpn(vpnPackage, lockdown).isSuccess
        }
        if (!isPrivilegeActive(context) || Build.VERSION.SDK_INT < 24) return false
        return runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            dpm.setAlwaysOnVpnPackage(adminComponent(context), vpnPackage, lockdown)
            true
        }.getOrDefault(false)
    }

    fun getAlwaysOnVpnPackage(context: Context): String? {
        if (!isPrivilegeActive(context) || Build.VERSION.SDK_INT < 24) return null
        return runCatching {
            val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
            ph.dpm.getAlwaysOnVpnPackage(ph.dar)
        }.getOrNull()
    }

    fun setUserRestriction(context: Context, key: String, enable: Boolean): Boolean {
        if (!enable && OrgPolicyLockStore.isRestrictionLockedByOrg(key)) {
            return false
        }
        val bridge = OrgBridgeRegistry.deviceOwnerBridge
        if (bridge != null) {
            val res = if (enable) bridge.applyOrgRestrictions(listOf(key)) else bridge.clearRestrictions(listOf(key))
            return res.isSuccess
        }
        if (!isPrivilegeActive(context)) return false
        return runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            if (enable) dpm.addUserRestriction(adminComponent(context), key)
            else dpm.clearUserRestriction(adminComponent(context), key)
            true
        }.getOrDefault(false)
    }

    fun hasUserRestriction(context: Context, key: String): Boolean {
        val um = context.getSystemService(Context.USER_SERVICE) as? UserManager ?: return false
        return runCatching { um.hasUserRestriction(key) }.getOrDefault(false)
    }

    fun setCameraDisabled(context: Context, disabled: Boolean): Boolean {
        if (!isPrivilegeActive(context)) return false
        var ok = false
        runCatching {
            val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
            ph.safeDpmCall {
                dpm.setCameraDisabled(dar, disabled)
                ok = true
            }
        }
        return ok
    }

    fun getCameraDisabled(context: Context): Boolean {
        if (!isPrivilegeActive(context)) return false
        return runCatching {
            val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
            ph.dpm.getCameraDisabled(ph.dar)
        }.getOrDefault(false)
    }

    fun setScreenCaptureDisabled(context: Context, disabled: Boolean): Boolean {
        if (!isPrivilegeActive(context)) return false
        var ok = false
        runCatching {
            val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
            ph.safeDpmCall {
                dpm.setScreenCaptureDisabled(dar, disabled)
                ok = true
            }
        }
        return ok
    }

    fun getScreenCaptureDisabled(context: Context): Boolean {
        if (!isPrivilegeActive(context)) return false
        return runCatching {
            val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
            ph.dpm.getScreenCaptureDisabled(ph.dar)
        }.getOrDefault(false)
    }

    private fun getPackageInfoCompat(
        pm: PackageManager,
        packageName: String,
        flags: Int,
    ): android.content.pm.PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, flags)
        }
    }.getOrNull()

    internal fun extractPartitionLabel(sourceDir: String?): String {
        val dir = sourceDir?.trim().orEmpty()
        return when {
            dir.startsWith("/system_ext/") -> "system_ext"
            dir.startsWith("/product/") -> "product"
            dir.startsWith("/vendor/") -> "vendor"
            dir.startsWith("/odm/") -> "odm"
            dir.startsWith("/system/") -> "system"
            dir.startsWith("/apex/") -> "apex"
            dir.startsWith("/data/") -> "data"
            else -> ""
        }
    }

    private fun inspectSensitivePermissions(
        context: Context,
        packageName: String,
        pkgInfo: android.content.pm.PackageInfo?,
    ): Pair<List<String>, List<String>> {
        val requested = pkgInfo?.requestedPermissions ?: return emptyList<String>() to emptyList()
        val reqFlags = pkgInfo.requestedPermissionsFlags
        val sensitiveSet = SENSITIVE_TELEMETRY_PERMISSIONS.toSet()
        val privilegeActive = isPrivilegeActive(context)
        val granted = mutableListOf<String>()
        val denied = mutableListOf<String>()

        for (i in requested.indices) {
            val perm = requested[i] ?: continue
            if (perm !in sensitiveSet) continue
            val flagGranted = reqFlags != null &&
                i < reqFlags.size &&
                (reqFlags[i] and android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
            val dpmState = if (privilegeActive) {
                runCatching {
                    val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
                    ph.dpm.getPermissionGrantState(ph.dar, packageName, perm)
                }.getOrDefault(DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT)
            } else {
                DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
            }
            when (dpmState) {
                DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED -> denied += perm
                DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED -> granted += perm
                else -> if (flagGranted) granted += perm
            }
        }
        return granted.distinct() to denied.distinct()
    }

    fun revokeSensitivePermissions(context: Context, packageName: String): Int {
        if (!isPrivilegeActive(context)) return 0
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty()) return 0
        val pm = context.packageManager
        val pkgInfo = getPackageInfoCompat(pm, cleanPkg, PackageManager.GET_PERMISSIONS)
            ?: getPackageInfoCompat(
                pm,
                cleanPkg,
                PackageManager.GET_PERMISSIONS or
                    PackageManager.MATCH_UNINSTALLED_PACKAGES or
                    PackageManager.MATCH_DISABLED_COMPONENTS,
            )
            ?: return 0
        val sensitiveSet = SENSITIVE_TELEMETRY_PERMISSIONS.toSet()
        val requested = pkgInfo.requestedPermissions?.filter { it in sensitiveSet }.orEmpty().distinct()
        if (requested.isEmpty()) return 0

        var revokedCount = 0
        runCatching {
            val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
            ph.safeDpmCall {
                for (perm in requested) {
                    val lockedState = OrgPolicyLockStore.getLockedPackagePermissionState(cleanPkg, perm)
                    if (lockedState == DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED) continue
                    val ok = runCatching {
                        dpm.setPermissionGrantState(
                            dar,
                            cleanPkg,
                            perm,
                            DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED,
                        )
                    }.getOrDefault(false)
                    if (ok) revokedCount++
                }
            }
        }
        return revokedCount
    }

    fun auditTelemetry(context: Context): List<TelemetryStatus> {
        val pm = context.packageManager
        val lockState = OrgPolicyLockStore.reloadFromDisk()
        val presetSet = KNOWN_SURVEILLANCE_TARGETS.map { it.packageName }.toSet()
        val extraCustomPkgs = (
            lockState.userNetworkBlockedPackages +
                lockState.disableFailedPackages +
                lockState.networkBlockedFallbackPackages
            ).filter { it.isNotBlank() && it !in presetSet }.sorted()

        val allTargets = KNOWN_SURVEILLANCE_TARGETS + extraCustomPkgs.map { pkg ->
            TelemetryTarget(
                packageName = pkg,
                vendor = "自定义 / 策略目标",
                label = "自定义管控 (${pkg.substringAfterLast('.')})",
                description = "用户手动加入防火墙断网或系统禁用失败后自动兜底隔离的应用组件",
                riskLevel = RiskLevel.HIGH,
            )
        }

        val allPkgFlags = PackageManager.GET_PERMISSIONS or
            PackageManager.MATCH_UNINSTALLED_PACKAGES or
            PackageManager.MATCH_DISABLED_COMPONENTS

        return allTargets.map { target ->
            val visiblePkgInfo = getPackageInfoCompat(pm, target.packageName, PackageManager.GET_PERMISSIONS)
            val devicePkgInfo = visiblePkgInfo ?: getPackageInfoCompat(pm, target.packageName, allPkgFlags)
            // Always query DPM hidden state directly: hidden packages are omitted by getPackageInfo(0).
            val isHidden = isPackageHidden(context, target.packageName)
            val isInstalled = (visiblePkgInfo != null) || isHidden
            val isUninstalledKeepApk = (visiblePkgInfo == null) && !isHidden && (devicePkgInfo != null)
            val isSuspended = if (isInstalled) isPackageSuspended(context, target.packageName) else false
            val isFailed = target.packageName in lockState.disableFailedPackages && !(isSuspended || isHidden)
            val isNetBlocked = OrgPolicyLockStore.isPackageNetworkBlocked(target.packageName, lockState)
            val partition = extractPartitionLabel(devicePkgInfo?.applicationInfo?.sourceDir)
            val (grantedPerms, deniedPerms) = if (devicePkgInfo != null) {
                inspectSensitivePermissions(context, target.packageName, devicePkgInfo)
            } else {
                emptyList<String>() to emptyList()
            }

            TelemetryStatus(
                target = target,
                isInstalled = isInstalled,
                isSuspended = isSuspended,
                isHidden = isHidden,
                isDisableFailed = isFailed,
                isNetworkBlocked = isNetBlocked,
                isUninstalledKeepApk = isUninstalledKeepApk,
                partitionLabel = partition,
                grantedSensitivePermissions = grantedPerms,
                deniedSensitivePermissions = deniedPerms,
            )
        }
    }

    private fun setDpmMeteredData(context: Context, packageName: String, disabled: Boolean) {
        if (!isPrivilegeActive(context) || Build.VERSION.SDK_INT < 28) return
        runCatching {
            val ph = OwnDroidInitializer.getContainer(context).privilegeHelper
            ph.safeDpmCall {
                val cur = dpm.getMeteredDataDisabledPackages(dar).toMutableList()
                if (disabled) {
                    if (packageName !in cur) cur += packageName
                } else {
                    cur.remove(packageName)
                }
                dpm.setMeteredDataDisabledPackages(dar, cur)
            }
        }
    }

    suspend fun neutralizePackages(
        context: Context,
        packages: List<String>,
        blockNetworkOnFail: Boolean = true,
    ): TelemetryNeutralizeOutcome = withContext(Dispatchers.IO) {
        val cleanPkgs = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanPkgs.isEmpty()) return@withContext TelemetryNeutralizeOutcome()

        val failedSuspendSet = if (isPrivilegeActive(context)) {
            setPackagesSuspended(context, cleanPkgs, true).toSet()
        } else {
            cleanPkgs.toSet()
        }

        val failedHideSet = mutableSetOf<String>()
        for (pkg in cleanPkgs) {
            val hidden = if (isPrivilegeActive(context)) {
                setApplicationHidden(context, pkg, true)
            } else {
                false
            }
            if (!hidden) failedHideSet += pkg
        }

        val succeeded = mutableSetOf<String>()
        val failed = mutableSetOf<String>()
        val fallback = mutableSetOf<String>()
        val revokedPerms = mutableSetOf<String>()

        for (pkg in cleanPkgs) {
            if (isPrivilegeActive(context) && revokeSensitivePermissions(context, pkg) > 0) {
                revokedPerms += pkg
            }
            val bothFailed = (pkg in failedSuspendSet) && (pkg in failedHideSet)
            if (bothFailed) {
                failed += pkg
                if (blockNetworkOnFail) {
                    fallback += pkg
                    setDpmMeteredData(context, pkg, true)
                }
            } else {
                succeeded += pkg
            }
        }

        OrgPolicyLockStore.recordDisableOutcome(
            failedPackages = failed,
            fallbackNetworkBlockPackages = fallback,
            clearedSuccessPackages = succeeded,
        )
        if (fallback.isNotEmpty() || succeeded.isNotEmpty()) {
            OrgBridgeRegistry.exclaveBridge?.syncNetworkBlockRules()
        }
        TelemetryNeutralizeOutcome(
            succeededPackages = succeeded,
            failedPackages = failed,
            networkFallbackPackages = fallback,
            revokedPermissionPackages = revokedPerms,
        )
    }

    suspend fun neutralizeAll(
        context: Context,
        targets: List<TelemetryStatus>,
        blockNetworkOnFail: Boolean = true,
    ): TelemetryNeutralizeOutcome {
        val installedPackages = targets.filter { it.isInstalled }.map { it.target.packageName }
        return neutralizePackages(context, installedPackages, blockNetworkOnFail)
    }

    suspend fun neutralizePackage(
        context: Context,
        packageName: String,
        blockNetworkOnFail: Boolean = true,
    ): TelemetryNeutralizeOutcome = neutralizePackages(context, listOf(packageName), blockNetworkOnFail)

    suspend fun setPackageNetworkBlocked(
        context: Context,
        packageName: String,
        blocked: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val clean = packageName.trim()
        if (clean.isEmpty()) return@withContext false
        val state = OrgPolicyLockStore.reloadFromDisk()
        if (!blocked) {
            val lockedFallback = OrgPolicyLockStore.getEffectiveLockedFallbackNetworkBlockPackages(state)
            val policy = state.lockedPackagePolicies[clean]
            val lockedRouteBlock = state.activePolicyId.isNotBlank() &&
                policy?.lockManagement != false &&
                policy?.trafficMode == com.workguard.orgpolicy.OrgAppTrafficMode.ROUTE_BLOCK
            if (clean in lockedFallback || lockedRouteBlock) {
                return@withContext false
            }
            if (clean in state.networkBlockedFallbackPackages) {
                OrgPolicyLockStore.recordDisableOutcome(
                    failedPackages = emptySet(),
                    fallbackNetworkBlockPackages = emptySet(),
                    clearedSuccessPackages = setOf(clean),
                )
            }
        }
        OrgPolicyLockStore.setUserNetworkBlockedPackage(clean, blocked)
        if (!OrgPolicyLockStore.isPackageFlagLockedByOrg(clean, OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA)) {
            setDpmMeteredData(context, clean, blocked)
        }
        OrgBridgeRegistry.exclaveBridge?.syncNetworkBlockRules()
        true
    }

    suspend fun restoreTarget(context: Context, packageName: String): Boolean {
        if (OrgPolicyLockStore.isPackageFlagLockedByOrg(packageName, OrgPolicyLockStore.PKG_FLAG_SUSPEND) ||
            OrgPolicyLockStore.isPackageFlagLockedByOrg(packageName, OrgPolicyLockStore.PKG_FLAG_HIDE)
        ) {
            return false
        }
        setPackagesSuspended(context, listOf(packageName), false)
        val unhidden = setApplicationHidden(context, packageName, false)
        val state = OrgPolicyLockStore.reloadFromDisk()
        if (packageName in state.disableFailedPackages || packageName in state.networkBlockedFallbackPackages) {
            OrgPolicyLockStore.recordDisableOutcome(
                failedPackages = emptySet(),
                fallbackNetworkBlockPackages = emptySet(),
                clearedSuccessPackages = setOf(packageName),
            )
            OrgBridgeRegistry.exclaveBridge?.syncNetworkBlockRules()
        }
        return unhidden
    }
}
