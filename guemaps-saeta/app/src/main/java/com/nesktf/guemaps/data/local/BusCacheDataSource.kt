package com.nesktf.guemaps.data.local

import com.nesktf.guemaps.data.model.BusGroupsResponse
import com.nesktf.guemaps.data.model.BusRouteResponse
import com.nesktf.guemaps.data.model.BusStopRecord
import com.nesktf.guemaps.data.model.TarifaItem

interface BusCacheDataSource {
    fun saveBusGroups(response: BusGroupsResponse)
    fun getCachedBusGroups(): BusGroupsResponse?
    fun getCachedBusGroupsUpdatedAt(): Long?

    fun saveBusRoute(lineId: String, routeResponse: BusRouteResponse)
    fun getCachedBusRoute(lineId: String): BusRouteResponse?
    fun getCachedBusRouteUpdatedAt(lineId: String): Long?

    fun searchBusStops(query: String, limit: Int = 60): List<BusStopRecord>
    fun getBusStopsInBounds(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        limit: Int = 350
    ): List<BusStopRecord>
    fun getAllCachedRouteLineIds(): Set<String>
    fun getCachedRoutesCount(): Int
    fun getCachedStopsCount(): Int

    fun saveTarifas(tarifas: List<TarifaItem>)
    fun getCachedTarifas(): List<TarifaItem>?
}
