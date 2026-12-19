package com.nesktf.guemaps.ui.map

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nesktf.guemaps.data.model.ActiveLineData
import com.nesktf.guemaps.data.model.BusLiveDetails
import com.nesktf.guemaps.data.model.BusNode
import com.nesktf.guemaps.data.model.BusPos
import com.nesktf.guemaps.data.model.MapBusStop
import com.nesktf.guemaps.data.model.clusterBusStops
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import android.location.Location
import android.view.MotionEvent
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.FolderOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline

class MapActions {
    var zoomIn: () -> Unit = {}
    var zoomOut: () -> Unit = {}
    var resetMap: () -> Unit = {}
    var animateToLocation: (Double, Double, Double) -> Unit = { _, _, _ -> }
}

@Composable
fun OsmMapView(
    routeNodes: List<BusNode> = emptyList(),
    availableStops: List<MapBusStop> = emptyList(),
    activeBuses: List<BusPos> = emptyList(),
    activeLines: List<ActiveLineData> = emptyList(),
    showStops: Boolean,
    userLocation: Location? = null,
    selectedReferenceStop: MapBusStop? = null,
    selectedBusInterno: String? = null,
    busLiveDetails: Map<String, BusLiveDetails> = emptyMap(),
    cameraState: MapCameraState = MapCameraState(),
    shouldFitRouteBounds: Boolean = false,
    onRouteBoundsFitted: () -> Unit = {},
    onCameraMoved: (Double, Double, Double) -> Unit = { _, _, _ -> },
    onViewportBoundsChanged: (Double, Double, Double, Double, Double) -> Unit = { _, _, _, _, _ -> },
    onBusSelected: (String) -> Unit = {},
    onStopSelected: (MapBusStop) -> Unit = {},
    onShowStopToast: (String) -> Unit = {},
    mapActions: MapActions = remember { MapActions() },
    modifier: Modifier = Modifier
) {
    val currentOnViewportBoundsChanged by rememberUpdatedState(onViewportBoundsChanged)
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val zoomAnimator = remember {
        object {
            var animator: ValueAnimator? = null
            fun animate(mapView: MapView, targetZoom: Double, durationMs: Long = 250L) {
                animator?.cancel()
                val currentZoom = mapView.zoomLevelDouble
                if (Math.abs(currentZoom - targetZoom) < 0.01) return
                animator = ValueAnimator.ofFloat(currentZoom.toFloat(), targetZoom.toFloat()).apply {
                    duration = durationMs
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { anim ->
                        mapView.controller.setZoom((anim.animatedValue as Float).toDouble())
                    }
                    start()
                }
            }
            fun cancel() {
                animator?.cancel()
                animator = null
            }
        }
    }

    val routesFolder = remember { FolderOverlay() }
    val fastStopsOverlay = remember { FastStopsOverlay(context) }
    fastStopsOverlay.onStopSelected = onStopSelected
    fastStopsOverlay.onShowStopToast = onShowStopToast
    val userLocationFolder = remember { FolderOverlay() }
    val busesFolder = remember { FolderOverlay() }

    val mapView = remember {
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(cameraState.zoomLevel.takeIf { it > 0 } ?: 15.0)
            controller.setCenter(GeoPoint(cameraState.latitude, cameraState.longitude))

            // Constrain scrolling and zoom to the Province of Salta
            // North: -21.90, East: -62.30, South: -26.50, West: -68.60
            val saltaBounds = BoundingBox(-21.90, -62.30, -26.50, -68.60)
            setScrollableAreaLimitDouble(saltaBounds)
            minZoomLevel = 8.0
            maxZoomLevel = 19.0

            // Add persistent overlay layers in bottom-to-top rendering order
            overlays.add(routesFolder)
            overlays.add(fastStopsOverlay)
            overlays.add(userLocationFolder)
            overlays.add(busesFolder)

            addMapListener(object : MapListener {
                override fun onScroll(event: ScrollEvent?): Boolean {
                    val center = mapCenter
                    if (center != null) {
                        onCameraMoved(center.latitude, center.longitude, zoomLevelDouble)
                    }
                    val box = boundingBox
                    if (box != null && box.latNorth > box.latSouth && box.lonEast > box.lonWest) {
                        currentOnViewportBoundsChanged(
                            box.latSouth,
                            box.latNorth,
                            box.lonWest,
                            box.lonEast,
                            zoomLevelDouble
                        )
                    }
                    return false
                }

                override fun onZoom(event: ZoomEvent?): Boolean {
                    val center = mapCenter
                    if (center != null) {
                        onCameraMoved(center.latitude, center.longitude, zoomLevelDouble)
                    }
                    val box = boundingBox
                    if (box != null && box.latNorth > box.latSouth && box.lonEast > box.lonWest) {
                        currentOnViewportBoundsChanged(
                            box.latSouth,
                            box.latNorth,
                            box.lonWest,
                            box.lonEast,
                            zoomLevelDouble
                        )
                    }
                    return false
                }
            })

            post {
                val box = boundingBox
                if (box != null && box.latNorth > box.latSouth && box.lonEast > box.lonWest) {
                    currentOnViewportBoundsChanged(
                        box.latSouth,
                        box.latNorth,
                        box.lonWest,
                        box.lonEast,
                        zoomLevelDouble
                    )
                }
            }

            // Smoothly snap to integer zoom after pinch gesture ends to ensure 1:1 pixel crisp tiles
            var isPinching = false
            var snapRunnable: Runnable? = null

            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                        isPinching = true
                        snapRunnable?.let { removeCallbacks(it) }
                        zoomAnimator.cancel()
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        if (isPinching) {
                            isPinching = false
                            snapRunnable?.let { removeCallbacks(it) }
                            snapRunnable = Runnable {
                                val target = Math.round(zoomLevelDouble).toDouble().coerceIn(minZoomLevel, maxZoomLevel)
                                if (Math.abs(zoomLevelDouble - target) > 0.02) {
                                    zoomAnimator.animate(this, target, 250L)
                                }
                            }
                            postDelayed(snapRunnable, 100)
                        }
                    }
                }
                false
            }
        }
    }

    // Connect mapActions to this MapView instance
    LaunchedEffect(mapActions, routeNodes, activeLines) {
        mapActions.zoomIn = {
            val target = (Math.floor(mapView.zoomLevelDouble) + 1.0).coerceAtMost(19.0)
            zoomAnimator.animate(mapView, target, 200L)
        }
        mapActions.zoomOut = {
            val target = (Math.ceil(mapView.zoomLevelDouble) - 1.0).coerceAtLeast(8.0)
            zoomAnimator.animate(mapView, target, 200L)
        }
        mapActions.resetMap = {
            val allNodes = if (activeLines.isNotEmpty()) activeLines.flatMap { it.routeNodes } else routeNodes
            if (allNodes.size > 1) {
                val geoPoints = allNodes.map { GeoPoint(it.latitud, it.longitud) }
                try {
                    val boundingBox = BoundingBox.fromGeoPoints(geoPoints)
                    mapView.zoomToBoundingBox(boundingBox, false, 120)
                    val snapped = (Math.round(mapView.zoomLevelDouble) + 1.0).coerceIn(10.0, 18.0)
                    zoomAnimator.animate(mapView, snapped, 300L)
                } catch (e: Exception) {
                    zoomAnimator.animate(mapView, 15.0, 300L)
                    mapView.controller.animateTo(GeoPoint(-24.7859, -65.4117))
                }
            } else {
                zoomAnimator.animate(mapView, 15.0, 300L)
                mapView.controller.animateTo(GeoPoint(-24.7859, -65.4117))
            }
        }
        mapActions.animateToLocation = { lat, lon, zoom ->
            val snapped = Math.round(zoom).toDouble().coerceIn(8.0, 19.0)
            zoomAnimator.animate(mapView, snapped, 300L)
            mapView.controller.animateTo(GeoPoint(lat, lon))
        }
    }

    // Manage MapView lifecycle with Compose
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_DESTROY -> mapView.onDetach()
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            zoomAnimator.cancel()
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDetach()
        }
    }

    // 1. Route polylines layer: ONLY updated when activeLines or routeNodes change
    LaunchedEffect(activeLines, routeNodes) {
        routesFolder.items.clear()
        if (activeLines.isNotEmpty()) {
            activeLines.forEach { lineData ->
                if (lineData.routeNodes.isNotEmpty()) {
                    val geoPoints = lineData.routeNodes.map { GeoPoint(it.latitud, it.longitud) }
                    val polyline = Polyline(mapView).apply {
                        outlinePaint.color = try { Color.parseColor(lineData.colorHex) } catch (_: Exception) { Color.parseColor("#35399D") }
                        outlinePaint.strokeWidth = 3.5f * context.resources.displayMetrics.density
                        outlinePaint.strokeCap = Paint.Cap.ROUND
                        outlinePaint.strokeJoin = Paint.Join.ROUND
                        outlinePaint.isAntiAlias = true
                        isGeodesic = false
                        infoWindow = null
                        setPoints(geoPoints)
                    }
                    routesFolder.add(polyline)
                }
            }
        } else if (routeNodes.isNotEmpty()) {
            val geoPoints = routeNodes.map { GeoPoint(it.latitud, it.longitud) }
            val polyline = Polyline(mapView).apply {
                outlinePaint.color = Color.parseColor("#E50806")
                outlinePaint.strokeWidth = 3.5f * context.resources.displayMetrics.density
                outlinePaint.strokeCap = Paint.Cap.ROUND
                outlinePaint.strokeJoin = Paint.Join.ROUND
                outlinePaint.isAntiAlias = true
                isGeodesic = false
                infoWindow = null
                setPoints(geoPoints)
            }
            routesFolder.add(polyline)
        }
        mapView.invalidate()
    }

    // 2. High-performance stops layer: single custom overlay with viewport culling
    LaunchedEffect(activeLines, routeNodes, availableStops, showStops, selectedReferenceStop) {
        val stopsToShow = if (activeLines.isNotEmpty() || routeNodes.isNotEmpty()) {
            clusterBusStops(activeLines, routeNodes)
        } else {
            availableStops
        }
        fastStopsOverlay.updateData(stopsToShow, showStops, selectedReferenceStop)
        mapView.invalidate()
    }

    // 3. User location layer: ONLY updated when userLocation changes
    LaunchedEffect(userLocation) {
        userLocationFolder.items.clear()
        if (userLocation != null) {
            if (userLocation.hasAccuracy() && userLocation.accuracy > 0f) {
                val accuracyCircle = Polygon(mapView).apply {
                    points = Polygon.pointsAsCircle(
                        GeoPoint(userLocation.latitude, userLocation.longitude),
                        userLocation.accuracy.toDouble()
                    )
                    fillPaint.color = Color.parseColor("#2201458E")
                    fillPaint.style = Paint.Style.FILL
                    outlinePaint.color = Color.parseColor("#6001458E")
                    outlinePaint.strokeWidth = 2f
                    outlinePaint.style = Paint.Style.STROKE
                    infoWindow = null
                }
                userLocationFolder.add(accuracyCircle)
            }

            val userDrawable = BitmapDrawable(context.resources, createSaetaUserLocationBitmap(context))
            val userMarker = Marker(mapView).apply {
                position = GeoPoint(userLocation.latitude, userLocation.longitude)
                icon = userDrawable
                infoWindow = null
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setOnMarkerClickListener { _, _ -> true }
            }
            userLocationFolder.add(userMarker)
        }
        mapView.invalidate()
    }

    // 4. Live buses layer: updated when activeBuses or selectedBusInterno change (does NOT re-create routes or stops!)
    LaunchedEffect(activeLines, activeBuses, selectedBusInterno) {
        busesFolder.items.clear()
        if (activeLines.isNotEmpty()) {
            activeLines.forEach { lineData ->
                lineData.activeBuses.forEach { bus ->
                    val isSelected = (bus.interno == selectedBusInterno)
                    val busDrawable = createSaetaBusMarkerDrawable(
                        context = context,
                        busNumber = bus.interno,
                        hasRamp = bus.vehiculoRampa,
                        colorHex = lineData.colorHex,
                        orientacion = bus.orientacion,
                        isSelected = isSelected
                    )

                    val marker = Marker(mapView).apply {
                        position = GeoPoint(bus.latitud, bus.longitud)
                        icon = busDrawable
                        infoWindow = null
                        setAnchor(Marker.ANCHOR_CENTER, 0.5f)
                        setOnMarkerClickListener { _, _ ->
                            onBusSelected(bus.interno)
                            true
                        }
                    }
                    busesFolder.add(marker)
                }
            }
        } else {
            activeBuses.forEach { bus ->
                val isSelected = (bus.interno == selectedBusInterno)
                val busDrawable = createSaetaBusMarkerDrawable(
                    context = context,
                    busNumber = bus.interno,
                    hasRamp = bus.vehiculoRampa,
                    colorHex = "#E50806",
                    orientacion = bus.orientacion,
                    isSelected = isSelected
                )

                val marker = Marker(mapView).apply {
                    position = GeoPoint(bus.latitud, bus.longitud)
                    icon = busDrawable
                    infoWindow = null
                    setAnchor(Marker.ANCHOR_CENTER, 0.5f)
                    setOnMarkerClickListener { _, _ ->
                        onBusSelected(bus.interno)
                        true
                    }
                }
                busesFolder.add(marker)
            }
        }
        mapView.invalidate()
    }

    // Auto-fit bounds ONLY when selecting a new line
    LaunchedEffect(routeNodes, activeLines, shouldFitRouteBounds) {
        val allNodes = if (activeLines.isNotEmpty()) activeLines.flatMap { it.routeNodes } else routeNodes
        if (shouldFitRouteBounds && allNodes.size > 1) {
            val geoPoints = allNodes.map { GeoPoint(it.latitud, it.longitud) }
            try {
                val boundingBox = BoundingBox.fromGeoPoints(geoPoints)
                mapView.post {
                    mapView.zoomToBoundingBox(boundingBox, false, 120)
                    val snapped = (Math.round(mapView.zoomLevelDouble) + 1.0).coerceIn(10.0, 18.0)
                    zoomAnimator.animate(mapView, snapped, 300L)
                    onRouteBoundsFitted()
                }
            } catch (e: Exception) {
                onRouteBoundsFitted()
            }
        }
    }

    AndroidView(
        factory = { mapView },
        modifier = modifier
    )
}

// Marker Cache and Generators

class FastStopsOverlay(
    private val context: Context,
    var onStopSelected: ((MapBusStop) -> Unit)? = null,
    var onShowStopToast: ((String) -> Unit)? = null
) : Overlay() {
    private var stops: List<MapBusStop> = emptyList()
    private var showStops: Boolean = true
    private var selectedReferenceStop: MapBusStop? = null

    private val screenPoint = android.graphics.Point()
    private val clickPoint = android.graphics.Point()
    private val density = context.resources.displayMetrics.density
    // Insignias de parada estilo SAETA (cuadrado ámbar con "P"), creadas una sola vez.
    // La parada seleccionada lleva un aro naranja. Ver SaetaMarkers.kt.
    private val normalBadge: Bitmap by lazy { createSaetaStopBadgeBitmap(density, selected = false) }
    private val selectedBadge: Bitmap by lazy { createSaetaStopBadgeBitmap(density, selected = true) }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val badgeRect = RectF()

    fun updateData(stops: List<MapBusStop>, show: Boolean, selectedStop: MapBusStop? = null) {
        this.stops = stops
        this.showStops = show
        this.selectedReferenceStop = selectedStop
    }

    override fun draw(canvas: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow || !showStops) return

        // At zoom levels below 13.0, stops are too dense and obscure the streets
        val zoom = mapView.zoomLevelDouble
        if (zoom < 13.0) return

        // Entre zoom 13 y 16 la insignia crece del 55% al 100%, para que no tape las calles al alejar el mapa
        val badgeScale = ((zoom - 12.0) / 4.0).coerceIn(0.55, 1.0).toFloat()

        val projection = mapView.projection ?: return
        val mapBounds = mapView.boundingBox ?: return

        // 10% viewport margin for smooth edge panning
        val latMargin = (mapBounds.latNorth - mapBounds.latSouth) * 0.1
        val lonMargin = (mapBounds.lonEast - mapBounds.lonWest) * 0.1
        val minLat = mapBounds.latSouth - latMargin
        val maxLat = mapBounds.latNorth + latMargin
        val minLon = mapBounds.lonWest - lonMargin
        val maxLon = mapBounds.lonEast + lonMargin

        var selectedX = 0f
        var selectedY = 0f
        var hasSelected = false

        for (i in stops.indices) {
            val stop = stops[i]
            val lat = stop.latitude
            val lon = stop.longitude
            if (lat < minLat || lat > maxLat || lon < minLon || lon > maxLon) continue

            projection.toPixels(GeoPoint(lat, lon), screenPoint)

            val sel = selectedReferenceStop
            val isSelected = sel != null && when {
                sel.id == stop.id -> true
                sel.code != null && stop.code != null -> sel.code.equals(stop.code, ignoreCase = true)
                sel.code != null || stop.code != null -> false
                else -> Math.abs(sel.latitude - stop.latitude) < 0.00003 &&
                    Math.abs(sel.longitude - stop.longitude) < 0.00003
            }

            if (isSelected) {
                // La parada seleccionada se dibuja al final, para que ninguna otra la tape
                selectedX = screenPoint.x.toFloat()
                selectedY = screenPoint.y.toFloat()
                hasSelected = true
            } else {
                drawBadge(canvas, normalBadge, screenPoint.x.toFloat(), screenPoint.y.toFloat(), badgeScale)
            }
        }

        if (hasSelected) {
            drawBadge(canvas, selectedBadge, selectedX, selectedY, 1f)
        }
    }

    private fun drawBadge(canvas: Canvas, badge: Bitmap, x: Float, y: Float, scale: Float) {
        val halfW = badge.width * scale / 2f
        val halfH = badge.height * scale / 2f
        badgeRect.set(x - halfW, y - halfH, x + halfW, y + halfH)
        canvas.drawBitmap(badge, null, badgeRect, badgePaint)
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        if (!showStops || mapView.zoomLevelDouble < 13.0 || stops.isEmpty()) return false
        val projection = mapView.projection ?: return false
        val touchX = e.x
        val touchY = e.y
        val touchRadiusSq = (28f * density) * (28f * density) // 28dp touch radius

        var closestStop: MapBusStop? = null
        var closestDistSq = Float.MAX_VALUE

        for (stop in stops) {
            projection.toPixels(GeoPoint(stop.latitude, stop.longitude), clickPoint)
            val dx = clickPoint.x - touchX
            val dy = clickPoint.y - touchY
            val distSq = dx * dx + dy * dy
            if (distSq <= touchRadiusSq && distSq < closestDistSq) {
                closestDistSq = distSq
                closestStop = stop
            }
        }

        if (closestStop != null) {
            val stopName = closestStop.name.takeIf { it.isNotBlank() } ?: "Parada de colectivo"
            val dirText = closestStop.directionLabel?.takeIf { it.isNotBlank() }
            val linesText = if (closestStop.lineNames.isNotEmpty()) {
                if (closestStop.lineNames.size == 1) "Línea ${closestStop.lineNames.first()}"
                else "Líneas: ${closestStop.lineNames.joinToString(", ")}"
            } else null
            val msg = listOfNotNull(stopName, dirText, linesText).joinToString("\n")

            onStopSelected?.invoke(closestStop)
            onShowStopToast?.invoke(msg)
            return true
        }

        return false
    }
}

private val stopDrawableCache = mutableMapOf<String, BitmapDrawable>()

private fun getCachedStopMarkerDrawable(context: Context, colorHex: String = "#35399D"): BitmapDrawable {
    stopDrawableCache[colorHex]?.let { return it }

    val density = context.resources.displayMetrics.density
    val size = (14 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = try { Color.parseColor(colorHex) } catch (_: Exception) { Color.parseColor("#35399D") }
        style = Paint.Style.FILL
    }
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
    }

    val radius = size / 2f
    canvas.drawCircle(radius, radius, radius, outerPaint)
    canvas.drawCircle(radius, radius, radius - (2 * density), innerPaint)
    canvas.drawCircle(radius, radius, radius - (1 * density), borderPaint)

    val drawable = BitmapDrawable(context.resources, bitmap)
    stopDrawableCache[colorHex] = drawable
    return drawable
}

private val busDrawableCache = mutableMapOf<String, BitmapDrawable>()

private fun createPrettyBusMarkerDrawable(
    context: Context,
    busNumber: String,
    hasRamp: Boolean,
    colorHex: String = "#35399D",
    orientacion: Float? = null,
    isSelected: Boolean = false
): BitmapDrawable {
    val angleKey = orientacion?.let { ((Math.round(it / 10f) * 10) % 360).toInt() } ?: -1
    val cacheKey = "${busNumber}_${hasRamp}_${colorHex}_${angleKey}_${isSelected}"
    busDrawableCache[cacheKey]?.let { return it }

    val density = context.resources.displayMetrics.density

    // Text paint for bus number
    val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 10 * density
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    val numWidth = numPaint.measureText(busNumber)
    val busWidth = maxOf((46 * density).toInt(), (numWidth + 18 * density).toInt())
    val busHeight = (36 * density).toInt()
    val rampExtra = if (hasRamp) (14 * density).toInt() else 0
    val pad = (12 * density).toInt() // Margin for directional arrow and glow outline
    val totalWidth = busWidth + rampExtra + 2 * pad
    val totalHeight = busHeight + (10 * density).toInt() + 2 * pad

    val bitmap = Bitmap.createBitmap(totalWidth, totalHeight, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val busLeft = pad.toFloat() + 2 * density
    val busTop = pad.toFloat() + 6 * density
    val busRight = busLeft + busWidth - (4 * density)
    val busBottom = busTop + busHeight - (4 * density)
    val bodyCenterX = (busLeft + busRight) / 2f
    val bodyCenterY = (busTop + busBottom) / 2f
    val bodyRect = RectF(busLeft, busTop, busRight, busBottom)
    val cornerR = 7 * density

    // 1. Bus Ground Shadow
    val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#35000000")
        style = Paint.Style.FILL
    }
    val shadowRect = RectF(busLeft + (4 * density), busBottom, busRight - (4 * density), busBottom + (6 * density))
    canvas.drawOval(shadowRect, shadowPaint)

    // 2. Wheels
    val wheelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E293B") // Dark Slate
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(RectF(busLeft + (4 * density), busBottom - (4 * density), busLeft + (10 * density), busBottom + (2 * density)), 2 * density, 2 * density, wheelPaint)
    canvas.drawRoundRect(RectF(busRight - (10 * density), busBottom - (4 * density), busRight - (4 * density), busBottom + (2 * density)), 2 * density, 2 * density, wheelPaint)

    // 3. Bus Body (Dynamic Hex Color & Selection Highlight)
    val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = try { Color.parseColor(colorHex) } catch (_: Exception) { Color.parseColor("#35399D") }
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(bodyRect, cornerR, cornerR, bodyPaint)

    if (isSelected) {
        val redBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EF4444")
            style = Paint.Style.STROKE
            strokeWidth = 3.5f * density
        }
        canvas.drawRoundRect(bodyRect, cornerR, cornerR, redBorderPaint)
    } else {
        val bodyBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2 * density
        }
        canvas.drawRoundRect(bodyRect, cornerR, cornerR, bodyBorderPaint)
    }

    // 4. Destination Sign Banner (Header with bus number)
    val signPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A") // Deep Black/Slate
        style = Paint.Style.FILL
    }
    val signRect = RectF(busLeft + (4 * density), busTop + (3 * density), busRight - (4 * density), busTop + (15 * density))
    canvas.drawRoundRect(signRect, 3 * density, 3 * density, signPaint)

    val numY = signRect.centerY() - ((numPaint.descent() + numPaint.ascent()) / 2f)
    canvas.drawText(busNumber, signRect.centerX(), numY, numPaint)

    // 5. Panoramic Front Windshield
    val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E0F2FE") // Sky Glass
        style = Paint.Style.FILL
    }
    val glassRect = RectF(busLeft + (4 * density), busTop + (16 * density), busRight - (4 * density), busTop + (25 * density))
    canvas.drawRoundRect(glassRect, 3 * density, 3 * density, glassPaint)

    val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        strokeWidth = 1.2f * density
    }
    canvas.drawLine(glassRect.centerX(), glassRect.top, glassRect.centerX(), glassRect.bottom, dividerPaint)

    // 6. Dual Headlights
    val lightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FEF08A") // Warm Headlight Glow
        style = Paint.Style.FILL
    }
    val lightY = busBottom - (4 * density)
    canvas.drawCircle(busLeft + (7 * density), lightY, 2.2f * density, lightPaint)
    canvas.drawCircle(busRight - (7 * density), lightY, 2.2f * density, lightPaint)

    // 7. Wheelchair Ramp Badge (♿)
    if (hasRamp) {
        val rampSize = 17 * density
        val rampLeft = busRight + (1 * density)
        val rampTop = busTop - (1 * density)
        val rampRect = RectF(rampLeft, rampTop, rampLeft + rampSize, rampTop + rampSize)

        val rampBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#15803D") // Vibrant Green
            style = Paint.Style.FILL
        }
        val rampBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }
        canvas.drawCircle(rampRect.centerX(), rampRect.centerY(), rampSize / 2f, rampBgPaint)
        canvas.drawCircle(rampRect.centerX(), rampRect.centerY(), rampSize / 2f, rampBorderPaint)

        val rampTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 9.5f * density
            textAlign = Paint.Align.CENTER
        }
        val rampY = rampRect.centerY() - ((rampTextPaint.descent() + rampTextPaint.ascent()) / 2f)
        canvas.drawText("♿", rampRect.centerX(), rampY, rampTextPaint)
    }

    // 8. Non-intrusive Direction Arrow
    if (orientacion != null && orientacion >= 0f) {
        val angleRad = Math.toRadians(orientacion.toDouble())
        val dirX = Math.sin(angleRad).toFloat()
        val dirY = -Math.cos(angleRad).toFloat()

        val arrowDist = (maxOf(bodyRect.width(), bodyRect.height()) / 2f) + (6.5f * density)
        val arrowX = bodyCenterX + dirX * arrowDist
        val arrowY = bodyCenterY + dirY * arrowDist

        canvas.save()
        canvas.translate(arrowX, arrowY)
        canvas.rotate(orientacion)

        val arrowPath = Path().apply {
            moveTo(0f, -5.5f * density)
            lineTo(4.2f * density, 3.8f * density)
            lineTo(0f, 1.6f * density)
            lineTo(-4.2f * density, 3.8f * density)
            close()
        }

        val arrowDarkOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawPath(arrowPath, arrowDarkOutline)

        val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = try { Color.parseColor(colorHex) } catch (_: Exception) { Color.parseColor("#38BDF8") }
            style = Paint.Style.FILL
        }
        canvas.drawPath(arrowPath, arrowFillPaint)

        val arrowInnerStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
        }
        canvas.drawPath(arrowPath, arrowInnerStroke)

        canvas.restore()
    }

    val drawable = BitmapDrawable(context.resources, bitmap)
    busDrawableCache[cacheKey] = drawable
    return drawable
}

private fun createPersonLocationBitmap(context: Context): Bitmap {
    val density = context.resources.displayMetrics.density
    val size = (24 * density).toInt()
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val outerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3B82F6")
        alpha = 80
        style = Paint.Style.FILL
    }
    canvas.drawCircle(size / 2f, size / 2f, size / 2f, outerPaint)

    val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2563EB")
        style = Paint.Style.FILL
    }
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    canvas.drawCircle(size / 2f, size / 2f, 6.5f * density, innerPaint)
    canvas.drawCircle(size / 2f, size / 2f, 6.5f * density, borderPaint)

    return bitmap
}
