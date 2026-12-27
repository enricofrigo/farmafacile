package eu.frigo.farmafacile.data.worker

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.frigo.farmafacile.domain.scheduler.CatalogSyncScheduler
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WorkManagerCatalogSyncScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) : CatalogSyncScheduler {

    override fun scheduleQuarterlySync() {
        AifaCatalogSyncWorker.scheduleQuarterlySync(context)
    }

    override fun cancelQuarterlySync() {
        AifaCatalogSyncWorker.cancelQuarterlySync(context)
    }
}
