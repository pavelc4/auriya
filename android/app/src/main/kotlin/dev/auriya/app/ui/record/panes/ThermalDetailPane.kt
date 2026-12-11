package dev.auriya.app.ui.record.panes

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.auriya.app.R
import dev.auriya.app.data.stats.Thermal
import dev.auriya.app.data.stats.ThermalThrottling
import dev.auriya.app.data.stats.ThrottlingStatus
import dev.auriya.app.data.stats.headroomC
import dev.auriya.app.data.stats.maxTemperatureC
import dev.auriya.app.data.stats.thermalThresholdC
import dev.auriya.app.data.stats.thresholdProgress
import dev.auriya.app.data.stats.throttlingStatus
import dev.auriya.app.ui.record.components.ThrottlingStatusBadge
import dev.auriya.app.ui.record.components.color
import dev.auriya.app.ui.record.components.labelRes
import dev.auriya.app.ui.theme.AuriyaTokens
import dev.auriya.app.ui.theme.AuriyaTheme

@Composable
fun ThermalDetailPane(
    thermal: Thermal,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxSize(),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 16.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. Thermal Insight Card (XKM Wavy Circle Style)
            item(key = "thermal_insight", contentType = "insight") {
                ThermalInsightCard(thermal = thermal)
            }

            item(key = "thermal_characteristics_label", contentType = "section_label") {
                Text(
                    text = stringResource(R.string.record_sec_thermal_characteristics),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                )
            }

            item(key = "thermal_characteristics", contentType = "characteristics") {
                ThermalCharacteristics(thermal = thermal)
            }

            // 3. Sensor Zones Breakdown
            item(key = "thermal_zones_label", contentType = "section_label") {
                Text(
                    text = stringResource(R.string.record_sec_sensor_zones),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                )
            }

            if (thermal.cpu_c?.isFinite() == true) {
                item(key = "cpu_temperature", contentType = "sensor") {
                    SensorDetailCard(
                        title = stringResource(R.string.record_cpu_processor),
                        temp = thermal.cpu_c,
                        icon = Icons.Outlined.Memory,
                        desc = stringResource(R.string.record_cpu_sensor_desc),
                        threshold = thermal.throttling?.cpu_threshold_c,
                    )
                }
            }

            if (thermal.gpu_c?.isFinite() == true) {
                item(key = "gpu_temperature", contentType = "sensor") {
                    SensorDetailCard(
                        title = stringResource(R.string.record_gpu_processor),
                        temp = thermal.gpu_c,
                        icon = Icons.Outlined.DeveloperBoard,
                        desc = stringResource(R.string.record_gpu_sensor_desc),
                        threshold = thermal.throttling?.gpu_threshold_c,
                    )
                }
            }

            if (thermal.battery_c?.isFinite() == true) {
                item(key = "battery_temperature", contentType = "sensor") {
                    SensorDetailCard(
                        title = stringResource(R.string.record_battery_cell),
                        temp = thermal.battery_c,
                        icon = Icons.Outlined.BatteryChargingFull,
                        desc = stringResource(R.string.record_battery_sensor_desc),
                    )
                }
            }
        }
    }
}

/**
 * Material Design card displaying thermal insight information with wavy circular gauge
 */
@Composable
fun ThermalInsightCard(
    thermal: Thermal,
    modifier: Modifier = Modifier,
) {
    val maxTemp = thermal.maxTemperatureC()
    val status = thermal.throttlingStatus()
    val primaryColor = status.color()

    Card(
        modifier = modifier.fillMaxWidth().animateContentSize(),
        shape = RoundedCornerShape(28.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // Header: Icon + Title + Status Badge
            FlowRow(
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AuriyaTokens.padding.small),
                verticalArrangement = Arrangement.spacedBy(AuriyaTokens.padding.smaller),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .size(36.dp)
                                .background(
                                    MaterialTheme.colorScheme.primaryContainer,
                                    RoundedCornerShape(12.dp),
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeviceThermostat,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.record_thermal_insight),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                ThrottlingStatusBadge(status = status)
            }

            // Content: Wavy Circular Gauge + Stats Column
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(AuriyaTokens.padding.normal),
            ) {
                // Wavy Circular Temperature Gauge (Tighter wave)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(136.dp * LocalDensity.current.fontScale.coerceAtMost(2f)),
                ) {
                    // Background Track
                    WavyCircularProgressIndicator(
                        progress = 1f,
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        strokeWidth = 12.dp,
                        amplitude = 2.dp,
                        frequency = 12,
                    )

                    WavyCircularProgressIndicator(
                        progress = thermal.thresholdProgress() ?: 0f,
                        modifier = Modifier.fillMaxSize(),
                        color = primaryColor,
                        strokeWidth = 12.dp,
                        amplitude = 2.dp,
                        frequency = 12,
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = maxTemp?.let { "%.1f°C".format(it) } ?: "--",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Black,
                            color = primaryColor,
                        )
                        Text(
                            text = stringResource(R.string.record_peak_sensor),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp,
                        )
                    }
                }

                // Stats Column (CPU Junction, Battery Cell, Thermal State)
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.widthIn(min = 120.dp).weight(1f),
                ) {
                    ThermalInsightItem(
                        label = stringResource(R.string.record_cpu_processor),
                        value = thermal.cpu_c?.takeIf { it.isFinite() }?.let { "%.1f°C".format(it) } ?: "--",
                        icon = Icons.Outlined.Memory,
                        color = thermal.throttling?.cpu_throttled.throttlingStatus().color(),
                    )
                    ThermalInsightItem(
                        label = stringResource(R.string.record_gpu_processor),
                        value = thermal.gpu_c?.takeIf { it.isFinite() }?.let { "%.1f°C".format(it) } ?: "--",
                        icon = Icons.Outlined.DeveloperBoard,
                        color = thermal.throttling?.gpu_throttled.throttlingStatus().color(),
                    )
                    ThermalInsightItem(
                        label = stringResource(R.string.record_battery_cell),
                        value = thermal.battery_c?.takeIf { it.isFinite() }?.let { "%.1f°C".format(it) } ?: "--",
                        icon = Icons.Outlined.BatteryChargingFull,
                        color =
                            if (thermal.battery_c != null &&
                                thermal.battery_c >= 45f
                            ) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                    )
                    ThermalInsightItem(
                        label = stringResource(R.string.record_thermal_throttling),
                        value = stringResource(status.labelRes()),
                        icon = Icons.Outlined.DeviceThermostat,
                        color = primaryColor,
                    )
                }
            }
        }
    }
}

/**
 * Wavy circular progress indicator with animated progress
 */
@Composable
fun WavyCircularProgressIndicator(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color,
    strokeWidth: Dp,
    amplitude: Dp = 2.dp,
    frequency: Int = 14,
) {
    val strokeWidthPx = with(LocalDensity.current) { strokeWidth.toPx() }
    val amplitudePx = with(LocalDensity.current) { amplitude.toPx() }

    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec =
            tween(
                durationMillis = 800,
                easing = FastOutSlowInEasing,
            ),
        label = "thermal_wavy_progress",
    )

    Canvas(modifier = modifier) {
        val radius = (size.minDimension - strokeWidthPx - amplitudePx * 2) / 2
        val center = Offset(size.width / 2, size.height / 2)
        val path = Path()

        val startAngle = -90f
        val sweepAngle = 360f * animatedProgress

        for (angle in 0..sweepAngle.toInt()) {
            val currentAngle = startAngle + angle
            val rad = Math.toRadians(currentAngle.toDouble())

            val wavePhase = Math.toRadians((angle * frequency).toDouble())
            val r = radius + amplitudePx * kotlin.math.sin(wavePhase)

            val x = center.x + r * kotlin.math.cos(rad)
            val y = center.y + r * kotlin.math.sin(rad)

            if (angle == 0) {
                path.moveTo(x.toFloat(), y.toFloat())
            } else {
                path.lineTo(x.toFloat(), y.toFloat())
            }
        }

        drawPath(
            path = path,
            color = color,
            style =
                Stroke(
                    width = strokeWidthPx,
                    cap = StrokeCap.Round,
                ),
        )
    }
}

/**
 * Material Design 3 Expressive Wavy Linear Progress Indicator (Tighter, refined wave)
 */
@Composable
fun WavyLinearProgressIndicator(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    strokeWidth: Dp = 4.dp,
    amplitude: Dp = 2.2.dp,
    wavelength: Dp = 28.dp,
) {
    val strokeWidthPx = with(LocalDensity.current) { strokeWidth.toPx() }
    val amplitudePx = with(LocalDensity.current) { amplitude.toPx() }
    val wavelengthPx = with(LocalDensity.current) { wavelength.toPx() }

    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec =
            tween(
                durationMillis = 700,
                easing = FastOutSlowInEasing,
            ),
        label = "wavy_linear_progress",
    )

    Canvas(
        modifier =
            modifier
                .fillMaxWidth()
                .height(12.dp),
    ) {
        val totalWidth = size.width
        val midY = size.height / 2f
        val activeWidth = totalWidth * animatedProgress

        // 1. Draw flat track for remaining segment
        if (activeWidth < totalWidth) {
            val trackPath =
                Path().apply {
                    moveTo(activeWidth, midY)
                    lineTo(totalWidth, midY)
                }
            drawPath(
                path = trackPath,
                color = trackColor,
                style =
                    Stroke(
                        width = strokeWidthPx,
                        cap = StrokeCap.Round,
                    ),
            )
        }

        // 2. Draw wavy path for active segment
        if (activeWidth > 0f) {
            val wavyPath =
                Path().apply {
                    var x = 0f
                    moveTo(0f, midY)
                    val step = 2f
                    while (x <= activeWidth) {
                        val angle = (x / wavelengthPx) * 2 * Math.PI
                        val y = midY + (amplitudePx * kotlin.math.sin(angle)).toFloat()
                        lineTo(x, y)
                        x += step
                    }
                }
            drawPath(
                path = wavyPath,
                color = color,
                style =
                    Stroke(
                        width = strokeWidthPx,
                        cap = StrokeCap.Round,
                    ),
            )
        }
    }
}

@Composable
fun ThermalInsightItem(
    label: String,
    value: String,
    icon: ImageVector,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(30.dp)
                    .background(
                        color.copy(alpha = 0.12f),
                        RoundedCornerShape(8.dp),
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(16.dp),
            )
        }
        Column {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onSurface,
                lineHeight = 18.sp,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 10.sp,
            )
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ThermalCharacteristics(
    thermal: Thermal,
    modifier: Modifier = Modifier,
) {
    val fontScale = LocalDensity.current.fontScale.coerceAtMost(2f)
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(AuriyaTokens.padding.small),
        verticalArrangement = Arrangement.spacedBy(AuriyaTokens.padding.small),
    ) {
        ThermalCharacteristicCard(
            title = stringResource(R.string.record_thermal_headroom),
            value = thermal.headroomC()?.let { "+%.1f°C".format(it) } ?: stringResource(R.string.record_thermal_unavailable),
            desc = stringResource(R.string.record_hal_headroom_desc),
            icon = Icons.Outlined.Shield,
            modifier = Modifier.widthIn(min = 150.dp * fontScale).weight(1f).fillMaxRowHeight(),
        )
        ThermalCharacteristicCard(
            title = stringResource(R.string.record_cooling_profile),
            value = stringResource(thermal.throttlingStatus().coolingProfileLabelRes()),
            desc = stringResource(R.string.record_thermal_hal),
            icon = Icons.Outlined.Air,
            modifier = Modifier.widthIn(min = 150.dp * fontScale).weight(1f).fillMaxRowHeight(),
        )
    }
}

internal fun ThrottlingStatus.coolingProfileLabelRes(): Int = when (this) {
    ThrottlingStatus.ACTIVE -> R.string.record_cooling_throttled
    ThrottlingStatus.INACTIVE -> R.string.record_cooling_nominal
    ThrottlingStatus.UNAVAILABLE -> R.string.record_thermal_unavailable
}

@Composable
private fun ThermalCharacteristicCard(
    title: String,
    value: String,
    desc: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(AuriyaTokens.rounding.largeIncreased),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        Column(
            modifier = Modifier.padding(AuriyaTokens.padding.normal),
            verticalArrangement = Arrangement.spacedBy(AuriyaTokens.padding.smallest),
        ) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(AuriyaTokens.iconSize.large),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(AuriyaTokens.iconSize.medium),
                    )
                }
            }

            Spacer(Modifier.height(AuriyaTokens.padding.smallest))

            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Black,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SensorDetailCard(
    title: String,
    temp: Float,
    icon: ImageVector,
    desc: String,
    modifier: Modifier = Modifier,
    threshold: Float? = null,
) {
    val tempColor =
        when {
            temp >= 70f -> MaterialTheme.colorScheme.error
            temp >= 50f -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.primary
        }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = tempColor.copy(alpha = 0.12f),
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = tempColor,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Text(
                    text = "%.1f°C".format(temp),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Black,
                    color = tempColor,
                )
            }

            threshold.thermalThresholdC()?.let { limit ->
                WavyLinearProgressIndicator(
                    progress = (temp / limit).coerceIn(0f, 1f),
                    color = tempColor,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    strokeWidth = 4.dp,
                    amplitude = 2.2.dp,
                    wavelength = 28.dp,
                )
            }
        }
    }
}

@Preview(name = "Thermal light phone", widthDp = 360, heightDp = 900)
@Preview(name = "Thermal dark phone", widthDp = 360, heightDp = 900, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Thermal expanded", widthDp = 640, heightDp = 900)
@Preview(name = "Thermal large text", widthDp = 360, heightDp = 900, fontScale = 2f)
@Composable
private fun ThermalDetailPreview() {
    AuriyaTheme {
        ThermalDetailPane(thermal = previewThermal())
    }
}

private fun previewThermal() =
    Thermal(
        cpu_c = 80f,
        gpu_c = 88f,
        battery_c = 36f,
        throttling = ThermalThrottling(
            cpu_throttled = false,
            gpu_throttled = true,
            cpu_severity = 0,
            gpu_severity = 2,
            cpu_cooling_state = 0,
            gpu_cooling_state = 3,
            cpu_threshold_c = 95f,
            gpu_threshold_c = 90f,
        ),
    )

@Preview(name = "Thermal unavailable", widthDp = 360, heightDp = 900)
@Composable
private fun ThermalUnavailablePreview() {
    AuriyaTheme {
        ThermalDetailPane(thermal = Thermal())
    }
}

@Preview(name = "Thermal characteristics light", widthDp = 360)
@Preview(name = "Thermal characteristics dark", widthDp = 360, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Thermal characteristics expanded", widthDp = 640)
@Preview(name = "Thermal characteristics large text", widthDp = 360, fontScale = 2f)
@Composable
private fun ThermalCharacteristicsPreview() {
    AuriyaTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            ThermalCharacteristics(
                thermal = previewThermal(),
                modifier = Modifier.padding(AuriyaTokens.padding.normal),
            )
        }
    }
}

@Preview(name = "Thermal characteristics nominal", widthDp = 360, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ThermalCharacteristicsNominalPreview() {
    AuriyaTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            ThermalCharacteristics(
                thermal = Thermal(
                    cpu_c = 57.7f,
                    gpu_c = 50f,
                    throttling = ThermalThrottling(cpu_throttled = false, gpu_throttled = false, cpu_threshold_c = 95f, gpu_threshold_c = 95f),
                ),
                modifier = Modifier.padding(AuriyaTokens.padding.normal),
            )
        }
    }
}

@Preview(name = "Thermal characteristics unavailable", widthDp = 360, fontScale = 2f)
@Composable
private fun ThermalCharacteristicsUnavailablePreview() {
    AuriyaTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            ThermalCharacteristics(thermal = Thermal(), modifier = Modifier.padding(AuriyaTokens.padding.normal))
        }
    }
}
