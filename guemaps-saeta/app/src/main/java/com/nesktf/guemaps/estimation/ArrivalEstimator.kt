package com.nesktf.guemaps.estimation

import com.nesktf.guemaps.data.model.BusPos
import com.nesktf.guemaps.data.model.BusSpeedTracker
import com.nesktf.guemaps.data.model.MapBusStop
import com.nesktf.guemaps.data.model.calculateDistanceMeters
import com.nesktf.guemaps.data.model.sanitizeStopDescription
import kotlin.math.roundToLong

enum class ApproachStatus {
    ARRIVED,
    APPROACHING,
    STATIONARY,
    PASSED_OR_MOVING_AWAY,
    UNKNOWN
}

enum class EstimationConfidence {
    HIGH,
    MEDIUM,
    LOW,
    NONE
}

data class ArrivalEstimate(
    val busInterno: String,
    val distanceAlongRouteMeters: Double?,
    val straightLineDistanceMeters: Double?,
    val instantSpeedKmh: Double?,
    val averageSpeedKmh: Double?,
    val effectiveSpeedKmh: Double?,
    val estimatedSecondsRemaining: Long?,
    val estimatedArrivalEpochMs: Long?,
    val intermediateStopsCount: Int,
    val routeProjection: RouteProjection?,
    val targetStop: StopOnRoute?,
    val approachStatus: ApproachStatus,
    val confidence: EstimationConfidence,
    val directionLabel: String?,
    val nextStopName: String?
)

/**
 * Estimates arrival distance, time, approach direction, and confidence along the actual bus route
 * rather than relying solely on straight-line distance.
 */
class ArrivalEstimator(
    private val routeProgressTracker: RouteProgressTracker = RouteProgressTracker(),
    private val arrivalRadiusRouteMeters: Double = 30.0,
    private val arrivalRadiusStraightMeters: Double = 45.0,
    private val justPassedHoldbackMeters: Double = 220.0,
    private val maxArrivalBufferSeconds: Long = 120L
) {
    private data class BusStopHistory(
        val lastRouteDistToStopMeters: Double,
        val lastStraightDistMeters: Double,
        val timestampMs: Long
    )

    private val busStopHistories = mutableMapOf<String, BusStopHistory>()

    fun estimate(
        bus: BusPos,
        route: IndexedRoute,
        speedTracker: BusSpeedTracker,
        targetStop: StopOnRoute?,
        nowMs: Long = System.currentTimeMillis()
    ): ArrivalEstimate {
        val speedEval = speedTracker.processBusPosition(bus, nowMs)
        val sampleCount = speedTracker.getSamples(bus.interno).size
        val projection = routeProgressTracker.locateBus(route, bus, nowMs)

        val nextStopName = projection?.matchedNextStop?.cleanName?.takeIf { it.isNotBlank() }
            ?: bus.proximaParada?.let { sanitizeStopDescription(it) }?.takeIf { it.isNotBlank() }

        val directionLabel = projection?.let { proj ->
            val legText = proj.routeLeg.label
            if (!nextStopName.isNullOrBlank()) "$legText → $nextStopName" else legText
        }

        if (targetStop == null || projection == null || route.nodes.size < 2 || route.totalLengthMeters <= 0.0) {
            return ArrivalEstimate(
                busInterno = bus.interno,
                distanceAlongRouteMeters = null,
                straightLineDistanceMeters = null,
                instantSpeedKmh = speedEval.instantSpeedKmh,
                averageSpeedKmh = speedEval.averageSpeedKmh,
                effectiveSpeedKmh = speedEval.averageSpeedKmh ?: speedEval.instantSpeedKmh,
                estimatedSecondsRemaining = null,
                estimatedArrivalEpochMs = null,
                intermediateStopsCount = 0,
                routeProjection = projection,
                targetStop = targetStop,
                approachStatus = ApproachStatus.UNKNOWN,
                confidence = EstimationConfidence.NONE,
                directionLabel = directionLabel,
                nextStopName = nextStopName
            )
        }

        val targetStopLatLng = findStopCoordinates(route, targetStop)
        val straightDist = calculateDistanceMeters(
            bus.latitud,
            bus.longitud,
            targetStopLatLng.first,
            targetStopLatLng.second
        )

        val busRouteDist = projection.distanceAlongRouteMeters
        val stopRouteDist = targetStop.distanceAlongRouteMeters
        val passedByMeters = busRouteDist - stopRouteDist

        val historyKey = "${bus.interno}::${targetStop.stopCode ?: stopRouteDist.toInt()}"
        val prevHist = busStopHistories[historyKey]

        // Determine route distance and approach status without confusing passed stops vs approaching ones
        val (effectiveRouteDist, approachStatus) = evaluateApproachAndDistance(
            route = route,
            busRouteDist = busRouteDist,
            stopRouteDist = stopRouteDist,
            passedByMeters = passedByMeters,
            straightDist = straightDist,
            isDirectionConfident = projection.isDirectionConfident,
            isOnRoute = projection.isOnRoute,
            averageSpeedKmh = speedEval.averageSpeedKmh,
            instantSpeedKmh = speedEval.instantSpeedKmh,
            prevHist = prevHist
        )

        if (effectiveRouteDist != null) {
            busStopHistories[historyKey] = BusStopHistory(
                lastRouteDistToStopMeters = effectiveRouteDist,
                lastStraightDistMeters = straightDist,
                timestampMs = nowMs
            )
        }

        val effectiveSpeedKmh = computeEffectiveSpeed(
            avgSpeed = speedEval.averageSpeedKmh,
            instantSpeed = speedEval.instantSpeedKmh,
            routeSpeed = projection.routeSpeedKmh
        )

        if (approachStatus == ApproachStatus.ARRIVED) {
            return ArrivalEstimate(
                busInterno = bus.interno,
                distanceAlongRouteMeters = effectiveRouteDist ?: 0.0,
                straightLineDistanceMeters = straightDist,
                instantSpeedKmh = speedEval.instantSpeedKmh,
                averageSpeedKmh = speedEval.averageSpeedKmh,
                effectiveSpeedKmh = effectiveSpeedKmh,
                estimatedSecondsRemaining = 0L,
                estimatedArrivalEpochMs = nowMs,
                intermediateStopsCount = 0,
                routeProjection = projection,
                targetStop = targetStop,
                approachStatus = ApproachStatus.ARRIVED,
                confidence = if (projection.isOnRoute) EstimationConfidence.HIGH else EstimationConfidence.MEDIUM,
                directionLabel = directionLabel,
                nextStopName = nextStopName
            )
        }

        if (approachStatus == ApproachStatus.PASSED_OR_MOVING_AWAY || effectiveRouteDist == null) {
            return ArrivalEstimate(
                busInterno = bus.interno,
                distanceAlongRouteMeters = effectiveRouteDist,
                straightLineDistanceMeters = straightDist,
                instantSpeedKmh = speedEval.instantSpeedKmh,
                averageSpeedKmh = speedEval.averageSpeedKmh,
                effectiveSpeedKmh = effectiveSpeedKmh,
                estimatedSecondsRemaining = null,
                estimatedArrivalEpochMs = null,
                intermediateStopsCount = 0,
                routeProjection = projection,
                targetStop = targetStop,
                approachStatus = approachStatus,
                confidence = EstimationConfidence.NONE,
                directionLabel = directionLabel,
                nextStopName = nextStopName
            )
        }

        val intermediateStops = route.countStopsBetween(busRouteDist, stopRouteDist)

        var etaSeconds: Long? = null
        var etaEpochMs: Long? = null

        if (approachStatus != ApproachStatus.STATIONARY && effectiveSpeedKmh != null && effectiveSpeedKmh >= 1.0) {
            val speedMps = effectiveSpeedKmh / 3.6
            val travelSeconds = (effectiveRouteDist / speedMps).roundToLong()
            val bufferSeconds = computeBufferSeconds(effectiveRouteDist, intermediateStops)
            etaSeconds = travelSeconds + bufferSeconds
            etaEpochMs = nowMs + (etaSeconds * 1000L)
        }

        val confidence = evaluateConfidence(
            projection = projection,
            targetStop = targetStop,
            approachStatus = approachStatus,
            effectiveSpeedKmh = effectiveSpeedKmh,
            sampleCount = sampleCount
        )

        return ArrivalEstimate(
            busInterno = bus.interno,
            distanceAlongRouteMeters = effectiveRouteDist,
            straightLineDistanceMeters = straightDist,
            instantSpeedKmh = speedEval.instantSpeedKmh,
            averageSpeedKmh = speedEval.averageSpeedKmh,
            effectiveSpeedKmh = effectiveSpeedKmh,
            estimatedSecondsRemaining = etaSeconds,
            estimatedArrivalEpochMs = etaEpochMs,
            intermediateStopsCount = intermediateStops,
            routeProjection = projection,
            targetStop = targetStop,
            approachStatus = approachStatus,
            confidence = confidence,
            directionLabel = directionLabel,
            nextStopName = nextStopName
        )
    }

    fun resolveStop(route: IndexedRoute, stop: MapBusStop): StopOnRoute? {
        return routeProgressTracker.resolveStop(route, stop)
    }

    fun resolveStop(
        route: IndexedRoute,
        lat: Double,
        lon: Double,
        name: String? = null,
        code: String? = null
    ): StopOnRoute? {
        return routeProgressTracker.resolveStop(route, lat, lon, name, code)
    }

    fun pruneExcept(activeInternos: Set<String>) {
        routeProgressTracker.pruneExcept(activeInternos)
        busStopHistories.keys.removeAll { key ->
            val interno = key.substringBefore("::")
            !activeInternos.contains(interno)
        }
    }

    fun clear() {
        routeProgressTracker.clear()
        busStopHistories.clear()
    }

    private fun evaluateApproachAndDistance(
        route: IndexedRoute,
        busRouteDist: Double,
        stopRouteDist: Double,
        passedByMeters: Double,
        straightDist: Double,
        isDirectionConfident: Boolean,
        isOnRoute: Boolean,
        averageSpeedKmh: Double?,
        instantSpeedKmh: Double?,
        prevHist: BusStopHistory?
    ): Pair<Double?, ApproachStatus> {
        val knownSpeed = averageSpeedKmh ?: instantSpeedKmh
        val isConfirmedStationary = averageSpeedKmh != null && averageSpeedKmh < 1.0

        // Bus is right at the stop (just arriving or pausing at stop)
        val rawBeforeStop = stopRouteDist - busRouteDist
        if ((rawBeforeStop in 0.0..arrivalRadiusRouteMeters || passedByMeters in 0.0..25.0) &&
            straightDist <= arrivalRadiusStraightMeters
        ) {
            return 0.0 to ApproachStatus.ARRIVED
        }

        // Bus has not reached the stop yet in route order
        if (busRouteDist <= stopRouteDist) {
            val forwardDist = stopRouteDist - busRouteDist
            if (isConfirmedStationary) {
                return forwardDist to ApproachStatus.STATIONARY
            }
            if (!isOnRoute && prevHist != null && straightDist > prevHist.lastStraightDistMeters + 80.0 && !isDirectionConfident) {
                return forwardDist to ApproachStatus.PASSED_OR_MOVING_AWAY
            }
            return forwardDist to ApproachStatus.APPROACHING
        }

        // Bus is past the target stop in route order (passedByMeters > 0)
        // Small window just after departure -> explicitly moving away, avoid false wrap-around ETA
        if (passedByMeters <= justPassedHoldbackMeters) {
            return null to ApproachStatus.PASSED_OR_MOVING_AWAY
        }

        // Non-loop routes cannot loop back to the same stop
        if (!route.isLoopRoute) {
            return null to ApproachStatus.PASSED_OR_MOVING_AWAY
        }

        // Loop route: distance around the rest of the circuit back to targetStop
        val loopForwardDist = (route.totalLengthMeters - busRouteDist) + stopRouteDist
        if (isConfirmedStationary) {
            return loopForwardDist to ApproachStatus.STATIONARY
        }

        // If moving away in straight line shortly after passing (e.g. outbound leg receding)
        if (passedByMeters < 800.0 && prevHist != null && knownSpeed != null && knownSpeed > 2.0 &&
            straightDist > prevHist.lastStraightDistMeters + 40.0
        ) {
            return loopForwardDist to ApproachStatus.PASSED_OR_MOVING_AWAY
        }

        return loopForwardDist to ApproachStatus.APPROACHING
    }

    private fun computeEffectiveSpeed(
        avgSpeed: Double?,
        instantSpeed: Double?,
        routeSpeed: Double?
    ): Double? {
        if (avgSpeed != null && avgSpeed < 1.0) return avgSpeed
        val base = avgSpeed ?: instantSpeed
        return when {
            base != null && routeSpeed != null && routeSpeed >= 2.0 -> {
                (0.65 * base + 0.35 * routeSpeed).coerceIn(2.0, 95.0)
            }
            base != null -> base
            routeSpeed != null -> routeSpeed
            else -> null
        }
    }

    private fun computeBufferSeconds(distanceMeters: Double, intermediateStops: Int): Long {
        if (distanceMeters <= 30.0) return 0L
        if (distanceMeters <= 160.0) {
            return (((distanceMeters - 30.0) / 130.0) * 20.0).roundToLong().coerceAtLeast(0L)
        }
        return (15L + intermediateStops * 10L).coerceAtMost(maxArrivalBufferSeconds)
    }

    private fun evaluateConfidence(
        projection: RouteProjection,
        targetStop: StopOnRoute,
        approachStatus: ApproachStatus,
        effectiveSpeedKmh: Double?,
        sampleCount: Int
    ): EstimationConfidence {
        if (approachStatus == ApproachStatus.UNKNOWN || approachStatus == ApproachStatus.PASSED_OR_MOVING_AWAY) {
            return EstimationConfidence.NONE
        }
        if (!projection.isOnRoute || !projection.isDirectionConfident) {
            return EstimationConfidence.LOW
        }
        if (approachStatus == ApproachStatus.STATIONARY) {
            return EstimationConfidence.MEDIUM
        }
        if (effectiveSpeedKmh == null || effectiveSpeedKmh < 1.0) {
            return EstimationConfidence.LOW
        }
        val sameLegOrLoop = projection.routeLeg == targetStop.routeLeg || projection.routeLeg == RouteLeg.LOOP
        return when {
            projection.distanceFromRouteMeters <= 75.0 && sampleCount >= 2 && sameLegOrLoop -> EstimationConfidence.HIGH
            projection.distanceFromRouteMeters <= 180.0 && sampleCount >= 1 -> EstimationConfidence.MEDIUM
            else -> EstimationConfidence.LOW
        }
    }

    private fun findStopCoordinates(route: IndexedRoute, stop: StopOnRoute): Pair<Double, Double> {
        val exactNode = route.stops.minByOrNull { kotlin.math.abs(it.distanceAlongRouteMeters - stop.distanceAlongRouteMeters) }
        if (exactNode != null && kotlin.math.abs(exactNode.distanceAlongRouteMeters - stop.distanceAlongRouteMeters) <= 5.0) {
            return exactNode.node.latitud to exactNode.node.longitud
        }
        val idx = route.cumulativeDistancesMeters.indexOfFirst { it >= stop.distanceAlongRouteMeters }
            .takeIf { it >= 0 } ?: (route.nodes.size - 1)
        val node = route.nodes[idx]
        return node.latitud to node.longitud
    }
}
