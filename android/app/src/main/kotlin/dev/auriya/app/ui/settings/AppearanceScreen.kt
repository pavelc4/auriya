package dev.auriya.app.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Dock
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import dev.auriya.app.ui.components.LocalAuriyaHaptics
import dev.auriya.app.ui.components.SettingsSubsection
import dev.auriya.app.ui.components.SwitchSettingItem
import dev.auriya.app.ui.components.animatedItemShapeFor
import dev.auriya.app.ui.components.expressiveItemShapeFor
import dev.auriya.app.ui.theme.GoogleSansRounded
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

    val isFloating = currentPrefs.navMode == NavMode.FLOATING
    val haptics = LocalAuriyaHaptics.current
    val context = LocalContext.current
    val currentLangCode = LocaleHelper.getCurrentLanguage(context)
    val currentLangLabel = LocaleHelper.getLanguageDisplayName(context, currentLangCode)
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val motionScheme = MaterialTheme.motionScheme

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
                onClick = {
                    haptics.click()
                    onDismiss()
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
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    modifier = Modifier.size(20.dp),
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column {
                Text(
                    text = stringResource(R.string.appearance_title),
                    fontFamily = GoogleSansRounded,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.appearance_subtitle),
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
                contentPadding = PaddingValues(top = 16.dp, bottom = navBottomPadding + 24.dp),
            ) {
                // --- 1. THEME MODE SUBSECTION ---
                item(key = "appearance_theme_mode", contentType = "theme_mode") {
                    SettingsSubsection(
                        title = stringResource(R.string.appearance_theme_mode),
                    ) {
                        val themeModeOptions =
                            remember {
                                listOf(
                                    Triple(
                                        DarkThemeMode.FOLLOW_SYSTEM,
                                        R.string.appearance_follow_system,
                                        R.string.appearance_follow_system_desc,
                                    ),
                                    Triple(
                                        DarkThemeMode.LIGHT,
                                        R.string.appearance_light_theme,
                                        R.string.appearance_light_theme_desc,
                                    ),
                                    Triple(
                                        DarkThemeMode.DARK,
                                        R.string.appearance_dark_theme,
                                        R.string.appearance_dark_theme_desc,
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
                                    onClick = {
                                        haptics.segment()
                                        themeViewModel.setDarkThemeMode(mode)
                                    },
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
                item(key = "appearance_contrast", contentType = "switch_card") {
                    SettingsSubsection(
                        title = stringResource(R.string.appearance_global_theme),
                    ) {
                        SwitchSettingItem(
                            title = stringResource(R.string.appearance_amoled),
                            subtitle = stringResource(R.string.appearance_amoled_desc),
                            checked = currentPrefs.isAmoled,
                            onCheckedChange = themeViewModel::setAmoled,
                            icon = Icons.Rounded.DarkMode,
                            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = expressiveItemShapeFor(0, 1),
                        )
                    }
                }

                // --- 3. LANGUAGE SUBSECTION ---
                item(key = "appearance_language", contentType = "action_card") {
                    SettingsSubsection(
                        title = stringResource(R.string.settings_app_language),
                    ) {
                        ClickableSettingItem(
                            title = stringResource(R.string.settings_app_language),
                            subtitle = currentLangLabel,
                            onClick = onNavigateToLanguage,
                            icon = Icons.Filled.Translate,
                            iconContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = expressiveItemShapeFor(0, 1),
                        )
                    }
                }

                // --- 4. NAVIGATION BAR SUBSECTION ---
                item(key = "appearance_nav_layout", contentType = "nav_layout") {
                    SettingsSubsection(
                        title = stringResource(R.string.appearance_nav_layout),
                    ) {
                        SwitchSettingItem(
                            title = stringResource(R.string.appearance_floating_island),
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
                            shape = expressiveItemShapeFor(0, 1),
                        )

                        AnimatedVisibility(
                            visible = !isFloating,
                            enter =
                                fadeIn(motionScheme.defaultEffectsSpec()) +
                                    expandVertically(
                                        animationSpec = motionScheme.defaultSpatialSpec(),
                                        expandFrom = Alignment.Top,
                                    ),
                            exit =
                                fadeOut(motionScheme.fastEffectsSpec()) +
                                    shrinkVertically(
                                        animationSpec = motionScheme.fastSpatialSpec(),
                                        shrinkTowards = Alignment.Top,
                                    ),
                        ) {
                            Box(modifier = Modifier.padding(top = 12.dp)) {
                                NavCornerInlineSection(
                                    cornerRadius = currentPrefs.cornerRadius,
                                    onCornerRadiusChange = themeViewModel::setCornerRadius,
                                )
                            }
                        }
                    }
                }

                // --- 5. MOTION, GLASS & FEEL SUBSECTION ---
                item(key = "appearance_blur_inline", contentType = "inline_slider_preview") {
                    SettingsSubsection(
                        title = stringResource(R.string.appearance_expressive_feel),
                    ) {
                        BlurInlineSection(
                            blurRadiusDp = currentPrefs.blurRadiusDp,
                            onBlurRadiusChange = themeViewModel::setBlurRadiusDp,
                        )
                    }
                }

                item(key = "appearance_motion_inline", contentType = "inline_slider_preview") {
                    Box(modifier = Modifier.padding(top = 6.dp)) {
                        MotionSpeedInlineSection(
                            motionSpeed = currentPrefs.motionSpeed,
                            onMotionSpeedChange = themeViewModel::setMotionSpeed,
                        )
                    }
                }

                item(key = "appearance_card_corner_inline", contentType = "inline_slider_preview") {
                    Box(modifier = Modifier.padding(top = 6.dp)) {
                        CardCornerInlineSection(
                            cardCornerDp = currentPrefs.cardCornerDp,
                            onCardCornerChange = themeViewModel::setCardCornerDp,
                        )
                    }
                }

                item(key = "appearance_haptic_inline", contentType = "inline_slider_preview") {
                    Box(modifier = Modifier.padding(top = 6.dp)) {
                        HapticInlineSection(
                            hapticStrength = currentPrefs.hapticStrength,
                            onHapticStrengthChange = themeViewModel::setHapticStrength,
                        )
                    }
                }
            }
        }
    }
}
