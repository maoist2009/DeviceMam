package com.example.keepalive

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.admin.DeviceControlFacade
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

data class KeepAliveStatus(
    val isDeviceOwner: Boolean = false,
    val isBatteryOptimizationExempt: Boolean = false,
    val protectedPackages: Set<String> = emptySet(),
    val isForegroundGuardianRunning: Boolean = false,
    val isExclaveTunnelRunning: Boolean = false,
    val isAlwaysOnVpnActive: Boolean = false,
    val lastHeartbeatEpochSec: Long = 0L,
)

object KeepAliveGuardian {
    private const val TAG = "WorkGuard_KeepAlive"
    private const val WORK_NAME = "workguard_keepalive_watchdog"

    private val _status = MutableStateFlow(KeepAliveStatus())
    val status: StateFlow<KeepAliveStatus> = _status.asStateFlow()

    fun isBatteryOptimizationExempt(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    fun requestBatteryOptimizationExemption(context: Context) {
        if (isBatteryOptimizationExempt(context)) return
        runCatching {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun schedulePeriodicKeepAlive(context: Context) {
        runCatching {
            val request = PeriodicWorkRequestBuilder<KeepAliveWorker>(15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }.onFailure {
            Log.w(TAG, "Unable to schedule periodic keep-alive: ${it.message}")
        }
    }

    fun startKeepAliveService(context: Context) {
        if (Build.VERSION.SDK_INT >= 34 &&
            !DeviceControlFacade.isPrivilegeActive(context) &&
            !isBatteryOptimizationExempt(context)
        ) {
            Log.d(TAG, "Skipping systemExempted FGS start before Device Owner or battery exemption is granted")
            return
        }
        runCatching {
            val intent = Intent(context, KeepAliveService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }.onFailure {
            Log.w(TAG, "Unable to start KeepAliveService: ${it.message}")
        }
    }

    fun stopKeepAlive(context: Context) {
        runCatching {
            context.stopService(Intent(context, KeepAliveService::class.java))
        }
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
        KeepAliveService.isRunning = false
        refreshStatus(context)
    }

    fun ensureGovernanceCompliance(context: Context) {
        val lock = OrgPolicyLockStore.reloadFromDisk()
        val doBridge = OrgBridgeRegistry.deviceOwnerBridge
        val exclaveBridge = OrgBridgeRegistry.exclaveBridge

        val protectedTargets = (lock.lockedProtectedPackages + context.packageName)
            .filter { it.isNotBlank() }
            .distinct()

        if (doBridge?.isPrivilegeActive() == true) {
            // 1. Prevent user-control termination (force-stop disabled on API 30+) and uninstall blocking
            doBridge.applyProtectedPackagesKeepAlive(protectedTargets)

            // 2. Make sure WorkGuard / Shizuku are never suspended by OEM heuristics
            DeviceControlFacade.setPackagesSuspended(context, listOf(context.packageName), false)

            // 3. Re-assert Always-On VPN lockdown if required by active org policy
            if (lock.activePolicyId.isNotBlank() && lock.alwaysOnVpnLockdown) {
                if (DeviceControlFacade.getAlwaysOnVpnPackage(context) != context.packageName) {
                    doBridge.setAlwaysOnVpn(context.packageName, true)
                }
            }

            // 4. Periodically detect & heal OEM/OTA drift on org-locked suspended/hidden telemetry packages
            if (lock.activePolicyId.isNotBlank()) {
                val driftedPolicies = lock.lockedPackagePolicies.values.filter { p ->
                    p.lockManagement && (
                        (p.suspend == true && !DeviceControlFacade.isPackageSuspended(context, p.packageName)) ||
                            (p.hide == true && !DeviceControlFacade.isPackageHidden(context, p.packageName))
                        )
                }
                if (driftedPolicies.isNotEmpty()) {
                    doBridge.applyPackagePoliciesDetailed(driftedPolicies).onSuccess { report ->
                        val failedAll = report.failedSuspendPackages + report.failedHidePackages
                        val clearedSuccess = report.succeededPackages - failedAll
                        OrgPolicyLockStore.recordDisableOutcome(
                            failedPackages = failedAll,
                            fallbackNetworkBlockPackages = report.networkFallbackAppliedPackages,
                            clearedSuccessPackages = clearedSuccess,
                        )
                        if (report.networkFallbackAppliedPackages.isNotEmpty() && exclaveBridge != null) {
                            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                                exclaveBridge.syncNetworkBlockRules()
                            }
                        }
                    }
                }
            }
        }

        // 5. Restore Exclave VPN tunnel if org policy enforces Always-On VPN and node exists
        if (lock.activePolicyId.isNotBlank() && lock.alwaysOnVpnLockdown && exclaveBridge != null) {
            if (!exclaveBridge.isTunnelRunning()) {
                exclaveBridge.startTunnel().onFailure {
                    Log.w(TAG, "KeepAlive delayed Exclave start: ${it.message}")
                }
            }
        }

        val now = System.currentTimeMillis() / 1000L
        OrgPolicyLockStore.updateKeepAliveHeartbeat(now)
        refreshStatus(context)
    }

    fun refreshStatus(context: Context): KeepAliveStatus {
        val lock = OrgPolicyLockStore.reloadFromDisk()
        val isDo = DeviceControlFacade.isPrivilegeActive(context)
        val alwaysOnPkg = if (isDo) DeviceControlFacade.getAlwaysOnVpnPackage(context) else null
        val updated = KeepAliveStatus(
            isDeviceOwner = isDo,
            isBatteryOptimizationExempt = isBatteryOptimizationExempt(context),
            protectedPackages = lock.lockedProtectedPackages,
            isForegroundGuardianRunning = KeepAliveService.isRunning,
            isExclaveTunnelRunning = OrgBridgeRegistry.exclaveBridge?.isTunnelRunning() == true,
            isAlwaysOnVpnActive = alwaysOnPkg == context.packageName,
            lastHeartbeatEpochSec = lock.keepAliveHeartbeatEpochSec,
        )
        _status.value = updated
        return updated
    }
}
