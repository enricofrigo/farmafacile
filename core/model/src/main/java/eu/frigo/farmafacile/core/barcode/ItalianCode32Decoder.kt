package eu.frigo.farmafacile.core.barcode

/**
 * Decoded fields from an Italian pharmaceutical optical stamp (Bollino Ottico IPZS).
 */
data class ItalianOpticalStampData(
    val aic: String,
    val rawCode32: String,
    val serialNumber: String? = null
)

/**
 * Pure JVM decoder for Italian Pharmacode — Code 32 (Bollino Ottico Italiano) encoded on Code 39,
 * as well as the rectangular 2D DataMatrix introduced by DM 30 maggio 2014 (IPZS) on the same stamp.
 *
 * Specification (Ministero della Salute / AIFA / IPZS):
 * - Code 32 (Code 39): 6 characters in Base-32 alphabet `0123456789BCDFGHJKLMNPQRSTUVWXYZ`
 *   (excludes vowels A, E, I, O). Optional leading/trailing `*` and optional human-readable prefix `A`.
 * - Decoded integer is zero-padded to 9 decimal digits (`0XXXXXXXX` for medicines, `9XXXXXXXX` for parafarmaci).
 * - The 9th digit is a modulo-10 check digit computed over the first 8 digits:
 *   even 0-based positions (0,2,4,6) added as-is; odd 0-based positions (1,3,5,7) doubled with digits summed.
 * - IPZS Optical Stamp DataMatrix (DM 30/05/2014, 16 chars): `<10-digit targa serial (9 digits + mod-10 check digit)><6-char Code 32>`,
 *   e.g. `000353159419XMP8` -> serial `000353159`, Code 32 `19XMP8` -> AIC `043962024`.
 */
object ItalianCode32Decoder {

    const val ALPHABET = "0123456789BCDFGHJKLMNPQRSTUVWXYZ"
    private const val CODE32_LENGTH = 6
    private const val AIC_LENGTH = 9
    private const val MAX_AIC_VALUE = 999_999_999L
    private val SYMBOLOGY_PREFIX_REGEX = Regex("^\\][cCdDeEqQ][0-9]")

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
     * Decodes the rectangular 2D DataMatrix printed on Italian IPZS pharmaceutical optical stamps
     * (DM 30 maggio 2014): `<10-digit targa serial (9 digits + mod-10 check digit)><6-char Code 32>`,
     * e.g. `000353159419XMP8` -> AIC `043962024`, serial `000353159`.
     *
     * Also accepts optional symbology prefixes (`]d1`, `]d2`, ...), optional `A` before the 6-char
     * Code 32 body (17 chars), and 15-char `<9-digit serial><6-char alphanumeric Code 32>` variants.
     * Guards against colliding with pure-numeric GS1 `(01)<valid GTIN-14>` payloads.
     */
    fun decodeOpticalStampDataMatrix(rawInput: String?): ItalianOpticalStampData? {
        if (rawInput.isNullOrBlank()) return null

        val normalized = rawInput.trim()
            .replace(SYMBOLOGY_PREFIX_REGEX, "")
            .trim()
            .uppercase()

        if (normalized.length !in 15..17) return null

        // Never intercept a pure-numeric GS1 (01) + valid GTIN-14 payload (16 digits)
        if (normalized.length == 16 &&
            normalized.startsWith("01") &&
            normalized.all { it.isDigit() } &&
            isValidGs1Mod10CheckDigit(normalized.substring(2))
        ) {
            return null
        }

        val (serialPart, code32Part) = when (normalized.length) {
            16 -> normalized.substring(0, 10) to normalized.substring(10)
            17 -> {
                if (normalized[10] != 'A') return null
                normalized.substring(0, 10) to normalized.substring(11)
            }
            15 -> normalized.substring(0, 9) to normalized.substring(9)
            else -> return null
        }

        if (!serialPart.all { it.isDigit() }) return null
        val aic = decodeToAic(code32Part) ?: return null

        val hasBase32Letter = code32Part.any { it.isLetter() }
        if (serialPart.length == 10) {
            val validSerialCheck = isValidGs1Mod10CheckDigit(serialPart)
            if (!validSerialCheck && !hasBase32Letter) return null
            // Strip the 10th ITF check digit so serialNumber matches the 9-digit printed targa
            return ItalianOpticalStampData(
                aic = aic,
                rawCode32 = code32Part,
                serialNumber = serialPart.take(9)
            )
        }

        // 15-char fallback (<9-digit serial><6-char alphanumeric Code 32>)
        if (!hasBase32Letter) return null
        return ItalianOpticalStampData(
            aic = aic,
            rawCode32 = code32Part,
            serialNumber = serialPart
        )
    }

    /**
     * Validates standard GS1 / EAN / ITF modulo-10 check digit (weights 3, 1 from right to left).
     */
    fun isValidGs1Mod10CheckDigit(digits: String): Boolean {
        if (digits.length < 2 || !digits.all { it.isDigit() }) return false
        var sum = 0
        val bodyLength = digits.length - 1
        for (i in 0 until bodyLength) {
            val d = digits[bodyLength - 1 - i] - '0'
            sum += if (i % 2 == 0) d * 3 else d
        }
        val expected = (10 - (sum % 10)) % 10
        return expected == (digits.last() - '0')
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
