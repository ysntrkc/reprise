package com.reprise.app.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import com.reprise.app.AppContainer
import com.reprise.app.screen

internal const val SETTINGS_EXPORT = "settings/export"
internal const val SETTINGS_DATA = "settings/data"

internal fun NavGraphBuilder.dataToolDestinations(
    container: AppContainer,
    nav: NavHostController,
    deletion: AccountDeletionViewModel,
    belowTopBar: @Composable () -> Unit,
    onColumnMapVisibilityChange: (Boolean) -> Unit,
) {
    val back: () -> Unit = { nav.popBackStack() }
    screen(SETTINGS_EXPORT) {
        val model = viewModel { ExportImportViewModel(container.exportApi) { container.scheduler.syncNow() } }
        if (model.columnsToMap.isNotEmpty()) {
            DisposableEffect(Unit) {
                onColumnMapVisibilityChange(true)
                onDispose { onColumnMapVisibilityChange(false) }
            }
        }
        ExportImportScreen(model, container.online, back, belowTopBar)
    }
    screen(SETTINGS_DATA) {
        YourDataScreen(deletion, container.exportApi, container.online, back, belowTopBar)
    }
}
