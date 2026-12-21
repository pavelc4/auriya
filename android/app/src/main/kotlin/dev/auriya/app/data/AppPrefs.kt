package dev.auriya.app.data

import android.content.Context
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.auriya.app.data.update.UpdateChannel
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

    private val _updateChannel = MutableStateFlow(UpdateChannel.STABLE)
    val updateChannel: StateFlow<UpdateChannel> = _updateChannel.asStateFlow()

    private val _updateChannelSetupPending = MutableStateFlow(false)
    val updateChannelSetupPending: StateFlow<Boolean> = _updateChannelSetupPending.asStateFlow()

    init {
        scope.launch {
            dataStore.data.collectLatest { prefs ->
                _roundFps.value = prefs[KEY_ROUND_FPS] ?: true
                _gamesBannerDismissed.value = prefs[KEY_GAMES_BANNER_DISMISSED] ?: false
                _lastUpdateCheckMs.value = prefs[KEY_LAST_UPDATE_CHECK_MS] ?: 0L
                _updateChannel.value =
                    prefs[KEY_UPDATE_CHANNEL]
                        ?.let { runCatching { UpdateChannel.valueOf(it) }.getOrNull() }
                        ?: UpdateChannel.STABLE
                _updateChannelSetupPending.value = prefs[KEY_UPDATE_CHANNEL_SETUP_PENDING] ?: false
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

    fun snoozeOtaUntil(epochMs: Long) {
        scope.launch {
            dataStore.edit { prefs ->
                prefs[KEY_OTA_SNOOZE_UNTIL_MS] = epochMs
            }
        }
    }

    suspend fun isOtaSnoozed(nowMs: Long): Boolean {
        val until = dataStore.data.first()[KEY_OTA_SNOOZE_UNTIL_MS] ?: 0L
        return nowMs < until
    }

    fun snoozeBatteryExemptionUntil(epochMs: Long) {
        scope.launch {
            dataStore.edit { prefs ->
                prefs[KEY_BATTERY_EXEMPTION_SNOOZE_UNTIL_MS] = epochMs
            }
        }
    }

    suspend fun isBatteryExemptionSnoozed(nowMs: Long): Boolean {
        val until = dataStore.data.first()[KEY_BATTERY_EXEMPTION_SNOOZE_UNTIL_MS] ?: 0L
        return nowMs < until
    }

    suspend fun shouldAutoCheckOta(
        nowMs: Long,
        cooldownMs: Long,
    ): Boolean {
        val lastCheck = dataStore.data.first()[KEY_LAST_UPDATE_CHECK_MS] ?: 0L
        return (nowMs - lastCheck) >= cooldownMs
    }

    suspend fun readUpdateChannel(): UpdateChannel =
        dataStore.data.first()[KEY_UPDATE_CHANNEL]
            ?.let { runCatching { UpdateChannel.valueOf(it) }.getOrNull() }
            ?: UpdateChannel.STABLE

    fun setUpdateChannel(channel: UpdateChannel) {
        _updateChannel.value = channel
        _updateChannelSetupPending.value = false
        _lastUpdateCheckMs.value = 0L
        scope.launch {
            dataStore.edit { prefs ->
                prefs[KEY_UPDATE_CHANNEL] = channel.name
                prefs[KEY_UPDATE_CHANNEL_SETUP_PENDING] = false
                prefs[KEY_LAST_UPDATE_CHECK_MS] = 0L
                prefs.remove(KEY_CACHED_RELEASE_JSON)
            }
        }
    }

    fun beginUpdateChannelSetup() {
        _updateChannelSetupPending.value = true
        scope.launch {
            dataStore.edit { prefs -> prefs[KEY_UPDATE_CHANNEL_SETUP_PENDING] = true }
        }
    }

    suspend fun saveCachedReleaseJson(json: String) {
        dataStore.edit { prefs ->
            prefs[KEY_CACHED_RELEASE_JSON] = json
        }
    }

    suspend fun readCachedReleaseJson(): String = dataStore.data.first()[KEY_CACHED_RELEASE_JSON].orEmpty()

    suspend fun clearCachedReleaseJson() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_CACHED_RELEASE_JSON)
        }
    }

    suspend fun recordAppLaunchAndReadSupportSnapshot(nowMs: Long): SupportReminderSnapshot {
        val updated =
            dataStore.edit { prefs ->
                if ((prefs[KEY_FIRST_LAUNCH_MS] ?: 0L) <= 0L) {
                    prefs[KEY_FIRST_LAUNCH_MS] = nowMs
                }
                prefs[KEY_APP_LAUNCH_COUNT] = (prefs[KEY_APP_LAUNCH_COUNT] ?: 0) + 1
            }
        return SupportReminderSnapshot(
            isSetupCompleted = true,
            firstLaunchEpochMs = updated[KEY_FIRST_LAUNCH_MS] ?: nowMs,
            launchCount = updated[KEY_APP_LAUNCH_COUNT] ?: 1,
            lastShownEpochMs = updated[KEY_LAST_SUPPORT_PROMPT_MS] ?: 0L,
            dismissedForever = updated[KEY_SUPPORT_DISMISSED_FOREVER] ?: false,
        )
    }

    fun recordSupportPromptSnoozed(nowMs: Long) {
        scope.launch {
            dataStore.edit { prefs ->
                prefs[KEY_LAST_SUPPORT_PROMPT_MS] = nowMs
            }
        }
    }

    fun dismissSupportPromptForever() {
        scope.launch {
            dataStore.edit { prefs ->
                prefs[KEY_SUPPORT_DISMISSED_FOREVER] = true
            }
        }
    }

    suspend fun hasAskedNotificationPermission(): Boolean =
        dataStore.data.first()[KEY_NOTIF_PERMISSION_ASKED] ?: false

    fun markNotificationPermissionAsked() {
        scope.launch {
            dataStore.edit { prefs ->
                prefs[KEY_NOTIF_PERMISSION_ASKED] = true
            }
        }
    }

    companion object {
        private val KEY_ROUND_FPS = booleanPreferencesKey("key_round_fps")
        private val KEY_GAMES_BANNER_DISMISSED = booleanPreferencesKey("games_banner_dismissed")
        private val KEY_LAST_UPDATE_CHECK_MS = longPreferencesKey("last_update_check_ms")
        private val KEY_OTA_SNOOZE_UNTIL_MS = longPreferencesKey("ota_snooze_until_ms")
        private val KEY_BATTERY_EXEMPTION_SNOOZE_UNTIL_MS = longPreferencesKey("battery_exemption_snooze_until_ms")
        private val KEY_CACHED_RELEASE_JSON = stringPreferencesKey("cached_release_json")
        private val KEY_FIRST_LAUNCH_MS = longPreferencesKey("first_launch_epoch_ms")
        private val KEY_APP_LAUNCH_COUNT = intPreferencesKey("app_launch_count")
        private val KEY_LAST_SUPPORT_PROMPT_MS = longPreferencesKey("last_support_prompt_ms")
        private val KEY_SUPPORT_DISMISSED_FOREVER = booleanPreferencesKey("support_dismissed_forever")
        private val KEY_NOTIF_PERMISSION_ASKED = booleanPreferencesKey("notif_permission_asked")
        private val KEY_UPDATE_CHANNEL = stringPreferencesKey("update_channel")
        private val KEY_UPDATE_CHANNEL_SETUP_PENDING = booleanPreferencesKey("update_channel_setup_pending")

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
