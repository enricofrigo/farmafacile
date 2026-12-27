package eu.frigo.farmafacile.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import eu.frigo.farmafacile.data.backup.PreMigrationBackupHelper
import eu.frigo.farmafacile.data.local.user.PreMigrationBackupHook
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideClock(): Clock = Clock.systemDefaultZone()

    @Provides
    @Singleton
    fun provideGs1DataMatrixParser(): Gs1DataMatrixParser = Gs1DataMatrixParser()

    @Provides
    @Singleton
    fun providePreMigrationBackupHook(
        @ApplicationContext context: Context
    ): PreMigrationBackupHook = PreMigrationBackupHook { dbName, targetVersion ->
        PreMigrationBackupHelper.snapshotIfUpgradeNeeded(
            context = context,
            dbName = dbName,
            targetVersion = targetVersion
        )
    }
}
