package com.nesktf.guemaps

import com.google.gson.Gson
import com.nesktf.guemaps.data.model.BusNode
import com.nesktf.guemaps.data.model.BusPos
import com.nesktf.guemaps.data.model.BusPosResponse
import com.nesktf.guemaps.data.model.BusRouteResponse
import com.nesktf.guemaps.data.model.BusSpeedTracker
import com.nesktf.guemaps.data.model.MapBusStop
import com.nesktf.guemaps.data.model.computeBusLiveDetails
import com.nesktf.guemaps.estimation.AlertPolicy
import com.nesktf.guemaps.estimation.ApproachStatus
import com.nesktf.guemaps.estimation.ArrivalAlertStage
import com.nesktf.guemaps.estimation.ArrivalEstimate
import com.nesktf.guemaps.estimation.ArrivalEstimator
import com.nesktf.guemaps.estimation.EstimationConfidence
import com.nesktf.guemaps.estimation.IndexedRoute
import com.nesktf.guemaps.estimation.RouteLeg
import com.nesktf.guemaps.estimation.RouteProgressTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrivalEstimationEngineTest {

    private val gson = Gson()

    /**
     * Realistic SAETA API-format loop route in Salta (~4.4 km full loop):
     * - Outbound (Ida): West (-65.430) -> East (-65.410) at lat -24.7900
     * - Turnaround East loop around -24.7870
     * - Inbound (Vuelta): East (-65.410) -> West (-65.430) on parallel street -24.7897 (~33m north of Ida!)
     */
    private fun buildParallelLoopRouteJson(): String = """
        {
          "error": 0,
          "nodos": [
            { "latitud": -24.7900, "longitud": -65.4300, "parada": true,  "codigoParada": "p101-ida", "descripcionParada": "Cabecera Oeste" },
            { "latitud": -24.7900, "longitud": -65.4250, "parada": true,  "codigoParada": "p102-ida", "descripcionParada": "Av. G\uFFFDemes 400" },
            { "latitud": -24.7900, "longitud": -65.4200, "parada": true,  "codigoParada": "p103-ida", "descripcionParada": "Av. San Mart\uFFFDn 800" },
            { "latitud": -24.7900, "longitud": -65.4150, "parada": false, "codigoParada": "",         "descripcionParada": "" },
            { "latitud": -24.7900, "longitud": -65.4100, "parada": true,  "codigoParada": "p104-ida", "descripcionParada": "Terminal Este" },
            { "latitud": -24.7870, "longitud": -65.4100, "parada": false, "codigoParada": "",         "descripcionParada": "" },
            { "latitud": -24.7897, "longitud": -65.4100, "parada": true,  "codigoParada": "p201-vta", "descripcionParada": "Retorno Este" },
            { "latitud": -24.7897, "longitud": -65.4150, "parada": false, "codigoParada": "",         "descripcionParada": "" },
            { "latitud": -24.7897, "longitud": -65.4200, "parada": true,  "codigoParada": "p202-vta", "descripcionParada": "Urquiza 800" },
            { "latitud": -24.7897, "longitud": -65.4250, "parada": true,  "codigoParada": "p203-vta", "descripcionParada": "Caseros 400" },
            { "latitud": -24.7897, "longitud": -65.4300, "parada": true,  "codigoParada": "p204-vta", "descripcionParada": "Llegada Oeste" }
          ]
        }
    """.trimIndent()

    /**
     * U-shaped detour route (non-loop):
     * Bus at (-24.7900, -65.4200), stop across a river/highway at (-24.7930, -65.4200) -> ~333m straight line,
     * but actual bus route goes East 1.0 km -> South 333m -> West 1.0 km = ~2,333m along route!
     */
    private fun buildDetourRoute(): IndexedRoute {
        val nodes = listOf(
            BusNode(latitud = -24.7900, longitud = -65.4200, parada = true, codigoParada = "d1", descripcionParada = "Inicio"),
            BusNode(latitud = -24.7900, longitud = -65.4100, parada = true, codigoParada = "d2", descripcionParada = "Puente Norte"),
            BusNode(latitud = -24.7930, longitud = -65.4100, parada = true, codigoParada = "d3", descripcionParada = "Puente Sur"),
            BusNode(latitud = -24.7930, longitud = -65.4200, parada = true, codigoParada = "d4", descripcionParada = "Parada Destino")
        )
        return IndexedRoute(nodes)
    }

    @Test
    fun routeProgress_disambiguatesIdaVsVueltaUsingHeadingFromRealApiSample() {
        val routeResponse = gson.fromJson(buildParallelLoopRouteJson(), BusRouteResponse::class.java)
        val route = IndexedRoute(routeResponse.nodos!!)
        assertTrue(route.isLoopRoute)

        // Two buses near the exact same longitude (-65.4200), physically ~18m from BOTH Ida and Vuelta streets!
        // Bus 210 is heading East (orientacion = 90.0), Bus 211 is heading West (orientacion = 270.0)
        val posJson = """
            {
              "error": 0,
              "posiciones": [
                {
                  "interno": "210",
                  "latitud": -24.78986,
                  "longitud": -65.4200,
                  "orientacion": 90.0,
                  "proximaParada": "Terminal Este",
                  "vehiculoRampa": true,
                  "vehiculoNoVisibles": false
                },
                {
                  "interno": "211",
                  "latitud": -24.78986,
                  "longitud": -65.4200,
                  "orientacion": 270.0,
                  "proximaParada": "Caseros 400",
                  "vehiculoRampa": false,
                  "vehiculoNoVisibles": false
                }
              ]
            }
        """.trimIndent()
        val posResponse = gson.fromJson(posJson, BusPosResponse::class.java)
        val tracker = RouteProgressTracker()

        val projIda = tracker.locateBus(route, posResponse.posiciones!![0], nowMs = 1_000_000L)
        val projVuelta = tracker.locateBus(route, posResponse.posiciones!![1], nowMs = 1_000_000L)

        assertNotNull(projIda)
        assertNotNull(projVuelta)
        assertEquals(RouteLeg.OUTBOUND, projIda!!.routeLeg)
        assertEquals(RouteLeg.INBOUND, projVuelta!!.routeLeg)
        assertTrue(projIda.isDirectionConfident)
        assertTrue(projVuelta.isDirectionConfident)
        assertTrue(projIda.distanceAlongRouteMeters < projVuelta.distanceAlongRouteMeters)
    }

    @Test
    fun routeProgress_disambiguatesUsingProximaParadaWhenOrientationIsZero() {
        val routeResponse = gson.fromJson(buildParallelLoopRouteJson(), BusRouteResponse::class.java)
        val route = IndexedRoute(routeResponse.nodos!!)
        val tracker = RouteProgressTracker()

        // orientacion = 0.0 (unknown/missing), positioned between Ida & Vuelta, proximaParada points to Vuelta stop
        val bus = BusPos(
            interno = "305",
            latitud = -24.78985,
            longitud = -65.4200,
            orientacion = 0f,
            proximaParada = "Caseros 400"
        )
        val proj = tracker.locateBus(route, bus, nowMs = 2_000_000L)

        assertNotNull(proj)
        assertEquals(RouteLeg.INBOUND, proj!!.routeLeg)
        assertEquals("Caseros 400", proj.matchedNextStop?.cleanName)
    }

    @Test
    fun arrivalEstimator_calculatesRouteDistanceInsteadOfStraightLineOnDetour() {
        val route = buildDetourRoute()
        val tracker = RouteProgressTracker()
        val estimator = ArrivalEstimator(routeProgressTracker = tracker, maxArrivalBufferSeconds = 120L)
        val speedTracker = BusSpeedTracker()

        val targetStop = estimator.resolveStop(
            route,
            MapBusStop(
                id = "d4",
                latitude = -24.7930,
                longitude = -65.4200,
                name = "Parada Destino",
                code = "d4"
            )
        )
        assertNotNull(targetStop)

        val t0 = 1_000_000L
        // Poll 1: bus at Inicio (-24.7900, -65.4200)
        val bus0 = BusPos(interno = "401", latitud = -24.7900, longitud = -65.4200, orientacion = 90f)
        val est0 = estimator.estimate(bus0, route, speedTracker, targetStop, nowMs = t0)
        assertEquals(ApproachStatus.APPROACHING, est0.approachStatus)
        // First sample has no speed yet -> ETA should still be null instead of guessing
        assertNull(est0.estimatedSecondsRemaining)

        // Poll 2 (20s later): bus moved ~200m East along the detour at ~36 km/h
        val t1 = t0 + 20_000L
        val bus1 = BusPos(interno = "401", latitud = -24.7900, longitud = -65.4180, orientacion = 90f)
        val est1 = estimator.estimate(bus1, route, speedTracker, targetStop, nowMs = t1)

        // Straight-line distance to d4 is ~390m, whereas route distance along detour is ~2,150m!
        assertNotNull(est1.distanceAlongRouteMeters)
        assertNotNull(est1.straightLineDistanceMeters)
        assertTrue(est1.straightLineDistanceMeters!! < 500.0)
        assertTrue(est1.distanceAlongRouteMeters!! > 1900.0)
        assertEquals(ApproachStatus.APPROACHING, est1.approachStatus)
        assertNotNull(est1.estimatedSecondsRemaining)
        // At ~36 km/h (10 m/s), ~2,150m + stop buffer takes > 200 seconds (not ~40s from straight-line!)
        assertTrue(est1.estimatedSecondsRemaining!! > 200L)
        assertEquals(2, est1.intermediateStopsCount)
    }

    @Test
    fun arrivalEstimator_detectsPassedBusAndAvoidsFalseArrivalOnOppositeLeg() {
        val routeResponse = gson.fromJson(buildParallelLoopRouteJson(), BusRouteResponse::class.java)
        val route = IndexedRoute(routeResponse.nodos!!)
        val estimator = ArrivalEstimator()
        val speedTracker = BusSpeedTracker()

        // User waiting at Ida stop p103-ida (-24.7900, -65.4200)
        val userStop = estimator.resolveStop(
            route,
            MapBusStop(
                id = "p103-ida",
                latitude = -24.7900,
                longitude = -65.4200,
                name = "Av. San Martín 800",
                code = "p103-ida"
            )
        )!!

        val t0 = 5_000_000L
        // Bus 501 is at p103-ida going East (approaching/arrived), then 20s later it is 100m PAST p103-ida
        val busApproaching = BusPos(interno = "501", latitud = -24.7900, longitud = -65.4220, orientacion = 90f)
        val busJustBefore = BusPos(interno = "501", latitud = -24.7900, longitud = -65.4202, orientacion = 90f)
        val busPassed = BusPos(interno = "501", latitud = -24.7900, longitud = -65.4190, orientacion = 90f)

        val est1 = estimator.estimate(busApproaching, route, speedTracker, userStop, t0)
        assertEquals(ApproachStatus.APPROACHING, est1.approachStatus)

        val est2 = estimator.estimate(busJustBefore, route, speedTracker, userStop, t0 + 15_000L)
        assertEquals(ApproachStatus.ARRIVED, est2.approachStatus)
        assertEquals(0L, est2.estimatedSecondsRemaining)

        val est3 = estimator.estimate(busPassed, route, speedTracker, userStop, t0 + 30_000L)
        assertEquals(ApproachStatus.PASSED_OR_MOVING_AWAY, est3.approachStatus)
        assertNull(est3.estimatedSecondsRemaining)

        // Meanwhile Bus 502 is only 33m away across the street on the Vuelta leg heading West!
        // It must NOT look like "arrived" at p103-ida; its route distance is around the rest of the loop!
        val busVuelta = BusPos(interno = "502", latitud = -24.7897, longitud = -65.4200, orientacion = 270f, proximaParada = "Caseros 400")
        val estVuelta = estimator.estimate(busVuelta, route, speedTracker, userStop, t0 + 30_000L)
        assertTrue(estVuelta.straightLineDistanceMeters!! < 50.0)
        assertTrue((estVuelta.distanceAlongRouteMeters ?: 0.0) > 1000.0)
        assertTrue(estVuelta.approachStatus != ApproachStatus.ARRIVED)
    }

    @Test
    fun arrivalEstimator_detectsStationaryBusAfterTimeout() {
        val route = buildDetourRoute()
        val estimator = ArrivalEstimator()
        val speedTracker = BusSpeedTracker()
        val targetStop = estimator.resolveStop(route, -24.7930, -65.4200, "Parada Destino", "d4")!!

        val bus = BusPos(interno = "601", latitud = -24.7900, longitud = -65.4180, orientacion = 90f)
        val t0 = 1_000_000L
        estimator.estimate(bus, route, speedTracker, targetStop, t0)
        val est65 = estimator.estimate(bus, route, speedTracker, targetStop, t0 + 65_000L)

        assertEquals(ApproachStatus.STATIONARY, est65.approachStatus)
        assertNull(est65.estimatedSecondsRemaining)
        assertEquals(EstimationConfidence.MEDIUM, est65.confidence)
    }

    @Test
    fun computeBusLiveDetails_populatesEstimationMetadataAndPassedSummary() {
        val route = buildDetourRoute()
        val tracker = BusSpeedTracker()
        val targetStop = MapBusStop(
            id = "d2",
            latitude = -24.7900,
            longitude = -65.4100,
            name = "Puente Norte",
            code = "d2"
        )
        val busPast = BusPos(interno = "701", latitud = -24.7915, longitud = -65.4100, orientacion = 180f)
        val details = computeBusLiveDetails(
            buses = listOf(busPast),
            allNodes = route.nodes,
            speedTracker = tracker,
            selectedReferenceStop = targetStop,
            now = 2_000_000L
        )
        val detail = details["701"]!!
        assertEquals(ApproachStatus.PASSED_OR_MOVING_AWAY, detail.approachStatus)
        assertEquals("Ya pasó la parada", detail.formatEstimatedArrivalSummary())
    }

    private fun fakeEstimate(
        interno: String = "101",
        etaSec: Long?,
        distMeters: Double = 1000.0,
        status: ApproachStatus = ApproachStatus.APPROACHING,
        confidence: EstimationConfidence = EstimationConfidence.HIGH
    ): ArrivalEstimate = ArrivalEstimate(
        busInterno = interno,
        distanceAlongRouteMeters = distMeters,
        straightLineDistanceMeters = distMeters,
        instantSpeedKmh = 25.0,
        averageSpeedKmh = 25.0,
        effectiveSpeedKmh = 25.0,
        estimatedSecondsRemaining = etaSec,
        estimatedArrivalEpochMs = etaSec?.let { 1_000_000L + it * 1000L },
        intermediateStopsCount = 2,
        routeProjection = null,
        targetStop = null,
        approachStatus = status,
        confidence = confidence,
        directionLabel = "Ida",
        nextStopName = "Parada X"
    )

    @Test
    fun alertPolicy_firesSequentialStagesWithoutDuplicatesOnOscillation() {
        val policy = AlertPolicy()

        // Outside thresholds (> 16 min)
        assertNull(policy.evaluate(fakeEstimate(etaSec = 1100L)).stageToTrigger)

        // Crosses into 15-min window
        val d15 = policy.evaluate(fakeEstimate(etaSec = 890L, distMeters = 5500.0))
        assertEquals(ArrivalAlertStage.FIFTEEN_MINUTES, d15.stageToTrigger)

        // Brief upward oscillation back to 16m30s (within hysteresis) -> must NOT duplicate when dropping again
        assertNull(policy.evaluate(fakeEstimate(etaSec = 990L, distMeters = 5600.0)).stageToTrigger)
        assertNull(policy.evaluate(fakeEstimate(etaSec = 870L, distMeters = 5400.0)).stageToTrigger)

        // Drops smoothly into 5-min window
        val d5 = policy.evaluate(fakeEstimate(etaSec = 300L, distMeters = 2000.0))
        assertEquals(ArrivalAlertStage.FIVE_MINUTES, d5.stageToTrigger)

        // Oscillates around 5m -> no duplicate
        assertNull(policy.evaluate(fakeEstimate(etaSec = 360L, distMeters = 2100.0)).stageToTrigger)
        assertNull(policy.evaluate(fakeEstimate(etaSec = 295L, distMeters = 1950.0)).stageToTrigger)

        // Drops smoothly into 1-2 min window
        val d12 = policy.evaluate(fakeEstimate(etaSec = 105L, distMeters = 600.0))
        assertEquals(ArrivalAlertStage.ARRIVING_SOON, d12.stageToTrigger)

        // Subsequent polls -> no duplicate
        assertNull(policy.evaluate(fakeEstimate(etaSec = 60L, distMeters = 300.0)).stageToTrigger)
        assertNull(policy.evaluate(fakeEstimate(etaSec = 0L, distMeters = 10.0, status = ApproachStatus.ARRIVED)).stageToTrigger)
    }

    @Test
    fun alertPolicy_toleratesSinglePollGpsJumpAndRequiresConfirmation() {
        val policy = AlertPolicy()

        // Bus legitimately at 15m -> fires FIFTEEN_MINUTES
        assertEquals(
            ArrivalAlertStage.FIFTEEN_MINUTES,
            policy.evaluate(fakeEstimate(etaSec = 900L, distMeters = 5000.0)).stageToTrigger
        )

        // Single wild GPS jump claims ETA = 100s (drop of 800s!) -> must be suppressed awaiting confirmation
        val jumpDecision = policy.evaluate(fakeEstimate(etaSec = 100L, distMeters = 500.0))
        assertNull(jumpDecision.stageToTrigger)
        assertEquals("awaiting_jump_confirmation", jumpDecision.suppressedReason)

        // Next poll recovers to real ETA ~880s -> false alert successfully avoided!
        assertNull(policy.evaluate(fakeEstimate(etaSec = 880L, distMeters = 4900.0)).stageToTrigger)

        // Now if two consecutive evaluations actually confirm arriving soon (e.g. tracking resumed late) -> fires on 2nd
        assertNull(policy.evaluate(fakeEstimate(etaSec = 110L, distMeters = 650.0)).stageToTrigger)
        assertEquals(
            ArrivalAlertStage.ARRIVING_SOON,
            policy.evaluate(fakeEstimate(etaSec = 95L, distMeters = 550.0)).stageToTrigger
        )
    }

    @Test
    fun alertPolicy_rearmsWhenDelayedPastHysteresisOrWhenBusChanges() {
        val policy = AlertPolicy()

        // Fires 5 min
        assertEquals(
            ArrivalAlertStage.FIVE_MINUTES,
            policy.evaluate(fakeEstimate(interno = "101", etaSec = 290L, distMeters = 1800.0)).stageToTrigger
        )

        // Heavy detour pushes ETA past 450s re-arm margin for 2 consecutive readings
        val r1 = policy.evaluate(fakeEstimate(interno = "101", etaSec = 480L, distMeters = 3000.0))
        assertTrue(r1.rearmedStages.isEmpty()) // requires 2 readings
        val r2 = policy.evaluate(fakeEstimate(interno = "101", etaSec = 490L, distMeters = 3100.0))
        assertTrue(r2.rearmedStages.contains(ArrivalAlertStage.FIVE_MINUTES))

        // Approaching again -> 5 min alert fires cleanly once more
        assertEquals(
            ArrivalAlertStage.FIVE_MINUTES,
            policy.evaluate(fakeEstimate(interno = "101", etaSec = 280L, distMeters = 1750.0)).stageToTrigger
        )

        // Bus 101 passes stop, user's session tracks next bus 105 that is 14 minutes away -> re-arms FIVE_MINUTES!
        val switchDecision = policy.evaluate(fakeEstimate(interno = "105", etaSec = 840L, distMeters = 5200.0))
        assertTrue(switchDecision.rearmedStages.contains(ArrivalAlertStage.FIVE_MINUTES))
        assertEquals(ArrivalAlertStage.FIFTEEN_MINUTES, switchDecision.stageToTrigger)
    }

    @Test
    fun alertPolicy_neverTriggersOnMovingAwayOrPassed() {
        val policy = AlertPolicy()
        val passed = policy.evaluate(
            fakeEstimate(
                etaSec = 60L,
                distMeters = 100.0,
                status = ApproachStatus.PASSED_OR_MOVING_AWAY,
                confidence = EstimationConfidence.NONE
            )
        )
        assertNull(passed.stageToTrigger)
        assertTrue(policy.getTriggeredStages().isEmpty())
    }
}
