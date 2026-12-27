package eu.frigo.farmafacile.core.barcode

import eu.frigo.farmafacile.core.gs1.Gs1BarcodeData

/**
 * Result of fusing one or more barcodes detected in the same camera frame, across a short
 * live-scan fusion window, or inside a static photograph.
 */
data class MergedBarcodeResult(
    val data: Gs1BarcodeData,
    val isCode32Scan: Boolean,
    val rawUnknownFallback: String?,
    val hasStructuredCode: Boolean
) {
    /**
     * True when both an Italian AIC and an expiration date are already available,
     * allowing live scanning to finalize immediately without waiting for extra frames.
     */
    val isCompleteForFastFinalize: Boolean
        get() = !data.aic.isNullOrBlank() && data.expirationDate != null
}

/**
 * Pure JVM merger combining complementary pharmaceutical / medical device barcodes
 * (e.g. IPZS optical stamp Code 32 + IPZS rectangular DataMatrix + GS1 FMD/UDI DataMatrix + EAN-13)
 * into a single enriched [MergedBarcodeResult].
 *
 * Priority rules:
 * - Secondary optical stamp serials ([ClassifiedBarcode.IgnoredOpticalStampSerial]) are always dropped.
 * - [ClassifiedBarcode.Unknown] codes (e.g. promotional QR codes next to the stamp) are ignored
 *   whenever at least one structured pharmaceutical code is present.
 * - AIC priority: GS1 AI 716 -> IPZS DataMatrix / Code 32 -> 9-digit MINSAN/AIC.
 * - Serial priority: GS1 AI 21 -> IPZS DataMatrix 9-digit targa.
 * - GTIN priority: GS1 AI 01 -> EAN-13 / EAN-8.
 * - Expiry / lot / manufacturer code (AI 240/241) / EU NHRN are merged from GS1 DataMatrix entries.
 */
object BarcodeFusionMerger {

    fun merge(
        rawBarcodes: Collection<String>,
        classifier: PharmaBarcodeClassifier
    ): MergedBarcodeResult? {
        if (rawBarcodes.isEmpty()) return null

        val classified = rawBarcodes
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .map { it to classifier.classify(it) }
            .filter { (_, c) -> c !is ClassifiedBarcode.IgnoredOpticalStampSerial }
            .toList()

        if (classified.isEmpty()) return null

        val gs1Entries = classified.mapNotNull { (raw, c) ->
            (c as? ClassifiedBarcode.Gs1DataMatrix)?.let { raw to it.data }
        }
        val code32Entries = classified.mapNotNull { (raw, c) ->
            (c as? ClassifiedBarcode.ItalianCode32Aic)?.let { raw to it }
        }
        val eanEntries = classified.mapNotNull { (raw, c) ->
            (c as? ClassifiedBarcode.EanOrMinsan)?.let { raw to it }
        }

        val hasStructured = gs1Entries.isNotEmpty() || code32Entries.isNotEmpty() || eanEntries.isNotEmpty()
        if (!hasStructured) {
            val firstUnknownRaw = classified.first().first
            return MergedBarcodeResult(
                data = Gs1BarcodeData(rawContent = firstUnknownRaw),
                isCode32Scan = false,
                rawUnknownFallback = firstUnknownRaw,
                hasStructuredCode = false
            )
        }

        // Prefer IPZS rectangular DataMatrix (carries both AIC and 9-digit targa serial) over bare Code 39
        val preferredCode32 = code32Entries.firstOrNull { !it.second.serialNumber.isNullOrBlank() }
            ?: code32Entries.firstOrNull()

        val nineDigitEanAic = eanEntries.firstOrNull { it.second.code.length == 9 }?.second?.code
        val productGtinEan = eanEntries.firstOrNull { it.second.code.length != 9 }?.second?.code

        val mergedAic = gs1Entries.firstNotNullOfOrNull { it.second.aic?.takeIf(String::isNotBlank) }
            ?: preferredCode32?.second?.aic
            ?: nineDigitEanAic

        val mergedGtin = gs1Entries.firstNotNullOfOrNull { it.second.gtin?.takeIf(String::isNotBlank) }
            ?: productGtinEan

        val mergedExpiry = gs1Entries.firstNotNullOfOrNull { it.second.expirationDate }
        val mergedLot = gs1Entries.firstNotNullOfOrNull { it.second.lotNumber?.takeIf(String::isNotBlank) }
        val mergedSerial = gs1Entries.firstNotNullOfOrNull { it.second.serialNumber?.takeIf(String::isNotBlank) }
            ?: preferredCode32?.second?.serialNumber?.takeIf(String::isNotBlank)
        val mergedManufacturerCode = gs1Entries.firstNotNullOfOrNull {
            it.second.manufacturerCode?.takeIf(String::isNotBlank)
        }
        val nhrnSource = gs1Entries.firstOrNull { !it.second.nhrn.isNullOrBlank() }?.second

        val primaryRaw = gs1Entries.firstOrNull()?.first
            ?: preferredCode32?.first
            ?: eanEntries.first().first

        val mergedData = Gs1BarcodeData(
            rawContent = primaryRaw,
            aic = mergedAic,
            expirationDate = mergedExpiry,
            lotNumber = mergedLot,
            serialNumber = mergedSerial,
            gtin = mergedGtin,
            manufacturerCode = mergedManufacturerCode,
            nhrn = nhrnSource?.nhrn,
            nhrnAi = nhrnSource?.nhrnAi,
            hasAic = !mergedAic.isNullOrBlank()
        )

        return MergedBarcodeResult(
            data = mergedData,
            isCode32Scan = code32Entries.isNotEmpty(),
            rawUnknownFallback = null,
            hasStructuredCode = true
        )
    }
}
