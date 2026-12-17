package com.frscan.app.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.frscan.app.AppContainer
import com.frscan.app.BuildConfig
import com.frscan.app.IncomingSharePayload
import com.frscan.app.engine.UpdateCheckOutcome
import com.frscan.app.engine.UpdateChecker
import com.frscan.app.ui.screens.ChangelogScreen
import com.frscan.app.ui.screens.DocumentScreen
import com.frscan.app.ui.screens.HomeScreen
import com.frscan.app.ui.screens.SettingsScreen
import com.frscan.app.ui.screens.TrashScreen
import com.frscan.app.ui.screens.UpdateScreen
import com.frscan.app.ui.viewmodel.DocumentViewModel
import com.frscan.app.ui.viewmodel.HomeViewModel
import com.frscan.app.ui.viewmodel.SettingsViewModel
import com.frscan.app.ui.viewmodel.TrashViewModel
import kotlinx.coroutines.launch

private object Routes {
    const val HOME = "home"
    const val DOCUMENT = "document/{docId}?page={page}"
    const val SETTINGS = "settings"
    const val UPDATE = "update"
    const val CHANGELOG = "changelog"
    const val TRASH = "trash"

    fun document(docId: Long, initialPage: Int = 0) = "document/$docId?page=$initialPage"
}

private const val UPDATE_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
private const val UPDATE_SNOOZE_INTERVAL_MS = 24L * 60L * 60L * 1000L

@Composable
fun FrscanNavHost(
    container: AppContainer,
    isLocked: Boolean,
    pendingShortcutAction: String?,
    onConsumeShortcut: () -> Unit,
    pendingSharePayload: IncomingSharePayload?,
    onConsumeShare: () -> Unit
) {
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val prefs by container.prefsState.collectAsStateWithLifecycle()
    val availableUpdate by container.availableUpdate.collectAsStateWithLifecycle()
    val orientationNotice by container.orientationNotice.collectAsStateWithLifecycle()
    var checkedLaunchOnce by rememberSaveable { mutableStateOf(false) }
    var pendingUpdateNav by rememberSaveable { mutableStateOf(false) }
    val currentRoute = navController.currentBackStackEntryAsState().value?.destination?.route

    fun safePopBackStack() {
        val current = navController.currentBackStackEntry
        if (current?.lifecycle?.currentState == Lifecycle.State.RESUMED &&
            navController.previousBackStackEntry != null
        ) {
            navController.popBackStack()
        }
    }

    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dir = if (isRtl) -1 else 1

    // Ensure incoming share or shortcut lands on HomeScreen once unlocked
    LaunchedEffect(isLocked, pendingSharePayload, pendingShortcutAction) {
        if (!isLocked && (pendingSharePayload != null || pendingShortcutAction != null)) {
            navController.popBackStack(Routes.HOME, inclusive = false)
        }
    }

    // Silent background check for GitHub Release updates after DataStore loads (skipped if locked or Share)
    LaunchedEffect(prefs.isLoaded, isLocked) {
        if (!prefs.isLoaded || isLocked || checkedLaunchOnce || !prefs.autoCheckUpdates || pendingSharePayload != null) {
            return@LaunchedEffect
        }
        val now = System.currentTimeMillis()
        if (prefs.lastUpdateCheckMs > 0L && now - prefs.lastUpdateCheckMs < UPDATE_CHECK_INTERVAL_MS) {
            return@LaunchedEffect
        }

        val outcome = UpdateChecker.checkForUpdateDetailed(
            currentVersion = BuildConfig.VERSION_NAME,
            cachedEtag = prefs.updateEtag.takeIf { it.isNotBlank() }
        )
        // Marked only after the request completes, so a check cancelled by locking is retried on unlock
        checkedLaunchOnce = true
        when (outcome) {
            is UpdateCheckOutcome.Available -> {
                container.preferences.recordUpdateCheck(System.currentTimeMillis(), outcome.etag)
                val update = outcome.info
                val isSnoozed = update.versionTag == prefs.snoozedUpdateTag &&
                    (System.currentTimeMillis() - prefs.snoozedAtMs) < UPDATE_SNOOZE_INTERVAL_MS
                if (!isSnoozed) {
                    container.availableUpdate.value = update
                    pendingUpdateNav = true
                }
            }
            is UpdateCheckOutcome.UpToDate -> {
                container.preferences.recordUpdateCheck(System.currentTimeMillis(), outcome.etag)
            }
            is UpdateCheckOutcome.Failed -> Unit
        }
    }

    // Never yank the user out of an open document or editor: show the update once they are back on Home
    LaunchedEffect(pendingUpdateNav, currentRoute, isLocked, pendingSharePayload) {
        if (pendingUpdateNav && !isLocked && pendingSharePayload == null && currentRoute == Routes.HOME) {
            pendingUpdateNav = false
            if (container.availableUpdate.value != null) {
                navController.navigate(Routes.UPDATE) {
                    launchSingleTop = true
                }
            }
        }
    }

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
                    pdfImportEngine = container.pdfImportEngine,
                    orientationNotice = container.orientationNotice,
                    textReader = container.textReader
                )
            )
            HomeScreen(
                viewModel = vm,
                storage = container.storage,
                isLocked = isLocked,
                pendingShortcutAction = pendingShortcutAction,
                onConsumeShortcut = onConsumeShortcut,
                pendingSharePayload = pendingSharePayload,
                onConsumeShare = onConsumeShare,
                onOpenDocument = { docId, initialPage ->
                    navController.navigate(Routes.document(docId, initialPage)) {
                        launchSingleTop = true
                    }
                },
                onOpenSettings = {
                    navController.navigate(Routes.SETTINGS) {
                        launchSingleTop = true
                    }
                }
            )
        }

        composable(
            route = Routes.DOCUMENT,
            arguments = listOf(
                navArgument("docId") { type = NavType.LongType },
                navArgument("page") {
                    type = NavType.IntType
                    defaultValue = 0
                }
            )
        ) { backStackEntry ->
            val docId = backStackEntry.arguments?.getLong("docId") ?: return@composable
            val initialPage = backStackEntry.arguments?.getInt("page") ?: 0
            val vm: DocumentViewModel = viewModel(
                factory = DocumentViewModel.Factory(
                    docId = docId,
                    repository = container.repository,
                    exportEngine = container.exportEngine,
                    preferences = container.preferences,
                    prefsState = container.prefsState,
                    orientationNotice = container.orientationNotice,
                    textReader = container.textReader
                )
            )
            DocumentScreen(
                viewModel = vm,
                storage = container.storage,
                prefs = prefs,
                initialPage = initialPage,
                orientationNotice = orientationNotice?.takeIf { it.docId == docId },
                onOrientationNoticeShown = { shown ->
                    container.orientationNotice.compareAndSet(shown, null)
                },
                onOpenDocument = { newDocId ->
                    navController.navigate(Routes.document(newDocId))
                },
                onBack = { safePopBackStack() }
            )
        }

        composable(Routes.SETTINGS) {
            val vm: SettingsViewModel = viewModel(
                factory = SettingsViewModel.Factory(
                    repository = container.repository,
                    preferences = container.preferences,
                    prefsState = container.prefsState,
                    backupManager = container.backupManager,
                    uriStreams = container.uriStreams,
                    saveFolder = container.saveFolder,
                    autoBackup = container.autoBackup
                )
            )
            SettingsScreen(
                viewModel = vm,
                onOpenTrash = {
                    navController.navigate(Routes.TRASH) {
                        launchSingleTop = true
                    }
                },
                onUpdateAvailable = { info ->
                    container.availableUpdate.value = info
                    navController.navigate(Routes.UPDATE) {
                        launchSingleTop = true
                    }
                },
                onOpenChangelog = {
                    navController.navigate(Routes.CHANGELOG) {
                        launchSingleTop = true
                    }
                },
                onBack = { safePopBackStack() }
            )
        }

        composable(Routes.TRASH) {
            val vm: TrashViewModel = viewModel(factory = TrashViewModel.Factory(container.repository))
            TrashScreen(
                viewModel = vm,
                onBack = { safePopBackStack() }
            )
        }

        composable(Routes.CHANGELOG) {
            ChangelogScreen(
                onBack = { safePopBackStack() }
            )
        }

        composable(Routes.UPDATE) {
            val update = availableUpdate
            if (update != null) {
                UpdateScreen(
                    update = update,
                    downloader = container.updateDownloader,
                    onSnoozeAndClose = {
                        scope.launch {
                            container.preferences.snoozeUpdate(
                                tag = update.versionTag,
                                nowMs = System.currentTimeMillis()
                            )
                        }
                        container.availableUpdate.value = null
                        safePopBackStack()
                    }
                )
            } else {
                LaunchedEffect(Unit) {
                    safePopBackStack()
                }
            }
        }
    }
}
