package com.opendroid.ai.core.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * On-device, text-independent Speaker Verification ("My Voice Only") engine.
 * Extracts 24-dim acoustic voiceprint embeddings (16 log-spectral bands +
 * 4 pitch/F0 stats + 4 spectral-shape stats) so it works with any voice,
 * language, or accent without cloud APIs.
 */
@Singleton
class SpeakerVerificationEngine @Inject constructor(
    @ApplicationContext private val context: Context
) {
    data class VoiceprintStatus(
        val enabled: Boolean = false,
        val sampleCount: Int = 0,
        val threshold: Float = DEFAULT_THRESHOLD
    ) {
        val isEnrolled: Boolean get() = sampleCount > 0
    }

    data class EnrollResult(
        val success: Boolean,
        val sampleCount: Int,
        val message: String
    )

    data class VerificationResult(
        val matched: Boolean,
        val similarity: Float,
        val reason: String
    )

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _status = MutableStateFlow(loadStatus())
    val statusFlow: StateFlow<VoiceprintStatus> = _status.asStateFlow()

    private var enrolledCentroid: FloatArray? = loadEmbedding()

    fun shouldGateWakeWord(): Boolean {
        val s = _status.value
        return s.enabled && s.isEnrolled && enrolledCentroid != null
    }

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _status.value = _status.value.copy(enabled = enabled)
    }

    fun setThreshold(threshold: Float) {
        val clamped = threshold.coerceIn(0.60f, 0.92f)
        prefs.edit().putFloat(KEY_THRESHOLD, clamped).apply()
        _status.value = _status.value.copy(threshold = clamped)
    }

    fun clearVoiceprint() {
        enrolledCentroid = null
        prefs.edit()
            .remove(KEY_EMBEDDING)
            .putInt(KEY_SAMPLE_COUNT, 0)
            .putBoolean(KEY_ENABLED, false)
            .apply()
        _status.value = VoiceprintStatus(enabled = false, sampleCount = 0, threshold = _status.value.threshold)
    }

    fun enrollSamples(pcm: ShortArray): EnrollResult {
        val embedding = extractEmbedding(pcm)
            ?: return EnrollResult(
                success = false,
                sampleCount = _status.value.sampleCount,
                message = "Not enough clear speech detected. Speak naturally for ~2 seconds."
            )

        val prevCount = _status.value.sampleCount
        val prev = enrolledCentroid
        val updated = if (prev == null || prevCount <= 0) {
            embedding
        } else {
            val blended = FloatArray(EMBEDDING_DIM) { i ->
                (prev[i] * prevCount + embedding[i]) / (prevCount + 1)
            }
            l2Normalize(blended)
        }

        val newCount = prevCount + 1
        enrolledCentroid = updated
        saveEmbedding(updated, newCount)
        if (newCount >= TARGET_SAMPLES && !_status.value.enabled) {
            prefs.edit().putBoolean(KEY_ENABLED, true).apply()
            _status.value = _status.value.copy(sampleCount = newCount, enabled = true)
        } else {
            _status.value = _status.value.copy(sampleCount = newCount)
        }

        return EnrollResult(
            success = true,
            sampleCount = newCount,
            message = if (newCount >= TARGET_SAMPLES) {
                "Voiceprint trained ($newCount/$TARGET_SAMPLES). My-Voice-Only lock enabled."
            } else {
                "Sample $newCount/$TARGET_SAMPLES saved. Record ${TARGET_SAMPLES - newCount} more."
            }
        )
    }

    suspend fun recordAndEnrollSample(durationMs: Long = 2600L): EnrollResult {
        val pcm = recordPcm(durationMs)
            ?: return EnrollResult(false, _status.value.sampleCount, "Microphone permission or audio input unavailable.")
        return enrollSamples(pcm)
    }

    fun verifySamples(pcm: ShortArray): VerificationResult {
        val centroid = enrolledCentroid
        if (!_status.value.enabled || centroid == null) {
            return VerificationResult(matched = true, similarity = 1.0f, reason = "Voiceprint gate inactive")
        }
        val embedding = extractEmbedding(pcm)
            ?: return VerificationResult(matched = false, similarity = 0f, reason = "No clear speech in window")

        val sim = cosineSimilarity(centroid, embedding)
        val matched = sim >= _status.value.threshold
        return VerificationResult(
            matched = matched,
            similarity = sim,
            reason = if (matched) "Voice matched (${(sim * 100).toInt()}%)" else "Voice mismatch (${(sim * 100).toInt()}%)"
        )
    }

    suspend fun verifyLiveSpeechWindow(durationMs: Long = 1100L): VerificationResult {
        if (!shouldGateWakeWord()) {
            return VerificationResult(matched = true, similarity = 1.0f, reason = "Voiceprint gate inactive")
        }
        val pcm = recordPcm(durationMs)
            ?: return VerificationResult(matched = true, similarity = 1.0f, reason = "Mic busy; allowing")
        return verifySamples(pcm)
    }

    private suspend fun recordPcm(durationMs: Long): ShortArray? = withContext(Dispatchers.IO) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return@withContext null
        }
        val totalSamples = ((SAMPLE_RATE * durationMs) / 1000L).toInt().coerceAtLeast(FRAME_SIZE * 2)
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_SIZE * 4)

        var recorder: AudioRecord? = null
        try {
            recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) return@withContext null
            val out = ShortArray(totalSamples)
            var offset = 0
            recorder.startRecording()
            while (offset < totalSamples) {
                val read = recorder.read(out, offset, minOf(1024, totalSamples - offset))
                if (read <= 0) break
                offset += read
            }
            out.copyOf(offset)
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        } finally {
            try {
                recorder?.stop()
            } catch (_: Exception) {
            }
            try {
                recorder?.release()
            } catch (_: Exception) {
            }
        }
    }

    internal fun extractEmbedding(pcm: ShortArray): FloatArray? {
        if (pcm.size < FRAME_SIZE * 4) return null
        val floats = FloatArray(pcm.size) { pcm[it] / 32768f }

        val bandSums = FloatArray(NUM_BANDS)
        val bandSqSums = FloatArray(NUM_BANDS)
        val f0Values = mutableListOf<Float>()
        val zcrValues = mutableListOf<Float>()
        val tiltValues = mutableListOf<Float>()
        val fluxValues = mutableListOf<Float>()
        var prevBands: FloatArray? = null
        var totalFrames = 0
        var voicedFrames = 0

        var start = 0
        while (start + FRAME_SIZE <= floats.size) {
            totalFrames++
            val frame = floats.sliceArray(start until start + FRAME_SIZE)
            val rms = computeRms(frame)
            if (rms >= VOICED_RMS_THRESHOLD) {
                voicedFrames++
                val bands = computeLogBands(frame)
                // Normalize frame bands (zero-mean) for volume invariance
                val meanBand = bands.average().toFloat()
                for (b in 0 until NUM_BANDS) {
                    val norm = bands[b] - meanBand
                    bandSums[b] += norm
                    bandSqSums[b] += norm * norm
                }

                // Spectral tilt (low vs high energy)
                val low = (0..4).sumOf { bands[it].toDouble() }.toFloat() / 5f
                val high = (10 until NUM_BANDS).sumOf { bands[it].toDouble() }.toFloat() / 6f
                tiltValues.add(low - high)

                // Spectral flux
                prevBands?.let { pb ->
                    var flux = 0f
                    for (b in 0 until NUM_BANDS) {
                        val diff = bands[b] - pb[b]
                        flux += diff * diff
                    }
                    fluxValues.add(sqrt(flux / NUM_BANDS))
                }
                prevBands = bands

                // Zero-crossing rate
                var zc = 0
                for (i in 1 until frame.size) {
                    if ((frame[i] >= 0f && frame[i - 1] < 0f) || (frame[i] < 0f && frame[i - 1] >= 0f)) {
                        zc++
                    }
                }
                zcrValues.add(zc.toFloat() / frame.size)

                // Fundamental frequency (F0) via autocorrelation
                estimateF0(frame)?.let { f0Values.add(it) }
            }
            start += HOP_SIZE
        }

        if (voicedFrames < MIN_VOICED_FRAMES) return null
        val voicingRatio = voicedFrames.toFloat() / totalFrames.coerceAtLeast(1)
        if (f0Values.isEmpty() && voicingRatio < 0.25f) return null

        val vec = FloatArray(EMBEDDING_DIM)
        for (b in 0 until NUM_BANDS) {
            vec[b] = bandSums[b] / voicedFrames
        }

        val f0Mean = if (f0Values.isNotEmpty()) f0Values.average().toFloat() / 300f else 0.4f
        val f0Std = if (f0Values.size > 1) stdDev(f0Values) / 100f else 0.1f
        val f0Stability = (1f - f0Std).coerceIn(0f, 1f)

        vec[16] = f0Mean
        vec[17] = f0Std
        vec[18] = voicingRatio
        vec[19] = f0Stability
        vec[20] = zcrValues.average().toFloat() * 4f
        vec[21] = stdDev(zcrValues) * 4f
        vec[22] = tiltValues.average().toFloat() * 0.25f
        vec[23] = if (fluxValues.isNotEmpty()) fluxValues.average().toFloat() * 0.5f else 0f

        return l2Normalize(vec)
    }

    private fun computeRms(frame: FloatArray): Float {
        var sum = 0.0
        for (x in frame) sum += x * x
        return sqrt(sum / frame.size).toFloat()
    }

    private fun computeLogBands(frame: FloatArray): FloatArray {
        val bands = FloatArray(NUM_BANDS)
        val n = frame.size
        for (b in 0 until NUM_BANDS) {
            val freq = BAND_FREQS[b]
            val omega = 2.0 * PI * freq / SAMPLE_RATE
            val coeff = 2.0 * cos(omega)
            var q0 = 0.0
            var q1 = 0.0
            var q2 = 0.0
            for (i in 0 until n) {
                val window = 0.54 - 0.46 * cos(2.0 * PI * i / (n - 1))
                q0 = coeff * q1 - q2 + frame[i] * window
                q2 = q1
                q1 = q0
            }
            val power = (q1 * q1 + q2 * q2 - q1 * q2 * coeff).coerceAtLeast(1e-9)
            bands[b] = ln(power).toFloat()
        }
        return bands
    }

    private fun estimateF0(frame: FloatArray): Float? {
        val minLag = SAMPLE_RATE / 450 // ~35 samples
        val maxLag = SAMPLE_RATE / 60  // ~266 samples
        var bestLag = -1
        var bestCorr = 0f
        var energy0 = 0f
        for (x in frame) energy0 += x * x
        if (energy0 < 1e-6f) return null

        for (lag in minLag..minOf(maxLag, frame.size / 2)) {
            var corr = 0f
            for (i in 0 until frame.size - lag) {
                corr += frame[i] * frame[i + lag]
            }
            val norm = corr / energy0
            if (norm > bestCorr) {
                bestCorr = norm
                bestLag = lag
            }
        }
        return if (bestLag > 0 && bestCorr > 0.35f) SAMPLE_RATE.toFloat() / bestLag else null
    }

    private fun stdDev(values: List<Float>): Float {
        if (values.size <= 1) return 0f
        val mean = values.average()
        val varSum = values.sumOf { (it - mean).pow(2) }
        return sqrt(varSum / values.size).toFloat()
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var norm = 0.0
        for (v in vec) norm += v * v
        val denom = sqrt(norm).toFloat().coerceAtLeast(1e-6f)
        return FloatArray(vec.size) { vec[it] / denom }
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na * nb).coerceAtLeast(1e-6f)
        return (dot / denom).coerceIn(-1f, 1f)
    }

    private fun builtInVoiceprint(): FloatArray? {
        val raw = runCatching { com.opendroid.ai.BuildConfig.MATRIX_VOICEPRINT_EMBEDDING }.getOrDefault("").trim()
        if (raw.isBlank()) return null
        val parts = raw.split(",").mapNotNull { it.trim().toFloatOrNull() }
        return if (parts.size == EMBEDDING_DIM) parts.toFloatArray() else null
    }

    private fun loadStatus(): VoiceprintStatus {
        val hasStored = prefs.contains(KEY_EMBEDDING)
        val hasBuiltIn = !hasStored && builtInVoiceprint() != null
        return VoiceprintStatus(
            enabled = if (hasBuiltIn) prefs.getBoolean(KEY_ENABLED, true) else prefs.getBoolean(KEY_ENABLED, false),
            sampleCount = if (hasBuiltIn) TARGET_SAMPLES else prefs.getInt(KEY_SAMPLE_COUNT, 0),
            threshold = prefs.getFloat(KEY_THRESHOLD, DEFAULT_THRESHOLD)
        )
    }

    private fun loadEmbedding(): FloatArray? {
        val raw = prefs.getString(KEY_EMBEDDING, null)
        if (!raw.isNullOrBlank()) {
            val parts = raw.split(",").mapNotNull { it.toFloatOrNull() }
            if (parts.size == EMBEDDING_DIM) return parts.toFloatArray()
        }
        return builtInVoiceprint()
    }

    private fun saveEmbedding(vec: FloatArray, count: Int) {
        prefs.edit()
            .putString(KEY_EMBEDDING, vec.joinToString(","))
            .putInt(KEY_SAMPLE_COUNT, count)
            .apply()
    }

    companion object {
        const val TARGET_SAMPLES = 3
        const val DEFAULT_THRESHOLD = 0.76f
        private const val SAMPLE_RATE = 16000
        private const val FRAME_SIZE = 400
        private const val HOP_SIZE = 160
        private const val NUM_BANDS = 16
        private const val EMBEDDING_DIM = 24
        private const val MIN_VOICED_FRAMES = 8
        private const val VOICED_RMS_THRESHOLD = 0.010f

        private const val PREFS_NAME = "matrix_speaker_voiceprint"
        private const val KEY_ENABLED = "voiceprint_enabled"
        private const val KEY_SAMPLE_COUNT = "voiceprint_sample_count"
        private const val KEY_EMBEDDING = "voiceprint_embedding"
        private const val KEY_THRESHOLD = "voiceprint_threshold"

        private val BAND_FREQS = floatArrayOf(
            90f, 130f, 180f, 250f, 340f, 460f, 620f, 820f,
            1080f, 1420f, 1860f, 2420f, 3150f, 4100f, 5350f, 6900f
        )
    }
}
