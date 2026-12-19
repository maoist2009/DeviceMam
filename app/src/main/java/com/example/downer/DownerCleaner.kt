package com.example.downer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import android.util.Log
import com.example.MainActivity
import com.example.admin.DeviceControlFacade
import com.example.keepalive.KeepAliveGuardian
import com.example.policy.DeviceIdentityManager
import com.example.policy.PolicyRepository
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgLockState
import com.workguard.orgpolicy.OrgPackagePolicy
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class AuditApp(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val installerPackage: String?,
    val isSideloaded: Boolean
)

data class WipeResult(
    val totalTargetCount: Int,
    val uninstalledCount: Int,
    val failedCount: Int,
    val deviceOwnerCleared: Boolean,
    val deviceOwnerPreserved: Boolean = false,
    val summaryMessage: String
)

object DownerCleaner {

    private const val TAG = "WorkGuard_Downer"

    private val RESTRICTIVE_TRUE_SYSTEM_OPTION_KEYS = setOf(
        "sys_camera_disabled",
        "sys_screen_capture_disabled",
        "sys_status_bar_disabled",
        "sys_auto_time_required",
        "sys_master_volume_muted",
        "sys_bt_contact_sharing_disabled",
        "sys_common_criteria_mode",
        "sys_stay_on_while_plugged_in",
    )

    val OFFICIAL_STORE_PACKAGE_NAMES = setOf(
        "com.android.vending",          // Google Play Store
        "com.xiaomi.market",            // Xiaomi GetApps
        "com.oppo.market",              // OPPO Software Store
        "com.heytap.market",            // Heytap Store
        "com.bbk.appstore",             // vivo App Store
        "com.huawei.appmarket",         // Huawei AppGallery
        "com.meizu.mstore",             // Meizu App Store
        "com.sec.android.app.samsungapps" // Samsung Galaxy Store
    )

    fun auditApps(context: Context): List<AuditApp> {
        val pm = context.packageManager
        val installed = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        val trackedSideloaded = OrgPolicyLockStore.getSideloadedPackages()
        val result = mutableListOf<AuditApp>()

        for (appInfo in installed) {
            if ((appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
            if (appInfo.packageName == context.packageName) continue

            val installerName: String? = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val sourceInfo = pm.getInstallSourceInfo(appInfo.packageName)
                    sourceInfo.installingPackageName ?: sourceInfo.initiatingPackageName
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstallerPackageName(appInfo.packageName)
                }
            }.getOrNull()

            val installedByUs = appInfo.packageName in trackedSideloaded || installerName == context.packageName
            val isSideloaded = installedByUs || installerName == null || !OFFICIAL_STORE_PACKAGE_NAMES.contains(installerName)

            val appName = pm.getApplicationLabel(appInfo).toString()
            val versionName = runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    pm.getPackageInfo(appInfo.packageName, PackageManager.PackageInfoFlags.of(0)).versionName
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(appInfo.packageName, 0).versionName
                } ?: "1.0"
            }.getOrDefault("未知")

            result.add(
                AuditApp(
                    packageName = appInfo.packageName,
                    appName = appName,
                    versionName = versionName,
                    installerPackage = when {
                        appInfo.packageName in trackedSideloaded -> "WorkGuard / InstallerX 侧载记录"
                        installerName != null -> installerName
                        else -> "直接侧载 / 浏览器 / ADB"
                    },
                    isSideloaded = isSideloaded
                )
            )
        }
        return result
    }

    fun hasActiveOrgPolicy(lock: OrgLockState = OrgPolicyLockStore.reloadFromDisk()): Boolean {
        return lock.activePolicyId.isNotBlank()
    }

    /**
     * Only wipe sideloaded applications on Downer exit when the device has actually accepted
     * an organization policy (`activePolicyId` non-blank) AND that policy mandates `exitWipeSideloaded`.
     * When no org policy was accepted (or policy sets `exitWipeSideloaded = false`), Downer directly
     * stops org management without uninstalling any personal or sideloaded apps.
     */
    fun shouldWipeSideloadedOnExit(lock: OrgLockState = OrgPolicyLockStore.reloadFromDisk()): Boolean {
        return hasActiveOrgPolicy(lock) && lock.exitWipeSideloaded
    }

    /**
     * Executes the Downer voluntary exit, stop-management (keeping DO/DA), or targeted remote wipe protocol:
     * 1. Stops KeepAlive service/work and Exclave org VPN routing/group & releases Always-On VPN.
     * 2. If effective wipe flag is true, ALWAYS silently uninstalls non-store / InstallerX sideloaded apps
     *    even when [keepDeviceOwner] is true ("脱离管理也要被强制清除，只是省去再激活 DO").
     * 3. Releases OwnDroid DO protected packages, org package restrictions/suspensions, user restrictions,
     *    and restrictive system options so the device exits cleanly out of org control.
     * 4. Clears OrgPolicyLockStore & PolicyRepository state, rotates local device identity,
     *    and either relinquishes Device Owner or preserves DO/DA activation when [keepDeviceOwner] is true.
     */
    suspend fun executeCleanExit(
        context: Context,
        forceWipeSideloadedOverride: Boolean? = null,
        keepDeviceOwner: Boolean = false,
        exitReason: String? = null,
        onProgress: (current: Int, total: Int, currentPkg: String) -> Unit
    ): WipeResult = withContext(Dispatchers.IO) {
        val lock = OrgPolicyLockStore.reloadFromDisk()
        val doBridge = OrgBridgeRegistry.deviceOwnerBridge
        val exclaveBridge = OrgBridgeRegistry.exclaveBridge

        val hasOrgPolicy = hasActiveOrgPolicy(lock)
        val shouldWipe = forceWipeSideloadedOverride ?: shouldWipeSideloadedOnExit(lock)
        val targets = if (shouldWipe) auditApps(context).filter { it.isSideloaded } else emptyList()
        val total = targets.size
        var uninstalled = 0
        var failed = 0

        Log.i(
            TAG,
            "Starting Downer exit (hasOrgPolicy=$hasOrgPolicy, shouldWipe=$shouldWipe, keepDeviceOwner=$keepDeviceOwner, targets=$total, reason=$exitReason)"
        )

        // 1. Stop Keep-Alive, release Always-On VPN, clean Exclave org subscription/rules & stop tunnel
        KeepAliveGuardian.stopKeepAlive(context)
        doBridge?.setAlwaysOnVpn(null, false)
        exclaveBridge?.clearOrgManagedRoutingAndStop()

        // 2. Process silent uninstallation via Device Owner PackageInstaller bridge (mandatory whenever wipe applies)
        if (shouldWipe && targets.isNotEmpty()) {
            val packageInstaller = context.packageManager.packageInstaller
            for ((index, app) in targets.withIndex()) {
                onProgress(index + 1, total, app.appName)
                try {
                    DeviceControlFacade.setApplicationHidden(context, app.packageName, true)
                    val silentRes = doBridge?.silentUninstallPackage(context, app.packageName)
                    if (silentRes?.isSuccess == true) {
                        uninstalled++
                    } else {
                        val intent = Intent(context, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                        } else {
                            PendingIntent.FLAG_UPDATE_CURRENT
                        }
                        val pendingIntent = PendingIntent.getActivity(context, index, intent, flags)
                        packageInstaller.uninstall(app.packageName, pendingIntent.intentSender)
                        uninstalled++
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to uninstall package: ${app.packageName}", e)
                    failed++
                }
                delay(150)
            }
        } else {
            onProgress(
                1,
                1,
                if (keepDeviceOwner) "停止企业管控并保留 Device Owner/DA 权限" else "免卸载直接释放托管权限",
            )
        }

        // 3. Release DO protected packages, org-managed package locks/suspends, user restrictions, & restrictive system options
        val allManagedPackages = (
            lock.lockedProtectedPackages +
                lock.lockedPackagePolicies.keys +
                lock.lockedDisabledPackages +
                lock.networkBlockedFallbackPackages +
                context.packageName
            ).filter { it.isNotBlank() }.distinct()
        doBridge?.releaseProtectedPackages(allManagedPackages)

        val restorePackagePolicies = (
            lock.lockedPackagePolicies.keys +
                lock.lockedDisabledPackages +
                lock.networkBlockedFallbackPackages
            )
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != context.packageName }
            .distinct()
            .map { pkg ->
                val resetPerms = lock.lockedPackagePolicies[pkg]
                    ?.permissionGrants
                    ?.keys
                    ?.associateWith { OrgPolicyLockStore.PERMISSION_GRANT_STATE_DEFAULT }
                    .orEmpty()
                OrgPackagePolicy(
                    packageName = pkg,
                    suspend = false,
                    hide = false,
                    blockUninstall = false,
                    disableUserControl = false,
                    disableMeteredData = false,
                    keepAfterUninstall = false,
                    blockInstall = false,
                    protectKeepAlive = false,
                    lockManagement = false,
                    permissionGrants = resetPerms,
                )
            }
        if (restorePackagePolicies.isNotEmpty()) {
            doBridge?.applyPackagePoliciesDetailed(restorePackagePolicies)
        }

        val restrictionsToClear = (lock.lockedRestrictions + setOf(
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
            UserManager.DISALLOW_INSTALL_APPS
        )).toList()
        doBridge?.clearRestrictions(restrictionsToClear)

        val sysResetMap = buildMap {
            lock.lockedSystemOptions.forEach { (key, value) ->
                if (value && key in RESTRICTIVE_TRUE_SYSTEM_OPTION_KEYS) {
                    put(key, false)
                } else if (key == "sys_usb_signal_enabled" && !value) {
                    put(key, true)
                }
            }
        }
        if (sysResetMap.isNotEmpty()) {
            doBridge?.applySystemOptions(sysResetMap)
        }

        // 4. Clear OrgPolicyLockStore & persisted policy, rotate device keypair, then either release or preserve DO
        OrgPolicyLockStore.clearAllOrgLocksForDowner()
        PolicyRepository.clearPersistedPolicyOnExit(context, recordReason = exitReason)
        DeviceIdentityManager.rotateIdentity(context, forceOnExit = true)
        delay(300)

        var doCleared = false
        var doPreserved = false
        if (keepDeviceOwner) {
            DeviceControlFacade.refreshOwnDroidPrivilegeState(context)
            doPreserved = DeviceControlFacade.isPrivilegeActive(context)
        } else {
            doCleared = doBridge?.clearDeviceOwner()?.isSuccess == true &&
                !DeviceControlFacade.isPrivilegeActive(context)
            DeviceControlFacade.refreshOwnDroidPrivilegeState(context)
        }

        val statusTail = when {
            keepDeviceOwner && doPreserved -> "已停止企业管控并保留 Device Owner / DA 激活权限（免重新激活 DO）"
            keepDeviceOwner -> "已停止企业管控（当前未处于 Device Owner 状态）"
            doCleared -> "已安全释放"
            else -> "尚未完全释放，请在系统设置中核验"
        }
        val prefix = if (!exitReason.isNullOrBlank()) "[$exitReason] " else ""
        val summary = when {
            keepDeviceOwner && shouldWipe ->
                "${prefix}已强制清算卸载 $uninstalled 个侧载应用并清理组织网关/策略锁；$statusTail"
            keepDeviceOwner ->
                "${prefix}已按策略免卸载清除组织网关/策略锁与限制（保留全部应用）；$statusTail"
            !hasOrgPolicy && forceWipeSideloadedOverride == null ->
                "${prefix}未接受组织管控：已跳过应用卸载并保留全部已安装应用，Device Owner 托管权限$statusTail"
            !shouldWipe ->
                "${prefix}已按策略免卸载解除企业托管（保留全部已安装应用与个人数据），Device Owner 托管权限$statusTail"
            else ->
                "${prefix}企业设备解绑已完成：已审计并清算 $uninstalled 个侧载应用与组织订阅网关，Device Owner 托管权限$statusTail"
        }

        WipeResult(
            totalTargetCount = total,
            uninstalledCount = uninstalled,
            failedCount = failed,
            deviceOwnerCleared = doCleared,
            deviceOwnerPreserved = doPreserved,
            summaryMessage = summary
        )
    }
}
