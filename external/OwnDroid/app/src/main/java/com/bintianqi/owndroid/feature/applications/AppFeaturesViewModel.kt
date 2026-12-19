package com.bintianqi.owndroid.feature.applications

import android.app.admin.DevicePolicyManager
import android.app.admin.PackagePolicy
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.app.Application
import com.bintianqi.owndroid.OwnDroidOrgHooks
import com.bintianqi.owndroid.PrivilegeHelper
import com.bintianqi.owndroid.feature.settings.SettingsRepository
import com.bintianqi.owndroid.utils.AppInfo
import com.bintianqi.owndroid.utils.PrivilegeStatus
import com.bintianqi.owndroid.utils.ToastChannel
import com.bintianqi.owndroid.utils.getAppInfo
import com.bintianqi.owndroid.utils.getInstalledAppsFlags
import com.bintianqi.owndroid.utils.plusOrMinus
import com.bintianqi.owndroid.utils.uninstallPackage
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AppFeaturesViewModel(
    val application: Application, val ph: PrivilegeHelper,
    val privilegeState: StateFlow<PrivilegeStatus>,
    val toastChannel: ToastChannel, val settingsRepo: SettingsRepository
) : ViewModel() {
    val pm = application.packageManager!!

    val suspendedPackages = MutableStateFlow(emptyList<String>())

    @RequiresApi(24)
    fun getSuspendedPackages() {
        if (OwnDroidOrgHooks.isStaging()) {
            suspendedPackages.value = OwnDroidOrgHooks.getStagedPackagesWithFlag(OrgPolicyLockStore.PKG_FLAG_SUSPEND)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            ph.safeDpmCall {
                val packages = pm.getInstalledApplications(getInstalledAppsFlags).filter {
                    dpm.isPackageSuspended(dar, it.packageName)
                }
                suspendedPackages.value = packages.map { it.packageName }
            }
        }
    }

    @RequiresApi(24)
    fun setPackageSuspended(packages: List<String>, status: Boolean) {
        if (OwnDroidOrgHooks.recordPackagesFlagIfStaging(packages, OrgPolicyLockStore.PKG_FLAG_SUSPEND, status)) {
            suspendedPackages.update { it.plusOrMinus(status, packages) }
            return
        }
        ph.safeDpmCall {
            val blocked = packages.filter {
                OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_SUSPEND)
            }
            if (blocked.isNotEmpty()) toastChannel.sendText("部分应用的暂停状态已由组织策略锁定")
            val allowed = packages.filterNot {
                OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_SUSPEND)
            }
            if (allowed.isEmpty()) return@safeDpmCall
            val failedPackages = dpm.setPackagesSuspended(dar, allowed.toTypedArray(), status)
            suspendedPackages.update { list ->
                list.plusOrMinus(status, allowed.filter { it !in failedPackages })
            }
        }
    }

    val hiddenPackages = MutableStateFlow(emptyList<String>())
    fun getHiddenPackages() {
        if (OwnDroidOrgHooks.isStaging()) {
            hiddenPackages.value = OwnDroidOrgHooks.getStagedPackagesWithFlag(OrgPolicyLockStore.PKG_FLAG_HIDE)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            ph.safeDpmCall {
                hiddenPackages.value = pm.getInstalledApplications(getInstalledAppsFlags).filter {
                    dpm.isApplicationHidden(dar, it.packageName)
                }.map { it.packageName }
            }
        }
    }

    fun setPackageHidden(packages: List<String>, status: Boolean) {
        if (OwnDroidOrgHooks.recordPackagesFlagIfStaging(packages, OrgPolicyLockStore.PKG_FLAG_HIDE, status)) {
            hiddenPackages.update { it.plusOrMinus(status, packages) }
            return
        }
        ph.safeDpmCall {
            val blocked = packages.filter {
                OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_HIDE)
            }
            if (blocked.isNotEmpty()) toastChannel.sendText("部分应用的隐藏状态已由组织策略锁定")
            val allowed = packages.filterNot {
                OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_HIDE)
            }
            if (allowed.isEmpty()) return@safeDpmCall
            var ucdPackages = emptyList<String>()
            if (Build.VERSION.SDK_INT >= 30) {
                ucdPackages = dpm.getUserControlDisabledPackages(dar)
                if (allowed.any { it in ucdPackages }) {
                    dpm.setUserControlDisabledPackages(dar, ucdPackages.filter { it !in allowed })
                }
            }
            for (name in allowed) {
                if (status) dpm.setApplicationHidden(dar, name, false)
                val result = dpm.setApplicationHidden(dar, name, status)
                if (result) hiddenPackages.update { it.plusOrMinus(status, name) }
            }
            if (Build.VERSION.SDK_INT >= 30 && allowed.any { it in ucdPackages }) {
                dpm.setUserControlDisabledPackages(dar, ucdPackages)
            }
        }
    }

    // Uninstall blocked packages
    val ubPackages = MutableStateFlow(emptyList<String>())
    fun getUbPackages() {
        if (OwnDroidOrgHooks.isStaging()) {
            ubPackages.value = OwnDroidOrgHooks.getStagedPackagesWithFlag(OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            ph.safeDpmCall {
                ubPackages.value = pm.getInstalledApplications(getInstalledAppsFlags).filter {
                    dpm.isUninstallBlocked(dar, it.packageName)
                }.map { it.packageName }
            }
        }
    }

    fun setPackageUb(packages: List<String>, status: Boolean) {
        if (OwnDroidOrgHooks.recordPackagesFlagIfStaging(packages, OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL, status)) {
            ubPackages.update { it.plusOrMinus(status, packages) }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            ph.safeDpmCall {
                val blocked = packages.filter {
                    OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL)
                }
                if (blocked.isNotEmpty()) toastChannel.sendText("部分应用的防卸载状态已由组织策略锁定")
                val allowed = packages.filterNot {
                    OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL)
                }
                for (name in allowed) {
                    dpm.setUninstallBlocked(dar, name, status)
                    val succeed = dpm.isUninstallBlocked(dar, name) == status
                    if (succeed) ubPackages.update { it.plusOrMinus(status, name) }
                }
            }
        }
    }

    // User control disabled packages
    val ucdPackages = MutableStateFlow(emptyList<String>())

    @RequiresApi(30)
    fun getUcdPackages() {
        if (OwnDroidOrgHooks.isStaging()) {
            ucdPackages.value = OwnDroidOrgHooks.getStagedPackagesWithFlag(OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL)
            return
        }
        ph.safeDpmCall {
            ucdPackages.value = dpm.getUserControlDisabledPackages(dar).distinct()
        }
    }

    @RequiresApi(30)
    fun setPackageUcd(packages: List<String>, status: Boolean) {
        if (OwnDroidOrgHooks.recordPackagesFlagIfStaging(packages, OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL, status)) {
            ucdPackages.update { it.plusOrMinus(status, packages) }
            return
        }
        ph.safeDpmCall {
            val blocked = packages.filter {
                OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL)
            }
            if (blocked.isNotEmpty()) toastChannel.sendText("部分应用的用户控制状态已由组织策略锁定")
            val allowed = packages.filterNot {
                OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL)
            }
            if (allowed.isEmpty()) return@safeDpmCall
            dpm.setUserControlDisabledPackages(
                dar,
                ucdPackages.value.plusOrMinus(status, allowed)
            )
            getUcdPackages()
        }
    }

    val availablePermissions = MutableStateFlow(emptyList<PermissionItem>())

    fun getAvailablePermissions() {
        viewModelScope.launch(Dispatchers.IO) {
            val pm = application.packageManager
            val allPermissions = mutableListOf<PermissionInfo>()
            pm.getAllPermissionGroups(0).forEach {
                allPermissions += pm.queryPermissionsByGroup(it.name, 0)
            }
            var allRequestedPermissions = mutableListOf<String>()
            pm.getInstalledPackages(
                PackageManager.GET_PERMISSIONS or getInstalledAppsFlags
            ).forEach {
                allRequestedPermissions += it.requestedPermissions ?: emptyArray()
            }
            allRequestedPermissions = allRequestedPermissions.distinct().toMutableList()
            availablePermissions.value = allPermissions.filter {
                it.protectionLevel and PermissionInfo.PROTECTION_DANGEROUS != 0 &&
                        it.name in allRequestedPermissions
            }.map {
                PermissionItem(
                    it.name, it.loadLabel(pm).toString(), getIconForPermission(it.name)
                )
            }
        }
    }

    val selectedPermissionItem = MutableStateFlow(PermissionItem("", "", null))

    fun setSelectedPermissionItem(permissionItem: PermissionItem) {
        selectedPermissionItem.value = permissionItem
        getPermissionPackages()
    }

    val permissionPackagesState = MutableStateFlow(emptyList<Pair<AppChooserEntry, Int>>())
    var getPermPkgJob: Job? = null

    private fun getPermissionPackages() {
        getPermPkgJob?.cancel()
        val perm = selectedPermissionItem.value
        val isStaging = OwnDroidOrgHooks.isStaging()
        getPermPkgJob = viewModelScope.launch(Dispatchers.IO) {
            val apps = pm.getInstalledPackages(
                getInstalledAppsFlags or PackageManager.GET_PERMISSIONS
            ).filter {
                it.requestedPermissions?.contains(perm.id) ?: false
            }
            apps.forEach { app ->
                launch(Dispatchers.IO) {
                    val appStatus = async(Dispatchers.IO) {
                        getAppStatus(application, ph, app.packageName)
                    }
                    val state = async(Dispatchers.IO) {
                        if (isStaging) {
                            OwnDroidOrgHooks.getStagedPackagePermissionState(app.packageName, perm.id)
                                ?: runCatching {
                                    var result = DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
                                    ph.safeDpmCall {
                                        result = dpm.getPermissionGrantState(dar, app.packageName, perm.id)
                                    }
                                    result
                                }.getOrDefault(DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT)
                        } else {
                            var result = DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
                            ph.safeDpmCall {
                                result = dpm.getPermissionGrantState(dar, app.packageName, perm.id)
                            }
                            result
                        }
                    }
                    val entry = appStatus.await() to state.await()
                    permissionPackagesState.update { it + entry }
                }
            }
        }
    }

    fun setPackagePermission(
        packageName: String, state: Int
    ) {
        val permId = selectedPermissionItem.value.id
        if (OwnDroidOrgHooks.recordPackagePermissionIfStaging(packageName, permId, state)) {
            permissionPackagesState.update { list ->
                val muList = list.toMutableList()
                val index = list.indexOfFirst { it.first.info.name == packageName }
                if (index >= 0) {
                    muList[index] = list[index].first to state
                }
                muList
            }
            return
        }
        if (OwnDroidOrgHooks.isPackagePermissionLocked(packageName, permId)) {
            toastChannel.sendText("🛡️ 组织策略已强制锁定该应用此权限")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            var result = false
            try {
                ph.safeDpmCall {
                    result = dpm.setPermissionGrantState(
                        dar, packageName, permId, state
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
            if (result) {
                permissionPackagesState.update { list ->
                    val muList = list.toMutableList()
                    val index = list.indexOfFirst { it.first.info.name == packageName }
                    if (index >= 0) {
                        muList[index] = list[index].first to state
                    }
                    muList
                }
            } else {
                toastChannel.sendStatus(false)
            }
        }
    }

    fun clearPermissionPackages() {
        permissionPackagesState.value = emptyList()
    }

    @RequiresApi(28)
    fun clearStorage(packageName: String, callback: () -> Unit) {
        if (OwnDroidOrgHooks.isStaging()) {
            toastChannel.sendText("策略预录制模式仅支持配置选项，不会清除本机应用数据")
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

    fun uninstallApp(packageName: String, callback: (String?) -> Unit) {
        if (OwnDroidOrgHooks.isStaging()) {
            callback("策略预录制模式下不会卸载本机应用（卸载指令请在策略中显式下发）")
            return
        }
        if (OwnDroidOrgHooks.isPackageActionLocked(packageName)) {
            callback("组织受保护应用禁止卸载")
            return
        }
        uninstallPackage(application, ph, packageName, callback)
    }

    // Metered data disabled packages
    val mddPackages = MutableStateFlow(emptyList<String>())

    @RequiresApi(28)
    fun getMddPackages() {
        if (OwnDroidOrgHooks.isStaging()) {
            mddPackages.value = OwnDroidOrgHooks.getStagedPackagesWithFlag(OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA)
            return
        }
        ph.safeDpmCall {
            mddPackages.value = dpm.getMeteredDataDisabledPackages(dar).distinct()
        }
    }

    @RequiresApi(28)
    fun setPackageMdd(packages: List<String>, status: Boolean) {
        if (OwnDroidOrgHooks.recordPackagesFlagIfStaging(packages, OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA, status)) {
            mddPackages.update { it.plusOrMinus(status, packages) }
            return
        }
        ph.safeDpmCall {
            val blocked = packages.filter {
                OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA)
            }
            if (blocked.isNotEmpty()) toastChannel.sendText("部分应用的流量计费设置已由组织策略锁定")
            val allowed = packages.filterNot {
                OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA)
            }
            if (allowed.isEmpty()) return@safeDpmCall
            dpm.setMeteredDataDisabledPackages(
                dar, mddPackages.value.plusOrMinus(status, allowed)
            )
            getMddPackages()
        }
    }

    // Keep uninstalled packages
    val kuPackages = MutableStateFlow(emptyList<String>())

    @RequiresApi(28)
    fun getKuPackages() {
        if (OwnDroidOrgHooks.isStaging()) {
            kuPackages.value = OwnDroidOrgHooks.getStagedPackagesWithFlag(OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED)
            return
        }
        ph.safeDpmCall {
            kuPackages.value = dpm.getKeepUninstalledPackages(dar)?.distinct() ?: emptyList()
        }
    }

    @RequiresApi(28)
    fun setPackageKu(packages: List<String>, status: Boolean) {
        if (OwnDroidOrgHooks.recordPackagesFlagIfStaging(packages, OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED, status)) {
            kuPackages.update { it.plusOrMinus(status, packages) }
            return
        }
        ph.safeDpmCall {
            val blocked = packages.filter {
                OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED)
            }
            if (blocked.isNotEmpty()) toastChannel.sendText("部分应用的卸载保留数据设置已由组织策略锁定")
            val allowed = packages.filterNot {
                OwnDroidOrgHooks.isPackageFlagLocked(it, OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED)
            }
            if (allowed.isEmpty()) return@safeDpmCall
            dpm.setKeepUninstalledPackages(
                dar, kuPackages.value.plusOrMinus(status, allowed)
            )
            getKuPackages()
        }
    }

    // Cross profile packages
    val cpPackages = MutableStateFlow(emptyList<String>())

    @RequiresApi(30)
    fun getCpPackages() = ph.safeDpmCall {
        cpPackages.value = dpm.getCrossProfilePackages(dar).toList()
    }

    @RequiresApi(30)
    fun setPackageCp(packages: List<String>, status: Boolean) = ph.safeDpmCall {
        dpm.setCrossProfilePackages(
            dar,
            cpPackages.value.plusOrMinus(status, packages).toSet()
        )
        getCpPackages()
    }

    // Cross-profile widget providers
    val cpwProviders = MutableStateFlow(emptyList<String>())
    fun getCpwProviders() = ph.safeDpmCall {
        cpwProviders.value = dpm.getCrossProfileWidgetProviders(dar).distinct()
    }

    fun setCpwProvider(packages: List<String>, status: Boolean) = ph.safeDpmCall {
        for (name in packages) {
            if (status) {
                dpm.addCrossProfileWidgetProvider(dar, name)
            } else {
                dpm.removeCrossProfileWidgetProvider(dar, name)
            }
        }
        getCpwProviders()
    }

    @RequiresApi(28)
    fun installExistingApp(name: String) = ph.safeDpmCall {
        val result = dpm.installExistingPackage(dar, name)
        toastChannel.sendStatus(result)
    }

    // Credential manager policy
    val cmPolicyState = MutableStateFlow(-1)
    val cmPackagesState = MutableStateFlow(emptyList<AppInfo>())

    @RequiresApi(34)
    fun getCmPolicy() = ph.safeDpmCall {
        val policy = dpm.credentialManagerPolicy
        if (policy != null) {
            cmPackagesState.value = policy.packageNames.distinct().map { getAppInfo(pm, it) }
        }
        cmPolicyState.value = policy?.policyType ?: -1
    }

    fun setCmPolicy(type: Int) {
        cmPolicyState.value = type
    }

    fun setCmPackage(packages: List<String>, status: Boolean) {
        cmPackagesState.update {
            updateAppInfoList(it, packages, status)
        }
    }

    @RequiresApi(34)
    fun applyCmPolicy() = ph.safeDpmCall {
        val type = cmPolicyState.value
        dpm.credentialManagerPolicy = if (type != -1 && cmPackagesState.value.isNotEmpty()) {
            PackagePolicy(type, cmPackagesState.value.map { it.name }.toSet())
        } else null
        getCmPolicy()
    }

    fun updateAppInfoList(
        origin: List<AppInfo>, input: List<String>, status: Boolean
    ): List<AppInfo> {
        return if (status) {
            (origin + input.map { getAppInfo(pm, it) }).distinctBy { it.name }
        } else {
            origin.filter { it.name !in input }
        }
    }

    // Permitted input method
    val pimAllowAll = MutableStateFlow(true)
    val pimPackages = MutableStateFlow(emptyList<AppInfo>())

    fun getPimPolicy() = ph.safeDpmCall {
        val packages = dpm.getPermittedInputMethods(dar)
        pimAllowAll.value = packages == null
        if (packages != null) pimPackages.value = packages.distinct().map { getAppInfo(pm, it) }
    }

    fun setPimAllowAll(state: Boolean) {
        pimAllowAll.value = state
    }

    fun setPimPackage(packages: List<String>, status: Boolean) {
        pimPackages.update {
            updateAppInfoList(it, packages, status)
        }
    }

    fun applyPimPolicy() = ph.safeDpmCall {
        val result = dpm.setPermittedInputMethods(
            dar, if (pimAllowAll.value) null else pimPackages.value.map { it.name }
        )
        toastChannel.sendStatus(result)
        getPimPolicy()
    }

    // Permitted accessibility services
    val pasAllowAll = MutableStateFlow(true)
    val pasPackages = MutableStateFlow(emptyList<AppInfo>())
    fun getPasPolicy() = ph.safeDpmCall {
        val packages = dpm.getPermittedAccessibilityServices(dar)
        pasAllowAll.value = packages == null
        if (packages != null) pasPackages.value = packages.distinct().map { getAppInfo(pm, it) }
    }

    fun setPasAllowAll(state: Boolean) {
        pasAllowAll.value = state
    }

    fun setPasPackage(packages: List<String>, status: Boolean) {
        pasPackages.update {
            updateAppInfoList(it, packages, status)
        }
    }

    fun applyPasPolicy() = ph.safeDpmCall {
        val result = dpm.setPermittedAccessibilityServices(
            dar, if (pasAllowAll.value) null else pasPackages.value.map { it.name }
        )
        toastChannel.sendStatus(result)
        getPasPolicy()
    }

    fun enableSystemApp(name: String) = ph.safeDpmCall {
        dpm.enableSystemApp(dar, name)
    }

    @RequiresApi(34)
    fun setDefaultDialer(name: String) = ph.safeDpmCall {
        val result = try {
            dpm.setDefaultDialerApplication(name)
            true
        } catch (e: IllegalArgumentException) {
            e.printStackTrace()
            false
        }
        toastChannel.sendStatus(result)
    }

    val allPackagesState = MutableStateFlow(emptyList<AppChooserEntry>())
    var getAllPkgJob: Job? = null

    fun getAllPackages() {
        if (getAllPkgJob?.isCompleted == false) return
        getAllPkgJob = viewModelScope.launch(Dispatchers.IO) {
            val apps = application.packageManager.getInstalledApplications(getInstalledAppsFlags)
            if (apps.size == allPackagesState.value.size) return@launch
            allPackagesState.value = emptyList()
            apps.sortBy { it.flags and ApplicationInfo.FLAG_SYSTEM }
            apps.forEach { app ->
                launch(Dispatchers.IO) {
                    val entry = getAppStatus(application, ph, app.packageName)
                    allPackagesState.update { it + entry }
                }
            }
        }
    }

    fun isDefaultSwitchView(): Boolean {
        return settingsRepo.data.appFeatureSwitchView
    }

    fun saveSwitchViewSetting(enabled: Boolean) {
        settingsRepo.update { it.appFeatureSwitchView = enabled }
    }
}
