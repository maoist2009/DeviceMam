package com.bintianqi.owndroid.activity

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bintianqi.owndroid.AppContainer
import com.bintianqi.owndroid.OwnDroidInitializer
import com.bintianqi.owndroid.ui.screen.AppLockDialog
import com.bintianqi.owndroid.ui.theme.OwnDroidTheme
import com.workguard.orgpolicy.AppLockSessionTracker
import com.workguard.orgpolicy.OrgBridgeRegistry

/**
 * Shared OwnDroid AppLock gate Activity reused across all WorkGuard modules
 * (:app, :owndroid-app, :exclave-app, :installerx-app).
 */
class AppLockActivity : FragmentActivity() {
    private lateinit var container: AppContainer

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        container = OwnDroidInitializer.getContainer(this)
        OrgBridgeRegistry.appLockBridge?.refreshStatus()
        val config = container.settingsRepo.data.appLock
        if (!config.isActive || (config.passwordHash.isEmpty() && !(config.totp && container.unlockManager.isConfigured))) {
            AppLockSessionTracker.onUnlocked()
            finish()
            return
        }

        setContent {
            val theme by container.themeState.collectAsStateWithLifecycle()
            val isLocked by AppLockSessionTracker.isLocked.collectAsStateWithLifecycle()
            LaunchedEffect(isLocked) {
                if (!isLocked) {
                    finish()
                }
            }
            OwnDroidTheme(theme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    AppLockDialog(
                        config = container.settingsRepo.data.appLock,
                        onSucceed = {
                            AppLockSessionTracker.onUnlocked()
                            finish()
                        },
                        onDismiss = { moveTaskToBack(true) },
                        verifyTotp = { code -> container.unlockManager.verifyCode(code) },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!::container.isInitialized) {
            container = OwnDroidInitializer.getContainer(this)
        }
        val config = container.settingsRepo.data.appLock
        if (!config.isActive || (config.passwordHash.isEmpty() && !(config.totp && container.unlockManager.isConfigured))) {
            AppLockSessionTracker.onUnlocked()
            finish()
        }
    }
}
