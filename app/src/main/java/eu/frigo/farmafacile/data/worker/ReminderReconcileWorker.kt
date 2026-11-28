package eu.frigo.farmafacile.data.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import java.util.concurrent.TimeUnit

/**
 * Daily background worker that reconciles all scheduled reminders against the database.
 * Acts as a safety net after force-stop, backup restore, or missed broadcast events.
 */
@HiltWorker
class ReminderReconcileWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val reminderScheduler: ReminderScheduler
) : CoroutineWorker(context, workerParams) {

    companion object {
        const val WORK_NAME = "reminder_daily_reconcile"

        fun scheduleDailyReconciliation(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReminderReconcileWorker>(
                1, TimeUnit.DAYS
            ).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }

    override suspend fun doWork(): Result {
        return try {
            reminderScheduler.reconcileAll()
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
