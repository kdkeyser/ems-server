package io.konektis.ems.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import io.konektis.ems.EmsApplication
import io.konektis.ems.data.model.DayItem
import io.konektis.ems.data.todayTotals
import io.konektis.ems.ui.dashboard.DashboardScreen
import io.konektis.ems.ui.dashboard.DashboardViewModel
import io.konektis.ems.ui.day.DayScreen
import io.konektis.ems.ui.day.DayViewModel
import io.konektis.ems.ui.settings.SettingsScreen
import io.konektis.ems.ui.settings.SettingsViewModel

private inline fun <reified T : ViewModel> factory(crossinline create: () -> T) =
    object : ViewModelProvider.Factory {
        override fun <VM : ViewModel> create(modelClass: Class<VM>): VM {
            @Suppress("UNCHECKED_CAST")
            return create() as VM
        }
    }

@Composable
fun EmsNavHost(app: EmsApplication) {
    val navController = rememberNavController()

    val dashboardVm: DashboardViewModel = viewModel(factory = factory {
        DashboardViewModel(
            statusFlow    = app.component.statusWsClient.statusFlow,
            controlState  = app.component.controlWsClient.connectionState,
            mode          = app.component.controlWsClient.mode,
            canChangeMode = app.component.controlWsClient.canChangeMode,
            chargerControl = app.component.controlWsClient.chargerControl,
            chargerAmps   = app.component.controlWsClient.chargerAmps,
            carBattery    = app.component.controlWsClient.carBattery,
            today         = app.component.controlWsClient.run { todayTotals(connectionState, hasHistory, ask = ::askDay) },
            sendCommand   = { app.component.controlWsClient.send(it) }
        )
    })

    val settingsVm: SettingsViewModel = viewModel(factory = factory {
        SettingsViewModel(app.component.settingsRepository)
    })

    val connectionState by app.component.statusWsClient.connectionState.collectAsStateWithLifecycle()

    NavHost(navController, startDestination = "dashboard") {
        composable("dashboard") {
            DashboardScreen(
                vm = dashboardVm,
                connectionState = connectionState,
                onSettingsClick = { navController.navigate("settings") },
                onOpenDay = { item -> navController.navigate("day/$item") { launchSingleTop = true } },
            )
        }
        composable("day/{item}") { entry ->
            val vm: DayViewModel = viewModel(factory = factory {
                val control = app.component.controlWsClient
                DayViewModel(DayItem.valueOf(entry.arguments!!.getString("item")!!), control.connectionState, control.hasHistory, ask = control::askDay)
            })
            val day by vm.state.collectAsStateWithLifecycle()
            DayScreen(vm.item, day, vm::earlier, vm::later, vm::tryAgain, onBack = { navController.popBackStack() })
        }
        composable("settings") {
            SettingsScreen(vm = settingsVm, onBack = { navController.popBackStack() })
        }
    }
}
