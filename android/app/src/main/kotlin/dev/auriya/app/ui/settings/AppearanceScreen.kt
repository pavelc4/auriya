package dev.auriya.app.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Dock
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RoundedCorner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.auriya.app.R
import dev.auriya.app.data.DarkThemeMode
import dev.auriya.app.data.NavMode
import dev.auriya.app.ui.components.ClickableSettingItem
import dev.auriya.app.ui.components.ExpressiveSelectableCard
import dev.auriya.app.ui.components.SettingsSubsection
import dev.auriya.app.ui.components.SwitchSettingItem
import dev.auriya.app.ui.components.animatedItemShapeFor
import dev.auriya.app.ui.components.itemShapeFor
import dev.auriya.app.ui.components.monetCardColor
import dev.auriya.app.ui.components.rememberSyncedSliderState
import dev.auriya.app.ui.theme.GoogleSansRounded
import kotlin.math.PI
import kotlin.math.sin
import dev.auriya.app.util.LocaleHelper
import dev.auriya.app.viewmodel.ThemeViewModel

@Composable
fun AppearanceScreen(
    themeViewModel: ThemeViewModel,
    onDismiss: () -> Unit,
    onNavigateToLanguage: () -> Unit = {},
) {
    val prefs by themeViewModel.prefs.collectAsStateWithLifecycle()
    val currentPrefs = prefs ?: return
    var showCornerRadiusScreen by remember { mutableStateOf(false) }

    if (showCornerRadiusScreen) {
        BackHandler {
            showCornerRadiusScreen = false
        }
        AdjustCornerRadiusScreen(
            cornerRadius = currentPrefs.cornerRadius,
            onCornerRadiusChange = themeViewModel::setCornerRadius,
            onDismiss = { showCornerRadiusScreen = false },
        )
        return
    }

    val isSystemDark = isSystemInDarkTheme()
    val isDarkActive =
        when (currentPrefs.darkThemeMode) {
            DarkThemeMode.FOLLOW_SYSTEM -> isSystemDark
            DarkThemeMode.LIGHT -> false
            DarkThemeMode.DARK -> true
        }

    val isFloating = currentPrefs.navMode == NavMode.FLOATING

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
                    .padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledIconButton(
                onClick = onDismiss,
                shape = CircleShape,
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                modifier = Modifier.size(42.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    modifier = Modifier.size(20.dp),
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column {
                Text(
                    text =
                        androidx.compose.ui.res
                            .stringResource(R.string.appearance_title),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text =
                        androidx.compose.ui.res
                            .stringResource(R.string.appearance_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(top = 16.dp, bottom = 48.dp),
            ) {
                // --- 1. THEME MODE SUBSECTION ---
                item {
                    SettingsSubsection(
                        title =
                            androidx.compose.ui.res
                                .stringResource(dev.auriya.app.R.string.appearance_theme_mode),
                    ) {
                        val themeModeOptions =
                            remember {
                                listOf(
                                    Triple(
                                        DarkThemeMode.FOLLOW_SYSTEM,
                                        dev.auriya.app.R.string.appearance_follow_system,
                                        dev.auriya.app.R.string.appearance_follow_system_desc,
                                    ),
                                    Triple(
                                        DarkThemeMode.LIGHT,
                                        dev.auriya.app.R.string.appearance_light_theme,
                                        dev.auriya.app.R.string.appearance_light_theme_desc,
                                    ),
                                    Triple(
                                        DarkThemeMode.DARK,
                                        dev.auriya.app.R.string.appearance_dark_theme,
                                        dev.auriya.app.R.string.appearance_dark_theme_desc,
                                    ),
                                )
                            }

                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            themeModeOptions.forEachIndexed { index, (mode, titleRes, subtitleRes) ->
                                val isSelected = currentPrefs.darkThemeMode == mode
                                val itemShape = animatedItemShapeFor(index, themeModeOptions.size, isSelected = isSelected)
                                val icon =
                                    when (mode) {
                                        DarkThemeMode.FOLLOW_SYSTEM -> Icons.Rounded.BrightnessAuto
                                        DarkThemeMode.LIGHT -> Icons.Rounded.LightMode
                                        DarkThemeMode.DARK -> Icons.Rounded.DarkMode
                                    }

                                ExpressiveSelectableCard(
                                    selected = isSelected,
                                    onClick = { themeViewModel.setDarkThemeMode(mode) },
                                    title = stringResource(titleRes),
                                    subtitle = stringResource(subtitleRes),
                                    leadingIcon = icon,
                                    shape = itemShape,
                                )
                            }
                        }
                    }
                }

                // --- 2. CONTRAST SUBSECTION ---
                item {
                    SettingsSubsection(
                        title =
                            androidx.compose.ui.res
                                .stringResource(dev.auriya.app.R.string.appearance_global_theme),
                    ) {
                        SwitchSettingItem(
                            title =
                                androidx.compose.ui.res
                                    .stringResource(dev.auriya.app.R.string.appearance_amoled),
                            subtitle =
                                androidx.compose.ui.res
                                    .stringResource(dev.auriya.app.R.string.appearance_amoled_desc),
                            checked = currentPrefs.isAmoled,
                            onCheckedChange = themeViewModel::setAmoled,
                            icon = Icons.Rounded.DarkMode,
                            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = itemShapeFor(0, 1),
                        )
                    }
                }

                // --- 2. NAVIGATION BAR SUBSECTION ---
                item {
                    SettingsSubsection(
                        title =
                            androidx.compose.ui.res
                                .stringResource(dev.auriya.app.R.string.appearance_nav_layout),
                    ) {
                        val navItemCount = if (!isFloating) 2 else 1
                        var navIndex = 0

                        // Floating Island Layout Switch
                        SwitchSettingItem(
                            title =
                                androidx.compose.ui.res
                                    .stringResource(dev.auriya.app.R.string.appearance_floating_island),
                            subtitle =
                                if (isFloating) {
                                    stringResource(R.string.appearance_floating_island_desc_true)
                                } else {
                                    stringResource(R.string.appearance_floating_island_desc)
                                },
                            checked = isFloating,
                            onCheckedChange = { floating ->
                                themeViewModel.setNavMode(if (floating) NavMode.FLOATING else NavMode.STANDARD)
                            },
                            icon = Icons.Rounded.Dock,
                            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = itemShapeFor(navIndex++, navItemCount),
                        )

                        // NavBar Corner Radius Setting (Only visible when Floating is OFF!)
                        if (!isFloating) {
                            ClickableSettingItem(
                                title =
                                    androidx.compose.ui.res
                                        .stringResource(dev.auriya.app.R.string.appearance_corner_radius),
                                subtitle =
                                    androidx.compose.ui.res
                                        .stringResource(dev.auriya.app.R.string.appearance_navbar_radius_sub),
                                onClick = { showCornerRadiusScreen = true },
                                icon = Icons.Rounded.RoundedCorner,
                                iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                                shape = itemShapeFor(navIndex++, navItemCount),
                            )
                        }
                    }
                }

                // --- 4. LANGUAGE SUBSECTION ---
                item {
                    val context = LocalContext.current
                    val currentLangCode = LocaleHelper.getCurrentLanguage(context)
                    val currentLangLabel = LocaleHelper.getLanguageDisplayName(context, currentLangCode)

                    SettingsSubsection(
                        title =
                            androidx.compose.ui.res
                                .stringResource(R.string.settings_app_language),
                    ) {
                        ClickableSettingItem(
                            title =
                                androidx.compose.ui.res
                                    .stringResource(R.string.settings_app_language),
                            subtitle = currentLangLabel,
                            onClick = onNavigateToLanguage,
                            icon = Icons.Filled.Translate,
                            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = itemShapeFor(0, 1),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AdjustCornerRadiusScreen(
    cornerRadius: Int,
    onCornerRadiusChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val backdropColor = MaterialTheme.colorScheme.surfaceContainerLow
    val sheetColor = MaterialTheme.colorScheme.surfaceContainer
    val previewCardColor = monetCardColor(tintRatio = 0.22f)
    val sliderCardColor = monetCardColor(tintRatio = 0.14f)
    val primaryColor = MaterialTheme.colorScheme.primary
    val primaryContainerColor = MaterialTheme.colorScheme.primaryContainer
    val inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(backdropColor),
    ) {
        // 1. Top Pinned Header matching AppearanceScreen stacking layout (auto-saves on adjust)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 20.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledIconButton(
                onClick = onDismiss,
                shape = CircleShape,
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                modifier = Modifier.size(42.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    modifier = Modifier.size(20.dp),
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.appearance_floating_island_settings),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    fontSize = 26.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.appearance_floating_island_settings_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 2. Foreground Stacked Sheet (Consistent across all screens)
        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
            shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
            color = sheetColor,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(top = 16.dp, bottom = 24.dp)
                        .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                // Card 1: Cover Rounding Interactive Preview Card
                val topCardShape = itemShapeFor(0, 2)
                Surface(
                    shape = topCardShape,
                    color = previewCardColor,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(topCardShape),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .padding(start = 20.dp, top = 16.dp, bottom = 18.dp, end = 8.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.appearance_floating_island_settings_test),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontFamily = GoogleSansRounded,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                IconButton(
                                    onClick = { onCornerRadiusChange(24) },
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = stringResource(R.string.appearance_floating_island_settings_reset),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(24.dp))

                            Text(
                                text = "$cornerRadius dp",
                                style = MaterialTheme.typography.displaySmall,
                                fontFamily = GoogleSansRounded,
                                fontWeight = FontWeight.Black,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        // Right: Rounded Corner Specimen + Live Draw-Phase Arc Guide
                        val arcPath = remember { Path() }
                        val currentCornerRadius by rememberUpdatedState(cornerRadius)
                        Box(
                            modifier =
                                Modifier
                                    .weight(1.05f)
                                    .height(176.dp)
                                    .drawWithCache {
                                        val leftPad = 24.dp.toPx()
                                        val bottomPad = 28.dp.toPx()
                                        val gap = 10.dp.toPx()
                                        val strokePx = 3.2.dp.toPx()
                                        val blockLeft = leftPad
                                        val blockBottom = size.height - bottomPad
                                        val maxR = minOf(size.width - blockLeft, blockBottom) * 0.8f
                                        val legX = 28.dp.toPx()
                                        val legY = 28.dp.toPx()

                                        onDrawBehind {
                                            val r = currentCornerRadius.dp.toPx().coerceIn(0f, maxR)
                                            arcPath.rewind()
                                            if (r < 0.5f) {
                                                arcPath.moveTo(blockLeft - gap, (blockBottom - legY).coerceAtLeast(16.dp.toPx()))
                                                arcPath.lineTo(blockLeft - gap, blockBottom + gap)
                                                arcPath.lineTo((blockLeft + legX).coerceAtMost(size.width - 12.dp.toPx()), blockBottom + gap)
                                            } else {
                                                val cx = blockLeft + r
                                                val cy = blockBottom - r
                                                val outerR = r + gap
                                                arcPath.moveTo(blockLeft - gap, (cy - legY).coerceAtLeast(14.dp.toPx()))
                                                arcPath.lineTo(blockLeft - gap, cy)
                                                arcPath.arcTo(
                                                    rect = Rect(cx - outerR, cy - outerR, cx + outerR, cy + outerR),
                                                    startAngleDegrees = 180f,
                                                    sweepAngleDegrees = -90f,
                                                    forceMoveTo = false,
                                                )
                                                arcPath.lineTo((cx + legX).coerceAtMost(size.width - 12.dp.toPx()), blockBottom + gap)
                                            }
                                            drawPath(
                                                path = arcPath,
                                                color = primaryColor,
                                                style =
                                                    Stroke(
                                                        width = strokePx,
                                                        cap = StrokeCap.Round,
                                                        join = StrokeJoin.Round,
                                                    ),
                                            )
                                        }
                                    }.padding(start = 24.dp, bottom = 28.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(bottomStart = cornerRadius.dp),
                                color = primaryContainerColor,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .padding(16.dp),
                                    contentAlignment = Alignment.BottomStart,
                                ) {
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(width = 36.dp, height = 8.dp)
                                                .clip(CircleShape)
                                                .background(primaryColor.copy(alpha = 0.45f)),
                                    )
                                }
                            }
                        }
                    }
                }

                // Card 2: Wavy Slider Customize Card
                Surface(
                    shape = itemShapeFor(1, 2),
                    color = sliderCardColor,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val cornerSliderState =
                            rememberSyncedSliderState(
                                value = cornerRadius.toFloat(),
                                valueRange = 0f..50f,
                            )
                        Slider(
                            state = cornerSliderState,
                            onValueChange = { newValue ->
                                cornerSliderState.value = newValue
                                onCornerRadiusChange(newValue.toInt())
                            },
                            track = { state ->
                                WavySliderTrack(
                                    sliderState = state,
                                    activeColor = primaryColor,
                                    inactiveColor = inactiveTrackColor,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.appearance_corner_square),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(R.string.appearance_corner_more_rounded),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WavySliderTrack(
    sliderState: SliderState,
    activeColor: Color,
    inactiveColor: Color,
) {
    val fraction = sliderState.coercedValueAsFraction.coerceIn(0f, 1f)
    val currentFraction by rememberUpdatedState(fraction)
    val wavePath = remember { Path() }

    Spacer(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(16.dp)
                .drawWithCache {
                    val centerY = size.height / 2f
                    val totalWidth = size.width
                    val strokePx = 4.dp.toPx()
                    val thumbGapPx = 7.dp.toPx()
                    val waveLengthPx = 44.dp.toPx()
                    val amplitudePx = 2.0.dp.toPx()
                    val twoPiOverWave = (2.0 * PI) / waveLengthPx
                    val waveStroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)

                    onDrawBehind {
                        val thumbX = totalWidth * currentFraction
                        val inactiveStart = (thumbX + thumbGapPx).coerceAtMost(totalWidth)
                        if (inactiveStart < totalWidth - 1f) {
                            drawLine(
                                color = inactiveColor,
                                start = Offset(inactiveStart, centerY),
                                end = Offset(totalWidth, centerY),
                                strokeWidth = strokePx,
                                cap = StrokeCap.Round,
                            )
                            drawCircle(
                                color = activeColor,
                                radius = 2.dp.toPx(),
                                center = Offset(totalWidth - 2.dp.toPx(), centerY),
                            )
                        }

                        val activeEnd = (thumbX - thumbGapPx).coerceAtLeast(0f)
                        if (activeEnd > 1f) {
                            wavePath.rewind()
                            wavePath.moveTo(0f, centerY)
                            var x = 0f
                            while (x < activeEnd) {
                                val fade = minOf(1f, x / 10f, (activeEnd - x) / 10f).coerceAtLeast(0f)
                                val y = centerY + sin(x * twoPiOverWave).toFloat() * amplitudePx * fade
                                wavePath.lineTo(x, y)
                                x += 2f
                            }
                            wavePath.lineTo(activeEnd, centerY)
                            drawPath(
                                path = wavePath,
                                color = activeColor,
                                style = waveStroke,
                            )
                        }
                    }
                },
    )
}
