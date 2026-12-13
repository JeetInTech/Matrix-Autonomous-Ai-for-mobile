package com.opendroid.ai.core.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.util.Base64
import android.util.Log
import com.opendroid.ai.actions.ActionDispatcher
import com.opendroid.ai.core.agent.ActionSchema
import com.opendroid.ai.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Full-duplex Google Gemini Live API client (1st choice voice engine for Matrix).
 *
 * Streams 16kHz mono PCM microphone audio over WebSocket, receives 24kHz PCM native audio
 * with barge-in interruption handling, executes live Android device actions via
 * [ActionDispatcher], and triggers [onFallbackRequired] if Gemini Live is unavailable so
 * Matrix falls back seamlessly to Kokoro TTS + backup LLM / LiteRT-LM.
 */
@Singleton
class GeminiLiveVoiceClient @Inject constructor(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val actionDispatcher: dagger.Lazy<ActionDispatcher>
) {

    enum class LiveState {
        IDLE,
        CONNECTING,
        LISTENING,
        SPEAKING,
        EXECUTING_ACTION,
        FALLBACK
    }

    companion object {
        private const val TAG = "GeminiLiveVoice"
        private const val INPUT_SAMPLE_RATE = 16000
        private const val OUTPUT_SAMPLE_RATE = 24000
        const val DEFAULT_LIVE_MODEL = "models/gemini-2.5-flash-native-audio-preview-12-2025"

        internal fun buildSetupMessage(model: String = DEFAULT_LIVE_MODEL): String {
            val actionNames = ActionSchema.ALL_ACTIONS.joinToString(", ") { it.name }
            val setup = JSONObject().apply {
                put("model", model)
                put("generationConfig", JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))
                    put("speechConfig", JSONObject().apply {
                        put("voiceConfig", JSONObject().apply {
                            put("prebuiltVoiceConfig", JSONObject().apply {
                                put("voiceName", "Charon")
                            })
                        })
                    })
                })
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().apply {
                        put(
                            "text",
                            "You are Matrix (short name: Mat), the user's autonomous Android AI assistant. " +
                                "PERSONA RULE: Always address the user respectfully as 'Sir' (e.g., 'Yes, Sir.', 'OK, Sir.', 'Right away, Sir.', 'Done, Sir.'). " +
                                "Speak fluently in English, Hindi, Bengali, or Telugu to match Sir. Keep spoken replies crisp (1-2 sentences). " +
                                "Whenever Sir asks to control the phone, open/close apps, call/dial contacts, search the web, toggle settings, lock the phone, or set alarms/timers, " +
                                "immediately call execute_device_action with the exact action name from [$actionNames] and JSON params. " +
                                "If Sir says 'mute yourself', 'shut up', or 'mat shut', immediately call execute_device_action with action='MUTE_DEAFEN'. " +
                                "If Sir says 'shutdown', 'mat shutdown', or 'turn off', immediately call execute_device_action with action='MATRIX_SHUTDOWN'."
                        )
                    }))
                })
                put("tools", JSONArray().put(JSONObject().apply {
                    put("functionDeclarations", JSONArray().put(JSONObject().apply {
                        put("name", "execute_device_action")
                        put("description", "Execute an Android device action on Sir's phone (e.g. OPEN_APP, CLOSE_APP, MAKE_CALL, WEB_SEARCH, TOGGLE_FLASHLIGHT, TOGGLE_WIFI, TOGGLE_BLUETOOTH, SET_ALARM, SET_TIMER, SET_VOLUME, SET_BRIGHTNESS, SEND_WHATSAPP, SEND_SMS).")
                        put("parameters", JSONObject().apply {
                            put("type", "OBJECT")
                            put("properties", JSONObject().apply {
                                put("action", JSONObject().apply {
                                    put("type", "STRING")
                                    put("description", "Action name such as OPEN_APP, MAKE_CALL, WEB_SEARCH, TOGGLE_FLASHLIGHT")
                                })
                                put("paramsJson", JSONObject().apply {
                                    put("type", "STRING")
                                    put("description", "JSON object string of action parameters, e.g. {\"appName\":\"WhatsApp\"} or {\"contact\":\"Dad\"} or {\"query\":\"weather today\"}")
                                })
                            })
                            put("required", JSONArray().put("action").put("paramsJson"))
                        })
                    }))
                }))
            }
            return JSONObject().put("setup", setup).toString()
        }

        internal fun buildAudioInputChunk(pcmBytes: ByteArray): String {
            val encoded = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
            return JSONObject().put("realtimeInput", JSONObject().apply {
                put("mediaChunks", JSONArray().put(JSONObject().apply {
                    put("mimeType", "audio/pcm;rate=$INPUT_SAMPLE_RATE")
                    put("data", encoded)
                }))
            }).toString()
        }
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val wsClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(8, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(LiveState.IDLE)
    val state: StateFlow<LiveState> = _state.asStateFlow()

    private val _lastTranscript = MutableStateFlow("")
    val lastTranscript: StateFlow<String> = _lastTranscript.asStateFlow()

    private var webSocket: WebSocket? = null
    private var captureJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var audioTrack: AudioTrack? = null
    private var fallbackCallback: ((String) -> Unit)? = null
    @Volatile private var setupCompleted = false

    fun isActive(): Boolean = _state.value in setOf(
        LiveState.CONNECTING,
        LiveState.LISTENING,
        LiveState.SPEAKING,
        LiveState.EXECUTING_ACTION
    )

    fun startSession(
        onFallbackRequired: (reason: String) -> Unit = {}
    ) {
        if (isActive()) return
        fallbackCallback = onFallbackRequired
        setupCompleted = false
        _state.value = LiveState.CONNECTING

        scope.launch {
            val config = settingsRepository.llmConfig.first()
            val geminiKey = config.apiKeys["Google Gemini"].orEmpty().trim()
            if (geminiKey.isEmpty()) {
                triggerFallback("Gemini API key not configured — switching to backup voice.")
                return@launch
            }

            val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$geminiKey"
            val request = Request.Builder().url(url).build()
            webSocket = wsClient.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(buildSetupMessage())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleServerPayload(webSocket, text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val code = response?.code ?: 0
                    val msg = t.message ?: "HTTP $code"
                    Log.w(TAG, "Gemini Live failed: $msg")
                    stopSessionInternal(resetToIdle = false)
                    triggerFallback("Gemini Live unavailable ($msg)")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (isActive()) {
                        stopSessionInternal(resetToIdle = true)
                    }
                }
            })
        }
    }

    fun stopSession() {
        stopSessionInternal(resetToIdle = true)
    }

    private fun triggerFallback(reason: String) {
        _state.value = LiveState.FALLBACK
        fallbackCallback?.invoke(reason)
    }

    private fun handleServerPayload(ws: WebSocket, raw: String) {
        try {
            val json = JSONObject(raw)
            if (json.has("setupComplete")) {
                setupCompleted = true
                _state.value = LiveState.LISTENING
                initOutputTrack()
                startMicCapture(ws)
                return
            }

            json.optJSONObject("toolCall")?.let { toolCall ->
                handleToolCall(ws, toolCall)
            }

            val serverContent = json.optJSONObject("serverContent") ?: return
            if (serverContent.optBoolean("interrupted", false)) {
                flushAudioOutput()
                _state.value = LiveState.LISTENING
            }

            val modelTurn = serverContent.optJSONObject("modelTurn")
            val parts = modelTurn?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val text = part.optString("text", "")
                    if (text.isNotBlank()) {
                        _lastTranscript.value = text
                    }
                    val inlineData = part.optJSONObject("inlineData")
                    val mime = inlineData?.optString("mimeType", "") ?: ""
                    val b64 = inlineData?.optString("data", "") ?: ""
                    if (mime.startsWith("audio/pcm") && b64.isNotEmpty()) {
                        _state.value = LiveState.SPEAKING
                        val pcm = Base64.decode(b64, Base64.DEFAULT)
                        writeAudioOutput(pcm)
                    }
                }
            }

            if (serverContent.optBoolean("turnComplete", false)) {
                _state.value = LiveState.LISTENING
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed handling Gemini Live frame", e)
        }
    }

    private fun handleToolCall(ws: WebSocket, toolCall: JSONObject) {
        val calls = toolCall.optJSONArray("functionCalls") ?: return
        _state.value = LiveState.EXECUTING_ACTION
        scope.launch {
            val responses = JSONArray()
            for (i in 0 until calls.length()) {
                val call = calls.optJSONObject(i) ?: continue
                val id = call.optString("id", "")
                val name = call.optString("name", "")
                val args = call.optJSONObject("args") ?: JSONObject()

                val resultMsg = if (name == "execute_device_action") {
                    val action = args.optString("action", "").trim().uppercase()
                    val paramsRaw = args.optString("paramsJson", "{}")
                    val paramsMap = parseParamsJson(paramsRaw)
                    val result = actionDispatcher.get().execute(action, paramsMap, context)
                    when {
                        result.success -> result.data ?: "Action $action executed successfully for Sir."
                        result is com.opendroid.ai.actions.base.ActionResult.NeedsInput ->
                            "Ask Sir: ${result.question}"
                        else -> "Action $action failed: ${result.error ?: "unknown error"}"
                    }
                } else {
                    "Unsupported tool: $name"
                }

                responses.put(JSONObject().apply {
                    put("id", id)
                    put("name", name)
                    put("response", JSONObject().put("result", resultMsg))
                })
            }

            val payload = JSONObject().put("toolResponse", JSONObject().put("functionResponses", responses))
            ws.send(payload.toString())
            var shouldStopLive = false
            for (i in 0 until calls.length()) {
                val call = calls.optJSONObject(i) ?: continue
                val act = call.optJSONObject("args")?.optString("action", "")?.trim()?.uppercase()
                if (act == "MUTE_DEAFEN" || act == "MATRIX_SHUTDOWN") {
                    shouldStopLive = true
                }
            }
            if (shouldStopLive) {
                stopSession()
            } else if (_state.value == LiveState.EXECUTING_ACTION) {
                _state.value = LiveState.LISTENING
            }
        }
    }

    private fun parseParamsJson(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return try {
            val obj = JSONObject(raw)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    put(k, obj.opt(k)?.toString().orEmpty())
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startMicCapture(ws: WebSocket) {
        captureJob?.cancel()
        captureJob = scope.launch {
            val minBuf = AudioRecord.getMinBufferSize(
                INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200)

            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    INPUT_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            } catch (e: Exception) {
                Log.e(TAG, "AudioRecord init failed", e)
                triggerFallback("Microphone busy or permission denied")
                return@launch
            }

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                triggerFallback("Microphone initialization failed")
                return@launch
            }

            if (AcousticEchoCanceler.isAvailable()) {
                runCatching {
                    aec = AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
                }
            }

            audioRecord = record
            val buf = ByteArray(1024)
            try {
                record.startRecording()
                while (isActive && setupCompleted) {
                    val read = record.read(buf, 0, buf.size)
                    if (read > 0) {
                        val slice = if (read == buf.size) buf else buf.copyOf(read)
                        ws.send(buildAudioInputChunk(slice))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Mic stream ended: ${e.message}")
            }
        }
    }

    private fun initOutputTrack() {
        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUTPUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build().apply {
                play()
            }
    }

    private fun writeAudioOutput(pcm: ByteArray) {
        val track = audioTrack ?: return
        runCatching {
            track.write(pcm, 0, pcm.size)
        }
    }

    private fun flushAudioOutput() {
        val track = audioTrack ?: return
        runCatching {
            track.pause()
            track.flush()
            track.play()
        }
    }

    private fun stopSessionInternal(resetToIdle: Boolean) {
        setupCompleted = false
        captureJob?.cancel()
        captureJob = null
        runCatching { aec?.release() }
        aec = null
        runCatching {
            audioRecord?.stop()
            audioRecord?.release()
        }
        audioRecord = null
        runCatching {
            audioTrack?.stop()
            audioTrack?.release()
        }
        audioTrack = null
        runCatching { webSocket?.close(1000, "Session stopped") }
        webSocket = null
        if (resetToIdle) {
            _state.value = LiveState.IDLE
        }
    }
}
