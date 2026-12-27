package eu.frigo.farmafacile.core.gs1

import java.time.LocalDate
import java.time.YearMonth

/**
 * GS1 DataMatrix parser for pharmaceutical packaging and healthcare / medical devices.
 *
 * Uses a formal GS1 Application Identifier table for fixed-length and variable-length AIs
 * so unknown/auxiliary AIs (e.g. 11 Production Date, 30 Count, 91-99 Internal) are skipped
 * accurately without misinterpreting their digits as lot, serial, or expiry fields.
 */
class Gs1DataMatrixParser {

    companion object {
        const val GS_CHAR = '\u001D' // ASCII 29 Group Separator
        private val SYMBOLOGY_IDENTIFIER_REGEX = Regex("^\\][cCdDeEqQ][0-9]")
        private val BRACKETED_AI_REGEX = Regex("\\((\\d{2,4})\\)")

        /**
         * Standard GS1 fixed-length Application Identifiers (data length excluding AI digits).
         */
        private val FIXED_LENGTH_AIS: Map<String, Int> = mapOf(
            "00" to 18, // SSCC
            "01" to 14, // GTIN
            "02" to 14, // GTIN of contained trade items
            "11" to 6,  // Production date (YYMMDD)
            "12" to 6,  // Due date (YYMMDD)
            "13" to 6,  // Packaging date (YYMMDD)
            "15" to 6,  // Best before date (YYMMDD)
            "16" to 6,  // Sell by date (YYMMDD)
            "17" to 6,  // Expiration date (YYMMDD)
            "20" to 2,  // Internal product variant
            "41" to 13  // 410-417 GLN (handled via 3-digit prefix below, kept explicit)
        )

        /**
         * 3-digit fixed-length AIs (data length excluding the 3 AI digits).
         */
        private val FIXED_LENGTH_3_AIS: Map<String, Int> = mapOf(
            "410" to 13, "411" to 13, "412" to 13, "413" to 13,
            "414" to 13, "415" to 13, "416" to 13, "417" to 13,
            "716" to 9 // Italian NHRN (AIC)
        )

        /**
         * Standard GS1 variable-length Application Identifiers (max data length, terminated by GS or end).
         */
        private val VARIABLE_LENGTH_AIS: Map<String, Int> = mapOf(
            "10" to 20,  // Batch / Lot
            "21" to 20,  // Serial Number
            "22" to 20,  // Consumer product variant
            "30" to 8,   // Variable count of items
            "37" to 8,   // Count of trade items
            "240" to 30, // Additional product identification (REF / Catalog code)
            "241" to 30, // Customer part number
            "242" to 6,  // Made-to-Order variation number
            "250" to 30, // Secondary serial number
            "710" to 20, "711" to 20, "712" to 20, "713" to 20, "714" to 20, "715" to 20,
            "90" to 30, "91" to 90, "92" to 90, "93" to 90, "94" to 90,
            "95" to 90, "96" to 90, "97" to 90, "98" to 90, "99" to 90
        )

        /**
         * Extracts candidate 9-digit Italian AIC codes from an Italian pharma GTIN-14 / EAN-13
         * when AI 716 is absent. Callers should verify candidates against the AIFA catalog.
         *
         * Italian pharma GTIN-14 format: "0" + "800" (or "80") + 9-digit AIC + check digit.
         */
        fun extractItalianAicCandidatesFromGtin(gtin: String?): List<String> {
            val digits = gtin?.filter { it.isDigit() } ?: return emptyList()
            val ean13 = when (digits.length) {
                14 -> if (digits.startsWith("0")) digits.drop(1) else return emptyList()
                13 -> digits
                else -> return emptyList()
            }
            if (!ean13.startsWith("80")) return emptyList()

            val candidates = linkedSetOf<String>()
            // Standard Italian pharma EAN-13: 80 + 0 + 9-digit AIC + 1 check digit (13 digits)
            if (ean13.startsWith("800")) {
                candidates += ean13.substring(3, 12)
            }
            // Alternative Italian pharma encoding: 80 + 9-digit AIC + 0 + check
            candidates += ean13.substring(2, 11)
            return candidates.toList()
        }
    }

    /**
     * Parses a raw GS1 DataMatrix barcode string into structured [Gs1BarcodeData].
     */
    fun parse(rawInput: String?): Gs1BarcodeData {
        if (rawInput.isNullOrBlank()) {
            return Gs1BarcodeData(rawContent = rawInput ?: "")
        }

        val cleanedInput = cleanSymbologyPrefix(rawInput.trim())

        return if (cleanedInput.contains(BRACKETED_AI_REGEX)) {
            parseBracketedFormat(cleanedInput, rawInput)
        } else {
            parseRawGs1Stream(cleanedInput, rawInput)
        }
    }

    private fun cleanSymbologyPrefix(input: String): String {
        return input.replace(SYMBOLOGY_IDENTIFIER_REGEX, "")
    }

    private fun parseBracketedFormat(input: String, originalRaw: String): Gs1BarcodeData {
        var gtin: String? = null
        var expDate: LocalDate? = null
        var lot: String? = null
        var serial: String? = null
        var aic: String? = null
        var manufacturerCode: String? = null
        var nhrn: String? = null
        var nhrnAi: String? = null

        val tokens = input.split('(').filter { it.isNotBlank() }
        for (token in tokens) {
            val closeIdx = token.indexOf(')')
            if (closeIdx == -1) continue
            val ai = token.substring(0, closeIdx)
            val value = token.substring(closeIdx + 1).trimEnd(GS_CHAR)

            when (ai) {
                "01" -> {
                    val candidate = value.take(14)
                    if (candidate.length == 14 && candidate.all { it.isDigit() }) gtin = candidate
                }
                "17" -> expDate = parseGs1Date(value.take(6))
                "10" -> lot = value.take(20)
                "21" -> serial = value.take(20)
                "716" -> {
                    val candidate = value.take(9)
                    if (candidate.length == 9 && candidate.all { it.isDigit() }) aic = candidate
                }
                "710", "711", "712", "713", "714", "715" -> {
                    nhrnAi = ai
                    nhrn = value.take(20)
                }
                "240" -> manufacturerCode = value.take(30)
                "241" -> if (manufacturerCode == null) manufacturerCode = value.take(30)
            }
        }

        return Gs1BarcodeData(
            rawContent = originalRaw,
            aic = aic,
            expirationDate = expDate,
            lotNumber = lot,
            serialNumber = serial,
            gtin = gtin,
            manufacturerCode = manufacturerCode,
            nhrn = nhrn,
            nhrnAi = nhrnAi
        )
    }

    /**
     * Parses a continuous GS1 stream using the formal AI length table.
     */
    private fun parseRawGs1Stream(input: String, originalRaw: String): Gs1BarcodeData {
        var gtin: String? = null
        var expDate: LocalDate? = null
        var lot: String? = null
        var serial: String? = null
        var aic: String? = null
        var manufacturerCode: String? = null
        var nhrn: String? = null
        var nhrnAi: String? = null

        var index = 0
        val length = input.length

        while (index < length) {
            if (input[index] == GS_CHAR) {
                index++
                continue
            }

            val match = matchAiAt(input, index)
            if (match == null) {
                // Unknown AI: skip to next GS separator if present, otherwise stop parsing safely
                // (never slide 1 char at a time into arbitrary digits of an unknown field)
                val nextGs = input.indexOf(GS_CHAR, index)
                if (nextGs != -1) {
                    index = nextGs + 1
                    continue
                } else {
                    break
                }
            }

            val valueStart = index + match.ai.length
            if (match.isFixedLength) {
                val valueEnd = (valueStart + match.maxLength).coerceAtMost(length)
                val value = if (valueStart < length) input.substring(valueStart, valueEnd) else ""
                when (match.ai) {
                    "01" -> if (value.length == 14 && value.all { it.isDigit() }) gtin = value
                    "17" -> if (value.length == 6) expDate = parseGs1Date(value)
                    "716" -> if (value.length == 9 && value.all { it.isDigit() }) aic = value
                }
                index = valueEnd
            } else {
                val nextGs = input.indexOf(GS_CHAR, valueStart)
                val value = if (nextGs != -1) {
                    input.substring(valueStart, nextGs).take(match.maxLength)
                } else {
                    findVariableFieldValue(input, valueStart, match.maxLength)
                }
                when (match.ai) {
                    "10" -> lot = value
                    "21" -> serial = value
                    "240" -> manufacturerCode = value
                    "241" -> if (manufacturerCode == null) manufacturerCode = value
                    "710", "711", "712", "713", "714", "715" -> {
                        nhrnAi = match.ai
                        nhrn = value
                    }
                }
                index = if (nextGs != -1) nextGs + 1 else valueStart + value.length
            }
        }

        return Gs1BarcodeData(
            rawContent = originalRaw,
            aic = aic,
            expirationDate = expDate,
            lotNumber = lot,
            serialNumber = serial,
            gtin = gtin,
            manufacturerCode = manufacturerCode,
            nhrn = nhrn,
            nhrnAi = nhrnAi
        )
    }

    private data class AiSpec(val ai: String, val maxLength: Int, val isFixedLength: Boolean)

    private fun matchAiAt(input: String, index: Int): AiSpec? {
        val remaining = input.length - index
        if (remaining < 2) return null

        // Check 4-digit measurement AIs (310x..369x, fixed 6 digits)
        if (remaining >= 4) {
            val ai4 = input.substring(index, index + 4)
            if (ai4.all { it.isDigit() } && ai4.substring(0, 2).toInt() in 31..36) {
                return AiSpec(ai4, maxLength = 6, isFixedLength = true)
            }
        }

        // Check 3-digit AIs first (e.g. 716, 240, 241, 410..417, 710..715)
        if (remaining >= 3) {
            val ai3 = input.substring(index, index + 3)
            FIXED_LENGTH_3_AIS[ai3]?.let { return AiSpec(ai3, maxLength = it, isFixedLength = true) }
            VARIABLE_LENGTH_AIS[ai3]?.let { return AiSpec(ai3, maxLength = it, isFixedLength = false) }
        }

        // Check 2-digit AIs (00, 01, 02, 10, 11..17, 20, 21, 22, 30, 37, 90..99)
        val ai2 = input.substring(index, index + 2)
        if (ai2 != "41") {
            FIXED_LENGTH_AIS[ai2]?.let { return AiSpec(ai2, maxLength = it, isFixedLength = true) }
        }
        VARIABLE_LENGTH_AIS[ai2]?.let { return AiSpec(ai2, maxLength = it, isFixedLength = false) }

        return null
    }

    private fun findVariableFieldValue(input: String, start: Int, maxLen: Int): String {
        val maxEnd = (start + maxLen).coerceAtMost(input.length)
        val candidate = input.substring(start, maxEnd)

        val knownAiPrefixes = listOf("716", "240", "241", "17", "01", "21", "10")
        for (i in 1 until candidate.length) {
            val sub = candidate.substring(i)
            if (knownAiPrefixes.any { sub.startsWith(it) }) {
                if (sub.startsWith("716") && sub.length >= 12 && sub.substring(3, 12).all { it.isDigit() }) {
                    return candidate.substring(0, i)
                }
                if (sub.startsWith("17") && sub.length >= 8 && sub.substring(2, 8).all { it.isDigit() }) {
                    return candidate.substring(0, i)
                }
                if (sub.startsWith("01") && sub.length >= 16 && sub.substring(2, 16).all { it.isDigit() }) {
                    return candidate.substring(0, i)
                }
            }
        }

        return candidate
    }

    fun parseGs1Date(dateStr: String?): LocalDate? {
        if (dateStr == null || dateStr.length < 6 || !dateStr.all { it.isDigit() }) {
            return null
        }

        return try {
            val yy = dateStr.substring(0, 2).toInt()
            val mm = dateStr.substring(2, 4).toInt()
            val dd = dateStr.substring(4, 6).toInt()

            if (mm !in 1..12) return null

            val fullYear = if (yy in 0..50) 2000 + yy else 1900 + yy
            val yearMonth = YearMonth.of(fullYear, mm)

            val day = if (dd == 0) {
                yearMonth.lengthOfMonth()
            } else {
                dd.coerceIn(1, yearMonth.lengthOfMonth())
            }

            LocalDate.of(fullYear, mm, day)
        } catch (e: Exception) {
            null
        }
    }
}
