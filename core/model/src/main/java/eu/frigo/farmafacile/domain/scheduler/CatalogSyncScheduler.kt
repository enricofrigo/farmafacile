package eu.frigo.farmafacile.domain.scheduler

/**
 * Domain abstraction for opt-in periodic synchronization of public offline catalogs (AIFA / RDM).
 * Automatic background network synchronization must remain disabled until the user explicitly opts in.
 */
interface CatalogSyncScheduler {
    fun scheduleMonthlySync()
    fun cancelMonthlySync()
}
