package dev.auriya.app.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.auriya.app.R
import dev.auriya.app.data.MotionSpeed
import dev.auriya.app.ui.components.BottomFadePreviewFrame
import dev.auriya.app.ui.components.bouncyClickable
import dev.auriya.app.ui.components.recordBackdrop
import dev.auriya.app.ui.theme.GoogleSansRounded
import kotlinx.coroutines.delay

@Composable
internal fun DockedNavCornerPreview(
    cornerRadiusDp: Int,
    cardSurfaceColor: Color,
    modifier: Modifier = Modifier,
) {
    val navShape = RoundedCornerShape(topStart = cornerRadiusDp.dp)
    val navSurfaceColor = MaterialTheme.colorScheme.surfaceContainerLow
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val onPrimaryContainer = MaterialTheme.colorScheme.onPrimaryContainer

    Box(modifier = modifier) {
        Surface(
            shape = navShape,
            color = navSurfaceColor,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .align(Alignment.BottomEnd),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(start = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier =
                                Modifier
                                    .size(width = 48.dp, height = 28.dp)
                                    .clip(CircleShape)
                                    .background(primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Home,
                                contentDescription = null,
                                tint = onPrimaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.nav_home),
                            fontSize = 10.sp,
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier.size(width = 48.dp, height = 28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SportsEsports,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.nav_games),
                            fontSize = 10.sp,
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }

                // Soft right-edge fade showing only the left side of the docked navbar.
                Spacer(
                    modifier =
                        Modifier
                            .align(Alignment.CenterEnd)
                            .width(34.dp)
                            .fillMaxHeight()
                            .background(Brush.horizontalGradient(listOf(Color.Transparent, cardSurfaceColor))),
                )
            }
        }
    }
}

@Composable
internal fun BlurPhonePreview(
    blurRadiusDp: Int,
    cardSurfaceColor: Color,
    modifier: Modifier = Modifier,
) {
    val sampleLayer = rememberGraphicsLayer()
    val frameBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val heroStart = MaterialTheme.colorScheme.primary
    val heroMid = MaterialTheme.colorScheme.tertiary
    val heroEnd = MaterialTheme.colorScheme.secondaryContainer
    val inkColor = MaterialTheme.colorScheme.onSurface
    val mutedRowColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.22f)
    val navShape = CircleShape

    BottomFadePreviewFrame(
        fadeColor = cardSurfaceColor,
        modifier = modifier,
    ) {
        // Record underlying colorful hero + skeleton rows so top bar and bottom pill blur live content.
        Canvas(
            modifier =
                Modifier
                    .fillMaxSize()
                    .recordBackdrop(sampleLayer),
        ) {
            drawRect(frameBg)
            val side = 9.dp.toPx()
            drawRoundRect(
                brush = Brush.linearGradient(listOf(heroStart, heroMid, heroEnd)),
                topLeft = Offset(side, 8.dp.toPx()),
                size = Size(size.width - side * 2f, 54.dp.toPx()),
                cornerRadius = CornerRadius(10.dp.toPx()),
            )
            var y = 69.dp.toPx()
            repeat(3) {
                drawRoundRect(
                    color = mutedRowColor,
                    topLeft = Offset(side, y),
                    size = Size(13.dp.toPx(), 13.dp.toPx()),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                )
                drawRoundRect(
                    color = inkColor.copy(alpha = 0.45f),
                    topLeft = Offset(side + 17.dp.toPx(), y + 2.dp.toPx()),
                    size = Size(38.dp.toPx(), 4.dp.toPx()),
                    cornerRadius = CornerRadius(2.dp.toPx()),
                )
                drawRoundRect(
                    color = mutedRowColor,
                    topLeft = Offset(side + 17.dp.toPx(), y + 8.dp.toPx()),
                    size = Size(24.dp.toPx(), 3.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                )
                y += 18.dp.toPx()
            }
        }

        val headerTint =
            if (blurRadiusDp > 0) {
                frameBg.copy(alpha = 0.24f)
            } else {
                cardSurfaceColor.copy(alpha = 0.85f)
            }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .then(
                        if (blurRadiusDp > 0) {
                            Modifier
                                .blur {
                                    blurRadiusSpec = BlurRadiusSpec.uniform((blurRadiusDp * 0.65f).dp)
                                    edgeTreatment = BlurredEdgeTreatment.Rectangle
                                }.drawBehind {
                                    clipRect { drawLayer(sampleLayer) }
                                    drawRect(headerTint)
                                }
                        } else {
                            Modifier.drawBehind { drawRect(headerTint) }
                        },
                    ),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 9.dp, vertical = 10.dp),
        ) {
            Box(Modifier.size(10.dp).background(inkColor.copy(alpha = 0.82f), CircleShape))
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(width = 16.dp, height = 4.dp).background(inkColor.copy(alpha = 0.72f), CircleShape))
        }

        val pillTint =
            if (blurRadiusDp > 0) {
                frameBg.copy(alpha = 0.56f)
            } else {
                frameBg.copy(alpha = 0.94f)
            }
        Box(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 18.dp)
                    .size(width = 76.dp, height = 18.dp)
                    .clip(navShape),
        ) {
            if (blurRadiusDp > 0) {
                Box(
                    modifier =
                        Modifier
                            .matchParentSize()
                            .blur {
                                blurRadiusSpec = BlurRadiusSpec.uniform(blurRadiusDp.dp)
                                edgeTreatment = BlurredEdgeTreatment(navShape)
                            }.drawBehind {
                                clipRect { drawLayer(sampleLayer) }
                                drawRect(pillTint)
                            },
                )
            } else {
                Box(modifier = Modifier.matchParentSize().drawBehind { drawRect(pillTint) })
            }
        }
    }
}

@Composable
internal fun AnimationTrackPreview(
    motionSpeed: MotionSpeed,
    cardSurfaceColor: Color,
    modifier: Modifier = Modifier,
) {
    val spatialSpec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val travel = remember { Animatable(0f) }

    LaunchedEffect(motionSpeed) {
        if (motionSpeed == MotionSpeed.OFF) {
            travel.snapTo(0f)
            return@LaunchedEffect
        }
        var target = 1f
        while (true) {
            travel.animateTo(target, spatialSpec)
            delay(550)
            target = 1f - target
        }
    }

    val trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.30f)
    val dotColor =
        if (motionSpeed != MotionSpeed.OFF) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        }

    // Draw-only track and gliding dot avoids subcomposition (BoxWithConstraints) and relayouts.
    BottomFadePreviewFrame(
        fadeColor = cardSurfaceColor,
        modifier = modifier,
    ) {
        Spacer(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(cardSurfaceColor.copy(alpha = 0.15f))
                    .drawWithCache {
                        val cy = size.height / 2f - 10.dp.toPx()
                        val trackPad = 14.dp.toPx()
                        val dotRadius = 12.dp.toPx()
                        val dotInset = 10.dp.toPx() + dotRadius
                        val strokePx = 2.5.dp.toPx()

                        onDrawBehind {
                            drawLine(
                                color = trackColor,
                                start = Offset(trackPad, cy),
                                end = Offset(size.width - trackPad, cy),
                                strokeWidth = strokePx,
                                cap = StrokeCap.Round,
                            )
                            val dotSpan = (size.width - dotInset * 2f).coerceAtLeast(0f)
                            val dotX = dotInset + dotSpan * travel.value
                            drawCircle(
                                color = dotColor,
                                radius = dotRadius,
                                center = Offset(dotX, cy),
                            )
                        }
                    },
        )
    }
}

@Composable
internal fun HapticPadPreview(
    enabled: Boolean,
    pulseScale: Animatable<Float, AnimationVector1D>,
    waveProgress: Animatable<Float, AnimationVector1D>,
    cardSurfaceColor: Color,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val ringColor = if (enabled) primaryColor else MaterialTheme.colorScheme.onSurfaceVariant

    BottomFadePreviewFrame(
        fadeColor = cardSurfaceColor,
        modifier = modifier,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(cardSurfaceColor.copy(alpha = 0.15f))
                    .bouncyClickable(scaleDown = 0.96f, onClick = onTap)
                    .drawBehind {
                        val p = waveProgress.value
                        if (p < 1f && enabled) {
                            val baseR = 24.dp.toPx()
                            val maxR = size.minDimension * 0.46f
                            val r = baseR + (maxR - baseR) * p
                            drawCircle(
                                color = ringColor.copy(alpha = (1f - p) * 0.48f),
                                radius = r,
                                center = Offset(size.width / 2f, size.height / 2f - 6.dp.toPx()),
                                style = Stroke(width = 2.5.dp.toPx()),
                            )
                        }
                    },
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = CircleShape,
                color =
                    if (enabled) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    },
                modifier =
                    Modifier
                        .offset(y = (-6).dp)
                        .size(52.dp)
                        .graphicsLayer {
                            val s = pulseScale.value
                            scaleX = s
                            scaleY = s
                        },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Vibration,
                        contentDescription = null,
                        tint =
                            if (enabled) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun CornerBlockPreview(
    cornerRadiusDp: Int,
    modifier: Modifier = Modifier,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val primaryContainerColor = MaterialTheme.colorScheme.primaryContainer

    Box(modifier = modifier.padding(start = 18.dp, bottom = 22.dp)) {
        Surface(
            shape = RoundedCornerShape(bottomStart = cornerRadiusDp.dp),
            color = primaryContainerColor,
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                contentAlignment = Alignment.BottomStart,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(
                        modifier =
                            Modifier
                                .size(width = 56.dp, height = 8.dp)
                                .clip(CircleShape)
                                .background(primaryColor.copy(alpha = 0.55f)),
                    )
                    Box(
                        modifier =
                            Modifier
                                .size(width = 36.dp, height = 6.dp)
                                .clip(CircleShape)
                                .background(primaryColor.copy(alpha = 0.30f)),
                    )
                }
            }
        }
    }
}
