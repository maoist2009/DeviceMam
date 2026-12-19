package com.bintianqi.owndroid

import android.accounts.AccountManager
import android.app.Application
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.ServiceConnection
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import com.bintianqi.owndroid.feature.system.globalSettings
import com.bintianqi.owndroid.feature.system.secureSettings
import com.bintianqi.owndroid.feature.user_restriction.UserRestrictionCategory
import com.bintianqi.owndroid.feature.user_restriction.UserRestrictionsRepository
import com.bintianqi.owndroid.feature.users.UserOperationType
import com.bintianqi.owndroid.utils.MyAdminComponent
import com.bintianqi.owndroid.utils.MyRootService
import com.bintianqi.owndroid.utils.doUserOperationWithContext
import com.bintianqi.owndroid.utils.getPackageInstaller
import com.bintianqi.owndroid.utils.getPrivilegeStatus
import com.bintianqi.owndroid.utils.handlePrivilegeChange
import com.rosan.dhizuku.api.Dhizuku
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener
import com.topjohnwu.superuser.ipc.RootService
import com.workguard.orgpolicy.ActivationEnvSummary
import com.workguard.orgpolicy.BridgeActionResult
import com.workguard.orgpolicy.DeviceOwnerControllerBridge
import com.workguard.orgpolicy.ManagedUserSummary
import com.workguard.orgpolicy.OrgConfigItem
import com.workguard.orgpolicy.OrgConfigValueType
import com.workguard.orgpolicy.OrgPackagePolicy
import com.workguard.orgpolicy.PackagePolicyApplyReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.InputStream
import kotlin.coroutines.resume

class OwnDroidBridgeImpl(
    private val app: Application,
    private val container: AppContainer,
) : DeviceOwnerControllerBridge {

    private val ph get() = container.privilegeHelper

    override fun isDeviceOwner(): Boolean = runCatching {
        ph.dpm.isDeviceOwnerApp(ph.dar.packageName)
    }.getOrDefault(false)

    override fun isProfileOwner(): Boolean = runCatching {
        ph.dpm.isProfileOwnerApp(ph.dar.packageName)
    }.getOrDefault(false)

    override fun isPrivilegeActive(): Boolean = isDeviceOwner() || isProfileOwner()

    override fun applyOrgRestrictions(restrictions: List<String>): Result<Int> = runCatching {
        if (Build.VERSION.SDK_INT < 24) return@runCatching 0
        var applied = 0
        ph.safeDpmCall {
            for (r in restrictions) {
                if (r.isNotBlank()) {
                    dpm.addUserRestriction(dar, r)
                    applied++
                }
            }
        }
        applied
    }

    override fun clearRestrictions(restrictions: List<String>): Result<Int> = runCatching {
        if (Build.VERSION.SDK_INT < 24) return@runCatching 0
        var cleared = 0
        ph.safeDpmCall {
            for (r in restrictions) {
                if (r.isNotBlank()) {
                    runCatching { dpm.clearUserRestriction(dar, r); cleared++ }
                }
            }
        }
        cleared
    }

    override fun applyProtectedPackagesKeepAlive(packages: List<String>): Result<Unit> = runCatching {
        val clean = packages.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return@runCatching
        ph.safeDpmCall {
            for (pkg in clean) {
                runCatching { dpm.setUninstallBlocked(dar, pkg, true) }
            }
            if (Build.VERSION.SDK_INT >= 30) {
                val existing = runCatching { dpm.getUserControlDisabledPackages(dar) }.getOrDefault(emptyList())
                val merged = (existing + clean).distinct()
                dpm.setUserControlDisabledPackages(dar, merged)
            }
        }
    }

    override fun releaseProtectedPackages(packages: List<String>): Result<Unit> = runCatching {
        val toRelease = packages.filter { it.isNotBlank() }.toSet()
        ph.safeDpmCall {
            if (Build.VERSION.SDK_INT >= 30) {
                val existing = runCatching { dpm.getUserControlDisabledPackages(dar) }.getOrDefault(emptyList())
                dpm.setUserControlDisabledPackages(dar, existing.filterNot { it in toRelease })
            }
            for (pkg in toRelease) {
                runCatching { dpm.setUninstallBlocked(dar, pkg, false) }
            }
        }
    }

    override fun applyPackagePolicies(policies: List<OrgPackagePolicy>): Result<Int> =
        applyPackagePoliciesDetailed(policies).map { it.appliedCount }

    override fun applyPackagePoliciesDetailed(policies: List<OrgPackagePolicy>): Result<PackagePolicyApplyReport> = runCatching {
        if (!isPrivilegeActive() || policies.isEmpty()) return@runCatching PackagePolicyApplyReport()
        var applied = 0
        val succeeded = linkedSetOf<String>()
        val failedSuspend = linkedSetOf<String>()
        val failedHide = linkedSetOf<String>()
        val networkFallback = linkedSetOf<String>()

        ph.safeDpmCall {
            val ucdCurrent = if (Build.VERSION.SDK_INT >= 30) {
                runCatching { dpm.getUserControlDisabledPackages(dar).toMutableSet() }.getOrElse { mutableSetOf() }
            } else mutableSetOf()
            var ucdChanged = false

            // Temporarily clear userControlDisabled for packages that are about to be hidden, per AOSP requirement
            val pendingHide = policies.filter { it.hide == true }.map { it.packageName }.toSet()
            if (Build.VERSION.SDK_INT >= 30 && pendingHide.any { it in ucdCurrent }) {
                runCatching {
                    dpm.setUserControlDisabledPackages(dar, ucdCurrent.filterNot { it in pendingHide })
                }
            }

            val mddCurrent = if (Build.VERSION.SDK_INT >= 28) {
                runCatching { dpm.getMeteredDataDisabledPackages(dar).toMutableSet() }.getOrElse { mutableSetOf() }
            } else mutableSetOf()
            var mddChanged = false

            val kuCurrent = if (Build.VERSION.SDK_INT >= 28 && isDeviceOwner()) {
                runCatching { (dpm.getKeepUninstalledPackages(dar) ?: emptyList()).toMutableSet() }.getOrElse { mutableSetOf() }
            } else mutableSetOf()
            var kuChanged = false

            for (p in policies) {
                val pkg = p.packageName.trim()
                if (pkg.isEmpty()) continue
                var pkgTouched = false
                var hideFailed = false
                var suspendFailed = false

                p.hide?.let { hide ->
                    val hiddenOk = runCatching {
                        if (hide) dpm.setApplicationHidden(dar, pkg, false)
                        dpm.setApplicationHidden(dar, pkg, hide)
                    }.getOrDefault(false)
                    if (hiddenOk) {
                        pkgTouched = true
                    } else if (hide) {
                        val actuallyHidden = runCatching { dpm.isApplicationHidden(dar, pkg) }.getOrDefault(false)
                        if (!actuallyHidden) {
                            failedHide += pkg
                            hideFailed = true
                        } else {
                            pkgTouched = true
                        }
                    }
                }
                p.suspend?.let { susp ->
                    if (Build.VERSION.SDK_INT >= 24) {
                        val notSuspended = runCatching {
                            dpm.setPackagesSuspended(dar, arrayOf(pkg), susp).toSet()
                        }.getOrDefault(setOf(pkg))
                        if (pkg in notSuspended) {
                            if (susp) {
                                val actuallySuspended = runCatching { dpm.isPackageSuspended(dar, pkg) }.getOrDefault(false)
                                if (!actuallySuspended) {
                                    failedSuspend += pkg
                                    suspendFailed = true
                                } else {
                                    pkgTouched = true
                                }
                            }
                        } else {
                            pkgTouched = true
                        }
                    } else if (susp) {
                        failedSuspend += pkg
                        suspendFailed = true
                    }
                }

                if ((hideFailed || suspendFailed) && p.blockNetworkOnDisableFail) {
                    networkFallback += pkg
                    if (Build.VERSION.SDK_INT >= 28 && mddCurrent.add(pkg)) {
                        mddChanged = true
                    }
                    pkgTouched = true
                } else if (!hideFailed && !suspendFailed && (p.suspend != null || p.hide != null)) {
                    succeeded += pkg
                }

                val wantUninstallBlock = p.blockUninstall ?: if (p.protectKeepAlive) true else null
                wantUninstallBlock?.let { ub ->
                    runCatching {
                        dpm.setUninstallBlocked(dar, pkg, ub)
                        pkgTouched = true
                    }
                }
                if (Build.VERSION.SDK_INT >= 30) {
                    val wantUcd = p.disableUserControl ?: if (p.protectKeepAlive) true else null
                    if (wantUcd == true) {
                        if (ucdCurrent.add(pkg)) ucdChanged = true
                        pkgTouched = true
                    } else if (wantUcd == false) {
                        if (ucdCurrent.remove(pkg)) ucdChanged = true
                        pkgTouched = true
                    }
                }
                if (Build.VERSION.SDK_INT >= 28) {
                    when (p.disableMeteredData) {
                        true -> {
                            if (mddCurrent.add(pkg)) mddChanged = true
                            pkgTouched = true
                        }
                        false -> {
                            if (pkg !in networkFallback && mddCurrent.remove(pkg)) mddChanged = true
                            pkgTouched = true
                        }
                        null -> {}
                    }
                    if (isDeviceOwner()) {
                        when (p.keepAfterUninstall) {
                            true -> {
                                if (kuCurrent.add(pkg)) kuChanged = true
                                pkgTouched = true
                            }
                            false -> {
                                if (kuCurrent.remove(pkg)) kuChanged = true
                                pkgTouched = true
                            }
                            null -> {}
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= 23) {
                    for ((permName, targetGrantState) in p.permissionGrants) {
                        val cleanPerm = permName.trim()
                        if (cleanPerm.isEmpty() || targetGrantState !in 0..2) continue
                        val permOk = runCatching {
                            dpm.setPermissionGrantState(dar, pkg, cleanPerm, targetGrantState)
                        }.getOrDefault(false)
                        if (permOk) pkgTouched = true
                    }
                }
                if (pkgTouched) applied++
            }

            if (Build.VERSION.SDK_INT >= 30 && (ucdChanged || pendingHide.isNotEmpty())) {
                runCatching { dpm.setUserControlDisabledPackages(dar, ucdCurrent.toList()) }
            }
            if (Build.VERSION.SDK_INT >= 28 && mddChanged) {
                runCatching { dpm.setMeteredDataDisabledPackages(dar, mddCurrent.toList()) }
            }
            if (Build.VERSION.SDK_INT >= 28 && isDeviceOwner() && kuChanged) {
                runCatching { dpm.setKeepUninstalledPackages(dar, kuCurrent.toList()) }
            }
        }
        PackagePolicyApplyReport(
            appliedCount = applied,
            succeededPackages = succeeded,
            failedSuspendPackages = failedSuspend,
            failedHidePackages = failedHide,
            networkFallbackAppliedPackages = networkFallback,
        )
    }

    override fun setAlwaysOnVpn(vpnPackage: String?, lockdown: Boolean): Result<Unit> = runCatching {
        if (Build.VERSION.SDK_INT < 24) error("API 24+ required")
        ph.safeDpmCall {
            dpm.setAlwaysOnVpnPackage(dar, vpnPackage, lockdown)
        }
    }

    override fun openDeviceOwnerInstallSession(
        context: Context,
        packageNameHint: String?,
        totalSizeBytes: Long,
        isSplitOrUpdate: Boolean,
    ): Result<Int> = runCatching {
        val installer = context.getPackageInstaller(ph.dhizuku)
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (!packageNameHint.isNullOrBlank()) {
            params.setAppPackageName(packageNameHint)
        }
        if (totalSizeBytes > 0L) {
            params.setSize(totalSizeBytes)
        }
        if (Build.VERSION.SDK_INT >= 28) {
            params.setInstallReason(PackageManager.INSTALL_REASON_POLICY)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        installer.createSession(params)
    }

    override fun writeSessionEntry(
        sessionId: Int,
        entryName: String,
        inputStreamProvider: () -> InputStream,
    ): Result<Unit> = runCatching {
        val installer = app.getPackageInstaller(ph.dhizuku)
        installer.openSession(sessionId).use { session ->
            session.openWrite(entryName, 0, -1).use { out ->
                inputStreamProvider().use { input ->
                    input.copyTo(out)
                }
                session.fsync(out)
            }
        }
    }

    override fun commitInstallSession(
        context: Context,
        sessionId: Int,
        statusReceiver: IntentSender,
    ): Result<Unit> = runCatching {
        val installer = context.getPackageInstaller(ph.dhizuku)
        installer.openSession(sessionId).use { session ->
            session.commit(statusReceiver)
        }
    }

    override fun abandonInstallSession(sessionId: Int) {
        runCatching {
            app.getPackageInstaller(ph.dhizuku).abandonSession(sessionId)
        }
    }

    override fun silentUninstallPackage(context: Context, packageName: String): Result<Unit> = runCatching {
        val installer = context.getPackageInstaller(ph.dhizuku)
        val intent = Intent("com.workguard.action.SILENT_UNINSTALL").setPackage(context.packageName)
        val flags = if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent.FLAG_ALLOW_UNSAFE_IMPLICIT_INTENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_MUTABLE
        }
        val sender = PendingIntent.getBroadcast(context, packageName.hashCode(), intent, flags).intentSender
        installer.uninstall(packageName, sender)
    }

    override fun clearDeviceOwner(): Result<Unit> = runCatching {
        if (container.privilegeState.value.dhizuku) {
            container.settingsRepo.update { it.privilege.dhizuku = false }
            ph.dhizuku = false
            return@runCatching
        }
        if (ph.myDpm.isDeviceOwnerApp(app.packageName)) {
            if (Build.VERSION.SDK_INT >= 24) {
                runCatching { ph.myDpm.setAlwaysOnVpnPackage(ph.myDar, null, false) }
            }
            @Suppress("DEPRECATION")
            ph.myDpm.clearDeviceOwnerApp(app.packageName)
        } else if (Build.VERSION.SDK_INT >= 24 && ph.myDpm.isProfileOwnerApp(app.packageName)) {
            @Suppress("DEPRECATION")
            ph.myDpm.clearProfileOwner(MyAdminComponent)
        }
    }

    override fun enumerateConfigCatalog(): List<OrgConfigItem> = buildList {
        val privilegeActive = isPrivilegeActive()
        val currentRestrictions = if (privilegeActive && Build.VERSION.SDK_INT >= 24) {
            runCatching { ph.dpm.getUserRestrictions(ph.dar) }.getOrNull() ?: Bundle()
        } else {
            Bundle()
        }

        // 1. Dynamically enumerate all OwnDroid UserRestrictions across categories
        for (category in UserRestrictionCategory.entries) {
            val (catTitleRes, restrictions) = UserRestrictionsRepository.getData(category.name)
            val catTitle = app.getString(catTitleRes)
            for (r in restrictions) {
                add(
                    OrgConfigItem(
                        module = "owndroid_restriction",
                        key = r.id,
                        categoryKey = category.name,
                        categoryTitle = catTitle,
                        title = app.getString(r.name),
                        summary = r.id,
                        type = OrgConfigValueType.BOOLEAN,
                        defaultValue = "false",
                        currentValue = currentRestrictions.getBoolean(r.id, false).toString(),
                        supported = privilegeActive,
                    )
                )
            }
        }

        // 2. Dynamically enumerate OwnDroid DPM System Options
        val sysCategoryTitle = app.getString(R.string.options)
        fun addSysOption(key: String, titleRes: Int, minApi: Int = 21, currentProvider: () -> Boolean) {
            val apiSupported = Build.VERSION.SDK_INT >= minApi
            val value = if (apiSupported && privilegeActive) {
                runCatching { currentProvider() }.getOrDefault(false)
            } else {
                false
            }
            add(
                OrgConfigItem(
                    module = "owndroid_system_option",
                    key = key,
                    categoryKey = "system_options",
                    categoryTitle = sysCategoryTitle,
                    title = app.getString(titleRes),
                    summary = key,
                    type = OrgConfigValueType.BOOLEAN,
                    defaultValue = "false",
                    currentValue = value.toString(),
                    supported = apiSupported,
                )
            )
        }

        addSysOption("sys_camera_disabled", R.string.disable_cam) { ph.dpm.getCameraDisabled(null) }
        addSysOption("sys_screen_capture_disabled", R.string.disable_screen_capture) { ph.dpm.getScreenCaptureDisabled(null) }
        addSysOption("sys_status_bar_disabled", R.string.disable_status_bar, 28) {
            if (Build.VERSION.SDK_INT >= 34) ph.dpm.isStatusBarDisabled else false
        }
        addSysOption("sys_auto_time_enabled", R.string.auto_time, 30) { ph.dpm.getAutoTimeEnabled(ph.dar) }
        addSysOption("sys_auto_time_zone_enabled", R.string.auto_timezone, 30) { ph.dpm.getAutoTimeZoneEnabled(ph.dar) }
        if (Build.VERSION.SDK_INT < 30) {
            @Suppress("DEPRECATION")
            addSysOption("sys_auto_time_required", R.string.require_auto_time) { ph.dpm.autoTimeRequired }
        }
        addSysOption("sys_master_volume_muted", R.string.master_mute) { ph.dpm.isMasterVolumeMuted(ph.dar) }
        addSysOption("sys_backup_service_enabled", R.string.backup_service, 26) { ph.dpm.isBackupServiceEnabled(ph.dar) }
        addSysOption("sys_bt_contact_sharing_disabled", R.string.disable_bt_contact_share, 24) {
            ph.dpm.getBluetoothContactSharingDisabled(ph.dar)
        }
        addSysOption("sys_common_criteria_mode", R.string.common_criteria_mode, 30) { ph.dpm.isCommonCriteriaModeEnabled(ph.dar) }
        addSysOption("sys_usb_signal_enabled", R.string.enable_usb_signal, 31) { ph.dpm.isUsbDataSignalingEnabled }
        addSysOption("sys_stay_on_while_plugged_in", R.string.stay_on_while_plugged_in) {
            Settings.Global.getInt(app.contentResolver, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0) != 0
        }

        // 3. Dynamically iterate globalSettings & secureSettings lists from SystemOptionsModel.kt
        val globalCatTitle = "$sysCategoryTitle · Global"
        for (gs in globalSettings) {
            val current = runCatching {
                Settings.Global.getInt(app.contentResolver, gs.setting, 0) == 1
            }.getOrDefault(false)
            add(
                OrgConfigItem(
                    module = "owndroid_system_option",
                    key = gs.setting,
                    categoryKey = "global_settings",
                    categoryTitle = globalCatTitle,
                    title = app.getString(gs.name),
                    summary = "Settings.Global.${gs.setting}",
                    type = OrgConfigValueType.BOOLEAN,
                    defaultValue = "false",
                    currentValue = current.toString(),
                    supported = true,
                )
            )
        }

        val secureCatTitle = "$sysCategoryTitle · Secure"
        for (ss in secureSettings) {
            val current = runCatching {
                Settings.Secure.getInt(app.contentResolver, ss.setting, 0) == 1
            }.getOrDefault(false)
            add(
                OrgConfigItem(
                    module = "owndroid_system_option",
                    key = ss.setting,
                    categoryKey = "secure_settings",
                    categoryTitle = secureCatTitle,
                    title = app.getString(ss.name),
                    summary = "Settings.Secure.${ss.setting}",
                    type = OrgConfigValueType.BOOLEAN,
                    defaultValue = "false",
                    currentValue = current.toString(),
                    supported = true,
                )
            )
        }
    }

    @Suppress("NewApi")
    override fun applySystemOptions(options: Map<String, Boolean>): Result<Int> = runCatching {
        if (options.isEmpty() || !isPrivilegeActive()) return@runCatching 0
        val globalKeys = globalSettings.map { it.setting }.toSet()
        val secureKeys = secureSettings.map { it.setting }.toSet()
        var applied = 0
        ph.safeDpmCall {
            for ((key, value) in options) {
                val ok = runCatching {
                    when (key) {
                        "sys_camera_disabled" -> dpm.setCameraDisabled(dar, value)
                        "sys_screen_capture_disabled" -> dpm.setScreenCaptureDisabled(dar, value)
                        "sys_status_bar_disabled" -> dpm.setStatusBarDisabled(dar, value)
                        "sys_auto_time_enabled" -> if (Build.VERSION.SDK_INT >= 30) dpm.setAutoTimeEnabled(dar, value)
                        "sys_auto_time_zone_enabled" -> if (Build.VERSION.SDK_INT >= 30) dpm.setAutoTimeZoneEnabled(dar, value)
                        "sys_auto_time_required" -> {
                            @Suppress("DEPRECATION")
                            dpm.setAutoTimeRequired(dar, value)
                        }
                        "sys_master_volume_muted" -> dpm.setMasterVolumeMuted(dar, value)
                        "sys_backup_service_enabled" -> if (Build.VERSION.SDK_INT >= 26) dpm.setBackupServiceEnabled(dar, value)
                        "sys_bt_contact_sharing_disabled" -> dpm.setBluetoothContactSharingDisabled(dar, value)
                        "sys_common_criteria_mode" -> if (Build.VERSION.SDK_INT >= 30) dpm.setCommonCriteriaModeEnabled(dar, value)
                        "sys_usb_signal_enabled" -> if (Build.VERSION.SDK_INT >= 31 && dpm.canUsbDataSignalingBeDisabled()) {
                            dpm.isUsbDataSignalingEnabled = value
                        }
                        "sys_stay_on_while_plugged_in" -> dpm.setGlobalSetting(
                            dar, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, if (value) "15" else "0"
                        )
                        in globalKeys -> dpm.setGlobalSetting(dar, key, if (value) "1" else "0")
                        in secureKeys -> dpm.setSecureSetting(dar, key, if (value) "1" else "0")
                        else -> error("Unknown system option key: $key")
                    }
                }.isSuccess
                if (ok) applied++
            }
        }
        applied
    }

    override fun readLivePackagePolicies(targetPackages: List<String>): List<OrgPackagePolicy> {
        if (!isPrivilegeActive()) return emptyList()
        val pm = app.packageManager
        val explicitSet = targetPackages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val candidatePackages = buildSet {
            addAll(explicitSet)
            val installed = if (Build.VERSION.SDK_INT >= 33) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_UNINSTALLED_PACKAGES.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(PackageManager.GET_UNINSTALLED_PACKAGES)
            }
            for (info in installed) {
                if ((info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0) {
                    add(info.packageName)
                }
            }
            if (Build.VERSION.SDK_INT >= 30) {
                runCatching { ph.dpm.getUserControlDisabledPackages(ph.dar) }.getOrDefault(emptyList()).forEach { add(it) }
            }
            if (Build.VERSION.SDK_INT >= 28) {
                runCatching { ph.dpm.getMeteredDataDisabledPackages(ph.dar) }.getOrDefault(emptyList()).forEach { add(it) }
                if (isDeviceOwner()) {
                    runCatching { ph.dpm.getKeepUninstalledPackages(ph.dar) ?: emptyList() }.getOrDefault(emptyList()).forEach { add(it) }
                }
            }
        }

        val ucdSet = if (Build.VERSION.SDK_INT >= 30) {
            runCatching { ph.dpm.getUserControlDisabledPackages(ph.dar).toSet() }.getOrDefault(emptySet())
        } else emptySet()
        val mddSet = if (Build.VERSION.SDK_INT >= 28) {
            runCatching { ph.dpm.getMeteredDataDisabledPackages(ph.dar).toSet() }.getOrDefault(emptySet())
        } else emptySet()
        val kuSet = if (Build.VERSION.SDK_INT >= 28 && isDeviceOwner()) {
            runCatching { ph.dpm.getKeepUninstalledPackages(ph.dar)?.toSet() ?: emptySet() }.getOrDefault(emptySet())
        } else emptySet()

        val dangerousPermSet = runCatching {
            buildSet {
                pm.getAllPermissionGroups(0).forEach { group ->
                    pm.queryPermissionsByGroup(group.name, 0).forEach { permInfo ->
                        if ((permInfo.protectionLevel and android.content.pm.PermissionInfo.PROTECTION_DANGEROUS) != 0) {
                            add(permInfo.name)
                        }
                    }
                }
            }
        }.getOrDefault(emptySet())

        return buildList {
            for (pkg in candidatePackages.sorted()) {
                val suspended = if (Build.VERSION.SDK_INT >= 24) {
                    runCatching { ph.dpm.isPackageSuspended(ph.dar, pkg) }.getOrDefault(false)
                } else false
                val hidden = runCatching { ph.dpm.isApplicationHidden(ph.dar, pkg) }.getOrDefault(false)
                val uninstallBlocked = runCatching { ph.dpm.isUninstallBlocked(ph.dar, pkg) }.getOrDefault(false)
                val userControlDisabled = pkg in ucdSet
                val meteredDisabled = pkg in mddSet
                val keepAfterUninstall = pkg in kuSet
                val blockInstall = com.workguard.orgpolicy.OrgPolicyLockStore.isInstallBlockedByOrg(pkg)
                val permGrants = if (Build.VERSION.SDK_INT >= 23 && dangerousPermSet.isNotEmpty()) {
                    runCatching {
                        val requested = pm.getPackageInfo(
                            pkg,
                            PackageManager.GET_PERMISSIONS or PackageManager.MATCH_UNINSTALLED_PACKAGES,
                        ).requestedPermissions ?: emptyArray()
                        buildMap {
                            for (perm in requested) {
                                if (perm !in dangerousPermSet) continue
                                val state = runCatching {
                                    ph.dpm.getPermissionGrantState(ph.dar, pkg, perm)
                                }.getOrDefault(0)
                                if (state != 0) {
                                    put(perm, state)
                                }
                            }
                        }
                    }.getOrDefault(emptyMap())
                } else emptyMap()

                val hasAnyFlag = suspended || hidden || uninstallBlocked ||
                    userControlDisabled || meteredDisabled || keepAfterUninstall || blockInstall || permGrants.isNotEmpty()
                if (hasAnyFlag || pkg in explicitSet) {
                    add(
                        OrgPackagePolicy(
                            packageName = pkg,
                            suspend = if (suspended) true else null,
                            hide = if (hidden) true else null,
                            blockUninstall = if (uninstallBlocked) true else null,
                            disableUserControl = if (userControlDisabled) true else null,
                            disableMeteredData = if (meteredDisabled) true else null,
                            keepAfterUninstall = if (keepAfterUninstall) true else null,
                            blockInstall = blockInstall,
                            protectKeepAlive = uninstallBlocked && userControlDisabled,
                            lockManagement = true,
                            permissionGrants = permGrants,
                        )
                    )
                }
            }
        }
    }

    private fun refreshPrivilegeStateSync() {
        runCatching {
            ph.safeDpmCall {
                val status = getPrivilegeStatus(dpm, dar, ph.dhizuku)
                container.privilegeState.value = status
                handlePrivilegeChange(app, status, ph, container.settingsRepo)
            }
        }
    }

    private fun buildLegacyActivationOptions(
        context: Context,
        autoBypassAccountsOnLegacy: Boolean,
    ): Bundle {
        val authMap = Bundle()
        runCatching {
            val am = AccountManager.get(context)
            for (desc in am.authenticatorTypes) {
                if (desc.type.isNotBlank() && desc.packageName.isNotBlank()) {
                    authMap.putString(desc.type, desc.packageName)
                }
            }
        }
        return Bundle().apply {
            putBoolean(ActivationService.KEY_AUTO_HANDLE_LEGACY_ACCOUNTS, autoBypassAccountsOnLegacy)
            putBundle(ActivationService.KEY_AUTHENTICATOR_MAP, authMap)
        }
    }

    private suspend fun <T> withOwnDroidShizukuService(
        context: Context,
        onError: (code: Int, message: String) -> T,
        block: (IActivationService) -> T,
    ): T = withContext(Dispatchers.IO) {
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!running) {
            return@withContext onError(-1, "Shizuku 服务未运行，请先启动 Shizuku。")
        }
        val granted = runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        if (!granted) {
            return@withContext onError(-2, "尚未授予本应用 Shizuku 权限，请先授权。")
        }

        val cn = ComponentName(context, ActivationService::class.java)
        val userServiceArgs = Shizuku.UserServiceArgs(cn)
            .daemon(false)
            .processNameSuffix("shizuku-activation")
            .debuggable(false)
            .version(2)

        withTimeoutOrNull(25_000L) {
            suspendCancellableCoroutine { cont ->
                val conn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                        val result = runCatching {
                            block(IActivationService.Stub.asInterface(service))
                        }.getOrElse { err ->
                            onError(-4, err.localizedMessage ?: "OwnDroid ActivationService 执行异常")
                        }
                        runCatching { Shizuku.unbindUserService(userServiceArgs, this, true) }
                        if (cont.isActive) cont.resume(result)
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        if (cont.isActive) {
                            cont.resume(onError(-5, "Shizuku UserService 连接意外断开"))
                        }
                    }
                }
                cont.invokeOnCancellation {
                    runCatching { Shizuku.unbindUserService(userServiceArgs, conn, true) }
                }
                runCatching {
                    Shizuku.bindUserService(userServiceArgs, conn)
                }.onFailure { err ->
                    if (cont.isActive) {
                        cont.resume(onError(-6, err.localizedMessage ?: "无法绑定 OwnDroid ActivationService"))
                    }
                }
            }
        } ?: onError(-7, "Shizuku 操作超时，请检查无线调试状态或改用 Root / ADB")
    }

    private fun parseActivationBundle(bundle: Bundle?): BridgeActionResult {
        if (bundle == null) {
            return BridgeActionResult(false, -3, "", "OwnDroid ActivationService 未返回执行结果或权限受限")
        }
        val code = bundle.getInt("code", -1)
        val out = bundle.getString("output", "").orEmpty().trim()
        val err = bundle.getString("error", "").orEmpty().trim()
        val ok = code == 0 || out.contains("Success", ignoreCase = true)
        return BridgeActionResult(
            success = ok,
            exitCode = code,
            output = out,
            error = err,
            disabledPackages = bundle.getStringArrayList("disabledPackages").orEmpty(),
            restoredPackages = bundle.getStringArrayList("restoredPackages").orEmpty(),
            remainingAccounts = bundle.getStringArrayList("remainingAccounts").orEmpty(),
        )
    }

    override suspend fun activateDeviceOwnerByShizuku(
        context: Context,
        autoBypassAccountsOnLegacy: Boolean,
    ): BridgeActionResult {
        val opts = buildLegacyActivationOptions(context, autoBypassAccountsOnLegacy)
        val res = withOwnDroidShizukuService(
            context = context,
            onError = { code, msg -> BridgeActionResult(false, code, "", msg) },
        ) { activation ->
            parseActivationBundle(activation.activateDeviceOwnerWithOptions(context.packageName, opts))
        }
        if (res.success) refreshPrivilegeStateSync()
        return res
    }

    override suspend fun activateDeviceOwnerByRoot(
        context: Context,
        autoBypassAccountsOnLegacy: Boolean,
    ): BridgeActionResult {
        val opts = buildLegacyActivationOptions(context, autoBypassAccountsOnLegacy)
        val rootIntent = Intent(context, MyRootService::class.java)
        val res = withTimeoutOrNull(25_000L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val conn = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                            val actionRes = runCatching {
                                val act = IActivationService.Stub.asInterface(service)
                                parseActivationBundle(act.activateDeviceOwnerWithOptions(context.packageName, opts))
                            }.getOrElse { err ->
                                BridgeActionResult(false, -4, "", err.localizedMessage ?: "Root 执行异常")
                            }
                            runCatching { RootService.stop(rootIntent) }
                            if (cont.isActive) cont.resume(actionRes)
                        }

                        override fun onServiceDisconnected(name: ComponentName?) {
                            if (cont.isActive) {
                                cont.resume(BridgeActionResult(false, -5, "", "OwnDroid MyRootService 连接断开"))
                            }
                        }
                    }
                    cont.invokeOnCancellation {
                        runCatching { RootService.stop(rootIntent) }
                    }
                    runCatching {
                        RootService.bind(rootIntent, conn)
                    }.onFailure { err ->
                        if (cont.isActive) {
                            cont.resume(BridgeActionResult(false, -6, "", err.localizedMessage ?: "无法启动 Root 服务（请确认已授予 Root 权限）"))
                        }
                    }
                }
            }
        } ?: BridgeActionResult(false, -7, "", "Root 激活超时，请确认设备已获取 Root 且授权通过")
        if (res.success) refreshPrivilegeStateSync()
        return res
    }

    override fun isDhizukuAvailable(context: Context): Boolean {
        return runCatching { Dhizuku.init(context) }.getOrDefault(false)
    }

    override suspend fun activateDeviceOwnerByDhizuku(context: Context): BridgeActionResult {
        if (Build.VERSION.SDK_INT < 28) {
            return BridgeActionResult(false, -1, "", "Android 9.0 (API 28)+ 才支持通过 Dhizuku 转移 Device Owner 所有权")
        }
        if (!runCatching { Dhizuku.init(context) }.getOrDefault(false)) {
            return BridgeActionResult(false, -1, "", "未检测到运行中的 Dhizuku 服务")
        }
        val permGranted = if (Dhizuku.isPermissionGranted()) {
            true
        } else {
            suspendCancellableCoroutine { cont ->
                Dhizuku.requestPermission(object : DhizukuRequestPermissionListener() {
                    override fun onRequestPermission(grantResult: Int) {
                        if (cont.isActive) {
                            cont.resume(grantResult == PackageManager.PERMISSION_GRANTED)
                        }
                    }
                })
            }
        }
        if (!permGranted) {
            return BridgeActionResult(false, -2, "", "Dhizuku 授权被拒绝")
        }
        return runCatching {
            val prevDhizuku = ph.dhizuku
            ph.dhizuku = true
            try {
                ph.dpm.transferOwnership(ph.dar, MyAdminComponent, null)
            } finally {
                ph.dhizuku = prevDhizuku
            }
            container.settingsRepo.update { it.privilege.dhizuku = false }
            ph.dhizuku = false
            refreshPrivilegeStateSync()
            BridgeActionResult(true, 0, "已从 Dhizuku 接收 Device Owner 权限", "")
        }.getOrElse { err ->
            BridgeActionResult(false, -4, "", err.localizedMessage ?: "Dhizuku 所有权转移失败")
        }
    }

    override suspend fun inspectActivationEnvironment(context: Context): ActivationEnvSummary {
        return withOwnDroidShizukuService(
            context = context,
            onError = { _, msg -> ActivationEnvSummary(success = false, error = msg) },
        ) { activation ->
            val bundle = activation.inspectEnvironment()
                ?: return@withOwnDroidShizukuService ActivationEnvSummary(
                    success = false,
                    error = "OwnDroid ActivationService 未返回环境检测数据（请检查 Shizuku 状态）",
                )
            val usersRaw = bundle.getString("usersRaw", "").orEmpty()
            val accountsRaw = bundle.getString("accountsRaw", "").orEmpty()
            val ownersRaw = ActivationService.normalizeOwnersRawCompat(bundle.getString("ownersRaw", "").orEmpty())
            val miuiVersion = bundle.getString("miuiVersion", "").orEmpty().trim()
            val setupComplete = bundle.getString("userSetupComplete", "").orEmpty().trim()
            val provisioned = bundle.getString("deviceProvisioned", "").orEmpty().trim()

            ActivationEnvSummary(
                success = true,
                accounts = ActivationService.parseAccountsCompat(accountsRaw),
                secondaryUsers = ActivationService.parseSecondaryUsersCompat(usersRaw),
                existingOwnersRaw = ownersRaw,
                miuiVersion = miuiVersion,
                isMiui = miuiVersion.isNotEmpty() || Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true),
                userSetupComplete = setupComplete,
                deviceProvisioned = provisioned,
            )
        }
    }

    override suspend fun removeSecondaryUserViaShell(context: Context, userId: Int): BridgeActionResult {
        if (userId <= 0) {
            return BridgeActionResult(false, -1, "", "拒绝移除主用户 (ID=$userId)")
        }
        return withOwnDroidShizukuService(
            context = context,
            onError = { code, msg -> BridgeActionResult(false, code, "", msg) },
        ) { activation ->
            parseActivationBundle(activation.removeUser(userId))
        }
    }

    override suspend fun createManagedUser(name: String, flags: Int): Result<ManagedUserSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                check(Build.VERSION.SDK_INT >= 24) { "Android 7.0 (API 24)+ 才支持创建托管多用户" }
                check(isDeviceOwner()) { "需要 Device Owner 权限才能创建并托管次级用户" }
                val cleanName = name.trim().ifBlank { "WorkUser" }
                val um = app.getSystemService(Context.USER_SERVICE) as UserManager
                var createdHandle: UserHandle? = null
                ph.safeDpmCall {
                    createdHandle = dpm.createAndManageUser(dar, cleanName, dar, null, flags)
                }
                val handle = createdHandle ?: error("系统拒绝创建次级用户（可能受系统限制或不支持多用户）")
                val serial = um.getSerialNumberForUser(handle)
                val userId = runCatching {
                    val field = UserHandle::class.java.getDeclaredField("mHandle")
                    field.isAccessible = true
                    field.getInt(handle)
                }.getOrDefault(serial.toInt())
                ManagedUserSummary(
                    userId = userId,
                    serialNumber = serial,
                    name = cleanName,
                    isRunning = false,
                    isManagedProfile = false,
                )
            }
        }

    @Suppress("PrivateApi")
    override fun listManagedUsers(): List<ManagedUserSummary> {
        if (Build.VERSION.SDK_INT < 28 || !isDeviceOwner()) return emptyList()
        val um = app.getSystemService(Context.USER_SERVICE) as UserManager
        return runCatching {
            val handles = ph.dpm.getSecondaryUsers(ph.dar).orEmpty()
            handles.mapNotNull { handle ->
                runCatching {
                    val field = UserHandle::class.java.getDeclaredField("mHandle")
                    field.isAccessible = true
                    val uid = field.getInt(handle)
                    val serial = um.getSerialNumberForUser(handle)
                    val running = runCatching { um.isUserRunning(handle) }.getOrDefault(false)
                    ManagedUserSummary(
                        userId = uid,
                        serialNumber = serial,
                        name = "次级用户 #$uid",
                        isRunning = running,
                        isManagedProfile = false,
                    )
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    override fun performManagedUserOperation(
        userId: Int,
        operation: String,
        isUserId: Boolean,
    ): Result<Boolean> = runCatching {
        check(isDeviceOwner()) { "需要 Device Owner 权限" }
        val opType = when (operation.lowercase()) {
            "start" -> UserOperationType.Start
            "switch" -> UserOperationType.Switch
            "stop" -> UserOperationType.Stop
            "delete", "remove" -> UserOperationType.Delete
            else -> error("未知多用户操作: $operation")
        }
        var ok = false
        ph.safeDpmCall {
            ok = doUserOperationWithContext(app, dpm, dar, opType, userId, isUserId)
        }
        ok
    }

    override fun installExistingPackageInUser(packageName: String): Result<Boolean> = runCatching {
        check(Build.VERSION.SDK_INT >= 28) { "需要 Android 9.0 (API 28)+" }
        check(isPrivilegeActive()) { "需要激活 Device Owner 或 Profile Owner 权限" }
        var ok = false
        ph.safeDpmCall {
            ok = dpm.installExistingPackage(dar, packageName)
        }
        ok
    }
}
