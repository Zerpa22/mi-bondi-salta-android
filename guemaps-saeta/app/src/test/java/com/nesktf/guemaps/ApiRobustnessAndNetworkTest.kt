package com.nesktf.guemaps

import com.google.gson.JsonSyntaxException
import com.nesktf.guemaps.data.local.BusCacheDataSource
import com.nesktf.guemaps.data.model.BusGroupsResponse
import com.nesktf.guemaps.data.model.BusNode
import com.nesktf.guemaps.data.model.BusRouteResponse
import com.nesktf.guemaps.data.model.BusStopRecord
import com.nesktf.guemaps.data.model.FlatBusLine
import com.nesktf.guemaps.data.model.TarifaItem
import com.nesktf.guemaps.data.remote.PollingBackoffPolicy
import com.nesktf.guemaps.data.remote.SaetaApiClient
import com.nesktf.guemaps.data.remote.SaetaApiErrorParser
import com.nesktf.guemaps.data.remote.SaetaApiException
import com.nesktf.guemaps.data.repository.BusRepository
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger

class ApiRobustnessAndNetworkTest {

    private fun fakeClient(handler: (okhttp3.Request) -> Response): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain -> handler(chain.request()) })
            .build()
    }

    private fun jsonResponse(request: okhttp3.Request, code: Int, json: String): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(json.toResponseBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }

    private class FakeBusCacheDataSource : BusCacheDataSource {
        private var cachedGroups: BusGroupsResponse? = null
        private var cachedGroupsUpdatedAt: Long? = null
        private val cachedRoutes = mutableMapOf<String, BusRouteResponse>()
        private val cachedRouteTimestamps = mutableMapOf<String, Long>()
        private val cachedStops = mutableListOf<BusStopRecord>()
        private var cachedTarifas: List<TarifaItem>? = null
        var nowProvider: () -> Long = { System.currentTimeMillis() }

        override fun saveBusGroups(response: BusGroupsResponse) {
            cachedGroups = response
            cachedGroupsUpdatedAt = nowProvider()
        }

        override fun getCachedBusGroups(): BusGroupsResponse? = cachedGroups

        override fun getCachedBusGroupsUpdatedAt(): Long? = cachedGroupsUpdatedAt

        override fun saveBusRoute(lineId: String, routeResponse: BusRouteResponse) {
            cachedRoutes[lineId] = routeResponse
            cachedRouteTimestamps[lineId] = nowProvider()
            cachedStops.removeAll { it.lineId == lineId }
            routeResponse.nodos?.filter { it.parada }?.forEach { node ->
                cachedStops.add(
                    BusStopRecord(
                        lineId = lineId,
                        stopCode = node.codigoParada ?: "",
                        stopName = node.cleanDescripcionParada,
                        latitude = node.latitud,
                        longitude = node.longitud
                    )
                )
            }
        }

        override fun getCachedBusRoute(lineId: String): BusRouteResponse? = cachedRoutes[lineId]

        override fun getCachedBusRouteUpdatedAt(lineId: String): Long? = cachedRouteTimestamps[lineId]

        override fun searchBusStops(query: String, limit: Int): List<BusStopRecord> = emptyList()

        override fun getBusStopsInBounds(
            minLat: Double,
            maxLat: Double,
            minLon: Double,
            maxLon: Double,
            limit: Int
        ): List<BusStopRecord> {
            return cachedStops.filter {
                it.latitude in minOf(minLat, maxLat)..maxOf(minLat, maxLat) &&
                    it.longitude in minOf(minLon, maxLon)..maxOf(minLon, maxLon)
            }.take(limit)
        }

        override fun getAllCachedRouteLineIds(): Set<String> = cachedRoutes.keys.toSet()

        override fun getCachedRoutesCount(): Int = cachedRoutes.size

        override fun getCachedStopsCount(): Int =
            cachedRoutes.values.sumOf { resp -> resp.nodos?.count { it.parada } ?: 0 }

        override fun saveTarifas(tarifas: List<TarifaItem>) {
            cachedTarifas = tarifas
        }

        override fun getCachedTarifas(): List<TarifaItem>? = cachedTarifas
    }

    // ---- 1. Error parsing and classification ----

    @Test
    fun parseServiceError_mapsKnownAndUnknownCodes() {
        assertNull(SaetaApiErrorParser.parseServiceError(0))

        val err98 = SaetaApiErrorParser.parseServiceError(98)
        assertNotNull(err98)
        assertEquals(98, err98!!.errorCode)
        assertTrue(err98.message.contains("suspendida", ignoreCase = true))

        val err99 = SaetaApiErrorParser.parseServiceError(99)
        assertNotNull(err99)
        assertEquals(99, err99!!.errorCode)
        assertTrue(err99.message.contains("expirada", ignoreCase = true))

        val err100 = SaetaApiErrorParser.parseServiceError(100)
        assertNotNull(err100)
        assertEquals(100, err100!!.errorCode)

        val errOther = SaetaApiErrorParser.parseServiceError(42)
        assertNotNull(errOther)
        assertEquals(42, errOther!!.errorCode)
        assertTrue(errOther.message.contains("42"))
    }

    @Test
    fun classifyThrowable_distinguishesNetworkTimeoutAndJsonErrors() {
        assertTrue(SaetaApiErrorParser.classifyThrowable(SocketTimeoutException("timeout")) is SaetaApiException.Timeout)
        assertTrue(SaetaApiErrorParser.classifyThrowable(UnknownHostException("dns")) is SaetaApiException.NoConnection)
        assertTrue(SaetaApiErrorParser.classifyThrowable(ConnectException("refused")) is SaetaApiException.NoConnection)
        assertTrue(SaetaApiErrorParser.classifyThrowable(JsonSyntaxException("bad json")) is SaetaApiException.InvalidResponse)

        assertTrue(SaetaApiErrorParser.isConnectivityFailure(SocketTimeoutException()))
        assertTrue(SaetaApiErrorParser.isConnectivityFailure(UnknownHostException()))
        assertTrue(SaetaApiErrorParser.isConnectivityFailure(SaetaApiException.HttpError(503)))
        assertFalse(SaetaApiErrorParser.isConnectivityFailure(SaetaApiException.HttpError(404)))
        assertFalse(SaetaApiErrorParser.isConnectivityFailure(SaetaApiException.InvalidResponse()))
    }

    // ---- 2. SaetaApiClient responses and error differentiation ----

    @Test
    fun fetchActiveBuses_distinguishesEmptySuccessFromApiServiceError() = runBlocking {
        val emptySuccessClient = SaetaApiClient(
            client = fakeClient { req ->
                jsonResponse(req, 200, """{"error": 0, "posiciones": []}""")
            },
            baseUrl = "https://test.local"
        )
        val okRes = emptySuccessClient.fetchActiveBuses("101")
        assertTrue(okRes.isSuccess)
        assertEquals(0, okRes.getOrThrow().posiciones?.size)

        val error98Client = SaetaApiClient(
            client = fakeClient { req ->
                jsonResponse(req, 200, """{"error": 98, "posiciones": []}""")
            },
            baseUrl = "https://test.local"
        )
        val errRes = error98Client.fetchActiveBuses("101")
        assertTrue(errRes.isFailure)
        val ex = errRes.exceptionOrNull()
        assertTrue(ex is SaetaApiException.ServiceError)
        assertEquals(98, (ex as SaetaApiException.ServiceError).errorCode)
    }

    @Test
    fun fetchBusGroupsAndRoute_failOnHttpErrorsAndMalformedJson() = runBlocking {
        val http500Client = SaetaApiClient(
            client = fakeClient { req -> jsonResponse(req, 500, "Server error") },
            baseUrl = "https://test.local"
        )
        val groupsErr = http500Client.fetchBusGroups()
        assertTrue(groupsErr.isFailure)
        assertTrue(groupsErr.exceptionOrNull() is SaetaApiException.HttpError)
        assertEquals(500, (groupsErr.exceptionOrNull() as SaetaApiException.HttpError).code)

        val htmlBodyClient = SaetaApiClient(
            client = fakeClient { req -> jsonResponse(req, 200, "<html>Portal cautivo</html>") },
            baseUrl = "https://test.local"
        )
        val routeErr = htmlBodyClient.fetchBusRoute("101")
        assertTrue(routeErr.isFailure)
        assertTrue(routeErr.exceptionOrNull() is SaetaApiException.InvalidResponse)

        val timeoutClient = SaetaApiClient(
            client = fakeClient { throw SocketTimeoutException("read timed out") },
            baseUrl = "https://test.local"
        )
        val configErr = timeoutClient.fetchConfig()
        assertTrue(configErr.isFailure)
        assertTrue(configErr.exceptionOrNull() is SaetaApiException.Timeout)
    }

    @Test
    fun checkCardBalance_preservesCaptchaAndCardErrorCodes() = runBlocking {
        val saldoClient = SaetaApiClient(
            client = fakeClient { req ->
                jsonResponse(req, 200, """{"error": 1}""")
            },
            baseUrl = "https://test.local"
        )
        val res = saldoClient.checkCardBalance("123456", "ABCD")
        assertTrue(res.isSuccess)
        assertEquals(1, res.getOrThrow().error)
        assertEquals("Código captcha incorrecto o vencido", res.getOrThrow().getErrorMessage())
    }

    // ---- 3. BusRepository caching, deduplication, and early abort ----

    @Test
    fun repositoryGetActiveBuses_propagatesApiErrorAndDeduplicatesRapidCalls() = runBlocking {
        var nowMs = 10_000L
        val calls = AtomicInteger(0)
        val client = SaetaApiClient(
            client = fakeClient { req ->
                calls.incrementAndGet()
                jsonResponse(
                    req,
                    200,
                    """{"error": 0, "posiciones": [{"interno": "55", "latitud": -24.78, "longitud": -65.41, "orientacion": 90.0}]}"""
                )
            },
            baseUrl = "https://test.local"
        )
        val repo = BusRepository(client, FakeBusCacheDataSource(), clock = { nowMs })

        val first = repo.getActiveBuses("101")
        assertTrue(first.isSuccess)
        assertEquals(1, first.getOrThrow().size)
        assertEquals(1, calls.get())

        // Within 1s dedup window -> no extra HTTP call
        nowMs += 400L
        val second = repo.getActiveBuses("101")
        assertTrue(second.isSuccess)
        assertEquals(1, calls.get())

        // Past dedup window -> executes fresh HTTP call
        nowMs += 1_000L
        val third = repo.getActiveBuses("101")
        assertTrue(third.isSuccess)
        assertEquals(2, calls.get())
    }

    @Test
    fun repositoryGetBusRoute_usesFreshCacheUnlessForceNetwork() = runBlocking {
        var nowMs = 50_000L
        val calls = AtomicInteger(0)
        val cache = FakeBusCacheDataSource().apply { nowProvider = { nowMs } }
        val client = SaetaApiClient(
            client = fakeClient { req ->
                calls.incrementAndGet()
                jsonResponse(
                    req,
                    200,
                    """{"error": 0, "nodos": [{"latitud": -24.78, "longitud": -65.41, "parada": true, "codigoParada": "P1", "descripcionParada": "Centro"}]}"""
                )
            },
            baseUrl = "https://test.local"
        )
        val repo = BusRepository(client, cache, clock = { nowMs })

        // Initial fetch hits network
        val r1 = repo.getBusRoute("101", forceNetwork = false)
        assertTrue(r1.isSuccess)
        assertFalse(r1.getOrThrow().isFromCache)
        assertEquals(1, calls.get())

        // Subsequent call without forceNetwork uses fresh cache without hitting network
        nowMs += 5_000L
        val r2 = repo.getBusRoute("101", forceNetwork = false)
        assertTrue(r2.isSuccess)
        assertFalse(r2.getOrThrow().isFromCache)
        assertEquals(1, calls.get())

        // forceNetwork = true hits network
        val r3 = repo.getBusRoute("101", forceNetwork = true)
        assertTrue(r3.isSuccess)
        assertEquals(2, calls.get())
    }

    @Test
    fun repositoryGetBusRoute_fallsBackToCacheOnServiceError() = runBlocking {
        var failNext = false
        val cache = FakeBusCacheDataSource()
        cache.saveBusRoute(
            "101",
            BusRouteResponse(
                error = 0,
                nodos = listOf(BusNode(latitud = -24.78, longitud = -65.41, parada = true, codigoParada = "P1"))
            )
        )
        val client = SaetaApiClient(
            client = fakeClient { req ->
                if (failNext) {
                    jsonResponse(req, 200, """{"error": 98, "nodos": []}""")
                } else {
                    jsonResponse(req, 200, """{"error": 0, "nodos": []}""")
                }
            },
            baseUrl = "https://test.local"
        )
        val repo = BusRepository(client, cache)

        failNext = true
        val res = repo.getBusRoute("101", forceNetwork = true)
        assertTrue(res.isSuccess)
        assertTrue(res.getOrThrow().isFromCache)
        assertEquals(1, res.getOrThrow().nodes.size)
    }

    @Test
    fun repositorySyncAllBusRoutes_abortsEarlyOnConsecutiveNetworkErrors() = runBlocking {
        val calls = AtomicInteger(0)
        val client = SaetaApiClient(
            client = fakeClient {
                calls.incrementAndGet()
                throw UnknownHostException("offline")
            },
            baseUrl = "https://test.local"
        )
        val repo = BusRepository(client, FakeBusCacheDataSource())
        val lines = (1..20).map { i -> FlatBusLine("URBANO", "10$i", "Linea $i") }

        val res = repo.syncAllBusRoutes(lines) { _, _ -> }
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is SaetaApiException.NoConnection)
        // Should stop well before attempting all 20 lines
        assertTrue("Expected early abort, got ${calls.get()} calls", calls.get() <= 6)
    }

    // ---- 4. PollingBackoffPolicy ----

    @Test
    fun pollingBackoffPolicy_scalesExponentiallyAndResetsOnSuccess() {
        val policy = PollingBackoffPolicy(
            baseIntervalMs = 10_000L,
            maxIntervalMs = 60_000L,
            minManualRefreshIntervalMs = 2_000L,
            minResumeFetchIntervalMs = 4_000L
        )

        assertEquals(10_000L, policy.nextDelayMs())
        assertEquals(20_000L, policy.recordFailure())
        assertEquals(40_000L, policy.recordFailure())
        assertEquals(60_000L, policy.recordFailure())
        assertEquals(60_000L, policy.recordFailure()) // capped at 60s
        assertEquals(4, policy.consecutiveFailures)

        policy.recordSuccess(nowMs = 100_000L)
        assertEquals(0, policy.consecutiveFailures)
        assertEquals(10_000L, policy.nextDelayMs())
    }

    @Test
    fun pollingBackoffPolicy_throttlesManualRefreshAndRapidResumes() {
        val policy = PollingBackoffPolicy(
            baseIntervalMs = 10_000L,
            maxIntervalMs = 60_000L,
            minManualRefreshIntervalMs = 2_000L,
            minResumeFetchIntervalMs = 4_000L
        )

        // Manual refresh throttling
        assertTrue(policy.canRunManualRefresh(nowMs = 1_000L))
        assertFalse(policy.canRunManualRefresh(nowMs = 2_500L)) // only 1.5s later
        assertTrue(policy.canRunManualRefresh(nowMs = 3_000L)) // 2.0s later

        // Resume fetch cooldown
        assertTrue(policy.shouldFetchOnResume(nowMs = 10_000L)) // no success recorded yet
        policy.recordSuccess(nowMs = 10_000L)
        assertFalse(policy.shouldFetchOnResume(nowMs = 12_000L)) // only 2s elapsed
        assertTrue(policy.shouldFetchOnResume(nowMs = 14_500L)) // > 4s elapsed

        // If failures exist, always allow resume fetch immediately
        policy.recordFailure()
        assertTrue(policy.shouldFetchOnResume(nowMs = 11_000L))
    }
}
