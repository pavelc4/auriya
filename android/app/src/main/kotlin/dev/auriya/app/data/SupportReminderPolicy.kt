package dev.auriya.app.data

const val MIN_LAUNCHES_BEFORE_FIRST_PROMPT = 6
const val MIN_INSTALL_AGE_MS = 4L * 24 * 60 * 60 * 1000L
const val SNOOZE_COOLDOWN_MS = 21L * 24 * 60 * 60 * 1000L
const val SUPPORT_SETTLE_DELAY_MS = 800L

data class SupportReminderSnapshot(
    val isSetupCompleted: Boolean,
    val firstLaunchEpochMs: Long,
    val launchCount: Int,
    val lastShownEpochMs: Long,
    val dismissedForever: Boolean,
)

fun shouldShowSupportReminder(
    snapshot: SupportReminderSnapshot,
    nowEpochMs: Long,
    isHomeIdle: Boolean,
): Boolean {
    if (!snapshot.isSetupCompleted) return false
    if (snapshot.dismissedForever) return false
    if (!isHomeIdle) return false
    if (snapshot.firstLaunchEpochMs <= 0L) return false
    if (snapshot.launchCount < MIN_LAUNCHES_BEFORE_FIRST_PROMPT) return false
    if ((nowEpochMs - snapshot.firstLaunchEpochMs) < MIN_INSTALL_AGE_MS) return false
    if (snapshot.lastShownEpochMs > 0L && (nowEpochMs - snapshot.lastShownEpochMs) < SNOOZE_COOLDOWN_MS) {
        return false
    }
    return true
}
