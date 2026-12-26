package dev.mercury.launcher.core.notifications

import dev.mercury.launcher.domain.model.NotificationItem
import dev.mercury.launcher.domain.model.NotificationPriority

data class NotificationTriageRules(
    val digestIntervalMinutes: Int = 360,
    val whitelistMode: Boolean = false,
    val whitelistedPackages: Set<String> = emptySet(),
    val mutedPackages: Set<String> = emptySet(),
    val showMinimalBadgesOnly: Boolean = false,
) {
    init {
        require(digestIntervalMinutes in 15..1440) { "digestIntervalMinutes must be in 15..1440" }
    }
}

data class TriageSnapshot(
    val inlineNotifications: List<NotificationItem>,
    val pendingDigest: List<NotificationItem>,
    val badgeCountsByPackage: Map<String, Int>,
    val nextDigestEpochMs: Long,
)

enum class TriageBucket {
    INLINE,
    DIGEST,
    SUPPRESSED,
}

/** Pure policy classifier shared by posting and rule-change re-triage. */
object NotificationTriageClassifier {
    fun classify(item: NotificationItem, rules: NotificationTriageRules): TriageBucket {
        if (item.packageName in rules.mutedPackages) return TriageBucket.SUPPRESSED
        if (item.isOngoing) return TriageBucket.SUPPRESSED

        val isUrgent = item.priority == NotificationPriority.HIGH || item.priority == NotificationPriority.URGENT
        val isWhitelisted = item.packageName in rules.whitelistedPackages
        val surfaceInline = if (rules.whitelistMode) {
            isWhitelisted || isUrgent
        } else {
            isUrgent || isWhitelisted || item.priority == NotificationPriority.DEFAULT
        }
        return if (surfaceInline) TriageBucket.INLINE else TriageBucket.DIGEST
    }
}

class NotificationTriageEngine(
    private var rules: NotificationTriageRules = NotificationTriageRules(),
    initialEpochMs: Long = 0L,
) {
    private val inlineMap = LinkedHashMap<String, NotificationItem>()
    private val digestMap = LinkedHashMap<String, NotificationItem>()
    private var nextDigestEpochMs: Long = initialEpochMs + rules.digestIntervalMinutes * 60_000L

    fun updateRules(newRules: NotificationTriageRules, nowEpochMs: Long) {
        if (newRules == rules) return
        rules = newRules
        nextDigestEpochMs = nowEpochMs + rules.digestIntervalMinutes * 60_000L
        retriageActiveNotifications()
    }

    /** Reclassifies all currently active items after a rule change. */
    fun retriageActiveNotifications() {
        val active = (inlineMap.values + digestMap.values).distinctBy { it.id }
        inlineMap.clear()
        digestMap.clear()
        active.forEach(::onNotificationPosted)
    }

    fun onNotificationPosted(item: NotificationItem) {
        when (NotificationTriageClassifier.classify(item, rules)) {
            TriageBucket.SUPPRESSED -> {
                inlineMap.remove(item.id)
                digestMap.remove(item.id)
            }
            TriageBucket.INLINE -> {
                digestMap.remove(item.id)
                inlineMap[item.id] = item
            }
            TriageBucket.DIGEST -> {
                inlineMap.remove(item.id)
                digestMap[item.id] = item
            }
        }
    }

    fun onNotificationRemoved(notificationId: String) {
        inlineMap.remove(notificationId)
        digestMap.remove(notificationId)
    }

    fun flushDueDigest(nowEpochMs: Long): List<NotificationItem> {
        if (nowEpochMs < nextDigestEpochMs) return emptyList()
        val flushed = digestMap.values
            .filterNot { it.isSensitiveRedacted }
            .sortedByDescending { it.timestampEpochMs }
        digestMap.clear()
        nextDigestEpochMs = nowEpochMs + rules.digestIntervalMinutes * 60_000L
        return flushed
    }

    fun onLockdown() {
        inlineMap.clear()
        digestMap.clear()
    }

    fun snapshot(): TriageSnapshot {
        val inline = inlineMap.values.sortedByDescending { it.timestampEpochMs }
        val digest = digestMap.values.sortedByDescending { it.timestampEpochMs }
        val badges = (inline + digest).groupingBy { it.packageName }.eachCount()
        return TriageSnapshot(
            inlineNotifications = inline,
            pendingDigest = digest,
            badgeCountsByPackage = badges,
            nextDigestEpochMs = nextDigestEpochMs,
        )
    }
}
