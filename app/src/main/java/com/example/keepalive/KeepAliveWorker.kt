package com.example.keepalive

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.policy.PolicyRepository
import com.workguard.orgpolicy.OrgPolicyLockStore

class KeepAliveWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        OrgPolicyLockStore.init(applicationContext)
        PolicyRepository.backgroundSyncIfConfigured(applicationContext)
        KeepAliveGuardian.ensureGovernanceCompliance(applicationContext)
        val lock = OrgPolicyLockStore.reloadFromDisk()
        if (lock.activePolicyId.isNotBlank() && !KeepAliveService.isRunning) {
            KeepAliveGuardian.startKeepAliveService(applicationContext)
        }
        return Result.success()
    }
}
