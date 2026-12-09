package dev.auriya.shared.model

data class Settings(
    val daemon: DaemonConfig = DaemonConfig(),
    val cpu: CpuConfig = CpuConfig(),
    val dnd: DndConfig = DndConfig(),
    val window: WindowConfig = WindowConfig(),
    val fas: FasConfig = FasConfig(),
    val dynamicGovernor: DynamicGovernorConfig = DynamicGovernorConfig(),
    val ceiling: CeilingConfig = CeilingConfig(),
    val thermal: ThermalConfig = ThermalConfig(),
    val walt: WaltConfig = WaltConfig(),
    val modes: Map<String, FasMode> = emptyMap(),
)

data class DaemonConfig(
    val logLevel: String = "info",
    val checkIntervalMs: Long = 2000,
    val defaultMode: String = "balance",
)

data class CpuConfig(
    val defaultGovernor: String = "schedutil",
)

data class DndConfig(
    val defaultEnable: Boolean = true,
)

data class WindowConfig(
    val autoRotation: Boolean = false,
)

data class FasConfig(
    val enabled: Boolean = true,
    val defaultMode: String = "balance",
    val thermalThreshold: Double = 90.0,
    val pollIntervalMs: Long = 300,
    val targetFps: Int = 60,
)

data class DynamicGovernorConfig(
    val enabled: Boolean = true,
    val cvThreshold: Double = 0.22,
    val debounceFrames: Int = 3,
)

data class CeilingConfig(
    val default: String = "balance",
    val lowFreqLittleKhz: Long? = null,
    val lowFreqBigKhz: Long? = null,
)

data class ThermalConfig(
    val enabled: Boolean = true,
    val default: Int? = null,
)

data class WaltConfig(
    val enabled: Boolean = true,
    val autoTune: Boolean = true,
)

data class FasMode(
    val margin: Double,
    val thermalThreshold: Double,
)
