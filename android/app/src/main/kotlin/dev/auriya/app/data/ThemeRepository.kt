package dev.auriya.app.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

private val Context.themeDataStore by preferencesDataStore(name = "auriya_theme")

enum class NavMode { STANDARD, FLOATING }

enum class NavType { LEGACY, MODERN }

enum class DarkThemeMode { FOLLOW_SYSTEM, LIGHT, DARK }

enum class MotionSpeed(
    val speedMultiplier: Float,
    val label: String,
) {
    OFF(0f, "Off"),
    RELAXED(0.75f, "0.75x"),
    SMOOTH(1f, "1.0x"),
    SNAPPY(1.5f, "1.5x"),
    TURBO(2f, "2.0x"),
}

enum class HapticStrength {
    OFF,
    SOFT,
    CRISP,
}

data class ThemePrefs(
    val seedColor: Int = ThemeRepository.DEFAULT_SEED,
    val useDynamicColor: Boolean = true,
    val navMode: NavMode = NavMode.STANDARD,
    val navType: NavType = NavType.LEGACY,
    val cornerRadius: Int = 24,
    val darkThemeMode: DarkThemeMode = DarkThemeMode.FOLLOW_SYSTEM,
    val isAmoled: Boolean = false,
    val isSetupCompleted: Boolean = false,
    val blurRadiusDp: Int = 22,
    val motionSpeed: MotionSpeed = MotionSpeed.SMOOTH,
    val cardCornerDp: Int = 24,
    val hapticStrength: HapticStrength = HapticStrength.CRISP,
) {
    val isOobeCompleted: Boolean get() = isSetupCompleted
}

class ThemeRepository(
    private val context: Context,
) {
    private val cache by lazy(LazyThreadSafetyMode.NONE) {
        context.getSharedPreferences(CACHE_PREFS_NAME, Context.MODE_PRIVATE)
    }

    companion object {
        private const val CACHE_PREFS_NAME = "auriya_theme_cache"
        private const val KEY_INITIALIZED = "initialized"
        private val SEED = intPreferencesKey("seed_color")
        private val DYNAMIC = intPreferencesKey("use_dynamic")
        private val NAV = stringPreferencesKey("nav_mode")
        private val NAV_TYPE = stringPreferencesKey("nav_type")
        private val CORNER_RADIUS = intPreferencesKey("corner_radius")
        private val DARK_MODE = stringPreferencesKey("dark_theme_mode")
        private val AMOLED = intPreferencesKey("is_amoled")
        private val OOBE_COMPLETED = intPreferencesKey("oobe_completed")
        private val BLUR_RADIUS = intPreferencesKey("blur_radius_dp")
        private val MOTION_SPEED = stringPreferencesKey("motion_speed")
        private val CARD_CORNER_DP = intPreferencesKey("card_corner_dp")
        private val HAPTIC_STRENGTH = stringPreferencesKey("haptic_strength")
        const val DEFAULT_SEED = 0xFF2E7D32.toInt()
    }

    /**
     * Synchronous snapshot of the last persisted [ThemePrefs] for zero-flicker cold start.
     * Returns null only before DataStore has emitted its first snapshot into the cache.
     */
    fun readCachedPrefs(): ThemePrefs? {
        if (!cache.getBoolean(KEY_INITIALIZED, false)) return null
        return ThemePrefs(
            seedColor = cache.getInt("seed_color", DEFAULT_SEED),
            useDynamicColor = cache.getBoolean("use_dynamic", true),
            navMode =
                runCatching {
                    NavMode.valueOf(cache.getString("nav_mode", NavMode.STANDARD.name) ?: NavMode.STANDARD.name)
                }.getOrDefault(NavMode.STANDARD),
            navType =
                runCatching {
                    NavType.valueOf(cache.getString("nav_type", NavType.LEGACY.name) ?: NavType.LEGACY.name)
                }.getOrDefault(NavType.LEGACY),
            cornerRadius = cache.getInt("corner_radius", 24),
            darkThemeMode =
                runCatching {
                    DarkThemeMode.valueOf(
                        cache.getString("dark_theme_mode", DarkThemeMode.FOLLOW_SYSTEM.name) ?: DarkThemeMode.FOLLOW_SYSTEM.name,
                    )
                }.getOrDefault(DarkThemeMode.FOLLOW_SYSTEM),
            isAmoled = cache.getBoolean("is_amoled", false),
            isSetupCompleted = cache.getBoolean("oobe_completed", false),
            blurRadiusDp = cache.getInt("blur_radius_dp", 22).coerceIn(0, 28),
            motionSpeed =
                runCatching {
                    MotionSpeed.valueOf(cache.getString("motion_speed", MotionSpeed.SMOOTH.name) ?: MotionSpeed.SMOOTH.name)
                }.getOrDefault(MotionSpeed.SMOOTH),
            cardCornerDp = cache.getInt("card_corner_dp", 24).coerceIn(14, 32),
            hapticStrength =
                runCatching {
                    HapticStrength.valueOf(
                        cache.getString("haptic_strength", HapticStrength.CRISP.name) ?: HapticStrength.CRISP.name,
                    )
                }.getOrDefault(HapticStrength.CRISP),
        )
    }

    private fun writeCache(prefs: ThemePrefs) {
        cache
            .edit()
            .putBoolean(KEY_INITIALIZED, true)
            .putInt("seed_color", prefs.seedColor)
            .putBoolean("use_dynamic", prefs.useDynamicColor)
            .putString("nav_mode", prefs.navMode.name)
            .putString("nav_type", prefs.navType.name)
            .putInt("corner_radius", prefs.cornerRadius)
            .putString("dark_theme_mode", prefs.darkThemeMode.name)
            .putBoolean("is_amoled", prefs.isAmoled)
            .putBoolean("oobe_completed", prefs.isSetupCompleted)
            .putInt("blur_radius_dp", prefs.blurRadiusDp)
            .putString("motion_speed", prefs.motionSpeed.name)
            .putInt("card_corner_dp", prefs.cardCornerDp)
            .putString("haptic_strength", prefs.hapticStrength.name)
            .apply()
    }

    val prefs: Flow<ThemePrefs> =
        context.themeDataStore.data
            .map { p ->
                ThemePrefs(
                    seedColor = p[SEED] ?: DEFAULT_SEED,
                    useDynamicColor = (p[DYNAMIC] ?: 1) == 1,
                    navMode =
                        runCatching { NavMode.valueOf(p[NAV] ?: NavMode.STANDARD.name) }
                            .getOrDefault(NavMode.STANDARD),
                    navType =
                        runCatching { NavType.valueOf(p[NAV_TYPE] ?: NavType.LEGACY.name) }
                            .getOrDefault(NavType.LEGACY),
                    cornerRadius = p[CORNER_RADIUS] ?: 24,
                    darkThemeMode =
                        runCatching { DarkThemeMode.valueOf(p[DARK_MODE] ?: DarkThemeMode.FOLLOW_SYSTEM.name) }
                            .getOrDefault(DarkThemeMode.FOLLOW_SYSTEM),
                    isAmoled = (p[AMOLED] ?: 0) == 1,
                    isSetupCompleted = (p[OOBE_COMPLETED] ?: 0) == 1,
                    blurRadiusDp = (p[BLUR_RADIUS] ?: 22).coerceIn(0, 28),
                    motionSpeed =
                        runCatching { MotionSpeed.valueOf(p[MOTION_SPEED] ?: MotionSpeed.SMOOTH.name) }
                            .getOrDefault(MotionSpeed.SMOOTH),
                    cardCornerDp = (p[CARD_CORNER_DP] ?: 24).coerceIn(14, 32),
                    hapticStrength =
                        runCatching { HapticStrength.valueOf(p[HAPTIC_STRENGTH] ?: HapticStrength.CRISP.name) }
                            .getOrDefault(HapticStrength.CRISP),
                )
            }.onEach(::writeCache)

    suspend fun setSeedColor(color: Int) {
        context.themeDataStore.edit {
            it[SEED] = color
            it[DYNAMIC] = 0
        }
    }

    suspend fun setUseDynamicColor(enabled: Boolean) {
        context.themeDataStore.edit { it[DYNAMIC] = if (enabled) 1 else 0 }
    }

    suspend fun setNavMode(mode: NavMode) {
        context.themeDataStore.edit { it[NAV] = mode.name }
    }

    suspend fun setNavType(type: NavType) {
        context.themeDataStore.edit { it[NAV_TYPE] = type.name }
    }

    suspend fun setCornerRadius(radius: Int) {
        context.themeDataStore.edit { it[CORNER_RADIUS] = radius }
    }

    suspend fun setDarkThemeMode(mode: DarkThemeMode) {
        context.themeDataStore.edit { it[DARK_MODE] = mode.name }
    }

    suspend fun setAmoled(enabled: Boolean) {
        context.themeDataStore.edit { it[AMOLED] = if (enabled) 1 else 0 }
    }

    suspend fun setSetupCompleted(completed: Boolean) {
        context.themeDataStore.edit { it[OOBE_COMPLETED] = if (completed) 1 else 0 }
    }

    suspend fun setOobeCompleted(completed: Boolean) = setSetupCompleted(completed)

    suspend fun setBlurRadiusDp(radiusDp: Int) {
        context.themeDataStore.edit { it[BLUR_RADIUS] = radiusDp.coerceIn(0, 28) }
    }

    suspend fun setMotionSpeed(speed: MotionSpeed) {
        context.themeDataStore.edit { it[MOTION_SPEED] = speed.name }
    }

    suspend fun setCardCornerDp(cornerDp: Int) {
        context.themeDataStore.edit { it[CARD_CORNER_DP] = cornerDp.coerceIn(14, 32) }
    }

    suspend fun setHapticStrength(strength: HapticStrength) {
        context.themeDataStore.edit { it[HAPTIC_STRENGTH] = strength.name }
    }
}
