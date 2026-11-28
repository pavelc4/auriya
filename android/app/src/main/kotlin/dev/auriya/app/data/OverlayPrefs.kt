package dev.auriya.app.data

import android.content.Context
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private const val PREFS_NAME = "auriya_overlay"
private val Context.overlayDataStore by preferencesDataStore(
    name = PREFS_NAME,
    produceMigrations = { context ->
        listOf(SharedPreferencesMigration(context, PREFS_NAME))
    },
)

data class OverlayConfigSnapshot(
    val enabled: Boolean = false,
    val showFps: Boolean = false,
    val roundFps: Boolean = true,
    val showCpu: Boolean = false,
    val showGpu: Boolean = false,
    val showRam: Boolean = false,
    val showTemp: Boolean = false,
    val showBattery: Boolean = false,
    val overlayMode: String = "Full",
    val cpuStyle: String = "tags",
    val updateIntervalMs: Long = 500L,
    val textSizeSp: Float = 12f,
    val bgOpacity: Float = 0.82f,
    val paddingDp: Float = 10f,
    val cornerRadiusDp: Float = 14f,
    val touchPassthrough: Boolean = false,
) {
    val isCompact: Boolean get() = overlayMode == "Minimal"

    fun hasEnabledMetrics(): Boolean =
        showFps || showCpu || showGpu || showRam || showTemp || showBattery
}

class OverlayPrefs private constructor(
    context: Context,
) {
    private val dataStore = context.applicationContext.overlayDataStore
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // In-memory cache for fast synchronous access in Service and UI
    private val legacyPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _configFlow = MutableStateFlow(readSnapshot())
    val configFlow: StateFlow<OverlayConfigSnapshot> = _configFlow.asStateFlow()

    init {
        scope.launch {
            dataStore.data.collectLatest { _ ->
                // Keep datastore synchronized
            }
        }
    }

    private fun readSnapshot(): OverlayConfigSnapshot =
        OverlayConfigSnapshot(
            enabled = legacyPrefs.getBoolean("enabled", false),
            showFps = legacyPrefs.getBoolean("show_fps", false),
            roundFps = legacyPrefs.getBoolean("round_fps", true),
            showCpu = legacyPrefs.getBoolean("show_cpu", false),
            showGpu = legacyPrefs.getBoolean("show_gpu", false),
            showRam = legacyPrefs.getBoolean("show_ram", false),
            showTemp = legacyPrefs.getBoolean("show_temp", false),
            showBattery = legacyPrefs.getBoolean("show_battery", false),
            overlayMode = legacyPrefs.getString("overlay_mode", "Full") ?: "Full",
            cpuStyle = legacyPrefs.getString("cpu_style", "tags") ?: "tags",
            updateIntervalMs = legacyPrefs.getLong("update_interval_ms", 500L).coerceIn(200L, 5000L),
            textSizeSp = legacyPrefs.getFloat("text_size_sp", 12f),
            bgOpacity = legacyPrefs.getFloat("bg_opacity", 0.82f),
            paddingDp = legacyPrefs.getFloat("padding_dp", 10f),
            cornerRadiusDp = legacyPrefs.getFloat("corner_radius_dp", 14f),
            touchPassthrough = legacyPrefs.getBoolean("touch_passthrough", false),
        )

    private fun publishSnapshot() {
        _configFlow.value = readSnapshot()
    }

    var enabled: Boolean
        get() = legacyPrefs.getBoolean("enabled", false)
        set(value) {
            legacyPrefs.edit().putBoolean("enabled", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[booleanPreferencesKey("enabled")] = value } }
        }

    var showFps: Boolean
        get() = legacyPrefs.getBoolean("show_fps", false)
        set(value) {
            legacyPrefs.edit().putBoolean("show_fps", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[booleanPreferencesKey("show_fps")] = value } }
        }

    var roundFps: Boolean
        get() = legacyPrefs.getBoolean("round_fps", true)
        set(value) {
            legacyPrefs.edit().putBoolean("round_fps", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[booleanPreferencesKey("round_fps")] = value } }
        }

    var showCpu: Boolean
        get() = legacyPrefs.getBoolean("show_cpu", false)
        set(value) {
            legacyPrefs.edit().putBoolean("show_cpu", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[booleanPreferencesKey("show_cpu")] = value } }
        }

    var showGpu: Boolean
        get() = legacyPrefs.getBoolean("show_gpu", false)
        set(value) {
            legacyPrefs.edit().putBoolean("show_gpu", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[booleanPreferencesKey("show_gpu")] = value } }
        }

    var showRam: Boolean
        get() = legacyPrefs.getBoolean("show_ram", false)
        set(value) {
            legacyPrefs.edit().putBoolean("show_ram", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[booleanPreferencesKey("show_ram")] = value } }
        }

    var showTemp: Boolean
        get() = legacyPrefs.getBoolean("show_temp", false)
        set(value) {
            legacyPrefs.edit().putBoolean("show_temp", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[booleanPreferencesKey("show_temp")] = value } }
        }

    var showBattery: Boolean
        get() = legacyPrefs.getBoolean("show_battery", false)
        set(value) {
            legacyPrefs.edit().putBoolean("show_battery", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[booleanPreferencesKey("show_battery")] = value } }
        }

    var touchPassthrough: Boolean
        get() = legacyPrefs.getBoolean("touch_passthrough", false)
        set(value) {
            legacyPrefs.edit().putBoolean("touch_passthrough", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[booleanPreferencesKey("touch_passthrough")] = value } }
        }

    var monetEnabled: Boolean
        get() = legacyPrefs.getBoolean("monet_enabled", true)
        set(value) {
            legacyPrefs.edit().putBoolean("monet_enabled", value).apply()
            scope.launch { dataStore.edit { it[booleanPreferencesKey("monet_enabled")] = value } }
        }

    var overlayPreset: String
        get() = legacyPrefs.getString("overlay_preset", "gaming") ?: "gaming"
        set(value) {
            legacyPrefs.edit().putString("overlay_preset", value).apply()
            scope.launch { dataStore.edit { it[stringPreferencesKey("overlay_preset")] = value } }
        }

    var layoutStyle: String
        get() = legacyPrefs.getString("layout_style", "Horizontal") ?: "Horizontal"
        set(value) {
            legacyPrefs.edit().putString("layout_style", value).apply()
            scope.launch { dataStore.edit { it[stringPreferencesKey("layout_style")] = value } }
        }

    var overlayMode: String
        get() = legacyPrefs.getString("overlay_mode", "Full") ?: "Full"
        set(value) {
            legacyPrefs.edit().putString("overlay_mode", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[stringPreferencesKey("overlay_mode")] = value } }
        }

    var cpuStyle: String
        get() = legacyPrefs.getString("cpu_style", "tags") ?: "tags"
        set(value) {
            legacyPrefs.edit().putString("cpu_style", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[stringPreferencesKey("cpu_style")] = value } }
        }

    var updateIntervalMs: Long
        get() = legacyPrefs.getLong("update_interval_ms", 500L)
        set(value) {
            val clamped = value.coerceIn(200L, 5000L)
            legacyPrefs.edit().putLong("update_interval_ms", clamped).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[longPreferencesKey("update_interval_ms")] = clamped } }
        }

    var textSizeSp: Float
        get() = legacyPrefs.getFloat("text_size_sp", 12f)
        set(value) {
            legacyPrefs.edit().putFloat("text_size_sp", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[floatPreferencesKey("text_size_sp")] = value } }
        }

    var bgOpacity: Float
        get() = legacyPrefs.getFloat("bg_opacity", 0.82f)
        set(value) {
            legacyPrefs.edit().putFloat("bg_opacity", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[floatPreferencesKey("bg_opacity")] = value } }
        }

    var paddingDp: Float
        get() = legacyPrefs.getFloat("padding_dp", 10f)
        set(value) {
            legacyPrefs.edit().putFloat("padding_dp", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[floatPreferencesKey("padding_dp")] = value } }
        }

    var cornerRadiusDp: Float
        get() = legacyPrefs.getFloat("corner_radius_dp", 14f)
        set(value) {
            legacyPrefs.edit().putFloat("corner_radius_dp", value).apply()
            publishSnapshot()
            scope.launch { dataStore.edit { it[floatPreferencesKey("corner_radius_dp")] = value } }
        }

    var customPrimary: String
        get() = legacyPrefs.getString("custom_primary", "#AAD2A4") ?: "#AAD2A4"
        set(value) {
            legacyPrefs.edit().putString("custom_primary", value).apply()
            scope.launch { dataStore.edit { it[stringPreferencesKey("custom_primary")] = value } }
        }

    var customSecondary: String
        get() = legacyPrefs.getString("custom_secondary", "#385E38") ?: "#385E38"
        set(value) {
            legacyPrefs.edit().putString("custom_secondary", value).apply()
            scope.launch { dataStore.edit { it[stringPreferencesKey("custom_secondary")] = value } }
        }

    var customTertiary: String
        get() = legacyPrefs.getString("custom_tertiary", "#8A9A5B") ?: "#8A9A5B"
        set(value) {
            legacyPrefs.edit().putString("custom_tertiary", value).apply()
            scope.launch { dataStore.edit { it[stringPreferencesKey("custom_tertiary")] = value } }
        }

    var overlayX: Int
        get() = legacyPrefs.getInt("overlay_x", 50)
        set(value) {
            legacyPrefs.edit().putInt("overlay_x", value).apply()
            scope.launch { dataStore.edit { it[intPreferencesKey("overlay_x")] = value } }
        }

    var overlayY: Int
        get() = legacyPrefs.getInt("overlay_y", 200)
        set(value) {
            legacyPrefs.edit().putInt("overlay_y", value).apply()
            scope.launch { dataStore.edit { it[intPreferencesKey("overlay_y")] = value } }
        }

    companion object {
        @Volatile
        private var instance: OverlayPrefs? = null

        fun getInstance(context: Context): OverlayPrefs =
            instance ?: synchronized(this) {
                instance ?: OverlayPrefs(context.applicationContext).also { instance = it }
            }
    }
}
