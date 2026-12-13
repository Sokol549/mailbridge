package io.github.sokol549.mailbridge.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class SyncWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        try {
            AppRepository.get(applicationContext).syncOnce()
        } catch (_: Exception) {
            // keep silent: periodic sync retries anyway
        }
        return Result.success()
    }
}
