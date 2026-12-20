package fr.ivision.v3

import android.accessibilityservice.AccessibilityService
import android.media.AudioManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.KeyEvent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class GeminiMicService : AccessibilityService() {
    companion object {
        private const val GOOGLE = "com.google.android.googlequicksearchbox"
        private var active: GeminiMicService? = null
        val available get() = active != null
        fun arm() { active?.apply {
            endSession()
            until = SystemClock.uptimeMillis() + 4000
        } }
        fun disarm() { active?.endSession() }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var until = 0L
    private var window = -1
    private var sessionWindow = -1
    private fun findGemini(): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName != GOOGLE) return false
        if (root.findAccessibilityNodeInfosByViewId("$GOOGLE:id/assistant_robin_mic_button").none {it.isVisibleToUser}) return false
        sessionWindow = root.windowId
        return true
    }
    private var firstDown: Long? = null
    private var consuming = false
    private var lastRaise = 0L
    private var lastLevel = -1
    private var ignoreUntil = 0L
    private val volumeChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val now = SystemClock.uptimeMillis()
            if (now < ignoreUntil) return
            val stream = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
            if (stream != AudioManager.STREAM_MUSIC) return
            val before = intent.getIntExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", -1)
            val after = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1)
            if (before < 0 || after <= before) { lastRaise = 0; return }
            if (before == lastLevel && now - lastRaise in 0L..550L) {
                lastRaise = 0
                val prefs = getSharedPreferences("v3", MODE_PRIVATE)
                if (!prefs.getBoolean("volume",true) || !prefs.getBoolean("doubleAssist",true)) return
                if (!findGemini()) return
                val audio = getSystemService(AudioManager::class.java)
                if (audio.getStreamVolume(stream) != after) return
                ignoreUntil = now + 800
                runCatching { audio.setStreamVolume(stream, initialLevel, 0) }
                resumeMic()
            } else {
                initialLevel = before
                lastLevel = after
                lastRaise = now
            }
        }
        private var initialLevel = 0
    }

    private fun resumeMic() {
        android.util.Log.d("IVisionMic", "Resume requested")
        cancel()
        window = sessionWindow
        until = SystemClock.uptimeMillis() + 1200
        handler.post(clickMic)
    }

    private val raiseVolume = Runnable {
        ignoreUntil = SystemClock.uptimeMillis() + 700
        firstDown = null
        getSystemService(AudioManager::class.java).adjustVolume(AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP) return false
        if (event.action == KeyEvent.ACTION_UP) {
            val handled = consuming
            consuming = false
            return handled
        }
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return consuming
        if (!findGemini()) return false
        android.util.Log.d("IVisionMic", "Gemini volume key")
        val prefs = getSharedPreferences("v3", MODE_PRIVATE)
        if (!prefs.getBoolean("volume", true) || !prefs.getBoolean("doubleAssist", true)) return false
        consuming = true
        val previous = firstDown
        handler.removeCallbacks(raiseVolume)
        if (previous != null && event.eventTime - previous in 0L..550L) {
            firstDown = null
            resumeMic()
        } else {
            firstDown = event.eventTime
            handler.postDelayed(raiseVolume, 550)
        }
        return true
    }

    private fun endSession() {
        cancel()
        handler.removeCallbacks(raiseVolume)
        firstDown = null
        sessionWindow = -1
        lastRaise = 0
        consuming = false
    }

    private val clickMic = object : Runnable {
        override fun run() {
            if (SystemClock.uptimeMillis() >= until) return cancel()
            val root = rootInActiveWindow
            if (root != null && root.packageName == GOOGLE && root.windowId == window) {
                val mic = root.findAccessibilityNodeInfosByViewId("$GOOGLE:id/assistant_robin_mic_button")
                    .singleOrNull { it.isVisibleToUser && it.isEnabled && it.isClickable &&
                        it.contentDescription?.toString() in setOf("Micro", "Microphone") }
                if (mic != null) {
                    cancel()
                    val clicked = mic.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    android.util.Log.d("IVisionMic", "Mic click accepted: $clicked")
                    return
                }
            }
            handler.postDelayed(this, 100)
        }
    }

    override fun onCreate() {
        super.onCreate()
        registerReceiver(volumeChanges, IntentFilter("android.media.VOLUME_CHANGED_ACTION"), RECEIVER_NOT_EXPORTED)
    }
    override fun onServiceConnected() {
        active = this
        serviceInfo = serviceInfo.apply {
            flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        }
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (SystemClock.uptimeMillis() >= until || event.packageName != GOOGLE ||
            event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (event.className?.toString()?.endsWith(".FloatyActivity") != true || window != -1) return
        sessionWindow = event.windowId
        window = sessionWindow
        handler.postDelayed(clickMic, 450)
    }
    private fun cancel() {
        handler.removeCallbacks(clickMic)
        until = 0L
        window = -1
    }
    override fun onInterrupt() = cancel()
    override fun onDestroy() {
        endSession()
        unregisterReceiver(volumeChanges)
        if (active === this) active = null
        super.onDestroy()
    }
}
