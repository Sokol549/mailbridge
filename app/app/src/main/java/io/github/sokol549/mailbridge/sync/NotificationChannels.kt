package io.github.sokol549.mailbridge.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

object NotificationChannels {
    const val SYNC = "sync"
    const val MESSAGES = "messages"

    fun ensure(ctx: Context) {
        val mgr = ctx.getSystemService(NotificationManager::class.java) ?: return
        mgr.createNotificationChannel(
            NotificationChannel(SYNC, "Синхронизация", NotificationManager.IMPORTANCE_MIN)
        )
        mgr.createNotificationChannel(
            NotificationChannel(MESSAGES, "Сообщения", NotificationManager.IMPORTANCE_HIGH)
        )
    }
}
