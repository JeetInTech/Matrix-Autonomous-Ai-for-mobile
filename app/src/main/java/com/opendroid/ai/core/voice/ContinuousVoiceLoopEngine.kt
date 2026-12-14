package com.opendroid.ai.core.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.util.Log
import androidx.core.content.ContextCompat
import com.opendroid.ai.data.repository.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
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
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * Silent continuous voice-to-voice capture using AudioRecord + RMS VAD + Groq Whisper
 * (whisper-large-v3-turbo). Produces zero Android SpeechRecognizer recording beeps.
 */
@Singleton
class ContinuousVoiceLoopEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val speakerVerificationEngine: SpeakerVerificationEngine
) {
    companion object {
        private const val TAG = "ContinuousVoiceLoop"
        private const val SAMPLE_RATE = 16000
        private const val FRAME_SAMPLES = 320 // 20 ms
        private const val PRE_ROLL_FRAMES = 18 // 360 ms
        private const val SPEECH_START_FRAMES = 2 // 40 ms
        private const val SILENCE_END_FRAMES = 55 // ~1100 ms so natural mid-sentence pauses never cut off after 2 words
        private const val MAX_UTTERANCE_FRAMES = 900 // 18 s
        private const val MIN_VOICED_FRAMES = 4 // ~80 ms (handles short "Hi" / "Hello")
        private const val VAD_RMS_THRESHOLD = 0.0085f
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private var loopJob: Job? = null
    private val echoGuard = EchoGuard()
    @Volatile private var paused = false
    @Volatile private var running = false

    private val _micLevelFlow = MutableStateFlow(0f)
    val micLevelFlow: StateFlow<Float> = _micLevelFlow.asStateFlow()

    fun isRunning(): Boolean = running

    fun start(
        onSpeechStarted: () -> Unit = {},
        onTranscript: (String) -> Unit,
        onUnavailable: () -> Unit = {}
    ) {
        if (running) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onUnavailable()
            return
        }

        running = true
        paused = false
        loopJob = scope.launch {
            val groqKey = settingsRepository.llmConfig.first().apiKeys["Groq"].orEmpty().trim()
            if (groqKey.isBlank()) {
                running = false
                withContext(Dispatchers.Main) { onUnavailable() }
                return@launch
            }

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(FRAME_SAMPLES * 8)

            var recorder: AudioRecord? = null
            var aec: AcousticEchoCanceler? = null
            try {
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    recorder.release()
                    recorder = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                }
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    running = false
                    withContext(Dispatchers.Main) { onUnavailable() }
                    return@launch
                }
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                }
                recorder.startRecording()

                val frame = ShortArray(FRAME_SAMPLES)
                val preRoll = ArrayDeque<ShortArray>(PRE_ROLL_FRAMES + 1)
                val utterance = mutableListOf<ShortArray>()
                var inSpeech = false
                var speechTriggerCount = 0
                var silenceCount = 0
                var voicedFramesCount = 0

                while (isActive && running) {
                    val read = recorder.read(frame, 0, FRAME_SAMPLES)
                    if (read <= 0) continue

                    if (paused) {
                        _micLevelFlow.value = 0f
                        inSpeech = false
                        speechTriggerCount = 0
                        silenceCount = 0
                        voicedFramesCount = 0
                        utterance.clear()
                        preRoll.clear()
                        continue
                    }

                    val copy = frame.copyOf(read)
                    val rms = computeRms(copy)
                    val normalized = ((rms - 0.005f) / 0.12f).coerceIn(0f, 1f)
                    _micLevelFlow.value = (_micLevelFlow.value * 0.55f) + (normalized * 0.45f)

                    if (!inSpeech) {
                        preRoll.addLast(copy)
                        if (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()

                        if (rms >= VAD_RMS_THRESHOLD) {
                            speechTriggerCount++
                            if (speechTriggerCount >= SPEECH_START_FRAMES) {
                                inSpeech = true
                                silenceCount = 0
                                voicedFramesCount = speechTriggerCount
                                utterance.clear()
                                utterance.addAll(preRoll)
                                preRoll.clear()
                                withContext(Dispatchers.Main) { onSpeechStarted() }
                            }
                        } else {
                            speechTriggerCount = 0
                        }
                    } else {
                        utterance.add(copy)
                        if (rms >= VAD_RMS_THRESHOLD) {
                            silenceCount = 0
                            voicedFramesCount++
                        } else {
                            silenceCount++
                        }

                        if (silenceCount >= SILENCE_END_FRAMES || utterance.size >= MAX_UTTERANCE_FRAMES) {
                            val captured = flattenShorts(utterance)
                            val validVoiced = voicedFramesCount >= MIN_VOICED_FRAMES
                            inSpeech = false
                            speechTriggerCount = 0
                            silenceCount = 0
                            voicedFramesCount = 0
                            utterance.clear()

                            if (!validVoiced) continue

                            var vpNote = "off"
                            if (speakerVerificationEngine.shouldGateWakeWord()) {
                                val check = speakerVerificationEngine.verifySamples(captured)
                                vpNote = "${(check.similarity * 100).toInt()}%"
                                if (!check.matched) {
                                    com.opendroid.ai.core.crash.MatrixDiagnosticLogger.log(TAG, "Ignored non-owner voice ($vpNote): ${check.reason}")
                                    continue
                                }
                            }

                            paused = true
                            _micLevelFlow.value = 0f
                            val sttStart = System.currentTimeMillis()
                            val text = transcribeWithGroq(captured, groqKey)
                            val sttMs = System.currentTimeMillis() - sttStart
                            if (!text.isNullOrBlank()) {
                                val clean = text.trim()
                                if (echoGuard.isSelfTranscription(clean)) {
                                    com.opendroid.ai.core.crash.MatrixDiagnosticLogger.log(
                                        "EchoGuard",
                                        "Ignored self-echo: \"${clean.take(100)}\""
                                    )
                                    paused = false
                                    continue
                                }
                                com.opendroid.ai.core.crash.MatrixDiagnosticLogger.log(
                                    "VoiceIn",
                                    "\"$clean\" (stt=${sttMs}ms, voiceprint=$vpNote)"
                                )
                                withContext(Dispatchers.Main) { onTranscript(clean) }
                            } else {
                                paused = false
                            }
                        }
                    }
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "Mic permission missing", e)
            } catch (e: Exception) {
                Log.w(TAG, "Voice loop error", e)
            } finally {
                running = false
                _micLevelFlow.value = 0f
                try { aec?.release() } catch (_: Exception) {}
                try { recorder?.stop() } catch (_: Exception) {}
                try { recorder?.release() } catch (_: Exception) {}
            }
        }
    }

    fun recordSpokenOutput(text: String) {
        echoGuard.recordSpoken(text)
    }

    fun clearEchoHistory() {
        echoGuard.reset()
    }

    fun pauseForSpeech() {
        paused = true
        _micLevelFlow.value = 0f
    }

    fun resumeAfterSpeech() {
        paused = false
    }

    fun stop() {
        running = false
        paused = false
        _micLevelFlow.value = 0f
        loopJob?.cancel()
        loopJob = null
    }

    private fun computeRms(pcm: ShortArray): Float {
        var sum = 0.0
        for (s in pcm) {
            val f = s / 32768.0
            sum += f * f
        }
        return sqrt(sum / pcm.size.coerceAtLeast(1)).toFloat()
    }

    private fun flattenShorts(chunks: List<ShortArray>): ShortArray {
        val total = chunks.sumOf { it.size }
        val out = ShortArray(total)
        var offset = 0
        for (c in chunks) {
            System.arraycopy(c, 0, out, offset, c.size)
            offset += c.size
        }
        return out
    }

    private fun pcmToWav(pcm: ShortArray): ByteArray {
        val dataBytes = pcm.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataBytes)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // PCM format
            putShort(1) // mono
            putInt(SAMPLE_RATE)
            putInt(SAMPLE_RATE * 2) // byte rate
            putShort(2) // block align
            putShort(16) // bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataBytes)
        }.array()

        val out = ByteArrayOutputStream(44 + dataBytes)
        out.write(header)
        val pcmBuf = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) pcmBuf.putShort(s)
        out.write(pcmBuf.array())
        return out.toByteArray()
    }

    private fun transcribeWithGroq(pcm: ShortArray, groqKey: String): String? {
        return try {
            val wav = pcmToWav(pcm)
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "file",
                    "speech.wav",
                    wav.toRequestBody("audio/wav".toMediaType())
                )
                .addFormDataPart("model", "whisper-large-v3-turbo")
                .addFormDataPart("language", "en")
                .addFormDataPart("temperature", "0")
                .addFormDataPart("prompt", "Matrix, Mat, Call Ma, Open WhatsApp, LinkedIn, screenshot, Sangramjeet.")
                .addFormDataPart("response_format", "json")
                .build()

            val request = Request.Builder()
                .url("https://api.groq.com/openai/v1/audio/transcriptions")
                .header("Authorization", "Bearer $groqKey")
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { resp ->
                val raw = resp.body.string()
                if (!resp.isSuccessful || raw.isBlank()) {
                    Log.w(TAG, "Groq Whisper HTTP ${resp.code}: $raw")
                    com.opendroid.ai.core.crash.MatrixDiagnosticLogger.log(TAG, "Groq Whisper HTTP ${resp.code}", isError = true)
                    return null
                }
                val text = JSONObject(raw).optString("text", "").trim()
                // Drop non-English/non-Latin Whisper artifacts (e.g. Cyrillic noise like "Колма")
                val hasLatinOrDigit = text.any { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }
                if (!hasLatinOrDigit) return null
                // Ignore Whisper silence / room-noise hallucinations
                val lower = text.lowercase().trimEnd('.', '!', '?')
                if (lower.isBlank() || lower in setOf(
                        "thank you", "thanks for watching", "you", "bye",
                        "mm-hmm", "mm hmm", "hmm", "uh", "um", "yeah"
                    )
                ) {
                    null
                } else {
                    text
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Groq Whisper transcription failed", e)
            null
        }
    }
}
