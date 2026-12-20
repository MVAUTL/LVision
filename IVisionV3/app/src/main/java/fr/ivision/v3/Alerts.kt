package fr.ivision.v3

import android.app.*
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager

class Alerts : NotificationListenerService() {
    internal data class Ring(val key: String, val caller: String, val yes: PendingIntent?, val no: PendingIntent?)
    companion object {
        internal var ring: Ring? = null
        internal val pending = NotificationQueue()
        internal var ready = false
        fun reset() { ring = null; pending.clear() }
    }
    override fun onListenerConnected() { ready = true }
    override fun onListenerDisconnected() { ready = false; reset() }
    override fun onNotificationRemoved(s: StatusBarNotification) {
        pending.remove(s.key)
        if (ring?.key == s.key) ring = null
    }
    override fun onNotificationPosted(s: StatusBarNotification, ranks: RankingMap) {
        if (!ButtonReceiver.visible) return
        val n = s.notification
        val prefs = getSharedPreferences("v3", MODE_PRIVATE)
        val rank = Ranking()
        if (!ranks.getRanking(s.key,rank) || !rank.matchesInterruptionFilter() ||
            n.flags and Notification.FLAG_GROUP_SUMMARY != 0) {
            onNotificationRemoved(s); return
        }
        val ex = n.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.take(85).orEmpty()
        if (ring?.key == s.key) ring = null
        if (n.category == Notification.CATEGORY_CALL && prefs.getBoolean("calls",false) &&
            s.packageName == getSystemService(TelecomManager::class.java).defaultDialerPackage) {
            if (Build.VERSION.SDK_INT < 34 || ex.getInt(Notification.EXTRA_CALL_TYPE) != Notification.CallStyle.CALL_TYPE_INCOMING) return
            fun action(key: String) = ex.getParcelable(key,PendingIntent::class.java)?.takeIf { it.creatorPackage == s.packageName }
            val name = ex.getParcelable(Notification.EXTRA_CALL_PERSON,Person::class.java)?.name?.toString()?.take(85)
            ring = Ring(s.key,name ?: title,action(Notification.EXTRA_ANSWER_INTENT),action(Notification.EXTRA_DECLINE_INTENT))
            return
        }
        if (!prefs.getBoolean("important",true) || s.packageName == packageName ||
            s.packageName == "com.beeper.android" || s.isOngoing || n.visibility == Notification.VISIBILITY_SECRET) {
            pending.remove(s.key)
            return
        }
        val body = ex.getCharSequence(Notification.EXTRA_BIG_TEXT)?.takeIf { it.isNotBlank() }
            ?: ex.getCharSequence(Notification.EXTRA_TEXT)
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(s.packageName,0)).toString() }
            .getOrDefault("Notification")
        val category = n.category ?: if(rank.isConversation) Notification.CATEGORY_MESSAGE else null
        val notice = SmartNotifications.classify(category,rank.importance,
            rank.channel?.isImportantConversation == true,label,title,body?.toString()?.take(2000).orEmpty())
        if (notice == null) pending.remove(s.key)
        else pending.offer(s.key,notice,android.os.SystemClock.elapsedRealtime())
    }
}
