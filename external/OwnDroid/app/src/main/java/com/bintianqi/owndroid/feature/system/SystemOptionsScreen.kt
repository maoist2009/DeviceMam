package com.bintianqi.owndroid.feature.system

import android.os.Build.VERSION
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme.typography
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bintianqi.owndroid.OwnDroidOrgHooks
import com.bintianqi.owndroid.R
import com.bintianqi.owndroid.ui.LockableSwitchItem
import com.bintianqi.owndroid.ui.MyScaffold
import com.bintianqi.owndroid.ui.Notes
import com.bintianqi.owndroid.utils.HorizontalPadding
import com.workguard.orgpolicy.OrgPolicyLockStore

@Composable
fun SystemOptionsScreen(vm: SystemOptionsViewModel, onNavigateUp: () -> Unit) {
    val rawPrivilege by vm.privilegeState.collectAsStateWithLifecycle()
    val privilege = OwnDroidOrgHooks.effectivePrivilege(rawPrivilege)
    val status by vm.optionsState.collectAsStateWithLifecycle()
    val globalSettingsStatus = remember { mutableStateMapOf<String, Boolean>() }
    val secureSettingsStatus = remember { mutableStateMapOf<String, Boolean>() }
    val lockState by OrgPolicyLockStore.state.collectAsStateWithLifecycle()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current

    fun isOptLocked(key: String) =
        !OwnDroidOrgHooks.isStaging() && lockState.activePolicyId.isNotBlank() && lockState.lockedSystemOptions.containsKey(key)

    fun matches(titleRes: Int, key: String): Boolean {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) return true
        return key.lowercase().contains(q) || context.getString(titleRes).lowercase().contains(q)
    }

    LaunchedEffect(Unit) {
        vm.getSystemOptionsStatus()
        if (privilege.device) {
            globalSettingsStatus.putAll(vm.getGlobalSettings())
            secureSettingsStatus.putAll(vm.getSecureSettings())
        }
    }
    MyScaffold(R.string.options, onNavigateUp, 0.dp) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = HorizontalPadding, vertical = 8.dp)
                .testTag("owndroid_system_options_search"),
            placeholder = { Text("搜索系统选项名称或 Key (如 camera / usb / adb)...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Clear, contentDescription = "清除搜索")
                    }
                }
            },
            singleLine = true,
        )
        if (matches(R.string.disable_cam, "sys_camera_disabled")) {
            LockableSwitchItem(
                R.string.disable_cam, status.cameraDisabled, isOptLocked("sys_camera_disabled"),
                vm::setCameraDisabled, R.drawable.no_photography_fill0
            )
        }
        if (matches(R.string.disable_screen_capture, "sys_screen_capture_disabled")) {
            LockableSwitchItem(
                R.string.disable_screen_capture, status.screenCaptureDisabled,
                isOptLocked("sys_screen_capture_disabled"), vm::setScreenCaptureDisabled,
                R.drawable.screenshot_fill0
            )
        }
        if (VERSION.SDK_INT >= 34 && privilege.run { device || (profile && !work && affiliated) } &&
            matches(R.string.disable_status_bar, "sys_status_bar_disabled")
        ) {
            LockableSwitchItem(
                R.string.disable_status_bar, status.statusBarDisabled,
                isOptLocked("sys_status_bar_disabled"), vm::setStatusBarDisabled,
                R.drawable.notifications_fill0
            )
        }
        if (privilege.device || privilege.org) {
            if (VERSION.SDK_INT >= 30) {
                if (matches(R.string.auto_time, "sys_auto_time_enabled")) {
                    LockableSwitchItem(
                        R.string.auto_time, status.autoTimeEnabled, isOptLocked("sys_auto_time_enabled"),
                        vm::setAutoTimeEnabled, R.drawable.schedule_fill0
                    )
                }
                if (matches(R.string.auto_timezone, "sys_auto_time_zone_enabled")) {
                    LockableSwitchItem(
                        R.string.auto_timezone, status.autoTimeZoneEnabled,
                        isOptLocked("sys_auto_time_zone_enabled"), vm::setAutoTimeZoneEnabled,
                        R.drawable.globe_fill0
                    )
                }
            } else {
                if (matches(R.string.require_auto_time, "sys_auto_time_required")) {
                    LockableSwitchItem(
                        R.string.require_auto_time, status.autoTimeRequired,
                        isOptLocked("sys_auto_time_required"), vm::setAutoTimeRequired,
                        R.drawable.schedule_fill0
                    )
                }
            }
        }
        if (!privilege.work && matches(R.string.master_mute, "sys_master_volume_muted")) LockableSwitchItem(
            R.string.master_mute,
            status.masterVolumeMuted, isOptLocked("sys_master_volume_muted"),
            vm::setMasterVolumeMuted, R.drawable.volume_off_fill0
        )
        if (VERSION.SDK_INT >= 26 && matches(R.string.backup_service, "sys_backup_service_enabled")) {
            LockableSwitchItem(
                R.string.backup_service, state = status.backupServiceEnabled,
                lockedByOrg = isOptLocked("sys_backup_service_enabled"),
                onCheckedChange = vm::setBackupServiceEnabled,
                icon = R.drawable.backup_fill0
            )
            Notes(R.string.info_backup_service, HorizontalPadding)
            Spacer(Modifier.height(10.dp))
        }
        if (VERSION.SDK_INT >= 24 && privilege.work &&
            matches(R.string.disable_bt_contact_share, "sys_bt_contact_sharing_disabled")
        ) {
            LockableSwitchItem(
                R.string.disable_bt_contact_share, status.btContactSharingDisabled,
                isOptLocked("sys_bt_contact_sharing_disabled"), vm::setBtContactSharingDisabled,
                R.drawable.account_circle_fill0
            )
        }
        if (VERSION.SDK_INT >= 30 && (privilege.device || privilege.org) &&
            matches(R.string.common_criteria_mode, "sys_common_criteria_mode")
        ) {
            LockableSwitchItem(
                R.string.common_criteria_mode,
                state = status.commonCriteriaMode,
                lockedByOrg = isOptLocked("sys_common_criteria_mode"),
                onCheckedChange = vm::setCommonCriteriaModeEnabled,
                icon = R.drawable.security_fill0
            )
            Notes(R.string.info_common_criteria_mode, HorizontalPadding)
            Spacer(Modifier.height(10.dp))
        }
        if (VERSION.SDK_INT >= 31 && (privilege.device || privilege.org) && status.canDisableUsbSignal &&
            matches(R.string.enable_usb_signal, "sys_usb_signal_enabled")
        ) {
            LockableSwitchItem(
                R.string.enable_usb_signal, status.usbSignalEnabled,
                isOptLocked("sys_usb_signal_enabled"), vm::setUsbSignalEnabled,
                R.drawable.usb_fill0
            )
        }
        if (matches(R.string.stay_on_while_plugged_in, "sys_stay_on_while_plugged_in")) {
            LockableSwitchItem(
                R.string.stay_on_while_plugged_in, status.stayOnWhilePluggedIn,
                isOptLocked("sys_stay_on_while_plugged_in"), vm::setStayOnWhilePluggedIn,
                R.drawable.mobile_phone_fill0
            )
        }
        if (privilege.device && !privilege.dhizuku) {
            globalSettings.filter { matches(it.name, it.setting) }.forEach {
                val locked = isOptLocked(it.setting)
                LockableSwitchItem(
                    it.name, globalSettingsStatus[it.setting] ?: false, locked,
                    { state ->
                        if (!locked) {
                            vm.setGlobalSetting(it.setting, state)
                            globalSettingsStatus[it.setting] = state
                        }
                    },
                    it.icon
                )
            }
            secureSettings.filter { matches(it.name, it.setting) }.forEach {
                val locked = isOptLocked(it.setting)
                LockableSwitchItem(
                    it.name, secureSettingsStatus[it.setting] ?: false, locked,
                    { state ->
                        if (!locked) {
                            vm.setSecureSetting(it.setting, state)
                            secureSettingsStatus[it.setting] = state
                        }
                    },
                    it.icon
                )
            }
        }
        if (VERSION.SDK_INT < 34 && privilege.run { device || (profile && !work && affiliated) } &&
            matches(R.string.status_bar, "sys_status_bar_disabled")
        ) {
            val statusBarLocked = isOptLocked("sys_status_bar_disabled")
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = HorizontalPadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.status_bar), style = typography.titleMedium)
                Button(
                    { vm.setStatusBarDisabled(true) },
                    Modifier.padding(horizontal = 4.dp),
                    enabled = !statusBarLocked
                ) {
                    Text(stringResource(R.string.disable))
                }
                Button(
                    { vm.setStatusBarDisabled(false) },
                    enabled = !statusBarLocked
                ) {
                    Text(stringResource(R.string.enable))
                }
            }
        }
    }
}
