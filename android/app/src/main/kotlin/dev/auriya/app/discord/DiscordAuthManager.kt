package dev.auriya.app.discord

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.auriya.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

private val Context.discordDataStore by preferencesDataStore(name = "auriya_discord_prefs")

sealed interface DiscordLoginState {
    data object Idle : DiscordLoginState

    data object InBrowser : DiscordLoginState

    data object Finishing : DiscordLoginState

    data class Failed(val message: String) : DiscordLoginState
}

internal object DiscordOAuthHelper {
    const val REDIRECT_URI = "auriya://discord/callback"
    const val SCOPES = "openid identify sdk.social_layer_presence"
    const val AUTHORIZE_ENDPOINT = "https://discord.com/oauth2/authorize"

    fun generateCodeVerifier(rng: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(48)
        rng.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun generateStateToken(rng: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(18)
        rng.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun computeCodeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun buildAuthorizeUrl(
        clientId: String,
        state: String,
        codeChallenge: String,
        redirectUri: String = REDIRECT_URI,
    ): String {
        val params =
            listOf(
                "client_id" to clientId.trim(),
                "response_type" to "code",
                "redirect_uri" to redirectUri,
                "scope" to SCOPES,
                "state" to state,
                "code_challenge" to codeChallenge,
                "code_challenge_method" to "S256",
            )
        val query =
            params.joinToString("&") { (k, v) ->
                val encK = URLEncoder.encode(k, "UTF-8").replace("+", "%20")
                val encV = URLEncoder.encode(v, "UTF-8").replace("+", "%20")
                "$encK=$encV"
            }
        return "$AUTHORIZE_ENDPOINT?$query"
    }
}

class DiscordAuthManager private constructor(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val fastPrefs = appContext.getSharedPreferences(FAST_PREFS_NAME, Context.MODE_PRIVATE)
    private val bundledClientId = appContext.getString(R.string.discord_client_id).trim()

    val isConfigured: Boolean
        get() = bundledClientId.isNotBlank()

    private fun resolveClientId(stored: Preferences): String =
        stored[KEY_CLIENT_ID]?.trim()?.takeIf { it.isNotEmpty() } ?: bundledClientId

    private val _loginState = MutableStateFlow<DiscordLoginState>(DiscordLoginState.Idle)
    val loginState: StateFlow<DiscordLoginState> = _loginState.asStateFlow()

    private val _lastSession = MutableStateFlow(readLastGameSession())
    val lastSession: StateFlow<DiscordLastSession?> = _lastSession.asStateFlow()

    val prefs: Flow<DiscordRpcPrefs> =
        appContext.discordDataStore.data
            .map { stored ->
                val p =
                    DiscordRpcPrefs(
                        enabled = stored[KEY_ENABLED] ?: false,
                        customClientId = resolveClientId(stored),
                        showMode = stored[KEY_SHOW_MODE] ?: true,
                        showTimestamp = stored[KEY_SHOW_TIMESTAMP] ?: true,
                    )
                syncFastPrefs(
                    enabled = p.enabled,
                    signedIn = stored[KEY_ACCESS_TOKEN] != null,
                    clientId = p.customClientId,
                )
                p
            }.distinctUntilChanged()

    val signedIn: Flow<Boolean> =
        appContext.discordDataStore.data
            .map { it[KEY_ACCESS_TOKEN] != null }
            .distinctUntilChanged()

    val profile: Flow<DiscordUserProfile?> =
        appContext.discordDataStore.data
            .map { DiscordUserProfile.fromJsonString(it[KEY_PROFILE_JSON]) }
            .distinctUntilChanged()

    suspend fun currentClientId(): String {
        val stored = appContext.discordDataStore.data.first()
        return resolveClientId(stored)
    }

    suspend fun currentPrefs(): DiscordRpcPrefs {
        val stored = appContext.discordDataStore.data.first()
        return DiscordRpcPrefs(
            enabled = stored[KEY_ENABLED] ?: false,
            customClientId = resolveClientId(stored),
            showMode = stored[KEY_SHOW_MODE] ?: true,
            showTimestamp = stored[KEY_SHOW_TIMESTAMP] ?: true,
        )
    }

    suspend fun setEnabled(enabled: Boolean) {
        appContext.discordDataStore.edit { it[KEY_ENABLED] = enabled }
        fastPrefs.edit().putBoolean(FAST_KEY_ENABLED, enabled).apply()
    }

    suspend fun setCustomClientId(clientId: String) {
        val cleaned = clientId.trim()
        appContext.discordDataStore.edit { it[KEY_CLIENT_ID] = cleaned }
        fastPrefs.edit().putString(FAST_KEY_CLIENT_ID, cleaned).apply()
    }

    suspend fun setShowMode(showMode: Boolean) {
        appContext.discordDataStore.edit { it[KEY_SHOW_MODE] = showMode }
    }

    suspend fun setShowTimestamp(showTimestamp: Boolean) {
        appContext.discordDataStore.edit { it[KEY_SHOW_TIMESTAMP] = showTimestamp }
    }

    fun isFgsBlockedWarning(): Boolean = fastPrefs.getBoolean(FAST_KEY_FGS_BLOCKED, false)

    fun setFgsBlockedWarning(blocked: Boolean) {
        fastPrefs.edit().putBoolean(FAST_KEY_FGS_BLOCKED, blocked).apply()
    }

    fun recordLastGameSession(
        packageName: String,
        gameName: String,
        mode: String,
        durationSeconds: Long,
    ) {
        if (packageName.isBlank() || gameName.isBlank()) return
        val session =
            DiscordLastSession(
                packageName = packageName,
                gameName = gameName,
                mode = mode,
                durationSeconds = durationSeconds.coerceAtLeast(0L),
            )
        _lastSession.value = session
        fastPrefs
            .edit()
            .putString(FAST_KEY_LAST_PKG, session.packageName)
            .putString(FAST_KEY_LAST_NAME, session.gameName)
            .putString(FAST_KEY_LAST_MODE, session.mode)
            .putLong(FAST_KEY_LAST_DURATION_SEC, session.durationSeconds)
            .apply()
    }

    private fun readLastGameSession(): DiscordLastSession? {
        val pkg = fastPrefs.getString(FAST_KEY_LAST_PKG, "").orEmpty()
        val name = fastPrefs.getString(FAST_KEY_LAST_NAME, "").orEmpty()
        if (pkg.isBlank() || name.isBlank()) return null
        val mode = fastPrefs.getString(FAST_KEY_LAST_MODE, "Performance").orEmpty().ifBlank { "Performance" }
        val dur = fastPrefs.getLong(FAST_KEY_LAST_DURATION_SEC, 0L).coerceAtLeast(0L)
        return DiscordLastSession(pkg, name, mode, dur)
    }

    fun shouldTriggerService(): Boolean {
        val enabled = fastPrefs.getBoolean(FAST_KEY_ENABLED, false)
        val signedIn = fastPrefs.getBoolean(FAST_KEY_SIGNED_IN, false)
        val clientId = fastPrefs.getString(FAST_KEY_CLIENT_ID, "").orEmpty().ifBlank { bundledClientId }
        return enabled && signedIn && clientId.isNotBlank()
    }

    suspend fun startOAuthAuthorizeUrl(): String? {
        val clientId = currentClientId()
        if (clientId.isBlank()) {
            _loginState.value = DiscordLoginState.Failed("Enter a Discord Application Client ID first.")
            return null
        }
        val state = DiscordOAuthHelper.generateStateToken()
        val verifier = DiscordOAuthHelper.generateCodeVerifier()
        appContext.discordDataStore.edit {
            it[KEY_LOGIN_STATE] = "${System.currentTimeMillis()}|$state"
            it[KEY_LOGIN_VERIFIER] = verifier
        }
        _loginState.value = DiscordLoginState.InBrowser
        return DiscordOAuthHelper.buildAuthorizeUrl(
            clientId = clientId,
            state = state,
            codeChallenge = DiscordOAuthHelper.computeCodeChallenge(verifier),
        )
    }

    fun handleRedirect(uri: Uri) {
        scope.launch { finishOAuth(uri) }
    }

    fun dismissLoginError() {
        if (_loginState.value is DiscordLoginState.Failed) {
            _loginState.value = DiscordLoginState.Idle
        }
    }

    fun cancelBrowserWaitIfPending() {
        if (_loginState.value == DiscordLoginState.InBrowser) {
            // Reset only the button spinner; keep pending PKCE state for OAUTH_STATE_TTL_MS so
            // switching to a 2FA or browser task and returning does not break the redirect.
            _loginState.value = DiscordLoginState.Idle
        }
    }

    fun failBrowserLaunch(message: String) {
        _loginState.value = DiscordLoginState.Failed(message)
        scope.launch {
            appContext.discordDataStore.edit {
                it.remove(KEY_LOGIN_STATE)
                it.remove(KEY_LOGIN_VERIFIER)
            }
        }
    }

    suspend fun accessToken(): String? {
        val stored = appContext.discordDataStore.data.first()
        val token = stored[KEY_ACCESS_TOKEN] ?: return null
        val expiresAt = stored[KEY_EXPIRES_AT] ?: 0L
        if (expiresAt == 0L || System.currentTimeMillis() < expiresAt - RENEW_EARLY_MS) {
            return token
        }
        return renewToken(token)
    }

    suspend fun renewToken(rejectedToken: String): String? =
        refreshMutex.withLock {
            val stored = appContext.discordDataStore.data.first()
            val current = stored[KEY_ACCESS_TOKEN] ?: return@withLock null
            if (current != rejectedToken) return@withLock current
            val refreshToken =
                stored[KEY_REFRESH_TOKEN] ?: run {
                    clearAuthTokens()
                    return@withLock null
                }
            val clientId = resolveClientId(stored)
            if (clientId.isBlank()) {
                clearAuthTokens()
                return@withLock null
            }

            val response =
                runCatching {
                    postForm(
                        path = "/oauth2/token",
                        params =
                            mapOf(
                                "client_id" to clientId,
                                "grant_type" to "refresh_token",
                                "refresh_token" to refreshToken,
                            ),
                    )
                }.getOrElse {
                    // Transient offline failure keeps current token without clearing session.
                    return@withLock current
                }

            when {
                response.first in 200..299 -> saveTokenResponse(response.second)
                response.first in 400..401 -> {
                    clearAuthTokens()
                    null
                }
                else -> current
            }
        }

    suspend fun signOut() {
        val stored = appContext.discordDataStore.data.first()
        val clientId = resolveClientId(stored)
        val access = stored[KEY_ACCESS_TOKEN]
        val refresh = stored[KEY_REFRESH_TOKEN]
        clearAuthTokens()
        if (clientId.isBlank()) return
        if (refresh != null) {
            try {
                postForm(
                    "/oauth2/token/revoke",
                    mapOf("client_id" to clientId, "token" to refresh, "token_type_hint" to "refresh_token"),
                )
            } catch (_: Throwable) {
            }
        }
        if (access != null) {
            try {
                postForm(
                    "/oauth2/token/revoke",
                    mapOf("client_id" to clientId, "token" to access, "token_type_hint" to "access_token"),
                )
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun finishOAuth(redirectUri: Uri) {
        val stored = appContext.discordDataStore.data.first()
        val (createdAt, expectedState) = parsePendingState(stored[KEY_LOGIN_STATE])
        val verifier = stored[KEY_LOGIN_VERIFIER]
        val givenState = redirectUri.getQueryParameter("state")
        val expired = createdAt > 0L && System.currentTimeMillis() - createdAt > OAUTH_STATE_TTL_MS

        appContext.discordDataStore.edit {
            it.remove(KEY_LOGIN_STATE)
            it.remove(KEY_LOGIN_VERIFIER)
        }

        val stateMatch =
            expectedState != null &&
                verifier != null &&
                !expired &&
                givenState != null &&
                MessageDigest.isEqual(
                    expectedState.toByteArray(StandardCharsets.UTF_8),
                    givenState.toByteArray(StandardCharsets.UTF_8),
                )
        if (!stateMatch) {
            android.util.Log.w(
                "DiscordAuth",
                "OAuth state mismatch: expected=${expectedState != null} verifier=${verifier != null} expired=$expired given=${givenState != null}",
            )
            _loginState.value = DiscordLoginState.Failed("Sign-in session expired or mismatched. Try again.")
            return
        }

        val code = redirectUri.getQueryParameter("code")
        if (code.isNullOrBlank()) {
            val err = redirectUri.getQueryParameter("error")
            val desc = redirectUri.getQueryParameter("error_description")
            val msg =
                when {
                    err == "access_denied" -> "Discord authorization was canceled."
                    !err.isNullOrBlank() && !desc.isNullOrBlank() -> "Discord error ($err): $desc"
                    !err.isNullOrBlank() -> "Discord error: $err"
                    else -> "Discord callback missing authorization code."
                }
            android.util.Log.w("DiscordAuth", "OAuth callback missing code: err=$err desc=$desc")
            _loginState.value = DiscordLoginState.Failed(msg)
            return
        }

        val clientId = resolveClientId(stored)
        if (clientId.isBlank()) {
            _loginState.value = DiscordLoginState.Failed("Discord Client ID is missing.")
            return
        }

        _loginState.value = DiscordLoginState.Finishing
        try {
            val (statusCode, body) =
                postForm(
                    path = "/oauth2/token",
                    params =
                        mapOf(
                            "client_id" to clientId,
                            "grant_type" to "authorization_code",
                            "code" to code,
                            "redirect_uri" to DiscordOAuthHelper.REDIRECT_URI,
                            "code_verifier" to verifier,
                        ),
                )
            if (statusCode !in 200..299) {
                android.util.Log.w("DiscordAuth", "Token exchange failed: http=$statusCode body=$body")
                _loginState.value = DiscordLoginState.Failed("Token exchange failed (HTTP $statusCode).")
                return
            }
            val token = saveTokenResponse(body)
            val profile = fetchUserProfile(token)
            if (profile != null) {
                appContext.discordDataStore.edit { it[KEY_PROFILE_JSON] = profile.toJsonString() }
            }
            _loginState.value = DiscordLoginState.Idle
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            _loginState.value = DiscordLoginState.Failed(t.message ?: "Unable to connect to Discord.")
        }
    }

    private suspend fun saveTokenResponse(body: String): String {
        val obj = JSONObject(body)
        val access = obj.optString("access_token", "")
        check(access.isNotBlank()) { "Discord response missing access_token" }
        val refresh = obj.optString("refresh_token", "").takeIf { it.isNotBlank() && it != "null" }
        val expiresIn = obj.optLong("expires_in", 0L)
        val expiresAt = if (expiresIn > 0L) System.currentTimeMillis() + expiresIn * 1000L else 0L

        appContext.discordDataStore.edit {
            it[KEY_ACCESS_TOKEN] = access
            if (refresh != null) it[KEY_REFRESH_TOKEN] = refresh
            it[KEY_EXPIRES_AT] = expiresAt
        }
        fastPrefs.edit().putBoolean(FAST_KEY_SIGNED_IN, true).apply()
        return access
    }

    private suspend fun clearAuthTokens() {
        appContext.discordDataStore.edit {
            it.remove(KEY_ACCESS_TOKEN)
            it.remove(KEY_REFRESH_TOKEN)
            it.remove(KEY_EXPIRES_AT)
            it.remove(KEY_PROFILE_JSON)
        }
        fastPrefs.edit().putBoolean(FAST_KEY_SIGNED_IN, false).apply()
    }

    private fun syncFastPrefs(
        enabled: Boolean,
        signedIn: Boolean,
        clientId: String,
    ) {
        fastPrefs
            .edit()
            .putBoolean(FAST_KEY_ENABLED, enabled)
            .putBoolean(FAST_KEY_SIGNED_IN, signedIn)
            .putString(FAST_KEY_CLIENT_ID, clientId)
            .apply()
    }

    private suspend fun postForm(
        path: String,
        params: Map<String, String>,
    ): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            val encoded =
                params.entries.joinToString("&") { (k, v) ->
                    "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
                }
            val conn =
                (URL("$API_BASE$path").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    setRequestProperty("Accept", "application/json")
                }
            try {
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { writer ->
                    writer.write(encoded)
                    writer.flush()
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                code to body
            } finally {
                conn.disconnect()
            }
        }

    suspend fun refreshProfileIfNeeded() {
        val stored = appContext.discordDataStore.data.first()
        val existing = DiscordUserProfile.fromJsonString(stored[KEY_PROFILE_JSON])
        if (existing != null && (existing.bannerHash != null || existing.accentColor != null)) return
        val token = accessToken() ?: return
        val updated = fetchUserProfile(token) ?: return
        appContext.discordDataStore.edit { it[KEY_PROFILE_JSON] = updated.toJsonString() }
    }

    private suspend fun fetchUserProfile(accessToken: String): DiscordUserProfile? =
        withContext(Dispatchers.IO) {
            val conn =
                (URL("$API_BASE/users/@me").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    setRequestProperty("Authorization", "Bearer $accessToken")
                    setRequestProperty("Accept", "application/json")
                }
            try {
                if (conn.responseCode !in 200..299) return@withContext null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                DiscordUserProfile.fromJsonString(body)
            } finally {
                conn.disconnect()
            }
        }

    private fun parsePendingState(raw: String?): Pair<Long, String?> {
        if (raw.isNullOrBlank()) return 0L to null
        val sep = raw.indexOf('|')
        if (sep <= 0) return 0L to raw
        val ts = raw.substring(0, sep).toLongOrNull() ?: return 0L to raw
        val token = raw.substring(sep + 1).takeIf { it.isNotEmpty() } ?: return 0L to null
        return ts to token
    }

    companion object {
        private const val API_BASE = "https://discord.com/api/v10"
        private const val RENEW_EARLY_MS = 10 * 60_000L
        private const val OAUTH_STATE_TTL_MS = 15 * 60_000L

        private const val FAST_PREFS_NAME = "auriya_discord_fast"
        private const val FAST_KEY_ENABLED = "enabled"
        private const val FAST_KEY_SIGNED_IN = "signed_in"
        private const val FAST_KEY_CLIENT_ID = "client_id"
        private const val FAST_KEY_FGS_BLOCKED = "fgs_blocked"
        private const val FAST_KEY_LAST_PKG = "last_game_pkg"
        private const val FAST_KEY_LAST_NAME = "last_game_name"
        private const val FAST_KEY_LAST_MODE = "last_game_mode"
        private const val FAST_KEY_LAST_DURATION_SEC = "last_game_duration_sec"

        private val KEY_ENABLED = booleanPreferencesKey("rpc_enabled")
        private val KEY_CLIENT_ID = stringPreferencesKey("rpc_client_id")
        private val KEY_SHOW_MODE = booleanPreferencesKey("rpc_show_mode")
        private val KEY_SHOW_TIMESTAMP = booleanPreferencesKey("rpc_show_timestamp")
        private val KEY_ACCESS_TOKEN = stringPreferencesKey("oauth_access_token")
        private val KEY_REFRESH_TOKEN = stringPreferencesKey("oauth_refresh_token")
        private val KEY_EXPIRES_AT = longPreferencesKey("oauth_expires_at")
        private val KEY_PROFILE_JSON = stringPreferencesKey("oauth_profile_json")
        private val KEY_LOGIN_STATE = stringPreferencesKey("oauth_login_state")
        private val KEY_LOGIN_VERIFIER = stringPreferencesKey("oauth_login_verifier")

        @Volatile
        private var instance: DiscordAuthManager? = null

        fun getInstance(context: Context): DiscordAuthManager =
            instance ?: synchronized(this) {
                instance ?: DiscordAuthManager(context).also { instance = it }
            }
    }
}
