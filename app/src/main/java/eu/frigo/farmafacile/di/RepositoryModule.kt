package eu.frigo.farmafacile.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import eu.frigo.farmafacile.data.notifications.AlarmGateway
import eu.frigo.farmafacile.data.notifications.AlarmScheduler
import eu.frigo.farmafacile.data.notifications.DataStoreScheduledAlarmStore
import eu.frigo.farmafacile.data.notifications.ReminderCoordinator
import eu.frigo.farmafacile.data.notifications.ScheduledAlarmStore
import eu.frigo.farmafacile.data.repository.AifaCatalogRepositoryImpl
import eu.frigo.farmafacile.data.repository.DoseLogRepositoryImpl
import eu.frigo.farmafacile.data.repository.MedicalDeviceRepositoryImpl
import eu.frigo.farmafacile.data.repository.MedicineListRepositoryImpl
import eu.frigo.farmafacile.data.repository.SettingsRepositoryImpl
import eu.frigo.farmafacile.data.repository.UserMedicineRepositoryImpl
import eu.frigo.farmafacile.data.worker.WorkManagerCatalogSyncScheduler
import eu.frigo.farmafacile.domain.repository.AifaCatalogRepository
import eu.frigo.farmafacile.domain.repository.DoseLogRepository
import eu.frigo.farmafacile.domain.repository.MedicalDeviceRepository
import eu.frigo.farmafacile.domain.repository.MedicineListRepository
import eu.frigo.farmafacile.domain.repository.SettingsRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import eu.frigo.farmafacile.domain.scheduler.CatalogSyncScheduler
import eu.frigo.farmafacile.domain.scheduler.ReminderScheduler
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindAifaCatalogRepository(impl: AifaCatalogRepositoryImpl): AifaCatalogRepository

    @Binds
    @Singleton
    abstract fun bindMedicalDeviceRepository(impl: MedicalDeviceRepositoryImpl): MedicalDeviceRepository

    @Binds
    @Singleton
    abstract fun bindMedicineListRepository(impl: MedicineListRepositoryImpl): MedicineListRepository

    @Binds
    @Singleton
    abstract fun bindUserMedicineRepository(impl: UserMedicineRepositoryImpl): UserMedicineRepository

    @Binds
    @Singleton
    abstract fun bindDoseLogRepository(impl: DoseLogRepositoryImpl): DoseLogRepository

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(impl: SettingsRepositoryImpl): SettingsRepository

    @Binds
    @Singleton
    abstract fun bindAlarmGateway(impl: AlarmScheduler): AlarmGateway

    @Binds
    @Singleton
    abstract fun bindScheduledAlarmStore(impl: DataStoreScheduledAlarmStore): ScheduledAlarmStore

    @Binds
    @Singleton
    abstract fun bindReminderScheduler(impl: ReminderCoordinator): ReminderScheduler

    @Binds
    @Singleton
    abstract fun bindCatalogSyncScheduler(impl: WorkManagerCatalogSyncScheduler): CatalogSyncScheduler
}
