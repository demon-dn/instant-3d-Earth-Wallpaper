package com.ecosystem.earthwallpaper.satellites

import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Pure JVM parser for NORAD two-line element sets (2-line and 3-line formats).
 *
 * Only the tracked stations ([StationId]) are returned: matched first by exact NORAD catalog
 * number, then by case-insensitive name. Every accepted pair has length `>= 69`, `"1 "` / `"2 "`
 * prefixes, matching catalog numbers and valid mod-10 checksums on both lines.
 */
object TleParser {

    const val TLE_LINE_LENGTH: Int = 69
    private const val MILLIS_PER_DAY = 86_400_000.0

    /** Standard NORAD mod-10 checksum over the first 68 columns: digits add value, `'-'` adds 1. */
    fun checksumMod10(line: String): Int {
        var sum = 0
        val end = minOf(line.length, TLE_LINE_LENGTH - 1)
        for (i in 0 until end) {
            val c = line[i]
            if (c in '0'..'9') sum += c - '0' else if (c == '-') sum += 1
        }
        return sum % 10
    }

    fun isChecksumValid(line: String): Boolean =
        line.length >= TLE_LINE_LENGTH &&
            line[TLE_LINE_LENGTH - 1] in '0'..'9' &&
            line[TLE_LINE_LENGTH - 1] - '0' == checksumMod10(line)

    /** Decodes the line-1 epoch (`YYDDD.DDDDDDDD`, `yy >= 57 -> 19xx`, else `20xx`) to UTC millis. */
    fun decodeEpochUtcMillis(line1: String): Long? {
        if (line1.length < 32) return null
        val yy = line1.substring(18, 20).trim().toIntOrNull() ?: return null
        val dayOfYear = line1.substring(20, 32).trim().toDoubleOrNull() ?: return null
        if (!dayOfYear.isFinite() || dayOfYear < 1.0 || dayOfYear >= 367.0) return null
        val year = if (yy >= 57) 1900 + yy else 2000 + yy
        val yearStartMs = LocalDate.of(year, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        return yearStartMs + Math.round((dayOfYear - 1.0) * MILLIS_PER_DAY)
    }

    /** Priority 1: exact NORAD id. Priority 2: case-insensitive name fallback. */
    fun resolveStationId(noradId: Int?, name: String?): StationId? {
        StationId.entries.firstOrNull { it.noradId == noradId }?.let { return it }
        val n = name?.trim()?.uppercase() ?: return null
        return when (n) {
            "ISS (ZARYA)", "ZARYA", "ISS" -> StationId.ISS
            "CSS (TIANHE)", "TIANHE", "TIANGONG", "CSS" -> StationId.TIANGONG
            else -> null
        }
    }

    /** Returns every valid tracked-station record found in [text] (other satellites are skipped). */
    fun parseRecords(text: String): List<TleRecord> {
        val lines = text.lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
            .toList()
        val out = ArrayList<TleRecord>(2)
        var pendingName: String? = null
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("1 ") && i + 1 < lines.size && lines[i + 1].startsWith("2 ")) {
                parsePair(pendingName, line, lines[i + 1])?.let { out.add(it) }
                pendingName = null
                i += 2
                continue
            }
            pendingName = if (line.startsWith("1 ") || line.startsWith("2 ")) null else line.trim().removePrefix("0 ")
            i++
        }
        return out
    }

    /** Builds a [StationTleSet], keeping the newest epoch per station. */
    fun parseStations(text: String, sourceTag: TleDataOrigin, fetchedAtUtcMillis: Long): StationTleSet {
        var iss: TleRecord? = null
        var tiangong: TleRecord? = null
        for (r in parseRecords(text)) {
            when (r.stationId) {
                StationId.ISS -> if (iss == null || r.epochUtcMillis > iss.epochUtcMillis) iss = r
                StationId.TIANGONG -> if (tiangong == null || r.epochUtcMillis > tiangong.epochUtcMillis) tiangong = r
            }
        }
        return StationTleSet(iss, tiangong, sourceTag, fetchedAtUtcMillis)
    }

    private fun parsePair(name: String?, rawLine1: String, rawLine2: String): TleRecord? {
        if (rawLine1.length < TLE_LINE_LENGTH || rawLine2.length < TLE_LINE_LENGTH) return null
        val line1 = rawLine1.substring(0, TLE_LINE_LENGTH)
        val line2 = rawLine2.substring(0, TLE_LINE_LENGTH)
        if (!isChecksumValid(line1) || !isChecksumValid(line2)) return null
        val id1 = line1.substring(2, 7).trim().toIntOrNull() ?: return null
        val id2 = line2.substring(2, 7).trim().toIntOrNull() ?: return null
        if (id1 != id2) return null
        val epoch = decodeEpochUtcMillis(line1) ?: return null
        val station = resolveStationId(id1, name) ?: return null
        return TleRecord(
            stationId = station,
            name = name ?: station.name,
            noradId = id1,
            line1 = line1,
            line2 = line2,
            epochUtcMillis = epoch,
        )
    }
}
