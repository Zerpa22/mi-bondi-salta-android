package com.nesktf.guemaps.data.model

import android.location.Location
import com.google.gson.JsonArray
import com.google.gson.annotations.SerializedName
import com.nesktf.guemaps.estimation.ApproachStatus
import com.nesktf.guemaps.estimation.ArrivalEstimator
import com.nesktf.guemaps.estimation.EstimationConfidence
import com.nesktf.guemaps.estimation.IndexedRoute
import com.nesktf.guemaps.estimation.RouteLeg
import com.nesktf.guemaps.estimation.angularDifferenceDeg
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BusGroupsResponse(
    @SerializedName("error") val error: Int = 0,
    @SerializedName("grupos") val grupos: BusGroupNode? = null
)

data class BusGroupNode(
    @SerializedName("codGrupo") val codGrupo: String = "",
    @SerializedName("subGrupos") val subGrupos: List<BusGroupNode>? = null,
    @SerializedName("lineas") val lineas: List<BusEntry>? = null
) {
    /**
     * Recursively flattens the group tree into a list of lines with their breadcrumb path.
     */
    fun flattenLines(parentPath: String = ""): List<FlatBusLine> {
        val currentPath = if (parentPath.isEmpty()) {
            if (codGrupo != "Grupos de Lineas") codGrupo else ""
        } else {
            "$parentPath > $codGrupo"
        }

        val result = mutableListOf<FlatBusLine>()
        lineas?.forEach { entry ->
            result.add(
                FlatBusLine(
                    groupPath = currentPath,
                    codLinea = entry.codLinea,
                    descripcion = entry.descripcion
                )
            )
        }
        subGrupos?.forEach { childGroup ->
            result.addAll(childGroup.flattenLines(currentPath))
        }
        return result
    }

    /**
     * Extracts top-level categories and their respective subgroups and lines.
     */
    fun extractCategories(): List<BusCategory> {
        val rootSubs = subGrupos ?: return emptyList()
        return rootSubs.map { catNode ->
            val catName = catNode.codGrupo
            val directLines = catNode.lineas ?: emptyList()
            val collectedSubgroups = mutableListOf<BusSubgroup>()

            fun collectSubgroups(node: BusGroupNode, parentName: String) {
                val currentName = if (parentName.isNotEmpty()) "$parentName - ${node.codGrupo}" else node.codGrupo
                if (!node.lineas.isNullOrEmpty()) {
                    collectedSubgroups.add(BusSubgroup(catName, currentName, node.lineas))
                }
                node.subGrupos?.forEach { child ->
                    collectSubgroups(child, currentName)
                }
            }

            catNode.subGrupos?.forEach { sub ->
                collectSubgroups(sub, "")
            }

            BusCategory(
                name = catName,
                directLines = directLines,
                subgroups = collectedSubgroups
            )
        }
    }
}

data class BusSubgroup(
    val categoryName: String,
    val subgroupName: String,
    val lines: List<BusEntry>
)

data class BusCategory(
    val name: String,
    val directLines: List<BusEntry> = emptyList(),
    val subgroups: List<BusSubgroup> = emptyList()
)

data class BusEntry(
    @SerializedName("codLinea") val codLinea: String = "",
    @SerializedName("descripcion") val descripcion: String = ""
)

data class FlatBusLine(
    val groupPath: String,
    val codLinea: String,
    val descripcion: String
) {
    val nombreCorto: String
        get() {
            val parts = descripcion.split("-")
            return if (parts.size > 1 && parts[0].trim().length <= 6) {
                parts[0].trim()
            } else {
                descripcion.take(64)
            }
        }

    val nombreLinea: String
        get() = descripcion
}

data class BusStopRecord(
    val lineId: String,
    val stopCode: String,
    val stopName: String,
    val latitude: Double,
    val longitude: Double
)

data class ActiveLineData(
    val line: FlatBusLine,
    val colorHex: String,
    val isLoadingRoute: Boolean = true,
    val routeNodes: List<BusNode> = emptyList(),
    val isRouteOffline: Boolean = false,
    val activeBuses: List<BusPos> = emptyList()
)

data class MapBusStop(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val name: String,
    val code: String? = null,
    val lineCodes: List<String> = emptyList(),
    val lineNames: List<String> = emptyList(),
    val colorHex: String = "#35399D",
    val directionLabel: String? = null,
    val bearingDeg: Float? = null,
    val routeLeg: RouteLeg? = null
) {
    val isGrouped: Boolean get() = lineCodes.size > 1
}

private data class StopCandidate(
    val node: BusNode,
    val lineCode: String,
    val lineName: String,
    val colorHex: String,
    val bearingDeg: Float?,
    val routeLeg: RouteLeg?,
    val directionLabel: String?
)

private fun bearingAtNodeIndex(route: IndexedRoute, nodeIndex: Int): Float? {
    val segCount = route.segmentBearingsDeg.size
    if (segCount == 0) return null
    val segIdx = when {
        nodeIndex < segCount -> nodeIndex
        else -> segCount - 1
    }
    return route.segmentBearingsDeg[segIdx]
}

fun clusterBusStops(
    activeLines: List<ActiveLineData>,
    fallbackNodes: List<BusNode> = emptyList()
): List<MapBusStop> {
    if (activeLines.isEmpty() && fallbackNodes.isEmpty()) return emptyList()

    val candidates = mutableListOf<StopCandidate>()

    if (activeLines.isNotEmpty()) {
        for (lineData in activeLines) {
            val route = if (lineData.routeNodes.size >= 2) IndexedRoute(lineData.routeNodes) else null
            if (route != null) {
                for (indexedStop in route.stops) {
                    val bearing = bearingAtNodeIndex(route, indexedStop.nodeIndex)
                    val leg = if (route.isLoopRoute) {
                        route.legForDistance(indexedStop.distanceAlongRouteMeters)
                    } else {
                        null
                    }
                    val codeHint = inferDirectionHintFromStopCode(indexedStop.code)
                    val effectiveLeg = leg ?: when (codeHint) {
                        "Ida" -> RouteLeg.OUTBOUND
                        "Vuelta" -> RouteLeg.INBOUND
                        else -> null
                    }
                    candidates.add(
                        StopCandidate(
                            node = indexedStop.node,
                            lineCode = lineData.line.codLinea,
                            lineName = lineData.line.nombreCorto,
                            colorHex = lineData.colorHex,
                            bearingDeg = bearing,
                            routeLeg = effectiveLeg,
                            directionLabel = formatStopDirectionLabel(effectiveLeg, bearing) ?: codeHint
                        )
                    )
                }
            } else {
                for (node in lineData.routeNodes) {
                    if (node.parada) {
                        val codeHint = inferDirectionHintFromStopCode(node.codigoParada)
                        val leg = when (codeHint) {
                            "Ida" -> RouteLeg.OUTBOUND
                            "Vuelta" -> RouteLeg.INBOUND
                            else -> null
                        }
                        candidates.add(
                            StopCandidate(
                                node = node,
                                lineCode = lineData.line.codLinea,
                                lineName = lineData.line.nombreCorto,
                                colorHex = lineData.colorHex,
                                bearingDeg = null,
                                routeLeg = leg,
                                directionLabel = codeHint
                            )
                        )
                    }
                }
            }
        }
    } else {
        val route = if (fallbackNodes.size >= 2) IndexedRoute(fallbackNodes) else null
        if (route != null) {
            for (indexedStop in route.stops) {
                val bearing = bearingAtNodeIndex(route, indexedStop.nodeIndex)
                val leg = if (route.isLoopRoute) route.legForDistance(indexedStop.distanceAlongRouteMeters) else null
                val codeHint = inferDirectionHintFromStopCode(indexedStop.code)
                val effectiveLeg = leg ?: when (codeHint) {
                    "Ida" -> RouteLeg.OUTBOUND
                    "Vuelta" -> RouteLeg.INBOUND
                    else -> null
                }
                candidates.add(
                    StopCandidate(
                        node = indexedStop.node,
                        lineCode = "",
                        lineName = "",
                        colorHex = "#35399D",
                        bearingDeg = bearing,
                        routeLeg = effectiveLeg,
                        directionLabel = formatStopDirectionLabel(effectiveLeg, bearing) ?: codeHint
                    )
                )
            }
        } else {
            for (node in fallbackNodes) {
                if (node.parada) {
                    val codeHint = inferDirectionHintFromStopCode(node.codigoParada)
                    val leg = when (codeHint) {
                        "Ida" -> RouteLeg.OUTBOUND
                        "Vuelta" -> RouteLeg.INBOUND
                        else -> null
                    }
                    candidates.add(
                        StopCandidate(
                            node = node,
                            lineCode = "",
                            lineName = "",
                            colorHex = "#35399D",
                            bearingDeg = null,
                            routeLeg = leg,
                            directionLabel = codeHint
                        )
                    )
                }
            }
        }
    }

    val result = mutableListOf<MapBusStop>()
    val maxDistMetersSq = 15.0 * 15.0

    for (c in candidates) {
        val lat = c.node.latitud
        val lon = c.node.longitud
        val code = c.node.codigoParada?.trim()?.takeIf { it.isNotEmpty() }
        val name = sanitizeStopDescription(c.node.descripcionParada ?: "")

        var matchedIndex = -1
        for (i in result.indices) {
            val existing = result[i]
            val codeMatch = code != null && existing.code != null && code.equals(existing.code, ignoreCase = true)
            if (codeMatch) {
                matchedIndex = i
                break
            }

            // Keep opposite-side stops separated when same line uses distinct codes
            val sameLineDifferentCode = c.lineCode.isNotEmpty() &&
                existing.lineCodes.contains(c.lineCode) &&
                code != null &&
                existing.code != null &&
                !code.equals(existing.code, ignoreCase = true)
            if (sameLineDifferentCode) continue

            // Keep opposite-direction stops separated (e.g. Ida vs Vuelta on opposite sidewalks)
            val oppositeLegs = (existing.routeLeg == RouteLeg.OUTBOUND && c.routeLeg == RouteLeg.INBOUND) ||
                (existing.routeLeg == RouteLeg.INBOUND && c.routeLeg == RouteLeg.OUTBOUND)
            if (oppositeLegs) continue

            val oppositeBearing = existing.bearingDeg != null && c.bearingDeg != null &&
                angularDifferenceDeg(existing.bearingDeg, c.bearingDeg) >= 95.0
            if (oppositeBearing) continue

            val dLatM = (lat - existing.latitude) * 111000.0
            val dLonM = (lon - existing.longitude) * 100700.0
            if (dLatM * dLatM + dLonM * dLonM <= maxDistMetersSq) {
                matchedIndex = i
                break
            }
        }

        if (matchedIndex >= 0) {
            val existing = result[matchedIndex]
            val newLineCodes = if (c.lineCode.isNotEmpty() && !existing.lineCodes.contains(c.lineCode)) {
                existing.lineCodes + c.lineCode
            } else existing.lineCodes

            val newLineNames = if (c.lineName.isNotEmpty() && !existing.lineNames.contains(c.lineName)) {
                existing.lineNames + c.lineName
            } else existing.lineNames

            val newColorHex = if (newLineCodes.size > 1) "#64748B" else existing.colorHex
            val betterName = if (existing.name.isBlank() && name.isNotBlank()) name else existing.name
            val betterCode = existing.code ?: code
            val betterDirection = existing.directionLabel ?: c.directionLabel
            val betterBearing = existing.bearingDeg ?: c.bearingDeg
            val betterLeg = existing.routeLeg ?: c.routeLeg

            result[matchedIndex] = existing.copy(
                lineCodes = newLineCodes,
                lineNames = newLineNames,
                colorHex = newColorHex,
                name = betterName,
                code = betterCode,
                directionLabel = betterDirection,
                bearingDeg = betterBearing,
                routeLeg = betterLeg
            )
        } else {
            val lineCodes = if (c.lineCode.isNotEmpty()) listOf(c.lineCode) else emptyList()
            val lineNames = if (c.lineName.isNotEmpty()) listOf(c.lineName) else emptyList()
            val stopId = code ?: "stop_${c.lineCode}_${lat}_${lon}"
            result.add(
                MapBusStop(
                    id = stopId,
                    latitude = lat,
                    longitude = lon,
                    name = if (name.isNotBlank()) name else "Parada de colectivo",
                    code = code,
                    lineCodes = lineCodes,
                    lineNames = lineNames,
                    colorHex = c.colorHex,
                    directionLabel = c.directionLabel,
                    bearingDeg = c.bearingDeg,
                    routeLeg = c.routeLeg
                )
            )
        }
    }

    return result
}

fun sanitizeStopDescription(raw: String): String {
    if (!raw.contains('\uFFFD')) return raw.trim()

    var text = raw
    // Known Salta locations and street names corrupted by SAETA API's legacy charset conversion
    val replacements = listOf(
        "Alarc\uFFFDn" to "Alarcón",
        "Asunci\uFFFDn" to "Asunción",
        "A\uFFFDrea" to "Aérea",
        "Bah\uFFFD" to "Bahía",
        "B\uFFFDl" to "Bélgica",
        "Caba\uFFFDas" to "Cabañas",
        "Casta\uFFFDos" to "Castaños",
        "Cha\uFFFDares" to "Chañares",
        "De\uFFFDn" to "Deán",
        "D\uFFFDvalos" to "Dávalos",
        "D\uFFFDva" to "Dávalos",
        "Espa\uFFFD" to "España",
        "Estaci\uFFFDn" to "Estación",
        "G\uFFFDemes" to "Güemes",
        "G\uFFFD\uFFFDemes" to "Güemes",
        "G\uFFFD\uFFFD" to "Güemes",
        "G\uFFFD" to "Güemes",
        "Hern\uFFFDn" to "Hernán",
        "Hip\uFFFDlito" to "Hipólito",
        "Hoster\uFFFD" to "Hostería",
        "Iba\uFFFDez" to "Ibáñez",
        "Iba\uFFFD" to "Ibáñez",
        "Joaqu\uFFFDn" to "Joaquín",
        "Lop\uFFFDz" to "López",
        "L\uFFFDpez" to "López",
        "Mar\uFFFD" to "María",
        "Mill\uFFFDn" to "Millán",
        "Mu\uFFFDoz" to "Muñoz",
        "Nicol\uFFFDs" to "Nicolás",
        "N\uFFFDutico" to "Náutico",
        "Panader\uFFFD" to "Panadería",
        "Paran\uFFFD" to "Paraná",
        "Patr\uFFFDn" to "Patrón",
        "Peque\uFFFDo" to "Pequeño",
        "Pe\uFFFD" to "Peña",
        "Pr\uFFFDfugos" to "Prófugos",
        "Pr\uFFFDstamo" to "Préstamo",
        "Quebrade\uFFFDo" to "Quebradeño",
        "Sue\uFFFDos" to "Sueños",
        "S\uFFFDato" to "Sábato",
        "Tucum\uFFFD" to "Tucumán",
        "T\uFFFDpac" to "Túpac",
        "Vilari\uFFFDo" to "Vilariño",
        "Vi\uFFFDuelas" to "Viñuelas",
        "Vi\uFFFDal" to "Viñal",
        "Vi\uFFFD" to "Viña",
        "V\uFFFDctor" to "Víctor"
    )

    // Barrio abbreviation: "B\uFFFD " -> "B° "
    text = text.replace(Regex("""B\uFFFD(?=\s|$)"""), "B°")
    text = text.replace("Calle \uFFFD", "Calle Ñ")

    for ((target, replacement) in replacements) {
        text = text.replace(target, replacement, ignoreCase = true)
    }

    // Fallback: if between letters, ñ is by far the most frequent in Spanish
    text = text.replace(Regex("""(?<=\p{L})\uFFFD(?=\p{L})"""), "ñ")
    // Remove any remaining stray \uFFFD
    text = text.replace("\uFFFD", "")

    return text.replace(Regex("""\s+"""), " ").trim()
}

fun computeRouteHash(routeResponse: BusRouteResponse): String {
    val nodes = routeResponse.nodos ?: return ""
    val stops = nodes.filter { it.parada }
    if (stops.isEmpty()) return ""
    val sb = java.lang.StringBuilder()
    for (stop in stops) {
        sb.append(stop.codigoParada?.trim() ?: "").append(';')
        sb.append(stop.cleanDescripcionParada).append(';')
        sb.append(stop.latitud).append(';')
        sb.append(stop.longitud).append('|')
    }
    val md = MessageDigest.getInstance("MD5")
    val digest = md.digest(sb.toString().toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

data class BusRouteResponse(
    @SerializedName("error") val error: Int = 0,
    @SerializedName("nodos") val nodos: List<BusNode>? = null
)

data class BusNode(
    @SerializedName("latitud") val latitud: Double = 0.0,
    @SerializedName("longitud") val longitud: Double = 0.0,
    @SerializedName("parada") val parada: Boolean = false,
    @SerializedName("codigoParada") val codigoParada: String? = null,
    @SerializedName("descripcionParada") val descripcionParada: String? = null
) {
    val cleanDescripcionParada: String
        get() = sanitizeStopDescription(descripcionParada ?: "")
}

data class BusPosResponse(
    @SerializedName("error") val error: Int = 0,
    @SerializedName("posiciones") val posiciones: List<BusPos>? = null
)

data class BusPos(
    @SerializedName("interno") val interno: String = "",
    @SerializedName("latitud") val latitud: Double = 0.0,
    @SerializedName("longitud") val longitud: Double = 0.0,
    @SerializedName("orientacion") val orientacion: Float = 0f,
    @SerializedName("proximaParada") val proximaParada: String? = null,
    @SerializedName("vehiculoRampa") val vehiculoRampa: Boolean = false,
    @SerializedName("vehiculoNoVisibles") val vehiculoNoVisibles: Boolean = false
)

data class BusLiveDetails(
    val bus: BusPos,
    val speedKmh: Double? = null,
    val averageSpeedKmh: Double? = null,
    val userNearestStopName: String? = null,
    val distanceToUserStopMeters: Double? = null,
    val nearestStopName: String? = null,
    val distanceToNearestStopMeters: Double? = null,
    val estimatedSecondsRemaining: Long? = null,
    val estimatedArrivalEpochMs: Long? = null,
    val routeDistanceToStopMeters: Double? = null,
    val approachStatus: ApproachStatus = ApproachStatus.UNKNOWN,
    val estimationConfidence: EstimationConfidence = EstimationConfidence.NONE,
    val directionLabel: String? = null,
    val lineCode: String? = null,
    val lineName: String? = null,
    val lineColorHex: String? = null
) {
    fun formatSpeed(): String {
        val spd = speedKmh ?: averageSpeedKmh
        return when {
            spd == null -> "Calculando..."
            spd < 3.0 -> "Detenido"
            else -> "%.0f km/h".format(java.util.Locale.US, spd)
        }
    }

    fun formatUserStopDistance(): String {
        return when {
            distanceToUserStopMeters == null -> ""
            distanceToUserStopMeters < 1000 -> "A %.0f m de tu parada".format(java.util.Locale.US, distanceToUserStopMeters)
            else -> "A %.1f km de tu parada".format(java.util.Locale.US, distanceToUserStopMeters / 1000.0)
        }
    }

    fun formatDistance(): String {
        val dist = distanceToUserStopMeters ?: distanceToNearestStopMeters
        return when {
            dist == null -> ""
            dist < 1000 -> "a %.0f m".format(java.util.Locale.US, dist)
            else -> "a %.1f km".format(java.util.Locale.US, dist / 1000.0)
        }
    }

    fun formatEstimatedTimeRemaining(): String? {
        val sec = estimatedSecondsRemaining ?: return null
        return when {
            sec <= 15 -> "unos segundos"
            sec < 45 -> "30 segundos"
            sec < 90 -> "1 minuto"
            sec < 3600 -> {
                val mins = Math.round(sec / 60.0).toInt()
                if (mins <= 1) "1 minuto" else "$mins minutos"
            }
            else -> {
                val hours = sec / 3600
                val remMins = Math.round((sec % 3600) / 60.0).toInt()
                val hourStr = if (hours == 1L) "1 hora" else "$hours horas"
                if (remMins > 0) {
                    val minStr = if (remMins == 1) "1 minuto" else "$remMins minutos"
                    "$hourStr y $minStr"
                } else {
                    hourStr
                }
            }
        }
    }

    fun formatEstimatedArrivalTime(): String? {
        val epoch = estimatedArrivalEpochMs ?: return null
        val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
        return "${sdf.format(Date(epoch))} hs"
    }

    fun formatEstimatedArrivalSummary(): String {
        val rel = formatEstimatedTimeRemaining()
        val abs = formatEstimatedArrivalTime()
        return when {
            rel != null && abs != null -> "Llega en $rel ($abs)"
            rel != null -> "Llega en $rel"
            approachStatus == ApproachStatus.PASSED_OR_MOVING_AWAY -> "Ya pasó la parada"
            approachStatus == ApproachStatus.STATIONARY ||
                ((averageSpeedKmh ?: speedKmh) != null && (averageSpeedKmh ?: speedKmh)!! < 1.0) -> "Colectivo detenido"
            else -> "Calculando tiempo..."
        }
    }
}

fun calculateDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    return try {
        val results = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, results)
        results[0].toDouble()
    } catch (_: Exception) {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
                Math.sin(dLon / 2) * Math.sin(dLon / 2)
        val c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
        6371000.0 * c
    }
}

const val DEFAULT_SPEED_BUFFER_SIZE = 16
const val MIN_BUS_MOVE_METERS = 15.0
const val STATIONARY_CONFIRMATION_TIMEOUT_MS = 60_000L

data class BusSpeedEvaluation(
    val instantSpeedKmh: Double?,
    val averageSpeedKmh: Double?,
    val sampleAdded: Boolean
)

class BusSpeedTracker(
    val bufferSize: Int = DEFAULT_SPEED_BUFFER_SIZE,
    val minDistanceMeters: Double = MIN_BUS_MOVE_METERS,
    val stationaryTimeoutMs: Long = STATIONARY_CONFIRMATION_TIMEOUT_MS
) {
    data class BusState(
        var lastRecordedPos: BusPos,
        var lastRecordedTime: Long,
        var stationaryTimerStart: Long,
        val speedSamples: ArrayDeque<Double> = ArrayDeque(16)
    )

    private val busStates = mutableMapOf<String, BusState>()

    fun getSamples(interno: String): List<Double> {
        return busStates[interno]?.speedSamples?.toList() ?: emptyList()
    }

    fun processBusPosition(bus: BusPos, now: Long = System.currentTimeMillis()): BusSpeedEvaluation {
        val state = busStates[bus.interno]
        if (state == null) {
            busStates[bus.interno] = BusState(
                lastRecordedPos = bus,
                lastRecordedTime = now,
                stationaryTimerStart = now
            )
            return BusSpeedEvaluation(instantSpeedKmh = null, averageSpeedKmh = null, sampleAdded = false)
        }

        val distMeters = calculateDistanceMeters(
            state.lastRecordedPos.latitud, state.lastRecordedPos.longitud,
            bus.latitud, bus.longitud
        )

        var instantSpeed: Double? = null
        var sampleAdded = false

        if (distMeters >= minDistanceMeters) {
            val dtMillis = now - state.lastRecordedTime
            if (dtMillis >= 1000L) {
                val dtHours = dtMillis / (1000.0 * 3600.0)
                val calculatedSpeed = (distMeters / 1000.0) / dtHours
                if (calculatedSpeed in 0.0..140.0) {
                    instantSpeed = calculatedSpeed
                    state.speedSamples.addLast(calculatedSpeed)
                    while (state.speedSamples.size > bufferSize) {
                        state.speedSamples.removeFirst()
                    }
                    sampleAdded = true
                }
            }
            state.lastRecordedPos = bus
            state.lastRecordedTime = now
            state.stationaryTimerStart = now
        } else {
            val elapsedStationary = now - state.stationaryTimerStart
            if (elapsedStationary >= stationaryTimeoutMs) {
                instantSpeed = 0.0
                state.speedSamples.addLast(0.0)
                while (state.speedSamples.size > bufferSize) {
                    state.speedSamples.removeFirst()
                }
                sampleAdded = true
                state.stationaryTimerStart = now
                state.lastRecordedPos = bus
                state.lastRecordedTime = now
            }
        }

        val avgSpeed = if (state.speedSamples.isNotEmpty()) state.speedSamples.average() else null
        return BusSpeedEvaluation(
            instantSpeedKmh = instantSpeed ?: state.speedSamples.lastOrNull(),
            averageSpeedKmh = avgSpeed,
            sampleAdded = sampleAdded
        )
    }

    fun pruneTrackersExcept(activeInternos: Set<String>) {
        busStates.keys.retainAll(activeInternos)
    }

    fun clear() {
        busStates.clear()
    }
}

private data class StopRef(
    val lat: Double,
    val lon: Double,
    val name: String?,
    val code: String?
)

fun computeBusLiveDetails(
    buses: List<BusPos>,
    allNodes: List<BusNode>,
    speedTracker: BusSpeedTracker,
    userLocation: Location? = null,
    selectedReferenceStop: MapBusStop? = null,
    now: Long = System.currentTimeMillis(),
    arrivalTimeOffsetSeconds: Long = 120L,
    indexedRoute: IndexedRoute? = null,
    arrivalEstimator: ArrivalEstimator? = null,
    pruneSpeedTracker: Boolean = true
): Map<String, BusLiveDetails> {
    val stops = allNodes.filter { it.parada }

    val refStop: StopRef? = if (selectedReferenceStop != null) {
        StopRef(
            lat = selectedReferenceStop.latitude,
            lon = selectedReferenceStop.longitude,
            name = selectedReferenceStop.name.takeIf { it.isNotBlank() } ?: selectedReferenceStop.code,
            code = selectedReferenceStop.code
        )
    } else {
        val userNearestStop = if (userLocation != null && stops.isNotEmpty()) {
            stops.minByOrNull {
                val dLat = userLocation.latitude - it.latitud
                val dLon = userLocation.longitude - it.longitud
                dLat * dLat + dLon * dLon
            }
        } else null
        if (userNearestStop != null) {
            StopRef(
                lat = userNearestStop.latitud,
                lon = userNearestStop.longitud,
                name = userNearestStop.cleanDescripcionParada.takeIf { it.isNotBlank() } ?: userNearestStop.codigoParada,
                code = userNearestStop.codigoParada
            )
        } else {
            null
        }
    }

    val stopLat = refStop?.lat
    val stopLon = refStop?.lon
    val stopName = refStop?.name
    val stopCode = refStop?.code

    val detailsMap = mutableMapOf<String, BusLiveDetails>()
    val useRouteEstimator = allNodes.size >= 2

    if (useRouteEstimator) {
        val route = indexedRoute ?: IndexedRoute(allNodes)
        val estimator = arrivalEstimator ?: ArrivalEstimator(maxArrivalBufferSeconds = arrivalTimeOffsetSeconds)
        val targetStop = if (stopLat != null && stopLon != null) {
            if (selectedReferenceStop != null) {
                estimator.resolveStop(route, selectedReferenceStop)
            } else {
                estimator.resolveStop(route, stopLat, stopLon, stopName, stopCode)
            }
        } else null

        buses.forEach { bus ->
            val estimate = estimator.estimate(
                bus = bus,
                route = route,
                speedTracker = speedTracker,
                targetStop = targetStop,
                nowMs = now
            )

            var busStopName: String? = null
            var busStopDist: Double? = null
            if (stops.isNotEmpty()) {
                val nearestToBus = stops.minByOrNull {
                    val dLat = bus.latitud - it.latitud
                    val dLon = bus.longitud - it.longitud
                    dLat * dLat + dLon * dLon
                }
                if (nearestToBus != null) {
                    busStopName = nearestToBus.cleanDescripcionParada.takeIf { it.isNotBlank() } ?: nearestToBus.codigoParada
                    busStopDist = calculateDistanceMeters(bus.latitud, bus.longitud, nearestToBus.latitud, nearestToBus.longitud)
                }
            }

            detailsMap[bus.interno] = BusLiveDetails(
                bus = bus,
                speedKmh = estimate.instantSpeedKmh,
                averageSpeedKmh = estimate.averageSpeedKmh,
                userNearestStopName = targetStop?.stopName ?: stopName,
                distanceToUserStopMeters = estimate.distanceAlongRouteMeters ?: estimate.straightLineDistanceMeters,
                nearestStopName = busStopName ?: estimate.nextStopName ?: bus.proximaParada,
                distanceToNearestStopMeters = busStopDist,
                estimatedSecondsRemaining = estimate.estimatedSecondsRemaining,
                estimatedArrivalEpochMs = estimate.estimatedArrivalEpochMs,
                routeDistanceToStopMeters = estimate.distanceAlongRouteMeters,
                approachStatus = estimate.approachStatus,
                estimationConfidence = estimate.confidence,
                directionLabel = estimate.directionLabel
            )
        }
        estimator.pruneExcept(buses.map { it.interno }.toSet())
    } else {
        buses.forEach { bus ->
            val evaluation = speedTracker.processBusPosition(bus, now)
            val speed = evaluation.instantSpeedKmh
            val avgSpeed = evaluation.averageSpeedKmh

            var userStopDist: Double? = null
            var userStopName: String? = null
            if (stopLat != null && stopLon != null) {
                userStopDist = calculateDistanceMeters(bus.latitud, bus.longitud, stopLat, stopLon)
                userStopName = stopName
            }

            var busStopName: String? = null
            var busStopDist: Double? = null
            if (stops.isNotEmpty()) {
                val nearestToBus = stops.minByOrNull {
                    val dLat = bus.latitud - it.latitud
                    val dLon = bus.longitud - it.longitud
                    dLat * dLat + dLon * dLon
                }
                if (nearestToBus != null) {
                    busStopName = nearestToBus.cleanDescripcionParada.takeIf { it.isNotBlank() } ?: nearestToBus.codigoParada
                    busStopDist = calculateDistanceMeters(bus.latitud, bus.longitud, nearestToBus.latitud, nearestToBus.longitud)
                }
            }

            detailsMap[bus.interno] = BusLiveDetails(
                bus = bus,
                speedKmh = speed,
                averageSpeedKmh = avgSpeed,
                userNearestStopName = userStopName,
                distanceToUserStopMeters = userStopDist,
                nearestStopName = busStopName ?: bus.proximaParada,
                distanceToNearestStopMeters = busStopDist,
                estimatedSecondsRemaining = null,
                estimatedArrivalEpochMs = null,
                approachStatus = ApproachStatus.UNKNOWN,
                estimationConfidence = EstimationConfidence.NONE
            )
        }
    }

    if (pruneSpeedTracker) {
        speedTracker.pruneTrackersExcept(buses.map { it.interno }.toSet())
    }

    return detailsMap
}

data class TarifaItem(
    @SerializedName("icon") val icon: String? = null,
    @SerializedName("key") val key: String = "",
    @SerializedName("value") val value: String = ""
) {
    fun formatDisplay(): String = MoneyFormatter.format(value)
}

data class ConfigResponse(
    @SerializedName("error") val error: Int = 0,
    @SerializedName("nombre") val nombre: String? = null,
    @SerializedName("menu") val menu: JsonArray? = null
) {
    fun extractTarifas(): List<TarifaItem> {
        val list = mutableListOf<TarifaItem>()
        val arr = menu ?: return list
        for (elem in arr) {
            if (elem.isJsonObject) {
                val obj = elem.asJsonObject
                val tipo = obj.get("tipo")?.asString ?: ""
                val titulo = obj.get("titulo")?.asString ?: ""
                if (tipo.equals("tarifas", ignoreCase = true) || titulo.equals("tarifas", ignoreCase = true)) {
                    val contenido = obj.get("contenidoJSON")
                    if (contenido != null && contenido.isJsonArray) {
                        for (item in contenido.asJsonArray) {
                            if (item.isJsonObject) {
                                val itemObj = item.asJsonObject
                                val key = itemObj.get("key")?.asString ?: ""
                                val value = itemObj.get("value")?.asString ?: ""
                                val icon = itemObj.get("icon")?.asString
                                if (key.isNotBlank() && value.isNotBlank()) {
                                    list.add(TarifaItem(icon = icon, key = key, value = value))
                                }
                            }
                        }
                    }
                }
            }
        }
        return list
    }
}
