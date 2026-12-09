package dev.auriya.app.ui.components

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.auriya.app.R
import dev.auriya.app.ui.theme.AuriyaTheme
import dev.auriya.app.ui.theme.AuriyaTokens
import dev.auriya.app.ui.theme.EditorialDisplaySerif
import dev.auriya.app.ui.theme.NimbusSansDisplay

private const val PHRASE_GAP = "  "
internal const val HERO_MARQUEE_SPEED_DP_PER_SECOND = 28f
private const val MAX_FRAME_STEP_NANOS = 50_000_000L

private val HeroStageTopShape =
    RoundedCornerShape(
        topStart = AuriyaTokens.rounding.extraLarge,
        topEnd = AuriyaTokens.rounding.extraLarge,
    )

internal fun marqueeRowStart(
    travelPx: Double,
    unitWidthPx: Float,
    movesRight: Boolean,
): Float =
    if (movesRight) {
        (travelPx % unitWidthPx).toFloat() - unitWidthPx
    } else {
        -((travelPx + unitWidthPx / 2f) % unitWidthPx).toFloat()
    }

/**
 * Full-Monet hero card topped with two opposing horizontal kinetic typography bands.
 *
 * Frame updates are read exclusively inside `onDrawBehind`, keeping animation work in the draw
 * phase with zero per-frame recomposition.
 */
@Composable
fun ExpressiveTypoHeroCard(
    topKineticText: String,
    bottomKineticText: String,
    modifier: Modifier = Modifier,
    stageContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    stageContentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    cardContainerColor: Color = monetCardColor(tintRatio = 0.30f),
    marqueeFontSize: TextUnit = 60.sp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = cardContainerColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            KineticTypeStage(
                topText = topKineticText,
                bottomText = bottomKineticText,
                containerColor = stageContainerColor,
                contentColor = stageContentColor,
                fontSize = marqueeFontSize,
            )
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            )
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun KineticTypeStage(
    topText: String,
    bottomText: String,
    containerColor: Color,
    contentColor: Color,
    fontSize: TextUnit = 60.sp,
) {
    val inPreview = LocalInspectionMode.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val animatorsEnabled = remember { !inPreview && ValueAnimator.areAnimatorsEnabled() }
    var elapsedNanos by remember { mutableLongStateOf(0L) }

    LaunchedEffect(lifecycle, animatorsEnabled) {
        if (!animatorsEnabled) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var lastNanos = withFrameNanos { it }
            while (true) {
                withFrameNanos { now ->
                    elapsedNanos += (now - lastNanos).coerceIn(0L, MAX_FRAME_STEP_NANOS)
                    lastNanos = now
                }
            }
        }
    }

    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val topStyle =
        remember(fontSize) {
            TextStyle(
                fontFamily = EditorialDisplaySerif,
                fontSize = fontSize,
                letterSpacing = (-0.045).em,
                lineHeight = 0.96.em,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            )
        }
    val bottomStyle = topStyle

    val rightSlantedSans = remember { TextGeometricTransform(scaleX = 0.84f, skewX = -0.20f) }
    val leftSlantedSans = remember { TextGeometricTransform(scaleX = 0.84f, skewX = 0.20f) }
    val leftSlantedSerif = remember { TextGeometricTransform(scaleX = 0.94f, skewX = 0.20f) }

    val topAnnotated =
        remember(topText, contentColor, rightSlantedSans) {
            buildMarqueeAnnotated(
                raw = topText,
                styles =
                    listOf(
                        SpanStyle(
                            color = contentColor,
                            fontFamily = NimbusSansDisplay,
                            fontWeight = FontWeight.Bold,
                            textGeometricTransform = rightSlantedSans,
                        ),
                        SpanStyle(
                            color = contentColor.copy(alpha = 0.90f),
                            fontFamily = EditorialDisplaySerif,
                            fontStyle = FontStyle.Italic,
                            fontWeight = FontWeight.Black,
                        ),
                        SpanStyle(
                            color = contentColor.copy(alpha = 0.78f),
                            fontFamily = NimbusSansDisplay,
                            fontWeight = FontWeight.Bold,
                            textGeometricTransform = rightSlantedSans,
                        ),
                    ),
            )
        }
    val bottomAnnotated =
        remember(bottomText, contentColor, leftSlantedSans, leftSlantedSerif) {
            buildMarqueeAnnotated(
                raw = bottomText,
                styles =
                    listOf(
                        SpanStyle(
                            color = contentColor.copy(alpha = 0.90f),
                            fontFamily = EditorialDisplaySerif,
                            fontStyle = FontStyle.Normal,
                            fontWeight = FontWeight.Bold,
                            textGeometricTransform = leftSlantedSerif,
                        ),
                        SpanStyle(
                            color = contentColor,
                            fontFamily = NimbusSansDisplay,
                            fontWeight = FontWeight.Bold,
                            textGeometricTransform = leftSlantedSans,
                        ),
                        SpanStyle(
                            color = contentColor.copy(alpha = 0.78f),
                            fontFamily = NimbusSansDisplay,
                            fontWeight = FontWeight.Bold,
                            textGeometricTransform = leftSlantedSans,
                        ),
                    ),
            )
        }

    val topLayout =
        remember(topAnnotated, topStyle, density) {
            textMeasurer.measure(
                text = topAnnotated,
                style = topStyle,
                softWrap = false,
                maxLines = 1,
            )
        }
    val bottomLayout =
        remember(bottomAnnotated, bottomStyle, density) {
            textMeasurer.measure(
                text = bottomAnnotated,
                style = bottomStyle,
                softWrap = false,
                maxLines = 1,
            )
        }

    val gapPx = with(density) { (if (fontSize.value < 50f) 2.dp else 4.dp).toPx() }
    val verticalPaddingPx = with(density) { (if (fontSize.value < 50f) 10.dp else 14.dp).toPx() }
    val centerBiasPx = 0f
    val minHeightDp = if (fontSize.value < 50f) 76.dp else 116.dp
    val stageHeight =
        with(density) {
            ((topLayout.size.height + bottomLayout.size.height + gapPx).coerceAtLeast(1f) + verticalPaddingPx * 2)
                .toDp()
                .coerceAtLeast(minHeightDp)
        }

    Surface(
        shape = HeroStageTopShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier.fillMaxWidth().height(stageHeight).clearAndSetSemantics { },
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val topUnit = topLayout.size.width.toFloat().coerceAtLeast(1f)
                        val bottomUnit = bottomLayout.size.width.toFloat().coerceAtLeast(1f)
                        val speedPx = HERO_MARQUEE_SPEED_DP_PER_SECOND.dp.toPx()
                        val blockHeight = topLayout.size.height + gapPx + bottomLayout.size.height
                        val topY = (size.height - blockHeight) / 2f - centerBiasPx
                        val bottomY = topY + topLayout.size.height + gapPx

                        onDrawBehind {
                            val travel = elapsedNanos / 1_000_000_000.0 * speedPx
                            clipRect {
                                var x = marqueeRowStart(travel, topUnit, movesRight = true)
                                while (x < size.width) {
                                    drawText(topLayout, topLeft = Offset(x, topY))
                                    x += topUnit
                                }
                                x = marqueeRowStart(travel, bottomUnit, movesRight = false)
                                while (x < size.width) {
                                    drawText(bottomLayout, topLeft = Offset(x, bottomY))
                                    x += bottomUnit
                                }
                            }
                        }
                    },
        )
    }
}

internal fun buildMarqueeAnnotated(
    raw: String,
    styles: List<SpanStyle>,
): AnnotatedString =
    buildAnnotatedString {
        val primary = styles.firstOrNull() ?: SpanStyle()
        val segments = raw.split('|').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) {
            withStyle(primary) { append("AURIYA") }
            append(PHRASE_GAP)
            return@buildAnnotatedString
        }
        segments.forEachIndexed { index, segment ->
            val style = styles[index % styles.size]
            withStyle(style) { append(segment) }
            append(PHRASE_GAP)
        }
    }

@Preview(name = "Hero light phone", widthDp = 360)
@Preview(name = "Hero dark phone", widthDp = 360, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ExpressiveTypoHeroCardPreview() {
    AuriyaTheme {
        ExpressiveTypoHeroCard(
            topKineticText = "UPDATE | NEW UPDATE | UPDATE",
            bottomKineticText = "UPDATE | RELEASE v2.2.2 | UPDATE | AURIYA",
        ) {
            Text(
                text = stringResource(R.string.ota_title_available),
                style = MaterialTheme.typography.headlineMedium,
            )
        }
    }
}
