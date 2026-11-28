package eu.frigo.farmafacile

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import eu.frigo.farmafacile.data.notifications.NotificationHelper
import eu.frigo.farmafacile.data.worker.ReminderReconcileWorker
import eu.frigo.farmafacile.di.IoDispatcher
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class FarmaFacileApp : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var reminderScheduler: ReminderScheduler

    @Inject
    @IoDispatcher
    lateinit var ioDispatcher: CoroutineDispatcher

    private val appScope by lazy { CoroutineScope(SupervisorJob() + ioDispatcher) }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createNotificationChannels(this)
        ReminderReconcileWorker.scheduleDailyReconciliation(this)
        appScope.launch {
            // Remove any legacy plaintext JSON exports left by older builds
            runCatching { File(filesDir, "drive_exports").deleteRecursively() }
            runCatching { reminderScheduler.reconcileAll() }
        }
    }
}
