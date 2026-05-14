package com.magicbit.inkbell

data class NotificationItem(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val timestamp: Long,
    val isSilent: Boolean = false,
    val contentIntent: android.app.PendingIntent? = null
)

object NotificationRepository {
    private val items = mutableListOf<NotificationItem>()

    @Volatile var onChange: (() -> Unit)? = null

    @Synchronized fun update(newItems: List<NotificationItem>) {
        items.clear()
        items.addAll(newItems)
        onChange?.invoke()
    }

    @Synchronized fun getAll(): List<NotificationItem> = items.toList()

    fun hasAny(): Boolean = items.isNotEmpty()
}
