package dev.auriya.app.ui.config.panes

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.auriya.app.R
import dev.auriya.app.data.OverlayPrefs
import dev.auriya.app.ui.components.*
import dev.auriya.app.ui.overlay.components.CpuClusterInfo
import dev.auriya.app.ui.overlay.components.CpuCoreInfo
import dev.auriya.app.ui.overlay.components.OverlayHud
import dev.auriya.app.ui.overlay.components.OverlayTelemetry
import dev.auriya.app.ui.theme.GoogleSansRounded
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun FloatingOverlayContent(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs = remember { OverlayPrefs.getInstance(context) }
    val config by prefs.configFlow.collectAsStateWithLifecycle()
    var showCpuStyleSheet by remember { mutableStateOf(false) }

    fun canDrawOverlaysNow(): Boolean =
        android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M ||
            android.provider.Settings.canDrawOverlays(context)

    var hasOverlayPermission by remember { mutableStateOf(canDrawOverlaysNow()) }

    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    val granted = canDrawOverlaysNow()
                    hasOverlayPermission = granted
                    if (prefs.enabled && granted && !dev.auriya.app.service.OverlayService.isRunning) {
                        dev.auriya.app.service.OverlayService.start(context)
                    } else if (prefs.enabled && !granted) {
                        prefs.enabled = false
                    }
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isGpuAvailable by produceState(initialValue = true) {
        value =
            withContext(Dispatchers.IO) {
                val stats = dev.auriya.app.data.stats.StatsParser.fetchStats()
                val hasGpuIpc =
                    stats?.gpu != null &&
                        ((stats.gpu.vendor != null && stats.gpu.vendor != "None") || (stats.gpu.mhz != null && stats.gpu.mhz > 0))
                val sysfsGpu =
                    java.io.File("/sys/class/kgsl/kgsl-3d0/gpuclk").exists() ||
                        java.io.File("/sys/class/kgsl/kgsl-3d0/clock_mhz").exists() ||
                        java.io.File("/sys/kernel/gpu/gpu_clock").exists() ||
                        java.io.File("/sys/kernel/ged/gpu/gpu_cur_freq").exists()
                hasGpuIpc || sysfsGpu
            }
    }

    val previewTelemetry =
        remember(config.cpuStyle, config.roundFps, config.isCompact) {
            OverlayTelemetry(
                fps = if (config.roundFps) "120" else "119.8",
                rawFps = 119.8f,
                cpuText = if (config.cpuStyle == "overview") "34% | 2.4 GHz" else "L 1.1 · M 1.7 · P 0.8",
                cpuClusters = listOf("1.1", "1.7", "0.8"),
                cpuClusterLabels = listOf("L", "M", "P"),
                cpuClusterList =
                    listOf(
                        CpuClusterInfo("little", 1804L, 30f),
                        CpuClusterInfo("big", 1881L, 13f),
                        CpuClusterInfo("prime", 1036L, 7f),
                    ),
                cpuCoreList =
                    listOf(
                        CpuCoreInfo(0, 1056L, 35f),
                        CpuCoreInfo(1, 1056L, 33f),
                        CpuCoreInfo(2, 1056L, 37f),
                        CpuCoreInfo(3, 1056L, 34f),
                        CpuCoreInfo(4, 1881L, 13f),
                        CpuCoreInfo(5, 1881L, 12f),
                        CpuCoreInfo(6, 1881L, 14f),
                        CpuCoreInfo(7, 2918L, 11f),
                    ),
                cpuStyle = config.cpuStyle,
                cpuLoadPct = 34f,
                maxCpuFreqGHz = 2.4f,
                gpuText = if (config.isCompact) "24% · 580M" else "24% | 580M",
                ramText = "5.4G",
                tempText = "42°C",
                batText = "37°C",
                rawCpuTemp = 42f,
                rawBatTemp = 37f,
            )
        }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 1. Live HUD preview
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Visibility,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.overlay_preview_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = GoogleSansRounded,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.overlay_preview_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = GoogleSansRounded,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 96.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                            .border(
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f)),
                                RoundedCornerShape(16.dp),
                            )
                            .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (config.hasEnabledMetrics()) {
                        OverlayHud(
                            telemetry = previewTelemetry,
                            showFps = config.showFps,
                            showCpu = config.showCpu,
                            showGpu = config.showGpu,
                            showRam = config.showRam,
                            showTemp = config.showTemp,
                            showBattery = config.showBattery,
                            textSizeSp = config.textSizeSp,
                            bgOpacity = config.bgOpacity,
                            paddingDp = config.paddingDp,
                            cornerRadiusDp = config.cornerRadiusDp,
                            overlayMode = config.overlayMode,
                        )
                    } else {
                        Text(
                            text = "Enable at least one telemetry metric below to preview HUD",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = GoogleSansRounded,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // 2. Activation
        SettingsSubsection(
            title = stringResource(R.string.overlay_sec_activation),
        ) {
            SwitchSettingItem(
                title = stringResource(R.string.overlay_show),
                subtitle =
                    if (hasOverlayPermission) {
                        "Display real-time telemetry HUD over running apps"
                    } else {
                        "Tap to grant system overlay permission"
                    },
                checked = config.enabled,
                onCheckedChange = { enable ->
                    if (enable && !canDrawOverlaysNow()) {
                        prefs.enabled = true
                        val intent =
                            Intent(
                                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                android.net.Uri.parse("package:${context.packageName}"),
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(intent)
                    } else {
                        prefs.enabled = enable
                        if (enable) {
                            dev.auriya.app.service.OverlayService.start(context)
                        } else {
                            dev.auriya.app.service.OverlayService.stop(context)
                        }
                    }
                },
                icon = Icons.Rounded.Layers,
                shape = itemShapeFor(0, 1),
            )
        }

        // 3. Telemetry metrics
        SettingsSubsection(
            title = stringResource(R.string.overlay_sec_telemetry),
        ) {
            val metricsList =
                buildList {
                    add("fps")
                    if (config.showFps) add("round_fps")
                    add("cpu")
                    if (isGpuAvailable) add("gpu")
                    add("ram")
                    add("temp")
                    add("battery")
                }
            val totalMetrics = metricsList.size

            SwitchSettingItem(
                title = stringResource(R.string.overlay_fps_counter),
                subtitle = stringResource(R.string.overlay_fps_counter_sub),
                checked = config.showFps,
                onCheckedChange = { prefs.showFps = it },
                icon = Icons.Rounded.Speed,
                shape = itemShapeFor(metricsList.indexOf("fps"), totalMetrics),
            )

            if (config.showFps) {
                SwitchSettingItem(
                    title = stringResource(R.string.overlay_round_fps),
                    subtitle =
                        if (config.roundFps) {
                            "Rounding to nearest integer (e.g. 120 FPS)"
                        } else {
                            "Showing decimal precision (e.g. 119.8 FPS)"
                        },
                    checked = config.roundFps,
                    onCheckedChange = {
                        prefs.roundFps = it
                        dev.auriya.app.data.AppPrefs.getInstance(context).setRoundFps(it)
                    },
                    icon = Icons.Rounded.Pin,
                    shape = itemShapeFor(metricsList.indexOf("round_fps"), totalMetrics),
                )
            }

            SwitchSettingItem(
                title = stringResource(R.string.overlay_cpu_clusters),
                subtitle = stringResource(R.string.overlay_cpu_clusters_sub),
                checked = config.showCpu,
                onCheckedChange = { prefs.showCpu = it },
                icon = Icons.Rounded.Memory,
                shape = itemShapeFor(metricsList.indexOf("cpu"), totalMetrics),
            )

            if (isGpuAvailable) {
                SwitchSettingItem(
                    title = stringResource(R.string.overlay_gpu_metrics),
                    subtitle = stringResource(R.string.overlay_gpu_metrics_sub),
                    checked = config.showGpu,
                    onCheckedChange = { prefs.showGpu = it },
                    icon = Icons.Rounded.DeveloperBoard,
                    shape = itemShapeFor(metricsList.indexOf("gpu"), totalMetrics),
                )
            }

            SwitchSettingItem(
                title = stringResource(R.string.overlay_ram_usage),
                subtitle = stringResource(R.string.overlay_ram_usage_sub),
                checked = config.showRam,
                onCheckedChange = { prefs.showRam = it },
                icon = Icons.Rounded.PieChart,
                shape = itemShapeFor(metricsList.indexOf("ram"), totalMetrics),
            )

            SwitchSettingItem(
                title = stringResource(R.string.overlay_cpu_temp),
                subtitle = stringResource(R.string.overlay_cpu_temp_sub),
                checked = config.showTemp,
                onCheckedChange = { prefs.showTemp = it },
                icon = Icons.Rounded.Thermostat,
                shape = itemShapeFor(metricsList.indexOf("temp"), totalMetrics),
            )

            SwitchSettingItem(
                title = stringResource(R.string.overlay_battery_temp),
                subtitle = stringResource(R.string.overlay_battery_temp_sub),
                checked = config.showBattery,
                onCheckedChange = { prefs.showBattery = it },
                icon = Icons.Rounded.BatteryChargingFull,
                shape = itemShapeFor(metricsList.indexOf("battery"), totalMetrics),
            )
        }

        // 4. Display & layout format (matching Telemetry Metrics switch card style)
        SettingsSubsection(
            title = stringResource(R.string.overlay_sec_display_layout),
        ) {
            val totalLayoutItems = if (config.isCompact) 2 else 3

            SwitchSettingItem(
                title = stringResource(R.string.overlay_hud_mode),
                subtitle =
                    if (config.isCompact) {
                        "Minimal compact layout (tight horizontal rows)"
                    } else {
                        "Full info layout (detailed vertical metric rows)"
                    },
                checked = config.isCompact,
                onCheckedChange = { compact ->
                    prefs.overlayMode = if (compact) "Minimal" else "Full"
                },
                icon = Icons.Rounded.ViewCompact,
                shape = itemShapeFor(0, totalLayoutItems),
            )

            SwitchSettingItem(
                title = "Touch Passthrough",
                subtitle =
                    if (config.touchPassthrough) {
                        "Touches pass through HUD to underlying app"
                    } else {
                        "Drag HUD to reposition anywhere on screen"
                    },
                checked = config.touchPassthrough,
                onCheckedChange = { prefs.touchPassthrough = it },
                icon = Icons.Rounded.TouchApp,
                shape = itemShapeFor(1, totalLayoutItems),
            )

            if (!config.isCompact) {
                ClickableSettingItem(
                    title = stringResource(R.string.overlay_cpu_style),
                    subtitle =
                        when (config.cpuStyle) {
                            "tags" -> "Tags · Compact cluster badges"
                            "clusters" -> "Clusters · little, big, prime breakdown"
                            "cores" -> "Cores · cpu0 to cpu7 individual breakdown"
                            else -> "Overview · Total CPU utilization & peak clock"
                        },
                    icon = Icons.Rounded.Memory,
                    shape = itemShapeFor(2, totalLayoutItems),
                    onClick = { showCpuStyleSheet = true },
                    showChevron = true,
                )
            }
        }

        // 5. Overlay tuning (updates HUD live via configFlow without restarting service)
        SettingsSubsection(
            title = stringResource(R.string.overlay_sec_tuning),
        ) {
            val totalTuningItems = 5
            var draftIntervalMs by remember(config.updateIntervalMs) { mutableLongStateOf(config.updateIntervalMs) }
            val currentIntervalSec = draftIntervalMs / 1000f

            SliderSettingItem(
                title = stringResource(R.string.overlay_update_interval),
                description = stringResource(R.string.overlay_update_interval_desc),
                icon = Icons.Rounded.HourglassEmpty,
                value = currentIntervalSec.coerceIn(0.2f, 5.0f),
                onValueChange = {
                    draftIntervalMs = (it * 1000).toLong().coerceIn(200L, 5000L)
                },
                onValueChangeFinished = { prefs.updateIntervalMs = draftIntervalMs },
                valueRange = 0.2f..5.0f,
                displayValueFormatter = { "%.1f s".format(it) },
                shape = itemShapeFor(0, totalTuningItems),
                steps = 23,
            )

            SliderSettingItem(
                title = stringResource(R.string.overlay_text_size),
                description = stringResource(R.string.overlay_text_size_desc),
                icon = Icons.Rounded.TextFields,
                value = config.textSizeSp,
                onValueChange = { prefs.textSizeSp = it },
                onValueChangeFinished = {},
                valueRange = 8f..20f,
                displayValueFormatter = { "${it.toInt()} sp" },
                shape = itemShapeFor(1, totalTuningItems),
                steps = 11,
            )

            SliderSettingItem(
                title = stringResource(R.string.overlay_opacity),
                description = stringResource(R.string.overlay_opacity_desc),
                icon = Icons.Rounded.Opacity,
                value = config.bgOpacity,
                onValueChange = { prefs.bgOpacity = it },
                onValueChangeFinished = {},
                valueRange = 0f..1f,
                displayValueFormatter = { "${(it * 100).toInt()}%" },
                shape = itemShapeFor(2, totalTuningItems),
            )

            SliderSettingItem(
                title = stringResource(R.string.overlay_padding),
                description = stringResource(R.string.overlay_padding_desc),
                icon = Icons.Rounded.AspectRatio,
                value = config.paddingDp,
                onValueChange = { prefs.paddingDp = it },
                onValueChangeFinished = {},
                valueRange = 4f..24f,
                displayValueFormatter = { "${it.toInt()} dp" },
                shape = itemShapeFor(3, totalTuningItems),
            )

            SliderSettingItem(
                title = stringResource(R.string.overlay_corner_radius),
                description = stringResource(R.string.overlay_corner_radius_desc),
                icon = Icons.Rounded.RoundedCorner,
                value = config.cornerRadiusDp,
                onValueChange = { prefs.cornerRadiusDp = it },
                onValueChangeFinished = {},
                valueRange = 0f..32f,
                displayValueFormatter = { "${it.toInt()} dp" },
                shape = itemShapeFor(4, totalTuningItems),
            )
        }
    }

    if (showCpuStyleSheet) {
        CpuMetricStyleBottomSheet(
            selectedStyle = config.cpuStyle,
            onStyleSelected = { prefs.cpuStyle = it },
            onDismiss = { showCpuStyleSheet = false },
        )
    }
}
