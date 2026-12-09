package dev.auriya.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.auriya.app.ui.theme.GoogleSansRounded
import kotlin.math.PI
import kotlin.math.sin

private val PreviewMockFrameShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)

/**
 * Reusable M3 Expressive showcase card paired with a separated [ExpressiveWavySliderCard].
 */
@Composable
fun ExpressivePreviewSliderCard(
    title: String,
    valueDisplay: String,
    sliderValue: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    startLabel: String,
    endLabel: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
    previewWidth: Dp = 124.dp,
    cardHeight: Dp? = 188.dp,
    playSliderStepHaptic: Boolean = true,
    previewContent: @Composable BoxScope.(cardSurfaceColor: Color) -> Unit,
) {
    val previewCardColor = monetCardColor(tintRatio = 0.22f)
    val sliderCardColor = monetCardColor(tintRatio = 0.14f)
    val cardCorner = LocalCardCornerDp.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = expressiveItemShapeFor(0, 1),
            color = previewCardColor,
            modifier =
                if (cardHeight != null) {
                    Modifier.fillMaxWidth().height(cardHeight)
                } else {
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min)
                },
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .width(previewWidth)
                            .fillMaxHeight(),
                ) {
                    previewContent(previewCardColor)
                }

                Column(
                    modifier =
                        Modifier
                            .fillMaxHeight()
                            .padding(
                                start = 18.dp,
                                top = 18.dp,
                                bottom = 18.dp,
                                end = previewWidth + 24.dp,
                            ),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (description != null) {
                            Text(
                                text = description,
                                style = MaterialTheme.typography.bodySmall,
                                lineHeight = 16.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            )
                        }
                    }
                    Text(
                        text = valueDisplay,
                        fontSize = 30.sp,
                        lineHeight = 32.sp,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Black,
                        color =
                            if (enabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                }
            }
        }

        ExpressiveWavySliderCard(
            valueDisplay = valueDisplay,
            value = sliderValue,
            valueRange = valueRange,
            startLabel = startLabel,
            endLabel = endLabel,
            shape = RoundedCornerShape((cardCorner - 2.dp).coerceAtLeast(12.dp)),
            cardColor = sliderCardColor,
            playSliderStepHaptic = playSliderStepHaptic,
            onValueChange = onValueChange,
        )
    }
}

/**
 * Standalone Monet-tinted slider card using a dot-free [WavySliderTrack].
 */
@Composable
fun ExpressiveWavySliderCard(
    valueDisplay: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    startLabel: String,
    endLabel: String,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape((LocalCardCornerDp.current - 2.dp).coerceAtLeast(12.dp)),
    cardColor: Color = monetCardColor(tintRatio = 0.14f),
    playSliderStepHaptic: Boolean = true,
) {
    val haptics = LocalAuriyaHaptics.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    var lastDisplay by remember { mutableStateOf(valueDisplay) }

    Surface(
        shape = shape,
        color = cardColor,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // Keep steps = 0 so WavySliderTrack stays smooth without tick dots.
            val sliderState =
                rememberSyncedSliderState(
                    value = value,
                    valueRange = valueRange,
                )
            Slider(
                state = sliderState,
                onValueChange = { newValue ->
                    sliderState.value = newValue
                    onValueChange(newValue)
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
            LaunchedEffect(valueDisplay) {
                if (valueDisplay != lastDisplay) {
                    lastDisplay = valueDisplay
                    if (playSliderStepHaptic) {
                        haptics.sliderStep()
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = startLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = endLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Bottom-peeking miniature frame that fades its lower edge seamlessly into [fadeColor].
 */
@Composable
fun BottomFadePreviewFrame(
    fadeColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val frameBg = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier =
            modifier
                .clip(PreviewMockFrameShape)
                .background(frameBg),
    ) {
        content()
        Spacer(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, fadeColor))),
        )
    }
}

/**
 * Wavy active slider track rendered cleanly via cached path rewind in the draw phase.
 */
@Composable
fun WavySliderTrack(
    sliderState: SliderState,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier,
) {
    val fraction = sliderState.coercedValueAsFraction.coerceIn(0f, 1f)
    val currentFraction by rememberUpdatedState(fraction)
    val wavePath = remember { Path() }

    Spacer(
        modifier =
            modifier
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
