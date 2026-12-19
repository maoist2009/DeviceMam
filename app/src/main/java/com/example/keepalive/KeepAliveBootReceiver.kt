package com.example.keepalive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.workguard.orgpolicy.OrgPolicyLockStore

class KeepAliveBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            OrgPolicyLockStore.init(context)
            KeepAliveGuardian.schedulePeriodicKeepAlive(context)
            val lock = OrgPolicyLockStore.reloadFromDisk()
            if (lock.activePolicyId.isNotBlank()) {
                KeepAliveGuardian.startKeepAliveService(context)
                KeepAliveGuardian.ensureGovernanceCompliance(context)
            }
        }
    }
}
