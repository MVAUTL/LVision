package fr.visionassistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.OnBackPressedCallback
import com.google.android.material.button.MaterialButton
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

class MainActivity : AppCompatActivity() {
    private lateinit var preview: PreviewView
    private lateinit var glassesPreview: ImageView
    private lateinit var glasses: GlassesCamera
    private lateinit var switchCamera: Button
    private var useGlasses = true
    private var resumeGlasses = true
    private var phoneProvider: ProcessCameraProvider? = null
    private lateinit var status: TextView
    private lateinit var result: TextView
    private lateinit var smart: Button
    private lateinit var mailDraftButton: Button
    private var mailDraft: String? = null
    private lateinit var offline: Button
    private lateinit var stop: Button
    private lateinit var replay: Button
    private lateinit var connectionButton: Button
    private lateinit var home: FrameLayout
    private lateinit var advanced: LinearLayout
    private lateinit var photoView: ImageView
    private lateinit var advancedStatus: TextView
    private var photoGeneration = 0
    private lateinit var permission: Button
    private lateinit var voiceButton: Button
    private lateinit var cancelAction: Button

    private val voiceShortcutPreferences by lazy { getSharedPreferences("voice_shortcuts", MODE_PRIVATE) }
    private var volumeUpOpensVoice = false
    private var volumeUpPressed = false

    private val scope = MainScope()
    private val uiExecutor by lazy { ContextCompat.getMainExecutor(this) }
    private val chatGpt by lazy { ChatGptSession(applicationContext) }
    private val ocr by lazy { OcrManager(applicationContext) }
    private val coordinator by lazy { ReadingCoordinator(ocr) }
    private lateinit var speech: SpeechManager
    private var capture: ImageCapture? = null
    private var takingPhoto = false
    private var captureCancelled = false
    private var speakingResult = false
    private var interruptionRetry: Job? = null
    private var voiceRestart: Job? = null
    private var analysis: Job? = null
    private var reading: Reading? = null
    private var cameraReady = false
    private var pendingVoiceReading = false
    private val voiceCommands by lazy { VoiceCommandListener(this) }
    private var listening = false
    private var voiceTimeout: Job? = null

    private val microphonePermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            scope.launch {
                if (withTimeoutOrNull(2_000L) { foreground.first { it } } == true) {
                    startVoiceCommand()
                }
            }
        } else {
            explainVoiceStatus("Autorise le microphone pour utiliser les commandes vocales.")
        }
    }

    private val cameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (useGlasses) return@registerForActivityResult
        permission.visibility = if (granted) Button.GONE else Button.VISIBLE
        if (granted) startCamera() else setStatus("Autorise la caméra pour prendre une photo.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        speech = SpeechManager(this)
        useGlasses = savedInstanceState?.getBoolean("useGlasses", true) ?: true
        createScreen()
        glasses = GlassesCamera(
            this, scope, foreground, { useGlasses && !isDestroyed }, ::glassesStatus, ::showGlassesFrame
        )
        pendingVoiceReading = savedInstanceState?.getBoolean(STATE_PENDING_READING)
            ?: (intent.action == ACTION_OPEN_READING_CAPTURE)
        applyCameraSource()
    }

    private fun applyCameraSource() {
        preview.visibility = if (useGlasses) View.GONE else View.VISIBLE
        glassesPreview.visibility = if (useGlasses) View.VISIBLE else View.GONE
        switchCamera.text = if (useGlasses) "Utiliser la caméra du Pixel" else "Utiliser les lunettes"
        permission.visibility = View.GONE
        if (useGlasses) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permission.visibility = Button.VISIBLE
            setStatus("Autorise la caméra pour prendre une photo.")
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_OPEN_READING_CAPTURE) {
            pendingVoiceReading = true
            openPendingReading()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("useGlasses", useGlasses)
        outState.putBoolean(STATE_PENDING_READING, pendingVoiceReading)
        super.onSaveInstanceState(outState)
    }

    private fun openPendingReading() {
        if (!pendingVoiceReading || !foreground.value || !cameraReady || takingPhoto || analysis != null) {
            return
        }
        pendingVoiceReading = false
        showAdvanced(true)
        setStatus("Commande reçue. Appuie sur Analyser avec ChatGPT pour prendre et envoyer la photo.")
    }

    private fun createScreen() {
        val root = FrameLayout(this).apply { setBackgroundColor(INK) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        home = FrameLayout(this).apply {
            setBackgroundColor(INK)
            clipToOutline = true
        }
        root.addView(home, FrameLayout.LayoutParams(-1, -1))
        preview = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        home.addView(preview, FrameLayout.LayoutParams(-1, -1))
        glassesPreview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        home.addView(glassesPreview, FrameLayout.LayoutParams(-1, -1))
        photoView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(INK)
            contentDescription = "Aperçu de la photo capturée"
            visibility = View.GONE
        }
        home.addView(photoView, FrameLayout.LayoutParams(-1, -1))

        val modes = actionButton("Modes et réglages") { showAdvanced(true) }
        home.addView(modes, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            setMargins(dp(16), dp(12), dp(16), 0)
        })

        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = roundedPanel()
        }
        status = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(WHITE)
            visibility = View.GONE
            accessibilityLiveRegion = TextView.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        dock.addView(status, LinearLayout.LayoutParams(-1, -2))
        permission = actionButton("Autoriser la caméra") {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }.apply { visibility = View.GONE }
        dock.addView(permission)
        voiceButton = actionButton("Commande vocale", primary = true) { toggleVoiceCommand() }
        dock.addView(voiceButton, LinearLayout.LayoutParams(-1, -2))
        cancelAction = actionButton("Annuler l’action") { stopReading() }.apply {
            visibility = View.GONE
        }
        dock.addView(cancelAction, LinearLayout.LayoutParams(-1, -2))
        home.addView(dock, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            setMargins(dp(18), 0, dp(18), dp(16))
        })

        advanced = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(INK)
            visibility = View.GONE
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        root.addView(advanced, FrameLayout.LayoutParams(-1, -1))
        advanced.addView(actionButton("Retour à la caméra") { showAdvanced(false) })
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(24))
        }
        val scroll = ScrollView(this).apply { addView(controls) }
        advanced.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun heading(label: String) {
            controls.addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 23f
                setTextColor(WHITE)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(0, dp(16), 0, dp(5))
                ViewCompat.setAccessibilityHeading(this, true)
            })
        }
        fun action(label: String, primary: Boolean = false, callback: () -> Unit): Button =
            actionButton(label, primary, callback).also { controls.addView(it, LinearLayout.LayoutParams(-1, -2)) }

        heading("Modes")
        smart = action("Analyser avec ChatGPT", primary = true) { requestSmartCapture() }
        offline = action("Lecture rapide hors ligne") { takePhoto(null) }
        stop = action("Arrêter la lecture") { stopReading() }
        replay = action("Relire le dernier résultat") { speakResult() }
        heading("Réglages")
        volumeUpOpensVoice = voiceShortcutPreferences.getBoolean(KEY_VOLUME_UP_VOICE, false)
        controls.addView(androidx.appcompat.widget.SwitchCompat(this).apply {
            text = "Volume + : commande vocale"
            setTextColor(WHITE)
            minHeight = dp(48)
            isChecked = volumeUpOpensVoice
            setOnCheckedChangeListener { _, enabled ->
                volumeUpOpensVoice = enabled
                voiceShortcutPreferences.edit().putBoolean(KEY_VOLUME_UP_VOICE, enabled).apply()
            }
        })
        switchCamera = action("Utiliser la caméra du Pixel") { toggleCameraSource() }
        action("Reconnecter les lunettes") {
            if (!useGlasses) toggleCameraSource() else glasses.connect()
        }
        connectionButton = action("Connexion ChatGPT") { showChatGptSettings() }
        advancedStatus = TextView(this).apply {
            textSize = 15f
            setTextColor(WHITE)
            accessibilityLiveRegion = TextView.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        controls.addView(advancedStatus, 0)
        heading("Résultat")
        mailDraftButton = action("Ouvrir le brouillon dans l’application mail") { mailDraft?.let(::openMailDraft) }
        result = TextView(this).apply {
            textSize = 18f
            setTextColor(WHITE)
            setTextIsSelectable(true)
            autoLinkMask = android.text.util.Linkify.WEB_URLS
            linksClickable = true
            setPadding(0, dp(8), 0, dp(12))
        }
        controls.addView(result)
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = showAdvanced(false)
        }.also { advancedBack = it })
        updateButtons()
    }

    private var advancedBack: OnBackPressedCallback? = null

    private fun showAdvanced(show: Boolean) {
        if (show && listening) {
            finishVoiceCommand()
            setStatus("")
        }
        advancedBack?.isEnabled = show
        advanced.visibility = if (show) View.VISIBLE else View.GONE
        home.importantForAccessibility = if (show) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    private fun actionButton(label: String, primary: Boolean = false, action: () -> Unit): Button =
        MaterialButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 16f
            minimumHeight = dp(58)
            cornerRadius = dp(24)
            backgroundTintList = android.content.res.ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(0xFF29343C.toInt(), if (primary) MINT else PANEL)
            )
            setTextColor(android.content.res.ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(0xFFB2BBC4.toInt(), if (primary) INK else WHITE)
            ))
            setOnClickListener { action() }
        }

    private fun roundedPanel() = GradientDrawable().apply {
        setColor(PANEL)
        cornerRadius = dp(26).toFloat()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun setStatus(message: String, showOnCamera: Boolean = true) {
        status.text = message
        advancedStatus.text = message
        status.visibility = if (showOnCamera && message.isNotBlank()) View.VISIBLE else View.GONE
    }

    private fun showCapturedPhoto(bitmap: Bitmap) {
        photoView.animate().cancel()
        photoView.setImageBitmap(bitmap)
        photoView.alpha = 0f
        photoView.visibility = View.VISIBLE
        photoView.animate().alpha(1f).setDuration(220).start()
    }

    private fun showLivePreview() {
        photoGeneration++
        if (photoView.visibility != View.VISIBLE) return
        photoView.animate().cancel()
        photoView.animate().alpha(0f).setDuration(220).withEndAction {
            photoView.visibility = View.GONE
            photoView.setImageDrawable(null)
            updateButtons()
        }.start()
    }

    private suspend fun displayPhoto(photo: File, generation: Int) {
        val bitmap = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 28) {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(photo)) { decoder, info, _ ->
                        val longest = maxOf(info.size.width, info.size.height)
                        if (longest > 1600) decoder.setTargetSampleSize((longest + 1599) / 1600)
                    }
                } else {
                    BitmapFactory.decodeFile(photo.path, BitmapFactory.Options().apply { inSampleSize = 2 })
                }
            }.getOrNull()
        }
        if (bitmap != null && generation == photoGeneration) showCapturedPhoto(bitmap)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP) return super.dispatchKeyEvent(event)

        if (event.action == KeyEvent.ACTION_DOWN && volumeUpOpensVoice && foreground.value) {
            if (event.repeatCount == 0) volumeUpPressed = true
            return true
        }
        if (event.action == KeyEvent.ACTION_UP && volumeUpPressed) {
            volumeUpPressed = false
            if (!event.isCanceled && volumeUpOpensVoice && foreground.value) {
                if (advanced.visibility == View.VISIBLE) showAdvanced(false)
                toggleVoiceCommand()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun toggleVoiceCommand() {
        voiceRestart?.cancel()
        stopInterruptionListening()
        if (listening) {
            finishVoiceCommand()
            setStatus("Écoute annulée.")
        } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startVoiceCommand(followUp = speakingResult)
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun scheduleVoiceCommand(followUp: Boolean, retryOnBusy: Boolean = true) {
        voiceRestart?.cancel()
        voiceRestart = scope.launch {
            // Let the previous speech or recognition session release its audio resources.
            delay(550)
            voiceRestart = null
            if (foreground.value) startVoiceCommand(followUp, retryOnBusy)
        }
    }

    private fun startVoiceCommand(followUp: Boolean = false, retryOnBusy: Boolean = true) {
        if (!foreground.value || listening || takingPhoto || analysis != null || preparingCapture) return
        stopInterruptionListening()
        speech.stop()
        speakingResult = false
        listening = true
        setStatus(if (followUp) "J’écoute ta question ou ta nouvelle demande."
            else "J’écoute. Ta commande peut envoyer une photo des lunettes à ChatGPT.")
        updateButtons()
        voiceTimeout = scope.launch {
            delay(15_000)
            finishVoiceCommand()
            explainVoiceStatus("Temps d’écoute écoulé. Réessaie.")
        }
        voiceCommands.start(onPhrase = { phrase ->
            finishVoiceCommand()
            if (phrase.isNullOrBlank()) {
                explainVoiceStatus("Je n’ai pas entendu de commande. Réessaie.")
                return@start
            }
            val continuation = VoiceCommand.followUpAfter(phrase)
            if (continuation == "") scheduleVoiceCommand(followUp = true)
            else handleVoiceRequest(continuation ?: phrase, followUp || continuation != null)
        }, onError = { message ->
            finishVoiceCommand()
            explainVoiceStatus(message)
        }, onMicrophoneBusy = if (retryOnBusy) {
            {
                finishVoiceCommand()
                scheduleVoiceCommand(followUp, retryOnBusy = false)
            }
        } else null)
    }

    private fun handleVoiceRequest(request: String, followUp: Boolean) {
        val command = VoiceCommand.from(request)
        when {
            command == VoiceCommand.STOP -> stopReading()
            command == VoiceCommand.EMAIL_REPLY -> answerFollowUp(request, draftEmail = true)
            followUp && reading != null -> answerFollowUp(request)
            command == VoiceCommand.READ || command == VoiceCommand.DESCRIBE ->
                requestSmartCapture(request)
            !cameraReady -> answerFollowUp(request)
            else -> requestSmartCapture(request)
        }
    }

    private fun answerFollowUp(question: String, draftEmail: Boolean = false) {
        if (analysis != null || preparingCapture || takingPhoto) return
        val context = reading?.displayedText.orEmpty().take(12_000)
        mailDraft = null
        setStatus(if (draftEmail) "Préparation du brouillon…" else "Je vérifie les informations…")
        analysis = scope.launch {
            try {
                val credential = chatGpt.credential()
                if (credential == null) {
                    explainVoiceStatus("Connecte ChatGPT pour utiliser l’assistant.")
                    return@launch
                }
                val answer = AiVisionService.answerFollowUp(
                    credential, context, question, draftEmail = draftEmail
                )
                val prepared = if (draftEmail) {
                    mailDraft = answer.text
                    Reading(answer.text, "Voici le brouillon. " + answer.text,
                        "Brouillon prêt. Ouvre-le dans ton application mail pour vérifier et envoyer.")
                } else answer.toReading()
                reading = prepared
                result.text = prepared.displayedText
                speakResult(interruptible = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                explainVoiceStatus(aiErrorMessage(error))
            } finally {
                analysis = null
                updateButtons()
            }
        }
        updateButtons()
    }

    private fun openMailDraft(body: String) {
        val address = android.net.Uri.parse(
            "mailto:?body=" + android.net.Uri.encode(body.trim())
        )
        try {
            startActivity(Intent(Intent.ACTION_SENDTO, address))
            setStatus("Brouillon ouvert. Vérifie le destinataire et le texte avant l’envoi.")
        } catch (_: android.content.ActivityNotFoundException) {
            result.text = body
            showAdvanced(true)
            explainVoiceStatus("Aucune application mail disponible. Le brouillon est affiché dans Résultat.")
        }
    }

    private fun finishVoiceCommand() {
        if (!listening) return
        listening = false
        voiceTimeout?.cancel()
        voiceTimeout = null
        voiceCommands.stop()
        updateButtons()
    }

    private fun explainVoiceStatus(message: String) {
        setStatus(message)
        val accessibility = getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        if (accessibility?.isTouchExplorationEnabled != true) speech.speak(message) { }
    }

    private fun requestSmartCapture(request: String = "") {
        if (takingPhoto || analysis != null || listening || preparingCapture) return
        if (!cameraReady) {
            explainVoiceStatus("La caméra des lunettes n’est pas encore prête. Réessaie dans un instant.")
            return
        }
        showAdvanced(false)
        stopInterruptionListening()
        setStatus("Préparation de la capture…")
        capturePreparation = scope.launch {
            try {
                val credential = chatGpt.credential()
                if (!foreground.value || !cameraReady || isFinishing) return@launch
                takePhoto(credential, request)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val message = if (error is AiRequestException) aiErrorMessage(error)
                    else "Connexion ChatGPT indisponible. Réessaie ou choisis la lecture hors ligne."
                explainVoiceStatus(message)
            } finally {
                capturePreparation = null
                updateButtons()
            }
        }
        updateButtons()
    }

    private var capturePreparation: Job? = null
    private val preparingCapture get() = capturePreparation != null

    private fun showChatGptSettings() {
        if (takingPhoto || analysis != null) return
        scope.launch {
            val connected = try {
                chatGpt.connected()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                setStatus("Impossible de lire la connexion ChatGPT.")
                return@launch
            }
            val dialog = AlertDialog.Builder(this@MainActivity)
                .setTitle("Connexion ChatGPT")
                .setMessage(
                    if (connected) "Le forfait ChatGPT est sélectionné pour la lecture intelligente."
                    else "Connecte ton compte dans le navigateur et autorise l’utilisation de ton forfait. Reviens ensuite dans LVision."
                )
                .setNegativeButton("Fermer", null)
                .setNeutralButton("Gérer le quota") { _, _ ->
                    openBrowser(android.net.Uri.parse("https://chatgpt.com/settings/usage"))
                }
            if (connected) {
                dialog.setPositiveButton("Déconnecter") { _, _ -> changeChatGptSession(disconnect = true) }
            } else {
                dialog.setPositiveButton("Continue with ChatGPT") { _, _ -> changeChatGptSession(disconnect = false) }
            }
            dialog.show()
        }
    }

    private var chatGptOperation: Job? = null
    private val foreground = MutableStateFlow(false)

    private fun openBrowser(uri: android.net.Uri) {
        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri))
    }

    private fun changeChatGptSession(disconnect: Boolean) {
        if (chatGptOperation?.isActive == true) return
        setStatus(if (disconnect) "Déconnexion de ChatGPT…" else "Connexion à ChatGPT en cours…")
        chatGptOperation = scope.launch {
            try {
                if (disconnect) {
                    setStatus(if (chatGpt.signOut()) "ChatGPT déconnecté."
                    else "Session retirée du Pixel. Vérifie sa révocation dans les réglages ChatGPT.")
                } else {
                    chatGpt.signIn(::openBrowser) {
                        val resumed = withTimeoutOrNull(120_000L) {
                            foreground.first { it }
                        }
                        if (resumed == null) {
                            throw AiRequestException("Le délai pour revenir dans LVision est écoulé. Relance la connexion.")
                        }
                    }
                    setStatus("Forfait ChatGPT autorisé. Vérification du modèle…")
                    try {
                        val credential = chatGpt.credential()
                        setStatus(if (credential != null) "Forfait ChatGPT connecté. Modèle : ${credential.model}."
                        else "Forfait ChatGPT autorisé, mais aucun modèle n’est disponible.")
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        setStatus("Forfait ChatGPT autorisé. " + aiErrorMessage(error))
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: AiRequestException) {
                setStatus(error.message ?: "Erreur de connexion ChatGPT.")
            } catch (_: Exception) {
                setStatus("Connexion ChatGPT impossible. Réessaie depuis LVision.")
            }
        }
    }

    private fun toggleCameraSource() {
        stopReading()
        useGlasses = !useGlasses
        cameraReady = false
        if (useGlasses) {
            preview.previewStreamState.removeObservers(this)
            phoneProvider?.unbindAll()
            capture = null
        } else {
            glasses.cancelConnection()
            glassesPreview.setImageDrawable(null)
        }
        applyCameraSource()
        updateButtons()
        showAdvanced(false)
        if (useGlasses) glasses.connect()
    }

    private fun glassesStatus(message: String) {
        if (useGlasses && !takingPhoto && analysis == null && !speakingResult) setStatus(message)
    }

    private fun showGlassesFrame(bitmap: Bitmap?) {
        if (!useGlasses || isDestroyed) return
        glassesPreview.setImageBitmap(bitmap)
        val ready = bitmap != null
        if (cameraReady == ready) return
        cameraReady = ready
        if (ready && !takingPhoto && analysis == null) setStatus("")
        updateButtons()
        openPendingReading()
    }

    private fun startCamera() {
        setStatus("Ouverture de la caméra…")
        val provider = ProcessCameraProvider.getInstance(this)
        provider.addListener({
            if (isDestroyed || useGlasses) return@addListener
            try {
                val cameraPreview = Preview.Builder().build()
                cameraPreview.surfaceProvider = preview.surfaceProvider
                capture = ImageCapture.Builder().build().also {
                    val cameraProvider = provider.get()
                    cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, cameraPreview, it)
                    phoneProvider = cameraProvider
                }
                preview.previewStreamState.observe(this) { state ->
                    cameraReady = state == PreviewView.StreamState.STREAMING
                    if (cameraReady && status.text == "Ouverture de la caméra…") setStatus("")
                    updateButtons()
                    openPendingReading()
                }
            } catch (_: Exception) {
                setStatus("Impossible d’ouvrir la caméra.")
            }
        }, uiExecutor)
    }

    private fun takePhoto(
        credential: ChatGptCredential?, request: String = ""
    ) {
        val fromGlasses = useGlasses
        val imageCapture = if (fromGlasses) null else capture ?: return
        if (!cameraReady || takingPhoto || analysis != null) return
        val photo = try {
            File.createTempFile("lvision-", ".jpg", cacheDir)
        } catch (_: IOException) {
            setStatus("Impossible de créer la photo.")
            return
        }
        showAdvanced(false)
        showLivePreview()
        speech.stop()
        reading = null
        speakingResult = false
        result.text = ""
        captureCancelled = false
        mailDraft = null
        takingPhoto = true
        setStatus("Capture en cours…")
        if (credential != null) speech.speak("Je prends la photo.") { }
        updateButtons()
        fun completePhoto() {
            takingPhoto = false
            if (captureCancelled || isDestroyed || !foreground.value || fromGlasses != useGlasses) {
                photo.delete()
                if (!isDestroyed) updateButtons()
                return
            }
            analyze(photo, credential, request)
        }

        fun failPhoto() {
            photo.delete()
            takingPhoto = false
            if (isDestroyed) return
            if (!captureCancelled) {
                setStatus("Impossible de prendre la photo. Réessaie.")
                if (credential != null) speech.speak(status.text.toString()) { }
            }
            updateButtons()
        }

        if (imageCapture == null) {
            scope.launch {
                try {
                    glasses.captureTo(photo)
                    completePhoto()
                } catch (error: kotlinx.coroutines.CancellationException) {
                    photo.delete()
                    takingPhoto = false
                    throw error
                } catch (_: Exception) {
                    failPhoto()
                }
            }
        } else {
            preview.display?.let { imageCapture.targetRotation = it.rotation }
            imageCapture.takePicture(
                ImageCapture.OutputFileOptions.Builder(photo).build(),
                uiExecutor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) = completePhoto()
                    override fun onError(exception: ImageCaptureException) = failPhoto()
                }
            )
        }
    }

    private fun analyze(photo: File, credential: ChatGptCredential?, request: String) {
        setStatus(if (credential != null) "Analyse ChatGPT en cours…" else "Reconnaissance locale en cours…")
        val generation = photoGeneration
        analysis = scope.launch {
            val photoPreview = launch { displayPhoto(photo, generation) }
            val announcements = if (credential != null) launch {
                delay(1_500)
                speech.speak("J’analyse l’image.") { }
                delay(8_000)
                speech.speak("L’analyse est toujours en cours.") { }
                delay(15_000)
                speech.speak("La réponse prend un peu plus de temps.") { }
            } else null
            try {
                val prepared = if (credential != null) {
                    coordinator.assist(photo, credential, request)
                } else {
                    coordinator.read(photo, null, null) { }
                }
                announcements?.cancel()
                photoPreview.join()
                reading = prepared
                result.text = prepared.displayedText
                speakResult(interruptible = credential != null)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                setStatus("Impossible de traiter la photo. Réessaie.")
                if (credential != null) speech.speak(status.text.toString()) { }
                showLivePreview()
            } finally {
                announcements?.cancel()
                analysis = null
                updateButtons()
            }
        }.also { job -> job.invokeOnCompletion { photo.delete() } }
        updateButtons()
    }

    private fun speakResult(interruptible: Boolean = true) {
        val prepared = reading ?: return
        stopInterruptionListening()
        showLivePreview()
        setStatus(prepared.status + " Lecture en cours…")
        speakingResult = speech.speak(prepared.spokenText) { success ->
            speakingResult = false
            stopInterruptionListening()
            setStatus(prepared.status + if (success) " Lecture terminée." else " Lecture impossible.",
                showOnCamera = !success)
            updateButtons()
            if (success && prepared.expectsReply && foreground.value && reading === prepared) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                ) {
                    scheduleVoiceCommand(followUp = true)
                } else {
                    setStatus("Appuie sur le bouton micro pour répondre.")
                }
            }
        }
        if (!speakingResult) {
            setStatus(prepared.status + " Synthèse vocale française indisponible.")
        } else if (interruptible) {
            listenForInterruption()
        }
        updateButtons()
    }

    private fun listenForInterruption(retriesLeft: Int = 2) {
        if (!speakingResult || !foreground.value || listening ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) return
        fun retry(remaining: Int, delayMillis: Long) {
            interruptionRetry = scope.launch {
                delay(delayMillis)
                listenForInterruption(remaining)
            }
        }
        voiceCommands.start(
            onPhrase = { phrase ->
                if (phrase == null || !interruptResult(phrase)) retry(2, 650)
            },
            onError = { if (speakingResult) setStatus("Utilise le bouton micro pour interrompre.") },
            onSilence = { retry(2, 650) },
            onPartial = { phrase ->
                val command = VoiceCommand.from(phrase)
                if (command == VoiceCommand.STOP || command == VoiceCommand.FOLLOW_UP) interruptResult(phrase)
            },
            onMicrophoneBusy = if (retriesLeft > 0) {
                { retry(retriesLeft - 1, 850) }
            } else null
        )
    }

    private fun interruptResult(phrase: String): Boolean {
        if (!speakingResult) return false
        if (VoiceCommand.from(phrase) == VoiceCommand.STOP) {
            stopReading()
            return true
        }
        val followUp = VoiceCommand.followUpAfter(phrase) ?: return false
        stopInterruptionListening()
        speech.stop()
        speakingResult = false
        if (followUp.isEmpty()) scheduleVoiceCommand(followUp = true)
        else handleVoiceRequest(followUp, followUp = true)
        updateButtons()
        return true
    }

    private fun stopInterruptionListening() {
        interruptionRetry?.cancel()
        interruptionRetry = null
        if (!listening) voiceCommands.stop()
    }

    private fun hasPendingAction(): Boolean =
        preparingCapture || (takingPhoto && !captureCancelled) || analysis?.isActive == true

    private fun stopReading() {
        val cancelled = hasPendingAction()
        voiceRestart?.cancel()
        if (takingPhoto) captureCancelled = true
        finishVoiceCommand()
        stopInterruptionListening()
        capturePreparation?.cancel()
        analysis?.cancel()
        speech.stop()
        speakingResult = false
        showLivePreview()
        setStatus(if (cancelled) "Action annulée." else "Lecture arrêtée.")
        updateButtons()
    }

    private fun updateButtons() {
        val idle = !takingPhoto && analysis == null && !listening && !preparingCapture
        val pending = hasPendingAction()
        val canStop = pending || speakingResult
        voiceButton.isEnabled = idle || listening || speakingResult
        voiceButton.text = when {
            listening -> "Annuler l’écoute"
            speakingResult -> "Interrompre et parler"
            else -> "Commande vocale"
        }
        voiceButton.contentDescription = when {
            listening -> "Annuler l’écoute"
            speakingResult -> "Interrompre la lecture et parler"
            else -> "Commande vocale. Une demande peut envoyer une photo des lunettes à ChatGPT."
        }
        cancelAction.visibility = if (canStop) View.VISIBLE else View.GONE
        cancelAction.text = if (pending) "Annuler l’action" else "Arrêter la lecture"
        smart.isEnabled = cameraReady && idle
        mailDraftButton.visibility = if (mailDraft == null) View.GONE else View.VISIBLE
        mailDraftButton.isEnabled = idle
        offline.isEnabled = cameraReady && idle
        connectionButton.isEnabled = idle
        replay.isEnabled = idle && reading != null
        stop.isEnabled = canStop
        stop.text = cancelAction.text
    }

    override fun onResume() {
        super.onResume()
        foreground.value = true
        if (useGlasses && resumeGlasses) {
            resumeGlasses = false
            glasses.connect()
        }
        openPendingReading()
    }

    override fun onPause() {
        voiceRestart?.cancel()
        volumeUpPressed = false
        if (listening) {
            finishVoiceCommand()
            setStatus("Écoute arrêtée.")
        }
        foreground.value = false
        stopInterruptionListening()
        super.onPause()
    }

    override fun onStop() {
        if (hasPendingAction() || speakingResult) stopReading()
        resumeGlasses = !glasses.isConnecting
        glasses.stop()
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        speech.close()
        ocr.close()
        super.onDestroy()
    }

    companion object {
        internal const val ACTION_OPEN_READING_CAPTURE = "fr.visionassistant.OPEN_READING_CAPTURE"
        private const val KEY_VOLUME_UP_VOICE = "volume_up_voice"
        private const val STATE_PENDING_READING = "pendingVoiceReading"
        private const val INK = 0xFF10181E.toInt()
        private const val PANEL = 0xFF23333E.toInt()
        private const val WHITE = 0xFFF4F8FA.toInt()
        private const val MINT = 0xFFA8F0D8.toInt()
    }
}
