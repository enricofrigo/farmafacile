package eu.frigo.farmafacile.core.barcode

import eu.frigo.farmafacile.core.gs1.Gs1BarcodeData
import eu.frigo.farmafacile.core.gs1.Gs1DataMatrixParser
import javax.inject.Inject

/**
 * Result of classifying a scanned pharmaceutical / medical device barcode.
 */
sealed class ClassifiedBarcode {
    data class Gs1DataMatrix(val data: Gs1BarcodeData) : ClassifiedBarcode()
    data class ItalianCode32Aic(
        val aic: String,
        val rawCode32: String,
        val serialNumber: String? = null
    ) : ClassifiedBarcode()
    data class EanOrMinsan(val code: String) : ClassifiedBarcode()
    data class IgnoredOpticalStampSerial(val rawContent: String) : ClassifiedBarcode()
    data class Unknown(val rawContent: String) : ClassifiedBarcode()
}

/**
 * Classifies raw barcode strings scanned from Italian & EU pharmaceutical packaging:
 * 1. GS1 DataMatrix (2027 FMD / UDI)
 * 2. Italian Optical Stamp Code 32 -> 9-digit AIC (filtering out the second serial barcode on the stamp)
 * 3. EAN-13 / EAN-8 / MINSAN (9-digit parafarmaci)
 * 4. Unknown / fallback
 */
class PharmaBarcodeClassifier @Inject constructor(
    private val gs1Parser: Gs1DataMatrixParser
) {

    fun classify(rawInput: String?): ClassifiedBarcode {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) return ClassifiedBarcode.Unknown("")

        // 1. Check Italian Code 32 (6-char Base-32 or A + 6-char Base-32) before GS1 heuristic
        val decodedCode32Aic = ItalianCode32Decoder.decodeToAic(trimmed)
        if (decodedCode32Aic != null) {
            return ClassifiedBarcode.ItalianCode32Aic(
                aic = decodedCode32Aic,
                rawCode32 = trimmed
            )
        }

        // 1b. Check Italian IPZS Optical Stamp rectangular DataMatrix (DM 30/05/2014):
        //     <10-digit targa serial><6-char Code 32>, e.g. 000353159419XMP8 or 010730820708LL68
        val opticalStampData = ItalianCode32Decoder.decodeOpticalStampDataMatrix(trimmed)
        if (opticalStampData != null) {
            return ClassifiedBarcode.ItalianCode32Aic(
                aic = opticalStampData.aic,
                rawCode32 = opticalStampData.rawCode32,
                serialNumber = opticalStampData.serialNumber
            )
        }

        // 2. Check GS1 DataMatrix / GS1-128 structured data
        val looksLikeGs1 = trimmed.startsWith("]") ||
            trimmed.contains(Gs1DataMatrixParser.GS_CHAR) ||
            trimmed.contains("(") ||
            trimmed.length > 14
        if (looksLikeGs1) {
            val parsed = gs1Parser.parse(trimmed)
            if (parsed.hasStructuredData) {
                return ClassifiedBarcode.Gs1DataMatrix(parsed)
            }
        }

        // 3. Check EAN-13 / EAN-8 (strictly numeric with valid EAN check digit)
        if (trimmed.all { it.isDigit() }) {
            if ((trimmed.length == 13 || trimmed.length == 8) && isValidEanCheckDigit(trimmed)) {
                return ClassifiedBarcode.EanOrMinsan(trimmed)
            }
            // 9-digit numeric MINSAN (starts with 9) or explicit 9-digit AIC with valid check digit
            if (trimmed.length == 9 && (trimmed.startsWith("9") || trimmed.startsWith("0")) &&
                ItalianCode32Decoder.isValidAicCheckDigit(trimmed)
            ) {
                return ClassifiedBarcode.EanOrMinsan(trimmed)
            }
            // Optical stamp secondary barcode: numeric package serial (typically 9-10 digits, not a valid AIC/EAN)
            if (trimmed.length in 7..12) {
                return ClassifiedBarcode.IgnoredOpticalStampSerial(trimmed)
            }
        }

        // 4. Fallback: try GS1 parser in case of short GS1 payload (e.g. AI 240 / AI 716 alone)
        val fallbackGs1 = gs1Parser.parse(trimmed)
        if (fallbackGs1.hasStructuredData) {
            return ClassifiedBarcode.Gs1DataMatrix(fallbackGs1)
        }

        return ClassifiedBarcode.Unknown(trimmed)
    }

    private fun isValidEanCheckDigit(digits: String): Boolean {
        if (digits.length != 8 && digits.length != 13) return false
        var sum = 0
        val bodyLength = digits.length - 1
        for (i in 0 until bodyLength) {
            val d = digits[bodyLength - 1 - i] - '0'
            sum += if (i % 2 == 0) d * 3 else d
        }
        val expected = (10 - (sum % 10)) % 10
        return expected == (digits.last() - '0')
    }
}
