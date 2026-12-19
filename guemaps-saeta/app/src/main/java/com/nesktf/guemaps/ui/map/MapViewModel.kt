package com.nesktf.guemaps.ui.map

import android.app.Application
import android.content.Context
import android.location.Location
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nesktf.guemaps.GuemapsApplication
import com.nesktf.guemaps.R
import com.nesktf.guemaps.data.local.GuemapsDatabase
import com.nesktf.guemaps.data.model.ActiveLineData
import com.nesktf.guemaps.data.model.BusCategory
import com.nesktf.guemaps.data.model.BusGroupNode
import com.nesktf.guemaps.data.model.BusLiveDetails
import com.nesktf.guemaps.data.model.BusNode
import com.nesktf.guemaps.data.model.BusPos
import com.nesktf.guemaps.data.model.BusStopRecord
import com.nesktf.guemaps.data.model.DEFAULT_NEARBY_RADIUS_METERS
import com.nesktf.guemaps.data.model.FlatBusLine
import com.nesktf.guemaps.data.model.GeoBounds
import com.nesktf.guemaps.data.model.MapBusStop
import com.nesktf.guemaps.data.model.NearbyLineMatch
import com.nesktf.guemaps.data.model.boundingBoxForRadius
import com.nesktf.guemaps.data.model.clusterBusStops
import com.nesktf.guemaps.data.model.clusterCachedStops
import com.nesktf.guemaps.data.model.inferDirectionHintFromStopCode
import com.nesktf.guemaps.data.remote.PollingBackoffPolicy
import com.nesktf.guemaps.data.remote.SaetaApiClient
import com.nesktf.guemaps.data.remote.SaetaApiErrorParser
import com.nesktf.guemaps.data.repository.BusRepository
import com.nesktf.guemaps.estimation.RouteLeg
import com.nesktf.guemaps.util.LocationTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.nesktf.guemaps.data.local.MapPreferences
import com.nesktf.guemaps.data.model.calculateDistanceMeters
import com.nesktf.guemaps.data.model.computeBusLiveDetails
import com.nesktf.guemaps.estimation.ArrivalEstimator
import com.nesktf.guemaps.estimation.IndexedRoute

class MapViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        const val MAX_SELECTED_LINES = 5
        const val POLLING_INTERVAL_MS = PollingBackoffPolicy.DEFAULT_POLLING_INTERVAL_MS
        const val SPEED_BUFFER_SIZE = 16

        /**
         * Additional offset added to calculated bus arrival time in seconds (e.g. 120s = 2 minutes)
         * to compensate for real-world traffic, passenger boarding, and API delays.
         * Tweak this value as needed.
         */
        const val BUS_ARRIVAL_TIME_OFFSET_SECONDS = 120L
    }

    private val mapPreferences = MapPreferences(application)
    private val locationTracker = LocationTracker(application)
    private val repository: BusRepository
    private val pollingBackoffPolicy = PollingBackoffPolicy()
    private var busPollingJob: Job? = null
    private val busSpeedTracker = com.nesktf.guemaps.data.model.BusSpeedTracker(bufferSize = SPEED_BUFFER_SIZE)
    private val indexedRoutes = mutableMapOf<String, IndexedRoute>()
    private val lineArrivalEstimators = mutableMapOf<String, ArrivalEstimator>()
    private val connectivityManager = application.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var reconnectionJob: Job? = null
    private var groupsLoadJob: Job? = null
    private var availableStopsJob: Job? = null
    private var nearbyLinesJob: Job? = null

    @Volatile
    private var lastViewportBounds: GeoBounds? = boundingBoxForRadius(-24.7859, -65.4117, 1_500.0)

    @Volatile
    private var lastViewportZoom: Double = 15.0

    @Volatile
    private var isForegroundActive: Boolean = false

    @Volatile
    private var hasPendingConnectionRecovery: Boolean = false

    @Volatile
    private var lastKnownNetworkAvailable: Boolean = true

    private val _uiState = MutableStateFlow(MapUiState())
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    init {
        repository = (application as? GuemapsApplication)?.busRepository
            ?: BusRepository(SaetaApiClient(), GuemapsDatabase(application))

        val initialNetworkAvailable = isNetworkAvailable()
        lastKnownNetworkAvailable = initialNetworkAvailable
        _uiState.update { it.copy(isNetworkAvailable = initialNetworkAvailable) }

        // Setup network connectivity callback for offline/online handling
        setupNetworkCallback()

        // Restore saved selected lines on boot
        val savedLines = getSavedSelectedLines()
        if (savedLines.isNotEmpty()) {
            val cachedCatalog = repository.getCachedFlatLines().associateBy { it.codLinea.trim() }
            val enrichedSavedLines = if (cachedCatalog.isNotEmpty()) {
                savedLines.map { line ->
                    cachedCatalog[line.codLinea.trim()]?.let {
                        line.copy(groupPath = it.groupPath, descripcion = it.descripcion)
                    } ?: line
                }
            } else {
                savedLines
            }

            var colorIndex = 0
            val activeMap = mutableMapOf<String, ActiveLineData>()
            val palette = BUS_LINE_PALETTE.take(MAX_SELECTED_LINES)
            enrichedSavedLines.forEach { line ->
                val color = palette[colorIndex % palette.size]
                colorIndex++
                activeMap[line.codLinea] = ActiveLineData(
                    line = line,
                    colorHex = color,
                    isLoadingRoute = true
                )
            }
            _uiState.update {
                it.copy(
                    selectedLines = enrichedSavedLines,
                    activeLines = activeMap,
                    selectedLine = enrichedSavedLines.firstOrNull(),
                    isLoadingRoute = true,
                    shouldFitRouteBounds = true
                )
            }
            enrichedSavedLines.forEach { line ->
                loadRouteForLine(line.codLinea)
            }
        }

        loadBusGroups()
    }

    fun clearAllLines() {
        busPollingJob?.cancel()
        busPollingJob = null
        pollingBackoffPolicy.reset()
        indexedRoutes.clear()
        lineArrivalEstimators.clear()
        busSpeedTracker.clear()
        saveSelectedLines(emptyList())
        _uiState.update {
            it.copy(
                selectedLines = emptyList(),
                activeLines = emptyMap(),
                selectedLine = null,
                routeNodes = emptyList(),
                activeBuses = emptyList(),
                busLiveDetails = emptyMap(),
                selectedBusInterno = null,
                hasBusUpdateError = false,
                busesErrorMessage = null,
                errorMessage = null,
                isLoadingRoute = false,
                isLoadingBuses = false
            )
        }
        refreshAvailableStopsIfNeeded(immediate = true)
    }

    private fun assignNextColor(currentActiveLines: Map<String, ActiveLineData>): String {
        val usedColors = currentActiveLines.values.map { it.colorHex }.toSet()
        val palette = BUS_LINE_PALETTE.take(MAX_SELECTED_LINES)
        return palette.firstOrNull { it !in usedColors }
            ?: palette[currentActiveLines.size % palette.size]
    }

    private fun saveSelectedLines(lines: List<FlatBusLine>) {
        mapPreferences.saveSelectedLines(lines)
    }

    private fun getSavedSelectedLines(): List<FlatBusLine> {
        return mapPreferences.getSavedSelectedLines()
    }

    fun loadBusGroups(forceNetwork: Boolean = false) {
        if (groupsLoadJob?.isActive == true && !forceNetwork) return
        groupsLoadJob?.cancel()
        groupsLoadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingGroups = true, errorMessage = null) }
            val result = repository.getBusGroups(forceNetwork = forceNetwork)
            result.onSuccess { groupsResult ->
                val cats = groupsResult.rootGroup.extractCategories()

                val currentLineCodes = _uiState.value.selectedLines.map { it.codLinea }.toSet()
                val bootSubgroups = if (currentLineCodes.isNotEmpty()) {
                    cats.flatMap { cat ->
                        cat.subgroups.filter { sub -> sub.lines.any { currentLineCodes.contains(it.codLinea) } }
                            .map { "${cat.name}::${it.subgroupName}" }
                    }.toSet()
                } else {
                    emptySet()
                }

                _uiState.update { state ->
                    val filtered = filterLines(groupsResult.flatLines, state.searchQuery)
                    val catalogMap = groupsResult.flatLines.associateBy { it.codLinea.trim() }

                    val updatedSelectedLines = state.selectedLines.map { line ->
                        catalogMap[line.codLinea.trim()]?.let { matched ->
                            line.copy(groupPath = matched.groupPath, descripcion = matched.descripcion)
                        } ?: line
                    }

                    val updatedActiveLines = state.activeLines.mapValues { (code, activeData) ->
                        val matched = catalogMap[code.trim()]
                        if (matched != null) {
                            activeData.copy(
                                line = activeData.line.copy(
                                    groupPath = matched.groupPath,
                                    descripcion = matched.descripcion
                                )
                            )
                        } else {
                            activeData
                        }
                    }

                    state.copy(
                        isLoadingGroups = false,
                        busGroups = groupsResult.rootGroup,
                        categories = cats,
                        expandedSubgroups = if (state.expandedSubgroups.isEmpty()) bootSubgroups else state.expandedSubgroups,
                        flatLines = groupsResult.flatLines,
                        filteredLines = filtered,
                        selectedLines = updatedSelectedLines,
                        activeLines = updatedActiveLines,
                        isGroupsOffline = groupsResult.isFromCache,
                        errorMessage = null
                    )
                }
                triggerInitialRoutesSync(groupsResult.flatLines)
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isLoadingGroups = false,
                        errorMessage = SaetaApiErrorParser.formatUserMessage(error)
                    )
                }
            }
        }
    }

    fun toggleLineSelection(line: FlatBusLine) {
        val state = _uiState.value
        val isAlreadySelected = state.selectedLines.any { it.codLinea == line.codLinea }

        if (isAlreadySelected) {
            val updatedLines = state.selectedLines.filter { it.codLinea != line.codLinea }
            val updatedActiveMap = state.activeLines - line.codLinea
            saveSelectedLines(updatedLines)

            val allNodes = updatedActiveMap.values.flatMap { it.routeNodes }
            val allBuses = updatedActiveMap.values.flatMap { it.activeBuses }

            // If selected bus belonged to removed line, clear it
            val remainingInternos = allBuses.map { it.interno }.toSet()
            val updatedSelectedBus = state.selectedBusInterno?.takeIf { remainingInternos.contains(it) }

            indexedRoutes.remove(line.codLinea)
            lineArrivalEstimators.remove(line.codLinea)
            busSpeedTracker.pruneTrackersExcept(remainingInternos)

            // If selected reference stop belonged only to removed line, clear it
            val updatedRefStop = state.selectedReferenceStop?.let { refStop ->
                if (refStop.lineCodes.isEmpty() || refStop.lineCodes.any { lineCode -> updatedLines.any { it.codLinea == lineCode } }) {
                    refStop
                } else {
                    null
                }
            }

            _uiState.update {
                it.copy(
                    selectedLines = updatedLines,
                    activeLines = updatedActiveMap,
                    selectedLine = updatedLines.firstOrNull(),
                    routeNodes = allNodes,
                    activeBuses = allBuses,
                    selectedBusInterno = updatedSelectedBus,
                    selectedReferenceStop = updatedRefStop,
                    hasBusUpdateError = if (updatedLines.isEmpty()) false else it.hasBusUpdateError,
                    busesErrorMessage = if (updatedLines.isEmpty()) null else it.busesErrorMessage,
                    errorMessage = null
                )
            }
            // Auto-select nearest stop from remaining lines if ref stop was cleared and user location exists
            val userLoc = _uiState.value.userLocation
            if (_uiState.value.selectedReferenceStop == null && userLoc != null) {
                updateNearestReferenceStop(userLoc)
            }
            recalculateBusLiveDetails()
            if (updatedLines.isNotEmpty()) {
                restartActiveBusesPolling()
            } else {
                busPollingJob?.cancel()
                busPollingJob = null
                pollingBackoffPolicy.reset()
                refreshAvailableStopsIfNeeded(immediate = true)
            }
        } else {
            if (state.selectedLines.size >= MAX_SELECTED_LINES) {
                _uiState.update { it.copy(errorMessage = "Máximo $MAX_SELECTED_LINES líneas permitidas al mismo tiempo") }
                return
            }

            val assignedColor = assignNextColor(state.activeLines)
            val newLineData = ActiveLineData(
                line = line,
                colorHex = assignedColor,
                isLoadingRoute = true
            )
            val updatedLines = state.selectedLines + line
            val updatedActiveMap = state.activeLines + (line.codLinea to newLineData)
            saveSelectedLines(updatedLines)

            _uiState.update {
                it.copy(
                    selectedLines = updatedLines,
                    activeLines = updatedActiveMap,
                    selectedLine = updatedLines.firstOrNull(),
                    availableStops = emptyList(),
                    errorMessage = null,
                    shouldFitRouteBounds = true
                )
            }
            availableStopsJob?.cancel()
            availableStopsJob = null

            loadRouteForLine(line.codLinea)
            pollingBackoffPolicy.reset()
            restartActiveBusesPolling()
        }
    }

    fun selectLine(line: FlatBusLine) {
        toggleLineSelection(line)
    }

    fun removeLine(lineCode: String) {
        val line = _uiState.value.selectedLines.find { it.codLinea == lineCode }
        if (line != null) {
            toggleLineSelection(line)
        }
    }

    private fun loadRouteForLine(lineId: String, forceNetwork: Boolean = false) {
        viewModelScope.launch {
            val result = repository.getBusRoute(lineId, forceNetwork = forceNetwork)
            result.onSuccess { routeResult ->
                if (routeResult.nodes.isNotEmpty()) {
                    indexedRoutes[lineId] = IndexedRoute(routeResult.nodes)
                }
                _uiState.update { state ->
                    val lineData = state.activeLines[lineId]
                    val updatedLineData = lineData?.copy(
                        isLoadingRoute = false,
                        routeNodes = routeResult.nodes,
                        isRouteOffline = routeResult.isFromCache
                    )
                    val updatedMap = if (updatedLineData != null) {
                        state.activeLines + (lineId to updatedLineData)
                    } else state.activeLines

                    val allNodes = updatedMap.values.flatMap { it.routeNodes }
                    val allOffline = updatedMap.values.any { it.isRouteOffline }
                    val anyLoading = updatedMap.values.any { it.isLoadingRoute }

                    state.copy(
                        activeLines = updatedMap,
                        routeNodes = allNodes,
                        isRouteOffline = allOffline,
                        isLoadingRoute = anyLoading
                    )
                }
                val userLoc = _uiState.value.userLocation
                if (_uiState.value.selectedReferenceStop == null && userLoc != null) {
                    updateNearestReferenceStop(userLoc)
                }
                recalculateBusLiveDetails()
            }.onFailure { error ->
                _uiState.update { state ->
                    val lineData = state.activeLines[lineId]
                    val updatedLineData = lineData?.copy(isLoadingRoute = false)
                    val updatedMap = if (updatedLineData != null) {
                        state.activeLines + (lineId to updatedLineData)
                    } else state.activeLines
                    val anyLoading = updatedMap.values.any { it.isLoadingRoute }
                    state.copy(
                        activeLines = updatedMap,
                        isLoadingRoute = anyLoading,
                        errorMessage = SaetaApiErrorParser.formatUserMessage(error)
                    )
                }
            }
        }
    }

    fun isNetworkAvailable(): Boolean {
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun isOfflineMode(): Boolean {
        return _uiState.value.isGroupsOffline || _uiState.value.isRouteOffline || !isNetworkAvailable()
    }

    fun onMapStart() {
        val alreadyForeground = isForegroundActive
        isForegroundActive = true

        val netAvailable = isNetworkAvailable()
        lastKnownNetworkAvailable = netAvailable

        _uiState.update { state ->
            state.copy(
                isNetworkAvailable = netAvailable,
                hasBusUpdateError = if (!netAvailable && state.selectedLines.isNotEmpty()) true else state.hasBusUpdateError,
                busesErrorMessage = if (!netAvailable && state.selectedLines.isNotEmpty()) {
                    getApplication<Application>().getString(R.string.map_no_internet_buses)
                } else {
                    state.busesErrorMessage
                }
            )
        }

        if (isLocationPermissionGranted() && isLocationProviderEnabled()) {
            if (!locationTracker.isTracking()) {
                requestUserLocation()
            }
        }

        if (alreadyForeground) return

        if (netAvailable) {
            val state = _uiState.value
            val groupsMissingAndIdle = state.busGroups == null && groupsLoadJob?.isActive != true
            val needsRecovery = hasPendingConnectionRecovery ||
                state.isGroupsOffline ||
                state.isRouteOffline ||
                state.hasBusUpdateError ||
                groupsMissingAndIdle

            if (needsRecovery) {
                hasPendingConnectionRecovery = false
                viewModelScope.launch {
                    if (_uiState.value.busGroups == null && groupsLoadJob?.isActive != true) {
                        loadBusGroups(forceNetwork = true)
                    }
                    attemptReconnection(isManual = false)
                }
            } else {
                if (state.flatLines.isNotEmpty()) {
                    triggerInitialRoutesSync(state.flatLines)
                }
                if (state.selectedLines.isNotEmpty()) {
                    val fetchNow = pollingBackoffPolicy.shouldFetchOnResume()
                    restartActiveBusesPolling(fetchImmediately = fetchNow)
                }
            }
        } else {
            hasPendingConnectionRecovery = true
        }

        if (_uiState.value.selectedLines.isEmpty()) {
            refreshAvailableStopsIfNeeded(immediate = true)
        }
    }

    fun onMapStop() {
        if (!isForegroundActive && busPollingJob == null && syncJob == null && availableStopsJob == null && !locationTracker.isTracking()) {
            return
        }
        isForegroundActive = false
        busPollingJob?.cancel()
        busPollingJob = null
        reconnectionJob?.cancel()
        reconnectionJob = null
        syncJob?.cancel()
        syncJob = null
        availableStopsJob?.cancel()
        availableStopsJob = null
        stopLocationUpdates()
        _uiState.update {
            it.copy(
                isLoadingBuses = false,
                isSyncingStops = false,
                syncProgressText = null
            )
        }
    }

    private fun setupNetworkCallback() {
        try {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val wasDisconnected = !lastKnownNetworkAvailable
                    lastKnownNetworkAvailable = true
                    _uiState.update { it.copy(isNetworkAvailable = true) }

                    val currentState = _uiState.value
                    val shouldRecover = wasDisconnected ||
                        currentState.isGroupsOffline ||
                        currentState.isRouteOffline ||
                        currentState.hasBusUpdateError

                    if (!shouldRecover) return

                    if (!isForegroundActive) {
                        hasPendingConnectionRecovery = true
                        return
                    }

                    viewModelScope.launch {
                        attemptReconnection(isManual = false)
                    }
                }

                override fun onLost(network: Network) {
                    if (isNetworkAvailable()) return
                    lastKnownNetworkAvailable = false
                    hasPendingConnectionRecovery = true
                    busPollingJob?.cancel()
                    busPollingJob = null
                    syncJob?.cancel()
                    syncJob = null
                    _uiState.update { state ->
                        val noNetMsg = if (state.selectedLines.isNotEmpty()) {
                            getApplication<Application>().getString(R.string.map_no_internet_buses)
                        } else null
                        state.copy(
                            isNetworkAvailable = false,
                            isLoadingBuses = false,
                            isSyncingStops = false,
                            syncProgressText = null,
                            hasBusUpdateError = state.selectedLines.isNotEmpty(),
                            busesErrorMessage = noNetMsg
                        )
                    }
                }
            }
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (_: Exception) {}
    }

    suspend fun attemptReconnection(isManual: Boolean) {
        if (reconnectionJob?.isActive == true) return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            if (!isNetworkAvailable()) {
                _uiState.update { state ->
                    state.copy(
                        isNetworkAvailable = false,
                        isLoadingBuses = false,
                        hasBusUpdateError = state.selectedLines.isNotEmpty(),
                        busesErrorMessage = if (state.selectedLines.isNotEmpty()) {
                            getApplication<Application>().getString(R.string.map_no_internet_buses)
                        } else null
                    )
                }
                if (isManual) {
                    val msg = getApplication<Application>().getString(R.string.map_no_active_network)
                    showFeedbackMessage(msg)
                    showStopToast(msg)
                }
                return@launch
            }

            val wasOfflineOrErrored = _uiState.value.isGroupsOffline ||
                _uiState.value.isRouteOffline ||
                _uiState.value.hasBusUpdateError ||
                !_uiState.value.isNetworkAvailable

            _uiState.update { it.copy(isNetworkAvailable = true, isLoadingBuses = _uiState.value.selectedLines.isNotEmpty()) }

            if (_uiState.value.busGroups == null || _uiState.value.isGroupsOffline) {
                val groupsResult = repository.getBusGroups(forceNetwork = true)
                val groupsSuccess = groupsResult.isSuccess && !groupsResult.getOrThrow().isFromCache

                if (!groupsSuccess) {
                    val err = groupsResult.exceptionOrNull()
                    pollingBackoffPolicy.recordFailure()
                    _uiState.update { state ->
                        state.copy(
                            isLoadingBuses = false,
                            hasBusUpdateError = state.selectedLines.isNotEmpty(),
                            busesErrorMessage = if (state.selectedLines.isNotEmpty()) {
                                SaetaApiErrorParser.formatUserMessage(err)
                            } else null
                        )
                    }
                    if (isManual) {
                        val msg = SaetaApiErrorParser.formatUserMessage(err)
                        showFeedbackMessage(msg)
                        showStopToast(msg)
                    }
                    return@launch
                }

                val gRes = groupsResult.getOrThrow()
                val cats = gRes.rootGroup.extractCategories()

                _uiState.update { state ->
                    val filtered = filterLines(gRes.flatLines, state.searchQuery)
                    state.copy(
                        busGroups = gRes.rootGroup,
                        categories = cats,
                        flatLines = gRes.flatLines,
                        filteredLines = filtered,
                        isGroupsOffline = false
                    )
                }
            }

            // Re-fetch routes only for selected lines that fell back to offline cache or failed to load
            val currentLines = _uiState.value.selectedLines
            for (line in currentLines) {
                val existingData = _uiState.value.activeLines[line.codLinea]
                val needsRouteRefresh = existingData == null || existingData.isRouteOffline || existingData.routeNodes.isEmpty()
                if (!needsRouteRefresh) continue

                val routeRes = repository.getBusRoute(line.codLinea, forceNetwork = true)
                if (routeRes.isSuccess && !routeRes.getOrThrow().isFromCache) {
                    val nodes = routeRes.getOrThrow().nodes
                    if (nodes.isNotEmpty()) {
                        indexedRoutes[line.codLinea] = IndexedRoute(nodes)
                    }
                    _uiState.update { state ->
                        val lineData = state.activeLines[line.codLinea]
                        if (lineData != null) {
                            val updated = lineData.copy(routeNodes = nodes, isRouteOffline = false)
                            state.copy(activeLines = state.activeLines + (line.codLinea to updated))
                        } else state
                    }
                }
            }

            _uiState.update { state ->
                val allNodes = state.activeLines.values.flatMap { it.routeNodes }
                val anyRouteOffline = state.activeLines.values.any { it.isRouteOffline }
                state.copy(
                    routeNodes = if (allNodes.isNotEmpty()) allNodes else state.routeNodes,
                    isRouteOffline = anyRouteOffline,
                    isLoadingBuses = false,
                    hasBusUpdateError = false,
                    busesErrorMessage = null
                )
            }

            pollingBackoffPolicy.reset()
            hasPendingConnectionRecovery = false

            if (isManual || wasOfflineOrErrored) {
                val netFoundMsg = getApplication<Application>().getString(R.string.map_network_found)
                showFeedbackMessage(netFoundMsg)
                showStopToast(netFoundMsg)
            }

            if (isForegroundActive) {
                val flatLines = _uiState.value.flatLines
                if (flatLines.isNotEmpty()) {
                    triggerInitialRoutesSync(flatLines)
                }
                if (_uiState.value.selectedLines.isNotEmpty()) {
                    restartActiveBusesPolling(fetchImmediately = true)
                }
            }
        }
        reconnectionJob = job
        job.start()
        job.join()
    }

    private fun restartActiveBusesPolling(fetchImmediately: Boolean = true) {
        busPollingJob?.cancel()
        busPollingJob = null

        if (!isForegroundActive) return
        val lines = _uiState.value.selectedLines
        if (lines.isEmpty()) return

        if (!isNetworkAvailable()) {
            lastKnownNetworkAvailable = false
            _uiState.update {
                it.copy(
                    isNetworkAvailable = false,
                    isLoadingBuses = false,
                    hasBusUpdateError = true,
                    busesErrorMessage = getApplication<Application>().getString(R.string.map_no_internet_buses)
                )
            }
            return
        }

        busPollingJob = viewModelScope.launch {
            if (!fetchImmediately) {
                delay(pollingBackoffPolicy.nextDelayMs())
            }
            while (isActive && isForegroundActive) {
                if (!isNetworkAvailable()) {
                    lastKnownNetworkAvailable = false
                    _uiState.update {
                        it.copy(
                            isNetworkAvailable = false,
                            isLoadingBuses = false,
                            hasBusUpdateError = true,
                            busesErrorMessage = getApplication<Application>().getString(R.string.map_no_internet_buses)
                        )
                    }
                    break
                }
                fetchActiveBusesForAllLines()
                delay(pollingBackoffPolicy.nextDelayMs())
            }
        }
    }

    fun refreshActiveBuses() {
        if (_uiState.value.selectedLines.isEmpty()) return
        if (_uiState.value.isLoadingBuses) return
        if (!pollingBackoffPolicy.canRunManualRefresh()) return

        if (!isNetworkAvailable() || _uiState.value.isGroupsOffline || _uiState.value.isRouteOffline) {
            viewModelScope.launch {
                attemptReconnection(isManual = true)
            }
        } else {
            pollingBackoffPolicy.reset()
            restartActiveBusesPolling(fetchImmediately = true)
        }
    }

    private suspend fun fetchActiveBusesForAllLines() {
        val currentLines = _uiState.value.selectedLines
        if (currentLines.isEmpty()) return

        if (!isNetworkAvailable()) {
            lastKnownNetworkAvailable = false
            _uiState.update {
                it.copy(
                    isNetworkAvailable = false,
                    isLoadingBuses = false,
                    hasBusUpdateError = true,
                    busesErrorMessage = getApplication<Application>().getString(R.string.map_no_internet_buses)
                )
            }
            return
        }

        _uiState.update { it.copy(isLoadingBuses = true) }

        val results = try {
            coroutineScope {
                currentLines.map { line ->
                    async {
                        val res = runCatching { repository.getActiveBuses(line.codLinea) }
                            .getOrElse { e ->
                                if (e is CancellationException) throw e
                                Result.failure(e)
                            }
                        line.codLinea to res
                    }
                }.awaitAll()
            }
        } catch (e: CancellationException) {
            _uiState.update { it.copy(isLoadingBuses = false) }
            throw e
        } catch (e: Exception) {
            emptyList()
        }

        if (results.isEmpty()) {
            _uiState.update { it.copy(isLoadingBuses = false) }
            return
        }

        val successCount = results.count { it.second.isSuccess }
        val failures = results.mapNotNull { it.second.exceptionOrNull() }

        if (successCount > 0) {
            pollingBackoffPolicy.recordSuccess()
        } else {
            pollingBackoffPolicy.recordFailure()
        }

        val netStillAvailable = isNetworkAvailable()
        lastKnownNetworkAvailable = netStillAvailable
        if (!netStillAvailable) {
            hasPendingConnectionRecovery = true
        }

        _uiState.update { state ->
            var updatedMap = state.activeLines
            results.forEach { (lineId, res) ->
                val lineData = updatedMap[lineId]
                if (lineData != null && res.isSuccess) {
                    val buses = res.getOrDefault(emptyList())
                    updatedMap = updatedMap + (lineId to lineData.copy(activeBuses = buses))
                }
            }

            val allBuses = updatedMap.values.flatMap { it.activeBuses }
            val liveDetails = computeLiveDetails(updatedMap)

            val errorMsg: String? = when {
                successCount == results.size -> null
                !netStillAvailable -> getApplication<Application>().getString(R.string.map_no_internet_buses)
                successCount == 0 -> SaetaApiErrorParser.formatUserMessage(failures.firstOrNull())
                allBuses.isEmpty() -> SaetaApiErrorParser.formatUserMessage(failures.firstOrNull())
                else -> getApplication<Application>().getString(R.string.map_buses_partial_error, allBuses.size)
            }

            state.copy(
                isLoadingBuses = false,
                isNetworkAvailable = netStillAvailable,
                activeLines = updatedMap,
                activeBuses = allBuses,
                busLiveDetails = liveDetails,
                hasBusUpdateError = errorMsg != null,
                busesErrorMessage = errorMsg
            )
        }
    }

    private fun computeLiveDetails(
        activeLinesMap: Map<String, ActiveLineData> = _uiState.value.activeLines,
        now: Long = System.currentTimeMillis()
    ): Map<String, BusLiveDetails> {
        if (activeLinesMap.isEmpty()) return emptyMap()
        val combined = mutableMapOf<String, BusLiveDetails>()
        val allInternos = mutableSetOf<String>()

        for ((lineId, lineData) in activeLinesMap) {
            if (lineData.activeBuses.isEmpty()) continue
            lineData.activeBuses.forEach { allInternos.add(it.interno) }

            val route = indexedRoutes[lineId]?.takeIf { it.nodes === lineData.routeNodes }
                ?: IndexedRoute(lineData.routeNodes).also { indexedRoutes[lineId] = it }
            val estimator = lineArrivalEstimators.getOrPut(lineId) {
                ArrivalEstimator(maxArrivalBufferSeconds = BUS_ARRIVAL_TIME_OFFSET_SECONDS)
            }

            val lineDetails = computeBusLiveDetails(
                buses = lineData.activeBuses,
                allNodes = lineData.routeNodes,
                speedTracker = busSpeedTracker,
                userLocation = _uiState.value.userLocation,
                selectedReferenceStop = _uiState.value.selectedReferenceStop,
                now = now,
                arrivalTimeOffsetSeconds = BUS_ARRIVAL_TIME_OFFSET_SECONDS,
                indexedRoute = route,
                arrivalEstimator = estimator,
                pruneSpeedTracker = false
            )
            lineDetails.forEach { (interno, detail) ->
                combined[interno] = detail.copy(
                    lineCode = lineData.line.codLinea,
                    lineName = lineData.line.nombreCorto,
                    lineColorHex = lineData.colorHex
                )
            }
        }

        busSpeedTracker.pruneTrackersExcept(allInternos)
        return combined
    }

    private fun recalculateBusLiveDetails() {
        val current = _uiState.value.activeBuses
        if (current.isNotEmpty()) {
            val details = computeLiveDetails(_uiState.value.activeLines)
            _uiState.update { it.copy(busLiveDetails = details) }
        }
    }

    private fun updateNearestReferenceStop(userLoc: Location) {
        val activeLinesList = _uiState.value.activeLines.values.toList()
        val allStops = clusterBusStops(activeLinesList, _uiState.value.routeNodes)
        if (allStops.isEmpty()) return

        val nearest = allStops.minByOrNull { stop ->
            val dLat = (userLoc.latitude - stop.latitude) * 111000.0
            val dLon = (userLoc.longitude - stop.longitude) * 100700.0
            dLat * dLat + dLon * dLon
        }
        if (nearest != null) {
            _uiState.update { it.copy(selectedReferenceStop = nearest) }
        }
    }

    fun selectNearestStopToUser() {
        val userLoc = _uiState.value.userLocation ?: return
        val activeLinesList = _uiState.value.activeLines.values.toList()
        if (activeLinesList.isNotEmpty()) {
            val allStops = clusterBusStops(activeLinesList, _uiState.value.routeNodes)
            selectNearestFromStopList(userLoc, allStops)
            return
        }

        // No active lines selected: fall back to locally cached stops near user location
        viewModelScope.launch {
            val cachedStops = withContext(Dispatchers.IO) {
                val bounds = boundingBoxForRadius(userLoc.latitude, userLoc.longitude, 800.0)
                val records = repository.getBusStopsInBounds(
                    minLat = bounds.minLat,
                    maxLat = bounds.maxLat,
                    minLon = bounds.minLon,
                    maxLon = bounds.maxLon,
                    limit = 400
                )
                val catalog = (_uiState.value.flatLines.ifEmpty { repository.getCachedFlatLines() })
                    .associateBy { it.codLinea.trim() }
                clusterCachedStops(records, catalog)
            }
            val candidates = cachedStops.ifEmpty { _uiState.value.availableStops }
            selectNearestFromStopList(userLoc, candidates)
        }
    }

    private fun selectNearestFromStopList(userLoc: Location, allStops: List<MapBusStop>) {
        if (allStops.isEmpty()) {
            showStopToast("No hay paradas disponibles")
            return
        }

        val nearest = allStops.minByOrNull { stop ->
            val dLat = (userLoc.latitude - stop.latitude) * 111000.0
            val dLon = (userLoc.longitude - stop.longitude) * 100700.0
            dLat * dLat + dLon * dLon
        }
        if (nearest != null) {
            selectReferenceStop(nearest)
            showStopToast(formatStopToast(nearest))
        }
    }

    fun formatStopToast(stop: MapBusStop): String {
        val stopName = stop.name.takeIf { it.isNotBlank() } ?: "Parada de colectivo"
        val dirLine = stop.directionLabel?.takeIf { it.isNotBlank() }
        val linesText = if (stop.lineNames.isNotEmpty()) {
            if (stop.lineNames.size == 1) "Línea ${stop.lineNames.first()}"
            else "Líneas: ${stop.lineNames.joinToString(", ")}"
        } else null
        return listOfNotNull(stopName, dirLine, linesText).joinToString("\n")
    }

    fun isLocationPermissionGranted(): Boolean = locationTracker.isPermissionGranted()

    fun isLocationProviderEnabled(): Boolean = locationTracker.isProviderEnabled()

    fun requestUserLocation(onLocationReady: ((Location) -> Unit)? = null) {
        if (onLocationReady == null && locationTracker.isTracking()) return
        locationTracker.requestLocationUpdates(
            onLocationChanged = { loc ->
                setUserLocationInternal(loc)
                onLocationReady?.invoke(loc)
            },
            onLocatingChanged = { isLocating ->
                _uiState.update { it.copy(isLocatingUser = isLocating) }
            }
        )
    }

    private fun stopLocationUpdates() {
        locationTracker.stopLocationUpdates { isLocating ->
            _uiState.update { it.copy(isLocatingUser = isLocating) }
        }
    }

    fun updateMapCamera(lat: Double, lon: Double, zoom: Double) {
        _uiState.update { it.copy(cameraState = MapCameraState(lat, lon, zoom)) }
    }

    fun onRouteBoundsFitted() {
        _uiState.update { it.copy(shouldFitRouteBounds = false) }
    }

    private fun setUserLocationInternal(location: Location) {
        _uiState.update { it.copy(userLocation = location) }
        if (_uiState.value.selectedReferenceStop == null) {
            updateNearestReferenceStop(location)
        }
        recalculateBusLiveDetails()
    }

    fun isBusServingStop(interno: String, stop: MapBusStop): Boolean {
        val lineData = _uiState.value.activeLines.values.find { ld ->
            ld.activeBuses.any { it.interno == interno }
        } ?: return false

        if (stop.lineCodes.contains(lineData.line.codLinea)) return true

        return lineData.routeNodes.any { node ->
            node.parada && (
                (node.codigoParada != null && stop.code != null && node.codigoParada.equals(stop.code, ignoreCase = true)) ||
                calculateDistanceMeters(node.latitud, node.longitud, stop.latitude, stop.longitude) <= 25.0
            )
        }
    }

    fun selectBusForFloatingCard(interno: String) {
        val currentStop = _uiState.value.selectedReferenceStop
        if (currentStop != null && _uiState.value.selectedBusInterno != interno) {
            if (!isBusServingStop(interno, currentStop)) {
                showStopToast(getApplication<Application>().getString(R.string.map_bus_does_not_pass_stop))
                return
            }
        }
        _uiState.update { state ->
            val newSelection = if (state.selectedBusInterno == interno) null else interno
            state.copy(selectedBusInterno = newSelection)
        }
    }

    fun clearSelectedBus() {
        _uiState.update { it.copy(selectedBusInterno = null) }
    }

    fun selectReferenceStop(stop: MapBusStop?) {
        var shouldDeselectBus = false
        val currentBus = _uiState.value.selectedBusInterno
        if (stop != null && currentBus != null) {
            if (!isBusServingStop(currentBus, stop)) {
                shouldDeselectBus = true
            }
        }

        _uiState.update { state ->
            state.copy(
                selectedReferenceStop = stop,
                selectedBusInterno = if (shouldDeselectBus) null else state.selectedBusInterno
            )
        }
        if (shouldDeselectBus) {
            showStopToast(getApplication<Application>().getString(R.string.map_bus_does_not_pass_stop))
        }
        recalculateBusLiveDetails()
    }

    private var stopToastJob: Job? = null

    fun showStopToast(message: String) {
        stopToastJob?.cancel()
        _uiState.update { it.copy(stopToastMessage = message) }
        stopToastJob = viewModelScope.launch {
            delay(3500L)
            _uiState.update { it.copy(stopToastMessage = null) }
        }
    }

    fun clearStopToast() {
        stopToastJob?.cancel()
        _uiState.update { it.copy(stopToastMessage = null) }
    }

    fun toggleSpeedCardExpanded() {
        _uiState.update { it.copy(isSpeedCardExpanded = !it.isSpeedCardExpanded) }
    }

    fun setSearchQuery(query: String) {
        val filteredL = filterLines(_uiState.value.flatLines, query)
        val stops = if (query.trim().length >= 2) {
            val stopRecords = repository.searchBusStops(query.trim())
            val lineMap = _uiState.value.flatLines.associateBy { it.codLinea }
            stopRecords.map { stop -> Pair(stop, lineMap[stop.lineId]) }
        } else {
            emptyList()
        }
        _uiState.update { state ->
            state.copy(
                searchQuery = query,
                filteredLines = filteredL,
                filteredStops = stops
            )
        }
    }

    fun addBusLineFromStop(stop: BusStopRecord): AddStopResult {
        val state = _uiState.value
        val line = state.flatLines.find { it.codLinea == stop.lineId }
            ?: return AddStopResult.NotFound

        val isAlreadySelected = state.selectedLines.any { it.codLinea == line.codLinea }
        if (isAlreadySelected) {
            val msg = "La Línea ${line.nombreCorto} ya está en el mapa"
            _uiState.update { it.copy(feedbackMessage = msg, shouldFitRouteBounds = false) }
            return AddStopResult.AlreadySelected(line)
        }

        if (state.selectedLines.size >= MAX_SELECTED_LINES) {
            val msg = "Límite alcanzado (máximo $MAX_SELECTED_LINES colectivos)"
            _uiState.update { it.copy(feedbackMessage = msg) }
            return AddStopResult.LimitReached
        }

        // Add line
        toggleLineSelection(line)
        val msg = "Línea ${line.nombreCorto} agregada"
        _uiState.update { it.copy(feedbackMessage = msg, shouldFitRouteBounds = false) }
        return AddStopResult.Added(line)
    }

    fun showFeedbackMessage(message: String) {
        _uiState.update { it.copy(feedbackMessage = message) }
    }

    fun clearFeedbackMessage() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    private var syncJob: Job? = null

    private fun triggerInitialRoutesSync(lines: List<FlatBusLine>) {
        if (!isForegroundActive || !isNetworkAvailable()) return
        if (syncJob?.isActive == true || lines.isEmpty()) return
        val cachedCount = repository.getCachedRoutesCount()
        if (cachedCount >= lines.size) return // All routes already cached and stops indexed

        syncJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSyncingStops = true,
                    syncProgressText = "Sincronizando paradas offline ($cachedCount/${lines.size})..."
                )
            }
            val syncResult = repository.syncAllBusRoutes(lines) { current, total ->
                _uiState.update {
                    it.copy(
                        syncProgressText = "Sincronizando paradas offline ($current/$total)..."
                    )
                }
            }
            if (syncResult.isFailure) {
                hasPendingConnectionRecovery = true
            }
            _uiState.update {
                it.copy(
                    isSyncingStops = false,
                    syncProgressText = null
                )
            }
            if (_uiState.value.selectedLines.isEmpty()) {
                refreshAvailableStopsIfNeeded(immediate = true)
            }
        }
    }

    fun onViewportChanged(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        zoom: Double
    ) {
        if (maxLat <= minLat || maxLon <= minLon) return
        lastViewportBounds = GeoBounds(
            minLat = minLat,
            maxLat = maxLat,
            minLon = minLon,
            maxLon = maxLon
        )
        lastViewportZoom = zoom
        refreshAvailableStopsIfNeeded(immediate = false)
    }

    private fun refreshAvailableStopsIfNeeded(immediate: Boolean) {
        val state = _uiState.value
        if (state.selectedLines.isNotEmpty() || !state.showStops) {
            availableStopsJob?.cancel()
            availableStopsJob = null
            if (state.availableStops.isNotEmpty() && state.selectedLines.isNotEmpty()) {
                _uiState.update { it.copy(availableStops = emptyList()) }
            }
            return
        }
        if (!isForegroundActive) return
        if (lastViewportZoom < 13.0) {
            availableStopsJob?.cancel()
            availableStopsJob = null
            if (state.availableStops.isNotEmpty()) {
                _uiState.update { it.copy(availableStops = emptyList()) }
            }
            return
        }
        val bounds = lastViewportBounds ?: return
        availableStopsJob?.cancel()
        availableStopsJob = viewModelScope.launch {
            if (!immediate) {
                delay(250L)
            }
            val clustered = withContext(Dispatchers.IO) {
                val latPad = (bounds.maxLat - bounds.minLat) * 0.1
                val lonPad = (bounds.maxLon - bounds.minLon) * 0.1
                val records = repository.getBusStopsInBounds(
                    minLat = bounds.minLat - latPad,
                    maxLat = bounds.maxLat + latPad,
                    minLon = bounds.minLon - lonPad,
                    maxLon = bounds.maxLon + lonPad,
                    limit = 350
                )
                val catalog = (_uiState.value.flatLines.ifEmpty { repository.getCachedFlatLines() })
                    .associateBy { it.codLinea.trim() }
                clusterCachedStops(records, catalog)
            }
            if (_uiState.value.selectedLines.isEmpty()) {
                _uiState.update { it.copy(availableStops = clustered) }
            }
        }
    }

    fun requestNearbyLines(
        location: Location? = _uiState.value.userLocation,
        radiusMeters: Double = DEFAULT_NEARBY_RADIUS_METERS
    ) {
        val loc = location ?: return
        nearbyLinesJob?.cancel()
        _uiState.update {
            it.copy(
                isNearbySheetOpen = true,
                isLoadingNearbyLines = true,
                nearbyRadiusMeters = radiusMeters,
                nearbyErrorMessage = null
            )
        }
        nearbyLinesJob = viewModelScope.launch {
            try {
                val (hasStops, matches) = withContext(Dispatchers.IO) {
                    val stopsCount = repository.getCachedStopsCount()
                    if (stopsCount <= 0) {
                        false to emptyList()
                    } else {
                        val catalog = (_uiState.value.flatLines.ifEmpty { repository.getCachedFlatLines() })
                            .associateBy { it.codLinea.trim() }
                        true to repository.findNearbyLines(
                            userLat = loc.latitude,
                            userLon = loc.longitude,
                            lineCatalog = catalog,
                            radiusMeters = radiusMeters
                        )
                    }
                }
                _uiState.update {
                    it.copy(
                        isLoadingNearbyLines = false,
                        hasCachedStopsForNearby = hasStops,
                        nearbyLines = matches,
                        nearbyErrorMessage = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingNearbyLines = false,
                        nearbyErrorMessage = SaetaApiErrorParser.formatUserMessage(e)
                    )
                }
            }
        }
    }

    fun closeNearbySheet() {
        _uiState.update { it.copy(isNearbySheetOpen = false) }
    }

    fun toggleLineByCode(lineCode: String) {
        val catalog = _uiState.value.flatLines.ifEmpty { repository.getCachedFlatLines() }
        val line = catalog.find { it.codLinea == lineCode }
        if (line != null) {
            toggleLineSelection(line)
        } else {
            showStopToast("Línea $lineCode no disponible")
        }
    }

    fun focusStopFromNearby(match: NearbyLineMatch): MapBusStop {
        val stop = match.nearestStop
        val lineName = match.line?.nombreCorto ?: match.lineId
        val cleanCode = stop.stopCode.trim().takeIf { it.isNotEmpty() }
        val dirHint = match.directionHint ?: inferDirectionHintFromStopCode(cleanCode)
        val leg = when (dirHint) {
            "Ida" -> RouteLeg.OUTBOUND
            "Vuelta" -> RouteLeg.INBOUND
            else -> null
        }
        val mapStop = MapBusStop(
            id = cleanCode ?: "cached_${stop.lineId}_${stop.latitude}_${stop.longitude}",
            latitude = stop.latitude,
            longitude = stop.longitude,
            name = stop.stopName.takeIf { it.isNotBlank() } ?: "Parada de colectivo",
            code = cleanCode,
            lineCodes = listOf(stop.lineId),
            lineNames = listOf(lineName),
            colorHex = "#F7BA31",
            directionLabel = dirHint,
            routeLeg = leg
        )
        selectReferenceStop(mapStop)
        closeNearbySheet()
        showStopToast(formatStopToast(mapStop))
        return mapStop
    }

    private fun filterLines(lines: List<FlatBusLine>, query: String): List<FlatBusLine> {
        if (query.isBlank()) return lines
        val clean = query.trim().lowercase()
        return lines.filter {
            it.descripcion.lowercase().contains(clean) ||
            it.codLinea.contains(clean) ||
            it.groupPath.lowercase().contains(clean)
        }
    }

    fun setLinePickerOpen(isOpen: Boolean) {
        _uiState.update { it.copy(isLinePickerOpen = isOpen) }
    }

    fun selectCategory(categoryName: String?) {
        _uiState.update { it.copy(selectedCategory = categoryName) }
    }

    fun toggleSubgroupExpanded(subgroupKey: String) {
        _uiState.update { state ->
            val updated = if (state.expandedSubgroups.contains(subgroupKey)) {
                state.expandedSubgroups - subgroupKey
            } else {
                state.expandedSubgroups + subgroupKey
            }
            state.copy(expandedSubgroups = updated)
        }
    }

    fun toggleStops() {
        _uiState.update { it.copy(showStops = !it.showStops) }
        refreshAvailableStopsIfNeeded(immediate = true)
    }

    override fun onCleared() {
        super.onCleared()
        onMapStop()
        stopToastJob?.cancel()
        nearbyLinesJob?.cancel()
        networkCallback?.let {
            try { connectivityManager.unregisterNetworkCallback(it) } catch (_: Exception) {}
            networkCallback = null
        }
    }
}
