package com.nesktf.guemaps.data.repository

import com.nesktf.guemaps.data.local.BusCacheDataSource
import com.nesktf.guemaps.data.model.BusGroupNode
import com.nesktf.guemaps.data.model.BusNode
import com.nesktf.guemaps.data.model.BusPos
import com.nesktf.guemaps.data.model.BusStopRecord
import com.nesktf.guemaps.data.model.DEFAULT_NEARBY_RADIUS_METERS
import com.nesktf.guemaps.data.model.FlatBusLine
import com.nesktf.guemaps.data.model.NEARBY_STOPS_QUERY_LIMIT
import com.nesktf.guemaps.data.model.NearbyLineMatch
import com.nesktf.guemaps.data.model.TarifaItem
import com.nesktf.guemaps.data.model.boundingBoxForRadius
import com.nesktf.guemaps.data.model.findNearbyLines
import com.nesktf.guemaps.data.remote.SaetaApiClient
import com.nesktf.guemaps.data.remote.SaetaApiErrorParser
import com.nesktf.guemaps.data.remote.SaetaApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class BusGroupsResult(
    val rootGroup: BusGroupNode,
    val flatLines: List<FlatBusLine>,
    val isFromCache: Boolean
)

data class BusRouteResult(
    val nodes: List<BusNode>,
    val isFromCache: Boolean
)

class BusRepository(
    private val apiClient: SaetaApiClient,
    private val database: BusCacheDataSource,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val GROUPS_FRESHNESS_MS = 60_000L
        const val ROUTE_FRESHNESS_MS = 6L * 60L * 60L * 1000L // 6 hours
        const val ACTIVE_BUSES_DEDUP_MS = 1_000L
        const val MAX_CONSECUTIVE_SYNC_FAILURES = 3
    }

    private val groupsMutex = Mutex()
    private val routeMutexes = ConcurrentHashMap<String, Mutex>()
    private val activeBusesMutexes = ConcurrentHashMap<String, Mutex>()
    private val recentActiveBuses = ConcurrentHashMap<String, Pair<Long, List<BusPos>>>()

    private fun routeMutexFor(lineId: String): Mutex =
        routeMutexes.getOrPut(lineId) { Mutex() }

    private fun activeBusesMutexFor(lineId: String): Mutex =
        activeBusesMutexes.getOrPut(lineId) { Mutex() }

    suspend fun getBusGroups(forceNetwork: Boolean = false): Result<BusGroupsResult> = withContext(Dispatchers.IO) {
        groupsMutex.withLock {
            if (!forceNetwork) {
                val updatedAt = database.getCachedBusGroupsUpdatedAt()
                if (updatedAt != null && (clock() - updatedAt) < GROUPS_FRESHNESS_MS) {
                    val cached = database.getCachedBusGroups()
                    if (cached?.grupos != null) {
                        val flat = cached.grupos.flattenLines()
                        if (flat.isNotEmpty()) {
                            return@withLock Result.success(
                                BusGroupsResult(cached.grupos, flat, isFromCache = false)
                            )
                        }
                    }
                }
            }

            val networkResult = apiClient.fetchBusGroups()
            if (networkResult.isSuccess) {
                val response = networkResult.getOrThrow()
                if (response.grupos != null) {
                    database.saveBusGroups(response)
                    val flat = response.grupos.flattenLines()
                    return@withLock Result.success(
                        BusGroupsResult(response.grupos, flat, isFromCache = false)
                    )
                }
            }

            // Network or API failed or returned invalid response: fallback to local SQLite cache
            val cached = database.getCachedBusGroups()
            if (cached?.grupos != null) {
                val flat = cached.grupos.flattenLines()
                if (flat.isNotEmpty()) {
                    return@withLock Result.success(
                        BusGroupsResult(cached.grupos, flat, isFromCache = true)
                    )
                }
            }

            Result.failure(
                networkResult.exceptionOrNull()
                    ?: SaetaApiException.InvalidResponse("Error al cargar líneas")
            )
        }
    }

    suspend fun getBusRoute(lineId: String, forceNetwork: Boolean = false): Result<BusRouteResult> = withContext(Dispatchers.IO) {
        routeMutexFor(lineId).withLock {
            if (!forceNetwork) {
                val updatedAt = database.getCachedBusRouteUpdatedAt(lineId)
                if (updatedAt != null && (clock() - updatedAt) < ROUTE_FRESHNESS_MS) {
                    val cached = database.getCachedBusRoute(lineId)
                    if (cached?.nodos != null && cached.nodos.isNotEmpty()) {
                        return@withLock Result.success(
                            BusRouteResult(cached.nodos, isFromCache = false)
                        )
                    }
                }
            }

            val networkResult = apiClient.fetchBusRoute(lineId)
            if (networkResult.isSuccess) {
                val response = networkResult.getOrThrow()
                val nodes = response.nodos ?: emptyList()
                if (nodes.isNotEmpty()) {
                    database.saveBusRoute(lineId, response)
                }
                return@withLock Result.success(BusRouteResult(nodes, isFromCache = false))
            }

            // Fallback to cache if network/API failed
            val cached = database.getCachedBusRoute(lineId)
            if (cached?.nodos != null && cached.nodos.isNotEmpty()) {
                return@withLock Result.success(BusRouteResult(cached.nodos, isFromCache = true))
            }

            Result.failure(
                networkResult.exceptionOrNull()
                    ?: SaetaApiException.InvalidResponse("Error al cargar recorrido")
            )
        }
    }

    suspend fun getActiveBuses(lineId: String): Result<List<BusPos>> = withContext(Dispatchers.IO) {
        activeBusesMutexFor(lineId).withLock {
            val recent = recentActiveBuses[lineId]
            if (recent != null && (clock() - recent.first) < ACTIVE_BUSES_DEDUP_MS) {
                return@withLock Result.success(recent.second)
            }

            val networkResult = apiClient.fetchActiveBuses(lineId)
            networkResult.map { response ->
                val positions = response.posiciones ?: emptyList()
                recentActiveBuses[lineId] = clock() to positions
                positions
            }
        }
    }

    fun searchBusStops(query: String, limit: Int = 60): List<BusStopRecord> {
        return database.searchBusStops(query, limit)
    }

    fun getBusStopsInBounds(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        limit: Int = 350
    ): List<BusStopRecord> {
        return database.getBusStopsInBounds(minLat, maxLat, minLon, maxLon, limit)
    }

    fun findNearbyLines(
        userLat: Double,
        userLon: Double,
        lineCatalog: Map<String, FlatBusLine>,
        radiusMeters: Double = DEFAULT_NEARBY_RADIUS_METERS
    ): List<NearbyLineMatch> {
        val bounds = boundingBoxForRadius(userLat, userLon, radiusMeters)
        val candidates = database.getBusStopsInBounds(
            minLat = bounds.minLat,
            maxLat = bounds.maxLat,
            minLon = bounds.minLon,
            maxLon = bounds.maxLon,
            limit = NEARBY_STOPS_QUERY_LIMIT
        )
        return com.nesktf.guemaps.data.model.findNearbyLines(
            userLat = userLat,
            userLon = userLon,
            candidateStops = candidates,
            lineCatalog = lineCatalog,
            radiusMeters = radiusMeters
        )
    }

    fun getCachedFlatLines(): List<FlatBusLine> {
        return database.getCachedBusGroups()?.grupos?.flattenLines() ?: emptyList()
    }

    fun getCachedRoutesCount(): Int = database.getCachedRoutesCount()

    fun getCachedStopsCount(): Int = database.getCachedStopsCount()

    fun getAllCachedRouteLineIds(): Set<String> = database.getAllCachedRouteLineIds()

    /**
     * Downloads and stores routes and stops for all lines that are not yet cached.
     * Invokes onProgress(currentCached, totalLines) after each line is processed.
     * Aborts early if repeated connectivity or service failures occur.
     */
    suspend fun syncAllBusRoutes(
        lines: List<FlatBusLine>,
        onProgress: (current: Int, total: Int) -> Unit
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val cachedLineIds = database.getAllCachedRouteLineIds()
            val toSync = lines.filter { it.codLinea !in cachedLineIds }
            val total = lines.size
            var currentCount = cachedLineIds.size
            onProgress(currentCount, total)

            if (toSync.isEmpty()) {
                return@withContext Result.success(0)
            }

            var newRoutesSynced = 0
            val consecutiveFailures = AtomicInteger(0)
            val lastAbortError = AtomicReference<Throwable?>(null)
            val semaphore = Semaphore(3)

            val jobs = toSync.map { line ->
                async {
                    semaphore.withPermit {
                        currentCoroutineContext().ensureActive()
                        if (consecutiveFailures.get() >= MAX_CONSECUTIVE_SYNC_FAILURES) {
                            return@withPermit
                        }

                        try {
                            val net = routeMutexFor(line.codLinea).withLock {
                                apiClient.fetchBusRoute(line.codLinea)
                            }
                            if (net.isSuccess) {
                                consecutiveFailures.set(0)
                                val resp = net.getOrThrow()
                                if (resp.nodos != null && resp.nodos.isNotEmpty()) {
                                    database.saveBusRoute(line.codLinea, resp)
                                    synchronized(this@BusRepository) {
                                        newRoutesSynced++
                                    }
                                }
                            } else {
                                val err = net.exceptionOrNull()
                                if (err != null && (SaetaApiErrorParser.isConnectivityFailure(err) || err is SaetaApiException.ServiceError)) {
                                    consecutiveFailures.incrementAndGet()
                                    lastAbortError.set(err)
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (SaetaApiErrorParser.isConnectivityFailure(e)) {
                                consecutiveFailures.incrementAndGet()
                                lastAbortError.set(e)
                            }
                        } finally {
                            synchronized(this@BusRepository) {
                                currentCount++
                                onProgress(currentCount, total)
                            }
                            delay(50L) // Polite pacing to server
                        }
                    }
                }
            }
            jobs.awaitAll()

            val abortErr = lastAbortError.get()
            if (consecutiveFailures.get() >= MAX_CONSECUTIVE_SYNC_FAILURES && abortErr != null) {
                Result.failure(abortErr)
            } else {
                Result.success(newRoutesSynced)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(SaetaApiErrorParser.classifyThrowable(e))
        }
    }

    suspend fun getTarifas(forceNetwork: Boolean = false): Result<List<TarifaItem>> = withContext(Dispatchers.IO) {
        val networkResult = apiClient.fetchConfig()
        if (networkResult.isSuccess) {
            val response = networkResult.getOrThrow()
            val tarifas = response.extractTarifas()
            if (tarifas.isNotEmpty()) {
                database.saveTarifas(tarifas)
                return@withContext Result.success(tarifas)
            }
        }

        val cached = database.getCachedTarifas()
        if (cached != null && cached.isNotEmpty()) {
            return@withContext Result.success(cached)
        }

        Result.failure(
            networkResult.exceptionOrNull()
                ?: SaetaApiException.InvalidResponse("Error al cargar tarifas")
        )
    }
}

