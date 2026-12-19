package com.nesktf.guemaps.ui.map

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NavigateNext
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import android.widget.Toast
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.nesktf.guemaps.R
import com.nesktf.guemaps.data.model.BusEntry
import com.nesktf.guemaps.data.model.BusStopRecord
import com.nesktf.guemaps.data.model.FlatBusLine

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    viewModel: MapViewModel,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val mapActions = remember { MapActions() }

    // Intercept nested scroll deltas to prevent bottom sheet jitter when scrolling fast
    val noOverscrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                return available
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                return available
            }
        }
    }

    val context = LocalContext.current
    var pendingNearbyScan by remember { mutableStateOf(false) }

    LaunchedEffect(state.feedbackMessage) {
        state.feedbackMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearFeedbackMessage()
        }
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineGranted || coarseGranted) {
            val runNearby = pendingNearbyScan
            pendingNearbyScan = false
            viewModel.requestUserLocation { loc ->
                if (runNearby) {
                    viewModel.requestNearbyLines(loc)
                } else {
                    mapActions.animateToLocation(loc.latitude, loc.longitude, 17.0)
                }
            }
        } else {
            pendingNearbyScan = false
        }
    }

    LaunchedEffect(Unit) {
        val fineGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (fineGranted || coarseGranted) {
            viewModel.requestUserLocation()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    viewModel.onMapStart()
                }
                Lifecycle.Event.ON_STOP -> {
                    viewModel.onMapStop()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onMapStop()
        }
    }


    // Estilo común de los botones flotantes del mapa: cuadrados blancos de esquinas redondeadas y
    // sombra suave, como los controles de la app oficial.
    val fabShape = RoundedCornerShape(12.dp)
    val fabElevation = FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp, pressedElevation = 6.dp)

    Box(modifier = modifier.fillMaxSize()) {
        // Map View
        OsmMapView(
            routeNodes = state.routeNodes,
            availableStops = state.availableStops,
            activeBuses = state.activeBuses,
            activeLines = state.activeLines.values.toList(),
            showStops = state.showStops,
            userLocation = state.userLocation,
            selectedReferenceStop = state.selectedReferenceStop,
            selectedBusInterno = state.selectedBusInterno,
            busLiveDetails = state.busLiveDetails,
            cameraState = state.cameraState,
            shouldFitRouteBounds = state.shouldFitRouteBounds,
            onRouteBoundsFitted = { viewModel.onRouteBoundsFitted() },
            onCameraMoved = { lat, lon, zoom -> viewModel.updateMapCamera(lat, lon, zoom) },
            onViewportBoundsChanged = { minLat, maxLat, minLon, maxLon, zoom ->
                viewModel.onViewportChanged(minLat, maxLat, minLon, maxLon, zoom)
            },
            onBusSelected = { viewModel.selectBusForFloatingCard(it) },
            onStopSelected = { viewModel.selectReferenceStop(it) },
            onShowStopToast = { viewModel.showStopToast(it) },
            mapActions = mapActions,
            modifier = Modifier.fillMaxSize()
        )

        // Top Header / Selector Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Offline Warning Banner (Visible when network is lost or falling back to local cache)
            if (!state.isNetworkAvailable || state.isGroupsOffline || state.isRouteOffline) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (!state.isNetworkAvailable) {
                                stringResource(R.string.map_no_internet_buses)
                            } else {
                                stringResource(R.string.map_offline_mode)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }

            // Line Selector Floating Card (Multi-line Support)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.setLinePickerOpen(true) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.DirectionsBus,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (state.selectedLines.isEmpty()) {
                                    stringResource(R.string.map_select_lines)
                                } else {
                                    stringResource(R.string.map_active_lines_title, state.selectedLines.size, MapViewModel.MAX_SELECTED_LINES)
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (state.selectedLines.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.map_touch_to_add_lines),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (state.isLoadingRoute) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }

                        if (state.selectedLines.isNotEmpty()) {
                            IconButton(
                                onClick = { viewModel.clearAllLines() },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DeleteOutline,
                                    contentDescription = stringResource(R.string.map_clear_all_lines),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                        }

                        IconButton(
                            onClick = { viewModel.setLinePickerOpen(true) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = stringResource(R.string.map_add_line),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    // Display active line badges horizontally with colors and quick remove
                    if (state.selectedLines.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(state.selectedLines, key = { it.codLinea }) { line ->
                                val activeData = state.activeLines[line.codLinea]
                                val colorInt = try {
                                    android.graphics.Color.parseColor(activeData?.colorHex ?: "#E50806")
                                } catch (_: Exception) {
                                    android.graphics.Color.BLUE
                                }
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = Color(colorInt).copy(alpha = 0.15f),
                                    border = BorderStroke(1.5.dp, Color(colorInt)),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(start = 10.dp, end = 4.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(Color(colorInt))
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = line.nombreCorto,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            modifier = Modifier
                                                .widthIn(max = 160.dp)
                                                .basicMarquee()
                                        )
                                        Spacer(modifier = Modifier.width(2.dp))
                                        IconButton(
                                            onClick = { viewModel.removeLine(line.codLinea) },
                                            modifier = Modifier.size(24.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = stringResource(R.string.map_remove_line),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // On-demand nearby lines trigger (400m radius)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 3.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
                    modifier = Modifier.clickable {
                        val fineGranted = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.ACCESS_FINE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED
                        val coarseGranted = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.ACCESS_COARSE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED

                        when {
                            state.userLocation != null -> {
                                viewModel.requestNearbyLines(state.userLocation)
                            }
                            fineGranted || coarseGranted -> {
                                if (!viewModel.isLocationProviderEnabled()) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.map_location_disabled),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    viewModel.requestUserLocation { loc ->
                                        viewModel.requestNearbyLines(loc)
                                    }
                                }
                            }
                            else -> {
                                pendingNearbyScan = true
                                locationPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            }
                        }
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Radar,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.nearby_button_label),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }

            // Compact selected-stop card when browsing stops without active lines selected
            val unselectedModeStop = state.selectedReferenceStop
            if (state.selectedLines.isEmpty() && unselectedModeStop != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    shape = RoundedCornerShape(12.dp),
                    shadowElevation = 5.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .align(Alignment.Start)
                        .fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Color(0xFFF7BA31)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "P",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = unselectedModeStop.name.takeIf { it.isNotBlank() } ?: "Parada de colectivo",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee()
                                )
                                val subtitle = listOfNotNull(
                                    unselectedModeStop.directionLabel?.takeIf { it.isNotBlank() },
                                    unselectedModeStop.code?.takeIf { it.isNotBlank() }?.let { "Cód. $it" }
                                ).joinToString(" · ")
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(
                                onClick = { viewModel.selectReferenceStop(null) },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.action_close),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        if (unselectedModeStop.lineCodes.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.stop_card_lines_prompt),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                val pairs = unselectedModeStop.lineCodes.mapIndexed { idx, code ->
                                    code to (unselectedModeStop.lineNames.getOrNull(idx) ?: code)
                                }.distinctBy { it.first }
                                items(pairs, key = { it.first }) { (code, name) ->
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.clickable { viewModel.toggleLineByCode(code) }
                                    ) {
                                        Text(
                                            text = name,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Brief Floating Bus Info Card (Line, Bus #, Distance, ETA, Direction)
            if (state.selectedLines.isNotEmpty() && state.activeBuses.isNotEmpty()) {
                val focusedInterno = state.selectedBusInterno
                val liveDetail = focusedInterno?.let { state.busLiveDetails[it] }

                if (liveDetail != null) {
                    val lineColor = liveDetail.lineColorHex?.let { hex ->
                        try {
                            Color(android.graphics.Color.parseColor(hex))
                        } catch (_: Exception) {
                            MaterialTheme.colorScheme.secondary
                        }
                    } ?: MaterialTheme.colorScheme.secondary

                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                        shape = RoundedCornerShape(12.dp),
                        shadowElevation = 5.dp,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .align(Alignment.Start)
                            .widthIn(min = 220.dp, max = 300.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (!liveDetail.lineName.isNullOrBlank()) {
                                        Surface(
                                            color = lineColor,
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = liveDetail.lineName,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(MaterialTheme.colorScheme.primaryContainer)
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = "#${liveDetail.bus.interno}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                    if (liveDetail.bus.vehiculoRampa) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(text = "♿", style = MaterialTheme.typography.bodySmall)
                                    }
                                    val speedLabel = liveDetail.formatSpeed()
                                    if (speedLabel != "Calculando...") {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "· $speedLabel",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = { viewModel.clearSelectedBus() },
                                    modifier = Modifier.size(22.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.action_close),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            // Direction of travel (Sentido)
                            if (!liveDetail.directionLabel.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(5.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.NavigateNext,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = liveDetail.directionLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.secondary,
                                        maxLines = 1,
                                        modifier = Modifier.basicMarquee()
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(3.dp))

                            // Distance relative to selected stop (or nearest stop to user)
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(
                                    imageVector = Icons.Default.NearMe,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .size(14.dp)
                                        .padding(top = 1.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Column {
                                    if (state.selectedReferenceStop != null || state.userLocation != null) {
                                        if (liveDetail.distanceToUserStopMeters != null) {
                                            Text(
                                                text = liveDetail.formatUserStopDistance(),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            val stopLabel = state.selectedReferenceStop?.let { selStop ->
                                                listOfNotNull(
                                                    liveDetail.userNearestStopName ?: selStop.name,
                                                    selStop.directionLabel?.takeIf { it.isNotBlank() }
                                                ).joinToString(" · ")
                                            } ?: liveDetail.userNearestStopName
                                            if (!stopLabel.isNullOrBlank()) {
                                                Text(
                                                    text = stopLabel,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    modifier = Modifier.basicMarquee()
                                                )
                                            }
                                        } else {
                                            Text(
                                                text = stringResource(R.string.map_bus_card_calculating_stop),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    } else {
                                        Text(
                                            text = stringResource(R.string.map_bus_card_gps_inactive_stop),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(3.dp))

                            // Estimated arrival time
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (state.selectedReferenceStop != null || state.userLocation != null) {
                                        liveDetail.formatEstimatedArrivalSummary()
                                    } else {
                                        stringResource(R.string.map_bus_card_gps_inactive_wait)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        // Left stack: Select Nearest Stop, Toggle Stops and Info buttons (Positioned cleanly at Bottom-Left, away from bus selector)
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Automatically Select Closest Bus Stop
            val hasUserLocation = state.userLocation != null
            FloatingActionButton(
                onClick = {
                    if (hasUserLocation) {
                        viewModel.selectNearestStopToUser()
                    }
                },
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = if (hasUserLocation) MaterialTheme.colorScheme.primary else Color.Gray.copy(alpha = 0.5f),
                shape = fabShape,
                elevation = fabElevation,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.NearMe,
                    contentDescription = stringResource(R.string.map_select_nearest_stop)
                )
            }

            // Toggle Stops
            FloatingActionButton(
                onClick = { viewModel.toggleStops() },
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = if (state.showStops) MaterialTheme.colorScheme.primary else Color.Gray,
                shape = fabShape,
                elevation = fabElevation,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = if (state.showStops) Icons.Default.Place else Icons.Default.VisibilityOff,
                    contentDescription = stringResource(R.string.map_toggle_stops)
                )
            }

        }

        // Floating Action Buttons (Right stack)
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Zoom In (+)
            FloatingActionButton(
                onClick = { mapActions.zoomIn() },
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
                shape = fabShape,
                elevation = fabElevation,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(R.string.action_zoom_in)
                )
            }

            // Zoom Out (-)
            FloatingActionButton(
                onClick = { mapActions.zoomOut() },
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
                shape = fabShape,
                elevation = fabElevation,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Remove,
                    contentDescription = stringResource(R.string.action_zoom_out)
                )
            }

            // Reset Map
            FloatingActionButton(
                onClick = { mapActions.resetMap() },
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
                shape = fabShape,
                elevation = fabElevation,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CenterFocusStrong,
                    contentDescription = stringResource(R.string.action_reset_map)
                )
            }

            // User Location
            FloatingActionButton(
                onClick = {
                    if (state.userLocation != null) {
                        mapActions.animateToLocation(
                            state.userLocation!!.latitude,
                            state.userLocation!!.longitude,
                            17.0
                        )
                    }

                    val fineGranted = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.ACCESS_FINE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
                    val coarseGranted = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED

                    if (fineGranted || coarseGranted) {
                        if (!viewModel.isLocationProviderEnabled()) {
                            Toast.makeText(
                                context,
                                context.getString(R.string.map_location_disabled),
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            viewModel.requestUserLocation { loc ->
                                mapActions.animateToLocation(loc.latitude, loc.longitude, 17.0)
                            }
                        }
                    } else {
                        locationPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                },
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.primary,
                shape = fabShape,
                elevation = fabElevation,
                modifier = Modifier.size(44.dp)
            ) {
                if (state.isLocatingUser) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.MyLocation,
                        contentDescription = stringResource(R.string.action_my_location)
                    )
                }
            }

            // Refresh Active Buses
            if (state.selectedLines.isNotEmpty()) {
                FloatingActionButton(
                    onClick = { viewModel.refreshActiveBuses() },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = fabShape,
                    elevation = fabElevation,
                    modifier = Modifier.size(48.dp)
                ) {
                    if (state.isLoadingBuses) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.map_reload_buses)
                        )
                    }
                }
            }
        }

        // Bottom Center Toasts (Active buses count, GPS loading indicator & Stop selection toast)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 22.dp, start = 72.dp, end = 72.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Stop selected in-app toast
            AnimatedVisibility(
                visible = state.stopToastMessage != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
                    shape = RoundedCornerShape(20.dp),
                    shadowElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Place,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = state.stopToastMessage ?: "",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }

            // Active buses toast (distinguishes connection/API errors from genuine 0 active buses)
            if (state.selectedLines.isNotEmpty() && !state.isLoadingRoute) {
                val showErrorStyle = !state.isLoadingBuses && (state.hasBusUpdateError || state.busesErrorMessage != null || !state.isNetworkAvailable)
                Surface(
                    color = if (showErrorStyle) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.96f)
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.95f)
                    },
                    shape = RoundedCornerShape(20.dp),
                    shadowElevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val totalBuses = state.activeBuses.size
                        val rampBuses = state.activeBuses.count { it.vehiculoRampa }
                        val linesCount = state.selectedLines.size
                        if (showErrorStyle) {
                            Icon(
                                imageVector = Icons.Default.CloudOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = when {
                                state.isLoadingBuses -> stringResource(R.string.map_updating_positions)
                                state.busesErrorMessage != null -> state.busesErrorMessage ?: ""
                                !state.isNetworkAvailable -> stringResource(R.string.map_no_internet_buses)
                                totalBuses == 0 -> {
                                    val unitLine = if (linesCount == 1) stringResource(R.string.map_unit_line_singular) else stringResource(R.string.map_unit_line_plural)
                                    stringResource(R.string.map_no_active_buses, linesCount, unitLine)
                                }
                                totalBuses == 1 -> {
                                    val unitLine = if (linesCount == 1) stringResource(R.string.map_unit_line_singular) else stringResource(R.string.map_unit_line_plural)
                                    val rampSuffix = if (rampBuses == 1) stringResource(R.string.map_with_ramp_suffix) else ""
                                    stringResource(R.string.map_one_active_bus, linesCount, unitLine, rampSuffix)
                                }
                                else -> {
                                    val unitLine = if (linesCount == 1) stringResource(R.string.map_unit_line_singular) else stringResource(R.string.map_unit_line_plural)
                                    stringResource(R.string.map_multiple_active_buses, totalBuses, linesCount, unitLine, rampBuses)
                                }
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (showErrorStyle) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }

            // GPS Location loading indicator
            AnimatedVisibility(
                visible = state.isLocatingUser,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f),
                    shape = RoundedCornerShape(20.dp),
                    shadowElevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.map_getting_gps),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }

        // Atribución de OpenStreetMap, siempre visible sobre el mapa
        OsmAttribution(modifier = Modifier.align(Alignment.BottomCenter))

        // Bottom Sheet Line Picker
        if (state.isLinePickerOpen) {
            LinePickerSheet(
                state = state,
                viewModel = viewModel,
                sheetState = sheetState,
                noOverscrollConnection = noOverscrollConnection,
                mapActions = mapActions
            )
        }

        // Bottom Sheet Nearby Lines (400m radius)
        if (state.isNearbySheetOpen) {
            NearbyLinesSheet(
                state = state,
                onDismiss = { viewModel.closeNearbySheet() },
                onRefresh = { viewModel.requestNearbyLines(state.userLocation) },
                onToggleLine = { lineCode -> viewModel.toggleLineByCode(lineCode) },
                onFocusStop = { match ->
                    viewModel.focusStopFromNearby(match)
                    mapActions.animateToLocation(
                        match.nearestStop.latitude,
                        match.nearestStop.longitude,
                        17.5
                    )
                }
            )
        }
    }
}
