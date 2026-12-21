package eu.frigo.farmafacile.data.repository

import eu.frigo.farmafacile.core.utils.DoseScheduleKeyFormatter
import eu.frigo.farmafacile.data.local.user.DoseLogDao
import eu.frigo.farmafacile.data.local.user.DoseLogEntity
import eu.frigo.farmafacile.di.IoDispatcher
import eu.frigo.farmafacile.domain.model.DoseLog
import eu.frigo.farmafacile.domain.model.DoseStatus
import eu.frigo.farmafacile.domain.repository.DoseLogRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DoseLogRepositoryImpl @Inject constructor(
    private val doseLogDao: DoseLogDao,
    private val clock: Clock,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : DoseLogRepository {

    override fun getLogsForToday(): Flow<List<DoseLog>> {
        val today = LocalDate.now(clock).toString()
        return getLogsForDate(today)
    }

    override fun getLogsForDate(datePrefix: String): Flow<List<DoseLog>> {
        return doseLogDao.getLogsForDate(datePrefix).map { list -> list.map { it.toDomain() } }
    }

    override fun getLogsForMedicine(medicineId: String): Flow<List<DoseLog>> {
        return doseLogDao.getLogsForMedicine(medicineId).map { list -> list.map { it.toDomain() } }
    }

    override suspend fun getLatestTakenTimestamp(medicineId: String): Long? = withContext(ioDispatcher) {
        doseLogDao.getLatestTakenTimestamp(medicineId)
    }

    override suspend fun logDose(
        medicineId: String,
        medicineName: String,
        scheduledTime: String,
        status: DoseStatus
    ) = withContext(ioDispatcher) {
        val nowMillis = clock.millis()
        val entity = DoseLogEntity(
            id = UUID.randomUUID().toString(),
            medicineId = medicineId,
            medicineName = medicineName,
            scheduledTime = DoseScheduleKeyFormatter.normalize(scheduledTime),
            actionTime = nowMillis,
            status = status.name,
            createdAt = nowMillis
        )
        doseLogDao.insertLog(entity)
    }

    override suspend fun insertLog(log: DoseLog) = withContext(ioDispatcher) {
        val normalized = log.copy(scheduledTime = DoseScheduleKeyFormatter.normalize(log.scheduledTime))
        doseLogDao.insertLog(DoseLogEntity.fromDomain(normalized))
    }
}
