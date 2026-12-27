package eu.frigo.farmafacile.data.local.user

import androidx.room.withTransaction
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs multi-DAO mutations on [MedTrackUserDatabase] inside a single atomic transaction.
 * Decouples backup, restore, and future modular share/sync features from direct Room
 * `withTransaction` calls and simplifies JVM unit testing.
 */
interface UserDatabaseTransactionRunner {
    suspend fun <T> runInTransaction(block: suspend () -> T): T
}

@Singleton
class RoomUserDatabaseTransactionRunner @Inject constructor(
    private val database: MedTrackUserDatabase
) : UserDatabaseTransactionRunner {
    override suspend fun <T> runInTransaction(block: suspend () -> T): T {
        return database.withTransaction { block() }
    }
}
