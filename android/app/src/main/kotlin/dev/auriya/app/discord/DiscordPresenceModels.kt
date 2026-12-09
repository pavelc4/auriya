package dev.auriya.app.discord

import androidx.compose.runtime.Immutable
import org.json.JSONObject
import kotlin.math.abs

private fun StringBuilder.appendJsonString(value: String): StringBuilder {
    append('"')
    for (ch in value) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(ch)
        }
    }
    return append('"')
}

@Immutable
data class DiscordUserProfile(
    val id: String,
    val username: String,
    val globalName: String?,
    val avatarHash: String?,
    val bannerHash: String? = null,
    val accentColor: Int? = null,
) {
    val displayLabel: String
        get() = globalName?.takeIf { it.isNotBlank() } ?: username

    val avatarUrl: String?
        get() =
            avatarHash?.takeIf { it.isNotBlank() && id.isNotBlank() }?.let { hash ->
                val ext = if (hash.startsWith("a_")) "gif" else "png"
                "https://cdn.discordapp.com/avatars/$id/$hash.$ext?size=128"
            }

    val bannerUrl: String?
        get() =
            bannerHash?.takeIf { it.isNotBlank() && id.isNotBlank() }?.let { hash ->
                val ext = if (hash.startsWith("a_")) "gif" else "png"
                "https://cdn.discordapp.com/banners/$id/$hash.$ext?size=600"
            }

    fun toJsonString(): String =
        buildString {
            append('{')
            append("\"id\":").appendJsonString(id)
            append(",\"username\":").appendJsonString(username)
            if (globalName != null) append(",\"global_name\":").appendJsonString(globalName)
            if (avatarHash != null) append(",\"avatar\":").appendJsonString(avatarHash)
            if (bannerHash != null) append(",\"banner\":").appendJsonString(bannerHash)
            if (accentColor != null) append(",\"accent_color\":").append(accentColor)
            append('}')
        }

    companion object {
        fun fromJsonString(raw: String?): DiscordUserProfile? {
            if (raw.isNullOrBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                val id = obj.optString("id", "")
                val username = obj.optString("username", "")
                if (id.isBlank() || username.isBlank()) return null
                DiscordUserProfile(
                    id = id,
                    username = username,
                    globalName = obj.optString("global_name", "").takeIf { it.isNotBlank() && it != "null" },
                    avatarHash = obj.optString("avatar", "").takeIf { it.isNotBlank() && it != "null" },
                    bannerHash = obj.optString("banner", "").takeIf { it.isNotBlank() && it != "null" },
                    accentColor = if (!obj.isNull("accent_color") && obj.has("accent_color")) obj.optInt("accent_color") else null,
                )
            }.getOrNull()
        }
    }
}

@Immutable
data class DiscordRpcPrefs(
    val enabled: Boolean = false,
    val customClientId: String = "",
    val showMode: Boolean = true,
    val showTimestamp: Boolean = true,
)

@Immutable
data class DiscordLastSession(
    val packageName: String,
    val gameName: String,
    val mode: String,
    val durationSeconds: Long,
)

enum class DiscordConnectionStatus {
    OFF,
    IDLE,
    CONNECTING,
    LIVE,
    OFFLINE_PAUSED,
    AUTH_EXPIRED,
    ERROR,
}

@Immutable
data class DiscordRuntimeStatus(
    val connection: DiscordConnectionStatus = DiscordConnectionStatus.OFF,
    val activePackage: String? = null,
    val activeGameName: String? = null,
    val activeMode: String? = null,
    val startedAtMs: Long? = null,
    val errorDetail: String? = null,
    val fgsBlockedWarning: Boolean = false,
)

@Immutable
data class DiscordActivityPayload(
    val applicationId: String,
    val gameName: String,
    val details: String?,
    val state: String?,
    val startTimestampMs: Long?,
    val largeImage: String? = null,
    val largeText: String? = null,
) {
    fun isEquivalentTo(other: DiscordActivityPayload?): Boolean {
        if (other == null) return false
        val sameTimestamps =
            (startTimestampMs == null && other.startTimestampMs == null) ||
                (
                    startTimestampMs != null &&
                        other.startTimestampMs != null &&
                        abs(startTimestampMs - other.startTimestampMs) < TIME_SLACK_MS
                )
        return applicationId == other.applicationId &&
            gameName == other.gameName &&
            details == other.details &&
            state == other.state &&
            largeImage == other.largeImage &&
            largeText == other.largeText &&
            sameTimestamps
    }

    fun toJsonString(): String =
        buildString {
            append('{')
            append("\"name\":").appendJsonString(gameName)
            append(",\"type\":0")
            append(",\"application_id\":").appendJsonString(applicationId)
            if (details != null) append(",\"details\":").appendJsonString(details)
            if (state != null) append(",\"state\":").appendJsonString(state)
            if (startTimestampMs != null) {
                append(",\"timestamps\":{\"start\":").append(startTimestampMs).append('}')
            }
            if (!largeImage.isNullOrBlank()) {
                append(",\"assets\":{\"large_image\":").appendJsonString(largeImage)
                if (!largeText.isNullOrBlank()) {
                    append(",\"large_text\":").appendJsonString(largeText)
                }
                append('}')
            }
            append('}')
        }

    companion object {
        private const val TIME_SLACK_MS = 2_500L

        fun fromGameSession(
            applicationId: String,
            gameName: String,
            mode: String,
            startedAtMs: Long,
            prefs: DiscordRpcPrefs,
            largeImage: String? = null,
        ): DiscordActivityPayload =
            DiscordActivityPayload(
                applicationId = applicationId,
                gameName = gameName,
                details = if (prefs.showMode) "Auriya: $mode" else null,
                state = if (prefs.showMode) "Optimized via Auriya" else null,
                startTimestampMs = if (prefs.showTimestamp) startedAtMs else null,
                largeImage = largeImage,
                largeText = if (largeImage != null) gameName else null,
            )
    }
}

internal object DiscordProtocolCodec {
    const val SOCIAL_SDK_CAPABILITIES = (1 shl 4) or (1 shl 5) or (1 shl 12) or (1 shl 16)
    private const val BURST_LIMIT = 5
    private const val BURST_WINDOW_MS = 20_000L

    data class GatewayEnvelope(
        val op: Int,
        val sequence: Long?,
        val eventName: String?,
        val heartbeatIntervalMs: Long?,
    )

    /**
     * Extracts top-level Discord Gateway envelope fields without building a full JSON DOM tree.
     */
    fun parseGatewayEnvelope(raw: String): GatewayEnvelope? {
        var op = -1
        var seq: Long? = null
        var eventName: String? = null
        var heartbeatMs: Long? = null

        var i = 0
        val n = raw.length
        var depth = 0
        var inD = false
        var dDepth = -1

        while (i < n) {
            when (val ch = raw[i]) {
                '{' -> {
                    depth++
                    i++
                }
                '}' -> {
                    if (inD && depth == dDepth) {
                        inD = false
                        dDepth = -1
                    }
                    depth--
                    i++
                }
                '[' -> {
                    depth++
                    i++
                }
                ']' -> {
                    depth--
                    i++
                }
                '"' -> {
                    val keyStart = i + 1
                    val keyEnd = findStringEnd(raw, keyStart)
                    if (keyEnd < 0) break
                    var after = keyEnd + 1
                    while (after < n && raw[after].isWhitespace()) after++
                    if (after < n && raw[after] == ':') {
                        after++
                        while (after < n && raw[after].isWhitespace()) after++
                        val key = raw.substring(keyStart, keyEnd)
                        if (depth == 1) {
                            when (key) {
                                "op" -> parseLongAt(raw, after)?.let { (v, next) -> op = v.toInt(); i = next; continue }
                                "s" -> parseLongOrNullAt(raw, after)?.let { (v, next) -> seq = v; i = next; continue }
                                "t" -> parseStringOrNullAt(raw, after)?.let { (v, next) -> eventName = v; i = next; continue }
                                "d" -> if (after < n && raw[after] == '{') {
                                    inD = true
                                    dDepth = depth + 1
                                }
                            }
                        } else if (inD && depth == dDepth && key == "heartbeat_interval") {
                            parseLongAt(raw, after)?.let { (v, next) ->
                                heartbeatMs = v
                                i = next
                                continue
                            }
                        } else if (inD && op == 0 && (eventName != null || depth > dDepth)) {
                            // Fast-skip large dispatch payload objects/arrays once we know event name or enter nested fields.
                            if (after < n && (raw[after] == '{' || raw[after] == '[')) {
                                i = skipComposite(raw, after)
                                continue
                            }
                        }
                    }
                    i = keyEnd + 1
                }
                else -> i++
            }
        }
        return if (op >= 0) GatewayEnvelope(op, seq, eventName, heartbeatMs) else null
    }

    private fun findStringEnd(
        s: String,
        start: Int,
    ): Int {
        var i = start
        val n = s.length
        while (i < n) {
            val c = s[i]
            if (c == '\\') {
                i += 2
            } else if (c == '"') {
                return i
            } else {
                i++
            }
        }
        return -1
    }

    private fun skipComposite(
        s: String,
        start: Int,
    ): Int {
        var i = start
        val n = s.length
        var nested = 0
        while (i < n) {
            when (s[i]) {
                '"' -> {
                    val end = findStringEnd(s, i + 1)
                    i = if (end < 0) n else end + 1
                }
                '{', '[' -> {
                    nested++
                    i++
                }
                '}', ']' -> {
                    nested--
                    i++
                    if (nested == 0) return i
                }
                else -> i++
            }
        }
        return n
    }

    private fun parseLongAt(
        s: String,
        start: Int,
    ): Pair<Long, Int>? {
        var i = start
        val n = s.length
        var neg = false
        if (i < n && s[i] == '-') {
            neg = true
            i++
        }
        val numStart = i
        var acc = 0L
        while (i < n && s[i] in '0'..'9') {
            acc = acc * 10L + (s[i] - '0')
            i++
        }
        if (i == numStart) return null
        return (if (neg) -acc else acc) to i
    }

    private fun parseLongOrNullAt(
        s: String,
        start: Int,
    ): Pair<Long?, Int>? {
        if (s.startsWith("null", start)) return null to (start + 4)
        return parseLongAt(s, start)
    }

    private fun parseStringOrNullAt(
        s: String,
        start: Int,
    ): Pair<String?, Int>? {
        if (s.startsWith("null", start)) return null to (start + 4)
        if (start >= s.length || s[start] != '"') return null
        val end = findStringEnd(s, start + 1)
        if (end < 0) return null
        return s.substring(start + 1, end) to (end + 1)
    }

    fun buildIdentifyFrame(token: String): String =
        buildString {
            append("{\"op\":2,\"d\":{")
            append("\"token\":").appendJsonString("Bearer $token")
            append(",\"capabilities\":").append(SOCIAL_SDK_CAPABILITIES)
            append(",\"intents\":0")
            append(",\"properties\":{\"os\":\"Android\",\"browser\":\"Auriya\",\"device\":\"Android\"}")
            append("}}")
        }

    fun buildPresenceFrame(activity: DiscordActivityPayload?): String =
        buildString {
            append("{\"op\":3,\"d\":{")
            append("\"since\":null,\"activities\":[")
            if (activity != null) append(activity.toJsonString())
            append("],\"status\":\"online\",\"afk\":false}}")
        }

    fun buildHeartbeatFrame(sequence: Long?): String =
        "{\"op\":1,\"d\":${sequence ?: "null"}}"

    fun buildExternalAssetsRequest(imageUrl: String): String =
        buildString {
            append("{\"urls\":[")
            appendJsonString(imageUrl)
            append("]}")
        }

    fun parsePlayStoreOgImage(html: String): String? {
        val patterns =
            listOf(
                Regex("""<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
                Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+property=["']og:image["']""", RegexOption.IGNORE_CASE),
            )
        for (regex in patterns) {
            val url = regex.find(html)?.groupValues?.getOrNull(1)?.trim()?.replace("&amp;", "&")
            if (!url.isNullOrBlank() && url.startsWith("https://")) {
                return url
            }
        }
        return null
    }

    fun parseExternalAssetPath(responseJson: String): String? {
        val match =
            Regex(""""external_asset_path"\s*:\s*"([^"]+)"""")
                .find(responseJson)
                ?.groupValues
                ?.getOrNull(1)
                ?.replace("\\/", "/")
                ?.trim()
                ?: return null
        return when {
            match.isBlank() || match == "null" -> null
            match.startsWith("mp:") -> match
            else -> "mp:$match"
        }
    }

    fun formatDurationSeconds(totalSeconds: Long): String {
        val clamped = totalSeconds.coerceAtLeast(0L)
        val hours = clamped / 3_600L
        val mins = (clamped % 3_600L) / 60L
        val secs = clamped % 60L
        return if (hours > 0L) {
            "%02d:%02d:%02d".format(hours, mins, secs)
        } else {
            "%02d:%02d".format(mins, secs)
        }
    }

    /**
     * Returns whether an update should be sent right now and trims timestamps outside the 20s burst window.
     */
    fun canSendNow(
        recentSendsMs: MutableList<Long>,
        nowMs: Long,
    ): Boolean {
        while (recentSendsMs.isNotEmpty() && nowMs - recentSendsMs.first() > BURST_WINDOW_MS) {
            recentSendsMs.removeAt(0)
        }
        return recentSendsMs.size < BURST_LIMIT
    }
}
