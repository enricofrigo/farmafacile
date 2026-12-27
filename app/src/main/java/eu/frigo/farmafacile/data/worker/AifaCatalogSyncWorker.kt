package eu.frigo.farmafacile.data.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import java.util.concurrent.TimeUnit

@HiltWorker
class AifaCatalogSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val aifaRepository: AifaCatalogRepository,
    private val medicalDeviceRepository: MedicalDeviceRepository
) : CoroutineWorker(context, workerParams) {

    companion object {
        const val WORK_NAME = "catalog_quarterly_sync"
        private const val LEGACY_MONTHLY_WORK_NAME = "catalog_monthly_sync"
        const val REPEAT_INTERVAL_DAYS = 90L
        const val FLEX_INTERVAL_DAYS = 3L

        fun scheduleQuarterlySync(context: Context) {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(LEGACY_MONTHLY_WORK_NAME)

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .setRequiresBatteryNotLow(true)
                .build()

            val syncRequest = PeriodicWorkRequestBuilder<AifaCatalogSyncWorker>(
                REPEAT_INTERVAL_DAYS, TimeUnit.DAYS,
                FLEX_INTERVAL_DAYS, TimeUnit.DAYS
            )
                .setConstraints(constraints)
                .build()

            workManager.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                syncRequest
            )
        }

        fun cancelQuarterlySync(context: Context) {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(WORK_NAME)
            workManager.cancelUniqueWork(LEGACY_MONTHLY_WORK_NAME)
        }
    }

    override suspend fun doWork(): Result {
        return try {
            val aifaResult = aifaRepository.syncCatalog()
            val deviceResult = medicalDeviceRepository.syncMedicalDevices()

            if (aifaResult.isSuccess && deviceResult.isSuccess) {
                Result.success()
            } else {
                Result.retry()
            }
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
