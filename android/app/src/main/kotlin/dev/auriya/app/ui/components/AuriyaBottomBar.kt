package dev.auriya.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.auriya.app.data.NavMode
import dev.auriya.app.data.NavType
import dev.auriya.app.ui.theme.AuriyaTokens
import dev.auriya.app.ui.theme.GoogleSansRounded
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

data class AuriyaNavItem(
    val label: String,
    val icon: ImageVector,
)

@Composable
fun AuriyaBottomBar(
    items: List<AuriyaNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    mode: NavMode,
    type: NavType,
    cornerRadius: Int,
    backdropLayer: GraphicsLayer? = null,
) {
    if (type == NavType.MODERN) {
        ModernBar(items, selectedIndex, onSelect, mode, cornerRadius, backdropLayer)
    } else {
        when (mode) {
            NavMode.STANDARD -> StandardBar(items, selectedIndex, onSelect, cornerRadius)
            NavMode.FLOATING -> FloatingPillBar(items, selectedIndex, onSelect, backdropLayer)
        }
    }
}

@Composable
private fun StandardBar(
    items: List<AuriyaNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    cornerRadius: Int = 24,
) {
    Surface(
        shape =
            RoundedCornerShape(
                topStart = cornerRadius.dp,
                topEnd = cornerRadius.dp,
                bottomStart = 0.dp,
                bottomEnd = 0.dp,
            ),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 2.dp,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        NavigationBar(
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
        ) {
            items.forEachIndexed { index, item ->
                NavigationBarItem(
                    selected = selectedIndex == index,
                    onClick = { onSelect(index) },
                    label = { Text(item.label, fontFamily = GoogleSansRounded, fontWeight = FontWeight.SemiBold) },
                    icon = { Icon(item.icon, contentDescription = item.label) },
                    colors =
                        NavigationBarItemDefaults.colors(
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            selectedTextColor = MaterialTheme.colorScheme.onSurface,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                )
            }
        }
    }
}

@Composable
private fun FloatingPillBar(
    items: List<AuriyaNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    backdropLayer: GraphicsLayer?,
) {
    Box(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        contentAlignment = Alignment.BottomCenter,
    ) {
        ProgressiveBottomBackdropScrim(
            backdropLayer = backdropLayer,
            scrimColor = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.matchParentSize(),
        )
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp, top = AuriyaTokens.padding.smaller),
            horizontalArrangement = Arrangement.Center,
        ) {
            val blurDp = LocalBlurIntensityDp.current
            FrostedBackdropSurface(
                backdropLayer = backdropLayer,
                shape = RoundedCornerShape(AuriyaTokens.rounding.full),
                tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.74f),
                blurSpec = BlurRadiusSpec.uniform(blurDp),
            ) {
                Row(
                    modifier =
                        Modifier
                            .height(74.dp)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items.forEachIndexed { index, item ->
                        PillNavItem(
                            item = item,
                            selected = selectedIndex == index,
                            onClick = { onSelect(index) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PillNavItem(
    item: AuriyaNavItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            Color.Transparent
        },
        animationSpec = tween(durationMillis = 250),
        label = "nav-bg",
    )
    val fg by animateColorAsState(
        if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
        },
        animationSpec = tween(durationMillis = 250),
        label = "nav-fg",
    )
    val interactionSource = remember { MutableInteractionSource() }

    val haptics = LocalAuriyaHaptics.current
    Box(
        modifier =
            Modifier
                .height(52.dp)
                .bouncyClickable(scaleDown = 0.94f) {
                    if (!selected) haptics.segment()
                    onClick()
                }.clip(CircleShape)
                .background(bg)
                .padding(horizontal = if (selected) 20.dp else 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier =
                Modifier.animateContentSize(
                    animationSpec =
                        spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium,
                        ),
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = item.label,
                tint = fg,
                modifier = Modifier.size(24.dp),
            )

            AnimatedVisibility(
                visible = selected,
                enter =
                    fadeIn(animationSpec = tween(180)) +
                        expandHorizontally(
                            animationSpec =
                                spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                        ),
                exit =
                    fadeOut(animationSpec = tween(150)) +
                        shrinkHorizontally(
                            animationSpec = tween(150),
                        ),
            ) {
                Row {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = item.label,
                        color = fg,
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = GoogleSansRounded,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private val NavHighlightLead = spring<Float>(dampingRatio = 0.82f, stiffness = 700f)
private val NavHighlightTrail = spring<Float>(dampingRatio = 0.82f, stiffness = 320f)
private val PillRise = spring<Float>(dampingRatio = 0.55f, stiffness = 420f)
private val PillSettle = spring<Float>(dampingRatio = 0.7f, stiffness = 300f)
private const val TAP_SETTLE_MS = 450L

/**
 * Pure geometry calculation for an elastic sliding indicator pill across [tabCount] equal slots.
 */
internal object NavPillGeometry {
    fun computeIndicatorRect(
        rowWidth: Float,
        tabCount: Int,
        start: Float,
        end: Float,
        indicatorTopPx: Float,
        indicatorWidthPx: Float,
        indicatorHeightPx: Float,
        liftGrowPx: Float,
    ): Rect? {
        if (tabCount <= 0 || rowWidth <= 0f) return null
        val slot = rowWidth / tabCount
        val leftIndex = minOf(start, end)
        val rightIndex = maxOf(start, end)
        val halfW = minOf(indicatorWidthPx * 0.5f, slot * 0.42f)
        val left = (leftIndex + 0.5f) * slot - halfW - liftGrowPx
        val right = (rightIndex + 0.5f) * slot + halfW + liftGrowPx
        val top = indicatorTopPx - liftGrowPx * 0.5f
        val bottom = indicatorTopPx + indicatorHeightPx + liftGrowPx * 0.5f
        return Rect(left, top, right, bottom)
    }
}

@Stable
private class NavPillState(
    initial: Int,
) {
    val start = Animatable(initial.coerceAtLeast(0).toFloat())
    val end = Animatable(initial.coerceAtLeast(0).toFloat())
    val lift = Animatable(0f)

    suspend fun moveTo(target: Float) =
        coroutineScope {
            val movingRight = target > (start.value + end.value) / 2f
            launch { start.animateTo(target, if (movingRight) NavHighlightTrail else NavHighlightLead) }
            end.animateTo(target, if (movingRight) NavHighlightLead else NavHighlightTrail)
        }
}

@Composable
private fun rememberNavPill(selectedIndex: Int): NavPillState {
    val pill = remember { NavPillState(selectedIndex) }
    LaunchedEffect(selectedIndex) {
        if (selectedIndex >= 0) {
            pill.moveTo(selectedIndex.toFloat())
        }
    }
    return pill
}

@Composable
private fun Modifier.navPillGesture(
    pill: NavPillState,
    tabCount: Int,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
): Modifier {
    val lit by rememberUpdatedState(selectedIndex)
    val pick by rememberUpdatedState(onPick)
    return pointerInput(pill, tabCount) {
        if (tabCount <= 0) return@pointerInput
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val slot = size.width.toFloat() / tabCount
                fun tabAt(x: Float): Float = (x / slot - 0.5f).coerceIn(0f, tabCount - 1f)
                launch { pill.lift.animateTo(1f, PillRise) }
                launch { pill.moveTo(tabAt(down.position.x)) }
                var dragging = false
                var travel = 0f
                var x = down.position.x
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    travel += change.positionChange().x
                    x = change.position.x
                    if (!dragging && abs(travel) > viewConfiguration.touchSlop) dragging = true
                    if (dragging) {
                        change.consume()
                        launch { pill.moveTo(tabAt(x)) }
                    }
                }
                launch { pill.lift.animateTo(0f, PillSettle) }
                val target = tabAt(x).roundToInt().coerceIn(0, tabCount - 1)
                launch { pill.moveTo(target.toFloat()) }
                if (dragging) {
                    pick(target)
                } else {
                    launch {
                        delay(TAP_SETTLE_MS)
                        if (lit >= 0 && lit != target) pill.moveTo(lit.toFloat())
                    }
                }
            }
        }
    }
}

@Composable
private fun ModernBar(
    items: List<AuriyaNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    mode: NavMode,
    cornerRadius: Int,
    backdropLayer: GraphicsLayer?,
) {
    when (mode) {
        NavMode.STANDARD -> ModernStandardBar(items, selectedIndex, onSelect, cornerRadius, backdropLayer)
        NavMode.FLOATING -> ModernFloatingBar(items, selectedIndex, onSelect, cornerRadius, backdropLayer)
    }
}

@Composable
private fun ModernStandardBar(
    items: List<AuriyaNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    cornerRadius: Int,
    backdropLayer: GraphicsLayer?,
) {
    val barShape =
        RoundedCornerShape(
            topStart = cornerRadius.dp,
            topEnd = cornerRadius.dp,
            bottomStart = 0.dp,
            bottomEnd = 0.dp,
        )
    val blurDp = LocalBlurIntensityDp.current
    val startBlur = (blurDp * 0.65f).coerceAtLeast(0.dp)
    val endBlur = (blurDp * 1.25f).coerceAtMost(32.dp)
    FrostedBackdropSurface(
        backdropLayer = backdropLayer,
        shape = barShape,
        tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f),
        blurSpec = BlurRadiusSpec.verticalGradient(startRadius = startBlur, endRadius = endBlur),
        modifier = Modifier.fillMaxWidth(),
    ) {
        ModernNavRow(
            items = items,
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            indicatorTopPaddingDp = 12f,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                    .height(80.dp)
                    .padding(horizontal = 8.dp),
        )
    }
}

@Composable
private fun ModernFloatingBar(
    items: List<AuriyaNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    cornerRadius: Int,
    backdropLayer: GraphicsLayer?,
) {
    Box(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        contentAlignment = Alignment.BottomCenter,
    ) {
        ProgressiveBottomBackdropScrim(
            backdropLayer = backdropLayer,
            scrimColor = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.matchParentSize(),
        )
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp, top = AuriyaTokens.padding.smaller, start = 16.dp, end = 16.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            val blurDp = LocalBlurIntensityDp.current
            FrostedBackdropSurface(
                backdropLayer = backdropLayer,
                shape = RoundedCornerShape(cornerRadius.dp),
                tintColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.74f),
                blurSpec = BlurRadiusSpec.uniform(blurDp),
                modifier = Modifier.widthIn(max = 380.dp).fillMaxWidth(),
            ) {
                ModernNavRow(
                    items = items,
                    selectedIndex = selectedIndex,
                    onSelect = onSelect,
                    indicatorTopPaddingDp = 10f,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(74.dp)
                            .padding(horizontal = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun ModernNavRow(
    items: List<AuriyaNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    indicatorTopPaddingDp: Float,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalAuriyaHaptics.current
    val pill = rememberNavPill(selectedIndex)
    val pillBaseColor = MaterialTheme.colorScheme.primary

    Row(
        modifier =
            modifier
                .navPillGesture(
                    pill = pill,
                    tabCount = items.size,
                    selectedIndex = selectedIndex,
                    onPick = { target ->
                        if (target != selectedIndex) haptics.segment()
                        onSelect(target)
                    },
                ).drawBehind {
                    val lift = pill.lift.value
                    val grow = lift * 3.dp.toPx()
                    val rect =
                        NavPillGeometry.computeIndicatorRect(
                            rowWidth = size.width,
                            tabCount = items.size,
                            start = pill.start.value,
                            end = pill.end.value,
                            indicatorTopPx = indicatorTopPaddingDp.dp.toPx(),
                            indicatorWidthPx = 64.dp.toPx(),
                            indicatorHeightPx = 32.dp.toPx(),
                            liftGrowPx = grow,
                        ) ?: return@drawBehind
                    val pillAlpha = 0.14f + 0.08f * lift
                    val radius = CornerRadius(rect.height * 0.5f)
                    drawRoundRect(
                        color = pillBaseColor.copy(alpha = pillAlpha),
                        topLeft = Offset(rect.left, rect.top),
                        size = Size(rect.width, rect.height),
                        cornerRadius = radius,
                    )
                },
        verticalAlignment = Alignment.Top,
    ) {
        items.forEachIndexed { index, item ->
            ModernNavItem(
                item = item,
                selected = selectedIndex == index,
                indicatorTopPaddingDp = indicatorTopPaddingDp,
                onClick = {
                    if (selectedIndex != index) haptics.segment()
                    onSelect(index)
                },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun ModernNavItem(
    item: AuriyaNavItem,
    selected: Boolean,
    indicatorTopPaddingDp: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }

    val iconScale by animateFloatAsState(
        targetValue = if (selected) 1.15f else 1f,
        animationSpec =
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        label = "modern-icon-scale",
    )
    val iconColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = 180),
        label = "modern-icon-color",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = 180),
        label = "modern-text-color",
    )

    Column(
        modifier =
            modifier
                .clip(RoundedCornerShape(14.dp))
                .clickable(
                    interactionSource = interactionSource,
                    onClick = onClick,
                    indication = null,
                ).padding(top = indicatorTopPaddingDp.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(64.dp, 32.dp),
        ) {
            Icon(
                imageVector = item.icon,
                contentDescription = item.label,
                tint = iconColor,
                modifier =
                    Modifier
                        .size(24.dp)
                        .graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                        },
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = item.label,
            color = textColor,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
