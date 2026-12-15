package com.nesktf.guemaps.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nesktf.guemaps.R
import com.nesktf.guemaps.ui.balance.BalanceScreen
import com.nesktf.guemaps.ui.balance.BalanceViewModel
import com.nesktf.guemaps.ui.map.MapScreen
import com.nesktf.guemaps.ui.map.MapViewModel
import com.nesktf.guemaps.ui.splash.SplashScreen
import com.nesktf.guemaps.ui.theme.WhiteStatusBarIcons
import kotlinx.coroutines.delay

enum class AppDestination {
    MAP,
    BALANCE
}

@Composable
fun AppNavigation(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var isSplashFinished by rememberSaveable { mutableStateOf(false) }
    var currentSplashTask by remember { mutableStateOf(context.getString(R.string.splash_task_init)) }

    // Smooth startup tasks simulation coordinating ViewModel loading
    LaunchedEffect(Unit) {
        if (!isSplashFinished) {
            currentSplashTask = context.getString(R.string.splash_task_init)
            delay(280)
            currentSplashTask = context.getString(R.string.splash_task_routes)
            delay(420)
            currentSplashTask = context.getString(R.string.splash_task_ready)
            delay(180)
            isSplashFinished = true
        }
    }

    Crossfade(targetState = isSplashFinished, label = "AppSplashCrossfade") { ready ->
        if (!ready) {
            SplashScreen(currentTaskText = currentSplashTask, modifier = modifier)
        } else {
            MainAppContent(modifier = modifier)
        }
    }
}

@Composable
private fun MainAppContent(
    modifier: Modifier = Modifier
) {
    // Shared or scoped ViewModels initialized when main content is displayed
    val mapViewModel: MapViewModel = viewModel()
    val balanceViewModel: BalanceViewModel = viewModel()

    // El mapa es la pantalla principal. Saldo se abre desde la barra superior y vuelve al mapa.
    var currentDestination by rememberSaveable { mutableStateOf(AppDestination.MAP) }

    BackHandler(enabled = currentDestination == AppDestination.BALANCE) {
        currentDestination = AppDestination.MAP
    }

    // Los íconos de la barra de estado se ven blancos sobre la barra superior azul.
    WhiteStatusBarIcons()
    Scaffold(
        topBar = {
            when (currentDestination) {
                AppDestination.MAP -> SaetaTopBar(
                    title = stringResource(id = R.string.topbar_title_map),
                    actions = {
                        IconButton(onClick = { currentDestination = AppDestination.BALANCE }) {
                            Icon(
                                imageVector = Icons.Default.CreditCard,
                                contentDescription = stringResource(id = R.string.nav_balance),
                                tint = Color.White
                            )
                        }
                    }
                )
                AppDestination.BALANCE -> SaetaTopBar(
                    title = stringResource(id = R.string.nav_balance),
                    onBack = { currentDestination = AppDestination.MAP }
                )
            }
        },
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        when (currentDestination) {
            AppDestination.MAP -> {
                MapScreen(
                    viewModel = mapViewModel,
                    modifier = Modifier.padding(innerPadding)
                )
            }
            AppDestination.BALANCE -> {
                BalanceScreen(
                    viewModel = balanceViewModel,
                    modifier = Modifier.padding(innerPadding)
                )
            }
        }
    }
}
