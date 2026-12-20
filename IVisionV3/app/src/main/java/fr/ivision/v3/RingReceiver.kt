package fr.ivision.v3

import android.content.*
import android.media.*
import android.telephony.TelephonyManager
import kotlinx.coroutines.*

class RingReceiver : BroadcastReceiver() {
    companion object {
        private var job: Job? = null
        internal var direct: Alerts.Ring? = null
            private set
        private var ringing = false
        internal var announced = false
        fun routed(c: Context): Boolean = runCatching {
            val attr = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
            val out = c.getSystemService(AudioManager::class.java).getAudioDevicesForAttributes(attr)
            out.isNotEmpty() && out.all {
                val name = it.productName.toString()
                it.type in listOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET) &&
                    (name.startsWith("RB Meta",true) || name.contains("Ray-Ban",true))
            }
        }.getOrDefault(false)
    }
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val prefs = context.getSharedPreferences("v3",Context.MODE_PRIVATE)
        if (intent.getStringExtra(TelephonyManager.EXTRA_STATE) != TelephonyManager.EXTRA_STATE_RINGING) {
            direct = null; ringing = false; announced = false; job?.cancel(); return
        }
        if (ringing || !prefs.getBoolean("calls",true)) return
        ringing = true
        val audioManager = context.getSystemService(AudioManager::class.java)
        if (audioManager.ringerMode == AudioManager.RINGER_MODE_NORMAL &&
            context.getSystemService(android.app.NotificationManager::class.java).currentInterruptionFilter == android.app.NotificationManager.INTERRUPTION_FILTER_ALL) {
            direct = Alerts.Ring("phone-"+android.os.SystemClock.elapsedRealtime(), "", null, null)
        }
        fun status(s:String) { prefs.edit().putString("lastRing",s).apply() }
        status("Sonnerie détectée")
        val app = context.applicationContext
        val result = goAsync()
        job = CoroutineScope(Dispatchers.Main).launch {
            var tts:Tts? = null
            try {
                delay(1200)
                if (announced) return@launch
                val audio = app.getSystemService(AudioManager::class.java)
                if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL ||
                    app.getSystemService(android.app.NotificationManager::class.java).currentInterruptionFilter != android.app.NotificationManager.INTERRUPTION_FILTER_ALL) {
                    status("Mode silencieux ou Ne pas déranger"); return@launch
                }
                if (!routed(app)) { status("Sortie audio des lunettes indisponible"); return@launch }
                val ready = CompletableDeferred<Boolean>()
                val speaker = Tts(app) {ready.complete(it)}
                tts = speaker
                if (withTimeoutOrNull(3000) {ready.await()} != true || !speaker.configure("fr-FR",false,media=true)) {
                    status("Voix indisponible"); return@launch
                }
                if (announced || !routed(app) || !prefs.getBoolean("calls",true)) return@launch
                announced = true
                speaker.speak("Appel entrant.")
                status("Annonce simple demandée dans les lunettes")
                delay(400)
                withTimeoutOrNull(2500) {while(speaker.isSpeaking && routed(app)) delay(100)}
            } finally { tts?.shutdown(); result.finish() }
        }
    }
}
