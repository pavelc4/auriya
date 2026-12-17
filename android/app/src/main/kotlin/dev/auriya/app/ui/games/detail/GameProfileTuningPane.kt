package dev.auriya.app.ui.games.detail

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.auriya.app.R
import dev.auriya.app.ui.components.StatusBadge
import dev.auriya.app.ui.components.StatusTone
import dev.auriya.app.ui.components.rememberSyncedSliderState
import dev.auriya.app.ui.theme.AuriyaTokens
import dev.auriya.app.ui.theme.AuriyaTheme
import kotlin.math.roundToInt

@Composable
fun SectionLabel(label: String) {
    Text(
        text = label.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = AuriyaTokens.padding.small, top = 4.dp),
    )
}

@Composable
fun ProfileModeRow(
    selected: String,
    onClick: () -> Unit,
) {
    val displayMode =
        when (selected.lowercase()) {
            "fas", "fast" -> "FAS"
            "balance" -> "BALANCE"
            "powersave" -> "POWERSAVE"
            else -> "PERFORMANCE"
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = AuriyaTokens.padding.normal, vertical = AuriyaTokens.padding.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = stringResource(R.string.games_profile_mode),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.games_profile_mode_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(AuriyaTokens.rounding.full),
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = displayMode,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
fun GovernorRow(
    selected: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = AuriyaTokens.padding.normal, vertical = AuriyaTokens.padding.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = stringResource(R.string.games_cpu_governor),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.games_cpu_governor_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(AuriyaTokens.rounding.full),
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = governorLabel(selected),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** Empty governor means the game follows the global default governor. */
@Composable
fun governorLabel(gov: String): String =
    if (gov.isBlank()) stringResource(R.string.games_cpu_governor_global) else gov.uppercase()

@Composable
fun ThermalRow(
    selected: String,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = AuriyaTokens.padding.normal, vertical = AuriyaTokens.padding.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = stringResource(R.string.games_thermal_preset),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.games_thermal_preset_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(AuriyaTokens.rounding.full),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = selected.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
fun SliderRow(
    title: String,
    value: Float,
    onChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    valueLabel: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = AuriyaTokens.padding.normal, vertical = AuriyaTokens.padding.small),
        verticalArrangement = Arrangement.spacedBy(AuriyaTokens.padding.smallest),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            StatusBadge(label = valueLabel, tone = StatusTone.PRIMARY)
        }
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val sliderState = rememberSyncedSliderState(value = value, valueRange = range, steps = steps)
        Slider(
            state = sliderState,
            enabled = enabled,
            modifier = Modifier.semantics {
                contentDescription = title
                stateDescription = valueLabel
            },
            onValueChange = { newValue ->
                sliderState.value = newValue
                onChange(newValue)
            },
            onValueChangeFinished = onValueChangeFinished,
            colors =
                SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                ),
        )
    }
}

internal fun supportsNativeFpsCap(sdkInt: Int): Boolean = sdkInt >= 34

internal fun nativeFpsCapOptions(selectedCap: Int?, supportedRates: List<Int>): List<Int?> =
    listOf<Int?>(null) + (listOf(30, 45, 60, 90, 120) + supportedRates + listOfNotNull(selectedCap))
        .filter { it > 0 }
        .distinct()
        .sorted()

@Composable
fun NativeFpsCapRow(
    selectedCap: Int?,
    supportedRates: List<Int>,
    enabled: Boolean,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = remember(selectedCap, supportedRates) { nativeFpsCapOptions(selectedCap, supportedRates) }
    var sliderIndex by remember(options, selectedCap) {
        mutableFloatStateOf(options.indexOf(selectedCap).coerceAtLeast(0).toFloat())
    }
    val previewCap = options[sliderIndex.roundToInt().coerceIn(0, options.lastIndex)]
    SliderRow(
        title = stringResource(R.string.games_native_fps_cap),
        subtitle = stringResource(if (enabled) R.string.games_native_fps_cap_desc else R.string.games_native_fps_cap_unavailable),
        value = sliderIndex,
        onChange = { sliderIndex = it },
        onValueChangeFinished = {
            val index = sliderIndex.roundToInt().coerceIn(0, options.lastIndex)
            sliderIndex = index.toFloat()
            onSelect(options[index])
        },
        range = 0f..options.lastIndex.toFloat(),
        steps = options.size - 2,
        valueLabel = previewCap?.let { "$it FPS" } ?: stringResource(R.string.games_native_fps_cap_off),
        enabled = enabled,
        modifier = modifier,
    )
}

@Preview(name = "FPS cap light phone", widthDp = 360)
@Preview(name = "FPS cap dark phone", widthDp = 360, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "FPS cap expanded", widthDp = 640)
@Preview(name = "FPS cap large text", widthDp = 360, fontScale = 2f)
@Composable
private fun NativeFpsCapPreview() {
    AuriyaTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column {
                NativeFpsCapRow(selectedCap = null, supportedRates = emptyList(), enabled = true, onSelect = {})
                NativeFpsCapRow(selectedCap = 40, supportedRates = listOf(60, 120), enabled = true, onSelect = {})
                NativeFpsCapRow(selectedCap = 60, supportedRates = emptyList(), enabled = false, onSelect = {})
            }
        }
    }
}

@Composable
fun RefreshRateRow(
    selectedRate: Int?,
    supportedRates: List<Int>,
    onSelect: (Int?) -> Unit,
) {
    val rateOptions =
        remember(supportedRates, selectedRate) {
            val base = supportedRates.ifEmpty { listOf(60, 90, 120) }
            val merged = if (selectedRate != null && selectedRate > 0) base + selectedRate else base
            listOf<Int?>(null) + merged.filter { it > 0 }.distinct().sorted()
        }
    val initialIndex = rateOptions.indexOf(selectedRate).coerceAtLeast(0).toFloat()
    var sliderIndex by remember(rateOptions, selectedRate) { mutableFloatStateOf(initialIndex) }
    val snappedIdx = sliderIndex.roundToInt().coerceIn(0, rateOptions.lastIndex)
    val previewRate = rateOptions.getOrNull(snappedIdx)
    val valueLabel =
        if (previewRate == null) {
            stringResource(R.string.games_refresh_default)
        } else {
            "$previewRate Hz"
        }

    SliderRow(
        title = stringResource(R.string.games_refresh_rate),
        value = sliderIndex,
        onChange = { sliderIndex = it },
        onValueChangeFinished = {
            val idx = sliderIndex.roundToInt().coerceIn(0, rateOptions.lastIndex)
            sliderIndex = idx.toFloat()
            onSelect(rateOptions.getOrNull(idx))
        },
        range = 0f..rateOptions.lastIndex.toFloat().coerceAtLeast(1f),
        steps = (rateOptions.size - 2).coerceAtLeast(0),
        valueLabel = valueLabel,
    )
}

@Composable
fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheck: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = AuriyaTokens.padding.normal, vertical = AuriyaTokens.padding.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheck,
            colors =
                SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    checkedBorderColor = Color.Transparent,
                    uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    uncheckedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                ),
        )
    }
}

fun getGovernorInfo(gov: String): Pair<ImageVector, String> {
    val name = gov.lowercase().trim()
    return when (name) {
        "" -> {
            Icons.Outlined.Public to "Follows the CPU governor chosen in global settings."
        }

        "performance" -> {
            Icons.Outlined.Speed to "Locks CPU clusters to maximum operating frequencies for maximum throughput."
        }

        "powersave" -> {
            Icons.Outlined.BatterySaver to "Locks CPU to lowest frequencies to conserve battery and minimize thermals."
        }

        "schedutil" -> {
            Icons.Outlined.Tune to "Energy-Aware Scheduling governor scaling frequencies dynamically via task load."
        }

        "walt" -> {
            Icons.Outlined.Analytics to "Qualcomm Window-Assisted Load Tracking predicting workload demand history."
        }

        "conservative" -> {
            Icons.AutoMirrored.Filled.TrendingDown to "Gradual step-by-step frequency scaling prioritizing battery longevity."
        }

        "ondemand" -> {
            Icons.Outlined.Bolt to "Rapidly jumps to maximum frequency on CPU load spikes, then steps down."
        }

        "interactive" -> {
            Icons.Outlined.TouchApp to "Responsive scaling tailored for low latency and smooth UI touch response."
        }

        "userspace" -> {
            Icons.Outlined.Tune to "Allows manual frequency control by userspace daemons and external tools."
        }

        "blu_schedutil", "blu_active" -> {
            Icons.Outlined.Tune to "Tuned EAS governor by eng.stk balancing smooth frametimes and efficiency."
        }

        "helix_schedutil" -> {
            Icons.Outlined.Tune to "Energy-Aware Scheduling governor tuned for responsive UI and reduced power spikes."
        }

        "electroutil" -> {
            Icons.Outlined.EnergySavingsLeaf to "Schedutil tuning designed for battery efficiency and low frametime jitter."
        }

        "pwrutilx", "pwrutil" -> {
            Icons.Outlined.BatterySaver to "Power-focused schedutil variant designed for extended battery endurance."
        }

        "elementalx" -> {
            Icons.Outlined.Speed to "ElementalX custom governor balancing rapid touch response with battery preservation."
        }

        "alucard" -> {
            Icons.Outlined.Speed to "Custom governor with aggressive frequency ramp-up on high computational loads."
        }

        "darkness", "nightmare" -> {
            Icons.Outlined.Speed to "Aggressive scaling governor prioritizing rapid task completion and fast idle."
        }

        "impulse" -> {
            Icons.Outlined.Bolt to "Tuned interactive governor delivering instant frequency bursts for responsiveness."
        }

        "ironactive" -> {
            Icons.Outlined.EnergySavingsLeaf to
                "Interactive variant modified for aggressive power conservation and smooth scaling."
        }

        "zzmoove" -> {
            Icons.Outlined.Tune to "Dynamic multi-profile governor that adapts frequency scaling based on load patterns."
        }

        "smartmax", "smartmax_eps" -> {
            Icons.Outlined.EnergySavingsLeaf to
                "Custom governor tuned for UI smoothness with strict battery caps."
        }

        "wheatley" -> {
            Icons.Outlined.EnergySavingsLeaf to "Governor designed to maximize CPU C-state sleep duration during active sessions."
        }

        "pegasusq" -> {
            Icons.Outlined.Tune to "Multi-core aware governor that dynamically manages core hotplugging and scaling."
        }

        "cultivation", "cultivation_schedutil" -> {
            Icons.Outlined.SportsEsports to
                "Gaming-focused governor optimized for stable 3D framerates and frametime pacing."
        }

        "bioshock" -> {
            Icons.Outlined.Speed to "Custom multi-tiered governor designed for snappy responsiveness under gaming loads."
        }

        "yankactive", "yankbattery" -> {
            Icons.Outlined.BatterySaver to
                "Battery-centric governor tuned for endurance and conservative frequency bumps."
        }

        "smartass", "smartassv2" -> {
            Icons.Outlined.TouchApp to "Smart interactive governor with dedicated screen-on and deep-sleep states."
        }

        else -> {
            when {
                "sched" in name || "util" in name -> {
                    Icons.Outlined.Tune to "Scheduler-based frequency scaling policy."
                }

                "save" in name || "eco" in name || "pwr" in name || "batt" in name -> {
                    Icons.Outlined.BatterySaver to
                        "Power-saving frequency policy designed to minimize battery drain."
                }

                "perf" in name || "boost" in name || "turbo" in name || "max" in name -> {
                    Icons.Outlined.Speed to
                        "High-performance frequency scaling policy."
                }

                "active" in name || "interact" in name || "touch" in name -> {
                    Icons.Outlined.TouchApp to
                        "Interactive scaling policy responsive to UI and input events."
                }

                "game" in name || "gaming" in name -> {
                    Icons.Outlined.SportsEsports to
                        "Gaming-tuned governor policy optimized for steady frametimes."
                }

                "chill" in name || "cool" in name || "thermal" in name -> {
                    Icons.Outlined.EnergySavingsLeaf to
                        "Thermal-focused frequency policy prioritizing cool operation."
                }

                else -> {
                    Icons.Outlined.Tune to "Kernel CPU governor scheduling policy."
                }
            }
        }
    }
}

fun getProfileModeInfo(mode: String): Pair<ImageVector, String> =
    when (mode.lowercase()) {
        "fas", "fast" -> {
            Pair(
                Icons.Outlined.AutoAwesome,
                "Dynamic frequency scaling based on frame latency",
            )
        }

        "balance" -> {
            Pair(
                Icons.Outlined.Balance,
                "Balanced performance and energy efficiency",
            )
        }

        "powersave" -> {
            Pair(
                Icons.Outlined.EnergySavingsLeaf,
                "Battery saving with lowest sustainable clocks",
            )
        }

        else -> {
            Pair(
                Icons.Outlined.Bolt,
                "Maximum performance and sustained clocks",
            )
        }
    }
