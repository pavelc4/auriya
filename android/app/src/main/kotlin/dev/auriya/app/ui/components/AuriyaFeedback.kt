package dev.auriya.app.ui.components

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import dev.auriya.app.data.HapticStrength
import dev.auriya.app.data.MotionSpeed

/**
 * Global window-level Compose animation scale combining Android system scale
 * with the user's [MotionSpeed] preference.
 */
object AuriyaMotionScale {
    var speed by mutableStateOf(MotionSpeed.SMOOTH)
    private var systemScale by mutableFloatStateOf(1f)

    fun computeScaleFactor(
        mode: MotionSpeed,
        systemAnimatorScale: Float,
    ): Float =
        if (mode == MotionSpeed.OFF || mode.speedMultiplier <= 0f) {
            0f
        } else {
            (systemAnimatorScale / mode.speedMultiplier).coerceAtLeast(0.05f)
        }

    val durationScale: MotionDurationScale =
        object : MotionDurationScale {
            override val scaleFactor: Float
                get() = computeScaleFactor(speed, systemScale)
        }

    fun followSystemScale(context: Context): ContentObserver {
        val resolver = context.contentResolver
        fun readScale(): Float =
            Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        systemScale = readScale()
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    systemScale = readScale()
                }
            }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        return observer
    }
}

/**
 * Tactile feedback dispatcher mapped cleanly to Compose 1.13 [HapticFeedbackType] values.
 */
@Stable
class AuriyaHaptics(
    private val hapticFeedback: HapticFeedback,
    private val strength: HapticStrength,
) {
    fun click() {
        when (strength) {
            HapticStrength.OFF -> Unit
            HapticStrength.SOFT -> hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentTick)
            HapticStrength.CRISP -> hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
        }
    }

    fun toggle(checked: Boolean) {
        when (strength) {
            HapticStrength.OFF -> Unit
            HapticStrength.SOFT -> hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentTick)
            HapticStrength.CRISP ->
                hapticFeedback.performHapticFeedback(
                    if (checked) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff,
                )
        }
    }

    fun segment() {
        when (strength) {
            HapticStrength.OFF -> Unit
            HapticStrength.SOFT -> hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            HapticStrength.CRISP -> hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
    }

    fun sliderStep() {
        if (strength != HapticStrength.OFF) {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        }
    }

    fun confirm() {
        when (strength) {
            HapticStrength.OFF -> Unit
            HapticStrength.SOFT -> hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
            HapticStrength.CRISP -> hapticFeedback.performHapticFeedback(HapticFeedbackType.Confirm)
        }
    }
}

val LocalAuriyaHaptics =
    compositionLocalOf<AuriyaHaptics> {
        AuriyaHaptics(
            hapticFeedback =
                object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
                },
            strength = HapticStrength.OFF,
        )
    }

val LocalBlurIntensityDp = compositionLocalOf { 22.dp }
val LocalCardCornerDp = compositionLocalOf { 24.dp }

@Composable
fun rememberAuriyaHaptics(strength: HapticStrength): AuriyaHaptics {
    val platform = LocalHapticFeedback.current
    return remember(platform, strength) { AuriyaHaptics(platform, strength) }
}
