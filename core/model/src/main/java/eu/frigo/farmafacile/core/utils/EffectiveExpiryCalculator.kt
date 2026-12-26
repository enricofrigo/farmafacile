package eu.frigo.farmafacile.core.utils

import java.time.LocalDate

/**
 * Result of calculating a medicine's effective expiration date combining the printed
 * package expiry date with the Period After Opening (PAO) limit.
 *
 * Effective expiry is always `min(packageExpiryDate, openedDate + paoDays)`.
 */
data class EffectiveExpiryResult(
    val effectiveExpiryDate: LocalDate?,
    val packageExpiryDate: LocalDate?,
    val paoExpiryDate: LocalDate?,
    val isPaoDriven: Boolean,
    val status: ExpiryStatus
)

object EffectiveExpiryCalculator {

    fun calculate(
        packageExpiryDate: LocalDate?,
        openedDate: LocalDate?,
        paoDays: Int?,
        referenceDate: LocalDate = LocalDate.now(),
        recalculateOnOpen: Boolean = true
    ): EffectiveExpiryResult {
        val validPaoDays = paoDays?.takeIf { it > 0 }
        val paoExpiryDate = if (openedDate != null && validPaoDays != null) {
            openedDate.plusDays(validPaoDays.toLong())
        } else {
            null
        }

        val (effectiveDate, isPaoDriven) = if (!recalculateOnOpen) {
            packageExpiryDate to false
        } else {
            when {
                packageExpiryDate != null && paoExpiryDate != null -> {
                    if (paoExpiryDate.isBefore(packageExpiryDate)) {
                        paoExpiryDate to true
                    } else {
                        packageExpiryDate to false
                    }
                }
                paoExpiryDate != null -> paoExpiryDate to true
                packageExpiryDate != null -> packageExpiryDate to false
                else -> null to false
            }
        }

        return EffectiveExpiryResult(
            effectiveExpiryDate = effectiveDate,
            packageExpiryDate = packageExpiryDate,
            paoExpiryDate = paoExpiryDate,
            isPaoDriven = isPaoDriven,
            status = ExpiryUrgencyCalculator.calculate(effectiveDate, referenceDate)
        )
    }
}
