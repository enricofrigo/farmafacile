package eu.frigo.farmafacile.data.remote.aifa

import eu.frigo.farmafacile.data.local.aifa.AifaMedicineEntity
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

/**
 * High-performance streaming parser for AIFA CSV files (e.g., confezioni_fornitura.csv ~82MB).
 * Supports RFC 4180 multi-line quoted fields and validates mandatory column headers strictly.
 */
class AifaCsvStreamingParser {

    companion object {
        const val BATCH_SIZE = 1000
    }

    /**
     * Parses the CSV stream in memory-efficient batches and invokes [onBatchParsed] for each batch.
     *
     * @param inputStream The byte stream of the CSV file.
     * @param onBatchParsed Callback receiving (batch, runningTotalCount).
     * @return Total count of imported medicine records.
     */
    suspend fun parseStream(
        inputStream: InputStream,
        onBatchParsed: suspend (batch: List<AifaMedicineEntity>, runningTotal: Int) -> Unit
    ): Int {
        val reader = BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8))
        var totalCount = 0
        val currentBatch = ArrayList<AifaMedicineEntity>(BATCH_SIZE)

        val headerRecord = readCsvRecord(reader)
            ?: throw IOException("File CSV AIFA vuoto: intestazione mancante")
        val headers = parseCsvLine(headerRecord)
        val headerMap = headers.mapIndexed { index, name ->
            name.trim().trimStart('\uFEFF').uppercase() to index
        }.toMap()

        val aicIndex = headerMap["CODICE_AIC"]
            ?: throw IOException("Intestazione CSV AIFA non valida: colonna CODICE_AIC mancante")
        val denominazioneIndex = headerMap["DENOMINAZIONE"]
            ?: throw IOException("Intestazione CSV AIFA non valida: colonna DENOMINAZIONE mancante")

        val descrizioneIndex = headerMap["DESCRIZIONE"]
        val dittaIndex = headerMap["RAGIONE_SOCIALE"]
        val statoIndex = headerMap["STATO_AMMINISTRATIVO"]
        val formaIndex = headerMap["FORMA"]
        val atcIndex = headerMap["CODICE_ATC"]
        val paIndex = headerMap["PA_ASSOCIATI"]
        val fornituraIndex = headerMap["FORNITURA"]
        val fiIndex = headerMap["LINK_FI"]
        val rcpIndex = headerMap["LINK_RCP"]

        var record: String? = readCsvRecord(reader)
        while (record != null) {
            if (record.isNotBlank()) {
                val tokens = parseCsvLine(record)
                if (tokens.size > aicIndex) {
                    val rawAic = tokens.getOrNull(aicIndex)?.trim() ?: ""
                    val normalizedAic = normalizeAic(rawAic)

                    if (normalizedAic.isNotBlank() && normalizedAic.length == 9) {
                        val entity = AifaMedicineEntity(
                            aic = normalizedAic,
                            denominazione = tokens.getOrNull(denominazioneIndex)?.trim() ?: "",
                            descrizione = descrizioneIndex?.let { tokens.getOrNull(it)?.trim() } ?: "",
                            principioAttivo = paIndex?.let { tokens.getOrNull(it)?.trim()?.takeIf(String::isNotBlank) },
                            ditta = dittaIndex?.let { tokens.getOrNull(it)?.trim()?.takeIf(String::isNotBlank) },
                            forma = formaIndex?.let { tokens.getOrNull(it)?.trim()?.takeIf(String::isNotBlank) },
                            codiceAtc = atcIndex?.let { tokens.getOrNull(it)?.trim()?.takeIf(String::isNotBlank) },
                            linkBugiardino = fiIndex?.let { tokens.getOrNull(it)?.trim()?.takeIf(String::isNotBlank) },
                            linkRcp = rcpIndex?.let { tokens.getOrNull(it)?.trim()?.takeIf(String::isNotBlank) },
                            statoAmministrativo = statoIndex?.let { tokens.getOrNull(it)?.trim()?.takeIf(String::isNotBlank) },
                            fornitura = fornituraIndex?.let { tokens.getOrNull(it)?.trim()?.takeIf(String::isNotBlank) }
                        )

                        currentBatch.add(entity)
                        totalCount++

                        if (currentBatch.size >= BATCH_SIZE) {
                            onBatchParsed(ArrayList(currentBatch), totalCount)
                            currentBatch.clear()
                        }
                    }
                }
            }
            record = readCsvRecord(reader)
        }

        if (currentBatch.isNotEmpty()) {
            onBatchParsed(ArrayList(currentBatch), totalCount)
            currentBatch.clear()
        }

        return totalCount
    }

    /**
     * Reads a complete RFC 4180 CSV record, accumulating continuation lines when a quoted field
     * contains embedded newlines.
     */
    private fun readCsvRecord(reader: BufferedReader): String? {
        val firstLine = reader.readLine() ?: return null
        if (!hasUnclosedQuotes(firstLine)) return firstLine

        val recordBuilder = StringBuilder(firstLine)
        var inQuotes = true
        while (inQuotes) {
            val nextLine = reader.readLine() ?: break
            recordBuilder.append('\n').append(nextLine)
            inQuotes = hasUnclosedQuotes(recordBuilder)
        }
        return recordBuilder.toString()
    }

    private fun hasUnclosedQuotes(text: CharSequence): Boolean {
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            if (text[i] == '"') {
                if (inQuotes && i + 1 < text.length && text[i + 1] == '"') {
                    i++ // skip escaped double quote
                } else {
                    inQuotes = !inQuotes
                }
            }
            i++
        }
        return inQuotes
    }

    fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val sb = java.lang.StringBuilder()
        var inQuotes = false
        var i = 0

        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ';' && !inQuotes -> {
                    result.add(sb.toString())
                    sb.setLength(0)
                }
                else -> {
                    sb.append(c)
                }
            }
            i++
        }
        result.add(sb.toString())
        return result
    }

    private fun normalizeAic(aic: String): String {
        val clean = aic.filter { it.isDigit() }
        return when {
            clean.length == 9 -> clean
            clean.length in 1..8 -> clean.padStart(9, '0')
            clean.length > 9 -> clean.takeLast(9)
            else -> clean
        }
    }
}
