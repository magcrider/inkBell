package com.magicbit.inkbell

import android.app.Notification
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotificationService : NotificationListenerService() {

    companion object {
        @Volatile var instance: NotificationService? = null
    }

    override fun onListenerConnected() {
        instance = this
        refresh()
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) { refresh() }
    override fun onNotificationRemoved(sbn: StatusBarNotification?) { refresh() }

    fun dismiss(key: String) = runCatching { cancelNotification(key) }

    fun dismissAll() {
        NotificationRepository.getAll().forEach { item ->
            runCatching { cancelNotification(item.key) }
        }
    }

    fun refresh() {
        val pm = packageManager
        val ranking = Ranking()
        val list = try {
            activeNotifications?.mapNotNull { sbn ->
                buildItem(sbn, pm, ranking)
            } ?: emptyList()
        } catch (e: Exception) { emptyList() }
        NotificationRepository.update(list)
    }

    private fun buildItem(
        sbn: StatusBarNotification,
        pm: PackageManager,
        ranking: Ranking
    ): NotificationItem? {
        val notif = sbn.notification ?: return null

        // Skip our own foreground service notification — no point showing it in the panel
        // Test notifications (channel "inkbell_test") are allowed through intentionally
        if (sbn.packageName == packageName && notif.channelId == "inkbell") return null

        // Skip group summaries — they duplicate individual notifications (Gmail, WhatsApp, etc.)
        if (notif.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null

        // TODO: Add "Hide ongoing notifications" toggle in Settings
        //  Wire to SharedPreferences("inkbell_prefs", "hide_ongoing", false)
        //  When enabled: if (sbn.isOngoing) return null
        //  Affects: music players, navigation, health trackers, timers

        val extras = notif.extras ?: return null
        val title = extras.getString(Notification.EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: return null
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val appName = try {
            pm.getApplicationLabel(pm.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) { sbn.packageName }

        val silent = try {
            currentRanking?.getRanking(sbn.key, ranking) == true
                && ranking.importance < NotificationManager.IMPORTANCE_DEFAULT
        } catch (e: Exception) { false }

        return NotificationItem(
            key = sbn.key,
            packageName = sbn.packageName,
            appName = appName,
            title = title,
            text = text,
            timestamp = sbn.postTime,
            isSilent = silent,
            contentIntent = notif.contentIntent
        )
    }
}
