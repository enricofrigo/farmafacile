package eu.frigo.farmafacile.core.barcode

/**
 * Pure JVM decoder for Italian Pharmacode — Code 32 (Bollino Ottico Italiano) encoded on Code 39.
 *
 * Specification (Ministero della Salute / AIFA):
 * - 6 characters in Base-32 alphabet `0123456789BCDFGHJKLMNPQRSTUVWXYZ` (excludes vowels A, E, I, O).
 * - Optional leading/trailing Code 39 start/stop `*` and optional human-readable prefix `A`.
 * - Decoded integer is zero-padded to 9 decimal digits (`0XXXXXXXX` for medicines, `9XXXXXXXX` for parafarmaci).
 * - The 9th digit is a modulo-10 check digit computed over the first 8 digits:
 *   even 0-based positions (0,2,4,6) added as-is; odd 0-based positions (1,3,5,7) doubled with digits summed.
 */
object ItalianCode32Decoder {

    const val ALPHABET = "0123456789BCDFGHJKLMNPQRSTUVWXYZ"
    private const val CODE32_LENGTH = 6
    private const val AIC_LENGTH = 9
    private const val MAX_AIC_VALUE = 999_999_999L

    /**
     * Decodes a raw Code 39 / Code 32 string into a validated 9-digit Italian AIC code,
     * or returns `null` if the input is not a valid Italian Code 32 pharmacode.
     */
    fun decodeToAic(rawInput: String?): String? {
        if (rawInput.isNullOrBlank()) return null

        var normalized = rawInput.trim().uppercase()
        // Strip optional Code 39 start/stop asterisks
        if (normalized.startsWith("*") && normalized.endsWith("*") && normalized.length >= 2) {
            normalized = normalized.substring(1, normalized.length - 1)
        }
        // Strip optional leading 'A' prefix (used by human-readable notation and some Code 32 scanners)
        if (normalized.length == CODE32_LENGTH + 1 && normalized.startsWith("A")) {
            normalized = normalized.substring(1)
        }

        if (normalized.length != CODE32_LENGTH) return null

        var value = 0L
        for (ch in normalized) {
            val digitValue = ALPHABET.indexOf(ch)
            if (digitValue == -1) return null
            value = value * 32L + digitValue
        }

        if (value <= 0L || value > MAX_AIC_VALUE) return null

        val aic = value.toString().padStart(AIC_LENGTH, '0')
        if (!isValidAicCheckDigit(aic)) return null

        // Italian pharmaceutical AIC codes start with '0' (medicines) or '9' (parafarmaci/MINSAN)
        if (!aic.startsWith("0") && !aic.startsWith("9")) return null

        return aic
    }

    /**
     * Encodes a valid 9-digit Italian AIC code into its 6-character Code 32 Base-32 representation.
     * Useful for testing and barcode generation.
     */
    fun encodeFromAic(aic: String): String? {
        if (!isValidAicCheckDigit(aic)) return null
        var remaining = aic.toLongOrNull() ?: return null
        val chars = CharArray(CODE32_LENGTH)
        for (i in CODE32_LENGTH - 1 downTo 0) {
            chars[i] = ALPHABET[(remaining % 32L).toInt()]
            remaining /= 32L
        }
        return if (remaining == 0L) String(chars) else null
    }

    /**
     * Validates the modulo-10 check digit of a 9-digit Italian AIC code.
     */
    fun isValidAicCheckDigit(aic: String?): Boolean {
        if (aic == null || aic.length != AIC_LENGTH || !aic.all { it.isDigit() }) return false
        var sum = 0
        for (i in 0 until 8) {
            val digit = aic[i] - '0'
            if (i % 2 == 0) {
                sum += digit
            } else {
                val doubled = digit * 2
                sum += (doubled / 10) + (doubled % 10)
            }
        }
        val expectedCheckDigit = sum % 10
        val actualCheckDigit = aic[8] - '0'
        return expectedCheckDigit == actualCheckDigit
    }
}
