package com.opendroid.ai.actions

import android.content.Context
import android.util.Log
import com.opendroid.ai.actions.base.Action
import com.opendroid.ai.actions.base.ActionResult
import com.opendroid.ai.core.memory.NotificationHistoryCleaner
import com.opendroid.ai.data.db.dao.NotificationDao
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Action handlers for notification-related commands:
 * - READ_NOTIFICATIONS: Query and display recent notifications
 * - DISMISS_NOTIFICATION: Remove saved notification history
 */
@Singleton
class NotificationActions @Inject constructor(
    private val notificationDao: NotificationDao,
    private val notificationHistoryCleaner: NotificationHistoryCleaner
) {

    fun getActions(): List<Action> = listOf(
        ReadNotificationsAction(notificationDao),
        DismissNotificationAction(notificationDao, notificationHistoryCleaner::clearHistory)
    )
}

internal class ReadNotificationsAction(
    private val notificationDao: NotificationDao
) : Action {
    override val name: String = "READ_NOTIFICATIONS"

    override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
        return try {
            val app = params["app"]
            val count = params["count"]?.toIntOrNull() ?: 10

            val notifications = if (!app.isNullOrBlank()) {
                // Map friendly app name to package
                val packageFilter = notificationPackageForApp(app)
                notificationDao.getNotificationsByApp(packageFilter, count)
            } else {
                notificationDao.getRecentNotifications(count)
            }

            if (notifications.isEmpty()) {
                return ActionResult(true, "No notifications found.", null)
            }

            val dateFormat = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault())
            val formatted = notifications.joinToString("\n\n") { notif ->
                val time = dateFormat.format(java.util.Date(notif.timestamp))
                val replied = if (notif.isAutoReplied) "\n  ↳ Auto-replied: ${notif.autoReplyText?.take(50)}" else ""
                "📱 ${notif.appName} • $time\n  From: ${notif.contactName ?: notif.title}\n  ${notif.text.take(120)}$replied"
            }

            // A later step can send this text to someone ($$sN), so it holds the notifications and
            // nothing else. The learned patterns reach the model through MemoryManager instead.
            ActionResult(true, "Here are your recent notifications:\n\n$formatted", null)
        } catch (e: Exception) {
            Log.e("NotificationActions", "Failed to read notifications: ${e.message}")
            ActionResult(false, null, "Couldn't read notifications right now.")
        }
    }
}

/** Maps the app names accepted by notification actions to stored package names. */
internal fun notificationPackageForApp(app: String): String =
    when (val normalized = app.trim().lowercase(Locale.ROOT)) {
        "whatsapp" -> "com.whatsapp"
        "sms", "messages", "messaging" -> "com.google.android.apps.messaging"
        "gmail", "email" -> "com.google.android.gm"
        "instagram" -> "com.instagram.android"
        "telegram" -> "org.telegram.messenger"
        "twitter", "x" -> "com.twitter.android"
        else -> normalized
    }

/**
 * Removes notification history from the app's own Room store. Android's live
 * notification dismissal API needs a listener-side key and additional product
 * semantics; this action deliberately has the narrower, deterministic contract
 * of clearing the records Matrix captured.
 */
internal class DismissNotificationAction(
    private val notificationDao: NotificationDao,
    /** Clears every record and whatever was learned from them; used when no filter is given. */
    private val clearHistory: suspend () -> Int
) : Action {
    override val name: String = "DISMISS_NOTIFICATION"

    override suspend fun execute(params: Map<String, String>, context: Context): ActionResult {
        return try {
            val app = params["app"]?.trim()?.takeIf { it.isNotEmpty() }
            val notificationIdText = params["notificationId"]?.trim()?.takeIf { it.isNotEmpty() }

            if (app != null && notificationIdText != null) {
                return ActionResult(false, error = "Provide either an app or a notification ID, not both.")
            }

            val deleted = when {
                notificationIdText != null -> {
                    val notificationId = notificationIdText.toLongOrNull()
                        ?: return ActionResult(false, error = "Notification ID must be a number.")
                    notificationDao.deleteNotificationById(notificationId)
                }
                app != null -> notificationDao.deleteNotificationsByApp(notificationPackageForApp(app))
                else -> clearHistory()
            }

            if (deleted == 0) {
                ActionResult(true, "No matching notifications found.", null)
            } else {
                val noun = if (deleted == 1) "notification" else "notifications"
                ActionResult(true, "Dismissed $deleted $noun.", null)
            }
        } catch (e: Exception) {
            Log.e("NotificationActions", "Failed to dismiss notifications: ${e.message}")
            ActionResult(false, error = "Couldn't dismiss notifications right now.")
        }
    }
}
