package com.opendroid.ai.core.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.opendroid.ai.core.crash.MatrixDiagnosticLogger
import kotlinx.coroutines.delay
import com.opendroid.ai.core.agent.AgentLoop
import com.opendroid.ai.core.agent.AgentState
import com.opendroid.ai.core.agent.PlanApprovalSummary
import com.opendroid.ai.core.voice.ApprovalListenGate
import com.opendroid.ai.core.voice.ContinuousVoiceLoopEngine
import com.opendroid.ai.core.voice.GeminiLiveVoiceClient
import com.opendroid.ai.core.voice.SpeakerVerificationEngine
import com.opendroid.ai.core.voice.SpeechRecognitionEngine
import com.opendroid.ai.core.voice.TextToSpeechEngine
import com.opendroid.ai.core.voice.VoiceApprovalIntent
import com.opendroid.ai.core.voice.PendingApprovalListen
import com.opendroid.ai.core.voice.VoiceApprovalParser
import com.opendroid.ai.core.voice.WakeWordDetector
import com.opendroid.ai.data.models.Plan
import com.opendroid.ai.data.repository.SettingsRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class OpenDroidService : Service() {

    @Inject
    lateinit var agentLoop: AgentLoop

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var mcpServer: McpServer

    @Inject
    lateinit var geminiLiveVoiceClient: GeminiLiveVoiceClient

    @Inject
    lateinit var speakerVerificationEngine: SpeakerVerificationEngine

    @Inject
    lateinit var continuousVoiceLoopEngine: ContinuousVoiceLoopEngine

    private lateinit var wakeWordDetector: WakeWordDetector
    private lateinit var speechRecognitionEngine: SpeechRecognitionEngine
    private lateinit var textToSpeechEngine: TextToSpeechEngine

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var showFloatingButton = false
    private var voiceLoopActive = false
    private val pendingApprovalListen = PendingApprovalListen()
    private val approvalListenGate = ApprovalListenGate()
    private var foregroundStarted = false
    private var wakeLock: PowerManager.WakeLock? = null

    companion object {
        const val ACTION_TRIGGER_RECORD = "com.opendroid.ai.action.TRIGGER_RECORD"
        const val ACTION_START_LIVE_VOICE = "com.opendroid.ai.action.START_LIVE_VOICE"
        const val ACTION_STOP_LIVE_VOICE = "com.opendroid.ai.action.STOP_LIVE_VOICE"
        const val ACTION_MUTE_DEAFEN = "com.opendroid.ai.action.MUTE_DEAFEN"
        const val ACTION_SHUTDOWN = "com.opendroid.ai.action.SHUTDOWN"
        private const val CHANNEL_ID = "matrix_channel"
        private const val NOTIFICATION_ID = 2024

        private val _isMutedFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
        val isMutedFlow: kotlinx.coroutines.flow.StateFlow<Boolean> = _isMutedFlow
        private val _isVoiceBackupActive = kotlinx.coroutines.flow.MutableStateFlow(false)
        val isVoiceBackupActive: kotlinx.coroutines.flow.StateFlow<Boolean> = _isVoiceBackupActive
        private val _micLevelFlow = kotlinx.coroutines.flow.MutableStateFlow(0f)
        val micLevelFlow: kotlinx.coroutines.flow.StateFlow<Float> = _micLevelFlow
        
        fun start(context: Context) {
            val intent = Intent(context, OpenDroidService::class.java)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, OpenDroidService::class.java)
            context.stopService(intent)
        }
    }

    override fun onCreate() {
        super.onCreate()

        // Start Foreground Notification. A refused start (boot on Android 15, or a
        // sticky restart from the background) stops the service instead of crashing
        // the process; MainActivity and the Navigation ON_RESUME hook start it again.
        createNotificationChannel()
        foregroundStarted = startForegroundCompat()
        if (!foregroundStarted) {
            stopSelf()
            return
        }

        // Initialize engines
        wakeWordDetector = WakeWordDetector(this)
        speechRecognitionEngine = SpeechRecognitionEngine(this)
        textToSpeechEngine = TextToSpeechEngine(this, settingsRepository).also {
            it.prewarmKokoroAsync()
        }

        // Bind Agent Loop TTS through centralized turn speech hooks
        agentLoop.onSpeakCallback = { text ->
            continuousVoiceLoopEngine.recordSpokenOutput(text)
            continuousVoiceLoopEngine.pauseForSpeech()
            geminiLiveVoiceClient.setMicPaused(true)
            textToSpeechEngine.speak(text)
        }
        // Stop and Clear cancel the task; speech already playing or still being fetched
        // must stop with it.
        agentLoop.onStopSpeakingCallback = {
            approvalListenGate.disarm()
            textToSpeechEngine.stop()
            geminiLiveVoiceClient.setMicPaused(false)
        }
        // Ensure the mic always recovers if a turn completes/errors without emitting speech.
        agentLoop.onTurnFinishedCallback = { spokeSomething ->
            if (!spokeSomething && voiceLoopActive && !_isMutedFlow.value &&
                agentLoop.agentState.value !is AgentState.PlanProposed
            ) {
                serviceScope.launch {
                    delay(220L)
                    val cur = agentLoop.agentState.value
                    if (voiceLoopActive && !_isMutedFlow.value &&
                        (cur is AgentState.Idle || cur is AgentState.Listening || cur is AgentState.Error)
                    ) {
                        continuousVoiceLoopEngine.resumeAfterSpeech()
                        agentLoop.setAgentState(AgentState.Listening)
                    }
                }
            }
        }

        // Set TTS completion listener to transition back to Idle
        textToSpeechEngine.onCompletionListener = { utteranceId ->
            geminiLiveVoiceClient.setMicPaused(false)
            // Only Speaking resets to Idle - speech that happens to play while a
            // plan sits in PlanProposed must not knock the approval gate over.
            if (agentLoop.agentState.value is AgentState.Speaking) {
                agentLoop.setAgentState(AgentState.Idle)
            }
            if (approvalListenGate.onUtteranceDone(utteranceId)) {
                pendingApprovalListen.take()?.let { planId -> startListeningForApproval(planId) }
            } else if (voiceLoopActive && !_isMutedFlow.value) {
                serviceScope.launch {
                    // Wait for speaker hardware tail to drain so Kokoro never triggers self-echo.
                    delay(480L)
                    if (voiceLoopActive && !_isMutedFlow.value) {
                        continuousVoiceLoopEngine.resumeAfterSpeech()
                        agentLoop.setAgentState(AgentState.Listening)
                    }
                }
            }
        }

        mcpServer.start()

        serviceScope.launch {
            continuousVoiceLoopEngine.micLevelFlow.collectLatest { lvl ->
                _micLevelFlow.value = lvl
            }
        }

        // Keep microphone silent in background until voice session starts (avoids Android SpeechRecognizer beeps)
        serviceScope.launch {
            settingsRepository.llmConfig.collectLatest { config ->
                showFloatingButton = config.showFloatingButton
                wakeWordDetector.stopListening()
            }
        }

        // Hands-free plan approval (upstream issue 18 spec, voice section):
        // speak the prompt once per proposal; auto-listen for the reply only in
        // wake-word mode, where the user is known to be voice-driven. Keyed on the
        // whole plan: a re-evaluation can propose the same planId again mid-run,
        // and that second proposal must not wait in silence.
        serviceScope.launch {
            var promptedPlan: Plan? = null
            agentLoop.agentState.collectLatest { state ->
                pendingApprovalListen.onAgentState(state)
                if (state is AgentState.PlanProposed && state.plan != promptedPlan) {
                    promptedPlan = state.plan
                    // Armed with the prompt's own id before it is queued, so only the
                    // prompt finishing opens the mic, never an earlier utterance.
                    val promptId = UUID.randomUUID().toString()
                    if (!showFloatingButton && !voiceLoopActive) {
                        pendingApprovalListen.arm(state.plan.planId)
                        approvalListenGate.armFor(promptId)
                    } else {
                        approvalListenGate.disarm()
                    }
                    textToSpeechEngine.speak(PlanApprovalSummary.spokenPrompt(state.plan), utteranceId = promptId)
                }
            }
        }
    }

    private fun startForegroundCompat(): Boolean {
        val notification = createNotification()
        val micGranted = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val types = ForegroundStart.typesFor(android.os.Build.VERSION.SDK_INT, micGranted)
        return ForegroundStart.startFirstAllowed(types) { type ->
            if (type == null) {
                startForeground(NOTIFICATION_ID, notification)
            } else {
                androidx.core.app.ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
            }
        }
    }

    private fun startWakeWordDetection() {
        // Wake-word passive polling via Android SpeechRecognizer causes repeated recording beeps;
        // silent VAD voice-to-voice runs via ContinuousVoiceLoopEngine when voice session is active.
        wakeWordDetector.stopListening()
    }

    private fun startVoiceToVoiceSession() {
        _isMutedFlow.value = false
        wakeWordDetector.stopListening()
        // Never restart or run a second voice engine if fast continuous voice is already running.
        if (voiceLoopActive && continuousVoiceLoopEngine.isRunning()) {
            return
        }
        // Single-voice baton: ensure Gemini Live WebSocket is stopped before starting fast voice loop.
        geminiLiveVoiceClient.stopSession()
        textToSpeechEngine.stop()

        val upgraded = startForegroundCompat()
        acquireVoiceWakeLock()
        voiceLoopActive = true
        _isVoiceBackupActive.value = true
        val micOk = androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val callOk = androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.CALL_PHONE) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val phoneOk = androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_PHONE_STATE) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val accOk = com.opendroid.ai.accessibility.OpenDroidAccessibilityService.getInstance() != null
        val overlayOk = android.provider.Settings.canDrawOverlays(this)
        MatrixDiagnosticLogger.log(
            "VoiceService",
            "Voice ready (fgs=$upgraded mic=$micOk call=$callOk phoneState=$phoneOk acc=$accOk overlay=$overlayOk)"
        )
        startSilentVoiceLoop()
    }

    private fun acquireVoiceWakeLock() {
        if (wakeLock?.isHeld == true) return
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MatrixOne::VoiceWakeLock").apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
        }
    }

    private fun releaseVoiceWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun startSilentVoiceLoop() {
        if (_isMutedFlow.value) return
        agentLoop.setAgentState(AgentState.Listening)
        continuousVoiceLoopEngine.start(
            onSpeechStarted = {
                agentLoop.setAgentState(AgentState.Listening)
            },
            onTranscript = { query ->
                if (_isMutedFlow.value || !voiceLoopActive) return@start
                val state = agentLoop.agentState.value
                if (state is AgentState.PlanProposed) {
                    when (VoiceApprovalParser.parse(query)) {
                        VoiceApprovalIntent.APPROVE -> {
                            agentLoop.approveProposedPlan(this, state.plan.planId)
                            return@start
                        }
                        VoiceApprovalIntent.REJECT -> {
                            agentLoop.rejectProposedPlan()
                            continuousVoiceLoopEngine.resumeAfterSpeech()
                            agentLoop.setAgentState(AgentState.Listening)
                            return@start
                        }
                        VoiceApprovalIntent.NONE -> Unit
                    }
                }
                agentLoop.setAgentState(AgentState.Thinking)
                agentLoop.processQuery(query, this)
            },
            onUnavailable = {
                // Offline fallback if Groq STT isn't reachable
                if (!_isMutedFlow.value && voiceLoopActive) {
                    agentLoop.setAgentState(AgentState.Idle)
                }
            }
        )
    }

    private fun startListeningForQuery(continuous: Boolean = false) {
        if (_isMutedFlow.value) return
        // Temporarily pause wake word to avoid hearing itself
        wakeWordDetector.stopListening()

        // Set agent state to Listening
        agentLoop.setAgentState(AgentState.Listening)

        // Start speech recognizer for query input
        speechRecognitionEngine.startListening(
            onResult = { query ->
                if (query.isNotBlank()) {
                    agentLoop.processQuery(query, this)
                } else if (continuous && voiceLoopActive && !_isMutedFlow.value) {
                    startListeningForQuery(continuous = true)
                    return@startListening
                }
                if (!continuous && !showFloatingButton && !_isMutedFlow.value) {
                    startWakeWordDetection()
                } else if (!continuous) {
                    agentLoop.setAgentState(AgentState.Idle)
                }
            },
            onError = { _ ->
                if (continuous && voiceLoopActive && !_isMutedFlow.value) {
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        if (voiceLoopActive && !_isMutedFlow.value) {
                            startListeningForQuery(continuous = true)
                        }
                    }, 900L)
                } else {
                    agentLoop.setAgentState(AgentState.Idle)
                    if (!showFloatingButton && !_isMutedFlow.value) {
                        startWakeWordDetection()
                    }
                }
            }
        )
    }

    /**
     * One-shot reply capture after the spoken approval prompt. Unrecognized
     * speech (or an error) is a deliberate no-op: the plan stays in
     * PlanProposed with the visual modal still on screen. Never a grant path -
     * nothing spoken may widen the allowlist.
     */
    private fun startListeningForApproval(planId: String) {
        wakeWordDetector.stopListening()
        speechRecognitionEngine.startListening(
            onResult = { utterance ->
                when (VoiceApprovalParser.parse(utterance)) {
                    VoiceApprovalIntent.APPROVE -> agentLoop.approveProposedPlan(this, planId)
                    VoiceApprovalIntent.REJECT -> agentLoop.rejectProposedPlan()
                    VoiceApprovalIntent.NONE -> Unit
                }
                if (!showFloatingButton) startWakeWordDetection()
            },
            onError = { _ ->
                if (!showFloatingButton) startWakeWordDetection()
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The service is already stopping; a sticky restart would only be refused again.
        if (!foregroundStarted) return START_NOT_STICKY
        when (intent?.action) {
            ACTION_TRIGGER_RECORD -> {
                _isMutedFlow.value = false
                startListeningForQuery(continuous = false)
            }
            ACTION_START_LIVE_VOICE -> {
                startVoiceToVoiceSession()
            }
            ACTION_STOP_LIVE_VOICE -> {
                voiceLoopActive = false
                _isVoiceBackupActive.value = false
                continuousVoiceLoopEngine.stop()
                geminiLiveVoiceClient.stopSession()
                releaseVoiceWakeLock()
                agentLoop.setAgentState(AgentState.Idle)
            }
            ACTION_MUTE_DEAFEN -> {
                _isMutedFlow.value = true
                voiceLoopActive = false
                _isVoiceBackupActive.value = false
                continuousVoiceLoopEngine.stop()
                continuousVoiceLoopEngine.clearEchoHistory()
                geminiLiveVoiceClient.stopSession()
                speechRecognitionEngine.cancel()
                textToSpeechEngine.stop()
                wakeWordDetector.stopListening()
                releaseVoiceWakeLock()
                agentLoop.setAgentState(AgentState.Idle)
            }
            ACTION_SHUTDOWN -> {
                _isMutedFlow.value = true
                voiceLoopActive = false
                _isVoiceBackupActive.value = false
                continuousVoiceLoopEngine.stop()
                continuousVoiceLoopEngine.clearEchoHistory()
                geminiLiveVoiceClient.stopSession()
                speechRecognitionEngine.cancel()
                textToSpeechEngine.stop()
                wakeWordDetector.stopListening()
                releaseVoiceWakeLock()
                agentLoop.setAgentState(AgentState.Idle)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        releaseVoiceWakeLock()
        if (!foregroundStarted) return
        geminiLiveVoiceClient.stopSession()
        continuousVoiceLoopEngine.stop()
        mcpServer.stop()
        wakeWordDetector.destroy()
        speechRecognitionEngine.destroy()
        textToSpeechEngine.destroy()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Matrix Agent Service",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Keeps Matrix voice and automation active in background"
            setSound(null, null)
            enableVibration(false)
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    private fun createNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            1000,
            Intent(this, com.opendroid.ai.MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val quitIntent = PendingIntent.getService(
            this,
            1001,
            Intent(this, OpenDroidService::class.java).apply {
                action = ACTION_SHUTDOWN
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Matrix One Active")
            .setContentText("Voice ready • Tap Quit to shut down")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openAppIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Quit", quitIntent)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }
}
