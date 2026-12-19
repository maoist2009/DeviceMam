package com.example.keepalive

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.workguard.orgpolicy.OrgPolicyLockStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class KeepAliveService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val notification = buildNotification()
        val startedForeground = runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure {
            android.util.Log.w("KeepAliveService", "Unable to promote foreground service: ${it.message}")
        }.isSuccess

        if (!startedForeground) {
            isRunning = false
            stopSelf()
            return
        }

        isRunning = true
        scope.launch {
            while (isActive) {
                KeepAliveGuardian.ensureGovernanceCompliance(applicationContext)
                delay(5 * 60 * 1000L)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        KeepAliveGuardian.refreshStatus(applicationContext)
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        scope.cancel()
        KeepAliveGuardian.refreshStatus(applicationContext)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "WorkGuard 企业合规守护服务",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "维持 Device Owner 安全策略与 Exclave 零信任网络通道活跃"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val launchIntent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getActivity(this, 0, launchIntent, flags)
        val lock = OrgPolicyLockStore.reloadFromDisk()
        val detail = if (lock.activePolicyId.isNotBlank()) {
            "组织策略 v${lock.policyVersion} 已锁定 · Exclave 零信任守护中"
        } else {
            "Device Owner 策略与后台进程合规保护运行中"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("企业安全托管守护")
            .setContentText(detail)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "workguard_keepalive_channel"
        private const val NOTIFICATION_ID = 9001

        @Volatile
        var isRunning: Boolean = false
    }
}
