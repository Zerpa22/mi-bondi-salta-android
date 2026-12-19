package com.nesktf.guemaps.data.model

import com.nesktf.guemaps.estimation.RouteLeg
import kotlin.math.cos

const val DEFAULT_NEARBY_RADIUS_METERS = 400.0
const val NEARBY_STOPS_QUERY_LIMIT = 500

data class GeoBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double
)

data class NearbyLineMatch(
    val lineId: String,
    val line: FlatBusLine?,
    val nearestStop: BusStopRecord,
    val distanceMeters: Double,
    val stopsCountInRadius: Int,
    val directionHint: String? = null
)

/**
 * Computes a fast latitude/longitude bounding box around [lat], [lon] covering [radiusMeters].
 * Used to pre-filter SQLite stop rows before applying exact distance filtering.
 */
fun boundingBoxForRadius(
    lat: Double,
    lon: Double,
    radiusMeters: Double = DEFAULT_NEARBY_RADIUS_METERS
): GeoBounds {
    val safeRadius = radiusMeters.coerceAtLeast(1.0)
    val latDelta = safeRadius / 111_132.0
    val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.1)
    val lonDelta = safeRadius / (111_320.0 * cosLat)
    return GeoBounds(
        minLat = lat - latDelta,
        maxLat = lat + latDelta,
        minLon = lon - lonDelta,
        maxLon = lon + lonDelta
    )
}

/**
 * Infers a conservative direction/side hint purely from explicit tokens present in a stop code
 * (e.g., "p103-ida" -> "Ida", "p202-vta" -> "Vuelta"). Returns null when no explicit hint exists.
 */
fun inferDirectionHintFromStopCode(stopCode: String?): String? {
    val raw = stopCode?.trim()?.lowercase() ?: return null
    if (raw.isEmpty()) return null
    val tokens = raw.split('-', '_', ' ', '/', '.').filter { it.isNotEmpty() }
    return when {
        tokens.any { it == "ida" } -> "Ida"
        tokens.any { it == "vuelta" || it == "vta" } -> "Vuelta"
        else -> null
    }
}

/**
 * Converts a compass bearing (0° = North, 90° = East, 180° = South, 270° = West) to a brief label.
 */
fun compassDirectionLabel(bearingDeg: Float): String {
    val norm = ((bearingDeg % 360f) + 360f) % 360f
    return when {
        norm < 22.5f || norm >= 337.5f -> "Norte"
        norm < 67.5f -> "Noreste"
        norm < 112.5f -> "Este"
        norm < 157.5f -> "Sureste"
        norm < 202.5f -> "Sur"
        norm < 247.5f -> "Suroeste"
        norm < 292.5f -> "Oeste"
        else -> "Noroeste"
    }
}

/**
 * Formats a concise human-readable direction/side label for a stop marker or card.
 */
fun formatStopDirectionLabel(routeLeg: RouteLeg?, bearingDeg: Float?): String? {
    val legPrefix = when (routeLeg) {
        RouteLeg.OUTBOUND -> "Ida"
        RouteLeg.INBOUND -> "Vuelta"
        else -> null
    }
    val compass = bearingDeg?.let { compassDirectionLabel(it) }
    return when {
        legPrefix != null && compass != null -> "$legPrefix (hacia el $compass)"
        legPrefix != null -> legPrefix
        compass != null -> "Sentido $compass"
        else -> null
    }
}

/**
 * Finds distinct bus lines that have at least one cached stop within [radiusMeters] of [userLat], [userLon].
 * Returns results ordered from closest stop to farthest.
 */
fun findNearbyLines(
    userLat: Double,
    userLon: Double,
    candidateStops: List<BusStopRecord>,
    lineCatalog: Map<String, FlatBusLine>,
    radiusMeters: Double = DEFAULT_NEARBY_RADIUS_METERS
): List<NearbyLineMatch> {
    if (candidateStops.isEmpty()) return emptyList()

    val inRadiusByLine = mutableMapOf<String, MutableList<Pair<BusStopRecord, Double>>>()
    for (stop in candidateStops) {
        val dist = calculateDistanceMeters(userLat, userLon, stop.latitude, stop.longitude)
        if (dist <= radiusMeters) {
            inRadiusByLine.getOrPut(stop.lineId) { mutableListOf() }.add(stop to dist)
        }
    }

    return inRadiusByLine.map { (lineId, matches) ->
        val closest = matches.minByOrNull { it.second }!!
        val line = lineCatalog[lineId.trim()] ?: lineCatalog[lineId]
        NearbyLineMatch(
            lineId = lineId,
            line = line,
            nearestStop = closest.first,
            distanceMeters = closest.second,
            stopsCountInRadius = matches.size,
            directionHint = inferDirectionHintFromStopCode(closest.first.stopCode)
        )
    }.sortedBy { it.distanceMeters }
}

/**
 * Clusters cached SQLite stops into map markers when no lines are selected.
 * Keeps opposite-side stops separate when they belong to the same line with different stop codes
 * or carry conflicting explicit direction hints (Ida vs Vuelta).
 */
fun clusterCachedStops(
    records: List<BusStopRecord>,
    lineCatalog: Map<String, FlatBusLine>,
    defaultColorHex: String = "#F7BA31"
): List<MapBusStop> {
    if (records.isEmpty()) return emptyList()

    val result = mutableListOf<MapBusStop>()
    val maxDistMetersSq = 15.0 * 15.0

    for (rec in records) {
        val cleanCode = rec.stopCode.trim().takeIf { it.isNotEmpty() }
        val cleanName = sanitizeStopDescription(rec.stopName)
        val lineName = lineCatalog[rec.lineId.trim()]?.nombreCorto
            ?: lineCatalog[rec.lineId]?.nombreCorto
            ?: rec.lineId
        val directionHint = inferDirectionHintFromStopCode(cleanCode)
        val routeLeg = when (directionHint) {
            "Ida" -> RouteLeg.OUTBOUND
            "Vuelta" -> RouteLeg.INBOUND
            else -> null
        }

        var matchedIndex = -1
        for (i in result.indices) {
            val existing = result[i]
            val codeMatch = cleanCode != null && existing.code != null && cleanCode.equals(existing.code, ignoreCase = true)
            if (codeMatch) {
                matchedIndex = i
                break
            }

            // Never merge opposite-side stops of the same line with different stop codes
            val sameLineDifferentCode = existing.lineCodes.contains(rec.lineId) &&
                cleanCode != null &&
                existing.code != null &&
                !cleanCode.equals(existing.code, ignoreCase = true)
            if (sameLineDifferentCode) continue

            // Never merge stops with opposite explicit direction hints (Ida vs Vuelta)
            val oppositeLegs = (existing.routeLeg == RouteLeg.OUTBOUND && routeLeg == RouteLeg.INBOUND) ||
                (existing.routeLeg == RouteLeg.INBOUND && routeLeg == RouteLeg.OUTBOUND)
            if (oppositeLegs) continue

            val dLatM = (rec.latitude - existing.latitude) * 111_000.0
            val dLonM = (rec.longitude - existing.longitude) * 100_700.0
            if (dLatM * dLatM + dLonM * dLonM <= maxDistMetersSq) {
                matchedIndex = i
                break
            }
        }

        if (matchedIndex >= 0) {
            val existing = result[matchedIndex]
            val newLineCodes = if (rec.lineId.isNotEmpty() && !existing.lineCodes.contains(rec.lineId)) {
                existing.lineCodes + rec.lineId
            } else existing.lineCodes
            val newLineNames = if (lineName.isNotEmpty() && !existing.lineNames.contains(lineName)) {
                existing.lineNames + lineName
            } else existing.lineNames
            val betterName = if (existing.name.isBlank() && cleanName.isNotBlank()) cleanName else existing.name
            val betterCode = existing.code ?: cleanCode
            val betterDir = existing.directionLabel ?: directionHint
            val betterLeg = existing.routeLeg ?: routeLeg

            result[matchedIndex] = existing.copy(
                lineCodes = newLineCodes,
                lineNames = newLineNames,
                name = betterName,
                code = betterCode,
                directionLabel = betterDir,
                routeLeg = betterLeg,
                colorHex = if (newLineCodes.size > 1) "#64748B" else existing.colorHex
            )
        } else {
            val stopId = cleanCode ?: "cached_${rec.lineId}_${rec.latitude}_${rec.longitude}"
            result.add(
                MapBusStop(
                    id = stopId,
                    latitude = rec.latitude,
                    longitude = rec.longitude,
                    name = if (cleanName.isNotBlank()) cleanName else "Parada de colectivo",
                    code = cleanCode,
                    lineCodes = if (rec.lineId.isNotEmpty()) listOf(rec.lineId) else emptyList(),
                    lineNames = if (lineName.isNotEmpty()) listOf(lineName) else emptyList(),
                    colorHex = defaultColorHex,
                    directionLabel = directionHint,
                    routeLeg = routeLeg
                )
            )
        }
    }

    return result
}
