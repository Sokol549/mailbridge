package io.github.sokol549.mailbridge.sync

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.sokol549.mailbridge.R

private const val TAG = "SyncService"

/**
 * Foreground service keeping a live IMAP IDLE connection while the app
 * process runs: new mail is pushed by the server and synced immediately —
 * chat-like delivery without waiting for the 15-minute WorkManager slot.
 */
class SyncService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var running = true

    override fun onCreate() {
        super.onCreate()
        goForeground()
        scope.launch { idleLoop() }
    }

    private fun goForeground() {
        NotificationChannels.ensure(this)
        val notif = NotificationCompat.Builder(this, NotificationChannels.SYNC)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("E2E Mail")
            .setContentText("Мгновенная доставка включена")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(1, notif)
        }
    }

    private suspend fun idleLoop() {
        val repo = AppRepository.get(applicationContext)
        while (running) {
            if (repo.currentAccount() == null) {
                delay(30_000)
                continue
            }
            try {
                // long-poll the mailbox; server pushes new-mail events instantly
                repo.idleWait(240)
                repo.syncOnce()
            } catch (e: Exception) {
                Log.w(TAG, "idle loop error: ${e.message}")
                delay(15_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun start(ctx: android.content.Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, SyncService::class.java))
        }
    }
}
