package com.nesktf.guemaps.estimation

import com.nesktf.guemaps.data.model.BusNode
import com.nesktf.guemaps.data.model.BusPos
import com.nesktf.guemaps.data.model.MapBusStop
import com.nesktf.guemaps.data.model.calculateDistanceMeters
import com.nesktf.guemaps.data.model.sanitizeStopDescription
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class RouteLeg(val label: String) {
    OUTBOUND("Ida"),
    INBOUND("Vuelta"),
    LOOP("Recorrido")
}

data class IndexedStop(
    val nodeIndex: Int,
    val node: BusNode,
    val distanceAlongRouteMeters: Double,
    val cleanName: String,
    val code: String?
)

data class RouteProjection(
    val distanceAlongRouteMeters: Double,
    val progressFraction: Double,
    val segmentIndex: Int,
    val distanceFromRouteMeters: Double,
    val segmentBearingDeg: Float,
    val effectiveHeadingDeg: Float?,
    val routeLeg: RouteLeg,
    val isDirectionConfident: Boolean,
    val isOnRoute: Boolean,
    val matchedNextStop: IndexedStop?,
    val routeSpeedKmh: Double?
)

data class StopOnRoute(
    val distanceAlongRouteMeters: Double,
    val routeLeg: RouteLeg,
    val stopName: String?,
    val stopCode: String?,
    val distanceFromRouteMeters: Double,
    val isMatchedByStopNode: Boolean
)

/**
 * Precomputed geometry, cumulative distances, bearings, and indexed stops for a single bus line route.
 */
class IndexedRoute(val nodes: List<BusNode>) {

    val segmentLengthsMeters: DoubleArray
    val cumulativeDistancesMeters: DoubleArray
    val segmentBearingsDeg: FloatArray
    val totalLengthMeters: Double
    val isLoopRoute: Boolean
    val turnaroundDistanceMeters: Double?
    val stops: List<IndexedStop>

    init {
        val n = nodes.size
        if (n == 0) {
            segmentLengthsMeters = DoubleArray(0)
            cumulativeDistancesMeters = DoubleArray(0)
            segmentBearingsDeg = FloatArray(0)
            totalLengthMeters = 0.0
            isLoopRoute = false
            turnaroundDistanceMeters = null
            stops = emptyList()
        } else {
            val segLen = DoubleArray((n - 1).coerceAtLeast(0))
            val cumDist = DoubleArray(n)
            val bearings = FloatArray((n - 1).coerceAtLeast(0))
            cumDist[0] = 0.0
            for (i in 0 until n - 1) {
                val a = nodes[i]
                val b = nodes[i + 1]
                val d = calculateDistanceMeters(a.latitud, a.longitud, b.latitud, b.longitud)
                segLen[i] = d
                cumDist[i + 1] = cumDist[i] + d
                bearings[i] = if (d >= 0.5) {
                    calculateBearingDegrees(a.latitud, a.longitud, b.latitud, b.longitud)
                } else if (i > 0) {
                    bearings[i - 1]
                } else {
                    0f
                }
            }
            segmentLengthsMeters = segLen
            cumulativeDistancesMeters = cumDist
            segmentBearingsDeg = bearings
            totalLengthMeters = cumDist[n - 1]

            val endToStartDist = if (n >= 2) {
                calculateDistanceMeters(
                    nodes.first().latitud,
                    nodes.first().longitud,
                    nodes.last().latitud,
                    nodes.last().longitud
                )
            } else {
                Double.MAX_VALUE
            }

            isLoopRoute = n >= 4 && totalLengthMeters >= 1200.0 && endToStartDist <= 700.0

            turnaroundDistanceMeters = if (isLoopRoute) {
                val startLat = nodes.first().latitud
                val startLon = nodes.first().longitud
                var bestIdx = -1
                var maxRadialDist = -1.0
                for (i in nodes.indices) {
                    val frac = if (totalLengthMeters > 0.0) cumDist[i] / totalLengthMeters else 0.0
                    if (frac in 0.2..0.8) {
                        val radial = calculateDistanceMeters(startLat, startLon, nodes[i].latitud, nodes[i].longitud)
                        if (radial > maxRadialDist) {
                            maxRadialDist = radial
                            bestIdx = i
                        }
                    }
                }
                if (bestIdx >= 0) cumDist[bestIdx] else totalLengthMeters * 0.5
            } else {
                null
            }

            val indexedStops = mutableListOf<IndexedStop>()
            for (i in nodes.indices) {
                val node = nodes[i]
                if (node.parada) {
                    indexedStops.add(
                        IndexedStop(
                            nodeIndex = i,
                            node = node,
                            distanceAlongRouteMeters = cumDist[i],
                            cleanName = sanitizeStopDescription(node.descripcionParada ?: ""),
                            code = node.codigoParada?.trim()?.takeIf { it.isNotEmpty() }
                        )
                    )
                }
            }
            stops = indexedStops
        }
    }

    fun legForDistance(distanceAlongRouteMeters: Double): RouteLeg {
        val turn = turnaroundDistanceMeters
        return if (!isLoopRoute || turn == null) {
            RouteLeg.LOOP
        } else if (distanceAlongRouteMeters <= turn) {
            RouteLeg.OUTBOUND
        } else {
            RouteLeg.INBOUND
        }
    }

    fun countStopsBetween(fromDistanceMeters: Double, toDistanceMeters: Double): Int {
        if (stops.isEmpty() || totalLengthMeters <= 0.0) return 0
        val eps = 20.0
        return if (toDistanceMeters >= fromDistanceMeters) {
            stops.count { it.distanceAlongRouteMeters > fromDistanceMeters + eps && it.distanceAlongRouteMeters < toDistanceMeters - eps }
        } else if (isLoopRoute) {
            stops.count {
                it.distanceAlongRouteMeters > fromDistanceMeters + eps ||
                    it.distanceAlongRouteMeters < toDistanceMeters - eps
            }
        } else {
            0
        }
    }

    fun findNearestStopAhead(distanceAlongRouteMeters: Double): IndexedStop? {
        if (stops.isEmpty()) return null
        val ahead = stops.firstOrNull { it.distanceAlongRouteMeters >= distanceAlongRouteMeters - 15.0 }
        if (ahead != null) return ahead
        return if (isLoopRoute) stops.firstOrNull() else null
    }

    internal fun projectPointCandidates(lat: Double, lon: Double): List<SegmentCandidate> {
        if (nodes.size < 2) return emptyList()
        val result = ArrayList<SegmentCandidate>(nodes.size - 1)
        for (i in 0 until nodes.size - 1) {
            val a = nodes[i]
            val b = nodes[i + 1]
            val segLen = segmentLengthsMeters[i]
            val (t, projLat, projLon) = if (segLen < 0.5) {
                Triple(0.0, a.latitud, a.longitud)
            } else {
                projectPointOntoSegment(lat, lon, a.latitud, a.longitud, b.latitud, b.longitud)
            }
            val perpDist = calculateDistanceMeters(lat, lon, projLat, projLon)
            val routeDist = cumulativeDistancesMeters[i] + t * segLen
            result.add(
                SegmentCandidate(
                    segmentIndex = i,
                    t = t,
                    perpDistanceMeters = perpDist,
                    distanceAlongRouteMeters = routeDist,
                    segmentBearingDeg = segmentBearingsDeg[i]
                )
            )
        }
        return result
    }

    internal data class SegmentCandidate(
        val segmentIndex: Int,
        val t: Double,
        val perpDistanceMeters: Double,
        val distanceAlongRouteMeters: Double,
        val segmentBearingDeg: Float
    )
}

/**
 * Tracks bus progress along an IndexedRoute while disambiguating Ida vs Vuelta legs
 * using heading orientation, movement vector, proximaParada, and temporal continuity.
 */
class RouteProgressTracker(
    private val maxOffRouteMeters: Double = 250.0,
    private val candidateBandMeters: Double = 160.0
) {
    data class BusRouteSnapshot(
        val interno: String,
        val latitud: Double,
        val longitud: Double,
        val distanceAlongRouteMeters: Double,
        val segmentIndex: Int,
        val timestampMs: Long
    )

    private val snapshots = mutableMapOf<String, BusRouteSnapshot>()

    fun getLastSnapshot(interno: String): BusRouteSnapshot? = snapshots[interno]

    fun locateBus(
        route: IndexedRoute,
        bus: BusPos,
        nowMs: Long = System.currentTimeMillis()
    ): RouteProjection? {
        if (route.nodes.isEmpty()) return null
        if (route.nodes.size == 1) {
            val only = route.nodes.first()
            val dist = calculateDistanceMeters(bus.latitud, bus.longitud, only.latitud, only.longitud)
            return RouteProjection(
                distanceAlongRouteMeters = 0.0,
                progressFraction = 0.0,
                segmentIndex = 0,
                distanceFromRouteMeters = dist,
                segmentBearingDeg = 0f,
                effectiveHeadingDeg = bus.orientacion.takeIf { it in 0f..360f },
                routeLeg = RouteLeg.LOOP,
                isDirectionConfident = false,
                isOnRoute = dist <= maxOffRouteMeters,
                matchedNextStop = null,
                routeSpeedKmh = null
            )
        }

        val candidates = route.projectPointCandidates(bus.latitud, bus.longitud)
        if (candidates.isEmpty()) return null

        val prev = snapshots[bus.interno]
        val dtMs = if (prev != null) (nowMs - prev.timestampMs).coerceAtLeast(0L) else 0L
        val motionDist = if (prev != null) {
            calculateDistanceMeters(prev.latitud, prev.longitud, bus.latitud, bus.longitud)
        } else {
            0.0
        }
        val motionHeading = if (prev != null && motionDist >= 15.0) {
            calculateBearingDegrees(prev.latitud, prev.longitud, bus.latitud, bus.longitud)
        } else {
            null
        }

        val effectiveHeading: Float? = when {
            bus.orientacion > 0f && bus.orientacion <= 360f -> bus.orientacion
            bus.orientacion == 0f && motionHeading != null -> {
                if (angularDifferenceDeg(0f, motionHeading) <= 45.0) 0f else motionHeading
            }
            motionHeading != null -> motionHeading
            else -> null
        }

        val nextStopQuery = bus.proximaParada
            ?.let { sanitizeStopDescription(it) }
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val matchingNextStops = if (nextStopQuery != null) {
            route.stops.filter { stop ->
                stop.cleanName.equals(nextStopQuery, ignoreCase = true) ||
                    (nextStopQuery.length >= 5 && stop.cleanName.contains(nextStopQuery, ignoreCase = true)) ||
                    (stop.cleanName.length >= 5 && nextStopQuery.contains(stop.cleanName, ignoreCase = true))
            }
        } else {
            emptyList()
        }

        val minPerp = candidates.minOf { it.perpDistanceMeters }
        val maxCandidatePerp = maxOf(minPerp + candidateBandMeters, 180.0)
        val filtered = candidates.filter { it.perpDistanceMeters <= maxCandidatePerp }

        var bestCandidate = candidates.first()
        var bestScore = Double.MAX_VALUE
        var bestMatchedStop: IndexedStop? = null

        for (cand in filtered) {
            var score = cand.perpDistanceMeters

            // 1. Heading / travel vector alignment
            if (effectiveHeading != null) {
                val headingDiff = angularDifferenceDeg(effectiveHeading, cand.segmentBearingDeg)
                score += when {
                    headingDiff <= 40.0 -> -140.0
                    headingDiff <= 75.0 -> headingDiff * 0.6
                    headingDiff >= 115.0 -> 650.0 + (headingDiff - 115.0) * 3.0
                    else -> 220.0
                }
            }

            // 2. Match against proximaParada ahead along route
            var matchedStopForCand: IndexedStop? = null
            if (matchingNextStops.isNotEmpty()) {
                val aheadMatch = matchingNextStops.minByOrNull { stop ->
                    forwardRouteDelta(
                        fromDist = cand.distanceAlongRouteMeters,
                        toDist = stop.distanceAlongRouteMeters,
                        totalLen = route.totalLengthMeters,
                        isLoop = route.isLoopRoute
                    )
                }
                if (aheadMatch != null) {
                    val delta = forwardRouteDelta(
                        fromDist = cand.distanceAlongRouteMeters,
                        toDist = aheadMatch.distanceAlongRouteMeters,
                        totalLen = route.totalLengthMeters,
                        isLoop = route.isLoopRoute
                    )
                    if (delta <= 2500.0) {
                        matchedStopForCand = aheadMatch
                        // Closer upcoming matching stop scores better, while tolerating already-at-stop (-60m)
                        score -= (260.0 - (delta * 0.05).coerceAtMost(120.0))
                    } else {
                        // Also allow tiny tolerance if bus just passed stop slightly before API updated proximaParada
                        val backDelta = abs(cand.distanceAlongRouteMeters - aheadMatch.distanceAlongRouteMeters)
                        if (backDelta <= 75.0) {
                            matchedStopForCand = aheadMatch
                            score -= 120.0
                        } else {
                            score += 180.0
                        }
                    }
                }
            }

            // 3. Temporal continuity along route from previous poll
            if (prev != null && dtMs > 0L) {
                val dtSec = dtMs / 1000.0
                val maxPlausibleAdvance = maxOf(250.0, dtSec * 32.0) // up to ~115 km/h
                val fwd = forwardRouteDelta(
                    fromDist = prev.distanceAlongRouteMeters,
                    toDist = cand.distanceAlongRouteMeters,
                    totalLen = route.totalLengthMeters,
                    isLoop = route.isLoopRoute
                )
                val bwd = backwardRouteDelta(
                    fromDist = prev.distanceAlongRouteMeters,
                    toDist = cand.distanceAlongRouteMeters,
                    totalLen = route.totalLengthMeters,
                    isLoop = route.isLoopRoute
                )
                score += when {
                    fwd <= maxPlausibleAdvance -> -110.0
                    bwd <= 80.0 -> bwd * 0.5 // tiny GPS jitter
                    else -> 680.0 // sudden jump to opposite/unrelated leg
                }
            }

            if (score < bestScore) {
                bestScore = score
                bestCandidate = cand
                bestMatchedStop = matchedStopForCand
            }
        }

        val routeSpeedKmh = computeRouteSpeedKmh(
            prev = prev,
            currDist = bestCandidate.distanceAlongRouteMeters,
            totalLen = route.totalLengthMeters,
            isLoop = route.isLoopRoute,
            dtMs = dtMs
        )

        val headingConfirmed = effectiveHeading != null &&
            angularDifferenceDeg(effectiveHeading, bestCandidate.segmentBearingDeg) <= 55.0
        val continuityConfirmed = prev != null && dtMs > 0L &&
            forwardRouteDelta(
                fromDist = prev.distanceAlongRouteMeters,
                toDist = bestCandidate.distanceAlongRouteMeters,
                totalLen = route.totalLengthMeters,
                isLoop = route.isLoopRoute
            ) <= maxOf(250.0, (dtMs / 1000.0) * 32.0)
        val isDirectionConfident = (headingConfirmed || bestMatchedStop != null || continuityConfirmed) &&
            bestCandidate.perpDistanceMeters <= maxOffRouteMeters

        val progressFraction = if (route.totalLengthMeters > 0.0) {
            (bestCandidate.distanceAlongRouteMeters / route.totalLengthMeters).coerceIn(0.0, 1.0)
        } else 0.0

        snapshots[bus.interno] = BusRouteSnapshot(
            interno = bus.interno,
            latitud = bus.latitud,
            longitud = bus.longitud,
            distanceAlongRouteMeters = bestCandidate.distanceAlongRouteMeters,
            segmentIndex = bestCandidate.segmentIndex,
            timestampMs = nowMs
        )

        return RouteProjection(
            distanceAlongRouteMeters = bestCandidate.distanceAlongRouteMeters,
            progressFraction = progressFraction,
            segmentIndex = bestCandidate.segmentIndex,
            distanceFromRouteMeters = bestCandidate.perpDistanceMeters,
            segmentBearingDeg = bestCandidate.segmentBearingDeg,
            effectiveHeadingDeg = effectiveHeading,
            routeLeg = route.legForDistance(bestCandidate.distanceAlongRouteMeters),
            isDirectionConfident = isDirectionConfident,
            isOnRoute = bestCandidate.perpDistanceMeters <= maxOffRouteMeters,
            matchedNextStop = bestMatchedStop ?: route.findNearestStopAhead(bestCandidate.distanceAlongRouteMeters),
            routeSpeedKmh = routeSpeedKmh
        )
    }

    fun resolveStop(route: IndexedRoute, stop: MapBusStop): StopOnRoute? {
        return resolveStop(
            route = route,
            lat = stop.latitude,
            lon = stop.longitude,
            name = stop.name,
            code = stop.code
        )
    }

    fun resolveStop(
        route: IndexedRoute,
        lat: Double,
        lon: Double,
        name: String? = null,
        code: String? = null
    ): StopOnRoute? {
        if (route.nodes.isEmpty()) return null

        val cleanTargetCode = code?.trim()?.takeIf { it.isNotEmpty() }
        val cleanTargetName = name?.let { sanitizeStopDescription(it) }?.trim()?.takeIf { it.isNotEmpty() }

        // 1. Exact stop code match (disambiguates Ida vs Vuelta stops on opposite sides of the street)
        if (cleanTargetCode != null) {
            val codeMatches = route.stops.filter { it.code != null && it.code.equals(cleanTargetCode, ignoreCase = true) }
            if (codeMatches.isNotEmpty()) {
                val chosen = codeMatches.minByOrNull {
                    calculateDistanceMeters(lat, lon, it.node.latitud, it.node.longitud)
                }!!
                val dist = calculateDistanceMeters(lat, lon, chosen.node.latitud, chosen.node.longitud)
                return StopOnRoute(
                    distanceAlongRouteMeters = chosen.distanceAlongRouteMeters,
                    routeLeg = route.legForDistance(chosen.distanceAlongRouteMeters),
                    stopName = chosen.cleanName.takeIf { it.isNotBlank() } ?: cleanTargetName,
                    stopCode = chosen.code,
                    distanceFromRouteMeters = dist,
                    isMatchedByStopNode = true
                )
            }
        }

        // 2. Nearby stop node match within 45m, preferring matching stop description
        if (route.stops.isNotEmpty()) {
            val nearbyStops = route.stops.map { it to calculateDistanceMeters(lat, lon, it.node.latitud, it.node.longitud) }
                .filter { it.second <= 45.0 }
            if (nearbyStops.isNotEmpty()) {
                val chosen = nearbyStops.minByOrNull { (stop, dist) ->
                    val nameBonus = if (cleanTargetName != null && stop.cleanName.equals(cleanTargetName, ignoreCase = true)) {
                        -30.0
                    } else 0.0
                    dist + nameBonus
                }!!
                return StopOnRoute(
                    distanceAlongRouteMeters = chosen.first.distanceAlongRouteMeters,
                    routeLeg = route.legForDistance(chosen.first.distanceAlongRouteMeters),
                    stopName = chosen.first.cleanName.takeIf { it.isNotBlank() } ?: cleanTargetName,
                    stopCode = chosen.first.code ?: cleanTargetCode,
                    distanceFromRouteMeters = chosen.second,
                    isMatchedByStopNode = true
                )
            }
        }

        // 3. Fallback: project coordinates onto nearest route segment
        val candidates = route.projectPointCandidates(lat, lon)
        val best = candidates.minByOrNull { it.perpDistanceMeters }
        return if (best != null) {
            StopOnRoute(
                distanceAlongRouteMeters = best.distanceAlongRouteMeters,
                routeLeg = route.legForDistance(best.distanceAlongRouteMeters),
                stopName = cleanTargetName,
                stopCode = cleanTargetCode,
                distanceFromRouteMeters = best.perpDistanceMeters,
                isMatchedByStopNode = false
            )
        } else {
            val only = route.nodes.first()
            StopOnRoute(
                distanceAlongRouteMeters = 0.0,
                routeLeg = RouteLeg.LOOP,
                stopName = cleanTargetName ?: only.cleanDescripcionParada.takeIf { it.isNotBlank() },
                stopCode = cleanTargetCode ?: only.codigoParada,
                distanceFromRouteMeters = calculateDistanceMeters(lat, lon, only.latitud, only.longitud),
                isMatchedByStopNode = only.parada
            )
        }
    }

    fun pruneExcept(activeInternos: Set<String>) {
        snapshots.keys.retainAll(activeInternos)
    }

    fun clear() {
        snapshots.clear()
    }

    private fun computeRouteSpeedKmh(
        prev: BusRouteSnapshot?,
        currDist: Double,
        totalLen: Double,
        isLoop: Boolean,
        dtMs: Long
    ): Double? {
        if (prev == null || dtMs < 1000L) return null
        val fwd = forwardRouteDelta(prev.distanceAlongRouteMeters, currDist, totalLen, isLoop)
        if (fwd < 10.0) return null
        val dtHours = dtMs / (1000.0 * 3600.0)
        val speed = (fwd / 1000.0) / dtHours
        return speed.takeIf { it in 0.0..120.0 }
    }
}

internal fun forwardRouteDelta(
    fromDist: Double,
    toDist: Double,
    totalLen: Double,
    isLoop: Boolean
): Double {
    if (toDist >= fromDist) return toDist - fromDist
    if (isLoop && totalLen > 0.0) return (totalLen - fromDist) + toDist
    return Double.MAX_VALUE
}

internal fun backwardRouteDelta(
    fromDist: Double,
    toDist: Double,
    totalLen: Double,
    isLoop: Boolean
): Double {
    if (fromDist >= toDist) return fromDist - toDist
    if (isLoop && totalLen > 0.0) return (totalLen - toDist) + fromDist
    return Double.MAX_VALUE
}

internal fun angularDifferenceDeg(a: Float, b: Float): Double {
    val normA = ((a % 360f) + 360f) % 360f
    val normB = ((b % 360f) + 360f) % 360f
    val diff = abs(normA - normB).toDouble()
    return if (diff > 180.0) 360.0 - diff else diff
}

internal fun calculateBearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
    val phi1 = Math.toRadians(lat1)
    val phi2 = Math.toRadians(lat2)
    val dLambda = Math.toRadians(lon2 - lon1)
    val y = sin(dLambda) * cos(phi2)
    val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
    val deg = Math.toDegrees(atan2(y, x))
    return (((deg % 360.0) + 360.0) % 360.0).toFloat()
}

private fun projectPointOntoSegment(
    pLat: Double,
    pLon: Double,
    aLat: Double,
    aLon: Double,
    bLat: Double,
    bLon: Double
): Triple<Double, Double, Double> {
    val meanLatRad = Math.toRadians((aLat + bLat) * 0.5)
    val metersPerLat = 111132.0
    val metersPerLon = 111320.0 * cos(meanLatRad).coerceAtLeast(0.1)

    val sx = (bLon - aLon) * metersPerLon
    val sy = (bLat - aLat) * metersPerLat
    val lenSq = sx * sx + sy * sy
    if (lenSq <= 1e-6) return Triple(0.0, aLat, aLon)

    val px = (pLon - aLon) * metersPerLon
    val py = (pLat - aLat) * metersPerLat
    val t = ((px * sx + py * sy) / lenSq).coerceIn(0.0, 1.0)

    val projLat = aLat + t * (bLat - aLat)
    val projLon = aLon + t * (bLon - aLon)
    return Triple(t, projLat, projLon)
}
