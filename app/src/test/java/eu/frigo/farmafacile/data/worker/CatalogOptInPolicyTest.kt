package eu.frigo.farmafacile.data.worker

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CatalogOptInPolicyTest {

    private lateinit var context: Context
    private lateinit var workManager: WorkManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        val config = Configuration.Builder()
            .setMinimumLoggingLevel(Log.DEBUG)
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        workManager = WorkManager.getInstance(context)
    }

    @Test
    fun `no periodic catalog sync is enqueued until user explicitly opts in`() {
        val initialWorks = workManager.getWorkInfosForUniqueWork(AifaCatalogSyncWorker.WORK_NAME).get()
        assertTrue(initialWorks.isEmpty())

        val scheduler = WorkManagerCatalogSyncScheduler(context)
        scheduler.scheduleQuarterlySync()

        val scheduledWorks = workManager.getWorkInfosForUniqueWork(AifaCatalogSyncWorker.WORK_NAME).get()
        assertEquals(1, scheduledWorks.size)
        assertEquals(WorkInfo.State.ENQUEUED, scheduledWorks.first().state)

        scheduler.cancelQuarterlySync()
        val cancelledWorks = workManager.getWorkInfosForUniqueWork(AifaCatalogSyncWorker.WORK_NAME).get()
        assertEquals(WorkInfo.State.CANCELLED, cancelledWorks.first().state)
    }
}
