package dev.auriya.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.auriya.app.ui.theme.GoogleSansRounded
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private val SegmentLeadSpring = spring<Float>(dampingRatio = 0.84f, stiffness = 700f)
private val SegmentTrailSpring = spring<Float>(dampingRatio = 0.84f, stiffness = 340f)

/**
 * Computes bounds for the sliding indicator pill across [itemCount] equal-width segments.
 */
internal object SegmentedPillGeometry {
    fun computeIndicatorRect(
        rowWidth: Float,
        rowHeight: Float,
        itemCount: Int,
        start: Float,
        end: Float,
    ): Rect? {
        if (itemCount <= 0 || rowWidth <= 0f || rowHeight <= 0f) return null
        val slotWidth = rowWidth / itemCount
        val leftIndex = minOf(start, end)
        val rightIndex = maxOf(start, end)
        return Rect(
            left = leftIndex * slotWidth,
            top = 0f,
            right = (rightIndex + 1f) * slotWidth,
            bottom = rowHeight,
        )
    }
}

@Composable
fun SegmentedControl(
    items: List<String>,
    selectedIndex: Int,
    onItemSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    activeColor: Color = MaterialTheme.colorScheme.primary,
    activeTextColor: Color = MaterialTheme.colorScheme.onPrimary,
    inactiveTextColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    cornerRadius: Int = 16,
    itemCornerRadius: Int = 12,
    verticalPadding: Int = 10,
) {
    val haptics = LocalAuriyaHaptics.current
    val safeIndex = selectedIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    val startPos = remember { Animatable(safeIndex.toFloat()) }
    val endPos = remember { Animatable(safeIndex.toFloat()) }

    LaunchedEffect(safeIndex, items.size) {
        if (items.isEmpty()) return@LaunchedEffect
        val target = safeIndex.toFloat()
        val movingRight = target > (startPos.value + endPos.value) * 0.5f
        coroutineScope {
            launch { startPos.animateTo(target, if (movingRight) SegmentTrailSpring else SegmentLeadSpring) }
            endPos.animateTo(target, if (movingRight) SegmentLeadSpring else SegmentTrailSpring)
        }
    }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(cornerRadius.dp))
                .background(containerColor)
                .padding(4.dp)
                .drawBehind {
                    val rect =
                        SegmentedPillGeometry.computeIndicatorRect(
                            rowWidth = size.width,
                            rowHeight = size.height,
                            itemCount = items.size,
                            start = startPos.value,
                            end = endPos.value,
                        ) ?: return@drawBehind
                    val corner = CornerRadius(itemCornerRadius.dp.toPx())
                    drawRoundRect(
                        color = activeColor,
                        topLeft = Offset(rect.left, rect.top),
                        size = Size(rect.width, rect.height),
                        cornerRadius = corner,
                    )
                },
    ) {
        items.forEachIndexed { index, title ->
            val isSelected = selectedIndex == index
            val textColor by animateColorAsState(
                targetValue = if (isSelected) activeTextColor else inactiveTextColor,
                animationSpec = tween(durationMillis = 160),
                label = "segment-text-color",
            )
            val interactionSource = remember { MutableInteractionSource() }
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(itemCornerRadius.dp))
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = {
                                if (!isSelected) {
                                    haptics.segment()
                                    onItemSelected(index)
                                }
                            },
                        ).padding(vertical = verticalPadding.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = title,
                    style =
                        MaterialTheme.typography.labelMedium.copy(
                            fontFamily = GoogleSansRounded,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        ),
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
