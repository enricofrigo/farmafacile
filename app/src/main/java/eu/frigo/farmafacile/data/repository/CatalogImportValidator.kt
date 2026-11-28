package eu.frigo.farmafacile.data.repository

import java.io.IOException

/**
 * Safeguard preventing truncated or empty catalog imports from replacing a valid local catalog.
 */
object CatalogImportValidator {
    const val MIN_RETENTION_RATIO = 0.80

    fun validateImportedCount(
        catalogName: String,
        importedCount: Int,
        previousCount: Int
    ) {
        if (importedCount <= 0) {
            throw IOException("Importazione $catalogName annullata: nessun record valido trovato nel file scaricato.")
        }
        if (previousCount > 0) {
            val minAcceptable = (previousCount * MIN_RETENTION_RATIO).toInt()
            if (importedCount < minAcceptable) {
                throw IOException(
                    "Importazione $catalogName annullata per sicurezza: ricevuti $importedCount record " +
                        "rispetto ai $previousCount esistenti (soglia minima 80%: $minAcceptable). " +
                        "Il catalogo precedente è stato preservato."
                )
            }
        }
    }
}
