package com.bintianqi.owndroid

import android.app.Application
import android.content.Context
import android.os.Build.VERSION
import com.bintianqi.owndroid.utils.DhizukuException
import com.bintianqi.owndroid.utils.NotificationUtils
import com.bintianqi.owndroid.utils.getPrivilegeStatus
import com.workguard.orgpolicy.OrgBridgeRegistry
import com.workguard.orgpolicy.OrgPolicyLockStore
import org.lsposed.hiddenapibypass.HiddenApiBypass

interface OwnDroidApp {
    val container: AppContainer
}

object OwnDroidInitializer {
    @Volatile
    private var _container: AppContainer? = null
    @Volatile
    private var _initializedApp: Application? = null
    @Volatile
    private var hostPackageName: String = "com.bintianqi.owndroid"

    fun getHostPackageName(): String = hostPackageName

    @Synchronized
    fun init(app: Application): AppContainer {
        hostPackageName = app.packageName
        if (_initializedApp === app) {
            _container?.let { return it }
        }
        if (VERSION.SDK_INT >= 28) {
            runCatching { HiddenApiBypass.setHiddenApiExemptions("") }
        }
        OrgPolicyLockStore.init(app)
        val c = AppContainer(app)
        _initializedApp = app
        _container = c
        val ph = c.privilegeHelper
        val ps = c.privilegeState
        try {
            ps.value = getPrivilegeStatus(ph.dpm, ph.dar, ph.dhizuku)
        } catch (e: DhizukuException) {
            ps.value = getPrivilegeStatus(ph.myDpm, ph.myDar, false)
            if (ps.value.activated) {
                c.settingsRepo.update { it.privilege.dhizuku = false }
                ph.dhizuku = false
            } else {
                c.dhizukuErrorState.value = e.reason
            }
        }
        NotificationUtils.createChannels(app)
        OrgBridgeRegistry.deviceOwnerBridge = OwnDroidBridgeImpl(app, c)
        OrgBridgeRegistry.appLockBridge = OwnDroidAppLockBridge(c)

        if (VERSION.SDK_INT >= 24) {
            try {
                val repo = c.timeBlockerRepo
                val enabledByUser = c.settingsRepo.data.timeBlockerServiceEnabled
                if (enabledByUser && repo.getEnabledRules().isNotEmpty() &&
                    !com.bintianqi.owndroid.feature.time_blocker.TimeBlockerService.isRunning
                ) {
                    com.bintianqi.owndroid.feature.time_blocker.TimeBlockerService.start(app)
                }
            } catch (e: Exception) {
                android.util.Log.e("OwnDroidInitializer", "Failed to auto-start time blocker", e)
            }
        }
        return c
    }

    fun getContainer(context: Context): AppContainer {
        _container?.let { return it }
        val appCtx = context.applicationContext
        if (appCtx is OwnDroidApp) return appCtx.container
        val app = appCtx as? Application
            ?: error("Application context required for OwnDroid")
        return init(app)
    }
}

class MyApplication : Application(), OwnDroidApp {
    override lateinit var container: AppContainer

    override fun onCreate() {
        super.onCreate()
        container = OwnDroidInitializer.init(this)
    }
}
