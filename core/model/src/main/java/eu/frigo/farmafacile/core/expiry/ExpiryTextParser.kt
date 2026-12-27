package eu.frigo.farmafacile.core.expiry

import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Confidence level for an expiry date parsed from OCR text printed or embossed on packaging.
 */
enum class ExpiryParseConfidence {
    /** Date explicitly associated with an expiry label (e.g. SCAD, EXP, CAD, USE BY). */
    HIGH,
    /** Unlabeled date with explicit separator (e.g. 05/2027, 2027-05, 31.05.2027). */
    MEDIUM
}

/**
 * Structured result extracted from box OCR text.
 *
 * @property expiryDate Normalized [LocalDate] (last day of month when only month/year is present).
 * @property matchedText The raw snippet from which the date was extracted (for user verification).
 * @property confidence Whether an explicit expiry keyword like `SCAD`/`EXP` was found nearby.
 * @property isMonthYearOnly True when no day was printed and [expiryDate] defaults to end-of-month.
 */
data class ParsedExpiryText(
    val expiryDate: LocalDate,
    val matchedText: String,
    val confidence: ExpiryParseConfidence,
    val isMonthYearOnly: Boolean
)

/**
 * Pure JVM parser for pharmaceutical expiry dates printed or embossed (stamped without ink)
 * on Italian and European medicine / medical device packaging.
 *
 * Handles:
 * - Labelled expiry dates on the same line or the following line:
 *   `SCAD 05/2027`, `SCAD. 05 27`, `SCAD: 2027/05`, `SCADENZA 12.2028`, `EXP 08-2026`, `CAD 2028/03`, etc.
 * - Unlabelled dates in `MM/YYYY`, `YYYY/MM`, `MM/YY`, `YY/MM` (when YY > 12), `DD/MM/YYYY`,
 *   `YYYY-MM-DD`, `DD/MM/YY`, and textual months (`MAG 2027`, `OCT 28`, `05 DIC 2027`).
 * - Compact digits (`052027`, `202705`, `0527`, `2705`, `31052027`) strictly when anchored to an expiry label.
 * - Common OCR confusions on embossed text (`O`/`o`/`Q` -> `0`, `I`/`l`/`|` -> `1`, `S` -> `5`, `B` -> `8`).
 * - Ignores lot / batch / manufacturing date lines (`LOT`, `LOTTO`, `MFG`, `PROD`, `FAB`, `AIC`, `SN`)
 *   unless an explicit expiry keyword appears later on the same line.
 */
@Singleton
class ExpiryTextParser @Inject constructor() {

    fun parse(
        rawText: String,
        referenceDate: LocalDate = LocalDate.now()
    ): ParsedExpiryText? = parseAllCandidates(rawText, referenceDate).firstOrNull()

    fun parseAllCandidates(
        rawText: String,
        referenceDate: LocalDate = LocalDate.now()
    ): List<ParsedExpiryText> {
        if (rawText.isBlank()) return emptyList()

        val minYear = referenceDate.year - PAST_YEARS_TOLERANCE
        val maxYear = referenceDate.year + FUTURE_YEARS_TOLERANCE

        val lines = rawText
            .replace('\r', '\n')
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val candidates = mutableListOf<ScoredCandidate>()

        for (index in lines.indices) {
            val line = lines[index]
            val upper = normalizeLabelNoise(line)

            val expiryKeywordMatch = EXPIRY_KEYWORD_REGEX.find(upper)
            if (expiryKeywordMatch != null) {
                val tailAfterKeyword = line.substring(expiryKeywordMatch.range.last + 1).trim()
                val sameLineHits = extractDatesFromSegment(
                    segment = tailAfterKeyword,
                    hasExpiryLabel = true,
                    minYear = minYear,
                    maxYear = maxYear
                )
                for (hit in sameLineHits) {
                    candidates.add(
                        ScoredCandidate(
                            result = hit.copy(
                                matchedText = buildMatchedSnippet(
                                    prefix = line.substring(expiryKeywordMatch.range).trim(),
                                    datePart = hit.matchedText
                                ),
                                confidence = ExpiryParseConfidence.HIGH
                            ),
                            score = 100 + hit.formatBonus
                        )
                    )
                }

                // Many boxes print "SCAD." on one line and "05/2027" right underneath it.
                if (sameLineHits.isEmpty() && index + 1 < lines.size) {
                    val nextLine = lines[index + 1]
                    val nextUpper = normalizeLabelNoise(nextLine)
                    val nextIsOtherLabelOnly = NON_EXPIRY_LINE_PREFIX_REGEX.containsMatchIn(nextUpper) &&
                        !EXPIRY_KEYWORD_REGEX.containsMatchIn(nextUpper)
                    if (!nextIsOtherLabelOnly) {
                        val nextLineHits = extractDatesFromSegment(
                            segment = nextLine,
                            hasExpiryLabel = true,
                            minYear = minYear,
                            maxYear = maxYear
                        )
                        for (hit in nextLineHits) {
                            candidates.add(
                                ScoredCandidate(
                                    result = hit.copy(
                                        matchedText = buildMatchedSnippet(
                                            prefix = line.substring(expiryKeywordMatch.range).trim(),
                                            datePart = hit.matchedText
                                        ),
                                        confidence = ExpiryParseConfidence.HIGH
                                    ),
                                    score = 92 + hit.formatBonus
                                )
                            )
                        }
                    }
                }
                continue
            }

            // Skip lines that clearly represent Lot / Batch / Manufacturing / Production / AIC / Serial
            if (NON_EXPIRY_LINE_PREFIX_REGEX.containsMatchIn(upper)) {
                continue
            }

            // Unlabeled line: only accept dates with explicit separators or textual month names
            val unlabeledHits = extractDatesFromSegment(
                segment = line,
                hasExpiryLabel = false,
                minYear = minYear,
                maxYear = maxYear
            )
            for (hit in unlabeledHits) {
                candidates.add(
                    ScoredCandidate(
                        result = hit.copy(confidence = ExpiryParseConfidence.MEDIUM),
                        score = 50 + hit.formatBonus
                    )
                )
            }
        }

        // Deduplicate by LocalDate keeping highest score; then sort by score desc, then later date desc
        // (if a box shows both manufacturing date and expiry date without labels, expiry is the later one).
        return candidates
            .groupBy { it.result.expiryDate }
            .values
            .map { group -> group.maxBy { it.score } }
            .sortedWith(
                compareByDescending<ScoredCandidate> { it.score }
                    .thenByDescending { it.result.expiryDate }
            )
            .map { it.result }
    }

    private fun extractDatesFromSegment(
        segment: String,
        hasExpiryLabel: Boolean,
        minYear: Int,
        maxYear: Int
    ): List<ExtractedHit> {
        if (segment.isBlank()) return emptyList()
        val hits = mutableListOf<ExtractedHit>()

        // Stop before another unrelated label later on the same line (e.g. "05/2027 LOT 25G2444")
        val cleanedSegment = cutBeforeTrailingNonExpiryLabel(segment)
        if (cleanedSegment.isBlank()) return emptyList()

        // 1. Textual month formats (e.g. "MAG 2027", "05 OCT 2028", "DIC/27")
        extractTextualMonthDates(cleanedSegment, minYear, maxYear, hits)

        // Prepare OCR-digit-corrected version for numeric date matching
        val numericFriendly = normalizeOcrDigitsInNumericSpans(cleanedSegment)

        // 2. Full 3-part dates: YYYY-MM-DD / DD-MM-YYYY / DD-MM-YY
        extractThreePartDates(numericFriendly, minYear, maxYear, hits)

        // 3. 2-part month/year or year/month dates with separator (/, -, ., or space):
        //    MM/YYYY, YYYY/MM, MM/YY, YY/MM
        extractTwoPartDates(numericFriendly, hasExpiryLabel, minYear, maxYear, hits)

        // 4. Compact digits without separators (ONLY when anchored to an expiry keyword like SCAD/EXP)
        if (hasExpiryLabel && hits.isEmpty()) {
            extractCompactLabelledDates(numericFriendly, minYear, maxYear, hits)
        }

        return hits
    }

    private fun extractTextualMonthDates(
        segment: String,
        minYear: Int,
        maxYear: Int,
        out: MutableList<ExtractedHit>
    ) {
        val upper = segment.uppercase(Locale.ROOT)
        for (match in TEXT_MONTH_REGEX.findAll(upper)) {
            val dayStr = match.groups[1]?.value?.let(::normalizePureDigitToken)
            val monthToken = match.groups[2]?.value ?: continue
            val yearStr = match.groups[3]?.value?.let(::normalizePureDigitToken) ?: continue

            val month = MONTH_NAME_MAP[monthToken] ?: continue
            val year = parseYear(yearStr, minYear, maxYear) ?: continue
            val day = dayStr?.toIntOrNull()

            val date = buildLocalDate(year, month, day) ?: continue
            out.add(
                ExtractedHit(
                    expiryDate = date,
                    matchedText = match.value.trim(),
                    isMonthYearOnly = day == null,
                    formatBonus = if (yearStr.length == 4) 12 else 8
                )
            )
        }
    }

    private fun extractThreePartDates(
        segment: String,
        minYear: Int,
        maxYear: Int,
        out: MutableList<ExtractedHit>
    ) {
        // YYYY-MM-DD / YYYY/MM/DD / YYYY.MM.DD
        for (match in YMD_REGEX.findAll(segment)) {
            val year = match.groupValues[1].toIntOrNull() ?: continue
            val month = match.groupValues[2].toIntOrNull() ?: continue
            val day = match.groupValues[3].toIntOrNull() ?: continue
            if (year !in minYear..maxYear) continue
            val date = buildLocalDate(year, month, day) ?: continue
            out.add(
                ExtractedHit(
                    expiryDate = date,
                    matchedText = match.value.trim(),
                    isMonthYearOnly = false,
                    formatBonus = 15
                )
            )
        }

        // DD/MM/YYYY or DD/MM/YY
        for (match in DMY_REGEX.findAll(segment)) {
            val day = match.groupValues[1].toIntOrNull() ?: continue
            val month = match.groupValues[2].toIntOrNull() ?: continue
            val yearStr = match.groupValues[3]
            val year = parseYear(yearStr, minYear, maxYear) ?: continue
            val date = buildLocalDate(year, month, day) ?: continue
            out.add(
                ExtractedHit(
                    expiryDate = date,
                    matchedText = match.value.trim(),
                    isMonthYearOnly = false,
                    formatBonus = if (yearStr.length == 4) 15 else 10
                )
            )
        }
    }

    private fun extractTwoPartDates(
        segment: String,
        hasExpiryLabel: Boolean,
        minYear: Int,
        maxYear: Int,
        out: MutableList<ExtractedHit>
    ) {
        // 2a. MM <sep> YYYY (e.g. 05/2027, 5-2027, 05.2027, 05 2027)
        for (match in MY_4_REGEX.findAll(segment)) {
            val month = match.groupValues[1].toIntOrNull() ?: continue
            val sep = match.groupValues[2]
            val year = match.groupValues[3].toIntOrNull() ?: continue
            if (month !in 1..12 || year !in minYear..maxYear) continue
            // Space-only separator without explicit expiry keyword can occasionally match "20 2025" in text;
            // still allow 2-digit month 01..12 when space-separated if hasExpiryLabel or leading zero
            if (sep.isBlank() && !hasExpiryLabel && match.groupValues[1].length == 1) continue
            val date = buildLocalDate(year, month, null) ?: continue
            out.add(
                ExtractedHit(
                    expiryDate = date,
                    matchedText = match.value.trim(),
                    isMonthYearOnly = true,
                    formatBonus = if (sep.isNotBlank()) 14 else 11
                )
            )
        }

        // 2b. YYYY <sep> MM (e.g. 2027/05, 2027-05, 2027.05, 2027 05)
        for (match in YM_4_REGEX.findAll(segment)) {
            val year = match.groupValues[1].toIntOrNull() ?: continue
            val sep = match.groupValues[2]
            val month = match.groupValues[3].toIntOrNull() ?: continue
            if (month !in 1..12 || year !in minYear..maxYear) continue
            if (sep.isBlank() && !hasExpiryLabel && match.groupValues[3].length == 1) continue
            val date = buildLocalDate(year, month, null) ?: continue
            out.add(
                ExtractedHit(
                    expiryDate = date,
                    matchedText = match.value.trim(),
                    isMonthYearOnly = true,
                    formatBonus = if (sep.isNotBlank()) 14 else 11
                )
            )
        }

        // 2c. 2-digit pairs: MM/YY or YY/MM (e.g. 05/27, 05 27, 27/05, 28-03)
        // Skip if already covered by 3-part or 4-digit year match on the exact same range.
        for (match in TWO_DIGIT_PAIR_REGEX.findAll(segment)) {
            val firstStr = match.groupValues[1]
            val sep = match.groupValues[2]
            val secondStr = match.groupValues[3]

            // Require an explicit separator (/, -, .) unless an expiry keyword was found on this line/above
            if (sep.isBlank() && !hasExpiryLabel) continue

            val first = firstStr.toIntOrNull() ?: continue
            val second = secondStr.toIntOrNull() ?: continue

            val (year, month) = resolveTwoDigitPair(first, second, minYear, maxYear) ?: continue
            val date = buildLocalDate(year, month, null) ?: continue
            out.add(
                ExtractedHit(
                    expiryDate = date,
                    matchedText = match.value.trim(),
                    isMonthYearOnly = true,
                    formatBonus = if (sep.isNotBlank()) 9 else 6
                )
            )
        }
    }

    private fun extractCompactLabelledDates(
        segment: String,
        minYear: Int,
        maxYear: Int,
        out: MutableList<ExtractedHit>
    ) {
        for (match in COMPACT_DIGITS_REGEX.findAll(segment)) {
            val digits = match.value
            when (digits.length) {
                8 -> {
                    // Try YYYYMMDD then DDMMYYYY
                    val y1 = digits.substring(0, 4).toInt()
                    val m1 = digits.substring(4, 6).toInt()
                    val d1 = digits.substring(6, 8).toInt()
                    val asYmd = if (y1 in minYear..maxYear) buildLocalDate(y1, m1, d1) else null

                    val d2 = digits.substring(0, 2).toInt()
                    val m2 = digits.substring(2, 4).toInt()
                    val y2 = digits.substring(4, 8).toInt()
                    val asDmy = if (y2 in minYear..maxYear) buildLocalDate(y2, m2, d2) else null

                    val picked = asYmd ?: asDmy ?: continue
                    out.add(ExtractedHit(picked, digits, isMonthYearOnly = false, formatBonus = 7))
                }
                6 -> {
                    // Try MMYYYY then YYYYMM
                    val m1 = digits.substring(0, 2).toInt()
                    val y1 = digits.substring(2, 6).toInt()
                    val asMy = if (m1 in 1..12 && y1 in minYear..maxYear) buildLocalDate(y1, m1, null) else null

                    val y2 = digits.substring(0, 4).toInt()
                    val m2 = digits.substring(4, 6).toInt()
                    val asYm = if (m2 in 1..12 && y2 in minYear..maxYear) buildLocalDate(y2, m2, null) else null

                    val picked = asMy ?: asYm ?: continue
                    out.add(ExtractedHit(picked, digits, isMonthYearOnly = true, formatBonus = 7))
                }
                4 -> {
                    val first = digits.substring(0, 2).toInt()
                    val second = digits.substring(2, 4).toInt()
                    val (year, month) = resolveTwoDigitPair(first, second, minYear, maxYear) ?: continue
                    val date = buildLocalDate(year, month, null) ?: continue
                    out.add(ExtractedHit(date, digits, isMonthYearOnly = true, formatBonus = 5))
                }
            }
        }
    }

    private fun resolveTwoDigitPair(
        first: Int,
        second: Int,
        minYear: Int,
        maxYear: Int
    ): Pair<Int, Int>? {
        val asMmYy = if (first in 1..12 && (2000 + second) in minYear..maxYear) {
            (2000 + second) to first
        } else null

        val asYyMm = if (second in 1..12 && (2000 + first) in minYear..maxYear) {
            (2000 + first) to second
        } else null

        // If unambiguous, pick the valid interpretation.
        // Because minYear..maxYear is around 2021..2041, two-digit years are always > 12,
        // making MM/YY vs YY/MM completely unambiguous!
        return when {
            asMmYy != null && asYyMm == null -> asMmYy
            asYyMm != null && asMmYy == null -> asYyMm
            asMmYy != null -> asMmYy // Prefer Italian standard MM/YY if ever ambiguous
            else -> null
        }
    }

    private fun parseYear(raw: String, minYear: Int, maxYear: Int): Int? {
        val value = raw.toIntOrNull() ?: return null
        val fullYear = when (raw.length) {
            4 -> value
            2 -> 2000 + value
            else -> return null
        }
        return fullYear.takeIf { it in minYear..maxYear }
    }

    private fun buildLocalDate(year: Int, month: Int, day: Int?): LocalDate? {
        if (month !in 1..12) return null
        return runCatching {
            val ym = YearMonth.of(year, month)
            if (day == null) {
                ym.atEndOfMonth()
            } else {
                if (day !in 1..ym.lengthOfMonth()) return null
                LocalDate.of(year, month, day)
            }
        }.getOrNull()
    }

    private fun cutBeforeTrailingNonExpiryLabel(segment: String): String {
        val match = TRAILING_NON_EXPIRY_LABEL_REGEX.find(segment.uppercase(Locale.ROOT))
        return if (match != null && match.range.first > 0) {
            segment.substring(0, match.range.first).trim()
        } else {
            segment
        }
    }

    private fun normalizeLabelNoise(line: String): String {
        // Fix common embossed OCR confusions inside the "SCAD" keyword itself (e.g. 5CAD, SC4D, S.C.A.D)
        return line.uppercase(Locale.ROOT)
            .replace(Regex("""\b5CAD\b"""), "SCAD")
            .replace(Regex("""\bSC4D\b"""), "SCAD")
            .replace(Regex("""\b5C4D\b"""), "SCAD")
            .replace(Regex("""\bS\s+C\s+A\s+D\b"""), "SCAD")
            .replace(Regex("""\bE\s+X\s+P\b"""), "EXP")
    }

    /**
     * Repairs common OCR character confusions inside numeric-looking date spans
     * (e.g., `O5/2O27` -> `05/2027`, `I2/202B` -> `12/2028`, `0S.27` -> `05.27`),
     * without altering regular alphabetic words.
     */
    private fun normalizeOcrDigitsInNumericSpans(text: String): String {
        return NUMERIC_SPAN_REGEX.replace(text) { match ->
            val token = match.value
            val digitCount = token.count { it.isDigit() }
            val alphaCount = token.count { it.isLetter() }
            // Only coerce tokens that are predominantly digits (e.g. O5/2027, 05/2O27, l2-28)
            if (digitCount >= 2 && digitCount >= alphaCount) {
                normalizePureDigitToken(token)
            } else {
                token
            }
        }
    }

    private fun normalizePureDigitToken(token: String): String {
        val sb = StringBuilder(token.length)
        for (ch in token) {
            sb.append(
                when (ch) {
                    'O', 'o', 'Q', 'D' -> '0'
                    'I', 'l', '|' -> '1'
                    'S', 's' -> '5'
                    'B' -> '8'
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    private fun buildMatchedSnippet(prefix: String, datePart: String): String {
        val cleanPrefix = prefix.trimEnd(':', '.', '/', '-', ' ')
        return if (cleanPrefix.isNotEmpty()) "$cleanPrefix $datePart" else datePart
    }

    private data class ExtractedHit(
        val expiryDate: LocalDate,
        val matchedText: String,
        val isMonthYearOnly: Boolean,
        val formatBonus: Int
    ) {
        fun copy(
            matchedText: String = this.matchedText,
            confidence: ExpiryParseConfidence
        ): ParsedExpiryText = ParsedExpiryText(
            expiryDate = expiryDate,
            matchedText = matchedText,
            confidence = confidence,
            isMonthYearOnly = isMonthYearOnly
        )
    }

    private data class ScoredCandidate(
        val result: ParsedExpiryText,
        val score: Int
    )

    companion object {
        private const val PAST_YEARS_TOLERANCE = 5
        private const val FUTURE_YEARS_TOLERANCE = 15

        private val EXPIRY_KEYWORD_REGEX = Regex(
            """\b(SCADENZA|SCAD|SC|EXPIRATION|EXPIRY|EXP|VALIDITA|VALIDITÀ|VAL|CADUCIDAD|CAD|VERW\.?\s*BIS|VERFALL|USE\s+BY|BBE|ENTRO)\b\.?\s*[:/\-]?"""
        )

        private val NON_EXPIRY_LINE_PREFIX_REGEX = Regex(
            """^\s*(LOTTO|LOT|L\.|L:|BATCH|B\.|B:|CH\.?-?B\.?|MFG|FAB|PROD|DATA\s+PROD|A\.?I\.?C\.?|GTIN|SN|SER|SERIAL|REF)\b"""
        )

        private val TRAILING_NON_EXPIRY_LABEL_REGEX = Regex(
            """\b(LOTTO|LOT|BATCH|MFG|FAB|PROD|A\.?I\.?C\.?|GTIN|SN|REF)\b"""
        )

        private val NUMERIC_SPAN_REGEX = Regex("""[0-9OoQDIl|SsB]+(?:[\s./\-]+[0-9OoQDIl|SsB]+)*""")

        private val YMD_REGEX = Regex("""(?<!\d)((?:19|20)\d{2})\s*[./\-]\s*(\d{1,2})\s*[./\-]\s*(\d{1,2})(?!\d)""")
        private val DMY_REGEX = Regex("""(?<!\d)(\d{1,2})\s*[./\-]\s*(\d{1,2})\s*[./\-]\s*((?:19|20)?\d{2})(?!\d)""")

        // Negative lookbehind/lookahead prevents slicing a 3-part date into a 2-part date
        private val MY_4_REGEX = Regex("""(?<![\d./\-])(\d{1,2})([./\-]|\s+)((?:19|20)\d{2})(?![\d./\-])""")
        private val YM_4_REGEX = Regex("""(?<![\d./\-])((?:19|20)\d{2})([./\-]|\s+)(\d{1,2})(?![\d./\-])""")
        private val TWO_DIGIT_PAIR_REGEX = Regex("""(?<![\d./\-])(\d{2})([./\-]|\s+)(\d{2})(?![\d./\-])""")

        private val COMPACT_DIGITS_REGEX = Regex("""(?<!\d)(\d{8}|\d{6}|\d{4})(?!\d)""")

        private val TEXT_MONTH_REGEX = Regex(
            """(?<!\d)(?:(\d{1,2})[\s./\-]+)?(GEN|FEB|MAR|APR|MAG|GIU|LUG|AGO|SET|OTT|NOV|DIC|JAN|MAY|JUN|JUL|AUG|SEP|OCT|DEC|MAI|OKT|DEZ|AVR|JUIN|JUIL|AOUT|AOÛT)\.?[\s./\-]+((?:19|20)?\d{2})(?!\d)"""
        )

        private val MONTH_NAME_MAP = mapOf(
            "GEN" to 1, "JAN" to 1,
            "FEB" to 2,
            "MAR" to 3,
            "APR" to 4, "AVR" to 4,
            "MAG" to 5, "MAY" to 5, "MAI" to 5,
            "GIU" to 6, "JUN" to 6, "JUIN" to 6,
            "LUG" to 7, "JUL" to 7, "JUIL" to 7,
            "AGO" to 8, "AUG" to 8, "AOUT" to 8, "AOÛT" to 8,
            "SET" to 9, "SEP" to 9,
            "OTT" to 10, "OCT" to 10, "OKT" to 10,
            "NOV" to 11,
            "DIC" to 12, "DEC" to 12, "DEZ" to 12
        )
    }
}
