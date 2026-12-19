package com.nesktf.guemaps

import com.nesktf.guemaps.data.local.BusCacheDataSource
import com.nesktf.guemaps.data.model.ActiveLineData
import com.nesktf.guemaps.data.model.BusGroupsResponse
import com.nesktf.guemaps.data.model.BusLiveDetails
import com.nesktf.guemaps.data.model.BusNode
import com.nesktf.guemaps.data.model.BusPos
import com.nesktf.guemaps.data.model.BusRouteResponse
import com.nesktf.guemaps.data.model.BusStopRecord
import com.nesktf.guemaps.data.model.FlatBusLine
import com.nesktf.guemaps.data.model.TarifaItem
import com.nesktf.guemaps.data.model.boundingBoxForRadius
import com.nesktf.guemaps.data.model.clusterBusStops
import com.nesktf.guemaps.data.model.clusterCachedStops
import com.nesktf.guemaps.data.model.compassDirectionLabel
import com.nesktf.guemaps.data.model.findNearbyLines
import com.nesktf.guemaps.data.model.formatStopDirectionLabel
import com.nesktf.guemaps.data.model.inferDirectionHintFromStopCode
import com.nesktf.guemaps.data.remote.SaetaApiClient
import com.nesktf.guemaps.data.repository.BusRepository
import com.nesktf.guemaps.estimation.RouteLeg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbyAndStopSelectionTest {

    private class InMemoryStopsCache(
        private val stops: List<BusStopRecord>
    ) : BusCacheDataSource {
        override fun saveBusGroups(response: BusGroupsResponse) {}
        override fun getCachedBusGroups(): BusGroupsResponse? = null
        override fun getCachedBusGroupsUpdatedAt(): Long? = null
        override fun saveBusRoute(lineId: String, routeResponse: BusRouteResponse) {}
        override fun getCachedBusRoute(lineId: String): BusRouteResponse? = null
        override fun getCachedBusRouteUpdatedAt(lineId: String): Long? = null
        override fun searchBusStops(query: String, limit: Int): List<BusStopRecord> = emptyList()
        override fun getBusStopsInBounds(
            minLat: Double,
            maxLat: Double,
            minLon: Double,
            maxLon: Double,
            limit: Int
        ): List<BusStopRecord> {
            return stops.filter {
                it.latitude in minOf(minLat, maxLat)..maxOf(minLat, maxLat) &&
                    it.longitude in minOf(minLon, maxLon)..maxOf(minLon, maxLon)
            }.take(limit)
        }
        override fun getAllCachedRouteLineIds(): Set<String> = emptySet()
        override fun getCachedRoutesCount(): Int = 0
        override fun getCachedStopsCount(): Int = stops.size
        override fun saveTarifas(tarifas: List<TarifaItem>) {}
        override fun getCachedTarifas(): List<TarifaItem>? = null
    }

    @Test
    fun inferDirectionHintFromStopCode_detectsIdaAndVueltaTokensOnly() {
        assertEquals("Ida", inferDirectionHintFromStopCode("p103-ida"))
        assertEquals("Vuelta", inferDirectionHintFromStopCode("p202_vta"))
        assertEquals("Vuelta", inferDirectionHintFromStopCode("ST-VUELTA-04"))
        assertNull(inferDirectionHintFromStopCode("p001-1b"))
        assertNull(inferDirectionHintFromStopCode(""))
        assertNull(inferDirectionHintFromStopCode(null))
    }

    @Test
    fun compassAndFormatDirectionLabel_formatsReadableSpanishDirections() {
        assertEquals("Norte", compassDirectionLabel(0f))
        assertEquals("Este", compassDirectionLabel(90f))
        assertEquals("Sur", compassDirectionLabel(180f))
        assertEquals("Oeste", compassDirectionLabel(270f))
        assertEquals("Ida (hacia el Este)", formatStopDirectionLabel(RouteLeg.OUTBOUND, 90f))
        assertEquals("Vuelta (hacia el Oeste)", formatStopDirectionLabel(RouteLeg.INBOUND, 270f))
        assertEquals("Sentido Norte", formatStopDirectionLabel(RouteLeg.LOOP, 355f))
    }

    @Test
    fun clusterBusStops_keepsOppositeSideStopsSeparateOnSameStreet() {
        val line1A = FlatBusLine("URBANO", "101", "1A - Centro")
        // Parallel loop route: Ida going East at -24.7900, Vuelta going West at -24.78992 (~9m apart!)
        val nodes = listOf(
            BusNode(-24.7900, -65.4300, parada = true, codigoParada = "p1-ida", descripcionParada = "Cabecera"),
            BusNode(-24.7900, -65.4200, parada = true, codigoParada = "p2-ida", descripcionParada = "Av. San Martín 800"),
            BusNode(-24.7900, -65.4100, parada = true, codigoParada = "p3-ida", descripcionParada = "Terminal Este"),
            BusNode(-24.7865, -65.4100, parada = false),
            BusNode(-24.78992, -65.4100, parada = true, codigoParada = "p4-vta", descripcionParada = "Retorno Este"),
            BusNode(-24.78992, -65.4200, parada = true, codigoParada = "p5-vta", descripcionParada = "Av. San Martín 800"),
            BusNode(-24.78992, -65.4300, parada = true, codigoParada = "p6-vta", descripcionParada = "Llegada")
        )
        val clustered = clusterBusStops(
            activeLines = listOf(
                ActiveLineData(line = line1A, colorHex = "#E50806", routeNodes = nodes)
            )
        )

        val idaStop = clustered.find { it.code == "p2-ida" }
        val vueltaStop = clustered.find { it.code == "p5-vta" }
        assertNotNull(idaStop)
        assertNotNull(vueltaStop)
        assertEquals(RouteLeg.OUTBOUND, idaStop!!.routeLeg)
        assertEquals(RouteLeg.INBOUND, vueltaStop!!.routeLeg)
        assertTrue(idaStop.directionLabel!!.startsWith("Ida"))
        assertTrue(vueltaStop.directionLabel!!.startsWith("Vuelta"))
        assertEquals(6, clustered.size)
    }

    @Test
    fun clusterCachedStops_separatesOppositeStopsOfSameLineAndGroupsSharedStops() {
        val catalog = mapOf(
            "101" to FlatBusLine("URBANO", "101", "1A - Centro"),
            "102" to FlatBusLine("URBANO", "102", "2B - Norte")
        )
        val records = listOf(
            // Opposite sides of same line (~10m apart, distinct codes)
            BusStopRecord("101", "p10-ida", "Belgrano 500", -24.78500, -65.41000),
            BusStopRecord("101", "p20-vta", "Belgrano 500", -24.78509, -65.41000),
            // Different line sharing the exact same Ida stop pole
            BusStopRecord("102", "p10-ida", "Belgrano 500", -24.78501, -65.41001)
        )

        val clustered = clusterCachedStops(records, catalog)
        assertEquals(2, clustered.size)

        val idaCluster = clustered.find { it.code == "p10-ida" }
        val vueltaCluster = clustered.find { it.code == "p20-vta" }
        assertNotNull(idaCluster)
        assertNotNull(vueltaCluster)
        assertEquals(listOf("101", "102"), idaCluster!!.lineCodes)
        assertEquals(listOf("1A", "2B"), idaCluster.lineNames)
        assertEquals("Ida", idaCluster.directionLabel)
        assertEquals("Vuelta", vueltaCluster!!.directionLabel)
    }

    @Test
    fun findNearbyLines_filtersTo400mExcludesCornerAndSortsClosestFirst() {
        // User at Plaza 9 de Julio, Salta
        val userLat = -24.7890
        val userLon = -65.4103

        val catalog = mapOf(
            "101" to FlatBusLine("URBANO", "101", "1A - San Carlos"),
            "102" to FlatBusLine("URBANO", "102", "2B - Castañares"),
            "103" to FlatBusLine("URBANO", "103", "3A - Ciudad del Milagro")
        )

        val stops = listOf(
            // Line 102: ~110m north (closest)
            BusStopRecord("102", "s1-ida", "España 600", userLat + 0.0010, userLon),
            // Line 101: two stops in radius (~220m and ~330m)
            BusStopRecord("101", "s2-vta", "Caseros 700", userLat - 0.0020, userLon),
            BusStopRecord("101", "s3-vta", "Zuviría 400", userLat - 0.0030, userLon),
            // Line 103: corner of 400m box (~350m N + ~350m E = ~495m straight line -> EXCLUDED!)
            BusStopRecord("103", "s4", "Esquina lejana", userLat + 0.00315, userLon + 0.00345)
        )

        val bounds = boundingBoxForRadius(userLat, userLon, 400.0)
        assertTrue(bounds.minLat < userLat && bounds.maxLat > userLat)
        assertTrue(bounds.minLon < userLon && bounds.maxLon > userLon)

        val repo = BusRepository(SaetaApiClient(), InMemoryStopsCache(stops))
        val matches = repo.findNearbyLines(userLat, userLon, catalog, radiusMeters = 400.0)

        assertEquals(2, matches.size)
        assertEquals("102", matches[0].lineId)
        assertEquals("2B", matches[0].line?.nombreCorto)
        assertEquals("Ida", matches[0].directionHint)
        assertEquals(1, matches[0].stopsCountInRadius)

        assertEquals("101", matches[1].lineId)
        assertEquals("1A", matches[1].line?.nombreCorto)
        assertEquals("Vuelta", matches[1].directionHint)
        assertEquals(2, matches[1].stopsCountInRadius)
        assertTrue(matches[0].distanceMeters < matches[1].distanceMeters)
    }

    @Test
    fun busLiveDetails_storesLineMetadataForBriefCard() {
        val details = BusLiveDetails(
            bus = BusPos(interno = "412"),
            distanceToUserStopMeters = 450.0,
            directionLabel = "Ida → Terminal",
            lineCode = "101",
            lineName = "1A",
            lineColorHex = "#E50806"
        )
        assertEquals("101", details.lineCode)
        assertEquals("1A", details.lineName)
        assertEquals("#E50806", details.lineColorHex)
        assertEquals("Ida → Terminal", details.directionLabel)
    }
}
