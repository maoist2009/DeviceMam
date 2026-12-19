package com.example

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.bintianqi.owndroid.AppContainer
import com.bintianqi.owndroid.OwnDroidApp
import com.bintianqi.owndroid.OwnDroidInitializer
import com.bintianqi.owndroid.activity.AppLockActivity
import com.bintianqi.owndroid.activity.ManageSpaceActivity
import com.example.admin.AdminPolicyManager
import com.example.admin.DeviceControlFacade
import com.example.keepalive.KeepAliveGuardian
import com.example.policy.PolicyRepository
import com.rosan.installer.InstallerXInitializer
import com.workguard.orgpolicy.AppLockSessionTracker
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgPolicyLockStore
import io.nekohasekai.sagernet.SagerNet

import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class WorkGuardApplication : SagerNet(), OwnDroidApp {

    override lateinit var container: AppContainer
    private val appInitScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var currentResumedActivity: WeakReference<Activity>? = null

    override fun onCreate() {
        super.onCreate()
        val currentProcess = resolveCurrentProcessName()
        if (currentProcess.endsWith(":phoenix")) {
            return
        }

        OrgPolicyLockStore.init(this)
        container = OwnDroidInitializer.init(this)

        val isMainProcess = currentProcess == packageName
        if (isMainProcess) {
            registerUnifiedAppLockCallbacks()
            DeviceControlFacade.refreshPrivilegeState(this)
            InstallerXInitializer.init(this)
            PolicyRepository.loadPersistedState(this)
            AdminPolicyManager.init(this)

            appInitScope.launch {
                container.privilegeState.collect {
                    DeviceControlFacade.refreshPrivilegeState(this@WorkGuardApplication, syncOwnDroid = false)
                }
            }

            mainScope.launch {
                AppLockSessionTracker.isLocked.collect { locked ->
                    if (locked) {
                        val activity = currentResumedActivity?.get()
                        if (activity != null) {
                            presentAppLockIfNeeded(activity)
                        }
                    }
                }
            }

            appInitScope.launch {
                runCatching {
                    KeepAliveGuardian.schedulePeriodicKeepAlive(this@WorkGuardApplication)
                    KeepAliveGuardian.refreshStatus(this@WorkGuardApplication)

                    val lockState = OrgPolicyLockStore.reloadFromDisk()
                    if (lockState.activePolicyId.isNotBlank()) {
                        PolicyRepository.backgroundSyncIfConfigured(this@WorkGuardApplication)
                        KeepAliveGuardian.ensureGovernanceCompliance(this@WorkGuardApplication)
                        KeepAliveGuardian.startKeepAliveService(this@WorkGuardApplication)
                    }
                }
            }
        }
    }

    private fun registerUnifiedAppLockCallbacks() {
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

            override fun onActivityStarted(activity: Activity) {
                if (isSessionTrackedActivity(activity)) {
                    AppLockSessionTracker.onActivityStarted(activity, OrgBridgeRegistry.appLockBridge)
                }
            }

            override fun onActivityResumed(activity: Activity) {
                currentResumedActivity = WeakReference(activity)
                presentAppLockIfNeeded(activity)
            }

            override fun onActivityPaused(activity: Activity) {
                if (currentResumedActivity?.get() === activity) {
                    currentResumedActivity = null
                }
            }

            override fun onActivityStopped(activity: Activity) {
                if (isSessionTrackedActivity(activity)) {
                    AppLockSessionTracker.onActivityStopped(
                        activity,
                        activity.isChangingConfigurations,
                        OrgBridgeRegistry.appLockBridge,
                    )
                }
            }

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

            override fun onActivityDestroyed(activity: Activity) {
                if (currentResumedActivity?.get() === activity) {
                    currentResumedActivity = null
                }
            }
        })
    }

    private fun isSessionTrackedActivity(activity: Activity): Boolean {
        val className = activity.javaClass.name
        return className !in TRANSIENT_SYSTEM_ACTIVITIES
    }

    private fun isAppLockExemptActivity(activity: Activity): Boolean {
        return AppLockActivity::class.java.isInstance(activity) ||
            ManageSpaceActivity::class.java.isInstance(activity) ||
            activity.javaClass.name in TRANSIENT_SYSTEM_ACTIVITIES
    }

    private fun presentAppLockIfNeeded(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed || isAppLockExemptActivity(activity)) {
            return
        }
        val bridge = OrgBridgeRegistry.appLockBridge ?: return
        bridge.refreshStatus()
        if (AppLockSessionTracker.isLocked.value && bridge.status.value.isConfigured) {
            val intent = Intent(activity, AppLockActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            activity.startActivity(intent)
        }
    }

    private companion object {
        val TRANSIENT_SYSTEM_ACTIVITIES = setOf(
            "com.bintianqi.owndroid.ShortcutsReceiverActivity",
            "com.bintianqi.owndroid.DhizukuActivity",
            "com.bintianqi.owndroid.activity.CheckPolicyComplianceActivity",
            "com.bintianqi.owndroid.activity.ProvisioningActivity",
            "com.bintianqi.owndroid.activity.ProvisioningPolicyComplianceActivity",
        )
    }

    @SuppressLint("PrivateApi")
    private fun resolveCurrentProcessName(): String {
        return if (Build.VERSION.SDK_INT >= 28) {
            getProcessName()
        } else {
            runCatching {
                Class.forName("android.app.ActivityThread")
                    .getDeclaredMethod("currentProcessName")
                    .invoke(null) as String
            }.getOrDefault(packageName)
        }
    }
}
