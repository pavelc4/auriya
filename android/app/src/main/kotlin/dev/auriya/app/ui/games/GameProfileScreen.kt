package dev.auriya.app.ui.games

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.auriya.app.R
import dev.auriya.app.data.stats.AutoRecordPrefs
import dev.auriya.app.ui.components.ExpressiveList
import dev.auriya.app.ui.components.ProfilePickerBottomSheet
import dev.auriya.app.ui.components.rememberExpandedSheetState
import dev.auriya.app.ui.games.detail.*
import dev.auriya.shared.model.GameProfile

@Composable
fun GameProfileScreen(
    game: GameProfile,
    governorOptions: List<String>,
    supportedRefreshRates: List<Int> = emptyList(),
    isExistingProfile: Boolean = true,
    thermalAvailable: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (GameProfile) -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val pm = context.packageManager
    val autoRecordPrefs = remember { AutoRecordPrefs.getInstance(context) }
    val autoRecord by autoRecordPrefs
        .observeAutoRecord(game.packageName)
        .collectAsStateWithLifecycle(initialValue = autoRecordPrefs.isAutoRecordEnabled(game.packageName))
    val appLabel =
        remember(game.packageName) {
            runCatching {
                pm.getApplicationLabel(
                    pm.getApplicationInfo(
                        game.packageName,
                        android.content.pm.PackageManager.ApplicationInfoFlags.of(0),
                    ),
                ).toString()
            }.getOrDefault(game.packageName.substringAfterLast('.'))
        }
    val iconBitmap = rememberAppIcon(game.packageName)

    val initialGov =
        game.cpuGovernor.ifEmpty {
            governorOptions.firstOrNull() ?: "schedutil"
        }
    var selectedMode by remember(game.packageName, game.mode) { mutableStateOf(game.mode ?: "performance") }
    var selectedGov by remember(game.packageName, initialGov) { mutableStateOf(initialGov) }
    var targetFps by remember(game.packageName, game.targetFps) { mutableStateOf(game.targetFps?.toFloat() ?: 60f) }
    var fpsCap by remember(game.packageName, game.fpsCap) { mutableStateOf(game.fpsCap) }
    var refreshRate by remember(game.packageName, game.refreshRate) { mutableStateOf(game.refreshRate?.toFloat() ?: 0f) }
    var enableDnd by remember(game.packageName, game.enableDnd) { mutableStateOf(game.enableDnd) }
    var selectedThermal by remember(game.packageName, game.thermalPreset) { mutableStateOf(game.thermalPreset ?: "default") }
    var wifiLock by remember(game.packageName, game.wifiLock) { mutableStateOf(game.wifiLock) }
    var statusbarLock by remember(game.packageName, game.statusbarLock) { mutableStateOf(game.statusbarLock) }
    var touchBoost by remember(game.packageName, game.touchBoost) { mutableStateOf(game.touchBoost) }
    var powerHal by remember(game.packageName, game.powerHal) { mutableStateOf(game.powerHal) }
    var silenceVibrator by remember(game.packageName, game.silenceVibrator) { mutableStateOf(game.silenceVibrator) }
    var freezeRotation by remember(game.packageName, game.freezeRotation) { mutableStateOf(game.freezeRotation) }

    val thermalOptions = remember { listOf("default", "dynamic", "extreme", "class0", "incalls", "thermal20") }
    val effectiveGovOptions =
        remember(governorOptions, selectedGov) {
            if (selectedGov.isNotBlank() && selectedGov !in governorOptions) {
                listOf(selectedGov) + governorOptions
            } else {
                governorOptions.ifEmpty { listOf("schedutil", "performance", "powersave") }
            }
        }

    var showModeSheet by remember { mutableStateOf(false) }
    var showGovSheet by remember { mutableStateOf(false) }
    var showThermalSheet by remember { mutableStateOf(false) }
    var showActionsSheet by remember { mutableStateOf(false) }

    val modeSheetState = rememberExpandedSheetState()
    val govSheetState = rememberExpandedSheetState()
    val thermalSheetState = rememberExpandedSheetState()
    val actionsSheetState = rememberExpandedSheetState()

    var pendingDelete by remember { mutableStateOf(false) }

    fun updateAndSave(
        mode: String = selectedMode,
        gov: String = selectedGov,
        thermal: String = selectedThermal,
        fps: Float = targetFps,
        cap: Int? = fpsCap,
        refresh: Float = refreshRate,
        dnd: Boolean = enableDnd,
        wifi: Boolean = wifiLock,
        statusbar: Boolean = statusbarLock,
        touch: Boolean = touchBoost,
        power: Boolean = powerHal,
        silence: Boolean = silenceVibrator,
        freeze: Boolean = freezeRotation,
    ) {
        selectedMode = mode
        selectedGov = gov
        selectedThermal = thermal
        targetFps = fps
        fpsCap = cap
        refreshRate = refresh
        enableDnd = dnd
        wifiLock = wifi
        statusbarLock = statusbar
        touchBoost = touch
        powerHal = power
        silenceVibrator = silence
        freezeRotation = freeze
        onSave(
            GameProfile(
                packageName = game.packageName,
                cpuGovernor = gov,
                enableDnd = dnd,
                targetFps = fps.toInt(),
                fpsCap = cap,
                refreshRate = if (refresh.toInt() == 0) null else refresh.toInt(),
                mode = mode,
                thermalPreset = if (thermal == "default") null else thermal,
                wifiLock = wifi,
                statusbarLock = statusbar,
                touchBoost = touch,
                powerHal = power,
                silenceVibrator = silence,
                freezeRotation = freeze,
            ),
        )
    }

    if (showModeSheet) {
        ProfilePickerBottomSheet(
            selectedProfile = selectedMode,
            onSelect = { updateAndSave(mode = it) },
            onDismiss = { showModeSheet = false },
            sheetState = modeSheetState,
        )
    }

    if (showGovSheet) {
        GovernorSelectionBottomSheet(
            selectedGov = selectedGov,
            options = effectiveGovOptions,
            onSelect = { updateAndSave(gov = it) },
            onDismiss = { showGovSheet = false },
            sheetState = govSheetState,
        )
    }

    if (showThermalSheet) {
        ThermalSelectionBottomSheet(
            selectedThermal = selectedThermal,
            options = thermalOptions,
            onSelect = { updateAndSave(thermal = it) },
            onDismiss = { showThermalSheet = false },
            sheetState = thermalSheetState,
        )
    }

    if (showActionsSheet) {
        ProfileActionsBottomSheet(
            appLabel = appLabel,
            isExistingProfile = isExistingProfile,
            onReset = {
                val defaultGov = governorOptions.firstOrNull() ?: game.cpuGovernor
                updateAndSave(
                    gov = defaultGov,
                    thermal = "default",
                    fps = 60f,
                    cap = null,
                    refresh = 0f,
                    dnd = true,
                    wifi = true,
                    statusbar = true,
                    touch = true,
                    power = true,
                    silence = false,
                    freeze = false,
                )
            },
            onRemove =
                if (isExistingProfile && onRemove != null) {
                    { pendingDelete = true }
                } else {
                    null
                },
            onDismiss = { showActionsSheet = false },
            sheetState = actionsSheetState,
        )
    }

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        // --- 1. TOP PINNED HEADER (Backdrop layer) ---
        GameProfileTopBar(
            onDismiss = onDismiss,
            onActionsClick = { showActionsSheet = true },
        )

        // --- 2. FOREGROUND STACKED CARD SHEET ---
        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
            shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 16.dp, bottom = 48.dp + navBottomPadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Hero Header Card
                item(key = "game_hero", contentType = "hero") {
                    GameProfileHeroHeader(
                        label = appLabel,
                        iconBitmap = iconBitmap,
                    )
                }

                // Section 1: Performance
                item(key = "sec_perf_label", contentType = "section_label") {
                    SectionLabel("Performance")
                }

                item(key = "sec_perf_list", contentType = "expressive_list") {
                    ExpressiveList(count = if (thermalAvailable) 6 else 5) { index ->
                        when (index) {
                            0 -> {
                                ProfileModeRow(
                                    selected = selectedMode,
                                    onClick = { showModeSheet = true },
                                )
                            }

                            1 -> {
                                GovernorRow(
                                    selected = selectedGov,
                                    onClick = { showGovSheet = true },
                                )
                            }

                            2 -> {
                                SliderRow(
                                    title = stringResource(R.string.games_fas_target_fps),
                                    value = targetFps,
                                    onChange = { targetFps = it },
                                    onValueChangeFinished = { updateAndSave(fps = targetFps) },
                                    range = 30f..120f,
                                    steps = 5,
                                    valueLabel = "${targetFps.toInt()} FPS",
                                )
                            }

                            3 -> {
                                NativeFpsCapRow(
                                    selectedCap = fpsCap,
                                    supportedRates = supportedRefreshRates,
                                    enabled = supportsNativeFpsCap(Build.VERSION.SDK_INT),
                                    onSelect = { updateAndSave(cap = it) },
                                )
                            }

                            4 -> {
                                RefreshRateRow(
                                    selectedRate = refreshRate.toInt().takeIf { it > 0 },
                                    supportedRates = supportedRefreshRates,
                                    onSelect = { rate ->
                                        updateAndSave(refresh = rate?.toFloat() ?: 0f)
                                    },
                                )
                            }

                            5 -> {
                                if (thermalAvailable) {
                                    ThermalRow(
                                        selected = selectedThermal,
                                        onClick = { showThermalSheet = true },
                                    )
                                }
                            }
                        }
                    }
                }

                // Section 2: System Triggers
                item(key = "sec_triggers_label", contentType = "section_label") {
                    SectionLabel("System triggers")
                }

                item(key = "sec_triggers_list", contentType = "expressive_list") {
                    ExpressiveList(count = 2) { index ->
                        when (index) {
                            0 -> {
                                SwitchRow(
                                    title = stringResource(R.string.games_dnd),
                                    subtitle = stringResource(R.string.games_priority_notif_sub),
                                    checked = enableDnd,
                                    onCheck = { updateAndSave(dnd = it) },
                                )
                            }

                            1 -> {
                                SwitchRow(
                                    title = stringResource(R.string.games_auto_record),
                                    subtitle = stringResource(R.string.games_auto_bench_sub),
                                    checked = autoRecord,
                                    onCheck = { enabled ->
                                        autoRecordPrefs.setAutoRecordEnabled(game.packageName, enabled)
                                    },
                                )
                            }
                        }
                    }
                }

                // Section 3: Hardware & OS Actuators
                item(key = "sec_actuators_label", contentType = "section_label") {
                    SectionLabel(stringResource(R.string.games_actuators_section))
                }

                item(key = "sec_actuators_list", contentType = "expressive_list") {
                    ExpressiveList(count = 6) { index ->
                        when (index) {
                            0 -> {
                                SwitchRow(
                                    title = stringResource(R.string.games_wifi_lock),
                                    subtitle = stringResource(R.string.games_wifi_lock_desc),
                                    checked = wifiLock,
                                    onCheck = { updateAndSave(wifi = it) },
                                )
                            }

                            1 -> {
                                SwitchRow(
                                    title = stringResource(R.string.games_statusbar_lock),
                                    subtitle = stringResource(R.string.games_statusbar_lock_desc),
                                    checked = statusbarLock,
                                    onCheck = { updateAndSave(statusbar = it) },
                                )
                            }

                            2 -> {
                                SwitchRow(
                                    title = stringResource(R.string.games_touch_boost),
                                    subtitle = stringResource(R.string.games_touch_boost_desc),
                                    checked = touchBoost,
                                    onCheck = { updateAndSave(touch = it) },
                                )
                            }

                            3 -> {
                                SwitchRow(
                                    title = stringResource(R.string.games_power_hal),
                                    subtitle = stringResource(R.string.games_power_hal_desc),
                                    checked = powerHal,
                                    onCheck = { updateAndSave(power = it) },
                                )
                            }

                            4 -> {
                                SwitchRow(
                                    title = stringResource(R.string.games_silence_vibrator),
                                    subtitle = stringResource(R.string.games_silence_vibrator_desc),
                                    checked = silenceVibrator,
                                    onCheck = { updateAndSave(silence = it) },
                                )
                            }

                            5 -> {
                                SwitchRow(
                                    title = stringResource(R.string.games_freeze_rotation),
                                    subtitle = stringResource(R.string.games_freeze_rotation_desc),
                                    checked = freezeRotation,
                                    onCheck = { updateAndSave(freeze = it) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingDelete && onRemove != null) {
        DeleteProfileConfirmationDialog(
            appLabel = appLabel,
            onConfirm = {
                pendingDelete = false
                onRemove()
            },
            onDismiss = { pendingDelete = false },
        )
    }
}
