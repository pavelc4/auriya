package dev.auriya.app.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onLayoutRectChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/**
 * Records a subtree into [backdropLayer] during the draw pass so sibling chrome
 * can sample and blur what scrolls behind it without re-triggering composition.
 */
fun Modifier.recordBackdrop(backdropLayer: GraphicsLayer): Modifier =
    drawWithContent {
        backdropLayer.record {
            this@drawWithContent.drawContent()
        }
        drawLayer(backdropLayer)
    }

@Stable
private class BackdropOriginState {
    var positionInRoot by mutableStateOf(IntOffset.Zero)
}

/**
 * Renders live Compose 1.13 frosted glass backed by [backdropLayer] (API 33+ guaranteed).
 */
@Composable
fun FrostedBackdropSurface(
    backdropLayer: GraphicsLayer?,
    shape: Shape,
    tintColor: Color,
    modifier: Modifier = Modifier,
    blurSpec: BlurRadiusSpec = BlurRadiusSpec.uniform(22.dp),
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
    content: @Composable () -> Unit,
) {
    val effectiveBlur = LocalBlurIntensityDp.current
    val blurEnabled = backdropLayer != null && effectiveBlur > 0.dp
    val origin = remember { BackdropOriginState() }
    val baseModifier =
        if (blurEnabled) {
            modifier.onLayoutRectChanged(debounceMillis = 0L, throttleMillis = 0L) { bounds ->
                val next = bounds.positionInRoot
                if (origin.positionInRoot != next) {
                    origin.positionInRoot = next
                }
            }
        } else {
            modifier
        }

    Box(modifier = baseModifier.clip(shape).border(width = 0.75.dp, color = borderColor, shape = shape)) {
        if (blurEnabled) {
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .blur {
                            blurRadiusSpec = blurSpec
                            edgeTreatment = BlurredEdgeTreatment(shape)
                        }.drawBehind {
                            clipRect {
                                val offset = origin.positionInRoot
                                translate(left = -offset.x.toFloat(), top = -offset.y.toFloat()) {
                                    drawLayer(backdropLayer)
                                }
                            }
                            drawRect(color = tintColor)
                        },
            )
        } else {
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .drawBehind { drawRect(color = tintColor.copy(alpha = 1f)) },
            )
        }
        content()
    }
}

/**
 * Soft progressive blur feather at the bottom edge behind floating navigation chrome.
 */
@Composable
fun ProgressiveBottomBackdropScrim(
    backdropLayer: GraphicsLayer?,
    scrimColor: Color,
    modifier: Modifier = Modifier,
    maxBlurRadius: Dp = 20.dp,
) {
    val effectiveBlur = minOf(maxBlurRadius, LocalBlurIntensityDp.current)
    if (backdropLayer == null || effectiveBlur <= 0.dp) return
    val origin = remember { BackdropOriginState() }
    Box(
        modifier =
            modifier
                .onLayoutRectChanged(debounceMillis = 0L, throttleMillis = 0L) { bounds ->
                    val next = bounds.positionInRoot
                    if (origin.positionInRoot != next) {
                        origin.positionInRoot = next
                    }
                }.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        brush =
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.32f to Color.Black,
                                1f to Color.Black,
                            ),
                        blendMode = BlendMode.DstIn,
                    )
                },
    ) {
        Box(
            modifier =
                Modifier
                    .matchParentSize()
                    .blur {
                        blurRadiusSpec = BlurRadiusSpec.verticalGradient(startRadius = 0.dp, endRadius = effectiveBlur)
                        edgeTreatment = BlurredEdgeTreatment.Rectangle
                    }.drawBehind {
                        clipRect {
                            val offset = origin.positionInRoot
                            translate(left = -offset.x.toFloat(), top = -offset.y.toFloat()) {
                                drawLayer(backdropLayer)
                            }
                        }
                        drawRect(
                            brush =
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    0.55f to scrimColor.copy(alpha = 0.35f),
                                    1f to scrimColor.copy(alpha = 0.72f),
                                ),
                        )
                    },
        )
    }
}

/**
 * Ref-counted state controlling background blur behind active modal bottom sheets.
 */
@Stable
class ModalBlurState {
    private var activeCount by mutableIntStateOf(0)

    val isBlurred: Boolean
        get() = activeCount > 0

    fun acquire() {
        activeCount += 1
    }

    fun release() {
        activeCount = (activeCount - 1).coerceAtLeast(0)
    }
}

val LocalModalBlurState = compositionLocalOf<ModalBlurState?> { null }

private val ModalBlurSpring = spring<Float>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f)

/**
 * Applies Compose 1.13 uniform blur and subtle depth recede when a modal sheet is open.
 */
@Composable
fun Modifier.modalBackdropBlur(
    state: ModalBlurState,
    maxBlur: Dp = 18.dp,
): Modifier {
    val targetBlur = (LocalBlurIntensityDp.current * 0.85f).coerceAtMost(maxBlur)
    val progress by animateFloatAsState(
        targetValue = if (state.isBlurred) 1f else 0f,
        animationSpec = ModalBlurSpring,
        label = "modal-backdrop-blur",
    )
    return this
        .graphicsLayer {
            val s = 1f - progress * 0.03f
            scaleX = s
            scaleY = s
        }.blur {
            val radius = targetBlur * progress
            blurRadiusSpec = BlurRadiusSpec.uniform(if (radius > 0.5.dp) radius else 0.dp)
            edgeTreatment = BlurredEdgeTreatment.Rectangle
        }
}

/**
 * Provides [ModalBlurState] for descendant [AuriyaModalBottomSheet]s.
 */
@Composable
fun ProvideModalBlurState(
    state: ModalBlurState = remember { ModalBlurState() },
    content: @Composable (ModalBlurState) -> Unit,
) {
    CompositionLocalProvider(LocalModalBlurState provides state) {
        content(state)
    }
}

/**
 * Standardized frosted [ModalBottomSheet] that blurs the Activity backdrop cleanly on Android 13+.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuriyaModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberExpandedSheetState(),
    shape: Shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    dragHandle: (@Composable () -> Unit)? = { AuriyaDragHandle() },
    properties: ModalBottomSheetProperties = ModalBottomSheetProperties(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val modalBlur = LocalModalBlurState.current
    val shouldBlur = sheetState.targetValue != SheetValue.Hidden || sheetState.currentValue != SheetValue.Hidden
    DisposableEffect(modalBlur, shouldBlur) {
        if (modalBlur != null && shouldBlur) {
            modalBlur.acquire()
            onDispose { modalBlur.release() }
        } else {
            onDispose {}
        }
    }

    val blurEnabled = LocalBlurIntensityDp.current > 0.dp
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        shape = shape,
        containerColor =
            if (blurEnabled) {
                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.78f)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
        scrimColor =
            if (blurEnabled) {
                MaterialTheme.colorScheme.scrim.copy(alpha = 0.24f)
            } else {
                MaterialTheme.colorScheme.scrim.copy(alpha = 0.42f)
            },
        dragHandle = dragHandle,
        properties = properties,
        content = content,
    )
}
