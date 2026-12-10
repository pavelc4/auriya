package dev.auriya.app.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * Local forensic snapshot store for Manager UI stalls, Android ApplicationExitInfo
 * records, and daemon/app version skew warnings.
 */
class UiDropboxStore(
    private val dir: File,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val cooldowns = ConcurrentHashMap<String, Long>()
    private val writeLock = Any()

    fun emit(
        tag: String,
        body: String,
        cooldownKey: String? = null,
        cooldownMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis(),
    ): File? {
        if (cooldownKey != null && cooldownMs > 0L) {
            val prev = cooldowns[cooldownKey]
            if (prev != null && (nowMs - prev) < cooldownMs) {
                return null
            }
            if (cooldowns.size >= 64) {
                cooldowns.clear()
            }
            cooldowns[cooldownKey] = nowMs
        }

        synchronized(writeLock) {
            if (!dir.exists() && !dir.mkdirs()) {
                return null
            }
            val stamp =
                SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
                    .apply { timeZone = TimeZone.getTimeZone("UTC") }
                    .format(Date(nowMs))
            val safeTag = tag.replace(Regex("[^A-Za-z0-9_]+"), "_")
            val file = File(dir, "${stamp}_$safeTag.txt")
            try {
                file.writeText(body, Charsets.UTF_8)
            } catch (_: Throwable) {
                return null
            }
            enforceRetentionLocked()
            return file
        }
    }

    fun listRecent(): List<File> {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") } ?: return emptyList()
        return files.sortedByDescending { it.name }
    }

    private fun enforceRetentionLocked() {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") } ?: return
        if (files.size <= maxEntries) return
        val sorted = files.sortedBy { it.name }
        val toDelete = files.size - maxEntries
        for (i in 0 until toDelete) {
            sorted[i].delete()
        }
    }

    companion object {
        const val DIR_NAME = "ui_dropbox"
        const val DEFAULT_MAX_ENTRIES = 10

        @Volatile
        private var appInstance: UiDropboxStore? = null

        fun defaultDir(context: Context): File = File(context.applicationContext.filesDir, DIR_NAME)

        fun forApp(context: Context): UiDropboxStore =
            appInstance ?: synchronized(this) {
                appInstance ?: UiDropboxStore(defaultDir(context)).also { appInstance = it }
            }
    }
}
