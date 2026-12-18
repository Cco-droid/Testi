package app.weightbridge.core.withings

import app.weightbridge.core.BodyMeasurement
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipInputStream

/**
 * Lukee Withingsin "Vie kaikki terveystiedot" -toiminnon tuottaman zip-tiedoston
 * (tai pelkän weight.csv:n). Sarakkeet tunnistetaan otsikoista, esim.
 * `Date,"Weight (kg)","Fat mass (kg)","Bone mass (kg)","Muscle mass (kg)","Hydration (kg)",Comments`.
 */
object WithingsExport {

    class ParseException(message: String) : Exception(message)

    fun read(bytes: ByteArray, zone: ZoneId): List<BodyMeasurement> = read(ByteArrayInputStream(bytes), zone)

    /** Lukee virrasta; zip-tiedostosta luetaan muistiin vain painotiedostot. */
    fun read(input: InputStream, zone: ZoneId): List<BodyMeasurement> {
        val buffered = BufferedInputStream(input)
        buffered.mark(4)
        val b0 = buffered.read()
        val b1 = buffered.read()
        buffered.reset()
        val isZip = b0 == 'P'.code && b1 == 'K'.code
        val csv = if (isZip) findWeightCsv(buffered) else buffered.readBytes().toString(Charsets.UTF_8)
        return parseCsv(csv, zone)
    }

    private fun findWeightCsv(zip: InputStream): String {
        val candidates = mutableMapOf<String, String>()
        ZipInputStream(zip).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name.substringAfterLast('/').lowercase()
                if (!entry.isDirectory && name.endsWith(".csv") && name.contains("weight")) {
                    candidates[name] = zis.readBytes().toString(Charsets.UTF_8)
                }
            }
        }
        return candidates["weight.csv"] ?: candidates.values.firstOrNull()
            ?: throw ParseException("Tiedostosta ei löytynyt weight.csv-tiedostoa. Valitse Withingsiltä saatu zip-tiedosto.")
    }

    fun parseCsv(text: String, zone: ZoneId): List<BodyMeasurement> {
        val lines = text.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) throw ParseException("Tiedosto on tyhjä")
        val delimiter = if (lines[0].count { it == ';' } > lines[0].count { it == ',' }) ';' else ','
        val header = splitCsvLine(lines[0], delimiter).map { it.trim().lowercase() }

        fun col(predicate: (String) -> Boolean) = header.indexOfFirst(predicate).takeIf { it >= 0 }
        val dateCol = col { it.contains("date") || it.contains("päivä") || it.contains("datum") }
            ?: throw ParseException("Päivämääräsaraketta ei löytynyt")
        val weightCol = col { (it.contains("weight") || it.contains("paino")) && !it.contains("fat") }
            ?: throw ParseException("Painosaraketta ei löytynyt")
        val fatMassCol = col { it.contains("fat") && !it.contains("%") && !it.contains("ratio") && !it.contains("free") }
        val fatPercentCol = col { it.contains("fat") && (it.contains("%") || it.contains("ratio")) }
        val boneCol = col { it.contains("bone") }
        val muscleCol = col { it.contains("muscle") }
        val hydrationCol = col { it.contains("hydration") || it.contains("water") }

        val toKg = if (header[weightCol].contains("lb")) 0.45359237 else 1.0
        val massToKg = { idx: Int -> if (header[idx].contains("lb")) 0.45359237 else 1.0 }

        return lines.drop(1).mapNotNull { line ->
            val cells = splitCsvLine(line, delimiter)
            fun num(idx: Int?): Double? = idx?.let { cells.getOrNull(it) }?.let(::parseNumber)
            val weight = num(weightCol)?.times(toKg)?.takeIf { it in 10.0..500.0 } ?: return@mapNotNull null
            val ts = cells.getOrNull(dateCol)?.let { parseDate(it.trim(), zone) } ?: return@mapNotNull null
            val fatPercent = num(fatPercentCol)
                ?: fatMassCol?.let { c -> num(c)?.times(massToKg(c))?.let { it / weight * 100.0 } }
            BodyMeasurement(
                id = "withings-csv-$ts",
                timestamp = ts,
                weightKg = weight,
                fatPercent = fatPercent?.takeIf { it in 1.0..80.0 },
                boneMassKg = boneCol?.let { c -> num(c)?.times(massToKg(c)) },
                muscleMassKg = muscleCol?.let { c -> num(c)?.times(massToKg(c)) },
                hydrationPercent = hydrationCol?.let { c -> num(c)?.times(massToKg(c))?.let { it / weight * 100.0 } }
                    ?.takeIf { it in 1.0..100.0 },
            )
        }.distinctBy { it.timestamp }.sortedBy { it.timestamp }
    }

    private fun parseNumber(raw: String): Double? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val normalized = if (s.contains(',') && !s.contains('.')) s.replace(',', '.') else s
        return normalized.toDoubleOrNull()
    }

    private val DATE_FORMATS = listOf(
        "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd'T'HH:mm:ss", "yyyy/MM/dd HH:mm:ss",
        "dd.MM.yyyy HH:mm:ss", "d.M.yyyy HH:mm",
    ).map { DateTimeFormatter.ofPattern(it) }

    private fun parseDate(s: String, zone: ZoneId): Long? {
        runCatching { return OffsetDateTime.parse(s).toEpochSecond() }
        for (f in DATE_FORMATS) {
            runCatching { return LocalDateTime.parse(s, f).atZone(zone).toEpochSecond() }
        }
        return null
    }

    internal fun splitCsvLine(line: String, delimiter: Char): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                inQuotes && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> inQuotes = !inQuotes
                c == delimiter && !inQuotes -> { out += sb.toString(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }
}
