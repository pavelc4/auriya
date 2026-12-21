package dev.auriya.app.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.auriya.app.R
import dev.auriya.app.data.AppPrefs
import dev.auriya.app.data.update.UpdateChannel
import dev.auriya.app.ui.components.AuriyaPullToRefreshIndicator
import dev.auriya.app.ui.components.LocalAuriyaHaptics
import dev.auriya.app.ui.components.ProfilePickerBottomSheet
import dev.auriya.app.ui.components.rememberExpandedSheetState
import dev.auriya.app.ui.update.UpdateChannelBottomSheet
import dev.auriya.app.ui.components.rememberRevealSeenState
import dev.auriya.app.ui.components.revealOnAppear
import dev.auriya.app.ui.home.components.*
import dev.auriya.app.ui.theme.ExpTitleTypography
import dev.auriya.app.viewmodel.UiViewModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: UiViewModel,
    onNavigateToGames: () -> Unit,
    onNavigateToSettings: () -> Unit = {},
) {
    val systemInfo by viewModel.systemInfo.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val appPrefs = remember(context) { AppPrefs.getInstance(context) }
    val updateChannel by appPrefs.updateChannel.collectAsStateWithLifecycle()
    val gameList by viewModel.gameList.collectAsStateWithLifecycle()
    val isDaemonRunning = systemInfo.pid != null && systemInfo.pid != "null"
    val uriHandler = LocalUriHandler.current
    val haptics = LocalAuriyaHaptics.current
    var showProfileSheet by remember { mutableStateOf(false) }
    val profileSheetState = rememberExpandedSheetState()

    var isRefreshing by remember { mutableStateOf(false) }
    var refreshEpoch by remember { mutableIntStateOf(0) }
    val refreshState = rememberPullToRefreshState()
    var showInfoSheet by remember { mutableStateOf(false) }
    var showUpdateChannelSheet by remember { mutableStateOf(false) }
    val infoSheetState = rememberExpandedSheetState()

    if (showProfileSheet) {
        ProfilePickerBottomSheet(
            selectedProfile = systemInfo.profile,
            onSelect = { mode ->
                viewModel.updateProfile(mode)
            },
            onDismiss = { showProfileSheet = false },
            sheetState = profileSheetState,
        )
    }

    if (showInfoSheet) {
        AuriyaInfoBottomSheet(
            systemInfo = systemInfo,
            onDismiss = { showInfoSheet = false },
            sheetState = infoSheetState,
        )
    }

    if (showUpdateChannelSheet) {
        UpdateChannelBottomSheet(
            selected = updateChannel,
            onSelect = { appPrefs.setUpdateChannel(it) },
            onDismiss = { showUpdateChannelSheet = false },
        )
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        // --- 1. TOP PINNED HEADER AREA ---
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Auriya",
                style =
                    ExpTitleTypography.titleMedium.copy(
                        fontWeight = FontWeight.Black,
                        fontSize = 36.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
            )

            var gearSpinCount by remember { mutableIntStateOf(0) }
            val gearRotation by animateFloatAsState(
                targetValue = gearSpinCount * 45f,
                animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow),
                label = "settings-gear-nudge",
            )
            FilledIconButton(
                onClick = {
                    gearSpinCount += 1
                    haptics.click()
                    onNavigateToSettings()
                },
                shape = CircleShape,
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                modifier = Modifier.size(42.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = "Settings",
                    modifier =
                        Modifier
                            .size(22.dp)
                            .graphicsLayer { rotationZ = gearRotation },
                )
            }
        }

        // --- 2. FOREGROUND STACKED CARD SHEET ---
        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
            shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    isRefreshing = true
                    haptics.segment()
                    viewModel.refresh {
                        refreshEpoch += 1
                        isRefreshing = false
                        haptics.confirm()
                    }
                },
                state = refreshState,
                indicator = {
                    AuriyaPullToRefreshIndicator(
                        state = refreshState,
                        isRefreshing = isRefreshing,
                    )
                },
                modifier = Modifier.fillMaxSize(),
            ) {
                val density = LocalDensity.current
                val refreshHoldOffsetPx = with(density) { 72.dp.toPx() }
                val pullBaseOffsetPx = with(density) { 80.dp.toPx() }
                val maxPullOffsetPx = with(density) { 96.dp.toPx() }

                val holdOffsetPx = remember { Animatable(0f) }
                val widgetRefreshScale = remember { Animatable(1f) }
                val widgetRefreshAlpha = remember { Animatable(1f) }

                LaunchedEffect(isRefreshing, refreshEpoch, refreshHoldOffsetPx) {
                    coroutineScope {
                        if (isRefreshing) {
                            launch {
                                holdOffsetPx.animateTo(
                                    refreshHoldOffsetPx,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                            launch {
                                widgetRefreshAlpha.animateTo(
                                    0.76f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                            launch {
                                widgetRefreshScale.animateTo(
                                    0.985f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        } else {
                            launch {
                                holdOffsetPx.animateTo(
                                    0f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                            launch {
                                widgetRefreshAlpha.animateTo(
                                    1f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                            launch {
                                widgetRefreshScale.animateTo(
                                    1f,
                                    animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
                                )
                            }
                        }
                    }
                }

                // Read animated/pull state inside graphicsLayer to defer evaluation to Draw phase.
                val widgetRefreshModifier =
                    Modifier.graphicsLayer {
                        val s = widgetRefreshScale.value
                        scaleX = s
                        scaleY = s
                        alpha = widgetRefreshAlpha.value
                    }
                val revealState = rememberRevealSeenState()

                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val pullPx = (pullBaseOffsetPx * refreshState.distanceFraction).coerceIn(0f, maxPullOffsetPx)
                                translationY = maxOf(holdOffsetPx.value, pullPx)
                            }.padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(top = 16.dp, bottom = 124.dp),
                ) {
                    item(key = "home_hero_card", contentType = "hero") {
                        HomeHeroCard(
                            isDaemonRunning = isDaemonRunning,
                            systemInfo = systemInfo,
                            onInfoClick = { showInfoSheet = true },
                            modifier = Modifier.revealOnAppear("hero", revealState).then(widgetRefreshModifier),
                        )
                    }
                    item(key = "home_mini_metrics", contentType = "metrics_row") {
                        MiniMetricRow(
                            profile = systemInfo.profile,
                            gameCount = gameList.games.size,
                            onGamesClick = onNavigateToGames,
                            onProfileClick = { showProfileSheet = true },
                            modifier = Modifier.revealOnAppear("mini_metrics", revealState).then(widgetRefreshModifier),
                        )
                    }
                    item(key = "home_system_metrics", contentType = "metrics_list") {
                        SystemMetricsList(
                            systemInfo = systemInfo,
                            modifier = Modifier.revealOnAppear("system_metrics", revealState).then(widgetRefreshModifier),
                        )
                    }
                    item(key = "home_resources", contentType = "resources_group") {
                        Column(
                            modifier = Modifier.revealOnAppear("resources", revealState).then(widgetRefreshModifier),
                        ) {
                            HomeSectionHeader(title = stringResource(R.string.home_resources_section))
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                HomeLinkRow(
                                    iconVector = Icons.Filled.SystemUpdateAlt,
                                    title = stringResource(R.string.update_channel_build_type),
                                    subtitle = stringResource(
                                        if (updateChannel == UpdateChannel.STABLE) {
                                            R.string.update_channel_stable_home
                                        } else {
                                            R.string.update_channel_nightly_home
                                        },
                                    ),
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    onContainerColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    shape = RoundedCornerShape(24.dp),
                                    onClick = { showUpdateChannelSheet = true },
                                )
                                HomeLinkRow(
                                    iconVector = Icons.AutoMirrored.Outlined.MenuBook,
                                    title = stringResource(R.string.home_documentation),
                                    subtitle = stringResource(R.string.home_doc_desc),
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    onContainerColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    shape = RoundedCornerShape(24.dp),
                                    onClick = {
                                        uriHandler.openUri("https://auriya.pages.dev")
                                    },
                                )
                                HomeLinkRow(
                                    iconPainter = painterResource(R.drawable.ic_github),
                                    title = stringResource(R.string.home_github_star),
                                    subtitle = stringResource(R.string.home_github_star_desc),
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    onContainerColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    shape = RoundedCornerShape(24.dp),
                                    onClick = {
                                        uriHandler.openUri("https://github.com/Pavelc4/Auriya")
                                    },
                                )
                                HomeLinkRow(
                                    iconPainter = painterResource(R.drawable.ic_telegram),
                                    title = stringResource(R.string.home_telegram_channel),
                                    subtitle = stringResource(R.string.home_telegram_channel_desc),
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    onContainerColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    shape = RoundedCornerShape(24.dp),
                                    onClick = {
                                        uriHandler.openUri("https://t.me/pvlcply")
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
