package com.example.admin

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.bintianqi.owndroid.ActivationService
import com.workguard.orgpolicy.BridgeActionResult
import com.workguard.orgpolicy.OrgBridgeRegistry
import rikka.shizuku.Shizuku

data class ShizukuStatus(
    val isInstalled: Boolean,
    val isRunning: Boolean,
    val hasPermission: Boolean,
    val version: Int
)

data class ShizukuCommandResult(
    val success: Boolean,
    val exitCode: Int,
    val output: String,
    val error: String,
    val disabledPackages: List<String> = emptyList(),
    val restoredPackages: List<String> = emptyList(),
)

data class SecondaryUserInfo(
    val id: Int,
    val name: String,
    val flags: String,
    val isRunning: Boolean,
)

data class DoEnvironmentInspection(
    val success: Boolean,
    val accounts: List<String> = emptyList(),
    val secondaryUsers: List<SecondaryUserInfo> = emptyList(),
    val existingOwnersRaw: String = "",
    val miuiVersion: String = "",
    val isMiui: Boolean = false,
    val userSetupComplete: String = "",
    val deviceProvisioned: String = "",
    val error: String = "",
)

/**
 * Thin facade in :app delegating Shizuku / Root / Dhizuku activation,
 * Android < 12 authenticator temp-disable bypass, and environment inspection
 * directly to OwnDroid's OwnDroidBridgeImpl / ActivationService.
 */
object ShizukuDoActivator {

    private const val SHIZUKU_PKG = "moe.shizuku.privileged.api"
    private const val REQUEST_CODE_PERMISSION = 1001

    fun isShizukuInstalled(context: Context): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(SHIZUKU_PKG, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(SHIZUKU_PKG, 0)
            }
            true
        }.getOrDefault(false)
    }

    fun isShizukuRunning(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean {
        if (!isShizukuRunning()) return false
        return runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun requestPermission(onRequestResult: (granted: Boolean) -> Unit) {
        if (!isShizukuRunning()) {
            onRequestResult(false)
            return
        }
        if (hasPermission()) {
            onRequestResult(true)
            return
        }
        runCatching {
            val listener = object : Shizuku.OnRequestPermissionResultListener {
                override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                    if (requestCode == REQUEST_CODE_PERMISSION) {
                        Shizuku.removeRequestPermissionResultListener(this)
                        onRequestResult(grantResult == PackageManager.PERMISSION_GRANTED)
                    }
                }
            }
            Shizuku.addRequestPermissionResultListener(listener)
            Shizuku.requestPermission(REQUEST_CODE_PERMISSION)
        }.onFailure {
            onRequestResult(false)
        }
    }

    fun getStatus(context: Context): ShizukuStatus {
        val installed = isShizukuInstalled(context)
        val running = isShizukuRunning()
        val granted = if (running) hasPermission() else false
        val version = if (running) runCatching { Shizuku.getVersion() }.getOrDefault(0) else 0
        return ShizukuStatus(
            isInstalled = installed,
            isRunning = running,
            hasPermission = granted,
            version = version
        )
    }

    fun isDhizukuAvailable(context: Context): Boolean =
        OrgBridgeRegistry.deviceOwnerBridge?.isDhizukuAvailable(context) == true

    suspend fun inspectEnvironment(context: Context): DoEnvironmentInspection {
        val bridge = OrgBridgeRegistry.deviceOwnerBridge
            ?: return DoEnvironmentInspection(success = false, error = "OwnDroid 激活桥接未初始化")
        val env = bridge.inspectActivationEnvironment(context)
        return DoEnvironmentInspection(
            success = env.success,
            accounts = env.accounts,
            secondaryUsers = env.secondaryUsers.map {
                SecondaryUserInfo(
                    id = it.userId,
                    name = it.name,
                    flags = if (it.isManagedProfile) "工作资料" else "",
                    isRunning = it.isRunning,
                )
            },
            existingOwnersRaw = env.existingOwnersRaw,
            miuiVersion = env.miuiVersion,
            isMiui = env.isMiui,
            userSetupComplete = env.userSetupComplete,
            deviceProvisioned = env.deviceProvisioned,
            error = env.error,
        )
    }

    suspend fun removeUser(context: Context, userId: Int): ShizukuCommandResult {
        val bridge = OrgBridgeRegistry.deviceOwnerBridge
            ?: return ShizukuCommandResult(false, -1, "", "OwnDroid 激活桥接未初始化")
        return bridge.removeSecondaryUserViaShell(context, userId).toCommandResult()
    }

    suspend fun activateDeviceOwner(context: Context): ShizukuCommandResult {
        val bridge = OrgBridgeRegistry.deviceOwnerBridge
            ?: return ShizukuCommandResult(false, -1, "", "OwnDroid 激活桥接未初始化")
        val res = bridge.activateDeviceOwnerByShizuku(context, autoBypassAccountsOnLegacy = true)
            .toCommandResult()
        if (res.success) {
            DeviceControlFacade.refreshOwnDroidPrivilegeState(context)
        }
        return res
    }

    suspend fun activateByRoot(context: Context): ShizukuCommandResult {
        val bridge = OrgBridgeRegistry.deviceOwnerBridge
            ?: return ShizukuCommandResult(false, -1, "", "OwnDroid 激活桥接未初始化")
        val res = bridge.activateDeviceOwnerByRoot(context, autoBypassAccountsOnLegacy = true)
            .toCommandResult()
        if (res.success) {
            DeviceControlFacade.refreshOwnDroidPrivilegeState(context)
        }
        return res
    }

    suspend fun activateByDhizuku(context: Context): ShizukuCommandResult {
        val bridge = OrgBridgeRegistry.deviceOwnerBridge
            ?: return ShizukuCommandResult(false, -1, "", "OwnDroid 激活桥接未初始化")
        val res = bridge.activateDeviceOwnerByDhizuku(context).toCommandResult()
        if (res.success) {
            DeviceControlFacade.refreshOwnDroidPrivilegeState(context)
        }
        return res
    }

    private fun BridgeActionResult.toCommandResult(): ShizukuCommandResult = ShizukuCommandResult(
        success = success,
        exitCode = exitCode,
        output = output,
        error = error,
        disabledPackages = disabledPackages,
        restoredPackages = restoredPackages,
    )

    internal fun normalizeOwnersRaw(raw: String): String =
        ActivationService.normalizeOwnersRawCompat(raw)

    internal fun parseOwnersFromDevicePolicyDump(dumpText: String): String =
        ActivationService.parseOwnersFromDevicePolicyDumpCompat(dumpText)

    internal fun parseSecondaryUsers(usersRaw: String): List<SecondaryUserInfo> =
        ActivationService.parseSecondaryUsersCompat(usersRaw).map {
            SecondaryUserInfo(
                id = it.userId,
                name = it.name,
                flags = if (it.isManagedProfile) "工作资料" else "",
                isRunning = it.isRunning,
            )
        }

    internal fun parseAccounts(accountsRaw: String): List<String> =
        ActivationService.parseAccountsCompat(accountsRaw)
}
