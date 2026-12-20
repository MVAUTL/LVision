package fr.ivision.v3

import android.app.*
import android.media.AudioManager
import android.os.SystemClock
import com.macedonga.visor.kit.Visor
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager

class Alerts : NotificationListenerService() {
    internal data class Ring(val key: String, val caller: String, val yes: PendingIntent?, val no: PendingIntent?)
    companion object {
        internal var ring: Ring? = null
        internal val pending = NotificationQueue()
        private var listener:Alerts? = null
        fun pauseBackground() { listener?.reader?.cancel() }
        fun resumeBackground() { listener?.drain() }
        internal var ready = false
        fun reset() { ring = null; pending.clear() }
    }
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main)
    private var reader:Job?=null
    override fun onListenerConnected() { listener=this; ready=true }
    override fun onListenerDisconnected() {
        reader?.cancel()
        if(listener===this) { listener=null; ready=false; reset() }
    }
    override fun onDestroy() {
        onListenerDisconnected()
        scope.cancel()
        super.onDestroy()
    }
    private fun drain() {
        if(ButtonReceiver.visible || reader?.isActive==true || !pending.hasPending()) return
        val prefs=getSharedPreferences("v3",MODE_PRIVATE)
        fun allowed() = !ButtonReceiver.visible && prefs.getBoolean("important",true) &&
            prefs.getBoolean("backgroundAlerts",true) && ring==null && RingReceiver.direct==null &&
            getSystemService(AudioManager::class.java).mode==AudioManager.MODE_NORMAL &&
            getSystemService(NotificationManager::class.java).currentInterruptionFilter==NotificationManager.INTERRUPTION_FILTER_ALL &&
            RingReceiver.routed(this)
        reader=scope.launch {
            var visor:Visor?=null
            var speech:Tts?=null
            var monitor:Job?=null
            try {
                delay(1250)
                if(!allowed()) return@launch
                val device=withTimeout(5000) { Visor.connect(applicationContext) }
                visor=device
                var worn=false
                monitor=launch {
                    device.glasses.status.collect { worn=it.link.id=="connected" && it.worn==true }
                    worn=false
                }
                val readyVoice=CompletableDeferred<Boolean>()
                val tts=Tts(applicationContext){ readyVoice.complete(it) }
                speech=tts
                if(!withTimeout(4000){ readyVoice.await() } || !tts.configure("fr-FR",false,media=true)) return@launch
                withTimeout(4000) { while(!worn) delay(100) }
                while(allowed() && worn && pending.hasPending()) {
                    val text=pending.poll(SystemClock.elapsedRealtime())
                    if(text==null) { delay(150);continue }
                    tts.speak(text)
                    delay(400)
                    while(tts.isSpeaking && allowed() && worn) delay(100)
                    if(!allowed() || !worn) break
                }
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { /* Ne jamais basculer une notification privée sur le haut-parleur. */ }
            finally {
                monitor?.cancel()
                speech?.shutdown()
                visor?.close()
            }
        }
    }
    override fun onNotificationRemoved(s: StatusBarNotification) {
        pending.remove(s.key)
        if (ring?.key == s.key) ring = null
    }
    override fun onNotificationPosted(s: StatusBarNotification, ranks: RankingMap) {
        if (!ButtonReceiver.visible && !getSharedPreferences("v3",MODE_PRIVATE).getBoolean("backgroundAlerts",true) && s.notification.category!=Notification.CATEGORY_CALL) return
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
        if (n.category == Notification.CATEGORY_CALL && prefs.getBoolean("calls",true) &&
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
        else {
            pending.offer(s.key,notice,SystemClock.elapsedRealtime())
            drain()
        }
    }
}
