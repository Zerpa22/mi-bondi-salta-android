package com.nesktf.guemaps.ui.map

import android.location.Location
import com.nesktf.guemaps.data.model.ActiveLineData
import com.nesktf.guemaps.data.model.BusCategory
import com.nesktf.guemaps.data.model.BusGroupNode
import com.nesktf.guemaps.data.model.BusLiveDetails
import com.nesktf.guemaps.data.model.BusNode
import com.nesktf.guemaps.data.model.BusPos
import com.nesktf.guemaps.data.model.BusStopRecord
import com.nesktf.guemaps.data.model.DEFAULT_NEARBY_RADIUS_METERS
import com.nesktf.guemaps.data.model.FlatBusLine
import com.nesktf.guemaps.data.model.MapBusStop
import com.nesktf.guemaps.data.model.NearbyLineMatch

// Solo se usan los primeros MAX_SELECTED_LINES colores. El primero es el rojo del recorrido de la app
// oficial SAETA; el resto se eligieron bien distintos entre sí y del ámbar de las paradas y el naranja
// de la interfaz (por eso el naranja y el amarillo quedan al final, sin uso con el límite actual).
val BUS_LINE_PALETTE = listOf(
    "#E50806",
    "#35399D",
    "#70B91A",
    "#BE45B4",
    "#3AAFD9",
    "#724829",
    "#F17614",
    "#F9C628"
)

data class MapCameraState(
    val latitude: Double = -24.7859,
    val longitude: Double = -65.4117,
    val zoomLevel: Double = 15.0
)

data class MapUiState(
    val isLoadingGroups: Boolean = false,
    val busGroups: BusGroupNode? = null,
    val categories: List<BusCategory> = emptyList(),
    val selectedCategory: String? = null, // null = all
    val expandedSubgroups: Set<String> = emptySet(),
    val flatLines: List<FlatBusLine> = emptyList(),
    val filteredLines: List<FlatBusLine> = emptyList(),
    val filteredStops: List<Pair<BusStopRecord, FlatBusLine?>> = emptyList(),
    val isSyncingStops: Boolean = false,
    val syncProgressText: String? = null,
    val feedbackMessage: String? = null,
    val selectedLines: List<FlatBusLine> = emptyList(),
    val activeLines: Map<String, ActiveLineData> = emptyMap(),
    val selectedLine: FlatBusLine? = null,
    val isLoadingRoute: Boolean = false,
    val routeNodes: List<BusNode> = emptyList(),
    val availableStops: List<MapBusStop> = emptyList(),
    val isRouteOffline: Boolean = false,
    val isGroupsOffline: Boolean = false,
    val activeBuses: List<BusPos> = emptyList(),
    val busLiveDetails: Map<String, BusLiveDetails> = emptyMap(),
    val selectedBusInterno: String? = null,
    val selectedReferenceStop: MapBusStop? = null,
    val stopToastMessage: String? = null,
    val userLocation: Location? = null,
    val isLocatingUser: Boolean = false,
    val isSpeedCardExpanded: Boolean = true,
    val isLoadingBuses: Boolean = false,
    val isNetworkAvailable: Boolean = true,
    val hasBusUpdateError: Boolean = false,
    val busesErrorMessage: String? = null,
    val errorMessage: String? = null,
    val searchQuery: String = "",
    val isLinePickerOpen: Boolean = false,
    val showStops: Boolean = true,
    val isNearbySheetOpen: Boolean = false,
    val isLoadingNearbyLines: Boolean = false,
    val nearbyLines: List<NearbyLineMatch> = emptyList(),
    val nearbyRadiusMeters: Double = DEFAULT_NEARBY_RADIUS_METERS,
    val hasCachedStopsForNearby: Boolean = true,
    val nearbyErrorMessage: String? = null,
    val cameraState: MapCameraState = MapCameraState(),
    val shouldFitRouteBounds: Boolean = true,
)

sealed class AddStopResult {
    data class Added(val line: FlatBusLine) : AddStopResult()
    data class AlreadySelected(val line: FlatBusLine) : AddStopResult()
    object LimitReached : AddStopResult()
    object NotFound : AddStopResult()
}
