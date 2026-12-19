package com.bintianqi.owndroid.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import com.bintianqi.owndroid.AppContainer
import com.bintianqi.owndroid.R
import com.bintianqi.owndroid.feature.applications.AppChooserFilter
import com.bintianqi.owndroid.feature.applications.AppChooserMode
import com.bintianqi.owndroid.feature.applications.AppChooserScreen
import com.bintianqi.owndroid.feature.applications.AppChooserViewModel
import com.bintianqi.owndroid.feature.applications.AppDetailsViewModel
import com.bintianqi.owndroid.feature.applications.AppFeaturesViewModel
import com.bintianqi.owndroid.feature.applications.AppFilterState
import com.bintianqi.owndroid.feature.applications.AppGroupsScreen
import com.bintianqi.owndroid.feature.applications.AppPermissionsManagerScreen
import com.bintianqi.owndroid.feature.applications.ApplicationDetailsScreen
import com.bintianqi.owndroid.feature.applications.ApplicationsFeaturesScreen
import com.bintianqi.owndroid.feature.applications.ClearAppStorageScreen
import com.bintianqi.owndroid.feature.applications.CredentialManagerPolicyScreen
import com.bintianqi.owndroid.feature.applications.EditAppGroupScreen
import com.bintianqi.owndroid.feature.applications.EnableSystemAppScreen
import com.bintianqi.owndroid.feature.applications.InstallExistingAppScreen
import com.bintianqi.owndroid.feature.applications.ManagedConfigurationBooleanEditorScreen
import com.bintianqi.owndroid.feature.applications.ManagedConfigurationListEditorScreen
import com.bintianqi.owndroid.feature.applications.ManagedConfigurationScreen
import com.bintianqi.owndroid.feature.applications.ManagedConfigurationValueEditorScreen
import com.bintianqi.owndroid.feature.applications.ManagedConfigurationViewModel
import com.bintianqi.owndroid.feature.applications.PackageFunctionScreen
import com.bintianqi.owndroid.feature.applications.PermissionDetailScreen
import com.bintianqi.owndroid.feature.applications.PermissionManagerScreen
import com.bintianqi.owndroid.feature.applications.PermittedAsAndImPackagesScreen
import com.bintianqi.owndroid.feature.applications.SetDefaultDialerScreen
import com.bintianqi.owndroid.feature.applications.UninstallAppScreen
import com.bintianqi.owndroid.feature.network.AddApnSettingScreen
import com.bintianqi.owndroid.feature.network.AddPreferentialNetworkServiceConfigScreen
import com.bintianqi.owndroid.feature.network.AlwaysOnVpnPackageScreen
import com.bintianqi.owndroid.feature.network.NetworkLoggingScreen
import com.bintianqi.owndroid.feature.network.NetworkOptionsScreen
import com.bintianqi.owndroid.feature.network.NetworkScreen
import com.bintianqi.owndroid.feature.network.NetworkStatsScreen
import com.bintianqi.owndroid.feature.network.NetworkStatsViewerScreen
import com.bintianqi.owndroid.feature.network.OverrideApnScreen
import com.bintianqi.owndroid.feature.network.PreferentialNetworkServiceScreen
import com.bintianqi.owndroid.feature.network.PrivateDnsScreen
import com.bintianqi.owndroid.feature.network.RecommendedGlobalProxyScreen
import com.bintianqi.owndroid.feature.network.UpdateNetworkScreen
import com.bintianqi.owndroid.feature.network.WifiScreen
import com.bintianqi.owndroid.feature.network.WifiSecurityLevelScreen
import com.bintianqi.owndroid.feature.network.WifiSsidPolicyScreen
import com.bintianqi.owndroid.feature.password.KeyguardDisabledFeaturesScreen
import com.bintianqi.owndroid.feature.password.PasswordInfoScreen
import com.bintianqi.owndroid.feature.password.PasswordScreen
import com.bintianqi.owndroid.feature.password.RequiredPasswordComplexityScreen
import com.bintianqi.owndroid.feature.password.RequiredPasswordQualityScreen
import com.bintianqi.owndroid.feature.password.ResetPasswordScreen
import com.bintianqi.owndroid.feature.password.ResetPasswordTokenScreen
import com.bintianqi.owndroid.feature.privilege.AddDelegatedAdminScreen
import com.bintianqi.owndroid.feature.privilege.DelegatedAdminsScreen
import com.bintianqi.owndroid.feature.privilege.DhizukuServerSettingsScreen
import com.bintianqi.owndroid.feature.privilege.TransferOwnershipScreen
import com.bintianqi.owndroid.feature.privilege.WorkModesScreen
import com.bintianqi.owndroid.feature.settings.AboutScreen
import com.bintianqi.owndroid.feature.settings.ApiSettings
import com.bintianqi.owndroid.feature.settings.AppLockSettingsScreen
import com.bintianqi.owndroid.feature.settings.AppearanceScreen
import com.bintianqi.owndroid.feature.settings.ExportSettingsScreen
import com.bintianqi.owndroid.feature.settings.ImportSettingsScreen
import com.bintianqi.owndroid.feature.settings.NotificationsScreen
import com.bintianqi.owndroid.feature.settings.SettingsOptionsScreen
import com.bintianqi.owndroid.feature.settings.SettingsScreen
import com.bintianqi.owndroid.feature.settings.SettingsSyncScreen
import com.bintianqi.owndroid.feature.settings.SettingsViewModel
import com.bintianqi.owndroid.feature.settings.ShortcutSettingsScreen
import com.bintianqi.owndroid.feature.system.CaCertScreen
import com.bintianqi.owndroid.feature.system.ContentProtectionPolicyScreen
import com.bintianqi.owndroid.feature.system.DefaultInputMethodScreen
import com.bintianqi.owndroid.feature.system.DeviceInfoScreen
import com.bintianqi.owndroid.feature.system.DisableAccountManagementScreen
import com.bintianqi.owndroid.feature.system.FrpPolicyScreen
import com.bintianqi.owndroid.feature.system.HardwareMonitorScreen
import com.bintianqi.owndroid.feature.system.KeyguardScreen
import com.bintianqi.owndroid.feature.system.LockScreenInfoScreen
import com.bintianqi.owndroid.feature.system.LockTaskModeScreen
import com.bintianqi.owndroid.feature.system.MtePolicyScreen
import com.bintianqi.owndroid.feature.system.NearbyStreamingPolicyScreen
import com.bintianqi.owndroid.feature.system.PermissionPolicyScreen
import com.bintianqi.owndroid.feature.system.SecurityLoggingScreen
import com.bintianqi.owndroid.feature.system.SupportMessageScreen
import com.bintianqi.owndroid.feature.system.SystemOptionsScreen
import com.bintianqi.owndroid.feature.system.SystemScreen
import com.bintianqi.owndroid.feature.system.SystemUpdateScreen
import com.bintianqi.owndroid.feature.system.TimeScreen
import com.bintianqi.owndroid.feature.system.WipeDataScreen
import com.bintianqi.owndroid.feature.time_blocker.TimeBlockerEditScreen
import com.bintianqi.owndroid.feature.time_blocker.TimeBlockerScreen
import com.bintianqi.owndroid.feature.user_restriction.UserRestrictionEditorScreen
import com.bintianqi.owndroid.feature.user_restriction.UserRestrictionOptionsScreen
import com.bintianqi.owndroid.feature.user_restriction.UserRestrictionScreen
import com.bintianqi.owndroid.feature.users.AffiliationIdScreen
import com.bintianqi.owndroid.feature.users.ChangeUsernameScreen
import com.bintianqi.owndroid.feature.users.CreateUserScreen
import com.bintianqi.owndroid.feature.users.UserInfoScreen
import com.bintianqi.owndroid.feature.users.UserOperationScreen
import com.bintianqi.owndroid.feature.users.UserSessionMessageScreen
import com.bintianqi.owndroid.feature.users.UsersOptionsScreen
import com.bintianqi.owndroid.feature.users.UsersScreen
import com.bintianqi.owndroid.feature.work_profile.AddCrossProfileIntentFilterScreen
import com.bintianqi.owndroid.feature.work_profile.CreateWorkProfileScreen
import com.bintianqi.owndroid.feature.work_profile.CrossProfileIntentFilterPresetsScreen
import com.bintianqi.owndroid.feature.work_profile.CrossProfileIntentFilterScreen
import com.bintianqi.owndroid.feature.work_profile.DeleteWorkProfileScreen
import com.bintianqi.owndroid.feature.work_profile.SuspendPersonalAppScreen
import com.bintianqi.owndroid.feature.work_profile.WorkProfileScreen
import com.bintianqi.owndroid.ui.screen.HomeScreen
import com.bintianqi.owndroid.utils.viewModelFactory

/**
 * Nav3 provides a frequently-changing content key factory, which has broken our app several times,
 * so I prefer to use a custom and stable content key factory.
 */
inline fun <reified K: Destination> EntryProviderScope<Destination>.myEntry(
    metadata: Map<String, Any> = emptyMap(), noinline content: @Composable ((K) -> Unit)
) {
    entry({ it::class.qualifiedName!! }, metadata, content)
}

@Suppress("NewApi")
fun myEntryProvider(
    backstack: NavBackStack<NavKey>, appChooserVm: AppChooserViewModel,
    container: AppContainer,
    onExitRoot: (() -> Unit)? = null,
) = entryProvider {
    fun navigate(dest: Destination) {
        backstack += dest
    }

    fun navigateUp() {
        if (backstack.size > 1) {
            backstack.removeLastOrNull()
        } else {
            onExitRoot?.invoke()
        }
    }

    fun navigateToAppGroups() {
        navigate(Destination.AppGroups)
    }

    fun navigateAndPopAll(dest: Destination) {
        navigate(dest)
        repeat(backstack.size - 1) {
            backstack.removeFirstOrNull()
        }
    }

    fun choosePackage() {
        navigate(Destination.ApplicationsList(AppChooserMode.Choose))
    }

    fun chooseSinglePackage() {
        navigate(Destination.ApplicationsList(AppChooserMode.SingleChoose))
    }

    myEntry<Destination.Home> {
        HomeScreen(
            container.privilegeState, ::navigate
        )
    }
    myEntry<Destination.WorkingModes> {
        WorkModesScreen(viewModel(factory = container.viewModelFactory), it, ::navigateUp, {
            navigateAndPopAll(Destination.Home)
        }, {
            navigateAndPopAll(Destination.WorkingModes(false))
        }, ::navigate)
    }
    myEntry<Destination.DhizukuServerSettings> {
        DhizukuServerSettingsScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }

    myEntry<Destination.TransferOwnership> {
        TransferOwnershipScreen(
            viewModel(factory = container.viewModelFactory), ::navigateUp
        ) {
            navigateAndPopAll(Destination.WorkingModes(false))
        }
    }
    myEntry<Destination.DelegatedAdmins> {
        DelegatedAdminsScreen(
            viewModel(factory = container.viewModelFactory), ::navigateUp, ::navigate
        )
    }
    myEntry<Destination.DelegatedAdminDetails>(
        metadata = navParentKey<Destination.DelegatedAdmins>()
    ) {
        AddDelegatedAdminScreen(
            viewModel(factory = container.viewModelFactory),
            container.chosenPackage, ::chooseSinglePackage, ::navigateUp
        )
    }
    myEntry<Destination.DeviceInfo>(
        metadata = navParentKey<Destination.System>()
    ) {
        DeviceInfoScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.LockScreenInfo>(
        metadata = navParentKey<Destination.System>()
    ) {
        LockScreenInfoScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.SupportMessage>(
        metadata = navParentKey<Destination.System>()
    ) {
        SupportMessageScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }

    myEntry<Destination.System> {
        SystemScreen(viewModel(factory = container.viewModelFactory), ::navigateUp, ::navigate)
    }
    myEntry<Destination.SystemOptions> {
        SystemOptionsScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.Keyguard>(
        metadata = navParentKey<Destination.System>()
    ) {
        KeyguardScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.HardwareMonitor> {
        HardwareMonitorScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.DefaultInputMethod>(
        metadata = navParentKey<Destination.System>()
    ) {
        DefaultInputMethodScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.Time> {
        TimeScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.ContentProtectionPolicy>(
        metadata = navParentKey<Destination.System>()
    ) {
        ContentProtectionPolicyScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.PermissionPolicy>(
        metadata = navParentKey<Destination.System>()
    ) {
        PermissionPolicyScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.MtePolicy>(
        metadata = navParentKey<Destination.System>()
    ) {
        MtePolicyScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.NearbyStreamingPolicy>(
        metadata = navParentKey<Destination.System>()
    ) {
        NearbyStreamingPolicyScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.LockTaskMode> {
        LockTaskModeScreen(
            viewModel(factory = container.viewModelFactory),
            container.chosenPackage, ::chooseSinglePackage, ::choosePackage, ::navigateUp
        )
    }
    myEntry<Destination.CaCert> {
        CaCertScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.SecurityLogging> {
        SecurityLoggingScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.DisableAccountManagement>(
        metadata = navParentKey<Destination.System>()
    ) {
        DisableAccountManagementScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.FrpPolicy>(
        metadata = navParentKey<Destination.System>()
    ) {
        FrpPolicyScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.WipeData>(
        metadata = navParentKey<Destination.System>()
    ) {
        WipeDataScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.SystemUpdate> {
        SystemUpdateScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }

    myEntry<Destination.Network> {
        NetworkScreen(viewModel(factory = container.viewModelFactory), ::navigateUp, ::navigate)
    }
    myEntry<Destination.WiFi> {
        WifiScreen(
            viewModel(factory = container.viewModelFactory),
            ::navigate, ::navigateUp
        )
    }
    myEntry<Destination.UpdateNetwork>(
        metadata = navParentKey<Destination.WiFi>()
    ) {
        UpdateNetworkScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.WifiSecurityLevel>(
        metadata = navParentKey<Destination.WiFi>()
    ) {
        WifiSecurityLevelScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.WifiSsidPolicy>(
        metadata = navParentKey<Destination.WiFi>()
    ) {
        WifiSsidPolicyScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.NetworkOptions>(
        metadata = navParentKey<Destination.Network>()
    ) {
        NetworkOptionsScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.NetworkStats> {
        NetworkStatsScreen(
            viewModel(factory = container.viewModelFactory),
            ::chooseSinglePackage, container.chosenPackage, ::navigateUp
        ) {
            navigate(Destination.NetworkStatsViewer)
        }
    }
    myEntry<Destination.NetworkStatsViewer>(
        metadata = navParentKey<Destination.NetworkStats>()
    ) {
        NetworkStatsViewerScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.PrivateDns>(
        metadata = navParentKey<Destination.Network>()
    ) {
        PrivateDnsScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.AlwaysOnVpnPackage>(
        metadata = navParentKey<Destination.Network>()
    ) {
        AlwaysOnVpnPackageScreen(
            viewModel(factory = container.viewModelFactory), container.chosenPackage, ::chooseSinglePackage, ::navigateUp
        )
    }
    myEntry<Destination.RecommendedGlobalProxy>(
        metadata = navParentKey<Destination.Network>()
    ) {
        RecommendedGlobalProxyScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.NetworkLogging> {
        NetworkLoggingScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    //entry<Destination.WifiAuthKeypair> { WifiAuthKeypairScreen(::navigateUp) }
    myEntry<Destination.PreferentialNetworkService> {
        PreferentialNetworkServiceScreen(
            viewModel(factory = container.viewModelFactory), ::navigateUp, ::navigate
        )
    }
    myEntry<Destination.AddPreferentialNetworkServiceConfig>(
        metadata = navParentKey<Destination.PreferentialNetworkService>()
    ) {
        AddPreferentialNetworkServiceConfigScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.OverrideApn> {
        OverrideApnScreen(
            viewModel(factory = container.viewModelFactory), ::navigateUp
        ) { navigate(Destination.AddApnSetting) }
    }
    myEntry<Destination.AddApnSetting>(
        metadata = navParentKey<Destination.OverrideApn>()
    ) {
        AddApnSettingScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }

    myEntry<Destination.WorkProfile> {
        WorkProfileScreen(viewModel(factory = container.viewModelFactory), ::navigateUp, ::navigate)
    }
    myEntry<Destination.CreateWorkProfile> {
        CreateWorkProfileScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.SuspendPersonalApp>(
        metadata = navParentKey<Destination.WorkProfile>()
    ) {
        SuspendPersonalAppScreen(
            viewModel(factory = container.viewModelFactory), ::navigateUp
        )
    }
    myEntry<Destination.CrossProfileIntentFilter> {
        CrossProfileIntentFilterScreen(
            viewModel(factory = container.viewModelFactory), ::navigateUp, ::navigate
        )
    }
    myEntry<Destination.AddCrossProfileIntentFilter>(
        metadata = navParentKey<Destination.CrossProfileIntentFilter>()
    ) {
        AddCrossProfileIntentFilterScreen(it, viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.CrossProfileIntentFilterPresets>(
        metadata = navParentKey<Destination.CrossProfileIntentFilter>()
    ) {
        CrossProfileIntentFilterPresetsScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.DeleteWorkProfile>(
        metadata = navParentKey<Destination.WorkProfile>()
    ) {
        DeleteWorkProfileScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }

    myEntry<Destination.ApplicationsList> { params ->
        AppChooserScreen(
            params, appChooserVm
        ) { name ->
            if (params.mode == AppChooserMode.ListView) {
                if (name != null) {
                    navigate(Destination.ApplicationDetails(name))
                } else {
                    navigateUp()
                }
            } else {
                if (name != null) container.chosenPackage.trySend(name)
                navigateUp()
            }
        }
    }

    myEntry<Destination.ApplicationFeatures> {
        ApplicationsFeaturesScreen(
            viewModel(factory = container.viewModelFactory), ::navigateUp, ::navigate
        )
    }
    myEntry<Destination.ApplicationDetails> {
        ApplicationDetailsScreen(
            viewModel(
                factory = viewModelFactory {
                    AppDetailsViewModel(
                        it.packageName, container.app, container.privilegeHelper,
                        container.privilegeState, container.toastChannel
                    )
                }
            ), ::navigateUp, ::navigate
        )
    }
    myEntry<Destination.Suspend>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        PackageFunctionScreen(
            R.string.suspend, vm.suspendedPackages, vm::getSuspendedPackages,
            vm::setPackageSuspended, ::navigateUp, container.chosenPackage, ::choosePackage,
            ::navigateToAppGroups, container.appGroupsState, R.string.info_suspend_app,
            vm.allPackagesState, vm::getAllPackages,
            vm.isDefaultSwitchView(), vm::saveSwitchViewSetting,
            isLockedByOrg = { com.bintianqi.owndroid.OwnDroidOrgHooks.isPackageFlagLocked(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_SUSPEND) },
            getRecommendedHint = { com.bintianqi.owndroid.OwnDroidOrgHooks.getPackageFlagRecommendedHint(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_SUSPEND) },
        )
    }
    myEntry<Destination.Hide>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        PackageFunctionScreen(
            R.string.hide, vm.hiddenPackages, vm::getHiddenPackages, vm::setPackageHidden,
            ::navigateUp, container.chosenPackage, ::choosePackage, ::navigateToAppGroups,
            container.appGroupsState, null, vm.allPackagesState, vm::getAllPackages,
            vm.isDefaultSwitchView(), vm::saveSwitchViewSetting,
            isLockedByOrg = { com.bintianqi.owndroid.OwnDroidOrgHooks.isPackageFlagLocked(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_HIDE) },
            getRecommendedHint = { com.bintianqi.owndroid.OwnDroidOrgHooks.getPackageFlagRecommendedHint(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_HIDE) },
        )
    }
    myEntry<Destination.BlockUninstall>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        PackageFunctionScreen(
            R.string.block_uninstall, vm.ubPackages, vm::getUbPackages, vm::setPackageUb,
            ::navigateUp, container.chosenPackage, ::choosePackage, ::navigateToAppGroups,
            container.appGroupsState, null, vm.allPackagesState, vm::getAllPackages,
            vm.isDefaultSwitchView(), vm::saveSwitchViewSetting,
            isLockedByOrg = { com.bintianqi.owndroid.OwnDroidOrgHooks.isPackageFlagLocked(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL) },
            getRecommendedHint = { com.bintianqi.owndroid.OwnDroidOrgHooks.getPackageFlagRecommendedHint(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL) },
        )
    }
    myEntry<Destination.DisableUserControl>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        PackageFunctionScreen(
            R.string.disable_user_control, vm.ucdPackages, vm::getUcdPackages,
            vm::setPackageUcd, ::navigateUp, container.chosenPackage, ::choosePackage,
            ::navigateToAppGroups, container.appGroupsState, R.string.info_disable_user_control,
            vm.allPackagesState, vm::getAllPackages,
            vm.isDefaultSwitchView(), vm::saveSwitchViewSetting,
            isLockedByOrg = { com.bintianqi.owndroid.OwnDroidOrgHooks.isPackageFlagLocked(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL) },
            getRecommendedHint = { com.bintianqi.owndroid.OwnDroidOrgHooks.getPackageFlagRecommendedHint(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL) },
        )
    }
    myEntry<Destination.AppPermissionsManager>(
        metadata = navParentKey<Destination.ApplicationDetails>()
    ) {
        AppPermissionsManagerScreen(
            viewModel(), ::navigateUp
        )
    }
    myEntry<Destination.PermissionManager>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        PermissionManagerScreen(viewModel(factory = container.viewModelFactory), ::navigate, ::navigateUp)
    }
    myEntry<Destination.PermissionDetail>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        PermissionDetailScreen(
            viewModel(factory = container.viewModelFactory), ::navigateUp
        )
    }
    myEntry<Destination.DisableMeteredData>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        PackageFunctionScreen(
            R.string.disable_metered_data, vm.mddPackages, vm::getMddPackages,
            vm::setPackageMdd, ::navigateUp, container.chosenPackage, ::choosePackage,
            ::navigateToAppGroups, container.appGroupsState, null,
            vm.allPackagesState, vm::getAllPackages,
            vm.isDefaultSwitchView(), vm::saveSwitchViewSetting,
            AppChooserFilter(usesInternet = true),
            isLockedByOrg = { com.bintianqi.owndroid.OwnDroidOrgHooks.isPackageFlagLocked(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA) },
            getRecommendedHint = { com.bintianqi.owndroid.OwnDroidOrgHooks.getPackageFlagRecommendedHint(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA) },
        )
    }
    myEntry<Destination.ClearAppStorage>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        ClearAppStorageScreen(
            viewModel(factory = container.viewModelFactory), container.chosenPackage, ::chooseSinglePackage, ::navigateUp
        )
    }
    myEntry<Destination.UninstallApp>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        UninstallAppScreen(
            vm, container.chosenPackage, ::chooseSinglePackage, ::navigateUp
        )
    }
    myEntry<Destination.KeepUninstalledPackages>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        PackageFunctionScreen(
            R.string.keep_uninstalled_packages, vm.kuPackages, vm::getKuPackages,
            vm::setPackageKu, ::navigateUp, container.chosenPackage, ::choosePackage,
            ::navigateToAppGroups, container.appGroupsState, R.string.info_keep_uninstalled_apps,
            vm.allPackagesState, vm::getAllPackages,
            vm.isDefaultSwitchView(), vm::saveSwitchViewSetting,
            isLockedByOrg = { com.bintianqi.owndroid.OwnDroidOrgHooks.isPackageFlagLocked(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED) },
            getRecommendedHint = { com.bintianqi.owndroid.OwnDroidOrgHooks.getPackageFlagRecommendedHint(it, com.workguard.orgpolicy.OrgPolicyLockStore.PKG_FLAG_KEEP_UNINSTALLED) },
        )
    }
    myEntry<Destination.InstallExistingApp>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        InstallExistingAppScreen(
            vm, container.chosenPackage, ::chooseSinglePackage, ::navigateUp
        )
    }
    myEntry<Destination.CrossProfilePackages>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        PackageFunctionScreen(
            R.string.cross_profile_apps, vm.cpPackages,
            vm::getCpPackages, vm::setPackageCp, ::navigateUp, container.chosenPackage,
            ::choosePackage, ::navigateToAppGroups, container.appGroupsState, null,
            vm.allPackagesState, vm::getAllPackages,
            vm.isDefaultSwitchView(), vm::saveSwitchViewSetting
        )
    }
    myEntry<Destination.CrossProfileWidgetProviders>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        PackageFunctionScreen(
            R.string.cross_profile_widget, vm.cpwProviders,
            vm::getCpwProviders, vm::setCpwProvider, ::navigateUp, container.chosenPackage,
            ::choosePackage, ::navigateToAppGroups, container.appGroupsState, null,
            vm.allPackagesState, vm::getAllPackages,
            vm.isDefaultSwitchView(), vm::saveSwitchViewSetting
        )
    }
    myEntry<Destination.CredentialManagerPolicy>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        CredentialManagerPolicyScreen(
            vm, container.chosenPackage, ::choosePackage, ::navigateUp
        )
    }
    myEntry<Destination.PermittedAccessibilityServices>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        PermittedAsAndImPackagesScreen(
            R.string.permitted_accessibility_services,
            R.string.system_accessibility_always_allowed, container.chosenPackage, ::choosePackage,
            vm.pasAllowAll, vm.pasPackages, vm::getPasPolicy, vm::setPasAllowAll, vm::setPasPackage,
            vm::applyPasPolicy, ::navigateUp
        )
    }
    myEntry<Destination.PermittedInputMethods>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        PermittedAsAndImPackagesScreen(
            R.string.permitted_ime, R.string.system_ime_always_allowed,
            container.chosenPackage, ::choosePackage, vm.pimAllowAll, vm.pimPackages,
            vm::getPimPolicy, vm::setPimAllowAll,
            vm::setPimPackage, vm::applyPimPolicy, ::navigateUp
        )
    }
    myEntry<Destination.EnableSystemApp>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        EnableSystemAppScreen(
            container.chosenPackage, {
                navigate(
                    Destination.ApplicationsList(
                        AppChooserMode.SingleChoose, AppChooserFilter(
                            userApps = AppFilterState.No, installed = AppFilterState.No
                        )
                    )
                )
            }, vm::enableSystemApp, ::navigateUp
        )
    }
    myEntry<Destination.SetDefaultDialer>(
        metadata = navParentKey<Destination.ApplicationFeatures>()
    ) {
        val vm = viewModel<AppFeaturesViewModel>(factory = container.viewModelFactory)
        SetDefaultDialerScreen(
            container.chosenPackage, ::chooseSinglePackage, vm::setDefaultDialer, ::navigateUp
        )
    }
    myEntry<Destination.ManagedConfiguration> {
        ManagedConfigurationScreen(
            viewModel(factory = viewModelFactory {
                ManagedConfigurationViewModel(
                    it.packageName, container.app, container.privilegeHelper, container.toastChannel
                )
            }), ::navigateUp, ::navigate
        )
    }
    myEntry<Destination.ManagedConfigurationValueEditor>(
        metadata = navParentKey<Destination.ManagedConfiguration>()
    ) {
        ManagedConfigurationValueEditorScreen(viewModel(), it.id, it.isInt, ::navigateUp)
    }
    myEntry<Destination.ManagedConfigurationBooleanEditor>(
        metadata = navParentKey<Destination.ManagedConfiguration>()
    ) {
        ManagedConfigurationBooleanEditorScreen(viewModel(), it.id, ::navigateUp)
    }
    myEntry<Destination.ManagedConfigurationListEditor>(
        metadata = navParentKey<Destination.ManagedConfiguration>()
    ) {
        ManagedConfigurationListEditorScreen(viewModel(), it.id, ::navigateUp)
    }
    myEntry<Destination.AppGroups> {
        AppGroupsScreen(
            viewModel(factory = container.viewModelFactory),
            { navigate(Destination.EditAppGroup) },
            ::navigateUp
        )
    }
    myEntry<Destination.EditAppGroup>(
        metadata = navParentKey<Destination.AppGroups>()
    ) {
        EditAppGroupScreen(
            viewModel(factory = container.viewModelFactory), ::navigateUp, ::choosePackage, container.chosenPackage
        )
    }

    myEntry<Destination.UserRestriction> {
        UserRestrictionScreen(
            viewModel(factory = container.viewModelFactory), ::navigateUp, ::navigate
        )
    }
    myEntry<Destination.UserRestrictionEditor>(
        metadata = navParentKey<Destination.UserRestriction>()
    ) {
        UserRestrictionEditorScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.UserRestrictionOptions>(
        metadata = navParentKey<Destination.UserRestriction>()
    ) {
        UserRestrictionOptionsScreen(it, viewModel(factory = container.viewModelFactory), ::navigateUp)
    }

    myEntry<Destination.Users> {
        UsersScreen(viewModel(factory = container.viewModelFactory), ::navigateUp, ::navigate)
    }
    myEntry<Destination.UserInfo>(
        metadata = navParentKey<Destination.Users>()
    ) {
        UserInfoScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.UsersOptions>(
        metadata = navParentKey<Destination.Users>()
    ) {
        UsersOptionsScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.UserOperation>(
        metadata = navParentKey<Destination.Users>()
    ) {
        UserOperationScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.CreateUser>(
        metadata = navParentKey<Destination.Users>()
    ) {
        CreateUserScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.ChangeUsername>(
        metadata = navParentKey<Destination.Users>()
    ) {
        ChangeUsernameScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.UserSessionMessage>(
        metadata = navParentKey<Destination.Users>()
    ) {
        UserSessionMessageScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.AffiliationId>(
        metadata = navParentKey<Destination.Users>()
    ) {
        AffiliationIdScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }

    myEntry<Destination.Password> {
        PasswordScreen(viewModel(factory = container.viewModelFactory), ::navigateUp, ::navigate)
    }
    myEntry<Destination.PasswordInfo>(
        metadata = navParentKey<Destination.Password>()
    ) {
        PasswordInfoScreen(
            viewModel(factory = container.viewModelFactory), ::navigateUp
        )
    }
    myEntry<Destination.ResetPasswordToken>(
        metadata = navParentKey<Destination.Password>()
    ) {
        ResetPasswordTokenScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.ResetPassword>(
        metadata = navParentKey<Destination.Password>()
    ) {
        ResetPasswordScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.RequiredPasswordComplexity>(
        metadata = navParentKey<Destination.Password>()
    ) {
        RequiredPasswordComplexityScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.KeyguardDisabledFeatures>(
        metadata = navParentKey<Destination.Password>()
    ) {
        KeyguardDisabledFeaturesScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.RequiredPasswordQuality>(
        metadata = navParentKey<Destination.Password>()
    ) {
        RequiredPasswordQualityScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }

    myEntry<Destination.TimeBlocker> {
        TimeBlockerScreen(viewModel(factory = container.viewModelFactory), ::navigate, ::navigateUp)
    }
    myEntry<Destination.TimeBlockerEdit>(
        metadata = navParentKey<Destination.TimeBlocker>()
    ) { params ->
        TimeBlockerEditScreen(
            params.ruleId, viewModel(factory = container.viewModelFactory), container.chosenPackage, ::chooseSinglePackage, ::navigateUp
        )
    }

    myEntry<Destination.Settings> {
        SettingsScreen(viewModel(factory = container.viewModelFactory), ::navigate, ::navigateUp)
    }
    myEntry<Destination.SettingsOptions>(
        metadata = navParentKey<Destination.Settings>()
    ) {
        SettingsOptionsScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.AppearanceSettings>(
        metadata = navParentKey<Destination.Settings>()
    ) {
        AppearanceScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.ShortcutSettings>(
        metadata = navParentKey<Destination.Settings>()
    ) {
        ShortcutSettingsScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.AppLockSettings>(
        metadata = navParentKey<Destination.Settings>()
    ) {
        AppLockSettingsScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.SettingsSync>(
        metadata = navParentKey<Destination.Settings>()
    ) {
        SettingsSyncScreen(viewModel(factory = container.viewModelFactory), ::navigate, ::navigateUp)
    }
    myEntry<Destination.ApiSettings>(
        metadata = navParentKey<Destination.Settings>()
    ) {
        ApiSettings(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.ExportSettings>(
        metadata = navParentKey<Destination.Settings>()
    ) {
        val vm = viewModel<SettingsViewModel>(factory = container.viewModelFactory)
        val qrBitmap by vm.syncQrBitmap.collectAsState()
        val exportSummary by vm.syncExportSummary.collectAsState()
        ExportSettingsScreen(qrBitmap, exportSummary, ::navigateUp)
    }
    myEntry<Destination.ImportSettings>(
        metadata = navParentKey<Destination.Settings>()
    ) {
        ImportSettingsScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.NotificationSettings>(
        metadata = navParentKey<Destination.Settings>()
    ) {
        NotificationsScreen(viewModel(factory = container.viewModelFactory), ::navigateUp)
    }
    myEntry<Destination.About> { AboutScreen(::navigateUp) }
}
