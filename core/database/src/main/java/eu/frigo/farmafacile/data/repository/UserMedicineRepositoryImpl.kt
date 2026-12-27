package eu.frigo.farmafacile.data.repository

import com.google.gson.Gson
import eu.frigo.farmafacile.data.local.user.UserMedicineDao
import eu.frigo.farmafacile.data.local.user.UserMedicineEntity
import eu.frigo.farmafacile.di.IoDispatcher
import eu.frigo.farmafacile.domain.model.UserMedicine
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserMedicineRepositoryImpl @Inject constructor(
    private val userMedicineDao: UserMedicineDao,
    private val gson: Gson,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : UserMedicineRepository {

    override fun getMedicinesByList(listId: String): Flow<List<UserMedicine>> {
        return userMedicineDao.getActiveMedicinesByList(listId).map { list ->
            list.map { it.toDomain(gson) }
        }
    }

    override fun getAllActiveMedicines(): Flow<List<UserMedicine>> {
        return userMedicineDao.getAllActiveMedicines().map { list ->
            list.map { it.toDomain(gson) }
        }
    }

    override suspend fun getMedicineById(id: String): UserMedicine? = withContext(ioDispatcher) {
        userMedicineDao.getById(id)?.toDomain(gson)
    }

    override suspend fun findActiveBySerialNumber(listId: String, serialNumber: String): UserMedicine? =
        withContext(ioDispatcher) {
            userMedicineDao.findActiveBySerialNumber(listId, serialNumber)?.toDomain(gson)
        }

    override suspend fun findLatestByAic(aic: String): UserMedicine? =
        withContext(ioDispatcher) {
            userMedicineDao.findLatestByAic(aic)?.toDomain(gson)
        }

    override suspend fun insertOrUpdateMedicine(medicine: UserMedicine) = withContext(ioDispatcher) {
        userMedicineDao.insertOrUpdate(UserMedicineEntity.fromDomain(medicine, gson))
    }

    override suspend fun splitAndOpenMedicine(originalClosed: UserMedicine, openedBox: UserMedicine) =
        withContext(ioDispatcher) {
            userMedicineDao.splitAndOpen(
                originalClosed = UserMedicineEntity.fromDomain(originalClosed, gson),
                openedBox = UserMedicineEntity.fromDomain(openedBox, gson)
            )
        }

    override suspend fun softDeleteMedicine(id: String) = withContext(ioDispatcher) {
        userMedicineDao.softDelete(id)
    }

    override suspend fun restoreMedicine(id: String) = withContext(ioDispatcher) {
        userMedicineDao.restore(id)
    }
}
