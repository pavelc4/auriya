package dev.auriya.app.discord

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves game icons from Google Play and registers them with Discord's external-assets proxy.
 */
internal object DiscordAssetResolver {
    private const val TAG = "DiscordAsset"
    private const val PLAY_STORE_URL = "https://play.google.com/store/apps/details?id="
    private const val DISCORD_API_V9 = "https://discord.com/api/v9"
    private const val MISS_TTL_MS = 10 * 60_000L
    private const val MAX_CACHE_ENTRIES = 48

    private data class CacheEntry(
        val assetPath: String?,
        val recordedAtMs: Long,
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    fun getCachedAsset(
        clientId: String,
        packageName: String,
    ): String? {
        if (clientId.isBlank() || packageName.isBlank()) return null
        val entry = cache[cacheKey(clientId, packageName)] ?: return null
        if (entry.assetPath != null) return entry.assetPath
        if (System.currentTimeMillis() - entry.recordedAtMs > MISS_TTL_MS) {
            cache.remove(cacheKey(clientId, packageName))
        }
        return null
    }

    suspend fun resolveGameAsset(
        packageName: String,
        clientId: String,
        accessToken: String,
    ): String? =
        withContext(Dispatchers.IO) {
            if (packageName.isBlank() || clientId.isBlank() || accessToken.isBlank()) {
                return@withContext null
            }
            val key = cacheKey(clientId, packageName)
            val existing = cache[key]
            if (existing != null) {
                if (existing.assetPath != null) return@withContext existing.assetPath
                if (System.currentTimeMillis() - existing.recordedAtMs <= MISS_TTL_MS) {
                    return@withContext null
                }
            }

            val iconUrl = fetchPlayStoreIconUrl(packageName)
            if (iconUrl == null) {
                recordCache(key, assetPath = null)
                return@withContext null
            }

            val mpPath = registerExternalAsset(clientId, accessToken, iconUrl)
            recordCache(key, assetPath = mpPath)
            mpPath
        }

    private fun recordCache(
        key: String,
        assetPath: String?,
    ) {
        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.clear()
        }
        cache[key] = CacheEntry(assetPath = assetPath, recordedAtMs = System.currentTimeMillis())
    }

    private fun cacheKey(
        clientId: String,
        packageName: String,
    ): String = "$clientId|$packageName"

    private fun fetchPlayStoreIconUrl(packageName: String): String? =
        runCatching {
            val encoded = URLEncoder.encode(packageName, StandardCharsets.UTF_8.name())
            val conn = URL("$PLAY_STORE_URL$encoded&hl=en").openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "GET"
                conn.connectTimeout = 4_000
                conn.readTimeout = 5_000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
                val code = conn.responseCode
                if (code !in 200..299) {
                    Log.w(TAG, "Play Store lookup failed for $packageName: HTTP $code")
                    return@runCatching null
                }
                val html = conn.inputStream.bufferedReader().use { it.readText() }
                DiscordProtocolCodec.parsePlayStoreOgImage(html)
            } finally {
                conn.disconnect()
            }
        }.onFailure { t ->
            Log.w(TAG, "Play Store lookup error for $packageName: ${t.message}")
        }.getOrNull()

    private fun registerExternalAsset(
        clientId: String,
        accessToken: String,
        imageUrl: String,
    ): String? =
        runCatching {
            val payload = DiscordProtocolCodec.buildExternalAssetsRequest(imageUrl)
            val conn = URL("$DISCORD_API_V9/applications/$clientId/external-assets").openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 4_000
                conn.readTimeout = 5_000
                conn.doOutput = true
                conn.setRequestProperty("Authorization", "Bearer $accessToken")
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(payload.toByteArray(StandardCharsets.UTF_8)) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    Log.w(TAG, "external-assets rejected: HTTP $code body=$body")
                    return@runCatching null
                }
                val mp = DiscordProtocolCodec.parseExternalAssetPath(body)
                Log.d(TAG, "Registered external asset for client=$clientId -> $mp")
                mp
            } finally {
                conn.disconnect()
            }
        }.onFailure { t ->
            Log.w(TAG, "external-assets request error: ${t.message}")
        }.getOrNull()
}
