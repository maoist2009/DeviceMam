package com.bintianqi.owndroid

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.workguard.orgpolicy.OrgPolicyLockStore

class ApiReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val requestKey = intent.getStringExtra("key")
        var log = "OwnDroid API request received. action: ${intent.action}"
        val container = OwnDroidInitializer.getContainer(context)
        val apiSettings = container.settingsRepo.data.api
        if (apiSettings.enabled && apiSettings.key == requestKey) {
            val app = intent.getStringExtra("package")
            val permission = intent.getStringExtra("permission")
            val restriction = intent.getStringExtra("restriction")
            if (!app.isNullOrEmpty()) log += "\npackage: $app"
            if (!permission.isNullOrEmpty()) log += "\npermission: $permission"
            val action = intent.action?.removePrefix("com.bintianqi.owndroid.action.")
            fun isFlagLocked(flag: String): Boolean = !app.isNullOrBlank() && OrgPolicyLockStore.isPackageFlagLockedByOrg(app, flag)
            fun isActionLocked(): Boolean = !app.isNullOrBlank() && OrgPolicyLockStore.isPackageActionLockedByOrg(app)
            try {
                container.privilegeHelper.safeDpmCall {
                    @SuppressWarnings("NewApi")
                    when (action) {
                        "HIDE" -> if (isFlagLocked(OrgPolicyLockStore.PKG_FLAG_HIDE)) log += "\nBlocked by org policy" else dpm.setApplicationHidden(dar, app, true)
                        "UNHIDE" -> if (isFlagLocked(OrgPolicyLockStore.PKG_FLAG_HIDE)) log += "\nBlocked by org policy" else dpm.setApplicationHidden(dar, app, false)
                        "SUSPEND" -> if (isFlagLocked(OrgPolicyLockStore.PKG_FLAG_SUSPEND)) log += "\nBlocked by org policy" else dpm.setPackagesSuspended(dar, arrayOf(app), true)
                        "UNSUSPEND" -> if (isFlagLocked(OrgPolicyLockStore.PKG_FLAG_SUSPEND)) log += "\nBlocked by org policy" else dpm.setPackagesSuspended(dar, arrayOf(app), false)
                        "DISABLE_METERED_DATA" -> {
                            if (isFlagLocked(OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA)) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setMeteredDataDisabledPackages(
                                    dar, dpm.getMeteredDataDisabledPackages(dar) + app
                                )
                            }
                        }
                        "ENABLE_METERED_DATA" -> {
                            if (isFlagLocked(OrgPolicyLockStore.PKG_FLAG_DISABLE_METERED_DATA)) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setMeteredDataDisabledPackages(
                                    dar, dpm.getMeteredDataDisabledPackages(dar).filter { it != app }
                                )
                            }
                        }
                        "DISABLE_USER_CONTROL" -> {
                            if (isFlagLocked(OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL)) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setUserControlDisabledPackages(
                                    dar, (dpm.getUserControlDisabledPackages(dar) + app).filterNotNull().distinct()
                                )
                            }
                        }
                        "ENABLE_USER_CONTROL" -> {
                            if (isFlagLocked(OrgPolicyLockStore.PKG_FLAG_DISABLE_USER_CONTROL)) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setUserControlDisabledPackages(
                                    dar, dpm.getUserControlDisabledPackages(dar).filter { it != app }
                                )
                            }
                        }

                        "BLOCK_UNINSTALL" -> {
                            if (isFlagLocked(OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL)) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setUninstallBlocked(dar, app, true)
                            }
                        }
                        "UNBLOCK_UNINSTALL" -> {
                            if (isFlagLocked(OrgPolicyLockStore.PKG_FLAG_BLOCK_UNINSTALL)) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setUninstallBlocked(dar, app, false)
                            }
                        }

                        "CLEAR_APP_STORAGE" -> {
                            if (isActionLocked()) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.clearApplicationUserData(
                                    dar, app!!, context.mainExecutor, { _, _ -> }
                                )
                            }
                        }

                        "ADD_USER_RESTRICTION" -> {
                            dpm.addUserRestriction(dar, restriction)
                        }

                        "CLEAR_USER_RESTRICTION" -> {
                            if (!restriction.isNullOrBlank() && OrgPolicyLockStore.isRestrictionLockedByOrg(restriction)) {
                                log += "\nRestriction $restriction locked by org policy"
                            } else {
                                dpm.clearUserRestriction(dar, restriction)
                            }
                        }

                        "SET_PERMISSION_DEFAULT" -> {
                            val permLocked = !app.isNullOrBlank() && !permission.isNullOrBlank() &&
                                OrgPolicyLockStore.isPackagePermissionLockedByOrg(app, permission)
                            if (isActionLocked() || permLocked) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setPermissionGrantState(
                                    dar, app!!, permission!!,
                                    DevicePolicyManager.PERMISSION_GRANT_STATE_DEFAULT
                                )
                            }
                        }

                        "SET_PERMISSION_GRANTED" -> {
                            val permLocked = !app.isNullOrBlank() && !permission.isNullOrBlank() &&
                                OrgPolicyLockStore.isPackagePermissionLockedByOrg(app, permission)
                            if (permLocked) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setPermissionGrantState(
                                    dar, app!!, permission!!,
                                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
                                )
                            }
                        }

                        "SET_PERMISSION_DENIED" -> {
                            val permLocked = !app.isNullOrBlank() && !permission.isNullOrBlank() &&
                                OrgPolicyLockStore.isPackagePermissionLockedByOrg(app, permission)
                            if (isActionLocked() || permLocked) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setPermissionGrantState(
                                    dar, app!!, permission!!,
                                    DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED
                                )
                            }
                        }

                        "LOCK" -> {
                            dpm.lockNow()
                        }

                        "REBOOT" -> {
                            if (OrgPolicyLockStore.reloadFromDisk().activePolicyId.isNotBlank()) {
                                log += "\nReboot blocked under active org policy"
                            } else {
                                dpm.reboot(dar)
                            }
                        }

                        "SET_CAMERA_DISABLED" -> {
                            if (OrgPolicyLockStore.isSystemOptionLockedByOrg("sys_camera_disabled")) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setCameraDisabled(dar, true)
                            }
                        }

                        "SET_CAMERA_ENABLED" -> {
                            if (OrgPolicyLockStore.isSystemOptionLockedByOrg("sys_camera_disabled")) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setCameraDisabled(dar, false)
                            }
                        }

                        "SET_USB_DISABLED" -> {
                            if (OrgPolicyLockStore.isSystemOptionLockedByOrg("sys_usb_signal_enabled")) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.isUsbDataSignalingEnabled = false
                            }
                        }

                        "SET_USB_ENABLED" -> {
                            if (OrgPolicyLockStore.isSystemOptionLockedByOrg("sys_usb_signal_enabled")) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.isUsbDataSignalingEnabled = true
                            }
                        }

                        "SET_SCREEN_CAPTURE_DISABLED" -> {
                            if (OrgPolicyLockStore.isSystemOptionLockedByOrg("sys_screen_capture_disabled")) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setScreenCaptureDisabled(dar, true)
                            }
                        }

                        "SET_SCREEN_CAPTURE_ENABLED" -> {
                            if (OrgPolicyLockStore.isSystemOptionLockedByOrg("sys_screen_capture_disabled")) {
                                log += "\nBlocked by org policy"
                            } else {
                                dpm.setScreenCaptureDisabled(dar, false)
                            }
                        }

                        else -> {
                            log += "\nInvalid action"
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                val message = (e::class.qualifiedName ?: "Exception") + ": " + (e.message ?: "")
                log += "\n$message"
            }
        } else {
            log += "\nUnauthorized"
        }
        Log.d(TAG, log)
    }

    companion object {
        private const val TAG = "API"
    }
}
