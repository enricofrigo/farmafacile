package eu.frigo.farmafacile.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import eu.frigo.farmafacile.data.local.user.RoomUserDatabaseTransactionRunner
import eu.frigo.farmafacile.data.local.user.UserDatabaseTransactionRunner
import eu.frigo.farmafacile.data.repository.DoseLogRepositoryImpl
import eu.frigo.farmafacile.data.repository.MedicineListRepositoryImpl
import eu.frigo.farmafacile.data.repository.UserMedicineRepositoryImpl
import eu.frigo.farmafacile.domain.repository.DoseLogRepository
import eu.frigo.farmafacile.domain.repository.MedicineListRepository
import eu.frigo.farmafacile.domain.repository.UserMedicineRepository
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DatabaseBindingsModule {

    @Binds
    @Singleton
    abstract fun bindUserDatabaseTransactionRunner(
        impl: RoomUserDatabaseTransactionRunner
    ): UserDatabaseTransactionRunner

    @Binds
    @Singleton
    abstract fun bindMedicineListRepository(
        impl: MedicineListRepositoryImpl
    ): MedicineListRepository

    @Binds
    @Singleton
    abstract fun bindUserMedicineRepository(
        impl: UserMedicineRepositoryImpl
    ): UserMedicineRepository

    @Binds
    @Singleton
    abstract fun bindDoseLogRepository(
        impl: DoseLogRepositoryImpl
    ): DoseLogRepository
}
