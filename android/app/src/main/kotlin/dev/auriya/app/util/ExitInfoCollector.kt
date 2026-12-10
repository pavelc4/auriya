package dev.auriya.app.util

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import dev.auriya.app.data.UiDropboxStore

/**
 * Pure policy helpers and collector for Android 11+ (API 30+, unconditional on minSdk 33)
 * [ApplicationExitInfo] diagnostics covering ANRs, native crashes, and LMK kills.
 */
object ExitInfoCollector {
    private const val PREFS_NAME = "auriya_ui_diag"
    private const val KEY_LAST_EXIT_TS = "last_exit_timestamp"
    private const val MAX_TRACE_BYTES = 32 * 1024

    fun collectSinceLastRun(context: Context) {
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val lastSeenTs = prefs.getLong(KEY_LAST_EXIT_TS, 0L)
        val history = runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, 8) }.getOrNull() ?: return

        var newestTs = lastSeenTs
        val store = UiDropboxStore.forApp(context)

        history
            .filter { it.timestamp > lastSeenTs && shouldRecordExitReason(it.reason) }
            .sortedBy { it.timestamp }
            .forEach { info ->
                val reasonName = reasonLabel(info.reason)
                val traceText =
                    runCatching {
                        info.traceInputStream?.use { stream ->
                            val buf = stream.readNBytes(MAX_TRACE_BYTES)
                            buf.toString(Charsets.UTF_8)
                        }
                    }.getOrNull().orEmpty()

                val body =
                    buildString {
                        appendLine("Tag: APP_EXIT_$reasonName")
                        appendLine("TimestampMs: ${info.timestamp}")
                        appendLine("Reason: $reasonName (${info.reason})")
                        appendLine("Status: ${info.status}")
                        appendLine("Importance: ${info.importance}")
                        appendLine("PssKb: ${info.pss} RssKb: ${info.rss}")
                        info.description?.let { appendLine("Description: $it") }
                        if (traceText.isNotBlank()) {
                            appendLine("\n-- System Trace Excerpt --")
                            appendLine(traceText)
                        }
                    }

                store.emit(
                    tag = "APP_EXIT_$reasonName",
                    body = body,
                    nowMs = info.timestamp,
                )
                if (info.timestamp > newestTs) {
                    newestTs = info.timestamp
                }
            }

        if (newestTs > lastSeenTs) {
            prefs.edit().putLong(KEY_LAST_EXIT_TS, newestTs).apply()
        }
    }

    internal fun shouldRecordExitReason(reason: Int): Boolean =
        when (reason) {
            ApplicationExitInfo.REASON_ANR,
            ApplicationExitInfo.REASON_CRASH,
            ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_LOW_MEMORY,
            ApplicationExitInfo.REASON_SIGNALED,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
            -> true
            else -> false
        }

    internal fun reasonLabel(reason: Int): String =
        when (reason) {
            ApplicationExitInfo.REASON_ANR -> "ANR"
            ApplicationExitInfo.REASON_CRASH -> "CRASH"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
            ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INIT_FAILURE"
            else -> "OTHER_$reason"
        }
}

/**
 * Pure comparator detecting APK vs daemon binary or IPC protocol mismatches.
 */
object VersionSkewChecker {
    const val EXPECTED_PROTOCOL_VERSION = 1

    fun readAppVersion(context: Context): String =
        runCatching {
            context.packageManager
                .getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0),
                ).versionName
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: ""

    fun normalizeVersion(raw: String): String =
        raw
            .trim()
            .substringBefore(" (")
            .trim()
            .removePrefix("v")
            .removeSuffix("-debug")

    fun detectSkew(
        appVersion: String,
        daemonVersion: String,
        protocolVersion: Int,
    ): String? {
        val normApp = normalizeVersion(appVersion)
        val normDaemon = normalizeVersion(daemonVersion)
        val versionMismatch =
            normApp.isNotEmpty() && normDaemon.isNotEmpty() && normApp != normDaemon
        val protoMismatch = protocolVersion != EXPECTED_PROTOCOL_VERSION
        return when {
            versionMismatch && protoMismatch ->
                "App=$normApp vs Daemon=$normDaemon (protocol=$protocolVersion expected=$EXPECTED_PROTOCOL_VERSION)"
            protoMismatch ->
                "Protocol mismatch: daemon=$protocolVersion expected=$EXPECTED_PROTOCOL_VERSION"
            versionMismatch ->
                "App=$normApp vs Daemon=$normDaemon (reboot or reflash module if mismatched)"
            else -> null
        }
    }
}
