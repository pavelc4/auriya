package dev.auriya.app.data

import android.content.Context
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val PREFS_NAME = "auriya_app_prefs"
private val Context.appPrefsDataStore by preferencesDataStore(
    name = PREFS_NAME,
    produceMigrations = { context ->
        listOf(
            SharedPreferencesMigration(context, PREFS_NAME),
            SharedPreferencesMigration(context, "auriya_ui"),
        )
    },
)

class AppPrefs private constructor(
    context: Context,
) {
    private val dataStore = context.appPrefsDataStore
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val _roundFps = MutableStateFlow(true)
    val roundFps: StateFlow<Boolean> = _roundFps.asStateFlow()

    private val _gamesBannerDismissed = MutableStateFlow(false)
    val gamesBannerDismissed: StateFlow<Boolean> = _gamesBannerDismissed.asStateFlow()

    private val _lastUpdateCheckMs = MutableStateFlow(0L)
    val lastUpdateCheckMs: StateFlow<Long> = _lastUpdateCheckMs.asStateFlow()

    private val _snoozedUpdateTag = MutableStateFlow("")
    val snoozedUpdateTag: StateFlow<String> = _snoozedUpdateTag.asStateFlow()

    init {
        scope.launch {
            dataStore.data.collectLatest { prefs ->
                _roundFps.value = prefs[KEY_ROUND_FPS] ?: true
                _gamesBannerDismissed.value = prefs[KEY_GAMES_BANNER_DISMISSED] ?: false
                _lastUpdateCheckMs.value = prefs[KEY_LAST_UPDATE_CHECK_MS] ?: 0L
                _snoozedUpdateTag.value = prefs[KEY_SNOOZED_UPDATE_TAG] ?: ""
            }
        }
    }

    fun setRoundFps(enabled: Boolean) {
        _roundFps.value = enabled
        scope.launch {
            dataStore.edit { prefs ->
                prefs[KEY_ROUND_FPS] = enabled
            }
        }
    }

    fun setGamesBannerDismissed(dismissed: Boolean) {
        _gamesBannerDismissed.value = dismissed
        scope.launch {
            dataStore.edit { prefs ->
                prefs[KEY_GAMES_BANNER_DISMISSED] = dismissed
            }
        }
    }

    fun setLastUpdateCheckMs(epochMs: Long) {
        _lastUpdateCheckMs.value = epochMs
        scope.launch {
            dataStore.edit { prefs ->
                prefs[KEY_LAST_UPDATE_CHECK_MS] = epochMs
            }
        }
    }

    fun setSnoozedUpdateTag(tag: String) {
        _snoozedUpdateTag.value = tag
        scope.launch {
            dataStore.edit { prefs ->
                prefs[KEY_SNOOZED_UPDATE_TAG] = tag
            }
        }
    }

    suspend fun shouldAutoCheckOta(
        nowMs: Long,
        cooldownMs: Long,
    ): Boolean {
        val lastCheck = dataStore.data.first()[KEY_LAST_UPDATE_CHECK_MS] ?: 0L
        return (nowMs - lastCheck) >= cooldownMs
    }

    suspend fun isUpdateTagSnoozed(tag: String): Boolean {
        if (tag.isEmpty()) return false
        return dataStore.data.first()[KEY_SNOOZED_UPDATE_TAG] == tag
    }

    companion object {
        private val KEY_ROUND_FPS = booleanPreferencesKey("key_round_fps")
        private val KEY_GAMES_BANNER_DISMISSED = booleanPreferencesKey("games_banner_dismissed")
        private val KEY_LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        private val KEY_SNOOZED_UPDATE_TAG = stringPreferencesKey("snoozed_update_tag")

        @Volatile
        private var instance: AppPrefs? = null

        fun getInstance(context: Context): AppPrefs =
            instance ?: synchronized(this) {
                instance ?: AppPrefs(context.applicationContext).also { instance = it }
            }

        fun formatFps(
            fps: Double?,
            roundFps: Boolean,
        ): String {
            if (fps == null || fps <= 0.0) return "--"
            return if (roundFps) {
                val targets = listOf(30, 45, 60, 90, 120, 144)
                val snapped = targets.find { kotlin.math.abs(fps - it) <= 0.6 }
                if (snapped != null) "$snapped" else "${fps.roundToInt()}"
            } else {
                "%.1f".format(fps)
            }
        }

        fun formatFps(
            fps: Float?,
            roundFps: Boolean,
        ): String {
            if (fps == null || fps <= 0f) return "--"
            return if (roundFps) {
                val targets = listOf(30, 45, 60, 90, 120, 144)
                val snapped = targets.find { kotlin.math.abs(fps - it) <= 0.6f }
                if (snapped != null) "$snapped" else "${fps.roundToInt()}"
            } else {
                "%.1f".format(fps)
            }
        }
    }
}
