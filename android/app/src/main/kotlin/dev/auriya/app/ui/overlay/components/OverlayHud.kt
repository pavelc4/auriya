package dev.auriya.app.ui.overlay.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.auriya.app.ui.theme.GoogleSansRounded

data class CpuClusterInfo(
    val name: String,
    val mhz: Long,
    val loadPct: Float,
)

data class CpuCoreInfo(
    val id: Int,
    val mhz: Long,
    val loadPct: Float,
)

data class OverlayTelemetry(
    val fps: String = "--",
    val rawFps: Float = 0f,
    val cpuText: String = "",
    val cpuClusters: List<String> = emptyList(),
    val cpuClusterLabels: List<String> = emptyList(),
    val cpuClusterList: List<CpuClusterInfo> = emptyList(),
    val cpuCoreList: List<CpuCoreInfo> = emptyList(),
    val cpuStyle: String = "tags",
    val cpuLoadPct: Float = 0f,
    val maxCpuFreqGHz: Float = 0f,
    val gpuText: String = "",
    val ramText: String = "",
    val tempText: String = "",
    val batText: String = "",
    val rawCpuTemp: Float = 0f,
    val rawBatTemp: Float = 0f,
)

@Composable
fun OverlayHud(
    telemetry: OverlayTelemetry,
    showFps: Boolean = false,
    showCpu: Boolean = false,
    showGpu: Boolean = false,
    showRam: Boolean = false,
    showTemp: Boolean = false,
    showBattery: Boolean = false,
    textSizeSp: Float = 12f,
    bgOpacity: Float = 0.82f,
    paddingDp: Float = 10f,
    cornerRadiusDp: Float = 14f,
    overlayMode: String = "Full",
    modifier: Modifier = Modifier,
) {
    val isCompact = overlayMode == "Minimal"

    val hasCpu =
        showCpu &&
            (
                telemetry.cpuText.isNotEmpty() ||
                    telemetry.cpuClusters.isNotEmpty() ||
                    telemetry.cpuClusterList.isNotEmpty() ||
                    telemetry.cpuCoreList.isNotEmpty() ||
                    telemetry.cpuLoadPct > 0f
            )
    val hasGpu = showGpu && telemetry.gpuText.isNotEmpty()
    val hasRam = showRam && telemetry.ramText.isNotEmpty()
    val hasTemp = showTemp && telemetry.tempText.isNotEmpty()
    val hasBat = showBattery && telemetry.batText.isNotEmpty()

    if (!showFps && !hasCpu && !hasGpu && !hasRam && !hasTemp && !hasBat) {
        return
    }

    val containerShape = remember(cornerRadiusDp) { RoundedCornerShape(cornerRadiusDp.dp) }
    val backgroundColor =
        MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = bgOpacity.coerceIn(0f, 1f))

    val hPadding = paddingDp.coerceIn(4f, 24f).dp
    val vPadding = (paddingDp * 0.72f).coerceIn(3f, 18f).dp
    val rowGap =
        if (isCompact) {
            (paddingDp * 0.28f).coerceIn(2f, 6f).dp
        } else {
            (paddingDp * 0.32f).coerceIn(2f, 8f).dp
        }

    Column(
        modifier =
            modifier
                .background(backgroundColor, containerShape)
                .padding(horizontal = hPadding, vertical = vPadding),
        verticalArrangement = Arrangement.spacedBy(rowGap),
    ) {
        if (isCompact) {
            CompactHud(
                telemetry = telemetry,
                showFps = showFps,
                hasCpu = hasCpu,
                hasGpu = hasGpu,
                hasRam = hasRam,
                hasTemp = hasTemp,
                hasBat = hasBat,
                textSize = (textSizeSp * 0.86f).coerceIn(8.5f, 18f).sp,
            )
        } else {
            ExpandedHud(
                telemetry = telemetry,
                showFps = showFps,
                hasCpu = hasCpu,
                hasGpu = hasGpu,
                hasRam = hasRam,
                hasTemp = hasTemp,
                hasBat = hasBat,
                textSize = textSizeSp.coerceIn(8f, 22f).sp,
                secondarySize = (textSizeSp * 0.88f).coerceIn(8f, 20f).sp,
            )
        }
    }
}

@Composable
private fun CompactHud(
    telemetry: OverlayTelemetry,
    showFps: Boolean,
    hasCpu: Boolean,
    hasGpu: Boolean,
    hasRam: Boolean,
    hasTemp: Boolean,
    hasBat: Boolean,
    textSize: TextUnit,
) {
    val cpuSummary =
        remember(
            telemetry.cpuLoadPct,
            telemetry.cpuText,
            telemetry.tempText,
            hasCpu,
            hasTemp,
        ) {
            if (!hasCpu) {
                ""
            } else {
                val base =
                    if (telemetry.cpuLoadPct > 0f) {
                        "${telemetry.cpuLoadPct.toInt()}%"
                    } else {
                        telemetry.cpuText
                    }
                if (hasTemp) "$base · ${telemetry.tempText}" else base
            }
        }

    val cpuLabelColor =
        if (hasTemp && telemetry.rawCpuTemp >= 48f) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.secondary
        }
    val batLabelColor =
        if (telemetry.rawBatTemp >= 43f) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }

    if (showFps || hasCpu || (!hasCpu && hasTemp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showFps) {
                CompactItem("FPS", telemetry.fps, MaterialTheme.colorScheme.primary, textSize)
            }
            if (hasCpu) {
                CompactItem("CPU", cpuSummary, cpuLabelColor, textSize)
            } else if (hasTemp) {
                CompactItem("TEMP", telemetry.tempText, cpuLabelColor, textSize)
            }
        }
    }

    if (hasGpu || hasRam || hasBat) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasGpu) {
                CompactItem("GPU", telemetry.gpuText, MaterialTheme.colorScheme.tertiary, textSize)
            }
            if (hasRam) {
                CompactItem("RAM", telemetry.ramText, MaterialTheme.colorScheme.onSurfaceVariant, textSize)
            }
            if (hasBat) {
                CompactItem("BAT", telemetry.batText, batLabelColor, textSize)
            }
        }
    }
}

@Composable
private fun ExpandedHud(
    telemetry: OverlayTelemetry,
    showFps: Boolean,
    hasCpu: Boolean,
    hasGpu: Boolean,
    hasRam: Boolean,
    hasTemp: Boolean,
    hasBat: Boolean,
    textSize: TextUnit,
    secondarySize: TextUnit,
) {
    if (showFps) {
        MetricRow("FPS", telemetry.fps, MaterialTheme.colorScheme.primary, textSize)
    }

    if (hasCpu) {
        val cpuLabelColor = MaterialTheme.colorScheme.secondary
        when {
            telemetry.cpuStyle == "clusters" && telemetry.cpuClusterList.isNotEmpty() -> {
                telemetry.cpuClusterList.forEach { cluster ->
                    val loadPct = cluster.loadPct.coerceIn(0f, 100f).toInt()
                    MetricRow(
                        label = cluster.name.uppercase(),
                        value = "${cluster.mhz} MHz | $loadPct%",
                        labelColor = cpuLabelColor,
                        textSize = secondarySize,
                    )
                }
            }

            telemetry.cpuStyle == "cores" && telemetry.cpuCoreList.isNotEmpty() -> {
                telemetry.cpuCoreList.forEach { core ->
                    val loadPct = core.loadPct.coerceIn(0f, 100f).toInt()
                    MetricRow(
                        label = "C${core.id}",
                        value = "${core.mhz} MHz | $loadPct%",
                        labelColor = cpuLabelColor,
                        textSize = secondarySize,
                    )
                }
            }

            else -> {
                val cpuValue =
                    remember(
                        telemetry.cpuStyle,
                        telemetry.cpuClusterLabels,
                        telemetry.cpuClusters,
                        telemetry.cpuText,
                        telemetry.cpuLoadPct,
                        telemetry.tempText,
                        hasTemp,
                    ) {
                        val base =
                            when {
                                telemetry.cpuStyle == "overview" ->
                                    telemetry.cpuText.ifEmpty { "${telemetry.cpuLoadPct.toInt()}%" }

                                telemetry.cpuClusterLabels.isNotEmpty() && telemetry.cpuClusters.isNotEmpty() ->
                                    telemetry.cpuClusterLabels
                                        .zip(telemetry.cpuClusters)
                                        .joinToString(" · ") { (lbl, frq) -> "$lbl $frq" }

                                telemetry.cpuText.isNotEmpty() -> telemetry.cpuText
                                else -> telemetry.cpuClusters.joinToString(" ")
                            }
                        if (hasTemp) "$base | ${telemetry.tempText}" else base
                    }
                val color =
                    if (hasTemp && telemetry.rawCpuTemp >= 48f) {
                        MaterialTheme.colorScheme.error
                    } else {
                        cpuLabelColor
                    }
                MetricRow("CPU", cpuValue, color, textSize)
            }
        }
    }

    if (hasTemp && (!hasCpu || telemetry.cpuStyle == "clusters" || telemetry.cpuStyle == "cores")) {
        val tempColor =
            if (telemetry.rawCpuTemp >= 48f) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.secondary
            }
        MetricRow("TEMP", telemetry.tempText, tempColor, textSize)
    }

    if (hasGpu) {
        MetricRow("GPU", telemetry.gpuText, MaterialTheme.colorScheme.tertiary, textSize)
    }

    if (hasRam) {
        MetricRow("RAM", telemetry.ramText, MaterialTheme.colorScheme.onSurfaceVariant, textSize)
    }

    if (hasBat) {
        val batColor =
            if (telemetry.rawBatTemp >= 43f) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        MetricRow("BAT", telemetry.batText, batColor, textSize)
    }
}

@Composable
private fun CompactItem(
    label: String,
    value: String,
    labelColor: Color,
    textSize: TextUnit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = textSize,
            fontFamily = GoogleSansRounded,
            fontWeight = FontWeight.ExtraBold,
            color = labelColor,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = value,
            fontSize = textSize,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun MetricRow(
    label: String,
    value: String,
    labelColor: Color,
    textSize: TextUnit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = textSize,
            fontFamily = GoogleSansRounded,
            fontWeight = FontWeight.ExtraBold,
            color = labelColor,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = value,
            fontSize = textSize,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
        )
    }
}
