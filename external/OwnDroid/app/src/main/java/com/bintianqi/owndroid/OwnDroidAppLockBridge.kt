package com.bintianqi.owndroid

import com.bintianqi.owndroid.utils.hash
import com.workguard.orgpolicy.AppLockBridge
import com.workguard.orgpolicy.AppLockStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class OwnDroidAppLockBridge(
    private val container: AppContainer,
) : AppLockBridge {

    private val _status = MutableStateFlow(readStatus())
    override val status: StateFlow<AppLockStatus> = _status.asStateFlow()

    private fun readStatus(): AppLockStatus {
        val cfg = container.settingsRepo.data.appLock
        val hasPassword = cfg.passwordHash.isNotEmpty()
        val totpEnabled = cfg.totp && container.unlockManager.isConfigured
        val configured = hasPassword || totpEnabled
        return AppLockStatus(
            isConfigured = configured,
            hasPassword = hasPassword,
            totpEnabled = totpEnabled,
            biometricsAllowed = configured && cfg.biometrics,
            lockWhenLeaving = configured && cfg.lockWhenLeaving,
        )
    }

    override fun refreshStatus() {
        _status.value = readStatus()
    }

    override fun verifyPassword(input: String): Boolean {
        val hash = container.settingsRepo.data.appLock.passwordHash
        return hash.isNotEmpty() && input.isNotEmpty() && input.hash() == hash
    }

    override fun verifyTotp(code: String): Boolean {
        val cfg = container.settingsRepo.data.appLock
        if (!cfg.totp || !container.unlockManager.isConfigured) return false
        return container.unlockManager.verifyCode(code)
    }
}
