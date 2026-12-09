package dev.auriya.app.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.auriya.app.R
import dev.auriya.app.data.HapticStrength
import dev.auriya.app.data.MotionSpeed
import dev.auriya.app.ui.components.ExpressivePreviewSliderCard
import dev.auriya.app.ui.components.LocalAuriyaHaptics
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun NavCornerInlineSection(
    cornerRadius: Int,
    onCornerRadiusChange: (Int) -> Unit,
) {
    ExpressivePreviewSliderCard(
        title = stringResource(R.string.appearance_corner_radius),
        description = stringResource(R.string.appearance_navbar_radius_sub),
        valueDisplay = "$cornerRadius dp",
        sliderValue = cornerRadius.toFloat(),
        valueRange = 0f..50f,
        startLabel = stringResource(R.string.appearance_corner_square),
        endLabel = stringResource(R.string.appearance_corner_more_rounded),
        previewWidth = 152.dp,
        onValueChange = { onCornerRadiusChange(it.roundToInt()) },
    ) { cardBg ->
        DockedNavCornerPreview(
            cornerRadiusDp = cornerRadius,
            cardSurfaceColor = cardBg,
            modifier = Modifier.fillMaxSize().padding(top = 34.dp),
        )
    }
}

@Composable
internal fun BlurInlineSection(
    blurRadiusDp: Int,
    onBlurRadiusChange: (Int) -> Unit,
) {
    val offText = stringResource(R.string.appearance_blur_off)
    val enabled = blurRadiusDp > 0

    ExpressivePreviewSliderCard(
        title = stringResource(R.string.appearance_blur_intensity),
        description = stringResource(R.string.appearance_blur_intensity_desc),
        valueDisplay = if (!enabled) offText else "$blurRadiusDp dp",
        enabled = enabled,
        sliderValue = blurRadiusDp.toFloat(),
        valueRange = 0f..28f,
        startLabel = offText,
        endLabel = stringResource(R.string.appearance_blur_deep),
        previewWidth = 114.dp,
        onValueChange = { onBlurRadiusChange(it.roundToInt()) },
    ) { cardBg ->
        BlurPhonePreview(
            blurRadiusDp = blurRadiusDp,
            cardSurfaceColor = cardBg,
            modifier = Modifier.fillMaxSize().padding(top = 20.dp, end = 16.dp),
        )
    }
}

@Composable
internal fun MotionSpeedInlineSection(
    motionSpeed: MotionSpeed,
    onMotionSpeedChange: (MotionSpeed) -> Unit,
) {
    val speeds = MotionSpeed.entries
    val selectedIndex = speeds.indexOf(motionSpeed).coerceAtLeast(0)
    val enabled = motionSpeed != MotionSpeed.OFF

    ExpressivePreviewSliderCard(
        title = stringResource(R.string.appearance_motion_speed),
        description = stringResource(R.string.appearance_motion_speed_desc),
        valueDisplay = if (!enabled) stringResource(R.string.appearance_motion_off) else motionSpeed.label,
        enabled = enabled,
        sliderValue = selectedIndex.toFloat() / speeds.lastIndex.toFloat(),
        valueRange = 0f..1f,
        startLabel = stringResource(R.string.appearance_motion_off),
        endLabel = stringResource(R.string.appearance_motion_turbo),
        previewWidth = 124.dp,
        onValueChange = { fraction ->
            val pickedIndex = (fraction * speeds.lastIndex).roundToInt().coerceIn(0, speeds.lastIndex)
            speeds.getOrNull(pickedIndex)?.let(onMotionSpeedChange)
        },
    ) { cardBg ->
        AnimationTrackPreview(
            motionSpeed = motionSpeed,
            cardSurfaceColor = cardBg,
            modifier = Modifier.fillMaxSize().padding(top = 20.dp, end = 16.dp),
        )
    }
}

@Composable
internal fun CardCornerInlineSection(
    cardCornerDp: Int,
    onCardCornerChange: (Int) -> Unit,
) {
    ExpressivePreviewSliderCard(
        title = stringResource(R.string.appearance_card_corners),
        valueDisplay = "$cardCornerDp dp",
        sliderValue = cardCornerDp.toFloat(),
        valueRange = 14f..32f,
        startLabel = stringResource(R.string.appearance_corner_balanced),
        endLabel = stringResource(R.string.appearance_corner_soft),
        previewWidth = 148.dp,
        cardHeight = 162.dp,
        onValueChange = { onCardCornerChange(it.roundToInt()) },
    ) {
        CornerBlockPreview(
            cornerRadiusDp = cardCornerDp,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
internal fun HapticInlineSection(
    hapticStrength: HapticStrength,
    onHapticStrengthChange: (HapticStrength) -> Unit,
) {
    val strengths = HapticStrength.entries
    val selectedIndex = strengths.indexOf(hapticStrength).coerceAtLeast(0)
    val haptics = LocalAuriyaHaptics.current
    val bounceSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val rippleSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    var pulseTrigger by remember { mutableIntStateOf(0) }
    var settledInitial by remember { mutableStateOf(false) }
    val pulseScale = remember { Animatable(1f) }
    val waveProgress = remember { Animatable(1f) }

    LaunchedEffect(hapticStrength) {
        if (!settledInitial) {
            settledInitial = true
            return@LaunchedEffect
        }
        pulseTrigger += 1
    }

    LaunchedEffect(pulseTrigger) {
        if (pulseTrigger == 0) return@LaunchedEffect
        haptics.confirm()
        launch {
            pulseScale.snapTo(0.88f)
            pulseScale.animateTo(1f, bounceSpec)
        }
        launch {
            waveProgress.snapTo(0f)
            waveProgress.animateTo(1f, rippleSpec)
        }
    }

    val enabled = hapticStrength != HapticStrength.OFF
    val displayText =
        when (hapticStrength) {
            HapticStrength.OFF -> stringResource(R.string.appearance_haptic_off)
            HapticStrength.SOFT -> stringResource(R.string.appearance_haptic_soft)
            HapticStrength.CRISP -> stringResource(R.string.appearance_haptic_crisp)
        }

    ExpressivePreviewSliderCard(
        title = stringResource(R.string.appearance_haptics),
        description = stringResource(R.string.appearance_haptics_desc),
        valueDisplay = displayText,
        enabled = enabled,
        sliderValue = selectedIndex.toFloat() / strengths.lastIndex.toFloat(),
        valueRange = 0f..1f,
        startLabel = stringResource(R.string.appearance_haptic_off),
        endLabel = stringResource(R.string.appearance_haptic_crisp),
        previewWidth = 124.dp,
        playSliderStepHaptic = false,
        onValueChange = { fraction ->
            val pickedIndex = (fraction * strengths.lastIndex).roundToInt().coerceIn(0, strengths.lastIndex)
            val picked = strengths.getOrNull(pickedIndex) ?: return@ExpressivePreviewSliderCard
            if (picked != hapticStrength) onHapticStrengthChange(picked)
        },
    ) { cardBg ->
        HapticPadPreview(
            enabled = enabled,
            pulseScale = pulseScale,
            waveProgress = waveProgress,
            cardSurfaceColor = cardBg,
            onTap = { pulseTrigger += 1 },
            modifier = Modifier.fillMaxSize().padding(top = 20.dp, end = 16.dp),
        )
    }
}
