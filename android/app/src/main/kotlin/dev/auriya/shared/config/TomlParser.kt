package dev.auriya.shared.config

import dev.auriya.shared.model.*
import java.util.Locale

object TomlParser {
    fun parseSettings(content: String): Settings {
        var daemonLogLevel = "info"
        var daemonCheckIntervalMs = 2000L
        var daemonDefaultMode = "balance"

        var cpuDefaultGovernor = "schedutil"

        var dndDefaultEnable = true

        var windowAutoRotation = false

        var fasEnabled = true
        var fasDefaultMode = "balance"
        var fasThermalThreshold = 90.0
        var fasPollIntervalMs = 100L
        var fasTargetFps = 60

        var dgEnabled = true
        var dgCvThreshold = 0.22
        var dgDebounceFrames = 3

        var ceilingDefault = "balance"
        var ceilingLowLittleKhz: Long? = null
        var ceilingLowBigKhz: Long? = null

        var thermalEnabled = true
        var thermalDefault: Int? = null

        var waltEnabled = true
        var waltAutoTune = true

        val modes = mutableMapOf<String, FasMode>()

        var currentSection = ""
        var currentModeName = ""
        var currentModeMargin: Double? = null
        var currentModeThermalThreshold: Double? = null

        fun commitCurrentMode() {
            if (currentModeName.isNotEmpty() && currentModeMargin != null && currentModeThermalThreshold != null) {
                modes[currentModeName] = FasMode(currentModeMargin!!, currentModeThermalThreshold!!)
            }
        }

        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach

            if (line.startsWith("[") && line.endsWith("]")) {
                val sectionName = line.substring(1, line.length - 1).trim()
                if (sectionName.startsWith("modes.")) {
                    commitCurrentMode()
                    currentSection = "modes"
                    currentModeName = sectionName.substringAfter("modes.").trim()
                    currentModeMargin = null
                    currentModeThermalThreshold = null
                } else {
                    commitCurrentMode()
                    currentSection = sectionName
                    currentModeName = ""
                }
                return@forEach
            }

            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) return@forEach
            val key = line.substring(0, eqIdx).trim()
            val value = line.substring(eqIdx + 1).trim()

            when (currentSection) {
                "daemon" -> {
                    when (key) {
                        "log_level" -> daemonLogLevel = parseStringValue(value)
                        "check_interval_ms" -> daemonCheckIntervalMs = value.toLongOrNull() ?: 2000L
                        "default_mode" -> daemonDefaultMode = parseStringValue(value)
                    }
                }

                "cpu" -> {
                    if (key == "default_governor") {
                        cpuDefaultGovernor = parseStringValue(value)
                    }
                }

                "dnd" -> {
                    if (key == "default_enable") {
                        dndDefaultEnable = value.toBooleanStrictOrNull() ?: true
                    }
                }

                "window" -> {
                    if (key == "auto_rotation") {
                        windowAutoRotation = value.toBooleanStrictOrNull() ?: false
                    }
                }

                "fas" -> {
                    when (key) {
                        "enabled" -> fasEnabled = value.toBooleanStrictOrNull() ?: true
                        "default_mode" -> fasDefaultMode = parseStringValue(value)
                        "thermal_threshold" -> fasThermalThreshold = value.toDoubleOrNull() ?: 90.0
                        "poll_interval_ms" -> fasPollIntervalMs = value.toLongOrNull() ?: 300L
                        "target_fps" -> fasTargetFps = value.toIntOrNull() ?: 60
                    }
                }

                "dynamic_governor" -> {
                    when (key) {
                        "enabled" -> dgEnabled = value.toBooleanStrictOrNull() ?: true
                        "cv_threshold" -> dgCvThreshold = value.toDoubleOrNull() ?: 0.15
                        "debounce_frames" -> dgDebounceFrames = value.toIntOrNull() ?: 3
                    }
                }

                "ceiling" -> {
                    when (key) {
                        "default" -> ceilingDefault = parseStringValue(value)
                        "low_freq_little_khz" -> ceilingLowLittleKhz = value.toLongOrNull()
                        "low_freq_big_khz" -> ceilingLowBigKhz = value.toLongOrNull()
                    }
                }

                "thermal" -> {
                    when (key) {
                        "enabled" -> thermalEnabled = value.toBooleanStrictOrNull() ?: true
                        "default" -> thermalDefault = value.toIntOrNull()
                    }
                }

                "walt" -> {
                    when (key) {
                        "enabled" -> waltEnabled = value.toBooleanStrictOrNull() ?: true
                        "auto_tune" -> waltAutoTune = value.toBooleanStrictOrNull() ?: true
                    }
                }

                "modes" -> {
                    when (key) {
                        "margin" -> currentModeMargin = value.toDoubleOrNull()
                        "thermal_threshold" -> currentModeThermalThreshold = value.toDoubleOrNull()
                    }
                }
            }
        }
        commitCurrentMode()

        return Settings(
            daemon = DaemonConfig(daemonLogLevel, daemonCheckIntervalMs, daemonDefaultMode),
            cpu = CpuConfig(cpuDefaultGovernor),
            dnd = DndConfig(dndDefaultEnable),
            window = WindowConfig(windowAutoRotation),
            fas = FasConfig(fasEnabled, fasDefaultMode, fasThermalThreshold, fasPollIntervalMs, fasTargetFps),
            dynamicGovernor = DynamicGovernorConfig(dgEnabled, dgCvThreshold, dgDebounceFrames),
            ceiling = CeilingConfig(ceilingDefault, ceilingLowLittleKhz, ceilingLowBigKhz),
            thermal = ThermalConfig(thermalEnabled, thermalDefault),
            walt = WaltConfig(waltEnabled, waltAutoTune),
            modes = modes,
        )
    }

    fun serializeSettings(settings: Settings): String =
        buildString {
            append("[daemon]\n")
            append("log_level = \"").append(settings.daemon.logLevel).append("\"\n")
            append("check_interval_ms = ").append(settings.daemon.checkIntervalMs).append("\n")
            append("default_mode = \"").append(settings.daemon.defaultMode).append("\"\n\n")

            append("[cpu]\n")
            append("default_governor = \"").append(settings.cpu.defaultGovernor).append("\"\n\n")

            append("[dnd]\n")
            append("default_enable = ").append(settings.dnd.defaultEnable).append("\n\n")

            append("[window]\n")
            append("auto_rotation = ").append(settings.window.autoRotation).append("\n\n")

            append("[fas]\n")
            append("enabled = ").append(settings.fas.enabled).append("\n")
            append("default_mode = \"").append(settings.fas.defaultMode).append("\"\n")
            append("thermal_threshold = ").append(formatOneDecimal(settings.fas.thermalThreshold)).append("\n")
            append("poll_interval_ms = ").append(settings.fas.pollIntervalMs).append("\n")
            append("target_fps = ").append(settings.fas.targetFps).append("\n\n")

            append("[dynamic_governor]\n")
            append("enabled = ").append(settings.dynamicGovernor.enabled).append("\n")
            append("cv_threshold = ").append(formatCvThreshold(settings.dynamicGovernor.cvThreshold)).append("\n")
            append("debounce_frames = ").append(settings.dynamicGovernor.debounceFrames).append("\n\n")

            append("[ceiling]\n")
            append("default = \"").append(settings.ceiling.default).append("\"\n")
            settings.ceiling.lowFreqLittleKhz?.let { append("low_freq_little_khz = ").append(it).append("\n") }
            settings.ceiling.lowFreqBigKhz?.let { append("low_freq_big_khz = ").append(it).append("\n") }
            append("\n")

            append("[thermal]\n")
            append("enabled = ").append(settings.thermal.enabled).append("\n")
            settings.thermal.default?.let { append("default = ").append(it).append("\n") }
            append("\n")

            append("[walt]\n")
            append("enabled = ").append(settings.walt.enabled).append("\n")
            append("auto_tune = ").append(settings.walt.autoTune).append("\n\n")

            settings.modes.forEach { (name, mode) ->
                append("[modes.").append(name).append("]\n")
                append("margin = ").append(formatOneDecimal(mode.margin)).append("\n")
                append("thermal_threshold = ").append(formatOneDecimal(mode.thermalThreshold)).append("\n\n")
            }
        }

    fun parseGameList(content: String): GameList {
        val games = mutableListOf<GameProfile>()
        var currentPkg = ""
        var currentGov = ""
        var currentDnd = false
        var currentFps: Int? = null
        var currentFpsCap: Int? = null
        var currentRate: Int? = null
        var currentMode: String? = null
        var currentThermal: String? = null
        var currentWifiLock = true
        var currentStatusbarLock = true
        var currentTouchBoost = true
        var currentPowerHal = true
        var currentSilenceVibrator = false
        var currentFreezeRotation = false

        fun commitCurrentGame() {
            if (currentPkg.isNotEmpty()) {
                games.add(
                    GameProfile(
                        packageName = currentPkg,
                        cpuGovernor = currentGov.ifEmpty { "schedutil" },
                        enableDnd = currentDnd,
                        targetFps = currentFps,
                        fpsCap = currentFpsCap,
                        refreshRate = currentRate,
                        mode = currentMode,
                        thermalPreset = currentThermal,
                        wifiLock = currentWifiLock,
                        statusbarLock = currentStatusbarLock,
                        touchBoost = currentTouchBoost,
                        powerHal = currentPowerHal,
                        silenceVibrator = currentSilenceVibrator,
                        freezeRotation = currentFreezeRotation,
                    ),
                )
            }
        }

        content.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach

            if (line == "[[game]]") {
                commitCurrentGame()
                currentPkg = ""
                currentGov = ""
                currentDnd = false
                currentFps = null
                currentFpsCap = null
                currentRate = null
                currentMode = null
                currentThermal = null
                currentWifiLock = true
                currentStatusbarLock = true
                currentTouchBoost = true
                currentPowerHal = true
                currentSilenceVibrator = false
                currentFreezeRotation = false
                return@forEach
            }

            val eqIdx = line.indexOf('=')
            if (eqIdx <= 0) return@forEach
            val key = line.substring(0, eqIdx).trim()
            val value = line.substring(eqIdx + 1).trim()

            when (key) {
                "package" -> currentPkg = parseStringValue(value)
                "cpu_governor" -> currentGov = parseStringValue(value)
                "enable_dnd" -> currentDnd = value.toBooleanStrictOrNull() ?: false
                "target_fps" -> currentFps = value.toIntOrNull()
                "fps_cap" -> currentFpsCap = value.toIntOrNull()?.takeIf { it > 0 }
                "refresh_rate" -> currentRate = value.toIntOrNull()
                "mode" -> currentMode = parseStringValue(value)
                "thermal_preset" -> currentThermal = parseStringValue(value)
                "wifi_lock" -> currentWifiLock = value.toBooleanStrictOrNull() ?: true
                "statusbar_lock" -> currentStatusbarLock = value.toBooleanStrictOrNull() ?: true
                "touch_boost" -> currentTouchBoost = value.toBooleanStrictOrNull() ?: true
                "power_hal" -> currentPowerHal = value.toBooleanStrictOrNull() ?: true
                "silence_vibrator" -> currentSilenceVibrator = value.toBooleanStrictOrNull() ?: false
                "freeze_rotation" -> currentFreezeRotation = value.toBooleanStrictOrNull() ?: false
            }
        }
        commitCurrentGame()

        return GameList(games)
    }

    fun serializeGameList(gameList: GameList): String =
        buildString {
            gameList.games.forEach { game ->
                append("[[game]]\n")
                append("package = \"").append(game.packageName).append("\"\n")
                append("cpu_governor = \"").append(game.cpuGovernor).append("\"\n")
                append("enable_dnd = ").append(game.enableDnd).append("\n")
                if (game.targetFps != null) {
                    append("target_fps = ").append(game.targetFps).append("\n")
                }
                if (game.fpsCap != null) {
                    append("fps_cap = ").append(game.fpsCap).append("\n")
                }
                if (game.refreshRate != null) {
                    append("refresh_rate = ").append(game.refreshRate).append("\n")
                }
                if (game.mode != null) {
                    append("mode = \"").append(game.mode).append("\"\n")
                }
                if (game.thermalPreset != null) {
                    append("thermal_preset = \"").append(game.thermalPreset).append("\"\n")
                }
                append("wifi_lock = ").append(game.wifiLock).append("\n")
                append("statusbar_lock = ").append(game.statusbarLock).append("\n")
                append("touch_boost = ").append(game.touchBoost).append("\n")
                append("power_hal = ").append(game.powerHal).append("\n")
                append("silence_vibrator = ").append(game.silenceVibrator).append("\n")
                append("freeze_rotation = ").append(game.freezeRotation).append("\n")
                append("\n")
            }
        }

    private fun parseStringValue(value: String): String {
        val s = value.trim()
        if (s.startsWith("\"") && s.endsWith("\"") && s.length >= 2) {
            return s.substring(1, s.length - 1)
        }
        return s
    }

    /**
     * Sliders carry 32-bit floats, so 0.05f widens to
     * 0.05000000074505806 as a Double. Serialize with fixed precision so
     * settings.toml stays clean (0.05, not the binary artifact).
     */
    private fun formatCvThreshold(value: Double): String = String.format(Locale.US, "%.2f", value)

    private fun formatOneDecimal(value: Double): String = String.format(Locale.US, "%.1f", value)
}
