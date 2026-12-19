package com.bintianqi.owndroid.feature.applications

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.net.Uri
import android.os.Build.VERSION
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.app.Application
import com.bintianqi.owndroid.OwnDroidOrgHooks
import com.bintianqi.owndroid.PrivilegeHelper
import com.bintianqi.owndroid.utils.AppInfo
import com.bintianqi.owndroid.utils.PrivilegeStatus
import com.bintianqi.owndroid.utils.ToastChannel
import com.bintianqi.owndroid.utils.getAppInfo
import com.bintianqi.owndroid.utils.getInstalledAppsFlags
import com.bintianqi.owndroid.utils.plusOrMinus
import com.bintianqi.owndroid.utils.uninstallPackage
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AppDetailsViewModel(
    val packageName: String, val application: Application, val ph: PrivilegeHelper,
    val privilegeState: StateFlow<PrivilegeStatus>, val toastChannel: ToastChannel
) : ViewModel() {
    val appInfo = MutableStateFlow<AppInfo?>(null)
    val detailedAppInfo = MutableStateFlow(DetailedAppInfo())
    val uiState = MutableStateFlow(AppDetailsUiState())

    fun getInfo() {
        viewModelScope.launch(Dispatchers.IO) {
            val pkgInfo = application.packageManager.getPackageInfo(
                packageName, getInstalledAppsFlags
            )
            appInfo.value = getAppInfo(application.packageManager, packageName)
            detailedAppInfo.value = DetailedAppInfo(pkgInfo.versionName ?: "", pkgInfo.versionCode)
            getStatus()
        }
    }

    fun viewAppDetails(context: Context) {
        val intent = Intent()
        intent.action = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        intent.data = Uri.fromParts("package", packageName, null)
        try {
            context.startActivity(intent)
        } catch (_: Exception) {}
    }

    private fun getStatus() {
        if (OwnDroidOrgHooks.isStaging()) {
            uiState.value = OwnDroidOrgHooks.getStagedAppDetailsState(packageName)
            return
        }
        ph.safeDpmCall {
            uiState.value = AppDetailsUiState(
                if (VERSION.SDK_INT >= 24) dpm.isPackageSuspended(dar, packageName) else false,
                dpm.isApplicationHidden(dar, packageName),
                dpm.isUninstallBlocked(dar, packageName),
                if (VERSION.SDK_INT >= 30) packageName in dpm.getUserControlDisabledPackages(dar)
                else false,
                if (VERSION.SDK_INT >= 28) packageName in dpm.getMeteredDataDisabledPackages(dar)
                else false,
                if (VERSION.SDK_INT >= 28 && privilegeState.value.device)
                    dpm.getKeepUninstalledPackages(dar)?.contains(packageName) == true
                else false
            )
        }
    }

    @RequiresApi(24)
    fun setSuspended(status: Boolean) {
        if (OwnDroidOrgHooks.recordPackageFlagIfStaging(packageName, OrgPolicyLockStore.PKG_FLAG_SUSPEND, status)) {
            uiState.update { it.copy(suspend = status) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isPackageFlagLocked(packageName, OrgPolicyLockStore.PKG_FLAG_SUSPEND)) {
                toastChannel.sendText("组织策略已锁定该应用的暂停状态")
                return@safeDpmCall
            }
            try {
                dpm.setPackagesSuspended(dar, arrayOf(packageName), status)
                uiState.update { it.copy(suspend = dpm.isPackageSuspended(dar, packageName)) }
            } catch (_: Exception) {
            }
        }
    }

    /** @see [AppFeaturesViewModel.setPackageHidden] */
    fun setHidden(status: Boolean) {
        if (OwnDroidOrgHooks.recordPackageFlagIfStaging(packageName, OrgPolicyLockStore.PKG_FLAG_HIDE, status)) {
            uiState.update { it.copy(hide = status) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isPackageFlagLocked(packageName, OrgPolicyLockStore.PKG_FLAG_HIDE)) {
                toastChannel.sendText("组织策略已锁定该应用的隐藏状态")
                return@safeDpmCall
            }
            var ucdList = emptyList<String>()
            if (VERSION.SDK_INT >= 30) {
                ucdList = dpm.getUserControlDisabledPackages(dar)
                if (packageName in ucdList) {
                    dpm.setUserControlDisabledPackages(dar, ucdList.filter { it != packageName })
                }
            }
            if (status) dpm.setApplicationHidden(dar, packageName, false)
            val result = dpm.setApplicationHidden(dar, packageName, status)
            if (result) uiState.update { it.copy(hide = status) }
            if (VERSION.SDK_INT >= 30 && packageName in ucdList) {
                dpm.setUserControlDisabledPackages(dar, ucdList)
            }
        }
    }

    fun setUninstallBlocked(status: Boolean) {
        if (OwnDroidOrgHooks.recordPackageFlagIfStaging(packageName, OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL, status)) {
            uiState.update { it.copy(uninstallBlocked = status) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isPackageFlagLocked(packageName, OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL)) {
                toastChannel.sendText("组织策略已锁定该应用的防卸载设置")
                return@safeDpmCall
            }
            dpm.setUninstallBlocked(dar, packageName, status)
            uiState.update { it.copy(uninstallBlocked = dpm.isUninstallBlocked(dar, packageName)) }
        }
    }

    @RequiresApi(30)
    fun setUserControlDisabled(state: Boolean) {
        if (OwnDroidOrgHooks.recordPackageFlagIfStaging(packageName, OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL, state)) {
            uiState.update { it.copy(userControlDisabled = state) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isPackageFlagLocked(packageName, OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL)) {
                toastChannel.sendText("组织策略已锁定该应用的用户控制设置")
                return@safeDpmCall
            }
            dpm.setUserControlDisabledPackages(
                dar,
                dpm.getUserControlDisabledPackages(dar).plusOrMinus(state, packageName)
            )
            uiState.update {
                it.copy(userControlDisabled = packageName in dpm.getUserControlDisabledPackages(dar))
            }
        }
    }

    @RequiresApi(28)
    fun setMeteredDataDisabled(state: Boolean) {
        if (OwnDroidOrgHooks.recordPackageFlagIfStaging(packageName, OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA, state)) {
            uiState.update { it.copy(meteredDataDisabled = state) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isPackageFlagLocked(packageName, OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA)) {
                toastChannel.sendText("组织策略已锁定该应用的流量计费开关")
                return@safeDpmCall
            }
            dpm.setMeteredDataDisabledPackages(
                dar,
                dpm.getMeteredDataDisabledPackages(dar).plusOrMinus(state, packageName)
            )
            uiState.update {
                it.copy(meteredDataDisabled = packageName in dpm.getMeteredDataDisabledPackages(dar))
            }
        }
    }

    @RequiresApi(28)
    fun setKeepUninstalled(state: Boolean) {
        if (OwnDroidOrgHooks.recordPackageFlagIfStaging(packageName, OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED, state)) {
            uiState.update { it.copy(keepUninstalled = state) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isPackageFlagLocked(packageName, OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED)) {
                toastChannel.sendText("组织策略已锁定该应用的卸载保留数据设置")
                return@safeDpmCall
            }
            dpm.setKeepUninstalledPackages(
                dar,
                (dpm.getKeepUninstalledPackages(dar) ?: emptyList()).plusOrMinus(state, packageName)
            )
            uiState.update {
                it.copy(
                    keepUninstalled = dpm.getKeepUninstalledPackages(dar)?.contains(packageName) == true
                )
            }
        }
    }

    val permissionsState = MutableStateFlow(emptyMap<PermissionItem, Int>())

    fun getPermissions() {
        viewModelScope.launch(Dispatchers.IO) {
            getPermissionsInternal()
        }
    }

    private fun getPermissionsInternal() {
        val pm = application.packageManager
        val allPermissions = mutableListOf<PermissionInfo>()
        pm.getAllPermissionGroups(0).forEach {
            allPermissions += pm.queryPermissionsByGroup(it.name, 0)
        }
        val requestedPermissions = application.packageManager.getPackageInfo(
            packageName, PackageManager.GET_PERMISSIONS or getInstalledAppsFlags
        ).requestedPermissions ?: emptyArray()
        val actualPermissions = allPermissions.filter {
            it.protectionLevel and PermissionInfo.PROTECTION_DANGEROUS != 0 &&
                it.name in requestedPermissions
        }.map {
            PermissionItem(it.name, it.loadLabel(pm).toString(), getIconForPermission(it.name))
        }
        if (OwnDroidOrgHooks.isStaging()) {
            permissionsState.value = actualPermissions.associateWith { perm ->
                OwnDroidOrgHooks.getStagedPackagePermissionState(packageName, perm.id)
                    ?: runCatching {
                        var current = android.app.admin.DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
                        ph.safeDpmCall { current = dpm.getPermissionGrantState(dar, packageName, perm.id) }
                        current
                    }.getOrDefault(android.app.admin.DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT)
            }
            return
        }
        ph.safeDpmCall {
            permissionsState.value = actualPermissions.associateWith {
                dpm.getPermissionGrantState(dar, packageName, it.id)
            }
        }
    }

    fun setPermission(permission: String, status: Int) {
        if (OwnDroidOrgHooks.recordPackagePermissionIfStaging(packageName, permission, status)) {
            permissionsState.update { current ->
                current.mapValues { (item, value) ->
                    if (item.id == permission) status else value
                }
            }
            return
        }
        if (OwnDroidOrgHooks.isPackagePermissionLocked(packageName, permission)) {
            toastChannel.sendText("🛡️ 组织策略已强制锁定该权限状态")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                ph.safeDpmCall {
                    val result = dpm.setPermissionGrantState(dar, packageName, permission, status)
                    if (result) {
                        getPermissions()
                    } else {
                        toastChannel.sendStatus(false)
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                toastChannel.sendStatus(false)
            }
        }
    }

    @RequiresApi(28)
    fun clearData(callback: () -> Unit) {
        if (OwnDroidOrgHooks.isStaging()) {
            toastChannel.sendText("演示录制模式跳过本地清理操作")
            callback()
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isPackageActionLocked(packageName)) {
                toastChannel.sendText("组织受保护应用禁止清除数据")
                callback()
                return@safeDpmCall
            }
            dpm.clearApplicationUserData(dar, packageName, application.mainExecutor) { _, result ->
                callback()
                toastChannel.sendStatus(result)
            }
        }
    }

    fun uninstall(callback: (String?) -> Unit) {
        if (OwnDroidOrgHooks.isStaging()) {
            callback("演示录制模式跳过本地卸载操作")
            return
        }
        if (OwnDroidOrgHooks.isPackageActionLocked(packageName)) {
            callback("组织受保护应用禁止卸载")
            return
        }
        uninstallPackage(application, ph, packageName, callback)
    }
}
