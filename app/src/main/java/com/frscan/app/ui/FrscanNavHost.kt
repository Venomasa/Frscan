package com.frscan.app.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.frscan.app.AppContainer
import com.frscan.app.ui.screens.DocumentScreen
import com.frscan.app.ui.screens.HomeScreen
import com.frscan.app.ui.screens.SettingsScreen
import com.frscan.app.ui.viewmodel.DocumentViewModel
import com.frscan.app.ui.viewmodel.HomeViewModel
import com.frscan.app.ui.viewmodel.SettingsViewModel

private object Routes {
    const val HOME = "home"
    const val DOCUMENT = "document/{docId}"
    const val SETTINGS = "settings"

    fun document(docId: Long) = "document/$docId"
}

@Composable
fun FrscanNavHost(
    container: AppContainer,
    pendingShortcutAction: String?,
    onConsumeShortcut: () -> Unit
) {
    val navController = rememberNavController()
    val prefs by container.prefsState.collectAsState()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dir = if (isRtl) -1 else 1

    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        enterTransition = {
            slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { dir * (it * 0.25f).toInt() } +
                fadeIn(tween(220, easing = FastOutSlowInEasing))
        },
        exitTransition = {
            slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -dir * (it * 0.08f).toInt() } +
                fadeOut(tween(220, easing = FastOutSlowInEasing), targetAlpha = 0.94f)
        },
        popEnterTransition = {
            slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { -dir * (it * 0.08f).toInt() } +
                fadeIn(tween(200, easing = FastOutSlowInEasing), initialAlpha = 0.94f)
        },
        popExitTransition = {
            slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { dir * (it * 0.25f).toInt() } +
                fadeOut(tween(180, easing = FastOutSlowInEasing))
        }
    ) {
        composable(Routes.HOME) {
            val vm: HomeViewModel = viewModel(
                factory = HomeViewModel.Factory(
                    repository = container.repository,
                    preferences = container.preferences,
                    prefsState = container.prefsState,
                    exportEngine = container.exportEngine,
                    pdfImportEngine = container.pdfImportEngine
                )
            )
            HomeScreen(
                viewModel = vm,
                storage = container.storage,
                pendingShortcutAction = pendingShortcutAction,
                onConsumeShortcut = onConsumeShortcut,
                onOpenDocument = { docId -> navController.navigate(Routes.document(docId)) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
            )
        }

        composable(
            route = Routes.DOCUMENT,
            arguments = listOf(navArgument("docId") { type = NavType.LongType })
        ) { backStackEntry ->
            val docId = backStackEntry.arguments?.getLong("docId") ?: return@composable
            val vm: DocumentViewModel = viewModel(
                factory = DocumentViewModel.Factory(
                    docId = docId,
                    repository = container.repository,
                    exportEngine = container.exportEngine
                )
            )
            DocumentScreen(
                viewModel = vm,
                storage = container.storage,
                prefs = prefs,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.SETTINGS) {
            val vm: SettingsViewModel = viewModel(
                factory = SettingsViewModel.Factory(
                    repository = container.repository,
                    preferences = container.preferences,
                    prefsState = container.prefsState
                )
            )
            SettingsScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
