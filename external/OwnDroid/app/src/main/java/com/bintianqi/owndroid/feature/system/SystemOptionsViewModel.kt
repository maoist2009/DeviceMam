package com.bintianqi.owndroid.feature.system

import android.app.Application
import android.os.Build.VERSION
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.lifecycle.ViewModel
import com.bintianqi.owndroid.OwnDroidOrgHooks
import com.bintianqi.owndroid.PrivilegeHelper
import com.bintianqi.owndroid.feature.settings.SettingsRepository
import com.bintianqi.owndroid.utils.PrivilegeStatus
import com.bintianqi.owndroid.utils.ShortcutSystemOption
import com.bintianqi.owndroid.utils.ShortcutUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

class SystemOptionsViewModel(
    val application: Application, val ph: PrivilegeHelper, val settingsRepo: SettingsRepository,
    val privilegeState: StateFlow<PrivilegeStatus>
) : ViewModel() {
    val optionsState = MutableStateFlow(SystemOptionsStatus())

    fun getSystemOptionsStatus() {
        if (OwnDroidOrgHooks.isStaging()) {
            optionsState.value = OwnDroidOrgHooks.buildStagedSystemOptionsStatus()
            return
        }
        ph.safeDpmCall {
            val privilege = privilegeState.value
            optionsState.value = SystemOptionsStatus(
                cameraDisabled = dpm.getCameraDisabled(null),
                screenCaptureDisabled = dpm.getScreenCaptureDisabled(null),
                statusBarDisabled = if (VERSION.SDK_INT >= 34 &&
                    privilege.run { device || (profile && !work && affiliated) }
                )
                    dpm.isStatusBarDisabled else false,
                autoTimeEnabled = if (VERSION.SDK_INT >= 30 && (privilege.device || privilege.org))
                    dpm.getAutoTimeEnabled(dar) else false,
                autoTimeZoneEnabled = if (VERSION.SDK_INT >= 30 && (privilege.device || privilege.org))
                    dpm.getAutoTimeZoneEnabled(dar) else false,
                autoTimeRequired = if (VERSION.SDK_INT < 30) dpm.autoTimeRequired else false,
                masterVolumeMuted = dpm.isMasterVolumeMuted(dar),
                backupServiceEnabled =
                    if (VERSION.SDK_INT >= 26) dpm.isBackupServiceEnabled(dar) else false,
                btContactSharingDisabled = if (privilege.work)
                    dpm.getBluetoothContactSharingDisabled(dar) else false,
                commonCriteriaMode =
                    if (VERSION.SDK_INT >= 30 && (privilege.device || privilege.org))
                        dpm.isCommonCriteriaModeEnabled(dar)
                    else false,
                usbSignalEnabled = if (VERSION.SDK_INT >= 31) dpm.isUsbDataSignalingEnabled else false,
                canDisableUsbSignal =
                    if (VERSION.SDK_INT >= 31) dpm.canUsbDataSignalingBeDisabled() else false,
                stayOnWhilePluggedIn =
                    Settings.Global.getInt(
                        application.contentResolver, Settings.Global.STAY_ON_WHILE_PLUGGED_IN
                    ) != 0
            )
        }
    }

    fun setCameraDisabled(disabled: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_camera_disabled", disabled)) {
            optionsState.update { it.copy(cameraDisabled = disabled) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_camera_disabled")) return@safeDpmCall
            dpm.setCameraDisabled(dar, disabled)
            ShortcutUtils.updateSystemOptionShortcuts(
                application, settingsRepo, ShortcutSystemOption.Camera, !disabled
            )
            optionsState.update { it.copy(cameraDisabled = dpm.getCameraDisabled(null)) }
        }
    }

    fun setScreenCaptureDisabled(disabled: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_screen_capture_disabled", disabled)) {
            optionsState.update { it.copy(screenCaptureDisabled = disabled) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_screen_capture_disabled")) return@safeDpmCall
            dpm.setScreenCaptureDisabled(dar, disabled)
            optionsState.update {
                it.copy(screenCaptureDisabled = dpm.getScreenCaptureDisabled(null))
            }
        }
    }

    fun setStatusBarDisabled(disabled: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_status_bar_disabled", disabled)) {
            optionsState.update { it.copy(statusBarDisabled = disabled) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_status_bar_disabled")) return@safeDpmCall
            val result = dpm.setStatusBarDisabled(dar, disabled)
            if (result) optionsState.update { it.copy(statusBarDisabled = disabled) }
        }
    }

    @RequiresApi(30)
    fun setAutoTimeEnabled(enabled: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_auto_time_enabled", enabled)) {
            optionsState.update { it.copy(autoTimeEnabled = enabled) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_auto_time_enabled")) return@safeDpmCall
            dpm.setAutoTimeEnabled(dar, enabled)
            optionsState.update { it.copy(autoTimeEnabled = dpm.getAutoTimeEnabled(dar)) }
        }
    }

    @RequiresApi(30)
    fun setAutoTimeZoneEnabled(enabled: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_auto_time_zone_enabled", enabled)) {
            optionsState.update { it.copy(autoTimeZoneEnabled = enabled) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_auto_time_zone_enabled")) return@safeDpmCall
            dpm.setAutoTimeZoneEnabled(dar, enabled)
            optionsState.update {
                it.copy(autoTimeZoneEnabled = dpm.getAutoTimeZoneEnabled(dar))
            }
        }
    }

    @Suppress("DEPRECATION")
    fun setAutoTimeRequired(required: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_auto_time_required", required)) {
            optionsState.update { it.copy(autoTimeRequired = required) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_auto_time_required")) return@safeDpmCall
            dpm.setAutoTimeRequired(dar, required)
            optionsState.update { it.copy(autoTimeRequired = dpm.autoTimeRequired) }
        }
    }

    fun setMasterVolumeMuted(muted: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_master_volume_muted", muted)) {
            optionsState.update { it.copy(masterVolumeMuted = muted) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_master_volume_muted")) return@safeDpmCall
            dpm.setMasterVolumeMuted(dar, muted)
            ShortcutUtils.updateSystemOptionShortcuts(
                application, settingsRepo, ShortcutSystemOption.Mute, muted
            )
            optionsState.update { it.copy(masterVolumeMuted = dpm.isMasterVolumeMuted(dar)) }
        }
    }

    @RequiresApi(26)
    fun setBackupServiceEnabled(enabled: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_backup_service_enabled", enabled)) {
            optionsState.update { it.copy(backupServiceEnabled = enabled) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_backup_service_enabled")) return@safeDpmCall
            dpm.setBackupServiceEnabled(dar, enabled)
            optionsState.update {
                it.copy(backupServiceEnabled = dpm.isBackupServiceEnabled(dar))
            }
        }
    }

    fun setBtContactSharingDisabled(disabled: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_bt_contact_sharing_disabled", disabled)) {
            optionsState.update { it.copy(btContactSharingDisabled = disabled) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_bt_contact_sharing_disabled")) return@safeDpmCall
            dpm.setBluetoothContactSharingDisabled(dar, disabled)
            optionsState.update {
                it.copy(btContactSharingDisabled = dpm.getBluetoothContactSharingDisabled(dar))
            }
        }
    }

    @RequiresApi(30)
    fun setCommonCriteriaModeEnabled(enabled: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_common_criteria_mode", enabled)) {
            optionsState.update { it.copy(commonCriteriaMode = enabled) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_common_criteria_mode")) return@safeDpmCall
            dpm.setCommonCriteriaModeEnabled(dar, enabled)
            optionsState.update {
                it.copy(commonCriteriaMode = dpm.isCommonCriteriaModeEnabled(dar))
            }
        }
    }

    @RequiresApi(31)
    fun setUsbSignalEnabled(enabled: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_usb_signal_enabled", enabled)) {
            optionsState.update { it.copy(usbSignalEnabled = enabled) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_usb_signal_enabled")) return@safeDpmCall
            dpm.isUsbDataSignalingEnabled = enabled
            optionsState.update { it.copy(usbSignalEnabled = dpm.isUsbDataSignalingEnabled) }
        }
    }

    fun setStayOnWhilePluggedIn(status: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging("sys_stay_on_while_plugged_in", status)) {
            optionsState.update { it.copy(stayOnWhilePluggedIn = status) }
            return
        }
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked("sys_stay_on_while_plugged_in")) return@safeDpmCall
            dpm.setGlobalSetting(
                dar, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, if (status) "15" else "0"
            )
            optionsState.update { it.copy(stayOnWhilePluggedIn = status) }
        }
    }

    fun getGlobalSettings(): Map<String, Boolean> {
        if (OwnDroidOrgHooks.isStaging()) return OwnDroidOrgHooks.getStagedSettingsMap(global = true)
        return globalSettings.associate {
            it.setting to (Settings.Global.getInt(application.contentResolver, it.setting, 0) == 1)
        }
    }

    fun setGlobalSetting(name: String, status: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging(name, status)) return
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked(name)) return@safeDpmCall
            dpm.setGlobalSetting(dar, name, if (status) "1" else "0")
        }
    }

    fun getSecureSettings(): Map<String, Boolean> {
        if (OwnDroidOrgHooks.isStaging()) return OwnDroidOrgHooks.getStagedSettingsMap(global = false)
        return secureSettings.associate {
            it.setting to (Settings.Secure.getInt(application.contentResolver, it.setting, 0) == 1)
        }
    }

    fun setSecureSetting(name: String, status: Boolean) {
        if (OwnDroidOrgHooks.recordSystemOptionIfStaging(name, status)) return
        ph.safeDpmCall {
            if (OwnDroidOrgHooks.isSystemOptionLocked(name)) return@safeDpmCall
            dpm.setSecureSetting(dar, name, if (status) "1" else "0")
        }
    }
}
