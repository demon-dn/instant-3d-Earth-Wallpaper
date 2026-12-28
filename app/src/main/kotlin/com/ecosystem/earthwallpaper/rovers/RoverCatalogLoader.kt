package com.ecosystem.earthwallpaper.rovers

import android.content.Context
import java.io.InputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

data class MmgisWaypoint(
    val lonEastDeg: Float,
    val latDeg: Float,
    val dateIso: String?,
)

/**
 * Dependency-free loader for `assets/catalogs/rovers.json` and NASA/JPL MMGIS GeoJSON waypoints.
 * Uses a minimal pure-Kotlin JSON parser so pure JVM unit tests run without Robolectric or
 * `org.json` Android stubs.
 */
object RoverCatalogLoader {

    const val ASSET_PATH: String = "catalogs/rovers.json"

    private val DISPLAY_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT)

    /**
     * Canonical offline 7-rover fallback matching `docs/1000_stage_2.md` §2.2.
     */
    const val CANONICAL_ROVERS_JSON: String = """{
  "version": 1,
  "updatedAtIso": "2026-12-27",
  "rovers": [
    {
      "id": "pathfinder",
      "nameRu": "Pathfinder (Sojourner)",
      "nameEn": "Pathfinder (Sojourner)",
      "lat": 19.13,
      "lon": 326.78,
      "status": "inactive",
      "lastContactDate": "1997-09-27",
      "agency": "NASA",
      "missionName": "Mars Pathfinder",
      "kind": "rover"
    },
    {
      "id": "spirit",
      "nameRu": "Spirit",
      "nameEn": "Spirit",
      "lat": -14.57,
      "lon": 175.47,
      "status": "inactive",
      "lastContactDate": "2010-03-22",
      "agency": "NASA",
      "missionName": "MER-A",
      "kind": "rover"
    },
    {
      "id": "opportunity",
      "nameRu": "Opportunity",
      "nameEn": "Opportunity",
      "lat": -1.95,
      "lon": 354.47,
      "status": "inactive",
      "lastContactDate": "2018-06-10",
      "agency": "NASA",
      "missionName": "MER-B",
      "kind": "rover"
    },
    {
      "id": "curiosity",
      "nameRu": "Curiosity",
      "nameEn": "Curiosity",
      "lat": -4.71,
      "lon": 137.44,
      "status": "active",
      "lastContactDate": "2026-12-27",
      "agency": "NASA",
      "missionName": "Mars Science Laboratory",
      "kind": "rover"
    },
    {
      "id": "perseverance",
      "nameRu": "Perseverance",
      "nameEn": "Perseverance",
      "lat": 18.44,
      "lon": 77.45,
      "status": "active",
      "lastContactDate": "2026-12-27",
      "agency": "NASA",
      "missionName": "Mars 2020",
      "kind": "rover"
    },
    {
      "id": "zhurong",
      "nameRu": "Чжужун (Zhurong)",
      "nameEn": "Zhurong",
      "lat": 25.07,
      "lon": 109.93,
      "status": "inactive",
      "lastContactDate": "2022-05-20",
      "agency": "CNSA",
      "missionName": "Tianwen-1",
      "kind": "rover"
    },
    {
      "id": "ingenuity",
      "nameRu": "Ingenuity (вертолёт)",
      "nameEn": "Ingenuity",
      "lat": 18.50,
      "lon": 77.32,
      "status": "inactive",
      "lastContactDate": "2024-01-25",
      "agency": "NASA",
      "missionName": "Mars Helicopter",
      "kind": "helicopter"
    }
  ]
}"""

    fun loadFromAssets(context: Context): List<RoverEntry> = try {
        context.assets.open(ASSET_PATH).use { stream ->
            val parsed = parse(stream)
            if (parsed.isNotEmpty()) parsed else canonicalDefaults()
        }
    } catch (_: Exception) {
        canonicalDefaults()
    }

    fun canonicalDefaults(): List<RoverEntry> =
        parse(CANONICAL_ROVERS_JSON)

    fun parse(input: InputStream): List<RoverEntry> =
        parse(input.bufferedReader(Charsets.UTF_8).readText())

    @Suppress("UNCHECKED_CAST")
    fun parse(jsonText: String): List<RoverEntry> {
        val root = try {
            MiniJsonParser(jsonText).parseValue() as? Map<String, Any?>
        } catch (_: Exception) {
            null
        } ?: return emptyList()

        val rawList = root["rovers"] as? List<Any?> ?: return emptyList()
        val result = ArrayList<RoverEntry>(rawList.size)
        for (item in rawList) {
            val map = item as? Map<String, Any?> ?: continue
            val id = (map["id"] as? String)?.trim().orEmpty()
            if (id.isEmpty()) continue
            val lat = (map["lat"] as? Number)?.toFloat() ?: continue
            val lon = (map["lon"] as? Number)?.toFloat() ?: continue
            if (!lat.isFinite() || !lon.isFinite()) continue

            val nameRu = (map["nameRu"] as? String)?.trim().takeUnless { it.isNullOrEmpty() } ?: id
            val nameEn = (map["nameEn"] as? String)?.trim().takeUnless { it.isNullOrEmpty() } ?: id
            val statusStr = (map["status"] as? String)?.trim()?.lowercase(Locale.ROOT)
            val status = if (statusStr == "active") RoverStatus.ACTIVE else RoverStatus.INACTIVE
            val kindStr = (map["kind"] as? String)?.trim()?.lowercase(Locale.ROOT)
            val kind = if (kindStr == "helicopter") RoverKind.HELICOPTER else RoverKind.ROVER
            val lastContact = normalizeIsoDate(map["lastContactDate"] as? String)
            val agency = (map["agency"] as? String)?.trim().orEmpty()
            val missionName = (map["missionName"] as? String)?.trim()?.takeIf { it.isNotEmpty() }

            result.add(
                RoverEntry(
                    id = id,
                    nameRu = nameRu,
                    nameEn = nameEn,
                    latDeg = lat.coerceIn(-90f, 90f),
                    lonEastDeg = lon,
                    status = status,
                    lastContactDateIso = lastContact,
                    agency = agency,
                    missionName = missionName,
                    kind = kind,
                ),
            )
        }
        return result
    }

    /**
     * Extracts the latest `(lon, lat)` waypoint from a NASA/JPL MMGIS GeoJSON `FeatureCollection`.
     */
    @Suppress("UNCHECKED_CAST")
    fun parseLatestMmgisFeature(jsonText: String): MmgisWaypoint? {
        val root = try {
            MiniJsonParser(jsonText).parseValue() as? Map<String, Any?>
        } catch (_: Exception) {
            null
        } ?: return null

        val features = root["features"] as? List<Any?> ?: return null
        for (i in features.indices.reversed()) {
            val feature = features[i] as? Map<String, Any?> ?: continue
            val geometry = feature["geometry"] as? Map<String, Any?> ?: continue
            val coords = extractLastLonLat(geometry["coordinates"]) ?: continue
            val lon = coords.first
            val lat = coords.second
            if (!lon.isFinite() || !lat.isFinite()) continue
            val properties = feature["properties"] as? Map<String, Any?>
            val rawDate = extractDateFromProperties(properties)
            return MmgisWaypoint(
                lonEastDeg = lon,
                latDeg = lat.coerceIn(-90f, 90f),
                dateIso = normalizeIsoDate(rawDate),
            )
        }
        return null
    }

    private fun extractLastLonLat(coords: Any?): Pair<Float, Float>? {
        val list = coords as? List<Any?> ?: return null
        if (list.isEmpty()) return null
        val first = list[0]
        return if (first is Number && list.size >= 2) {
            val lon = first.toFloat()
            val lat = (list[1] as? Number)?.toFloat() ?: return null
            lon to lat
        } else {
            for (i in list.indices.reversed()) {
                val found = extractLastLonLat(list[i])
                if (found != null) return found
            }
            null
        }
    }

    private fun extractDateFromProperties(properties: Map<String, Any?>?): String? {
        if (properties == null) return null
        val candidateKeys = listOf("date", "last_contact", "lastContactDate", "timestamp", "updated")
        for (key in candidateKeys) {
            val value = properties[key] as? String ?: continue
            val normalized = normalizeIsoDate(value)
            if (normalized != null) return normalized
        }
        return null
    }

    /**
     * Parses a strict ISO-8601 `YYYY-MM-DD` date string (never throws, returns `null` if invalid).
     */
    fun normalizeIsoDate(isoDate: String?): String? {
        if (isoDate.isNullOrBlank()) return null
        val trimmed = isoDate.trim()
        val datePart = if (trimmed.length >= 10) trimmed.substring(0, 10) else trimmed
        return try {
            LocalDate.parse(datePart).toString()
        } catch (_: DateTimeParseException) {
            null
        }
    }

    /**
     * Formats an ISO-8601 `YYYY-MM-DD` date strictly as `dd.MM.yyyy`.
     * Returns `null` for blank or invalid inputs (never returns `"—"` or throws).
     */
    fun formatLastContactDate(
        isoDate: String?,
        @Suppress("UNUSED_PARAMETER") locale: Locale = Locale.getDefault(),
    ): String? {
        if (isoDate.isNullOrBlank()) return null
        return try {
            LocalDate.parse(isoDate.trim()).format(DISPLAY_DATE_FORMATTER)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    /**
     * Minimal RFC-8259 compliant recursive-descent JSON parser for pure JVM & Android use.
     */
    private class MiniJsonParser(private val src: String) {
        private var pos = 0

        fun parseValue(): Any? {
            skipWhitespace()
            if (pos >= src.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                '-', in '0'..'9' -> parseNumber()
                else -> throw IllegalArgumentException("Unexpected character '${src[pos]}' at $pos")
            }
        }

        private fun parseObject(): Map<String, Any?> {
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at $pos")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            expect('[')
            val list = ArrayList<Any?>()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(parseValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at $pos")
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalArgumentException("Unterminated escape at $pos")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw IllegalArgumentException("Short unicode escape")
                                val hex = src.substring(pos, pos + 4)
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("Unterminated string")
        }

        private fun parseNumber(): Number {
            val start = pos
            if (peek() == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            var isFloat = false
            if (peek() == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (peek() == 'e' || peek() == 'E') {
                isFloat = true
                pos++
                if (peek() == '+' || peek() == '-') pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            return if (isFloat) token.toDouble() else token.toLong()
        }

        private fun parseLiteral(literal: String, value: Any?): Any? {
            if (!src.startsWith(literal, pos)) {
                throw IllegalArgumentException("Expected '$literal' at $pos")
            }
            pos += literal.length
            return value
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos] <= ' ') pos++
        }

        private fun peek(): Char = if (pos < src.length) src[pos] else '\u0000'

        private fun expect(expected: Char) {
            if (pos >= src.length || src[pos] != expected) {
                throw IllegalArgumentException("Expected '$expected' at $pos")
            }
            pos++
        }
    }
}
