package dev.auriya.app.ui.navigation

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.auriya.app.data.AppPrefs
import dev.auriya.app.data.DarkThemeMode
import dev.auriya.app.data.NavMode
import dev.auriya.app.data.NavType
import dev.auriya.app.data.SUPPORT_SETTLE_DELAY_MS
import dev.auriya.app.data.shouldShowSupportReminder
import dev.auriya.app.data.update.AUTO_UPDATE_COOLDOWN_MS
import dev.auriya.app.data.update.OtaSheetState
import dev.auriya.app.data.update.OtaUpdateManager
import dev.auriya.app.discord.DiscordAuthManager
import dev.auriya.app.ui.components.AuriyaBottomBar
import dev.auriya.app.ui.components.AuriyaLoadingIndicator
import dev.auriya.app.ui.components.AuriyaMotion
import dev.auriya.app.ui.components.AuriyaNavItem
import dev.auriya.app.ui.components.BackgroundExemptionBottomSheet
import dev.auriya.app.ui.components.SupportReminderBottomSheet
import dev.auriya.app.ui.components.isIgnoringBatteryOptimizations
import dev.auriya.app.ui.components.recordBackdrop
import dev.auriya.app.ui.config.ConfigScreen
import dev.auriya.app.ui.games.GameProfileScreen
import dev.auriya.app.ui.games.GamesPane
import dev.auriya.app.ui.games.GamesScreen
import dev.auriya.app.ui.home.HomeScreen
import dev.auriya.app.ui.record.RecordScreen
import dev.auriya.app.ui.settings.AboutScreen
import dev.auriya.app.ui.settings.AppearanceScreen
import dev.auriya.app.ui.settings.LanguageScreen
import dev.auriya.app.ui.settings.SettingsScreen
import dev.auriya.app.ui.setup.SetupScreen
import dev.auriya.app.ui.update.OtaSheetMode
import dev.auriya.app.ui.update.OtaUpdateBottomSheet
import dev.auriya.app.ui.update.UpdateChannelBottomSheet
import dev.auriya.app.viewmodel.ThemeViewModel
import dev.auriya.app.viewmodel.UiViewModel
import dev.auriya.shared.model.GameProfile
import kotlinx.coroutines.delay

enum class NavigationTab(
    val titleRes: Int,
    val icon: ImageVector,
) {
    HOME(dev.auriya.app.R.string.nav_home, Icons.Filled.Home),
    GAMES(dev.auriya.app.R.string.nav_games, Icons.Filled.SportsEsports),
    RECORD(dev.auriya.app.R.string.nav_record, Icons.Filled.Analytics),
    CONFIG(dev.auriya.app.R.string.nav_config, Icons.Filled.Tune),
}

internal enum class SubScreen { None, Language, About, Appearance, Settings }

private const val BATTERY_PROMPT_SNOOZE_MS = 7L * 24L * 60L * 60L * 1000L

private sealed interface AppRoute {
    data object Main : AppRoute

    data class GameDetail(
        val profile: GameProfile,
    ) : AppRoute

    data object Appearance : AppRoute

    data object Language : AppRoute

    data object About : AppRoute

    data object Settings : AppRoute
}

@Composable
fun AuriyaNavigation(
    viewModel: UiViewModel,
    themeViewModel: ThemeViewModel,
) {
    val context = LocalContext.current
    var activeTab by rememberSaveable { mutableStateOf(NavigationTab.HOME) }
    var editingGameProfile by remember { mutableStateOf<GameProfile?>(null) }
    var selectedGameProfile by remember { mutableStateOf<GameProfile?>(null) }
    var subScreen by rememberSaveable { mutableStateOf(SubScreen.None) }
    val saveableStateHolder = rememberSaveableStateHolder()
    val themePrefs by themeViewModel.prefs.collectAsStateWithLifecycle()
    val governors by viewModel.availableGovernors.collectAsStateWithLifecycle()
    val supportedRefreshRates by viewModel.supportedRefreshRates.collectAsStateWithLifecycle()
    val gameList by viewModel.gameList.collectAsStateWithLifecycle()
    val thermalAvailable by viewModel.thermalAvailable.collectAsStateWithLifecycle()

    when {
        editingGameProfile != null -> BackHandler { editingGameProfile = null }
        selectedGameProfile != null -> BackHandler { selectedGameProfile = null }
        subScreen == SubScreen.Language -> BackHandler { subScreen = SubScreen.Appearance }
        subScreen in listOf(SubScreen.Appearance, SubScreen.About) -> BackHandler { subScreen = SubScreen.Settings }
        subScreen == SubScreen.Settings -> BackHandler { subScreen = SubScreen.None }
        activeTab != NavigationTab.HOME -> BackHandler { activeTab = NavigationTab.HOME }
    }

    val prefs = themePrefs
    val screenState =
        when {
            prefs == null -> 0
            !prefs.isSetupCompleted -> 1
            else -> 2
        }

    Crossfade(
        targetState = screenState,
        animationSpec = tween(500, easing = EaseInOutCubic),
        label = "AppScreenTransition",
    ) { state ->
        when (state) {
            0 -> {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    contentAlignment = Alignment.Center,
                ) {
                    AuriyaLoadingIndicator(size = 96.dp)
                }
            }

            1 -> {
                SetupScreen(
                    viewModel = viewModel,
                    themeViewModel = themeViewModel,
                    onFinished = {
                        AppPrefs.getInstance(context).beginUpdateChannelSetup()
                        themeViewModel.setSetupCompleted(true)
                    },
                )
            }

            2 -> {
                val lifecycle = LocalLifecycleOwner.current.lifecycle
                val appPrefs = remember(context) { AppPrefs.getInstance(context) }
                val updateManager = remember(context) { OtaUpdateManager.getInstance(context) }
                val updateChannelSetupPending by appPrefs.updateChannelSetupPending.collectAsStateWithLifecycle()
                val updateChannel by appPrefs.updateChannel.collectAsStateWithLifecycle()
                val notifPermissionLauncher =
                    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
                var sessionStartupDone by rememberSaveable { mutableStateOf(false) }
                var startupAvailableUpdate by remember { mutableStateOf<OtaSheetState.Available?>(null) }
                var showBatteryExemptionPrompt by rememberSaveable { mutableStateOf(false) }
                var pendingBatteryPromptAfterOta by rememberSaveable { mutableStateOf(false) }
                var showSupportReminder by rememberSaveable { mutableStateOf(false) }
                var showUpdateChannelDialog by rememberSaveable { mutableStateOf(false) }
                val isHomeIdle by
                    rememberUpdatedState(
                        activeTab == NavigationTab.HOME &&
                            subScreen == SubScreen.None &&
                            editingGameProfile == null &&
                            selectedGameProfile == null,
                    )

                LaunchedEffect(updateChannelSetupPending, showUpdateChannelDialog) {
                    if (updateChannelSetupPending && !showUpdateChannelDialog) {
                        showUpdateChannelDialog = true
                        return@LaunchedEffect
                    }
                    if (updateChannelSetupPending) return@LaunchedEffect
                    if (sessionStartupDone) return@LaunchedEffect
                    sessionStartupDone = true
                    val launchNow = System.currentTimeMillis()
                    val supportSnapshot = appPrefs.recordAppLaunchAndReadSupportSnapshot(launchNow)
                    if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                        !appPrefs.hasAskedNotificationPermission()
                    ) {
                        appPrefs.markNotificationPermissionAsked()
                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }

                    delay(1_400L)
                    // Defer PackageManager scan until after the initial frame settles.
                    viewModel.loadInstalledApps(context.packageManager)
                    val otaNow = System.currentTimeMillis()
                    val discordAuth = DiscordAuthManager.getInstance(context)
                    val needsBatteryPrompt =
                        !isIgnoringBatteryOptimizations(context) &&
                            (!appPrefs.isBatteryExemptionSnoozed(otaNow) || discordAuth.isFgsBlockedWarning())
                    if (!appPrefs.isOtaSnoozed(otaNow)) {
                        val available =
                            if (appPrefs.shouldAutoCheckOta(otaNow, AUTO_UPDATE_COOLDOWN_MS)) {
                                updateManager.checkForUpdates(force = false) as? OtaSheetState.Available
                            } else {
                                updateManager.evaluateCachedRelease()
                            }
                        if (available != null) {
                            pendingBatteryPromptAfterOta = needsBatteryPrompt
                            startupAvailableUpdate = available
                            return@LaunchedEffect
                        }
                    }

                    if (needsBatteryPrompt && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        showBatteryExemptionPrompt = true
                        return@LaunchedEffect
                    }

                    delay(SUPPORT_SETTLE_DELAY_MS)
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        shouldShowSupportReminder(supportSnapshot, System.currentTimeMillis(), isHomeIdle)
                    ) {
                        showSupportReminder = true
                    }
                }

                if (showUpdateChannelDialog) {
                    UpdateChannelBottomSheet(
                        selected = updateChannel,
                        onSelect = { channel ->
                            appPrefs.setUpdateChannel(channel)
                        },
                        onDismiss = { showUpdateChannelDialog = false },
                        dismissible = !updateChannelSetupPending,
                    )
                }

                startupAvailableUpdate?.let { available ->
                    OtaUpdateBottomSheet(
                        initialAvailable = available,
                        mode = OtaSheetMode.UPDATE_PROMPT,
                        onDismiss = {
                            startupAvailableUpdate = null
                            if (pendingBatteryPromptAfterOta) {
                                pendingBatteryPromptAfterOta = false
                                showBatteryExemptionPrompt = true
                            }
                        },
                    )
                }

                if (showBatteryExemptionPrompt && startupAvailableUpdate == null) {
                    BackgroundExemptionBottomSheet(
                        onAllowedOrDismissed = {
                            DiscordAuthManager.getInstance(context).setFgsBlockedWarning(false)
                            showBatteryExemptionPrompt = false
                        },
                        onSnooze = {
                            appPrefs.snoozeBatteryExemptionUntil(
                                System.currentTimeMillis() + BATTERY_PROMPT_SNOOZE_MS,
                            )
                            showBatteryExemptionPrompt = false
                        },
                    )
                }

                if (showSupportReminder && startupAvailableUpdate == null && !showBatteryExemptionPrompt) {
                    SupportReminderBottomSheet(
                        onSupportClicked = {
                            appPrefs.dismissSupportPromptForever()
                            showSupportReminder = false
                        },
                        onSnooze = {
                            appPrefs.recordSupportPromptSnoozed(System.currentTimeMillis())
                            showSupportReminder = false
                        },
                    )
                }

                val currentRoute =
                    when {
                        editingGameProfile != null -> AppRoute.GameDetail(editingGameProfile!!)
                        subScreen == SubScreen.Appearance -> AppRoute.Appearance
                        subScreen == SubScreen.Language -> AppRoute.Language
                        subScreen == SubScreen.About -> AppRoute.About
                        subScreen == SubScreen.Settings -> AppRoute.Settings
                        else -> AppRoute.Main
                    }

                Box(
                    modifier = Modifier.fillMaxSize(),
                ) {
                    AnimatedContent(
                        targetState = currentRoute,
                        transitionSpec = {
                            if (targetState is AppRoute.Main) {
                                (
                                    scaleIn(
                                        initialScale = AuriyaMotion.RECEDE_SCALE,
                                        animationSpec =
                                            tween(
                                                AuriyaMotion.ROUTE_CLOSE_MILLIS,
                                                easing = AuriyaMotion.RouteCloseEasing,
                                            ),
                                    ) +
                                        fadeIn(
                                            animationSpec =
                                                tween(
                                                    durationMillis = 320,
                                                    easing = AuriyaMotion.RouteCloseEasing,
                                                ),
                                        )
                                ).togetherWith(
                                    (
                                        slideOutHorizontally(
                                            targetOffsetX = { it },
                                            animationSpec =
                                                tween(
                                                    AuriyaMotion.ROUTE_CLOSE_MILLIS,
                                                    easing = AuriyaMotion.RouteCloseEasing,
                                                ),
                                        ) +
                                            fadeOut(
                                                animationSpec =
                                                    tween(
                                                        durationMillis = 280,
                                                        easing = AuriyaMotion.RouteCloseEasing,
                                                    ),
                                            )
                                    ),
                                )
                            } else {
                                (
                                    slideInHorizontally(
                                        initialOffsetX = { it },
                                        animationSpec = AuriyaMotion.RouteEnterSlideSpring,
                                    ) +
                                        fadeIn(animationSpec = tween(220))
                                ).togetherWith(
                                    (
                                        scaleOut(
                                            targetScale = AuriyaMotion.RECEDE_SCALE,
                                            animationSpec = AuriyaMotion.RecedeScaleSpring,
                                        ) +
                                            fadeOut(animationSpec = tween(220))
                                    ),
                                )
                            }
                        },
                        label = "SubScreenForwardDepthTransition",
                    ) { route ->
                        when (route) {
                            is AppRoute.GameDetail -> {
                                val current = editingGameProfile ?: route.profile
                                val isExisting = gameList.games.any { it.packageName == current.packageName }
                                GameProfileScreen(
                                    game = current,
                                    governorOptions = governors,
                                    supportedRefreshRates = supportedRefreshRates,
                                    isExistingProfile = isExisting,
                                    thermalAvailable = thermalAvailable,
                                    onDismiss = { editingGameProfile = null },
                                    onSave = { updated ->
                                        editingGameProfile = updated
                                        viewModel.addGame(updated)
                                    },
                                    onRemove =
                                        if (isExisting) {
                                            {
                                                editingGameProfile = null
                                                viewModel.removeGame(current.packageName)
                                            }
                                        } else {
                                            null
                                        },
                                )
                            }

                            AppRoute.Appearance -> {
                                AppearanceScreen(
                                    themeViewModel = themeViewModel,
                                    onDismiss = { subScreen = SubScreen.Settings },
                                    onNavigateToLanguage = { subScreen = SubScreen.Language },
                                )
                            }

                            AppRoute.Language -> {
                                LanguageScreen(
                                    onDismiss = { subScreen = SubScreen.Appearance },
                                )
                            }

                            AppRoute.About -> {
                                AboutScreen(
                                    onDismiss = { subScreen = SubScreen.Settings },
                                )
                            }

                            AppRoute.Settings -> {
                                SettingsScreen(
                                    viewModel = viewModel,
                                    onNavigateBack = { subScreen = SubScreen.None },
                                    onNavigateToAppearance = { subScreen = SubScreen.Appearance },
                                    onNavigateToAbout = { subScreen = SubScreen.About },
                                    onResetOobe = { themeViewModel.setSetupCompleted(false) },
                                )
                            }

                            AppRoute.Main -> {
                                val homeTitle =
                                    androidx.compose.ui.res
                                        .stringResource(NavigationTab.HOME.titleRes)
                                val gamesTitle =
                                    androidx.compose.ui.res
                                        .stringResource(NavigationTab.GAMES.titleRes)
                                val recordTitle =
                                    androidx.compose.ui.res
                                        .stringResource(NavigationTab.RECORD.titleRes)
                                val configTitle =
                                    androidx.compose.ui.res
                                        .stringResource(NavigationTab.CONFIG.titleRes)
                                val navItems =
                                    remember(homeTitle, gamesTitle, recordTitle, configTitle) {
                                        listOf(
                                            AuriyaNavItem(homeTitle, NavigationTab.HOME.icon),
                                            AuriyaNavItem(gamesTitle, NavigationTab.GAMES.icon),
                                            AuriyaNavItem(recordTitle, NavigationTab.RECORD.icon),
                                            AuriyaNavItem(configTitle, NavigationTab.CONFIG.icon),
                                        )
                                    }
                                val selectedIndex = NavigationTab.entries.indexOf(activeTab)
                                val navMode = themePrefs?.navMode ?: NavMode.STANDARD
                                val navType = themePrefs?.navType ?: NavType.LEGACY
                                val cornerRadius = themePrefs?.cornerRadius ?: 24
                                val showBottomBar = editingGameProfile == null && selectedGameProfile == null && subScreen == SubScreen.None
                                val backdropLayer = rememberGraphicsLayer()

                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    AnimatedContent(
                                        targetState = activeTab,
                                        modifier = Modifier.fillMaxSize().recordBackdrop(backdropLayer),
                                        transitionSpec = {
                                            val targetIndex = NavigationTab.entries.indexOf(targetState)
                                            val initialIndex = NavigationTab.entries.indexOf(initialState)
                                            val isForward = targetIndex > initialIndex
                                            if (isForward) {
                                                (
                                                    slideInHorizontally(
                                                        animationSpec = AuriyaMotion.TabSlideSpring,
                                                        initialOffsetX = { fullWidth -> (fullWidth * 0.14f).toInt() },
                                                    ) + fadeIn(animationSpec = tween(220, easing = EaseOutCubic))
                                                ).togetherWith(
                                                    slideOutHorizontally(
                                                        animationSpec = AuriyaMotion.TabSlideSpring,
                                                        targetOffsetX = { fullWidth -> -(fullWidth * 0.14f).toInt() },
                                                    ) + fadeOut(animationSpec = tween(170, easing = EaseInCubic)),
                                                )
                                            } else {
                                                (
                                                    slideInHorizontally(
                                                        animationSpec = AuriyaMotion.TabSlideSpring,
                                                        initialOffsetX = { fullWidth -> -(fullWidth * 0.14f).toInt() },
                                                    ) + fadeIn(animationSpec = tween(220, easing = EaseOutCubic))
                                                ).togetherWith(
                                                    slideOutHorizontally(
                                                        animationSpec = AuriyaMotion.TabSlideSpring,
                                                        targetOffsetX = { fullWidth -> (fullWidth * 0.14f).toInt() },
                                                    ) + fadeOut(animationSpec = tween(170, easing = EaseInCubic)),
                                                )
                                            }
                                        },
                                        label = "TabSharedAxisTransition",
                                    ) { currentTab ->
                                        saveableStateHolder.SaveableStateProvider(currentTab) {
                                            when (currentTab) {
                                                NavigationTab.HOME -> {
                                                    HomeScreen(
                                                        viewModel = viewModel,
                                                        onNavigateToGames = { activeTab = NavigationTab.GAMES },
                                                        onNavigateToSettings = { subScreen = SubScreen.Settings },
                                                    )
                                                }

                                                NavigationTab.GAMES -> {
                                                    val current = selectedGameProfile
                                                    if (current != null) {
                                                        val isExisting = gameList.games.any { it.packageName == current.packageName }
                                                        GameProfileScreen(
                                                            game = current,
                                                            governorOptions = governors,
                                                            supportedRefreshRates = supportedRefreshRates,
                                                            isExistingProfile = isExisting,
                                                            thermalAvailable = thermalAvailable,
                                                            onDismiss = { selectedGameProfile = null },
                                                            onSave = { updated ->
                                                                selectedGameProfile = updated
                                                                viewModel.addGame(updated)
                                                            },
                                                            onRemove =
                                                                if (isExisting) {
                                                                    {
                                                                        selectedGameProfile = null
                                                                        viewModel.removeGame(current.packageName)
                                                                    }
                                                                } else {
                                                                    null
                                                                },
                                                        )
                                                    } else {
                                                        GamesPane(
                                                            viewModel = viewModel,
                                                            onEditGame = { selectedGameProfile = it },
                                                        )
                                                    }
                                                }

                                                NavigationTab.RECORD -> {
                                                    RecordScreen(
                                                        viewModel = viewModel,
                                                    )
                                                }

                                                NavigationTab.CONFIG -> {
                                                    ConfigScreen(
                                                        viewModel = viewModel,
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (showBottomBar) {
                                        Box(
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .align(Alignment.BottomCenter),
                                        ) {
                                            AuriyaBottomBar(
                                                items = navItems,
                                                selectedIndex = selectedIndex,
                                                onSelect = { activeTab = NavigationTab.entries[it] },
                                                mode = navMode,
                                                type = navType,
                                                cornerRadius = cornerRadius,
                                                backdropLayer = backdropLayer,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
